package app.phalanx.dojo

import kotlinx.serialization.Serializable
import okhttp3.HttpUrl

/** What an app needs to use someone's Dojo. The key gives access to it, so this is a secret: [toString] shows nothing. */
class Pairing private constructor(internal val url: HttpUrl, internal val apiKey: String) {
    /** The Dojo's address, short enough to recognise. */
    val label: String get() = url.host.removeSuffix(".onion").let { "${it.take(6)}…${it.takeLast(4)}.onion" }

    /** Text that [read] accepts, to store encrypted. */
    fun export() = json.encodeToString(Document.serializer(), Document(Details("dojo.api", apiKey, url.toString())))

    override fun toString() = "Pairing"

    @Serializable
    private class Document(val pairing: Details? = null)

    @Serializable
    private class Details(val type: String? = null, val apikey: String? = null, val url: String? = null)

    enum class Fault(val text: String) {
        NotPairing("These aren't Dojo pairing details. In Dojo's maintenance tool, open Pairing and copy the text or scan its code."),
        NotOnion("This Dojo's address isn't a valid .onion address. Yumitori only reaches a Dojo through Tor."),
    }

    sealed interface Result
    class Valid(val pairing: Pairing) : Result
    class Invalid(val fault: Fault) : Result

    companion object {
        /** Reads the text or QR code that Dojo's maintenance tool shows. */
        fun read(text: String): Result {
            val details = if (text.length > MAX_CHARS) null else decode<Document>(text.trim())?.pairing
            val key = details?.apikey
            if (details?.type != "dojo.api" || key == null || !KEY.matches(key) || details.url == null) return Invalid(Fault.NotPairing)
            val url = onionUrl(details.url.trimEnd('/')) ?: return Invalid(Fault.NotOnion)
            return Valid(Pairing(url, key))
        }

        private const val MAX_CHARS = 4 * 1024
        private val KEY = Regex("[!-~]{1,256}")
    }
}
