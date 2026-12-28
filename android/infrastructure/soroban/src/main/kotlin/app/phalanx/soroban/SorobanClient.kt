package app.phalanx.soroban

import app.phalanx.collaboration.TransportException
import com.samourai.soroban.client.rpc.RpcClient
import com.samourai.soroban.client.rpc.RpcMode
import com.samourai.wallet.httpClient.IHttpClient
import io.reactivex.Single
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.Optional

/** Ashigaru's [RpcClient] for one relay, as suspending functions. */
internal class SorobanClient(http: SorobanHttp) {
    private val rpc = Rpc(Http(http))

    suspend fun list(board: String): List<String> = call { rpc.directoryValues(board).blockingGet().filterNotNull() }

    suspend fun add(board: String, note: String, mode: RpcMode) = call { rpc.directoryAdd(board, note, mode).blockingAwait() }

    suspend fun remove(board: String, note: String) = call { rpc.directoryRemove(board, note).blockingAwait() }

    private suspend fun <T> call(action: () -> T): T = try {
        runInterruptible(Dispatchers.IO, action)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        throw TransportException("The relay didn't do what was asked", e)
    }

    /** Its constructor is for subclasses. The usual way to get one also brings in Samourai's list of public servers. */
    private class Rpc(http: IHttpClient) : RpcClient(http, "", PayNymIdentity.NETWORK)

    private class Http(private val http: SorobanHttp) : IHttpClient {
        override fun <T : Any?> postJson(url: String?, type: Class<T>, headers: Map<String, String>?, body: Any?): Single<Optional<T>> = Single.fromCallable {
            val answer = runBlocking { http.post(toJson(body).toString()) }
            @Suppress("UNCHECKED_CAST")
            Optional.of(type.cast(fromJson(Json.parseToJsonElement(answer))) as Any) as Optional<T>
        }

        override fun connect() = Unit
        override fun postString(url: String?, headers: Map<String, String>?, type: String?, content: String?) = unused()
        override fun <T : Any?> getJson(url: String?, type: Class<T>?, headers: Map<String, String>?) = unused()
        override fun <T : Any?> getJson(url: String?, type: Class<T>?, headers: Map<String, String>?, async: Boolean) = unused()
        override fun <T : Any?> postUrlEncoded(url: String?, type: Class<T>?, headers: Map<String, String>?, body: Map<String, String>?) = unused()
        private fun unused(): Nothing = throw UnsupportedOperationException()
    }

    private companion object {
        fun toJson(value: Any?): JsonElement = when (value) {
            null -> JsonNull
            is Map<*, *> -> JsonObject(value.entries.associate { "${it.key}" to toJson(it.value) })
            is List<*> -> JsonArray(value.map(::toJson))
            is Number -> JsonPrimitive(value)
            else -> JsonPrimitive("$value")
        }

        /** Lists have to be of the type that Ashigaru's client casts them to. */
        fun fromJson(value: JsonElement): Any? = when (value) {
            is JsonNull -> null
            is JsonObject -> value.mapValues { fromJson(it.value) }
            is JsonArray -> value.mapTo(ArrayList()) { fromJson(it) }
            is JsonPrimitive -> value.content
        }
    }
}
