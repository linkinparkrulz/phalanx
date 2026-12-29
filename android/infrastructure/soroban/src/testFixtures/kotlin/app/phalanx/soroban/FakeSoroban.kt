package app.phalanx.soroban

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList

/** Answers like Soroban 0.4.2, without a network. Notes don't expire. */
class FakeSoroban : SorobanHttp {
    val boards = linkedMapOf<String, LinkedHashSet<String>>()

    /** Everything ever posted, by board. Tests read it while phones still post. */
    val history = CopyOnWriteArrayList<Pair<String, String>>()

    @Volatile var isDown = false

    override suspend fun post(json: String): String {
        if (isDown) throw IOException("down")
        val call = Json.parseToJsonElement(json).jsonObject
        val note = call.getValue("params").jsonArray.single().jsonObject
        val name = note.getValue("Name").jsonPrimitive.content
        val entry = note["Entry"]?.jsonPrimitive?.content
        return synchronized(this) {
            val board = boards.getOrPut(name) { LinkedHashSet() }
            when (val method = call.getValue("method").jsonPrimitive.content) {
                "directory.Add" -> board.add(entry!!).also { history += name to entry }
                "directory.Remove" -> board.remove(entry!!)
                "directory.List" -> Unit
                else -> throw IOException("Unknown method $method")
            }
            buildJsonObject {
                putJsonObject("result") {
                    if (entry == null) {
                        put("Name", name)
                        putJsonArray("Entries") { board.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } }
                    } else {
                        put("Status", "success")
                    }
                }
                put("error", null as String?)
                put("id", 1)
            }.toString()
        }
    }
}
