package app.phalanx.wallet

import android.content.Context
import androidx.core.content.edit
import app.phalanx.collaboration.CollaborationSession
import app.phalanx.model.Denomination

data class Settings(
    val hideBalances: Boolean = false,
    val blockScreenshots: Boolean = false,
    val denomination: Denomination = Denomination.Btc,
    /** The wallets' ids as their owner sorted them. New ones aren't in it. */
    val order: List<String> = emptyList(),
) {
    fun sorted(wallets: List<CollaborationSession>) =
        wallets.sortedBy { wallet -> order.indexOf(wallet.id.value).takeIf { it >= 0 } ?: Int.MAX_VALUE }

    /** Moves one of [wallets], which are in the order on screen, [by] places down or up. */
    fun moving(wallets: List<CollaborationSession>, id: String, by: Int): Settings {
        val ids = wallets.map { it.id.value }.toMutableList()
        val from = ids.indexOf(id)
        if (from < 0) return this
        ids.add((from + by).coerceIn(0, ids.size - 1), ids.removeAt(from))
        return copy(order = ids)
    }
}

/** None of it is secret, so it is kept as Android keeps an app's preferences. It isn't in a backup. */
class SettingsStore(context: Context) {
    private val file = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun load() = Settings(
        file.getBoolean("hideBalances", false),
        file.getBoolean("blockScreenshots", false),
        Denomination.entries.find { it.name == file.getString("denomination", null) } ?: Denomination.Btc,
        file.getString("order", null).orEmpty().split(" ").filter { it.isNotEmpty() },
    )

    fun save(new: Settings) = file.edit {
        putBoolean("hideBalances", new.hideBalances)
        putBoolean("blockScreenshots", new.blockScreenshots)
        putString("denomination", new.denomination.name)
        putString("order", new.order.joinToString(" "))
    }
}
