package app.phalanx.signer

import java.security.MessageDigest

/** Phones compare this to see that they have the same wallet. */
fun Descriptors.hash() = MessageDigest.getInstance("SHA-256")
    .digest("phalanx-wallet-1\n$receive\n$change".encodeToByteArray())
    .joinToString("") { "%02x".format(it) }
