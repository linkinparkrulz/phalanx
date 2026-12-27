package app.phalanx.model

import java.security.MessageDigest
import kotlin.math.log2

/**
 * Turns rolls of real dice into a passphrase, the way Ashigaru Desktop does: five dice pick each
 * word from the EFF Long Wordlist. Nothing here makes a random choice, so the passphrase is exactly
 * as unpredictable as the dice.
 */
object Diceware {
    const val DICE_PER_WORD = 5
    const val MIN_WORDS = 6
    const val WORD_COUNT = 7776
    val BITS_PER_WORD = log2(WORD_COUNT.toDouble())

    /**
     * Joins the words. A missing or doubled space can't be seen on paper, but a dash can. Everything
     * that shows or uses a passphrase must get it from [passphrase], so they can't differ.
     */
    private const val SEPARATOR = "-"

    /** The hash of the EFF's published file, which covers the rolls as well as the words. */
    private const val SHA256 = "addd35536511597a02fa0a9ff1e5284677b8883b83e986e43f15a3db996b903e"

    /** In roll order, from 11111 to 66666. */
    val words: List<String> by lazy {
        val lines = checkNotNull(Diceware::class.java.getResourceAsStream("eff-large.txt")) { "The word list is missing" }
            .bufferedReader().use { it.readLines() }
        verify(lines)
        lines.map { it.substringAfter('\t') }
    }

    internal fun verify(lines: List<String>) {
        val hash = MessageDigest.getInstance("SHA-256").digest(lines.joinToString("") { "$it\n" }.toByteArray())
        check(hash.joinToString("") { "%02x".format(it) } == SHA256) { "The word list has been changed" }
    }

    /** The word for five dice, each 1 to 6, in the order they were read. */
    fun word(dice: List<Int>): String {
        require(dice.size == DICE_PER_WORD && dice.all { it in 1..6 }) { "A word takes five dice, each 1 to 6" }
        return words[dice.fold(0) { index, die -> index * 6 + die - 1 }]
    }

    fun passphrase(rolls: List<List<Int>>): String = rolls.joinToString(SEPARATOR, transform = ::word)

    fun bits(wordCount: Int): Double = wordCount * BITS_PER_WORD
}
