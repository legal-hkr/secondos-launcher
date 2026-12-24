package sh.hnet.watch.launcher.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.wear.compose.foundation.pager.PagerState
import sh.hnet.watch.launcher.cards.Card
import sh.hnet.watch.launcher.cards.CardChoice

/**
 * Choosing and ordering the cards beside the face (tiles SPEC §4): a row with a beginning and an end, a page for each
 * card and one after them that adds another. Kept by whoever shows it, over the list of what can be added. Main thread.
 */
@Stable
class TilesEdit(private val choice: CardChoice) {
    /** What the row does after a change: every card is on its way from where it stood ([from], in places from where it stands now) for as long as [way] goes from 1 to 0. */
    class Motion(val kind: Kind, val card: Card, val from: Map<Card, Float>) {
        enum class Kind { MOVED, REMOVED, ADDED }

        val way = Animatable(1f)

        /** The card taken away: what is left of it. */
        val left = Animatable(1f)
    }

    /** The cards in their order. */
    var cards by mutableStateOf<List<Card>>(emptyList())
        private set

    /** How many there are to add. */
    var spare by mutableIntStateOf(0)
        private set

    /**
     * Where the row stands. Another one after each change, at the page the changed card is on now: the pager itself
     * would come to that page a frame later than what is drawn by it.
     */
    var pages by mutableStateOf(PagerState { count })
        private set

    var motion by mutableStateOf<Motion?>(null)
        private set

    /** The card the row was opened from, until it has become small. */
    var opened by mutableStateOf<Card?>(null)
        private set

    /** How far a card has grown from its place in the row to the whole screen: the one the row was opened from, on its way into it, or one that was tapped. */
    var grown by mutableStateOf(Animatable(0f))
        private set

    /** The pages there are: with every card chosen none that adds. */
    val count: Int get() = (cards.size + if (spare > 0) 1 else 0).coerceAtLeast(1)

    /** Opened from [card], which was on the screen; null: at the first one. */
    fun open(card: Card?) {
        read()
        motion = null
        opened = card.takeIf { it in cards }
        grown = Animatable(if (opened != null) 1f else 0f)
        to(cards.indexOf(card))
    }

    /** [opened] is small now. */
    fun ready() {
        opened = null
    }

    /** [card] one place on ([by] 1) or back (-1): it stays in the middle, the others pass it. [still]: at once. */
    fun move(card: Card, by: Int, still: Boolean) = change(Motion.Kind.MOVED, card, still) { choice.move(card, by) }

    /** [card] out of the row: the next one takes the middle, after the last one the one before it. */
    fun remove(card: Card, still: Boolean) = change(Motion.Kind.REMOVED, card, still) { choice.remove(card) }

    /** [card] at the end of the row, and in the middle of the screen. */
    fun add(card: Card, still: Boolean) = change(Motion.Kind.ADDED, card, still) { choice.add(card) }

    /** The cards changed elsewhere, or there are other ones to choose from: the row stays at its card. */
    fun renew() {
        if (choice.cards.value == cards && choice.offered.value.size - cards.size == spare) return
        val here = cards.getOrNull(pages.currentPage)
        val page = pages.currentPage
        read()
        motion = null
        to(cards.indexOf(here).takeIf { it >= 0 } ?: page)
    }

    /** [ended] has come to its end. */
    fun done(ended: Motion) {
        if (motion === ended) motion = null
    }

    /** The place of [card] in the row; [Card.Add]: after the last. -1: none. */
    fun index(card: Card): Int = if (card == Card.Add) (if (spare > 0) cards.size else -1) else cards.indexOf(card)

    /** How far from the middle of the screen [card] stands, in places; null: nowhere. */
    fun place(card: Card): Float? {
        val now = motion
        val before = now?.from?.get(card) ?: 0f
        val index = index(card)
        if (index < 0) return if (now?.card == card) before else null
        return index - pages.currentPage - pages.currentPageOffsetFraction + before * (now?.way?.value ?: 0f)
    }

    private fun change(kind: Motion.Kind, card: Card, still: Boolean, change: () -> Unit) {
        val before = (cards + Card.Add).associateWith(::place)
        val was = index(card)
        change()
        read()
        opened = null
        motion = null
        to(if (kind == Motion.Kind.REMOVED) was.coerceAtMost(cards.lastIndex) else index(card))
        if (still) return
        val from = HashMap<Card, Float>()
        if (kind != Motion.Kind.ADDED) for (one in cards + Card.Add) {
            val now = place(one) ?: continue
            // One that wasn't there comes from beyond the edge
            from[one] = before[one]?.minus(now) ?: 1f
        }
        if (kind == Motion.Kind.REMOVED) from[card] = before[card] ?: 0f
        motion = Motion(kind, card, from)
    }

    private fun read() {
        cards = choice.cards.value
        spare = choice.offered.value.size - cards.size
    }

    private fun to(page: Int) {
        pages = PagerState(page.coerceIn(0, count - 1)) { count }
    }
}
