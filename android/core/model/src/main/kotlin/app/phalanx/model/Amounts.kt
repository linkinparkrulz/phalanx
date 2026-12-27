package app.phalanx.model

/** An amount in integer satoshis. Amounts are never held as floating point. */
@JvmInline
value class Sats(val value: Long) : Comparable<Sats> {
    operator fun plus(other: Sats) = Sats(Math.addExact(value, other.value))
    operator fun minus(other: Sats) = Sats(Math.subtractExact(value, other.value))
    operator fun unaryMinus() = Sats(-value)
    override fun compareTo(other: Sats) = value.compareTo(other.value)

    companion object {
        val Zero = Sats(0)
        const val PER_BTC = 100_000_000L

        /** 21 million BTC, the most any amount can be. */
        val Max = Sats(21_000_000L * PER_BTC)
    }
}

fun Iterable<Sats>.total(): Sats = fold(Sats.Zero, Sats::plus)

/** Which Bitcoin a wallet uses. Testnet coins have no value, so the two are never added together. */
enum class BitcoinNetwork(val title: String) { Mainnet("Mainnet"), Testnet("Testnet") }

enum class Denomination(private val unit: String) {
    Btc("BTC"),
    Sats("sats"),
    ;

    /** Testnet units start with a "t", so an amount alone shows that it has no value. */
    fun unit(network: BitcoinNetwork) = if (network == BitcoinNetwork.Testnet) "t$unit" else unit
}

object AmountFormat {
    /** BTC always shows eight decimals. Sats are grouped in thousands. No locale is involved. */
    fun format(amount: Sats, denomination: Denomination): String {
        val sign = if (amount.value < 0) "-" else ""
        val magnitude = Math.absExact(amount.value)
        return sign + when (denomination) {
            Denomination.Btc -> {
                val fraction = (magnitude % Sats.PER_BTC).toString().padStart(8, '0')
                "${magnitude / Sats.PER_BTC}.$fraction"
            }
            Denomination.Sats ->
                magnitude.toString().reversed().chunked(3).joinToString(",").reversed()
        }
    }

    /** Parses typed input. Returns null for anything that isn't an exact, in-range amount. */
    fun parse(text: String, denomination: Denomination): Sats? {
        val input = text.trim()
        val value = when (denomination) {
            Denomination.Btc -> {
                val match = BTC_INPUT.matchEntire(input) ?: return null
                val (whole, fraction) = match.destructured
                if (whole.isEmpty() && fraction.isEmpty()) return null
                val coins = whole.ifEmpty { "0" }.toLongOrNull() ?: return null
                if (coins > 21_000_000L) return null
                coins * Sats.PER_BTC + fraction.padEnd(8, '0').toLong()
            }
            Denomination.Sats -> {
                if (!SATS_INPUT.matches(input)) return null
                input.replace(",", "").toLongOrNull() ?: return null
            }
        }
        return Sats(value).takeIf { it <= Sats.Max }
    }

    private val BTC_INPUT = Regex("""(\d{0,8})(?:\.(\d{0,8}))?""")
    private val SATS_INPUT = Regex("""\d+|\d{1,3}(,\d{3})+""")
}
