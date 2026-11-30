package app.uicomponents

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import app.i18n.strings
import app.theme.Space
import app.theme.Type
import app.theme.palette
import app.uicomponents.controls.AccentAction
import app.uicomponents.controls.SecondaryAction
import app.uicomponents.controls.Text
import app.uicomponents.frames.Modal
import app.uicomponents.frames.ModalSize
import app.utils.LocalNetworkAccess
import app.utils.LocalNetworkAccess.Purpose
import kotlinx.coroutines.launch

/**
 * The notice in front of the system's question about the local network. It says why the app
 * asks, because the system names the permission "Nearby devices". After a refusal, it says where
 * to allow the permission. It shows while [LocalNetworkAccess.pending] holds a question.
 */
@Composable
fun LocalNetworkNotice() {
    val request = LocalNetworkAccess.pending.collectAsState().value ?: return
    val scope = rememberCoroutineScope()
    var asking by remember(request) { mutableStateOf(false) }
    var refused by remember(request) { mutableStateOf(false) }
    val close = { request.answer.complete(false); Unit }
    Modal(
        open = true,
        onDismiss = close,
        title = strings.localNetworkTitle,
        size = ModalSize.Ask,
        actions = {
            if (refused) {
                SecondaryAction(strings.actionClose, onClick = close)
                AccentAction(strings.localNetworkOpenSettings, onClick = {
                    request.gate.openSettings()
                    close()
                })
            } else {
                SecondaryAction(strings.cancel, onClick = close)
                AccentAction(strings.localNetworkContinue, enabled = !asking, onClick = {
                    asking = true
                    scope.launch {
                        if (request.gate.ask()) request.answer.complete(true) else refused = true
                        asking = false
                    }
                })
            }
        },
    ) {
        if (refused) {
            Text(strings.localNetworkRefused, style = Type.note, color = palette.inkDim)
        } else {
            val why = when (request.purpose) {
                Purpose.Join -> strings.localNetworkJoin
                Purpose.Host -> strings.localNetworkHost
                Purpose.Media -> strings.localNetworkMedia
            }
            Text(why, style = Type.note, color = palette.inkDim)
            Spacer(Modifier.height(Space.gapTight))
            Text(strings.localNetworkNext, style = Type.note, color = palette.inkDim)
        }
    }
}
