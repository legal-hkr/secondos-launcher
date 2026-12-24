package sh.hnet.watch.launcher.cards

import android.content.Context
import android.content.pm.ServiceInfo
import androidx.annotation.MainThread
import java.text.Collator
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import sh.hnet.watch.launcher.R
import sh.hnet.watch.launcher.settings.LauncherSettings

/** A card there is to choose, as it is called in the watch's language; [appName]: its app's, unless that is the same. [service]: a tile's, with its icon. */
class CardInfo(val card: Card, val name: String, val appName: String? = null, val service: ServiceInfo? = null)

/**
 * Which cards stand beside the face, and in what order (tiles SPEC §4): chosen by the user, kept over a restart. A
 * change counts at once, and is written down after it. The tile of a new app isn't among them before it is chosen.
 */
class CardChoice(private val context: Context, private val settings: LauncherSettings, private val tiles: WearTiles, private val scope: CoroutineScope) {
    /** In their order ([CardOrder]); null: not read yet. */
    private var kept: List<String>? = null

    private val _offered = MutableStateFlow<List<CardInfo>>(emptyList())

    /** All there are to choose from, A–Z; none only before what was chosen is known. */
    val offered: StateFlow<List<CardInfo>> = _offered.asStateFlow()

    private val _cards = MutableStateFlow<List<Card>>(emptyList())

    /** The chosen ones, in their order; none before the watch is unlocked. */
    val cards: StateFlow<List<Card>> = _cards.asStateFlow()

    /** Reads what was chosen, and follows the apps: [readings] tells when some came, went or changed, or the language did. */
    suspend fun follow(readings: Flow<Int>) {
        kept = settings.cards() ?: context.resources.getStringArray(R.array.config_defaultTiles).toList()
        readings.collect {
            val collator = Collator.getInstance(Locale.getDefault())
            _offered.value = (tiles.offered() + CardInfo(Card.Player, context.getString(R.string.tile_player))).sortedWith { a, b -> collator.compare(a.name, b.name) }
            renew()
        }
    }

    /** [card] one place on ([by] 1) or back (-1). */
    @MainThread
    fun move(card: Card, by: Int) = change { CardOrder.moved(it, card.key, by, cards.value.map(Card::key)) }

    @MainThread
    fun remove(card: Card) = change { CardOrder.without(it, card.key) }

    /** [card] at the end. */
    @MainThread
    fun add(card: Card) = change { CardOrder.with(it, card.key) }

    private fun change(how: (List<String>) -> List<String>) {
        val now = kept ?: return
        val new = how(now)
        if (new == now) return
        kept = new
        renew()
        // One after another, as they were made: each is on its way before the next change can be
        scope.launch { settings.setCards(new) }
    }

    private fun renew() {
        val there = offered.value.associateBy { it.card.key }
        _cards.value = kept.orEmpty().mapNotNull { there[it]?.card }
    }
}
