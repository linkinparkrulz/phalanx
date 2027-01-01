package app.phalanx.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import app.phalanx.Route
import app.phalanx.designsystem.AddWordButton
import app.phalanx.designsystem.AppCard
import app.phalanx.designsystem.AppColors
import app.phalanx.designsystem.AppIcons
import app.phalanx.designsystem.BodyText
import app.phalanx.designsystem.CheckRow
import app.phalanx.designsystem.DetailRow
import app.phalanx.designsystem.DiceEntry
import app.phalanx.designsystem.NavigationRow
import app.phalanx.designsystem.PassphraseModel
import app.phalanx.designsystem.PassphraseStep
import app.phalanx.designsystem.PrimaryButton
import app.phalanx.designsystem.RolledPassphrase
import app.phalanx.designsystem.RowDivider
import app.phalanx.designsystem.SecondaryButton
import app.phalanx.designsystem.SecureTextField
import app.phalanx.designsystem.StatusBanner
import app.phalanx.designsystem.Tone
import app.phalanx.model.SetupPath

/** Keeps the dice while the phone is turned. */
class PassphraseHolder : ViewModel() {
    val model = PassphraseModel()
}

/** Rolls a BIP39 passphrase with real dice, one word at a time, following Ashigaru Desktop. */
@Composable
fun PassphraseScreen(ui: Ui, isOnboarding: Boolean, model: PassphraseModel = viewModel<PassphraseHolder>().model) {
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
    DetailScreen(
        ui,
        model.wordTitle,
        back,
        mainAction = { AddWordButton(model) },
    ) {
        DiceEntry(model)
    }
}

@Composable
private fun ReviewPassphrase(
    ui: Ui, model: PassphraseModel, isOnboarding: Boolean, back: () -> Unit, finish: () -> Unit,
) = DetailScreen(ui, "Your passphrase", back) {
    var hasWritten by remember { mutableStateOf(false) }
    RolledPassphrase(model.rolls)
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
