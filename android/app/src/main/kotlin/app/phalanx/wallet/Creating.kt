package app.phalanx.wallet

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.phalanx.collaboration.WalletTerms
import app.phalanx.designsystem.AppCard
import app.phalanx.designsystem.AppIcons
import app.phalanx.designsystem.AppTextField
import app.phalanx.designsystem.BodyText
import app.phalanx.designsystem.CheckRow
import app.phalanx.designsystem.ChoiceRow
import app.phalanx.designsystem.DetailRow
import app.phalanx.designsystem.DividedRows
import app.phalanx.designsystem.EmptyState
import app.phalanx.designsystem.NavigationRow
import app.phalanx.designsystem.PrimaryButton
import app.phalanx.designsystem.RowDivider
import app.phalanx.designsystem.Section
import app.phalanx.phone.InvitedByNameBanner
import app.phalanx.phone.Page
import app.phalanx.phone.detail

private enum class Step { Name, Approval, People, Review }

private fun explain(needed: Int, all: Int) = when {
    needed == all -> "Both of you must approve. If either share and its backup are lost, so are the coins."
    all - needed == 1 -> "Any two of three approve. One person can be away or lose their phone."
    else -> "Any $needed of $all approve. Up to ${all - needed} people can be away."
}

@Composable
fun CreateWalletScreen(ui: Ui) {
    val contacts = ui.screen.contacts
    var step by rememberSaveable { mutableStateOf(Step.Name) }
    var name by rememberSaveable { mutableStateOf("") }
    var size by rememberSaveable { mutableStateOf(1) }
    var picked by rememberSaveable { mutableStateOf(listOf<String>()) }
    var understands by rememberSaveable { mutableStateOf(false) }
    val (threshold, count) = WalletTerms.SIZES[size]
    // Someone can be removed while this is open.
    val chosen = picked.filter { code -> contacts.any { it.code == code } }
    val goBack = { if (step == Step.Name) ui.actions.back() else step = Step.entries[step.ordinal - 1] }
    val goOn = { step = Step.entries[step.ordinal + 1] }

    BackHandler(step != Step.Name) { goBack() }
    DetailScreen(ui, "Create a shared wallet", onBack = { goBack() }) {
        BodyText("Step ${step.ordinal + 1} of ${Step.entries.size}")
        when (step) {
            Step.Name -> {
                AppTextField(name, { name = it }, "Wallet name", support = "Everyone you invite sees it.")
                PrimaryButton("Continue", goOn, enabled = WalletTerms.isNameValid(name.trim()))
            }
            Step.Approval -> {
                BodyText("How many people must approve a payment? This can't be changed later.")
                AppCard {
                    DividedRows(WalletTerms.SIZES.withIndex().toList()) { (index, option) ->
                        ChoiceRow("${option.first}-of-${option.second}", explain(option.first, option.second), index == size) {
                            size = index
                            picked = picked.take(option.second - 1)
                        }
                    }
                }
                PrimaryButton("Continue", goOn)
            }
            Step.People -> {
                BodyText("Choose ${if (count == 2) "one other person" else "${count - 1} other people"}. ${chosen.size} chosen.")
                AppCard {
                    if (contacts.isEmpty()) EmptyState(AppIcons.People, "Nobody to invite yet", "Add the people you want to share a wallet with.")
                    DividedRows(contacts) { person ->
                        CheckRow(
                            person.name, ui.screen.detail(person), person.code in chosen,
                            { picked = if (it) chosen + person.code else chosen - person.code },
                            enabled = person.code in chosen || chosen.size < count - 1, paymentCode = person.code,
                        )
                    }
                    if (contacts.isNotEmpty()) RowDivider()
                    NavigationRow("Add a person", "With their card or PayNym", AppIcons.Add) { ui.open(Page.AddPerson) }
                }
                InvitedByNameBanner(ui.screen, chosen)
                PrimaryButton("Continue", goOn, enabled = chosen.size == count - 1)
            }
            Step.Review -> {
                AppCard {
                    DetailRow("Name", name.trim())
                    RowDivider()
                    DetailRow("Approval", "$threshold-of-$count. ${explain(threshold, count)}")
                    RowDivider()
                    DetailRow("Network", "Testnet4")
                }
                Section("With you in this wallet") {
                    DividedRows(contacts.filter { it.code in chosen }) { person ->
                        NavigationRow(person.name, ui.screen.detail(person), paymentCode = person.code) { ui.open(Page.Person(person)) }
                    }
                }
                AppCard {
                    CheckRow("I know how recovery works", "At least $threshold of you must keep your share or its backup", understands, { understands = it })
                }
                PrimaryButton("Send invitations", { ui.actions.createWallet(name, threshold, chosen) }, enabled = understands && chosen.size == count - 1)
                BodyText("Everyone has to open the app at the same time. At the end you compare a code with each other, in a call or in person.")
            }
        }
    }
}
