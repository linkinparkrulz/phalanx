package app.phalanx.dojo

import java.io.IOException

/** Why something didn't work, in words for the person using the app. Never holds an address or a key. */
sealed class Problem(val text: String) {
    data object TorOff : Problem("Tor isn't connected. Nothing was sent.")
    data class TorFailed(val reason: String) : Problem("Tor couldn't start: $reason")
    data object Unreachable : Problem("Tor works, but nothing answers at this address. The service may be off.")
    data object TimedOut : Problem("There was no answer in time. The service may be off, or Tor is slow right now.")
    data object BadKey : Problem("The Dojo refused the API key. Ask its owner for new pairing details.")
    data class WrongNetwork(val found: String) : Problem("This Dojo is on $found. Yumitori only uses testnet4 for now.")
    data object UnknownNetwork :
        Problem("The Dojo couldn't show which Bitcoin network it is on, so it isn't used. Its Bitcoin node may still be starting.")
    data class ServerError(val code: Int) : Problem("The service answered with an error ($code).")
    data object BadAnswer : Problem("The answer wasn't what was expected, so it was ignored.")
    data object TooLarge : Problem("The answer was larger than it should be, so it was ignored.")
    data class Refused(val reason: String) : Problem("The network refused this transaction: $reason")
    data object MaybeSent :
        Problem("The connection broke while sending, so the transaction may or may not have gone out. Sending the same one again is safe.")
    data object NotClaimed : Problem("PayNym took the claim, but doesn't list this payment code yet. Try again in a minute.")
    data object NotFollowed : Problem("PayNym took this, but its list hasn't changed yet. Try again in a minute.")
    data object UntrustedDirectory : Problem("This isn't the Dojo Bay list that was expected, so nothing from it is shown.")
}

class DojoException(val problem: Problem) : IOException(problem.text)

internal fun fail(problem: Problem): Nothing = throw DojoException(problem)
