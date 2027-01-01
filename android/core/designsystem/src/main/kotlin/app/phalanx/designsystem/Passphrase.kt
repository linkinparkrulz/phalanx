package app.phalanx.designsystem

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import app.phalanx.model.Diceware
import java.util.Locale
import kotlin.math.roundToInt

enum class PassphraseStep { AskForDice, NoDice, Roll, Review }

/**
 * The dice entered so far. They are the secret, so they stay in memory only: an app keeps
 * this while the phone is turned, but never writes it to saved state, logs or the clipboard.
 */
class PassphraseModel {
    var step by mutableStateOf(PassphraseStep.AskForDice)
        private set

    /** The dice for each finished word. */
    var rolls by mutableStateOf(emptyList<List<Int>>())
        private set

    /** The dice for the word being rolled. */
    var dice by mutableStateOf(noDice)
        private set
    var selected by mutableIntStateOf(0)
        private set

    val wordTitle get() = (rolls.size + 1).let { if (it <= Diceware.MIN_WORDS) "Word $it of ${Diceware.MIN_WORDS}" else "Word $it" }
    val word: String? get() = finishedRoll()?.let(Diceware::word)

    fun begin() = startWord()

    fun skipDice() {
        step = PassphraseStep.NoDice
    }

    fun select(index: Int) {
        selected = index
    }

    /** Fills the selected die and moves on to the next empty one. */
    fun enter(value: Int) {
        dice = dice.toMutableList().also { it[selected] = value }
        val order = (1..dice.size).map { (selected + it) % dice.size }
        selected = order.firstOrNull { dice[it] == null } ?: selected
    }

    fun addWord() {
        val roll = finishedRoll() ?: return
        rolls = rolls + listOf(roll)
        if (rolls.size < Diceware.MIN_WORDS) startWord() else step = PassphraseStep.Review
    }

    fun rollAnother() = startWord()

    /** Goes back one step. Returns false when there is nothing to go back to. */
    fun back(): Boolean {
        when {
            step == PassphraseStep.AskForDice -> return false
            step == PassphraseStep.NoDice || rolls.isEmpty() -> {
                dice = noDice
                step = PassphraseStep.AskForDice
            }
            // Changed their mind about an extra word.
            step == PassphraseStep.Roll && rolls.size >= Diceware.MIN_WORDS -> step = PassphraseStep.Review
            else -> {
                dice = rolls.last()
                selected = 0
                rolls = rolls.dropLast(1)
                step = PassphraseStep.Roll
            }
        }
        return true
    }

    private fun finishedRoll(): List<Int>? = dice.filterNotNull().takeIf { it.size == Diceware.DICE_PER_WORD }

    private fun startWord() {
        dice = noDice
        selected = 0
        step = PassphraseStep.Roll
    }

    private companion object {
        val noDice = List<Int?>(Diceware.DICE_PER_WORD) { null }
    }
}

@Composable
fun AddWordButton(model: PassphraseModel) = PrimaryButton("Add word", model::addWord, enabled = model.word != null)

/** Where the dice for one word go in. */
@Composable
fun ColumnScope.DiceEntry(model: PassphraseModel) {
    BodyText("Roll five dice and enter them from left to right, as they landed. Don't sort them.")
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        DiceSlots(model.dice, model.selected, model::select)
        Text(
            model.word ?: "—",
            Modifier.semantics {
                liveRegion = LiveRegionMode.Polite
                if (model.word == null) contentDescription = "No word yet"
            },
            style = AppType.mainBalance.copy(fontFamily = AppType.amount.fontFamily),
            color = if (model.word == null) AppColors.TextMuted else AppColors.TextPrimary,
            autoSize = TextAutoSize.StepBased(maxFontSize = AppType.mainBalance.fontSize),
            maxLines = 1,
        )
        DicePad(model::enter)
    }
    BodyText("Each word adds ${String.format(Locale.US, "%.1f", Diceware.BITS_PER_WORD)} bits of entropy. The app never rolls for you.")
}

/** The whole passphrase, with the dice that chose each word. */
@Composable
fun ColumnScope.RolledPassphrase(rolls: List<List<Int>>) {
    val count = rolls.size
    BodyText("$count words, ${Diceware.bits(count).roundToInt()} bits of entropy")
    val columns = if (LocalDensity.current.fontScale > 1.3f) 1 else 2
    rolls.withIndex().chunked(columns).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            row.forEach { (index, dice) -> DiceWordCard(index + 1, dice, Diceware.word(dice), Modifier.weight(1f)) }
            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
    PassphraseText(rolls)
}

/** Breaks lines only between words, so a line end can't be mistaken for part of one. */
@Composable
private fun PassphraseText(rolls: List<List<Int>>) {
    val passphrase = Diceware.passphrase(rolls)
    val style = AppType.amount.copy(fontSize = AppType.walletName.fontSize, lineHeight = AppType.walletName.lineHeight)
    FlowRow(Modifier.fillMaxWidth().clearAndSetSemantics { text = AnnotatedString(passphrase) }) {
        var rest = passphrase
        rolls.forEach { roll ->
            // The word with the dash after it, taken from the passphrase itself.
            val part = rest.take(Diceware.word(roll).length + 1)
            rest = rest.drop(part.length)
            Text(part, style = style, color = AppColors.TextPrimary)
        }
    }
}
