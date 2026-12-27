package app.phalanx.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import app.phalanx.Route
import app.phalanx.designsystem.AppCard
import app.phalanx.designsystem.AppColors
import app.phalanx.designsystem.AppIcons
import app.phalanx.designsystem.AppType
import app.phalanx.designsystem.BodyText
import app.phalanx.designsystem.CheckRow
import app.phalanx.designsystem.DetailRow
import app.phalanx.designsystem.DicePad
import app.phalanx.designsystem.DiceSlots
import app.phalanx.designsystem.DiceWordCard
import app.phalanx.designsystem.NavigationRow
import app.phalanx.designsystem.PrimaryButton
import app.phalanx.designsystem.RowDivider
import app.phalanx.designsystem.SecondaryButton
import app.phalanx.designsystem.SecureTextField
import app.phalanx.designsystem.StatusBanner
import app.phalanx.designsystem.Tone
import app.phalanx.model.Diceware
import app.phalanx.model.SetupPath
import java.util.Locale
import kotlin.math.roundToInt

enum class PassphraseStep { AskForDice, NoDice, Roll, Review }

/**
 * The dice entered so far. They are the secret, so they stay in memory only: this survives turning
 * the phone, but is never written to saved state, logs or the clipboard, and ends with the screen.
 */
class PassphraseModel : ViewModel() {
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

/** Rolls a BIP39 passphrase with real dice, one word at a time, following Ashigaru Desktop. */
@Composable
fun PassphraseScreen(ui: Ui, isOnboarding: Boolean, model: PassphraseModel = viewModel()) {
    val back = { if (!model.back()) ui.back() }
    val finish = { if (isOnboarding) ui.replace(Route.ChooseDojo(SetupPath.Create)) else ui.back() }
    BackHandler(model.step != PassphraseStep.AskForDice) { back() }
    when (model.step) {
        PassphraseStep.AskForDice -> AskForDice(ui, model, back)
        PassphraseStep.NoDice -> NoDice(ui, back, finish)
        PassphraseStep.Roll -> RollWord(ui, model, back)
        PassphraseStep.Review -> ReviewPassphrase(ui, model, isOnboarding, back, finish)
    }
}

@Composable
private fun PracticeOnly() = StatusBanner(
    "Practice only", "This is a demo and can't protect a passphrase. Roll a new one for a real wallet.", Tone.Warning,
)

@Composable
private fun AskForDice(ui: Ui, model: PassphraseModel, back: () -> Unit) = DetailScreen(ui, "A passphrase, not a password", back) {
    BodyText(
        "A password is a single word, too short to protect your wallet. A passphrase is several words, " +
            "and the strongest way to choose them is to roll real dice.",
    )
    BodyText("You need it together with your recovery words to restore your wallet. It also opens your backup file.")
    PracticeOnly()
    BodyText("Do you have dice handy?", color = AppColors.TextPrimary)
    AppCard {
        NavigationRow("Yes, I have dice", "Roll your own passphrase, the most secure option", AppIcons.Dice, onClick = model::begin)
        RowDivider()
        NavigationRow("No, I don't have dice", "Come back with dice, or type a passphrase", AppIcons.Edit, onClick = model::skipDice)
    }
}

@Composable
private fun NoDice(ui: Ui, back: () -> Unit, finish: () -> Unit) = DetailScreen(ui, "No dice?", back) {
    BodyText("Dice give you the strongest passphrase. You can stop here and come back once you have some. One die is enough if you roll it five times for each word.")
    SecondaryButton("Wait until I have dice", ui.back)
    BodyText("Or type your own. Make it long, with several unrelated words.")
    SecureTextField(rememberTextFieldState(), "Passphrase", enabled = false, support = "Typing is turned off in the demo")
    PrimaryButton("Use a sample passphrase", finish)
}

@Composable
private fun RollWord(ui: Ui, model: PassphraseModel, back: () -> Unit) {
    val number = model.rolls.size + 1
    DetailScreen(
        ui,
        if (number <= Diceware.MIN_WORDS) "Word $number of ${Diceware.MIN_WORDS}" else "Word $number",
        back,
        mainAction = { PrimaryButton("Add word", model::addWord, enabled = model.word != null) },
    ) {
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
}

@Composable
private fun ReviewPassphrase(
    ui: Ui, model: PassphraseModel, isOnboarding: Boolean, back: () -> Unit, finish: () -> Unit,
) = DetailScreen(ui, "Your passphrase", back) {
    var hasWritten by remember { mutableStateOf(false) }
    val count = model.rolls.size
    BodyText("$count words, ${Diceware.bits(count).roundToInt()} bits of entropy")
    val columns = if (LocalDensity.current.fontScale > 1.3f) 1 else 2
    model.rolls.withIndex().chunked(columns).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            row.forEach { (index, dice) -> DiceWordCard(index + 1, dice, Diceware.word(dice), Modifier.weight(1f)) }
            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
    PassphraseText(model.rolls)
    AppCard { DetailRow("Master fingerprint", "sample", technical = true) }
    StatusBanner(
        "Write both down now, exactly as shown",
        "The dashes are part of the passphrase. The app can't show it again, and without it the Bitcoin is lost. " +
            "The fingerprint tells you later whether you typed it correctly.",
        Tone.Warning,
    )
    PracticeOnly()
    AppCard { CheckRow("I wrote the passphrase down", "With its dashes, and the fingerprint", hasWritten, { hasWritten = it }) }
    SecondaryButton("Add another word", model::rollAnother, icon = AppIcons.Add)
    PrimaryButton(if (isOnboarding) "Continue" else "Finish", finish, enabled = hasWritten)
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
