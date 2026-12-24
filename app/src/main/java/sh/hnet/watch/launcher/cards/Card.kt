package sh.hnet.watch.launcher.cards

import android.content.ComponentName

/** A card beside the watch face, one after another to its right, as Wear OS has its tiles (owner's D182, LOGIKA §41). */
sealed interface Card {
    /** What names the card for good. */
    val key: String

    /** The launcher's own: the playback screen, there also while nothing is played (owner's D183). */
    data object Player : Card {
        override val key get() = "player"
    }

    /** The edit mode's page after the last card, which adds one. Never kept, nothing to choose, and never beside the face (owner, 24 Dec 2026). */
    data object Add : Card {
        override val key get() = "add"
    }

    /** An app's: a tile of Wear's, given by the app's service [component] ([WearTile]). */
    data class Tile(val component: ComponentName) : Card {
        override val key: String get() = component.flattenToString()
    }
}
