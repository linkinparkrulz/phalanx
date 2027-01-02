package app.phalanx.phone

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.phalanx.designsystem.AppIcons
import app.phalanx.designsystem.AppTextField
import app.phalanx.designsystem.BodyText
import app.phalanx.designsystem.ConfirmationDialog
import app.phalanx.designsystem.DetailRow
import app.phalanx.designsystem.LoadingState
import app.phalanx.designsystem.Pepehash
import app.phalanx.designsystem.PrimaryButton
import app.phalanx.designsystem.QrCode
import app.phalanx.designsystem.SecondaryButton
import app.phalanx.designsystem.Section

@Composable
fun ColumnScope.MyCardPage(screen: Screen, actions: Actions) {
    val me = screen.me ?: return
    BodyText("Send this card to the people you want to share a wallet with, and add theirs. It holds nothing secret.")
    QrCode(me.write(), "QR code of your card", Modifier.align(Alignment.CenterHorizontally))
    BodyText("Someone beside you can scan it, with Add a person in their app.")
    Section("Card") {
        DetailRow("Name", me.name)
        DetailRow("Payment code", me.code.chunked(4).joinToString(" "), technical = true)
        DetailRow("Soroban", me.relay?.let(::relayLabel) ?: "Not chosen yet", technical = me.relay != null)
        screen.meeting?.let { DetailRow("Also looks at", relayLabel(it), technical = true) }
    }
    BodyText("The Soroban on it is where you look for invitations. If you change it, share your card again: the old one only works while the old Soroban does.")
    if (screen.meeting != null) BodyText("Your Soroban isn't on Dojo Bay. So the app also looks at one that is, where people who only know your PayNym can leave an invitation.")
    PrimaryButton("Share my card", { actions.share(me.write()) }, icon = AppIcons.Share)
}

@Composable
fun ColumnScope.AddPersonPage(screen: Screen, actions: Actions) {
    BodyText("On the other phone, open My card and scan its code, or have it sent to you and paste the whole text. That is the surest way, because the card also says where to leave invitations.")
    BodyText("If they have claimed a PayNym, you can write its name instead, with the plus. Their payment code works too.")
    if (!screen.isAsking) ScanButton("Scan their code", "This code is neither a card nor a payment code", ::scannedPerson, actions.addPerson)
    var text by rememberSaveable { mutableStateOf("") }
    AppTextField(text, { text = it }, "Card, +name or payment code", technical = true, singleLine = false)
    if (screen.isAsking) LoadingState(askingText(screen)) else PrimaryButton("Add", { actions.addPerson(text) }, enabled = text.isNotBlank())
}

@Composable
fun ColumnScope.Portrait(code: String) = Pepehash(code, 112.dp, Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp, bottom = 16.dp))

@Composable
fun ColumnScope.FoundPage(card: Card, screen: Screen, actions: Actions) {
    Portrait(card.code)
    Section("From the PayNym directory") {
        DetailRow("PayNym", screen.payNyms[card.code]?.name ?: "None claimed")
        DetailRow("Payment code", card.code.chunked(4).joinToString(" "), technical = true)
    }
    BodyText("Only you can tell whether this is the right person. Compare the payment code with the one on their phone, in a call or in person.")
    if (screen.people.find { it.code == card.code }?.relay == null) {
        BodyText("You can invite them without their card. They need this app: Ashigaru can't show these invitations.")
    }
    PrimaryButton("Add this person", { actions.addFound(card) })
}

@Composable
fun ColumnScope.PersonPage(card: Card, screen: Screen, actions: Actions) {
    val person = screen.contacts.find { it.code == card.code } ?: card
    val name = screen.payNyms[person.code]?.name ?: screen.follows.find { it.code == person.code }?.name
    val isKnown = screen.payNyms[person.code]?.isComplete == true
    val isFollowed = screen.follows.any { it.code == person.code }
    val mine = screen.me?.let { screen.payNyms[it.code]?.name }
    Portrait(person.code)
    Section(person.name) {
        DetailRow("PayNym", name ?: if (isKnown) "None claimed" else "Not looked up yet")
        DetailRow("Soroban", person.relay?.let(::relayLabel) ?: "Unknown", technical = person.relay != null)
        DetailRow("Payment code", person.code.chunked(4).joinToString(" "), technical = true)
    }
    if (person.relay == null) BodyText("An invitation is left at every Soroban on Dojo Bay, because theirs isn't known. With their card it goes only to theirs, so fewer servers see it. They need this app: Ashigaru can't show these invitations.")
    var isConfirming by rememberSaveable { mutableStateOf(false) }
    when {
        screen.isAsking -> LoadingState(askingText(screen))
        isFollowed -> {
            BodyText("Your PayNym follows this one, and anyone can see that.")
            SecondaryButton("Unfollow", { actions.follow(person.code, false) })
        }
        name == null -> if (isKnown) BodyText("Only a claimed PayNym can be followed.")
        mine == null -> {
            BodyText("To follow $name, claim your own PayNym first.")
            SecondaryButton("My PayNym", { actions.open(Page.PayNym) })
        }
        else -> SecondaryButton("Follow", { isConfirming = true })
    }
    PrimaryButton("Create collaborative wallet", { actions.open(Page.NewWallet) })
    if (isConfirming && name != null) {
        ConfirmationDialog(
            title = "Follow $name in public?",
            text = "Anyone can then see in the PayNym directory that $mine follows $name. You can unfollow later, but someone may have seen it by then. It sends no Bitcoin.",
            confirm = "Follow",
            onConfirm = { isConfirming = false; actions.follow(person.code, true) },
            onDismiss = { isConfirming = false },
        )
    }
}

@Composable
fun ColumnScope.PayNymPage(screen: Screen, actions: Actions) {
    val me = screen.me ?: return
    val mine = screen.payNyms[me.code]
    Portrait(me.code)
    Section("My PayNym") {
        DetailRow("Name", mine?.name ?: if (mine == null) "Not looked up yet" else if (mine.isComplete) "Not claimed" else "Unknown. The directory didn't answer")
        if (mine?.name != null) DetailRow("Following", "${screen.follows.size}")
        DetailRow("Payment code", me.code.chunked(4).joinToString(" "), technical = true)
    }
    BodyText("PayNym is a public directory, also used by Ashigaru. It gives each payment code a name and a picture, a pepehash. They help to recognise people, but don't prove who somebody is.")
    if (mine?.name != null) {
        BodyText("Others can add you by this name. Don't let anyone pay it: this app can't receive payments to a PayNym yet.")
        return
    }
    BodyText("Shared wallets work without one. If you claim it, others can add you by name.")
    var isConfirming by rememberSaveable { mutableStateOf(false) }
    if (screen.isAsking) LoadingState(askingText(screen)) else PrimaryButton("Claim my PayNym", { isConfirming = true })
    if (isConfirming) {
        ConfirmationDialog(
            title = "Claim it in public?",
            text = "Anyone can then see your payment code, name and picture, and this app can't remove them again. The directory chooses the name. " +
                "Nobody should send Bitcoin to it, because this app couldn't receive it.",
            confirm = "Claim",
            onConfirm = { isConfirming = false; actions.claimPayNym() },
            onDismiss = { isConfirming = false },
        )
    }
}
