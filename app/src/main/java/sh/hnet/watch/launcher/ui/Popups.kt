package sh.hnet.watch.launcher.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.ui.res.painterResource
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.OpenOnPhoneDialog
import androidx.wear.compose.material3.OpenOnPhoneDialogDefaults
import androidx.wear.compose.material3.openOnPhoneDialogCurvedText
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

/** An action of a phone notification ran there (SPEC §3.7.7): "Wykonano na telefonie" under the phone's icon, the text in lines as the other pop-ups'. */
@Composable
fun DoneOnPhonePopup(visible: Boolean, onDismiss: () -> Unit) {
    ConfirmationDialog(
        visible = visible,
        onDismissRequest = onDismiss,
        text = { Text(stringResource(R.string.msg_done_on_phone), modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center) },
    ) {
        Icon(painterResource(R.drawable.ic_mobile), contentDescription = null, modifier = Modifier.size(ConfirmationDialogDefaults.IconSize))
    }
}

/** The action opens a screen, and the phone now shows a notification that opens it (SPEC §3.7.7, D56): Wear M3's own "open on phone" pop-up. */
@Composable
fun OpenOnPhonePopup(visible: Boolean, onDismiss: () -> Unit) {
    val text = stringResource(R.string.msg_open_on_phone)
    val style = OpenOnPhoneDialogDefaults.curvedTextStyle
    OpenOnPhoneDialog(
        visible = visible,
        onDismissRequest = onDismiss,
        curvedText = { openOnPhoneDialogCurvedText(text = text, style = style) },
    )
}

/** The phone didn't run the action: the notification is gone there, the app took the action back, or no answer came. As [CantOpenPopup]. */
@Composable
fun NotDoneOnPhonePopup(visible: Boolean, onDismiss: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(visible) { if (visible) haptics.performHapticFeedback(HapticFeedbackType.Reject) }
    ConfirmationDialog(
        visible = visible,
        onDismissRequest = onDismiss,
        text = { Text(stringResource(R.string.error_not_done_on_phone), modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center) },
        colors = ConfirmationDialogDefaults.failureColors(),
    ) {
        ConfirmationDialogDefaults.GenericFailureIcon()
    }
}
