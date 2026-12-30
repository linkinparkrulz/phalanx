package app.phalanx.dojo

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.InetSocketAddress
import kotlin.time.Duration.Companion.seconds

/** What the PayNym directory says about a payment code. Either part is null if it has none or couldn't be reached. */
class PayNymProfile(
    /** Starts with a plus sign. Only the one who has the code's key can claim it, so an unclaimed one isn't given. */
    val name: String?,
    /** A PNG file, not yet decoded. */
    val picture: ByteArray?,
    /** Whether the directory answered both questions. If not, a missing part may be there after all. */
    val isComplete: Boolean = true,
)

/** A claimed PayNym, found by its [name]. */
data class FoundPayNym(val name: String, val code: String)

/**
 * The public PayNym directory, through Tor only. The rules are adapted from Sentinel's PayNymLookup (public domain), and
 * claiming from Ashigaru Mobile. The directory isn't proof: a signature proves a payment code, and the directory says
 * which name and picture go with it.
 */
class PayNym internal constructor(private val url: HttpUrl, tor: () -> InetSocketAddress?) {
    constructor(tor: Tor) : this(ADDRESS.toHttpUrl(), tor::socks)

    private val http = OnionHttp(tor)

    fun close() = http.close()

    suspend fun find(code: String): PayNymProfile {
        if (notificationAddresses(code).isEmpty()) return PayNymProfile(null, null)
        return coroutineScope {
            val name = async { runCatchingDojo { name(code) } }
            val picture = async { runCatchingDojo { picture(code) } }
            PayNymProfile(name.await().getOrNull(), picture.await().getOrNull(), name.await().isSuccess && picture.await().isSuccess)
        }
    }

    private suspend fun <T> runCatchingDojo(action: suspend () -> T): Result<T> = try {
        Result.success(action())
    } catch (e: DojoException) {
        Result.failure(e)
    }

    /** Finds who claimed [name]. Null if nobody did. */
    suspend fun search(name: String): FoundPayNym? {
        val plain = name.trim().removePrefix("+")
        if (!NAME.matches(plain)) return null
        // The directory sends names with the plus, and its documents show them without.
        val nym = ask("+$plain") ?: ask(plain) ?: return null
        if (nym.label?.equals("+$plain", ignoreCase = true) != true) return null
        val code = nym.codes.filter { it.claimed != false }.firstNotNullOfOrNull { it.code } ?: return null
        return plainCode(code)?.let { FoundPayNym(nym.label!!, it) }
    }

    /** Everyone whom the PayNym of [code] follows, as anyone can see. */
    suspend fun follows(code: String): List<FoundPayNym> {
        val nym = ask(code, isWhole = true) ?: return emptyList()
        return nym.following.mapNotNull { one ->
            val name = one.nymName?.takeIf(NAME::matches) ?: return@mapNotNull null
            one.code?.let(::plainCode)?.let { FoundPayNym("+" + name.removePrefix("+"), it) }
        }.distinctBy { it.code }
    }

    /**
     * Makes the claimed PayNym of [code] follow the one of [target] in public, or no longer if not [isOn]. Returns everyone whom
     * it then follows. [sign] is as in [claim]. Harmless to repeat.
     */
    suspend fun follow(code: String, target: String, isOn: Boolean, sign: (String) -> String): List<FoundPayNym> {
        require(code != target && notificationAddresses(code).isNotEmpty() && notificationAddresses(target).isNotEmpty())
        val answer = signed(if (isOn) "follow" else "unfollow", token(code), sign) { Following(target, it) }
        // It may refuse something that was already so, for example after an answer that got lost.
        val now = follows(code)
        if (now.any { it.code == plainCode(target) } != isOn) fail(if (answer.isOk) Problem.NotFollowed else Problem.ServerError(answer.code))
        return now
    }

    /**
     * Lists [code] in the public directory for good, and returns the name that the directory gave it. [sign] signs a text
     * with the code's notification key. Harmless to repeat.
     */
    suspend fun claim(code: String, sign: (String) -> String): String {
        require(notificationAddresses(code).isNotEmpty())
        val created = post("create", CodeOnly(code)).require<Created>()
        if (created.claimed != true) {
            try {
                claimWith(created.token ?: token(code), sign)
            } catch (e: DojoException) {
                if (e.problem !is Problem.ServerError) throw e
                // The token may be too old. Or an earlier try got through and only its answer was lost.
                name(code)?.let { return it }
                claimWith(token(code), sign)
            }
        }
        return name(code) ?: fail(Problem.NotClaimed)
    }

    private suspend fun claimWith(token: String, sign: (String) -> String) {
        val answer = signed("claim", token, sign, ::Signature)
        if (!answer.isOk) fail(Problem.ServerError(answer.code))
    }

    /** Sends what [body] makes of the signed [token]. */
    private suspend inline fun <reified T> signed(page: String, token: String, sign: (String) -> String, body: (String) -> T): Answer {
        // The same key signs logins, messages and Dojo Bay listings, and the directory must not get one of those signed.
        if (!TOKEN.matches(token)) fail(Problem.BadAnswer)
        return post(page, body(sign(token)), mapOf("auth-token" to token))
    }

    private suspend fun token(code: String) = post("token", CodeOnly(code)).require<Created>().token ?: fail(Problem.BadAnswer)

    private suspend fun name(code: String): String? {
        val nym = ask(code) ?: return null
        return nym.label.takeIf { nym.codes.any { it.code == code && it.claimed != false } }
    }

    /** Null if the directory doesn't know [nym], which is a code or a name. */
    private suspend fun ask(nym: String, isWhole: Boolean = false): Nym? {
        // Without "compact", the answer also lists everyone who follows this PayNym, and whom it follows.
        val answer = post("nym", Question(nym), query = if (isWhole) null else "compact=true")
        return if (answer.code == 404) null else answer.require<Nym>()
    }

    private suspend inline fun <reified T> post(page: String, body: T, headers: Map<String, String> = emptyMap(), query: String? = null): Answer {
        val address = url.newBuilder().addPathSegments("api/v1").addPathSegment(page).query(query).build()
        val content = json.encodeToString(body).toRequestBody("application/json".toMediaType())
        return http.send(address, content, headers = headers, maxBytes = 4 * 1024 * 1024, timeout = TIMEOUT)
    }

    /** The directory only draws the first kind for codes that it lists. */
    private suspend fun picture(code: String) = picture(code, "avatar") ?: picture("preview", code)

    /** Null if there is none. */
    private suspend fun picture(vararg path: String): ByteArray? {
        val address = url.newBuilder().apply { path.forEach(::addPathSegment) }.build()
        var answer = get(address)
        if (answer.code in REDIRECTS) {
            val target = answer.location?.let(address::resolve)
            val isSameSite = target != null && target.scheme == url.scheme && target.host == url.host && target.port == url.port
            if (!isSameSite) return null
            answer = get(target)
        }
        if (answer.code >= 500 || answer.code == 429) fail(Problem.ServerError(answer.code))
        val isPng = answer.body.size > PNG.size && PNG.indices.all { answer.body[it] == PNG[it] }
        return answer.body.takeIf { answer.code == 200 && isPng }
    }

    private suspend fun get(address: HttpUrl) = http.send(address, maxBytes = MAX_PICTURE_BYTES, timeout = TIMEOUT)

    @Serializable
    private class Question(val nym: String)

    @Serializable
    private class CodeOnly(val code: String)

    @Serializable
    private class Signature(val signature: String)

    @Serializable
    private class Following(val target: String, val signature: String)

    @Serializable
    private class Created(val claimed: Boolean? = null, val token: String? = null)

    @Serializable
    private class Nym(val nymName: String, val codes: List<Code>, val following: List<Followed> = emptyList()) {
        /** Null if it doesn't look like a name. */
        val label get() = nymName.takeIf(NAME::matches)?.let { "+" + it.removePrefix("+") }
    }

    @Serializable
    private class Code(val code: String? = null, val claimed: Boolean? = null)

    @Serializable
    private class Followed(val code: String? = null, val nymName: String? = null)

    companion object {
        /** From Sentinel's source. */
        internal const val ADDRESS = "http://paynym25chftmsywv4v2r67agbrr62lcxagsf4tymbzpeeucucy2ivad.onion/"
        internal const val MAX_PICTURE_BYTES = 2 * 1024 * 1024
        private val TIMEOUT = 25.seconds
        private val REDIRECTS = setOf(301, 302, 307, 308)
        private val NAME = Regex("\\+?[A-Za-z0-9._-]{1,64}")
        private val TOKEN = Regex("[A-Za-z0-9._~+/=-]{1,1024}")
        private val PNG = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

        /** Whether [text] is written as a PayNym's name, with its plus sign. */
        fun isName(text: String) = text.startsWith("+") && NAME.matches(text)
    }
}
