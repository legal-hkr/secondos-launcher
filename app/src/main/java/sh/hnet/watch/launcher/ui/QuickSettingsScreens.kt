package sh.hnet.watch.launcher.ui

import androidx.activity.compose.LocalActivity
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.CurvedDirection
import androidx.wear.compose.foundation.CurvedLayout
import androidx.wear.compose.foundation.CurvedModifier
import androidx.wear.compose.foundation.curvedComposable
import androidx.wear.compose.foundation.curvedRow
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnScope
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.foundation.padding
import androidx.wear.compose.foundation.sizeIn
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.FilledTonalIconButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.IconToggleButton
import androidx.wear.compose.material3.IconToggleButtonDefaults
import androidx.wear.compose.material3.LevelIndicator
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Stepper
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.SwitchButton
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TimeText
import androidx.wear.compose.material3.TimeTextDefaults
import androidx.wear.compose.material3.curvedText
import androidx.wear.compose.material3.timeTextCurvedText
import androidx.wear.compose.material3.lazy.TransformationSpec
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import java.text.NumberFormat
import kotlin.math.abs
import sh.hnet.watch.launcher.R
import sh.hnet.watch.launcher.quick.BRIGHTNESS_STEPS
import sh.hnet.watch.launcher.quick.DeviceKind
import sh.hnet.watch.launcher.quick.PairedDevice
import sh.hnet.watch.launcher.quick.QuickSettings
import sh.hnet.watch.launcher.quick.QuickState
import sh.hnet.watch.launcher.quick.RadioState
import sh.hnet.watch.launcher.quick.WifiNetwork
import sh.hnet.watch.launcher.status.WatchStatus

/** Crown rotation that makes one brightness step. */
private const val ROTARY_STEP_PX = 48f

/** Size of a quick settings button and the distance between their centers (SPEC §3.6.1). */
private val QS_BUTTON = 48.dp
private val QS_GAP = 4.dp

/**
 * The bottom arc's sweep, from what is beside it: at the text's radius the bottom corner buttons begin about 30° from
 * the vertical, so ±28° keeps a gap. A longer content ends with an ellipsis.
 */
private const val QS_ARC_SWEEP = 56f

/** What the battery's icon and its gap take of the arc, at its radius: 14 dp, about 9°. */
private const val QS_ICON_SWEEP = 9f

/** The quick settings panel (SPEC §3.6.1): 3 × 3 buttons, the battery level before the time. */
@Composable
fun QuickSettingsPanel(
    state: QuickState,
    status: WatchStatus,
    doNotDisturb: Boolean,
    quick: QuickSettings,
    /** A phone is paired and not connected: its mark stands beside the time. */
    phoneAway: Boolean,
    onDoNotDisturb: (Boolean) -> Unit,
    onOpen: (Route) -> Unit,
    onSettings: () -> Unit,
    /** The brightness button while brightness is automatic: Settings' page with the switch, there being no level to set. */
    onBrightnessSettings: () -> Unit,
    /** Nothing is above the panel: it holds the focus for the crown (again after a screen opened from it). */
    onTop: Boolean,
) {
    val haptics = LocalHapticFeedback.current
    val locale = LocalConfiguration.current.locales[0]
    val level = NumberFormat.getPercentInstance(locale).format(status.batteryLevel / 100.0)
    val iconColor = MaterialTheme.colorScheme.onSurfaceVariant
    val levelStyle = TimeTextDefaults.timeTextStyle()
    fun toggled(action: () -> Unit) {
        haptics.performHapticFeedback(HapticFeedbackType.Confirm)
        action()
    }
    // The panel takes the focus as it appears, as the notification list does: the crown's rotation goes on
    // reaching the launcher's handler, which opens and closes the panel (PanelState.onRotary)
    val focus = remember { FocusRequester() }
    LaunchedEffect(onTop) { if (onTop) focus.requestFocus() }
    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .focusRequester(focus)
            .focusable(),
    ) {
        val phoneAwayText = stringResource(R.string.phone_not_connected)
        TimeText { time ->
            timeTextCurvedText(time)
            // Beside the time, where a watch says what it is connected to (owner, 20 Dec 2026): shown as it is now –
            // the panel is opened to see how things stand
            if (phoneAway) {
                curvedComposable(modifier = CurvedModifier.padding(outer = 0.dp, inner = 0.dp, before = 4.dp, after = 0.dp)) {
                    Icon(painterResource(R.drawable.ic_mobile_off), contentDescription = phoneAwayText, modifier = Modifier.size(12.dp), tint = iconColor)
                }
            }
        }
        // The battery on its own arc at the bottom, in TimeText's style and edge padding: beside the time, the
        // level with its percent sign made the top arc too long for the gap between the corner buttons
        CurvedLayout(Modifier.fillMaxSize(), anchor = 90f, angularDirection = CurvedDirection.Angular.Reversed) {
            curvedRow(modifier = CurvedModifier.sizeIn(maxSweepDegrees = QS_ARC_SWEEP).padding(outer = TimeTextDefaults.ContentPadding.calculateTopPadding(), inner = 0.dp, before = 0.dp, after = 0.dp)) {
                curvedComposable(modifier = CurvedModifier.padding(outer = 0.dp, inner = 0.dp, before = 0.dp, after = 2.dp)) {
                    Icon(painterResource(batteryIcon(status.batteryLevel)), contentDescription = null, modifier = Modifier.size(12.dp), tint = iconColor)
                }
                curvedText(level, style = levelStyle, maxSweepAngle = QS_ARC_SWEEP - QS_ICON_SWEEP, overflow = TextOverflow.Ellipsis)
            }
        }
        Column(
            Modifier.align(Alignment.Center),
            verticalArrangement = Arrangement.spacedBy(QS_GAP),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(QS_GAP)) {
                // Wi-Fi and Bluetooth: long press opens their details (SPEC §3.6.3)
                RadioToggle(
                    radio = state.wifi,
                    icons = intArrayOf(R.drawable.ic_wifi_off, R.drawable.ic_wifi_find, R.drawable.ic_wifi, R.drawable.ic_wifi),
                    description = R.string.content_description_wifi,
                    onToggle = { toggled { quick.setWifi(!state.wifi.on) } },
                    onLongClick = { onOpen(Route.QuickWifi) },
                )
                RadioToggle(
                    radio = state.bluetooth,
                    icons = intArrayOf(R.drawable.ic_bluetooth_disabled, R.drawable.ic_bluetooth_searching, R.drawable.ic_bluetooth, R.drawable.ic_bluetooth_connected),
                    description = R.string.content_description_bluetooth,
                    onToggle = { toggled { quick.setBluetooth(!state.bluetooth.on) } },
                    onLongClick = { onOpen(Route.QuickBluetooth) },
                )
                Toggle(state.airplaneMode, R.drawable.ic_flight, R.drawable.ic_flight_outline, R.string.content_description_airplane) {
                    toggled { quick.setAirplaneMode(!state.airplaneMode) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(QS_GAP)) {
                Toggle(doNotDisturb, R.drawable.ic_do_not_disturb_on, R.drawable.ic_do_not_disturb_on_outline, R.string.content_description_dnd) {
                    toggled { onDoNotDisturb(!doNotDisturb) }
                }
                // The system turns battery saver off on the charger (SPEC §3.6.2)
                Toggle(state.batterySaver, R.drawable.ic_energy_savings_leaf, R.drawable.ic_energy_savings_leaf_outline, R.string.content_description_battery_saver, enabled = !state.charging) {
                    toggled { quick.setBatterySaver(!state.batterySaver) }
                }
                Toggle(false, R.drawable.ic_flashlight_on, R.drawable.ic_flashlight_off, R.string.content_description_flashlight) { onOpen(Route.Flashlight) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(QS_GAP)) {
                // Automatic brightness has no level to set (owner, 21 Dec 2026): the button then leads to Settings'
                // page "Jasność", where the mode is switched
                Action(R.drawable.ic_brightness_medium, R.string.content_description_brightness) {
                    if (state.automaticBrightness) onBrightnessSettings() else onOpen(Route.QuickBrightness)
                }
                Action(R.drawable.ic_settings, R.string.content_description_settings, onSettings)
                Action(R.drawable.ic_power_settings_new, R.string.content_description_power) { onOpen(Route.PowerMenu) }
            }
        }
    }
}

/** A radio switch's value: "Włączanie…"/"Wyłączanie…" while Android turns it on or off, else on or off. */
@StringRes
private fun radioLabel(radio: RadioState, @StringRes on: Int, @StringRes off: Int): Int = when (radio) {
    RadioState.TURNING_ON -> R.string.label_turning_on
    RadioState.TURNING_OFF -> R.string.label_turning_off
    else -> if (radio.on) on else off
}

/** A radio's toggle; [icons]: off, turning on or connecting, on, connected. While Android turns it on or off the toggle shows the new position, inactive (owner's test, 16 Dec 2026); a long press still opens the details. */
@Composable
private fun RadioToggle(radio: RadioState, icons: IntArray, @StringRes description: Int, onToggle: () -> Unit, onLongClick: () -> Unit) {
    val icon = when (radio) {
        RadioState.OFF, RadioState.TURNING_OFF -> icons[0]
        RadioState.TURNING_ON, RadioState.CONNECTING -> icons[1]
        RadioState.ON -> icons[2]
        RadioState.CONNECTED -> icons[3]
    }
    // IconToggleButton has no long press: a layer of the same size takes the clicks, sharing the button's
    // interaction source, so the button still shows its press and its shape morph
    val interaction = remember { MutableInteractionSource() }
    Box(Modifier.size(QS_BUTTON)) {
        IconToggleButton(
            checked = radio.on,
            onCheckedChange = { onToggle() },
            enabled = !radio.switching,
            modifier = Modifier.size(QS_BUTTON),
            interactionSource = interaction,
            shapes = IconToggleButtonDefaults.animatedShapes(),
        ) {
            Icon(painterResource(icon), contentDescription = stringResource(description))
        }
        Box(
            Modifier
                .size(QS_BUTTON)
                .combinedClickable(interactionSource = interaction, indication = null, onLongClick = onLongClick, onClick = { if (!radio.switching) onToggle() }),
        )
    }
}

@Composable
private fun Toggle(
    checked: Boolean,
    @DrawableRes onIcon: Int,
    @DrawableRes offIcon: Int,
    @StringRes description: Int,
    enabled: Boolean = true,
    onToggle: () -> Unit,
) {
    IconToggleButton(
        checked = checked,
        onCheckedChange = { onToggle() },
        enabled = enabled,
        modifier = Modifier.size(QS_BUTTON),
        shapes = IconToggleButtonDefaults.animatedShapes(),
    ) {
        Icon(painterResource(if (checked) onIcon else offIcon), contentDescription = stringResource(description))
    }
}

@Composable
private fun Action(@DrawableRes icon: Int, @StringRes description: Int, onClick: () -> Unit) {
    FilledTonalIconButton(onClick = onClick, modifier = Modifier.size(QS_BUTTON)) {
        Icon(painterResource(icon), contentDescription = stringResource(description))
    }
}

/** The Wi-Fi screen (SPEC §3.6.4). */
@Composable
fun WifiScreen(quick: QuickSettings, onPassword: (WifiNetwork) -> Unit) {
    val state by quick.state.collectAsState()
    val networks by quick.networks.collectAsState()
    LaunchedEffect(Unit) { quick.scan() }
    val radio = state.wifi
    DetailList(R.string.content_description_wifi) { spec ->
        item {
            SwitchButton(
                checked = radio.on,
                onCheckedChange = { quick.setWifi(it) },
                enabled = !radio.switching,
                modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                transformation = SurfaceTransformation(spec),
                label = { Text(stringResource(R.string.content_description_wifi)) },
                secondaryLabel = { Text(stringResource(radioLabel(radio, R.string.label_on, R.string.label_off))) },
            )
        }
        if (radio.ready) {
            if (networks.isEmpty()) item { EmptyText(R.string.msg_no_networks) }
            items(networks, key = { it.ssid }) { network ->
                NetworkRow(network, Modifier.fillMaxWidth().transformedHeight(this, spec), SurfaceTransformation(spec)) {
                    // A network that needs a password is joined in Settings, at its keyboard (Settings SPEC §3.2.3, launcher change #1)
                    if (network.savedId != null || network.open || network.owe) quick.connect(network) else onPassword(network)
                }
            }
        }
    }
}

@Composable
private fun NetworkRow(network: WifiNetwork, modifier: Modifier, transformation: SurfaceTransformation, onClick: () -> Unit) {
    val canConnect = network.savedId != null || network.open || network.owe || network.security != null
    val label = when {
        network.connected -> R.string.label_connected
        network.connecting -> R.string.label_connecting
        network.savedId != null -> R.string.label_saved
        network.open || network.owe -> R.string.label_no_password
        else -> R.string.label_needs_password
    }
    val icon = when (network.level) {
        0 -> R.drawable.ic_network_wifi_1_bar
        1 -> R.drawable.ic_network_wifi_2_bar
        2 -> R.drawable.ic_network_wifi_3_bar
        else -> R.drawable.ic_signal_wifi_4_bar
    }
    Button(
        onClick = onClick,
        modifier = modifier,
        enabled = canConnect && !network.connected,
        transformation = transformation,
        colors = ButtonDefaults.filledTonalButtonColors(iconColor = if (network.connected) MaterialTheme.colorScheme.primary else Color.Unspecified),
        icon = { Icon(painterResource(icon), contentDescription = null) },
        secondaryLabel = { Text(stringResource(label)) },
        label = { Text(network.ssid, maxLines = 1, overflow = TextOverflow.Ellipsis) },
    )
}

/** The Bluetooth screen (SPEC §3.6.5): paired devices, no pairing here. */
@Composable
fun BluetoothScreen(quick: QuickSettings) {
    val state by quick.state.collectAsState()
    val devices by quick.devices.collectAsState()
    LaunchedEffect(state.bluetooth) { quick.readDevices() }
    val radio = state.bluetooth
    DetailList(R.string.content_description_bluetooth) { spec ->
        item {
            SwitchButton(
                checked = radio.on,
                onCheckedChange = { quick.setBluetooth(it) },
                enabled = !radio.switching,
                modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                transformation = SurfaceTransformation(spec),
                label = { Text(stringResource(R.string.content_description_bluetooth)) },
                secondaryLabel = { Text(stringResource(radioLabel(radio, R.string.label_on_bt, R.string.label_off_bt))) },
            )
        }
        if (radio.ready) {
            if (devices.isEmpty()) item { EmptyText(R.string.msg_no_paired_devices) }
            items(devices, key = { it.address }) { device ->
                DeviceRow(device, Modifier.fillMaxWidth().transformedHeight(this, spec), SurfaceTransformation(spec)) { quick.toggleConnection(device) }
            }
        }
    }
}

@Composable
private fun DeviceRow(device: PairedDevice, modifier: Modifier, transformation: SurfaceTransformation, onClick: () -> Unit) {
    val icon = when (device.kind) {
        DeviceKind.HEADPHONES -> R.drawable.ic_headphones
        DeviceKind.HEART_RATE -> R.drawable.ic_favorite
        DeviceKind.SPEAKER -> R.drawable.ic_speaker
        DeviceKind.WATCH -> R.drawable.ic_watch
        DeviceKind.PHONE -> R.drawable.ic_smartphone
        DeviceKind.OTHER -> R.drawable.ic_bluetooth
    }
    val status = when (device.changingTo) {
        true -> R.string.label_connecting
        false -> R.string.label_disconnecting
        null -> if (device.connected) R.string.label_connected else R.string.label_not_connected
    }
    Button(
        onClick = onClick,
        modifier = modifier,
        transformation = transformation,
        // Connecting or disconnecting: inactive until Android has it (owner, 16 Dec 2026)
        enabled = device.changingTo == null,
        colors = ButtonDefaults.filledTonalButtonColors(iconColor = if (device.connected) MaterialTheme.colorScheme.primary else Color.Unspecified),
        icon = { Icon(painterResource(icon), contentDescription = null) },
        secondaryLabel = { Text(stringResource(status)) },
        label = { Text(device.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
    )
}

/** The brightness screen (SPEC §3.6.6): Wear's Stepper, 10 steps, the crown changes it. The level of manual brightness: with automatic brightness the button that opens it leads to Settings instead. */
@Composable
fun BrightnessScreen(quick: QuickSettings) {
    var step by remember { mutableIntStateOf(quick.brightness.step()) }
    val locale = LocalConfiguration.current.locales[0]
    // Wear M3's Stepper has no crown handling: the crown's rotation steps here, one step per notch's worth
    val focus = remember { FocusRequester() }
    var turned by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) { focus.requestFocus() }
    fun set(value: Int) {
        val next = value.coerceIn(1, BRIGHTNESS_STEPS)
        if (next != step) {
            step = next
            quick.brightness.setStep(next)
        }
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .onRotaryScrollEvent { event ->
                turned += event.verticalScrollPixels
                if (abs(turned) >= ROTARY_STEP_PX) {
                    set(step + if (turned > 0) 1 else -1)
                    turned = 0f
                }
                true
            }
            .focusRequester(focus)
            .focusable(),
    ) {
        LevelIndicator(value = { step / BRIGHTNESS_STEPS.toFloat() }, modifier = Modifier.align(Alignment.CenterStart))
        Stepper(
            value = step,
            onValueChange = ::set,
            valueProgression = 1..BRIGHTNESS_STEPS,
            decreaseIcon = { Icon(painterResource(R.drawable.ic_remove), contentDescription = stringResource(R.string.content_description_dimmer)) },
            increaseIcon = { Icon(painterResource(R.drawable.ic_add), contentDescription = stringResource(R.string.content_description_brighter)) },
        ) {
            // No icon (owner, 15 Dec 2026: with it the value didn't fit between the Stepper's buttons)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stringResource(R.string.title_brightness), style = MaterialTheme.typography.titleMedium)
                Text(
                    NumberFormat.getPercentInstance(locale).format(step / BRIGHTNESS_STEPS.toDouble()),
                    style = MaterialTheme.typography.numeralSmall,
                )
            }
        }
    }
}

/**
 * The flashlight (SPEC §3.6.6): white edge to edge at full brightness – the one non-role color of the app,
 * written here only. Off by a tap, Back, the crown, or the screen sleeping.
 */
@Composable
fun FlashlightScreen(screenOn: Boolean, onOff: () -> Unit) {
    val activity = LocalActivity.current
    DisposableEffect(activity) {
        val window = activity?.window
        window?.attributes = window.attributes.apply { screenBrightness = 1f }
        onDispose {
            window?.attributes = window.attributes.apply { screenBrightness = -1f }
        }
    }
    LaunchedEffect(screenOn) { if (!screenOn) onOff() }
    Box(Modifier.fillMaxSize().background(Color.White).clickable(onClick = onOff))
}

/** A detail screen's list: header, then rows (SPEC §3.6.4, §3.6.5). */
@Composable
private fun DetailList(@StringRes title: Int, content: TransformingLazyColumnScope.(TransformationSpec) -> Unit) {
    val state = rememberTransformingLazyColumnState()
    val spec = rememberTransformationSpec()
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        ScreenScaffold(scrollState = state, contentPadding = roundListPadding(), timeText = { TimeText() }) { padding ->
            TransformingLazyColumn(state = state, contentPadding = padding) {
                item {
                    ListHeader(modifier = Modifier.transformedHeight(this, spec), transformation = SurfaceTransformation(spec)) {
                        Text(stringResource(title))
                    }
                }
                content(spec)
            }
        }
    }
}

@Composable
private fun EmptyText(@StringRes text: Int) {
    Text(stringResource(text), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** The power menu (SPEC §3.6.8): acts at once; bootloader and recovery only with developer options. */
@Composable
fun PowerMenuScreen(developerOptions: Boolean, onAction: (PowerAction) -> Unit) {
    var chosen by remember { androidx.compose.runtime.mutableStateOf<PowerAction?>(null) }
    val current = chosen
    if (current != null) {
        // Until the screen goes dark (the system's shutdown screen follows)
        Column(
            Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
            verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            CircularProgressIndicator(modifier = Modifier.size(32.dp))
            Text(stringResource(if (current == PowerAction.POWER_OFF) R.string.msg_powering_off else R.string.msg_restarting))
        }
        return
    }
    val actions = buildList {
        add(PowerAction.POWER_OFF)
        add(PowerAction.RESTART)
        if (developerOptions) {
            add(PowerAction.BOOTLOADER)
            add(PowerAction.RECOVERY)
        }
    }
    val state = rememberTransformingLazyColumnState()
    val spec = rememberTransformationSpec()
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        ScreenScaffold(scrollState = state, contentPadding = roundListPadding(), timeText = { TimeText() }) { padding ->
            // A short list stands in the middle of the circle, not at its top where the corners are cut
            TransformingLazyColumn(
                state = state,
                contentPadding = padding,
                verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(actions) { action ->
                    Button(
                        onClick = {
                            chosen = action
                            onAction(action)
                        },
                        modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                        transformation = SurfaceTransformation(spec),
                        colors = ButtonDefaults.filledTonalButtonColors(iconColor = MaterialTheme.colorScheme.primary),
                        icon = { Icon(painterResource(action.icon), contentDescription = null) },
                        secondaryLabel = action.target?.let { target -> { Text(stringResource(target)) } },
                        label = { Text(stringResource(action.label)) },
                    )
                }
            }
        }
    }
}

/** [whileLocked]: works on a locked watch without the PIN (D35: power off and restart, which only strengthen the lock). */
enum class PowerAction(@param:DrawableRes val icon: Int, @param:StringRes val label: Int, @param:StringRes val target: Int?, val whileLocked: Boolean) {
    POWER_OFF(R.drawable.ic_power_settings_new, R.string.button_power_off, null, true),
    RESTART(R.drawable.ic_restart_alt, R.string.button_restart, null, true),
    BOOTLOADER(R.drawable.ic_memory, R.string.button_restart, R.string.label_bootloader, false),
    RECOVERY(R.drawable.ic_build, R.string.button_restart, R.string.label_recovery, false),
}
