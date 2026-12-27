package app.phalanx.signer

import android.content.Context
import java.io.File

/**
 * The vaults on this phone, one folder each. Signing state must never be backed up or restored, so
 * on a phone they live where Android's backup doesn't look.
 */
class VaultStore(private val folder: File, private val keys: SealKeys) {
    constructor(context: Context) : this(File(context.noBackupFilesDir, "vaults"), KeystoreKeys())

    fun names(): List<String> = folder.listFiles { it.isDirectory }.orEmpty().map { it.name }.sorted()

    fun create(name: String): Vault {
        val place = place(name)
        check(place.mkdirs()) { "there is already a vault called $name" }
        return Vault.create(place.path, seal(name))
    }

    fun open(name: String): Vault = Vault.open(place(name).path, seal(name))

    /** For good. Close the vault first. Only the written words can bring this share back. */
    fun delete(name: String) {
        seal(name).destroy()
        check(place(name).deleteRecursively()) { "the files of $name could not be deleted" }
    }

    fun place(name: String): File {
        require(name.matches(Regex("[a-z0-9-]{1,64}"))) { "a vault's name has only a-z, 0-9 and -" }
        return File(folder, name)
    }

    private fun seal(name: String) = SealFile(File(place(name), "seal"), name, keys)
}
