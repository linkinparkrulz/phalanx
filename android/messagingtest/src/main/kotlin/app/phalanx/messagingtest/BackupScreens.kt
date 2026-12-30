package app.phalanx.messagingtest

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.KeyboardType
import app.phalanx.collaboration.CollaborationSession
import app.phalanx.collaboration.ParticipantId
import app.phalanx.designsystem.AppIcons
import app.phalanx.designsystem.AppTextField
import app.phalanx.designsystem.BodyText
import app.phalanx.designsystem.DetailRow
import app.phalanx.designsystem.LoadingState
import app.phalanx.designsystem.PrimaryButton
import app.phalanx.designsystem.SecondaryButton
import app.phalanx.designsystem.Section
import app.phalanx.designsystem.StatusBanner
import app.phalanx.designsystem.Tone
import app.phalanx.phone.Page
import app.phalanx.phone.Screen
import java.text.DateFormat
import java.util.Date

/** Shorter passwords can be guessed by someone who has the file. Six dice words with dashes have at least 23 characters. */
private const val STRONG = 16

private fun date(time: Long) = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(time))

private fun names(sessions: List<CollaborationSession>) = and(sessions.map { it.terms.walletName })

private fun and(all: List<String>) = if (all.size < 2) all.joinToString() else all.dropLast(1).joinToString() + " and " + all.last()

internal fun backupText(screen: Screen) = when {
    screen.unsaved.isNotEmpty() -> if (screen.savedAt == null) "None yet" else "A new one is needed"
    screen.savedAt != null -> "Made ${screen.savedAt?.let(::date)}"
    else -> "Needed once you have a wallet"
}

@Composable
internal fun UnsavedBanner(screen: Screen, actions: Actions) {
    val unsaved = screen.unsaved.ifEmpty { return }
    val text = if (unsaved.any { it.id.value !in screen.saved }) "If this phone is lost, your share of ${names(unsaved)} is gone."
    else "Someone in ${names(unsaved)} has a new phone since your last backup. The old file still works, but is out of date."
    StatusBanner(if (screen.savedAt == null) "You have no backup" else "A new backup is needed", text, Tone.Warning, action = "Back up", onAction = { actions.open(Page.Backup) })
}

@Composable
internal fun ColumnScope.BackupPage(screen: Screen, actions: Actions) {
    BodyText(
        "The backup is one encrypted file, phalanx.txt. It holds your share of each shared wallet, this test identity and your people. " +
            "Your share alone can't spend anything. After each new wallet you need a new backup.",
    )
    if (screen.savedAt != null) {
        Section("Last backup") {
            val held = screen.sessions.filter { it.canPay && it.id.value in screen.saved }
            DetailRow("Made", screen.savedAt?.let(::date).orEmpty())
            DetailRow("Wallets", if (held.isEmpty()) "None" else names(held))
            if (screen.unsaved.isNotEmpty()) DetailRow("Missing or out of date", names(screen.unsaved))
        }
    }
    when {
        screen.isWorking -> LoadingState("Encrypting. This takes a few seconds")
        screen.newBackup != null -> {
            StatusBanner("Now save it", "The backup only counts once it is saved. Keep it somewhere that survives the loss of this phone.", Tone.Info)
            PrimaryButton("Choose where to save it", actions.saveBackup, icon = AppIcons.Document)
        }
        else -> NewBackup(screen, actions)
    }
}

@Composable
private fun NewBackup(screen: Screen, actions: Actions) {
    var isChanging by rememberSaveable { mutableStateOf(false) }
    if (screen.hasBackupPassword && !isChanging) {
        PrimaryButton("Make a new backup", { actions.makeBackup(null) })
        BodyText("It opens with the same password as the last one.")
        SecondaryButton("Use another password", { isChanging = true })
        return
    }
    // Not kept with the rest of the screen, because Android would write it down.
    var password by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    BodyText("In the finished wallet, the passphrase that you roll with dice opens this file. This test app has none, so choose a password.")
    val isShort = password.isNotEmpty() && password.length < STRONG
    AppTextField(
        password, { password = it }, "Password", keyboardType = KeyboardType.Password, technical = true,
        support = if (isShort) "This is short. Someone who gets the file could guess it." else "Six random words are good. Nobody can reset it.",
    )
    AppTextField(
        again, { again = it }, "The same password again", keyboardType = KeyboardType.Password, technical = true,
        error = "The two are different.".takeIf { !password.startsWith(again) },
    )
    PrimaryButton("Make the backup", { actions.makeBackup(password) }, enabled = password.isNotEmpty() && password == again)
}

@Composable
internal fun ColumnScope.RestorePage(screen: Screen, actions: Actions) {
    BodyText(
        "This brings back your test identity, your people and your share of each shared wallet. This phone gets new keys, so the others " +
            "have to accept it before you can approve payments.",
    )
    StatusBanner(
        "Is the old app still there?",
        "Delete it first, or messages for this phone get lost. If someone else may have it, move the coins to a new wallet afterwards: restoring doesn't switch off the lost share.",
        Tone.Warning,
    )
    var password by remember { mutableStateOf("") }
    if (screen.isWorking) {
        LoadingState("Opening the backup. This takes a few seconds")
    } else if (screen.chosenBackup == null) {
        PrimaryButton("Choose the backup file", actions.openBackup, icon = AppIcons.Document)
    } else {
        AppTextField(password, { password = it }, "The backup's password", keyboardType = KeyboardType.Password, technical = true)
        PrimaryButton("Restore", { actions.restore(password) }, enabled = password.isNotEmpty())
        SecondaryButton("Choose another file", actions.openBackup)
    }
}

/** Everything about new phones: mine that others have to accept, and theirs that I do. */
@Composable
internal fun ColumnScope.PhonesSection(session: CollaborationSession, screen: Screen, actions: Actions) {
    val wallet = screen.payments[session.id] ?: return
    for ((person, code) in wallet.newPhones) {
        val name = screen.title(ParticipantId(person), session)
        StatusBanner(
            "$name came back on a new phone", "Call or meet $name and compare the code. Someone who has $name's backup or lost phone could be asking instead.", Tone.Warning,
        )
        Section("$name's new phone") { DetailRow("Code", code, technical = true) }
        PrimaryButton("It's the same code. Accept", { actions.acceptPhone(session.id, person, code) })
        BodyText("If it's different, don't accept. Accepting ends open payments with $name's old phone, and this phone never listens to that one again.")
    }
    val code = wallet.myPhoneCode ?: return
    val waiting = and(session.awaiting.map { screen.title(it, session) })
    val isOne = session.awaiting.size == 1
    if (wallet.isLinking) {
        val needed = session.terms.threshold - 1
        StatusBanner("This phone can't approve payments yet", "${if (needed == 1) "Someone else has" else "$needed others have"} to accept it first. You can already see the coins.", Tone.Pending)
    } else {
        StatusBanner("$waiting ${if (isOne) "hasn't" else "haven't"} accepted this phone yet", "You can pay together with the others.", Tone.Info)
    }
    Section("This phone") { DetailRow("Code", code, technical = true) }
    BodyText("$waiting ${if (isOne) "sees" else "see"} the same code on this wallet's page, in version 0.5 or newer. Compare it in a call or in person. Everyone needs the app open.")
}
