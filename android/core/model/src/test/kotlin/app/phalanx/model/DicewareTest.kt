package app.phalanx.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class DicewareTest {
    private fun roll(digits: String) = digits.map { it.digitToInt() }

    private fun file() = Diceware::class.java.getResourceAsStream("eff-large.txt")!!.bufferedReader().readLines()

    @Test
    fun `every roll gives the word printed beside it in the list`() {
        val lines = file()
        assertEquals(Diceware.WORD_COUNT, lines.size)
        assertEquals(Diceware.WORD_COUNT, Diceware.words.toSet().size)
        lines.forEach {
            val (digits, word) = it.split('\t')
            assertEquals(word, Diceware.word(roll(digits)))
        }
    }

    @Test
    fun `gives the same passphrase as Ashigaru Desktop`() {
        // The example in Ashigaru Desktop's docs/images/create-wallet-diceware.png.
        val rolls = listOf("31425", "26134", "54213", "12645", "43561", "65324").map(::roll)
        assertEquals("fraying-exchange-shorthand-backfire-parkway-usage", Diceware.passphrase(rolls))
    }

    @Test
    fun `six words are worth about 77 and a half bits`() {
        assertEquals(12.92, Diceware.BITS_PER_WORD, 0.01)
        assertEquals(77.55, Diceware.bits(Diceware.MIN_WORDS), 0.01)
    }

    @Test
    fun `refuses anything but five dice`() {
        listOf("", "1234", "123456", "12340", "12347").forEach {
            assertThrows(IllegalArgumentException::class.java) { Diceware.word(roll(it)) }
        }
    }

    @Test
    fun `refuses a word list that was changed`() {
        val lines = file()
        Diceware.verify(lines)
        assertThrows(IllegalStateException::class.java) { Diceware.verify(lines.drop(1)) }
        assertThrows(IllegalStateException::class.java) { Diceware.verify(listOf("11111\tabacas") + lines.drop(1)) }
        assertThrows(IllegalStateException::class.java) { Diceware.verify(listOf("11112\tabacus") + lines.drop(1)) }
    }
}
