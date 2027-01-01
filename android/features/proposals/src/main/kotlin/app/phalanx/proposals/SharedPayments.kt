package app.phalanx.proposals

import app.phalanx.collaboration.CollaborationManager
import app.phalanx.collaboration.CollaborationSession
import app.phalanx.collaboration.ParticipantId
import app.phalanx.collaboration.SessionId
import app.phalanx.dojo.Dojo
import app.phalanx.dojo.DojoException
import app.phalanx.dojo.Problem
import app.phalanx.dojo.SignedTransaction
import app.phalanx.signer.Answer
import app.phalanx.signer.Chain
import app.phalanx.signer.Coin
import app.phalanx.signer.Event
import app.phalanx.signer.OpenVaults
import app.phalanx.signer.OutputOwner
import app.phalanx.signer.Payment
import app.phalanx.signer.Proposal
import app.phalanx.signer.Quote
import app.phalanx.signer.Stage
import app.phalanx.signer.Vault
import app.phalanx.signer.VaultException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException
import java.util.Base64
import kotlin.time.Duration.Companion.seconds

/** One proposed payment, as this phone sees it. Everything in [proposal] comes from the bytes that get signed. */
data class SharedPayment(
    val proposal: Proposal,
    /** I proposed it, so its approvals come to this phone, and this phone sends it. */
    val isMine: Boolean,
    /** Who said that it was sent. */
    val sentBy: ParticipantId? = null,
    /** Its change would go so far ahead that wallets might not find it again. */
    val isChangeFar: Boolean = false,
) {
    val stage = when {
        sentBy != null -> PaymentStage.SENT
        proposal.signedTx != null -> PaymentStage.SIGNED
        proposal.myAnswer == Answer.WITHDRAWN -> PaymentStage.WITHDRAWN
        proposal.myAnswer == Answer.REFUSED || proposal.refusedBy.isNotEmpty() -> PaymentStage.REFUSED
        proposal.myAnswer == Answer.NOT_YET -> PaymentStage.ASKS_ME
        else -> PaymentStage.WAITING
    }

    /** To anyone but the wallet itself. */
    val paid get() = proposal.outputs.filter { it.owner == OutputOwner.SomeoneElse }.sumOf { it.sats.toLong() }
}

enum class PaymentStage {
    ASKS_ME,

    /** I approved, and it isn't sent yet. */
    WAITING,

    /** Everyone approved. Only the proposer's phone gets this far, and has to send it. */
    SIGNED,
    SENT,
    REFUSED,
    WITHDRAWN,
}

data class SharedWallet(
    val payments: List<SharedPayment> = emptyList(),
    /** Null until a Dojo was asked. */
    val coins: Coins? = null,
    /** Why this phone can't use its share, or didn't act on something that arrived. */
    val problem: String? = null,
    /** This phone came back from a backup, and not enough people have accepted it to approve payments. */
    val isLinking: Boolean = false,
    /** Compared by voice with whoever has to accept this phone. Null once nobody has to. */
    val myPhoneCode: String? = null,
    /** The same for people who came back on a new phone that I haven't accepted, by payment code. */
    val newPhones: Map<String, String> = emptyMap(),
)

/** What someone wants to pay. [signers] are payment codes, as many as the wallet needs. */
data class Draft(val to: String, val sats: Long, val feeRate: Long, val signers: List<String>)

/** A [Draft] with coins chosen, for its owner to look at before anyone else hears of it. */
data class Offer(val payment: Payment, val quote: Quote)

/** Something the person using the app can do something about. [message] is written for them. */
class PaymentProblem(override val message: String) : Exception(message)

/**
 * Pays from finished wallets. It carries letters between a wallet's session and this phone's [Vault], which checks every
 * proposal, signs, and proves the finished transaction. Nothing is signed unless [approve] or [propose] is called.
 */
class SharedPayments(private val manager: CollaborationManager, private val vaults: OpenVaults) {
    private val state = MutableStateFlow<Map<SessionId, SharedWallet>>(emptyMap())
    val wallets = state.asStateFlow()

    /** The last letter to each person, by session and contact, so that the same one isn't sent twice. */
    private val sent = mutableMapOf<Pair<SessionId, String>, ByteArray>()

    /** Counts up to have every session looked at again. */
    private val looks = MutableStateFlow(0)

    /** Works on every finished wallet until it is cancelled. It needs no connection itself. */
    suspend fun run(): Unit = try {
        coroutineScope {
            combine(manager.sessions, looks) { sessions, _ -> sessions }.collect { sessions ->
                state.update { it.filterKeys { id -> sessions.any { session -> session.id == id } } }
                val isDone = sessions.map { attempt(it.id) }.all { it }
                if (!isDone) launch {
                    delay(RETRY_AFTER)
                    looks.update { it + 1 }
                }
            }
        }
    } finally {
        vaults.closeAll()
    }

    /** Asks [bitcoin] for the wallet's coins. Its owner then knows which addresses belong together. [reached] is from earlier looks. */
    suspend fun refresh(id: SessionId, bitcoin: Bitcoin, reached: Reach = Reach()) {
        suspend fun look(chain: Chain) = scan(chain, bitcoin, if (chain == Chain.RECEIVE) reached.receive else reached.change) { range -> using(id) { vault, _ -> range.map { vault.address(chain, it) } } }
        val (receive, change) = try {
            look(Chain.RECEIVE) to look(Chain.CHANGE)
        } catch (e: IncompleteAnswer) {
            throw PaymentProblem(if (e.isPaid) "The Dojo knows of a payment to this wallet, but hasn't loaded it. Choose another Dojo, or try again later." else "The Dojo can't look up every address right now, so the balance isn't known. Try again later, or choose another Dojo.")
        } catch (e: DojoException) {
            if (e.problem != Problem.TimedOut) throw e
            throw PaymentProblem("The Dojo took too long to look up the addresses, so the balance isn't known. Its index may be off. Choose another Dojo, or try again later.")
        }
        val feeRate = bitcoin.feeRate().coerceAtMost(MAX_FEE_RATE)
        using(id) { vault, session ->
            val coins = Coins(receive.coins + change.coins, receive.next, change.next, vault.address(Chain.RECEIVE, receive.next), feeRate, receive.missesPast || change.missesPast, history(receive.movements + change.movements), receive.missesHistory || change.missesHistory)
            show(id) { it.copy(coins = coins, problem = null) }
            show(session, vault)
        }
    }

    /** Chooses coins for [draft] and works out the fee. Saves and sends nothing. */
    suspend fun offer(id: SessionId, draft: Draft): Offer = using(id) { vault, _ ->
        val coins = state.value[id]?.coins ?: throw PaymentProblem("Look up the wallet's coins first.")
        if (draft.feeRate !in 1..MAX_FEE_RATE) throw PaymentProblem("Choose a fee between 1 and $MAX_FEE_RATE sats per vByte.")
        if (draft.sats <= 0) throw PaymentProblem("Enter an amount.")
        val to = Dojo.address(draft.to) ?: throw PaymentProblem("This isn't a testnet address.")
        val proposals = vault.proposals()
        val taken = proposals.filter { it.isOpen }.flatMap { it.coins }.map { it.place }.toSet()
        val free = coins.list.filter { it.coin.place !in taken }
        // The biggest first, so that as few as possible are needed.
        val usable = free.filter { it.isSpendable }.map { it.coin }.sortedByDescending { it.sats }
        for (count in 1..minOf(usable.size, MAX_COINS)) {
            val payment = Payment(usable.take(count), to, draft.sats.toULong(), draft.feeRate.toULong(), changeIndex(coins, proposals), draft.signers)
            try {
                return@using Offer(payment, vault.quote(payment))
            } catch (_: VaultException.NotEnough) {
                // One more coin may do.
            }
        }
        throw PaymentProblem(
            when {
                usable.size > MAX_COINS -> "This needs more than $MAX_COINS coins, the most that one payment can use. Send a smaller amount."
                free.size > usable.size -> "There isn't enough for this and the fee yet. Some of the coins still wait for their first confirmation."
                taken.isNotEmpty() -> "There isn't enough for this and the fee. Some of the coins are in another payment."
                else -> "There isn't enough for this and the fee."
            },
        )
    }

    /** Asks the signers to approve [offer]. If I'm one of them, this is also my approval, so call it only after I looked at it. */
    suspend fun propose(id: SessionId, offer: Offer): String = using(id) { vault, session ->
        val open = vault.proposals().filter { it.isOpen }
        if (open.count { it.proposer == session.self.value && it.signedTx == null } >= MAX_OPEN) {
            throw PaymentProblem("You already have $MAX_OPEN payments waiting for approval. Cancel one, or wait for the others to answer.")
        }
        if (open.flatMap { it.coins }.any { coin -> offer.payment.coins.any { it.place == coin.place } }) {
            throw PaymentProblem("Another payment uses these coins by now. Start again.")
        }
        val proposal = vault.propose(offer.payment)
        // Exactly what I looked at, or nothing.
        val made = vault.proposals().single { it.id == proposal }
        val paid = made.outputs.firstOrNull()
        val change = made.outputs.drop(1)
        val isSame = made.feeSats == offer.quote.feeSats && paid?.address == offer.payment.to && paid.sats == offer.payment.sats &&
            change.sumOf { it.sats } == offer.quote.changeSats && change.all { it.owner == OutputOwner.Change(offer.payment.changeIndex) }
        if (!isSame) {
            vault.cancel(proposal)
            step(session, vault)
            throw PaymentProblem("The payment came out different from what you looked at, so it was cancelled.")
        }
        if (session.self.value in offer.payment.signers) vault.approve(proposal)
        step(session, vault)
        proposal
    }

    /** Signs. Call it only after the owner looked at this very proposal. */
    suspend fun approve(id: SessionId, proposal: String) = answer(id) { it.approve(proposal) }

    suspend fun refuse(id: SessionId, proposal: String) = answer(id) { it.refuse(proposal) }

    /** Withdraws my own proposal. Too late once everyone has approved. */
    suspend fun cancel(id: SessionId, proposal: String) = answer(id) { it.cancel(proposal) }

    /** Hides a payment that is over. */
    suspend fun forget(id: SessionId, proposal: String) = answer(id) { it.forget(proposal) }

    /**
     * Uses [person]'s new phone from now on, and never their old one again. Call it only after the owner compared [code] with
     * that person by voice: whoever holds the new phone is asked to approve payments. Open payments with the old one end.
     */
    suspend fun acceptPhone(id: SessionId, person: ParticipantId, code: String) = using(id) { vault, session ->
        val device = session.newPhones[person] ?: return@using
        if (vault.phoneCode(person.value, device) != code) throw PaymentProblem("The code has changed. Compare it again.")
        // Already so if the app stopped before the next line.
        if (vault.status().plan?.members?.single { it.contact == person.value }?.device != device) vault.replacePhone(person.value, device)
        sent -= id to person.value
        manager.acceptPhone(id, person, device)
        session(id)?.let { step(it, vault) }
    }

    private suspend fun answer(id: SessionId, action: (Vault) -> Unit) = using(id) { vault, session ->
        try {
            action(vault)
        } catch (_: VaultException.NoSuchProposal) {
            step(session, vault)
            throw PaymentProblem("This payment has changed meanwhile. Look at it again.")
        }
        step(session, vault)
    }

    /** Sends my payment once everybody has approved it, and tells the others. It can be tried again. */
    suspend fun send(id: SessionId, proposal: String, bitcoin: Bitcoin) {
        val transaction = using(id) { vault, _ ->
            val signed = vault.proposals().find { it.id == proposal }
            val text = signed?.signedTx ?: throw PaymentProblem("Not everyone has approved this payment yet.")
            SignedTransaction.read(text)?.takeIf { it.txid == signed.txid } ?: throw PaymentProblem("The signed payment is damaged.")
        }
        bitcoin.broadcast(transaction)
        manager.announce(id, transaction.txid)
    }

    /** False if something couldn't be saved, and it should be tried again. */
    private suspend fun attempt(id: SessionId): Boolean = try {
        // The list may be older than what an earlier step changed, and the wallet may be gone.
        if (session(id) != null) using(id) { vault, session -> step(session, vault) }
        true
    } catch (e: PaymentProblem) {
        show(id) { it.copy(problem = e.message) }
        true
    } catch (_: IOException) {
        false
    }

    private suspend fun step(session: CollaborationSession, vault: Vault) {
        // What was there when this began may have been taken since.
        val letters = session(session.id)?.letters.orEmpty()
        val refusals = letters.mapNotNull { letter ->
            try {
                vault.receive(letter.from.value, Base64.getDecoder().decode(letter.content))
                null
            } catch (e: VaultException.Refused) {
                // One of us has a new phone that the other hasn't accepted yet. Everything in it comes again afterwards.
                (letter.from to e.reason).takeUnless { session.isApart(letter.from) }
            } catch (_: IllegalArgumentException) {
                letter.from to "it can't be read"
            }
        }
        val notices = refusals.map { (person, reason) -> ignored(person.value, reason) } + vault.takeEvents().mapNotNull { event ->
            when (event) {
                is Event.MessageRefused -> ignored(event.contact, event.reason)
                // My approval is out, so this is only what they say. It stays in the list as approved.
                is Event.Withdrawn -> "${event.contact} cancelled a payment that you had approved.".takeIf {
                    vault.proposals().any { it.id == event.id && it.myAnswer == Answer.APPROVED }
                }
                else -> null
            }
        }
        notices.lastOrNull()?.let { notice -> show(session.id) { it.copy(problem = notice) } }
        val answers = session.others.filterNot(session::isApart).mapNotNull { person ->
            val bytes = vault.letterFor(person.value)?.bytes ?: return@mapNotNull null
            if (sent[session.id to person.value].contentEquals(bytes)) null else person to bytes
        }.toMap()
        if (answers.isNotEmpty() || letters.isNotEmpty()) {
            manager.exchange(session.id, letters.map { it.id }.toSet(), answers)
            for ((person, bytes) in answers) sent[session.id to person.value] = bytes
        }
        show(session, vault)
    }

    private fun show(session: CollaborationSession, vault: Vault) {
        val broadcasts = session(session.id)?.broadcasts.orEmpty()
        val proposals = vault.proposals()
        val status = vault.status()
        val current = session(session.id) ?: session
        val myCode = if (current.awaiting.isEmpty()) null else vault.phoneCode(session.self.value, status.device)
        val newPhones = current.newPhones.mapNotNull { (person, device) ->
            try {
                person.value to vault.phoneCode(person.value, device)
            } catch (_: VaultException.Invalid) {
                // Not a key at all.
                null
            }
        }.toMap()
        show(session.id) { wallet ->
            // This phone may never have asked a Dojo. The coins in front of it then show how far the wallet is.
            val known = maxOf(wallet.coins?.nextChange ?: 0u, proposals.flatMap { it.coins }.filter { it.chain == Chain.CHANGE }.maxOfOrNull { it.index + 1u } ?: 0u)
            val payments = proposals.map { proposal ->
                val change = proposal.outputs.mapNotNull { (it.owner as? OutputOwner.Change)?.index }
                SharedPayment(proposal, proposal.proposer == session.self.value, broadcasts[proposal.txid], change.any { it >= known + GAP })
            }
            wallet.copy(payments = payments.sortedBy { it.stage }, isLinking = status.stage != Stage.Ready, myPhoneCode = myCode, newPhones = newPhones)
        }
    }

    private fun show(id: SessionId, change: (SharedWallet) -> SharedWallet) = state.update { it + (id to change(it[id] ?: SharedWallet())) }

    private fun session(id: SessionId) = manager.sessions.value.find { it.id == id && it.canPay && it.id.value in vaults.names() }

    /** Everything that needs the vault. If the vault can't go on, it is closed, and the next time opens it from what was saved. */
    private suspend fun <T> using(id: SessionId, action: suspend (Vault, CollaborationSession) -> T): T = vaults.exclusive {
        val session = session(id) ?: throw PaymentProblem("This wallet isn't on this phone any more.")
        try {
            action(vaults.open(id.value), session)
        } catch (e: VaultException.InUse) {
            // An earlier screen of the app hasn't closed it yet. That passes.
            throw IOException("The wallet is still open elsewhere", e)
        } catch (e: VaultException.Invalid) {
            throw PaymentProblem(sentence(e.reason))
        } catch (e: VaultException.Refused) {
            throw PaymentProblem(sentence(e.reason))
        } catch (e: VaultException) {
            vaults.close(id.value)
            sent.keys.removeAll { it.first == id }
            throw when (e) {
                is VaultException.Closed, is VaultException.Storage -> IOException("The wallet was closed after a problem", e)
                is VaultException.OldCopy -> PaymentProblem("This phone's copy of the wallet is an old one, or its key is gone. It can't sign.")
                else -> PaymentProblem(sentence(e.message ?: e.javaClass.simpleName))
            }
        }
    }

    private companion object {
        val RETRY_AFTER = 3.seconds

        /** The signing library's own limits: coins in a payment, and open proposals from one member. */
        const val MAX_COINS = 30
        const val MAX_OPEN = 3

        /** Far above any real one, to catch a slip of the finger. */
        const val MAX_FEE_RATE = 1000L

        val Coin.place get() = txid to vout

        /** Someone could still send it. */
        val Proposal.isOpen get() = myAnswer != Answer.REFUSED && myAnswer != Answer.WITHDRAWN

        /** One that no other payment uses, so that two payments can't be linked by it. */
        fun changeIndex(coins: Coins, proposals: List<Proposal>): UInt {
            val taken = proposals.flatMap { it.outputs }.mapNotNull { (it.owner as? OutputOwner.Change)?.index }.toSet()
            return generateSequence(coins.nextChange) { it + 1u }.first { it !in taken }
        }

        fun ignored(person: String, reason: String) = "This phone ignored something that $person sent: $reason"

        fun sentence(reason: String) = reason.replaceFirstChar { it.uppercase() }.trimEnd('.') + "."
    }
}
