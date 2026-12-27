package app.phalanx.signer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The real library, called from Kotlin. */
class VaultStoreTest {
    @get:Rule val folder = TemporaryFolder()

    private val keys = FakeKeys()
    private lateinit var store: VaultStore

    @Before fun setUp() {
        store = VaultStore(folder.root, keys)
    }

    @Test fun `a vault keeps its key after a restart`() {
        val device = store.create("family").use { it.status().device }
        assertEquals(listOf("family"), store.names())
        store.open("family").use { vault ->
            assertEquals(device, vault.status().device)
            assertEquals(Stage.NoPlan, vault.status().stage)
        }
    }

    @Test fun `each wallet has its own key`() {
        val devices = listOf("family", "club").map { name -> store.create(name).use { it.status().device } }
        assertEquals(2, devices.toSet().size)
    }

    @Test fun `it stays closed without its Keystore key`() {
        store.create("family").use {}
        keys.keys.clear()
        assertThrows(VaultException.OldCopy::class.java) { store.open("family") }
    }

    @Test fun `a Keystore failure stops a vault from being made`() {
        keys.onCreate = { error("no hardware today") }
        assertThrows(VaultException.Storage::class.java) { store.create("family") }
        keys.onCreate = {}
        store.delete("family")
        store.create("family").use {}
    }

    @Test fun `deleting removes the files and the keys`() {
        store.create("family").use {}
        store.create("club").use {}
        store.delete("family")
        assertEquals(listOf("club"), store.names())
        assertTrue(keys.names().none { "family" in it })
        store.open("club").use {}
    }

    @Test fun `a name can't lead out of the folder`() {
        for (name in listOf("", "..", "a/b", "A")) {
            assertThrows(IllegalArgumentException::class.java) { store.create(name) }
        }
    }
}
