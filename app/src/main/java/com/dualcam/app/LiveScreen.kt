package com.dualcam.app

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun recordingsDir(c: Context): File =
    File(c.getExternalFilesDir(android.os.Environment.DIRECTORY_MOVIES), "recordings").apply { mkdirs() }

@kotlin.OptIn(UnstableApi::class)
@Composable
fun LensView(title: String, url: String, tag: String) {
    val ctx = LocalContext.current
    val recorder = remember { StreamRecorder() }
    val player = remember(url) { buildRtspPlayer(ctx, recorder).also { it.playRtsp(url) } }
    var status by remember { mutableStateOf("Підключення…") }
    var rec by remember { mutableStateOf(false) }
    DisposableEffect(player) {
        val l = object : Player.Listener {
            override fun onPlaybackStateChanged(s: Int) {
                status = when (s) { Player.STATE_READY -> "Наживо"; Player.STATE_BUFFERING -> "Буферизація…"; else -> status }
            }
            override fun onPlayerError(e: PlaybackException) { status = "Помилка: ${e.errorCodeName}" }
        }
        player.addListener(l)
        onDispose { recorder.stop(); player.removeListener(l); player.release() }
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(8.dp)) {
            Text("$title — $status", style = MaterialTheme.typography.titleSmall)
            AndroidView(
                factory = { PlayerView(it).apply { useController = false; this.player = player } },
                modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button({
                    if (!rec) {
                        val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                        recorder.start(File(recordingsDir(ctx), "${tag}_$ts.mp4")); rec = true
                    } else { recorder.stop(); rec = false }
                }) {
                    Icon(if (rec) Icons.Default.Stop else Icons.Default.FiberManualRecord, null)
                    Spacer(Modifier.width(4.dp)); Text(if (rec) "Стоп" else "Запис")
                }
                Spacer(Modifier.width(8.dp))
                if (rec) Text(recorder.lastError ?: "● запис (чекає ключовий кадр)", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
fun LiveScreen(cfg: CameraConfig, modifier: Modifier) {
    if (cfg.host.isBlank()) { Box(modifier.fillMaxSize(), Alignment.Center) { Text("Спершу вкажіть камеру у вкладці «Камера»") }; return }
    val scope = rememberCoroutineScope()
    var ptz by remember { mutableStateOf<Pair<String, String>?>(null) } // url, token
    var msg by remember { mutableStateOf("") }
    LaunchedEffect(cfg) {
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            runCatching { Onvif.discover(cfg) }.onSuccess { i ->
                val p = i.ptzUrl; val t = i.profiles.firstOrNull()?.token
                if (p != null && t != null) ptz = p to t else msg = "PTZ через ONVIF недоступний"
            }.onFailure { msg = "ONVIF: ${it.message}" }
        }
    }
    fun send(x: Float, y: Float, z: Float = 0f) = scope.launch(Dispatchers.IO) {
        ptz?.let { (u, t) -> runCatching { if (x == 0f && y == 0f && z == 0f) Onvif.stop(u, cfg, t) else Onvif.move(u, cfg, t, x, y, z) } }
    }
    Column(modifier.padding(8.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        LensView("Об'єктив 1", cfg.rtspUrl(cfg.path1), "lens1")
        LensView("Об'єктив 2", cfg.rtspUrl(cfg.path2), "lens2")
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Поворот камери (PTZ)", style = MaterialTheme.typography.titleSmall)
                if (msg.isNotEmpty()) Text(msg, style = MaterialTheme.typography.bodySmall)
                PtzButton(Icons.Default.KeyboardArrowUp, { send(0f, 0.5f) }, { send(0f, 0f) })
                Row {
                    PtzButton(Icons.Default.KeyboardArrowLeft, { send(-0.5f, 0f) }, { send(0f, 0f) })
                    Spacer(Modifier.width(56.dp))
                    PtzButton(Icons.Default.KeyboardArrowRight, { send(0.5f, 0f) }, { send(0f, 0f) })
                }
                PtzButton(Icons.Default.KeyboardArrowDown, { send(0f, -0.5f) }, { send(0f, 0f) })
                Text("Затисни кнопку — камера рухається, відпусти — зупиняється", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun PtzButton(icon: androidx.compose.ui.graphics.vector.ImageVector, onMove: () -> Unit, onStop: () -> Unit) {
    Surface(
        shape = androidx.compose.foundation.shape.CircleShape,
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier.size(56.dp).padding(4.dp).pointerInput(Unit) {
            detectTapGestures(onPress = { onMove(); tryAwaitRelease(); onStop() })
        },
    ) { Box(contentAlignment = Alignment.Center) { Icon(icon, null) } }
}
