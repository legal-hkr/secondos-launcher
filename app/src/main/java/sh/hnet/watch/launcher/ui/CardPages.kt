package sh.hnet.watch.launcher.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.wear.compose.foundation.GestureInclusion
import androidx.wear.compose.foundation.hierarchicalFocusGroup
import androidx.wear.compose.foundation.pager.HorizontalPager
import androidx.wear.compose.foundation.pager.PagerDefaults
import androidx.wear.compose.foundation.pager.PagerState
import androidx.wear.compose.material3.AnimatedPage
import androidx.wear.compose.material3.HorizontalPageIndicator
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.PagerScaffoldDefaults
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import sh.hnet.watch.launcher.cards.Card
import sh.hnet.watch.launcher.cards.CardRow

/** How a card comes or goes in its own place, without a turn of the row. */
enum class Passing {
    /** As the launcher's screens come, over the face. */
    COMES_OVER_FACE,

    /** The same with nothing under it: what was on the screen has gone. */
    COMES,

    /** The crown's press: it fades out over the face. */
    GOES,
}

/** The cards beside the face (LOGIKA §41, §43): which there are, and which is on the screen. Kept by the home; main thread. */
@Stable
class CardsState {
    private var cards by mutableStateOf<List<Card>>(emptyList())

    /** The face and the cards, a loop ([CardRow]). */
    val pages = PagerState(CardRow.START) { CardRow.PAGES }

    /** The page that shows the face; the cards follow it, then the face again. */
    private var origin by mutableIntStateOf(CardRow.START)

    /** A card is coming or going in its place. */
    var passing by mutableStateOf<Passing?>(null)
        private set

    /** The card on the screen; null: the face, also under a card that is going. */
    val card: Card? by derivedStateOf { if (passing == Passing.GOES) null else at(pages.currentPage) }

    /** The face is all there is, no card beginning to cover it. */
    val onFace: Boolean by derivedStateOf { passing == null && fromFace == 0f }

    /** How far the row stands from the face ([CardRow.fromFace]). */
    private val fromFace: Float by derivedStateOf { CardRow.fromFace(pages.currentPage - origin, pages.currentPageOffsetFraction, cards.size) }

    /**
     * Under a finger, or not yet where it is going. Not the pager's own "scroll in progress" alone: between the finger's
     * release and the rest of the way that is false for a moment.
     */
    private val moving: Boolean by derivedStateOf { pages.isScrollInProgress || turning }

    /** What is on the screen has come to rest. */
    val settled: Boolean by derivedStateOf { passing == null && !moving }

    /** No card covers the whole face. Between two cards it is covered: they turn over black. */
    val faceUncovered: Boolean by derivedStateOf {
        passing == Passing.GOES || passing == Passing.COMES_OVER_FACE || abs(fromFace) < 1f
    }

    /** A part of the face can be seen, or may be at the next moment of a turn. On a card at rest it can't: nothing draws it then. */
    val faceSeen: Boolean by derivedStateOf { faceUncovered || moving && abs(fromFace) < 2f }

    /** Between two pages. */
    val turning: Boolean by derivedStateOf { pages.currentPageOffsetFraction != 0f }

    val count: Int get() = cards.size

    /** For the page indicator: the place among the face and the cards ([CardRow.inRound]). */
    val inRound: Float by derivedStateOf { CardRow.inRound(pages.currentPage - origin, pages.currentPageOffsetFraction, cards.size) }

    /** The cards next to what is on the screen, once the row moves or a card is looked at: their apps are asked ahead. A mere look at the face asks nobody. */
    val beside: List<Card> by derivedStateOf {
        val page = pages.currentPage
        if (cards.isEmpty() || at(page) == null && !moving) emptyList() else listOfNotNull(at(page - 1), at(page + 1)).distinct()
    }

    /** The player's card has something to show on a sleeping watch's screen: what is played, or was paused a moment ago (kept by [LauncherNav]). */
    var playerShown by mutableStateOf(false)

    /** The player's card is on the screen, or a turn away from it isn't over yet: it doesn't come up by itself then. */
    var onPlayer by mutableStateOf(false)
        private set

    /** The player's card came up by itself: the playback over, it goes by itself too. */
    var playerByItself by mutableStateOf(false)
        private set

    /** The player's card was put away by the watch, not by the user. */
    private var putAway = false

    /** To be shown as soon as there are cards again: asked for on a locked watch, which has none. */
    private var awaited: Card? = null

    fun has(card: Card): Boolean = card in cards

    fun at(page: Int): Card? = cards.getOrNull(CardRow.place(page - origin, cards.size) - 1)

    /** What cards there are from now on; none while the watch is locked. The card on the screen stays there; the face takes the place of one that is gone. */
    suspend fun set(new: List<Card>) {
        letGo()
        val shown = awaited?.takeIf { it in new } ?: card
        awaited = null
        if (card == Card.Player && Card.Player !in new) putAway = true
        passing = null
        cards = new
        put(shown)
    }

    /** The face at once, as the panels go. */
    suspend fun toFace() {
        letGo()
        if (card == Card.Player) putAway = true
        passing = null
        put(null)
    }

    /** The card on the screen fades out over the face (the crown's press); in the middle of a turn the face is there at once. */
    suspend fun leave() {
        letGo()
        if (card == null || turning) return toFace()
        if (card == Card.Player) putAway = true
        passing = Passing.GOES
    }

    /**
     * [new] in front, not by turning the row to it: [coming] over what was there, null: at once. None of the cards is
     * there yet (the watch is only being unlocked): as soon as they are.
     */
    suspend fun show(new: Card, coming: Passing? = null, byItself: Boolean = false) {
        if (cards.isEmpty()) {
            awaited = new
            return
        }
        letGo()
        if (new !in cards) return
        if (new == Card.Player) playerByItself = byItself
        if (card == new && !turning) return
        passing = coming
        put(new)
    }

    /**
     * What was coming or going is done with it. Only the row is set anew: a finger that began a turn meanwhile goes on
     * with it from there. To wait for the pager here, or to lose to that finger, would leave a card going for good (review).
     */
    fun passed() {
        if (passing == Passing.GOES) aim(null)
        passing = null
    }

    /** No longer looked at: whatever moved is where it was going. */
    suspend fun rest() {
        letGo()
        passed()
        settle()
    }

    /**
     * What is on the screen is [shown] from now on – null, or a card that isn't there: the face –, and the row goes on
     * from it. The pager doesn't move for it ([CardRow]), but to end a turn.
     */
    private suspend fun put(shown: Card?) {
        aim(shown)
        settle()
    }

    /** The row set so that the page on the screen shows [shown]. */
    private fun aim(shown: Card?) {
        origin = pages.currentPage - (cards.indexOf(shown) + 1)
    }

    /** The page on the screen in its place. */
    private suspend fun settle() {
        if (turning) unlessTaken { pages.scrollToPage(pages.currentPage) }
    }

    /** Ends a turn under way: a finger on the pages would win against a jump to one of them. */
    private suspend fun letGo() {
        if (pages.isScrollInProgress) unlessTaken { pages.scroll(MutatePriority.PreventUserInput) { } }
    }

    /**
     * [scroll], which whoever moves the pager after it ends – by cancelling it. That is not the end of the caller's own
     * job: it goes on, as the one that hides the cards on a locked watch must (review).
     */
    private suspend fun unlessTaken(scroll: suspend () -> Unit) {
        try {
            scroll()
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
        }
    }

    /** Follows the player's card; [onCome]: it is on the screen, [onLeft]: the user turned away from it. */
    suspend fun followPlayer(onCome: () -> Unit, onLeft: () -> Unit) = snapshotFlow { (card == Card.Player) to moving }.collect { (here, moving) ->
        if (here) {
            if (!onPlayer) onCome()
            onPlayer = true
        } else if (onPlayer && !moving) {
            // First that it was left, then that it may come up by itself again
            if (!putAway) onLeft()
            putAway = false
            playerByItself = false
            onPlayer = false
        }
    }
}

/**
 * The face and the cards beside it, turned by a swipe to the side as Wear OS's tiles (owner's D182); from the last card
 * the row goes on to the face again.
 *
 * **The face stands still, and the cards come over it and leave it** (owner's D190, as Wear OS does it): a running face is
 * drawn in the wallpaper's window, and Android 11 can't move that one in step with the launcher's – moved along with
 * the cards, it was now nearer to them, now farther (owner's test of the design's one row). So nothing that moves is
 * outside this window. Wear's own [AnimatedPage] makes the cards round and lets them grow as they come; without its
 * scrim, which Wear OS doesn't lay over its tiles either.
 *
 * [swipes]: a touch that begins now may turn a page. [still]: no motion but the finger's (battery saver, SPEC §3.11).
 * [face]: what is seen of the face, under the row. [faceTouch]: its page in the row, which only takes the touch; told
 * whether it is the page shown. [card]: a card; told the same. The pager keeps a page ahead of the one shown, out of
 * sight: a card – with a single one there are two of it, one on either side of the face –, or without cards another
 * page of the face.
 */
@Composable
fun CardPages(
    cards: CardsState,
    swipes: Boolean,
    still: Boolean,
    modifier: Modifier = Modifier,
    face: @Composable () -> Unit,
    faceTouch: @Composable (here: Boolean) -> Unit,
    card: @Composable (card: Card, here: Boolean) -> Unit,
) {
    val pages = cards.pages

    // Asked at each touch's beginning. Not the pager's own switch (userScrollEnabled): turned off while a finger drags a
    // panel, it is on again only from the second touch after that
    val open by rememberUpdatedState(swipes && cards.count > 0)
    val inclusion = remember {
        object : GestureInclusion {
            // Wherever it begins: Wear's pagers leave the first page's left edge to a swipe that closes the screen, and the face doesn't close
            override fun ignoreGestureStart(offset: Offset, layoutCoordinates: LayoutCoordinates): Boolean = !open
        }
    }

    val passing = cards.passing
    val passed = remember(passing) { Animatable(0f) }
    val comes = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val goes = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    LaunchedEffect(passing) {
        if (passing == null) return@LaunchedEffect
        if (!still) passed.animateTo(1f, if (passing == Passing.GOES) goes else comes)
        cards.passed()
    }
    val aside = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -COMES_FROM else COMES_FROM
    val background = MaterialTheme.colorScheme.background

    Box(modifier) {
        // Black in its place while cards cover it: it would be seen between two of them
        Box(Modifier.fillMaxSize().drawWithContent { if (cards.faceUncovered) drawContent() else drawRect(background) }) { face() }
        HorizontalPager(
            state = pages,
            // One page a swipe, let go past half the way or with a fling
            flingBehavior = PagerDefaults.snapFlingBehavior(state = pages, maxFlingPages = 1, snapAnimationSpec = MaterialTheme.motionScheme.defaultSpatialSpec()),
            gestureInclusion = inclusion,
        ) { page ->
            val shown = cards.at(page)
            val here = page == pages.currentPage
            key(shown?.key) {
                if (shown == null) {
                    faceTouch(here)
                } else {
                    val now = passing.takeIf { here }
                    Box(
                        Modifier.fillMaxSize().graphicsLayer {
                            val way = passed.value
                            when (now) {
                                null -> Unit
                                Passing.GOES -> alpha = 1f - way
                                // As Wear's navigation brings a screen
                                else -> {
                                    translationX = (1f - way) * aside * size.width
                                    scaleX = COMES_SCALED + (1f - COMES_SCALED) * way
                                    scaleY = scaleX
                                    alpha = (way * 2f).coerceIn(0f, 1f)
                                }
                            }
                        },
                    ) {
                        AnimatedPage(page, pages, contentScrimColor = Color.Unspecified) {
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .background(background)
                                    // The crown is a card's once it stands: what takes the focus the pager brings into
                                    // sight, by a turn of its own against the one under way
                                    .hierarchicalFocusGroup(active = here && cards.settled),
                            ) { card(shown, here) }
                        }
                    }
                }
            }
        }
        if (swipes) CardDots(cards, Modifier.align(Alignment.BottomCenter))
    }
}

/**
 * Wear's page indicator while the row is turned, and for a moment after on a card – on the face it goes at once, the
 * unread dot lies under it: a dot for each screen there is, the face first (owner, 24 Dec 2026; the design's §1.3 left
 * the face out). The library's own scaffold of pages can't have it so – it
 * follows the pager, whose pages repeat –, and the indicator takes nothing but a pager's state: it gets one that only
 * says where the row stands.
 */
@Composable
private fun CardDots(cards: CardsState, modifier: Modifier = Modifier) {
    if (cards.count == 0) return
    val count = cards.count + 1
    val turning = cards.turning
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(turning) {
        if (!turning && cards.card != null) delay(DOTS_REST_MS)
        shown = turning
    }
    val alpha = animateFloatAsState(if (shown) 1f else 0f, PagerScaffoldDefaults.FadeOutAnimationSpec, label = "dots")
    val place = cards.inRound
    val state = remember(count, place) { PagerState(place.roundToInt(), place - place.roundToInt()) { count } }
    Box(modifier.graphicsLayer { this.alpha = alpha.value }) { HorizontalPageIndicator(state) }
}

/** How long the indicator stays once a card rests: as long as Wear's scaffolds keep theirs. */
private const val DOTS_REST_MS = 2_000L

/** Where Wear's navigation has a screen come from: half a screen aside, and smaller. */
private const val COMES_FROM = 0.5f
private const val COMES_SCALED = 0.8f
