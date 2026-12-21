package com.mobilecomputing.manual_data_logger.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DirectionsRun
import androidx.compose.material.icons.automirrored.rounded.DirectionsWalk
import androidx.compose.material.icons.rounded.Dialpad
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.GpsFixed
import androidx.compose.material.icons.rounded.GpsNotFixed
import androidx.compose.material.icons.rounded.GpsOff
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.LocationSearching
import androidx.compose.material.icons.rounded.Man
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Traffic
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.isGranted
import com.google.accompanist.permissions.rememberMultiplePermissionsState
import com.mobilecomputing.manual_data_logger.data.db.Crossing
import com.mobilecomputing.manual_data_logger.data.db.SignalStatus
import com.mobilecomputing.manual_data_logger.sensing.Match
import com.mobilecomputing.manual_data_logger.sensing.Mode
import com.mobilecomputing.manual_data_logger.sensing.SensingState
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

private val PILL_WIDTH = 320.dp
private val GPS_ACTIVE_COLOR = Color(0xFF2E7D32)

private val SESSION_PERMISSIONS = buildList {
    add(Manifest.permission.ACCESS_FINE_LOCATION)
    add(Manifest.permission.ACCESS_COARSE_LOCATION) // Android 12+ ignores a request for fine alone
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        add(Manifest.permission.POST_NOTIFICATIONS) // optional: the session also runs without it
    }
}

/**
 * The Tracking sheet: how to start a session, then only what needs the user, so the map keeps the room. Recording a light
 * starts from the button over the map.
 *
 * @param asked the crossing without a signal the user tapped, marked "?" on the map
 * @param recording true while the user records a light seen red or green
 */
@Composable
fun SensingPanel(
    state: SensingState,
    viewModel: TrafficLightViewModel,
    routeViewModel: RouteViewModel,
    asked: Crossing?,
    onCancelAsked: () -> Unit,
    recording: Boolean,
    onCloseRecording: () -> Unit
) {
    val route by routeViewModel.state.collectAsState()
    val entry by viewModel.lastEntry.collectAsState()
    val adding by viewModel.lightToAdd.collectAsState()
    val shown = entry
    val toAdd = adding
    when {
        !state.running -> StartPanel(viewModel)
        else -> PanelStack {
            // Routes are chosen in the Routes tab; a runner who logs a light here still sees the next one.
            RouteProgressBar(route, onClose = routeViewModel::clear)
            when {
                shown != null -> EntryCard(shown, state, viewModel)
                toAdd != null -> AddLightCard(toAdd, viewModel)
                recording -> RecordPanel(state, viewModel, onCloseRecording)
                asked != null -> Prompt {
                    AskedQuestion(onConfirm = { viewModel.setHasSignal(asked, true) }, onCancel = onCancelAsked)
                }
                else -> Question(state, viewModel)
            }
        }
    }
}

/** A light the map is missing: its crossing is tapped on the map, or drawn where the user stands. */
@Composable
private fun AddLightCard(step: EntryStep, viewModel: TrafficLightViewModel) {
    BackHandler(onBack = viewModel::backFromAddingLight)
    val drawing = step is EntryStep.Drawing
    Card(
        title = if (drawing) tr("Place the crossing", "Placez le passage") else addMissingLight(),
        detail = if (drawing) tr(
            "Drag its two ends, one onto each pavement.",
            "Faites glisser ses deux bouts, un sur chaque trottoir."
        )
        else tr(
            "Tap the crossing with the light on the map. If it is not there, create it where you stand.",
            "Touchez le passage qui a un feu sur la carte. S'il n'y est pas, créez-le là où vous êtes."
        )
    ) {
        if (drawing) {
            Button(onClick = viewModel::confirmLight) { Text(confirmLabel()) }
        } else {
            OutlinedButton(onClick = viewModel::drawLight) { Text(createCrossingHere()) }
        }
        TextButton(onClick = viewModel::backFromAddingLight) { Text(cancelLabel()) }
    }
}

/** A light seen red or green: where it goes, then its countdown if any, and its colour. */
@Composable
private fun RecordPanel(state: SensingState, viewModel: TrafficLightViewModel, onClose: () -> Unit) {
    val lightLog by viewModel.lightLog.collectAsState()
    val counterValue by viewModel.counterValue.collectAsState()
    BackHandler(onBack = onClose)
    FloatingPanel {
        Column {
            // Says which crossing the light goes to, so a wrong one can be changed first.
            Banner(state, state.detail(lightLog.numbers), pendingCounter = "", open = true, onClick = onClose)
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                state.matched?.let { matched ->
                    Text(
                        tr(
                            "Wrong one? Tap the right crossing on the map.",
                            "Ce n'est pas le bon ? Touchez le bon passage sur la carte."
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    // Around a junction the small crossings often have none, yet the map only says "probably".
                    if (matched.crossing.signal == SignalStatus.NEAR) {
                        TextButton(onClick = { viewModel.setHasSignal(matched.crossing, false) }) {
                            Text(tr("No light at this crossing", "Pas de feu à ce passage"))
                        }
                    }
                }
                EntryPad(counterValue, viewModel, onSubmitted = onClose)
            }
        }
    }
}

/** A short card for what needs the user now. */
@Composable
private fun Card(title: String, detail: String, buttons: @Composable () -> Unit) {
    Prompt {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                buttons()
            }
        }
    }
}

@Composable
private fun Prompt(content: @Composable () -> Unit) = FloatingPanel(content = content)

/**
 * What the session is about, in a pill over the map, always as wide, so that it stays still. First what the user is
 * doing, as the phone senses it, after an icon, and timed only for a wait at a red light; then the crossing's detail in
 * the same run of text, which wraps onto a second line rather than lose words: the user found it confusing when the two
 * took turns. The last line always says how GPS is
 * doing, and the heading: the same one as the map's, rounded to 5° so that the compass does not make it flicker.
 */
@Composable
fun StatusPill(state: SensingState, viewModel: TrafficLightViewModel, modifier: Modifier = Modifier) {
    val lightLog by viewModel.lightLog.collectAsState()
    val lost = state.fix != null && isStale(state.fix)
    // Ticks on the second of a wait, so that its time never skips one.
    val now by produceState(SystemClock.elapsedRealtime(), state.motionSinceMs) {
        while (true) {
            value = SystemClock.elapsedRealtime()
            delay(1_000 - (value - state.motionSinceMs).mod(1_000L))
        }
    }
    val status = state.status(now, lightLog.numbers)
    val headline = status.words + status.sinceMs?.let { " · " + formatClock(now - it) }.orEmpty()
    // Once GPS is lost, what it said about the crossings is out of date.
    val detail = (if (lost || !status.withDetail) null else state.detail(lightLog.numbers))?.takeIf { it.isNotEmpty() }
    val headlineStyle = SpanStyle(fontWeight = FontWeight.Bold)
    val text = buildAnnotatedString {
        if (status.icon != null) {
            appendInlineContent(STATUS_ICON, "·")
            append("\u2009") // a thin space
        }
        withStyle(headlineStyle) { append(headline) }
        detail?.let { append(" · $it") }
    }
    val iconTint = MaterialTheme.colorScheme.onSurface
    val inline = status.icon?.let { icon ->
        val (vector, tint) = icon.drawn(iconTint)
        mapOf(
            STATUS_ICON to InlineTextContent(
                Placeholder(STATUS_ICON_SIZE, STATUS_ICON_SIZE, PlaceholderVerticalAlign.TextCenter)
            ) { Icon(vector, contentDescription = null, modifier = Modifier.fillMaxSize(), tint = tint) }
        )
    }.orEmpty()
    val compass = viewModel.compass.collectAsState() // read only below, so the pill does not recompose 30 times a second
    val declination = remember(state.fix?.latitude?.toInt(), state.fix?.longitude?.toInt()) {
        state.fix?.let { declinationAt(it.latitude, it.longitude) } ?: 0f
    }
    val heading by remember(state.heading, declination) {
        derivedStateOf {
            shownHeading(state.heading, compass.value, declination)?.let { (it.degrees / 5).roundToInt() * 5 % 360 }
        }
    }
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val gpsColor = when {
        state.fix == null -> quiet
        lost -> MaterialTheme.colorScheme.error
        else -> GPS_ACTIVE_COLOR
    }
    val figures = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum") // digits all as wide
    Surface(
        modifier = modifier
            .widthIn(max = PILL_WIDTH)
            .fillMaxWidth(),
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 4.dp
    ) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) {
            Text(
                text,
                inlineContent = inline,
                modifier = Modifier.fillMaxWidth(),
                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            // Each half keeps its place: a new figure only moves its own end.
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        when {
                            state.fix == null -> Icons.Rounded.GpsNotFixed
                            lost -> Icons.Rounded.GpsOff
                            else -> Icons.Rounded.GpsFixed
                        },
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = gpsColor
                    )
                    Text(gpsLabel(state.fix, lost), style = figures, color = gpsColor, maxLines = 1)
                }
                Spacer(Modifier.width(16.dp))
                Row(
                    Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.Start),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.Explore, contentDescription = null, modifier = Modifier.size(14.dp), tint = quiet)
                    Text(headingLabel(heading), style = figures, color = quiet, maxLines = 1)
                }
            }
        }
    }
}

private const val STATUS_ICON = "status"
private val STATUS_ICON_SIZE = 18.sp
private val LIGHT_RED = Color(0xFFC62828) // the lights' colours, as on the map and in the list
private val LIGHT_GREEN = Color(0xFF2E7D32)

/** The icon of a [Status], and its colour: a light in its own, the rest like the text, [plain]. */
private fun StatusIcon.drawn(plain: Color): Pair<ImageVector, Color> = when (this) {
    StatusIcon.SEARCHING -> Icons.Rounded.LocationSearching to plain
    StatusIcon.GREEN_LIGHT -> Icons.Rounded.Traffic to LIGHT_GREEN
    StatusIcon.RED_LIGHT -> Icons.Rounded.Traffic to LIGHT_RED
    StatusIcon.VEHICLE -> Icons.Rounded.DirectionsCar to plain
    StatusIcon.STOPPED -> Icons.Rounded.Man to plain
    StatusIcon.WALKING -> Icons.AutoMirrored.Rounded.DirectionsWalk to plain
    StatusIcon.RUNNING -> Icons.AutoMirrored.Rounded.DirectionsRun to plain
}

/**
 * Runs what needs a session, starting it first if needed, after asking for the permissions if they are missing. Only
 * location is required: without it, nothing is done.
 */
@OptIn(ExperimentalPermissionsApi::class)
@Composable
fun rememberSessionStarter(viewModel: TrafficLightViewModel, running: Boolean): (then: () -> Unit) -> Unit {
    var waiting by remember { mutableStateOf<(() -> Unit)?>(null) }
    val permissions = rememberMultiplePermissionsState(SESSION_PERMISSIONS) { results ->
        if (results[Manifest.permission.ACCESS_FINE_LOCATION] == true) {
            viewModel.startSensing()
            waiting?.invoke()
        }
        waiting = null
    }
    return { then ->
        when {
            running -> then()
            permissions.allPermissionsGranted -> {
                viewModel.startSensing()
                then()
            }
            else -> {
                waiting = then
                permissions.launchMultiplePermissionRequest()
            }
        }
    }
}

@OptIn(ExperimentalPermissionsApi::class)
@Composable
private fun StartPanel(viewModel: TrafficLightViewModel) {
    val permissions = rememberMultiplePermissionsState(SESSION_PERMISSIONS) { results ->
        if (results[Manifest.permission.ACCESS_FINE_LOCATION] == true) viewModel.startSensing()
    }
    val locationGranted = permissions.permissions
        .first { it.permission == Manifest.permission.ACCESS_FINE_LOCATION }.status.isGranted

    // The button lies straight on the map; what must be read before it gets a panel, only when there is any.
    PanelStack {
        if (!locationGranted) FloatingPanel {
            Text(
                tr("Precise location is required.", "La position précise est nécessaire."),
                modifier = Modifier.padding(16.dp),
                color = MaterialTheme.colorScheme.error
            )
        }
        BatteryExemptionPanel()
        Button(
            onClick = {
                // Asks again for whatever is missing; only location is required.
                if (permissions.allPermissionsGranted) viewModel.startSensing()
                else permissions.launchMultiplePermissionRequest()
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp),
            elevation = floatingButtonElevation()
        ) { ButtonLabel(Icons.Rounded.PlayArrow, tr("Start tracking", "Démarrer le suivi")) }
    }
}

/**
 * Offers to exempt the app from battery optimization until it is. Samsung phones freeze the app a
 * couple of minutes after the screen goes off otherwise, foreground service or not.
 */
@SuppressLint("BatteryLife") // sensing with the screen off is what a session is for
@Composable
fun BatteryExemptionPanel() {
    val context = LocalContext.current
    val powerManager = remember { context.getSystemService(PowerManager::class.java) }
    var exempt by remember {
        mutableStateOf(powerManager.isIgnoringBatteryOptimizations(context.packageName))
    }
    LifecycleResumeEffect(Unit) { // the answer is given in a system dialog
        exempt = powerManager.isIgnoringBatteryOptimizations(context.packageName)
        onPauseOrDispose { }
    }
    if (exempt) return

    FloatingPanel {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                tr(
                    "With the screen off, the phone may stop tracking after a few minutes. " +
                        "Let the app run without battery restrictions.",
                    "Écran éteint, le téléphone peut interrompre le suivi après quelques minutes. " +
                        "Autorisez l'application à fonctionner sans restriction de batterie."
                )
            )
            OutlinedButton(
                onClick = {
                    context.startActivity(
                        Intent(
                            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            "package:${context.packageName}".toUri()
                        )
                    )
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text(tr("Allow in the background", "Autoriser en arrière-plan")) }
        }
    }
}

/**
 * The light just recorded: which crossing it went to, blinking on the map, or how to give it one. Its time is kept
 * whatever the user does here.
 */
@Composable
private fun EntryCard(entry: LastEntry, state: SensingState, viewModel: TrafficLightViewModel) {
    BackHandler(onBack = viewModel::backFromEntry)
    FloatingPanel {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                entry.title(),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                entry.detail(state.fix),
                style = MaterialTheme.typography.bodyMedium,
                color = if (entry.problem != null) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                when (entry.step) {
                    EntryStep.Saved -> {
                        OutlinedButton(onClick = viewModel::changeEntryCrossing) { Text(tr("Change", "Changer")) }
                        Button(onClick = viewModel::dismissEntry) { Text(tr("That's the one", "C'est le bon")) }
                    }
                    EntryStep.Choosing -> {
                        OutlinedButton(onClick = viewModel::drawEntryCrossing) { Text(createCrossingHere()) }
                        TextButton(onClick = viewModel::backFromEntry) {
                            Text(if (entry.crossing == null) tr("Later", "Plus tard") else cancelLabel())
                        }
                    }
                    is EntryStep.Drawing -> {
                        Button(onClick = viewModel::confirmDraft) { Text(confirmLabel()) }
                        TextButton(onClick = viewModel::backFromEntry) { Text(cancelLabel()) }
                    }
                }
            }
        }
    }
}

/** Always two lines high, so the map above does not jump each time the text changes. */
@Composable
private fun Banner(
    state: SensingState,
    detail: String?,
    pendingCounter: String,
    open: Boolean,
    onClick: () -> Unit
) {
    val lost = state.fix != null && isStale(state.fix)
    Surface(onClick = onClick, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    state.summary(),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    if (lost) gpsLost() else detail.orEmpty(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (lost) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            // An entry left unfinished keeps its start time, so it must not be forgotten.
            if (!open && pendingCounter.isNotEmpty()) {
                Text(
                    pendingCounter,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Icon(
                if (open) Icons.Rounded.KeyboardArrowDown else Icons.Rounded.Dialpad,
                contentDescription = if (open) tr("Close the entry", "Fermer la saisie") else logALight(),
                tint = MaterialTheme.colorScheme.primary
            )
        }
    }
}

/** About the crossing the user tapped, marked "?" on the map. */
@Composable
private fun AskedQuestion(onConfirm: () -> Unit, onCancel: () -> Unit) {
    Row(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        OutlinedButton(onClick = onConfirm) { Text(tr("There is a light at this crossing", "Il y a un feu à ce passage")) }
        TextButton(onClick = onCancel) { Text(cancelLabel()) }
    }
}

/** Shown only when the app needs the user to say where they are. */
@Composable
private fun Question(state: SensingState, viewModel: TrafficLightViewModel) {
    val fix = state.fix ?: return
    val mode = state.mode
    val match = (mode as? Mode.Detecting)?.match
    if (match is Match.Ambiguous) Prompt {
        Column(Modifier.padding(vertical = 8.dp)) {
            Text(
                tr("Which crossing are you at?", "À quel passage êtes-vous ?"),
                modifier = Modifier.padding(horizontal = 16.dp),
                style = MaterialTheme.typography.titleSmall
            )
            Row(
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                match.candidates.forEachIndexed { i, candidate ->
                    SuggestionChip(
                        onClick = { viewModel.pickCrossing(candidate) },
                        label = { Text("${i + 1} · ${candidate.label(fix)}") }
                    )
                }
            }
        }
    }
}

fun addMissingLight() = tr("Add a missing light", "Ajouter un feu manquant")

fun logALight() = tr("Log a light", "Saisir un feu")

private fun createCrossingHere() = tr("Create a crossing here", "Créer un passage ici")
