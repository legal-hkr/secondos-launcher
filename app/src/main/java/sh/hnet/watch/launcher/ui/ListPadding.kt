package sh.hnet.watch.launcher.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.ScreenScaffoldDefaults
import kotlin.math.sqrt

/**
 * A list's padding (lists without an EdgeButton): Wear M3's, with the bottom raised on a round screen until a full row (52 dp, the list's width) fits inside the circle where the list ends (owner's test, 16 Dec 2026: the last row rested at the default 10% with its corners cut off). As SecondOS Settings' `listPadding`.
 */
@Composable
internal fun roundListPadding(): PaddingValues {
    val configuration = LocalConfiguration.current
    val default = ScreenScaffoldDefaults.contentPadding
    val side = default.calculateLeftPadding(LayoutDirection.Ltr)
    val bottom = if (configuration.isScreenRound) {
        maxOf(default.calculateBottomPadding(), fullRowBottomPadding(configuration.screenHeightDp.toFloat(), side.value, ButtonDefaults.Height.value).dp)
    } else {
        default.calculateBottomPadding()
    }
    return PaddingValues(start = side, top = default.calculateTopPadding(), end = side, bottom = bottom)
}

/** The bottom padding (dp) at which a row of [rowHeight] with fully rounded ends, as wide as the [screen] less [side] on each side, rests inside the circle. */
internal fun fullRowBottomPadding(screen: Float, side: Float, rowHeight: Float): Float {
    val radius = rowHeight / 2
    val halfWidth = screen / 2 - side
    val reach = screen / 2 - radius
    val below = sqrt((reach * reach - (halfWidth - radius) * (halfWidth - radius)).coerceAtLeast(0f))
    return screen / 2 - radius - below
}
