package app.server.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Share
import androidx.compose.runtime.Composable
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.border
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.i18n.serverHostClients
import app.i18n.strings
import app.preferences.Preferences.SERVER_DISABLE_CHAT
import app.preferences.Preferences.SERVER_DISABLE_READY
import androidx.compose.ui.text.font.FontFamily
import app.protocol.network.CertificatePins
import app.server.serverTlsSupported
import app.preferences.Preferences.SERVER_TLS
import app.preferences.Preferences.SERVER_ISOLATE_ROOMS
import app.preferences.Preferences.SERVER_MOTD
import app.preferences.Preferences.SERVER_PASSWORD
import app.preferences.Preferences.SERVER_PORT
import app.preferences.settings.Render
import app.preferences.settings.enabledWhen
import app.preferences.watchPref
import app.server.ServerHostSession
import app.server.ServerLogEntry
import app.server.ServerLogLevel
import app.server.ServerStatus
import app.theme.Radius
import app.theme.Space
import app.theme.Type
import app.theme.palette
import app.uicomponents.controls.DestructiveAction
import app.uicomponents.controls.GlyphButton
import app.uicomponents.controls.GroupHeading
import app.uicomponents.controls.PrimaryAction
import app.uicomponents.controls.ProgressBar
import app.uicomponents.controls.RowGap
import app.uicomponents.controls.Tag
import app.uicomponents.controls.Text
import app.uicomponents.controls.FontSizeRange
import app.uicomponents.controls.Tone
import app.utils.LocalNetworkAccess
import app.utils.Platform
import app.utils.platform
import app.utils.platformCallback
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant
import app.server.ServerLogEvent

private const val LOG_LINES_SHOWN = 60

/**
 * The hosting panel, shown inline under the Host tab (the third server tab) of the home form. It
 * holds the address to join (with copy and share), the status (with the reason for an error),
 * the start or stop action, the configuration rows and the end of the log, marked by severity.
 * It reads [ServerHostSession] directly, and that session outlives every screen. One thin border
 * holds it all, and the rows carry their own side padding.
 */
@Composable
fun ServerHostPanel(modifier: Modifier = Modifier) {
    val p = palette
    val status by ServerHostSession.serverStatus.collectAsState()
    val detail by ServerHostSession.statusDetail.collectAsState()
    val clients by ServerHostSession.connectedClients.collectAsState()
    val running = status == ServerStatus.Running
    val starting = status == ServerStatus.Starting
    val port by SERVER_PORT.watchPref()
    var errorsOnly by remember { mutableStateOf(false) }
    val localNetworkBlocked by LocalNetworkAccess.blocked.collectAsState()
    val scope = rememberCoroutineScope()
    val logs = ServerHostSession.serverLogs
    val shown = (if (errorsOnly) logs.filter { it.level == ServerLogLevel.Error } else logs.toList()).takeLast(LOG_LINES_SHOWN)

    Column(modifier.fillMaxWidth().clip(Radius.panelShape).border(Space.hair, p.rule, Radius.panelShape).padding(vertical = Space.gapTight)) {
        if (running) {
            AddressBlock(
                localIp = ServerHostSession.deviceIpAddress.value,
                publicIp = ServerHostSession.publicIpAddress.value,
                publicLoading = ServerHostSession.publicIpLoading.value,
                port = port,
            )
            ServerHostSession.tlsFingerprint.value?.let { FingerprintBlock(it) }
        }
        StatusRow(status, clients, detail)
        if (running && localNetworkBlocked) {
            Text(
                text = strings.serverHostLocalNetworkBlocked,
                style = Type.note,
                color = p.warn,
                modifier = Modifier.padding(horizontal = Space.gutter, vertical = Space.gapTight),
            )
        }
        if (platform == Platform.IOS && running) {
            Text(
                text = strings.serverHostIosPaused,
                style = Type.note,
                color = p.warn,
                modifier = Modifier.padding(horizontal = Space.gutter, vertical = Space.gapTight),
            )
        }
        Box(Modifier.fillMaxWidth().padding(horizontal = Space.gutter, vertical = Space.gap)) {
            if (running) {
                DestructiveAction(strings.serverHostStop, onClick = { ServerHostSession.stopServer() }, modifier = Modifier.fillMaxWidth())
            } else {
                PrimaryAction(strings.serverHostStart, onClick = {
                    // The server starts after a refusal too. The note below then says who cannot join.
                    scope.launch {
                        LocalNetworkAccess.ensure(LocalNetworkAccess.Purpose.Host)
                        ServerHostSession.startServer()
                    }
                }, modifier = Modifier.fillMaxWidth(), waiting = starting)
            }
        }
        val editable = !running && !starting
        GroupHeading(strings.serverHostConfig)
        SERVER_PORT.enabledWhen { editable }.Render()
        SERVER_PASSWORD.enabledWhen { editable }.Render()
        SERVER_MOTD.enabledWhen { editable }.Render()
        SERVER_ISOLATE_ROOMS.enabledWhen { editable }.Render()
        SERVER_DISABLE_CHAT.enabledWhen { editable }.Render()
        SERVER_DISABLE_READY.enabledWhen { editable }.Render()
        if (serverTlsSupported) SERVER_TLS.enabledWhen { editable }.Render()
        if (logs.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().padding(end = Space.gutter), verticalAlignment = Alignment.Bottom) {
                GroupHeading(strings.serverHostServerLog, Modifier.weight(1f))
                Tag(strings.serverHostLogErrorsOnly, tone = Tone.Bad, filled = errorsOnly, onToggle = { errorsOnly = it })
            }
            shown.forEach { entry -> LogRow(entry) }
            Spacer(Modifier.height(Space.gapTight))
        }
    }
}

@Composable
private fun AddressBlock(localIp: String?, publicIp: String?, publicLoading: Boolean, port: String) {
    val p = palette
    Column(Modifier.fillMaxWidth().padding(horizontal = Space.gutter, vertical = Space.gap)) {
        if (localIp != null) AddressRow("$localIp:$port", strings.serverHostOnNetwork)
        // With no address at all, the host still needs to know why there is nothing to share.
        if (localIp == null && publicIp == null && !publicLoading) {
            Text(strings.serverHostNoAddress, style = Type.note, color = p.warn)
        }
        when {
            publicLoading -> {
                Text(strings.serverHostOverInternet, style = Type.note, color = p.inkDim, modifier = Modifier.padding(top = Space.gap))
                ProgressBar(null, Modifier.fillMaxWidth().padding(top = Space.gapTight))
            }
            publicIp != null -> {
                Spacer(Modifier.height(Space.gap))
                AddressRow("$publicIp:$port", strings.serverHostOverInternet)
                Text(
                    text = strings.serverHostPortForwardHint(port),
                    style = Type.note,
                    color = p.inkFaint,
                    modifier = Modifier.padding(top = Space.gapTight),
                )
            }
        }
    }
}

/** The certificate fingerprint of an encrypting server, for the host to read out to the people who join. */
@Composable
private fun FingerprintBlock(fingerprint: String) {
    val p = palette
    Column(Modifier.fillMaxWidth().padding(horizontal = Space.gutter, vertical = Space.gapTight)) {
        Text(strings.serverHostTlsFingerprint, style = Type.note, color = p.inkDim)
        Text(
            text = CertificatePins.fingerprintLines(fingerprint),
            style = Type.value.copy(fontFamily = FontFamily.Monospace),
            color = p.ink,
            modifier = Modifier.padding(vertical = Space.gapTight),
        )
        Text(strings.serverHostTlsFingerprintHint, style = Type.note, color = p.inkFaint)
    }
}

@Composable
private fun AddressRow(address: String, label: String) {
    val p = palette
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            // The port is the part a friend needs most, so the address shrinks before anything is cut.
            Text(address, style = Type.display, color = p.ink, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, autoSize = FontSizeRange(Type.display.fontSize))
            Text(label, style = Type.note, color = p.inkDim)
        }
        GlyphButton(Icons.Filled.ContentCopy, name = strings.serverHostCopy) {
            platformCallback.copyText(address)
        }
        GlyphButton(Icons.Filled.Share, name = strings.serverHostShare) {
            platformCallback.shareText(address)
        }
    }
}

@Composable
private fun StatusRow(status: ServerStatus, clients: Int, detail: ServerLogEvent?) {
    val p = palette
    val square = when (status) {
        ServerStatus.Stopped -> p.inkFaint
        ServerStatus.Starting -> p.accent
        ServerStatus.Running -> p.ok
        ServerStatus.Error -> p.bad
    }
    val label = when (status) {
            ServerStatus.Stopped -> strings.serverHostStatusStopped
            ServerStatus.Starting -> strings.serverHostStatusStarting
            ServerStatus.Running -> strings.serverHostStatusRunning
            ServerStatus.Error -> strings.serverHostStatusError
        }
    Column(Modifier.fillMaxWidth().padding(horizontal = Space.gutter)) {
        Row(Modifier.fillMaxWidth().heightIn(min = Space.row), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(6.dp).background(square, Radius.tightShape))
            RowGap(Space.gapTight + 2.dp)
            Text(label, style = Type.label, color = p.ink, modifier = Modifier.weight(1f))
            if (status == ServerStatus.Running) {
                Text(strings.serverHostClients(clients), style = Type.value, color = p.inkDim)
            }
        }
        if (status == ServerStatus.Error && detail != null) {
            Text(serverLogText(detail), style = Type.note, color = p.bad, modifier = Modifier.padding(bottom = Space.gapTight))
        }
    }
}

/**
 * The wording for one log event. The server records what happened, not how to say it, so the
 * hosting screen is the only place that has to know the language.
 */
@Composable
fun serverLogText(event: ServerLogEvent): String = when (event) {
    is ServerLogEvent.Joined -> strings.serverLogJoined(event.user, event.room)
    is ServerLogEvent.Disconnected -> strings.serverLogDisconnected(event.user)
    is ServerLogEvent.TimedOut -> strings.serverLogTimedOut(event.user, event.seconds)
    is ServerLogEvent.DroppedForBadPasswords -> strings.serverLogBadPasswords(event.user, event.attempts)
    ServerLogEvent.ShuttingDown -> strings.serverLogShuttingDown
    is ServerLogEvent.Started -> strings.serverLogStarted(event.port)
    ServerLogEvent.Stopped -> strings.serverLogStopped
    is ServerLogEvent.InvalidPort -> strings.serverLogInvalidPort(event.port)
    is ServerLogEvent.PortTaken -> strings.serverHostPortTaken(event.port)
    is ServerLogEvent.StartFailed -> strings.serverLogStartFailed(event.reason)
    is ServerLogEvent.StopFailed -> strings.serverLogStopFailed(event.reason)
    is ServerLogEvent.ListenerFailed -> strings.serverLogListenerFailed(event.reason)
}

@Composable
private fun LogRow(entry: ServerLogEntry) {
    val p = palette
    val stub = when (entry.level) {
        ServerLogLevel.Ok -> p.ok
        ServerLogLevel.Error -> p.bad
        ServerLogLevel.Info -> p.inkFaint
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = Space.gutter, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(6.dp).background(stub, Radius.tightShape))
        RowGap(Space.gapTight + 2.dp)
        Text(clock(entry.timestamp), style = Type.value, color = p.inkFaint, modifier = Modifier.width(64.dp))
        Text(serverLogText(entry.event), style = Type.note, color = if (entry.level == ServerLogLevel.Error) p.bad else p.ink)
    }
}

private fun clock(epochMs: Long): String {
    val t = Instant.fromEpochMilliseconds(epochMs).toLocalDateTime(TimeZone.currentSystemDefault()).time
    fun Int.two() = toString().padStart(2, '0')
    return "${t.hour.two()}:${t.minute.two()}:${t.second.two()}"
}
