package app.phalanx.model

/** How an account locks its coins, which decides what its addresses look like and what spending costs. */
enum class ScriptType(
    val title: String,
    /** Sizes in half virtual bytes, which keeps the estimates in integers. */
    internal val inputSize: Long,
    internal val outputSize: Long,
    /** Outputs below this are not relayed, so smaller change goes to the fee. */
    val dust: Sats,
    internal val addressPrefix: String,
    internal val addressLength: Int,
) {
    // The prefixes hold characters that the real formats leave out, so no address can be valid.
    Taproot("Taproot (P2TR)", 115, 86, Sats(330), "demo1pbio", 62),
    NativeSegwit("Native SegWit (P2WPKH)", 136, 62, Sats(294), "demo1qbio", 42),
    NestedSegwit("Nested SegWit (P2SH-P2WPKH)", 182, 64, Sats(540), "demo30OIl", 35),
    Legacy("Legacy (P2PKH)", 296, 68, Sats(546), "demo10OIl", 34),
}

/** Accounts that come from one person's recovery words and passphrase. */
enum class PersonalAccount(
    val title: String,
    /** Its line in the account list. */
    val policy: String,
    val script: ScriptType,
    private val purpose: Int,
    private val number: String = "0",
    /** Accounts other apps made for special purposes are kept and shown, but never spent or merged. */
    val isSpendable: Boolean = true,
) {
    Deposit("Deposit", "Native SegWit", ScriptType.NativeSegwit, 84),
    Taproot("Taproot", "Single signature", ScriptType.Taproot, 86),
    NestedSegwit("Nested SegWit", "Older account", ScriptType.NestedSegwit, 49),
    Legacy("Legacy", "Older account", ScriptType.Legacy, 44),
    Postmix("Postmix", "Whirlpool", ScriptType.NativeSegwit, 84, "2147483646", isSpendable = false),
    BadBank("Bad bank", "Whirlpool leftovers", ScriptType.NativeSegwit, 84, "2147483644", isSpendable = false),
    ;

    fun path(network: BitcoinNetwork): String {
        val coinType = if (network == BitcoinNetwork.Mainnet) 0 else 1
        return "m/$purpose'/$coinType'/$number'"
    }
}

/** The encrypted `yumitori.txt` file. The demo only remembers when it would have been written. */
data class Backup(
    val madeAt: Long,
    val checkedAt: Long,
    /** Ids of the accounts in the file. */
    val covers: Set<String>,
)

/** The ways to get a wallet into the app. */
enum class SetupPath(val title: String, val fileName: String? = null) {
    Create("Create a wallet"),
    Words("Recovery words"),
    Ashigaru("Ashigaru backup", "ashigaru.txt"),
    Samourai("Samourai backup", "samourai.txt"),
    Phalanx("Yumitori backup", "yumitori.txt"),
    Share("Restore collaborative participation"),
    ;

    /** Whether shared accounts come back too. Recovery words and other apps' files never hold them. */
    val restoresShares get() = this == Phalanx || this == Share

    /** The Bitcoin network is written in whatever is being restored. Otherwise the user picks one. */
    val isNetworkChosen get() = this == Create || this == Words
}
