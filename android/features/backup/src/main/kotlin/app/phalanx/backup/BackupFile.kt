package app.phalanx.backup

import app.phalanx.signer.BackupException
import app.phalanx.signer.BackupLock
import app.phalanx.signer.OpenedBackup
import app.phalanx.signer.newBackupLock
import app.phalanx.signer.openBackup
import app.phalanx.signer.sealBackup
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import java.text.Normalizer

/** Something about a backup that its owner can do something about. [message] is written for them. */
class BackupProblem(override val message: String) : Exception(message)

/**
 * `yumitori.txt`: a little JSON around two parts in the age format. The password opens [key], and [key] opens [backup].
 * So other software can open it too, and a phone can write a new one without asking for the password.
 * Before the app was renamed from Phalanx the file was called `phalanx.txt`. Only its name changed.
 */
@Serializable
class BackupFile private constructor(private val format: String, private val version: Int, private val key: String, private val backup: String) {
    companion object {
        const val NAME = "yumitori.txt"
        private const val FORMAT = "phalanx-backup"
        private const val VERSION = 1

        /** Far above any real one. */
        const val MAX_BYTES = 4 * 1024 * 1024

        private val json = Json {
            ignoreUnknownKeys = true
            prettyPrint = true
        }

        /** Slow on purpose, about a second. The password is used exactly as it was typed. */
        fun lock(password: String): BackupLock = try {
            newBackupLock(password)
        } catch (_: BackupException.NoPassword) {
            throw BackupProblem("Choose a password.")
        }

        fun write(lock: BackupLock, contents: String) =
            json.encodeToString(serializer(), BackupFile(FORMAT, VERSION, lock.lockedKey, sealBackup(lock, contents))) + "\n"

        /** Whether [text] looks like a backup that this version can read, before anyone types a password. */
        fun check(text: String) {
            read(text)
        }

        /** Slow on purpose. */
        fun open(text: String, password: String): OpenedBackup {
            val file = read(text)
            // Keyboards write letters like é in more than one way.
            val spellings = listOf(password, Normalizer.normalize(password, Normalizer.Form.NFC), Normalizer.normalize(password, Normalizer.Form.NFD))
            for (spelling in spellings.distinct()) {
                try {
                    return openBackup(file.key, file.backup, spelling)
                } catch (_: BackupException.WrongPassword) {
                    // The next one may be right.
                } catch (_: BackupException) {
                    throw BackupProblem("This backup is damaged. If you have another copy, try that one.")
                }
            }
            throw BackupProblem("The password is wrong, or the file is damaged.")
        }

        private fun read(text: String): BackupFile {
            val start = text.trimStart('\uFEFF')
            try {
                val parts = json.parseToJsonElement(start) as? JsonObject
                if ((parts?.get("format") as? JsonPrimitive)?.content != FORMAT) throw BackupProblem("This isn't a Yumitori backup.")
                val version = (parts["version"] as? JsonPrimitive)?.intOrNull
                if (version != VERSION) throw BackupProblem("This backup is from a newer version of Yumitori. Update the app first.")
                return json.decodeFromJsonElement(serializer(), parts)
            } catch (_: SerializationException) {
                throw BackupProblem("This isn't a complete Yumitori backup.")
            }
        }
    }
}
