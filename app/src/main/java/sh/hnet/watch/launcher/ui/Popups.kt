package sh.hnet.watch.launcher.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.wear.compose.material3.ConfirmationDialog
import androidx.wear.compose.material3.ConfirmationDialogDefaults
import androidx.wear.compose.material3.Text
import sh.hnet.watch.launcher.R

/**
 * "Nie można otworzyć" (an app, Settings, a face's editor): Wear M3's failure pop-up – its colors, the generic failure icon, the Reject haptic – with the text in lines under the icon, not on the arc (owner, 16 Dec 2026: as SecondOS Settings' pop-ups; the arc had no room for the whole text, hence the short "Błąd" before).
 */
@Composable
fun CantOpenPopup(visible: Boolean, onDismiss: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(visible) { if (visible) haptics.performHapticFeedback(HapticFeedbackType.Reject) }
    ConfirmationDialog(
        visible = visible,
        onDismissRequest = onDismiss,
        text = { Text(stringResource(R.string.error_cant_open), modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center) },
        colors = ConfirmationDialogDefaults.failureColors(),
    ) {
        ConfirmationDialogDefaults.GenericFailureIcon()
    }
}
