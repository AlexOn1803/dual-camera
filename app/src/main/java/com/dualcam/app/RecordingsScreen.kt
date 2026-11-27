package com.dualcam.app

import android.content.ContentValues
import android.net.Uri
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.transformer.*
import androidx.media3.transformer.Composition
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun RecordingsScreen(modifier: Modifier) {
    val ctx = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    var open by remember { mutableStateOf<File?>(null) }
    val files = remember(refresh, open) {
        recordingsDir(ctx).listFiles { f -> f.extension == "mp4" }?.sortedByDescending { it.lastModified() }.orEmpty()
    }
    if (open != null) {
        TrimScreen(open!!, modifier) { open = null; refresh++ }
        return
    }
    if (files.isEmpty()) { Box(modifier.fillMaxSize(), Alignment.Center) { Text("Записів ще немає. Запишіть відео у вкладці «Наживо».") }; return }
    LazyColumn(modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items(files) { f ->
            Card(Modifier.fillMaxWidth().clickable { open = f }) {
                Column(Modifier.padding(12.dp)) {
                    Text(f.name, style = MaterialTheme.typography.titleSmall)
                    Text("${f.length() / 1024} КБ · ${SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).format(Date(f.lastModified()))}",
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@kotlin.OptIn(UnstableApi::class, ExperimentalMaterial3Api::class)
@Composable
fun TrimScreen(file: File, modifier: Modifier, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val player = remember(file) { ExoPlayer.Builder(ctx).build().apply { setMediaItem(MediaItem.fromUri(Uri.fromFile(file))); prepare() } }
    DisposableEffect(player) { onDispose { player.release() } }
    var duration by remember { mutableLongStateOf(0L) }
    var pos by remember { mutableLongStateOf(0L) }
    var range by remember { mutableStateOf(0f..1f) }
    var exporting by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf("") }
    LaunchedEffect(player) {
        while (true) {
            if (player.duration > 0 && duration != player.duration) { duration = player.duration; range = 0f..duration.toFloat() }
            pos = player.currentPosition; delay(200)
            // зупиняємо відтворення на кінці вибраного фрагмента
            if (player.isPlaying && pos >= range.endInclusive) player.pause()
        }
    }
    fun fmt(ms: Long) = "%d:%02d.%d".format(ms / 60000, (ms / 1000) % 60, (ms % 1000) / 100)

    Column(modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClose) { Text("← Назад") }
            Text(file.name, style = MaterialTheme.typography.titleSmall)
        }
        AndroidView({ PlayerView(it).apply { this.player = player } }, Modifier.fillMaxWidth().aspectRatio(16f / 9f))
        if (duration > 0) {
            Text("Фрагмент: ${fmt(range.start.toLong())} – ${fmt(range.endInclusive.toLong())}  (позиція ${fmt(pos)} / ${fmt(duration)})")
            RangeSlider(range, { range = it; player.seekTo(it.start.toLong()) }, valueRange = 0f..duration.toFloat())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ range = pos.toFloat().coerceAtMost(range.endInclusive)..range.endInclusive }) { Text("Початок = тут") }
                OutlinedButton({ range = range.start..pos.toFloat().coerceAtLeast(range.start) }) { Text("Кінець = тут") }
                OutlinedButton({ player.seekTo(range.start.toLong()); player.play() }) { Text("▶ Фрагмент") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = !exporting, onClick = {
                    exporting = true; info = "Експорт…"
                    exportClip(ctx, file, range.start.toLong(), range.endInclusive.toLong()) { ok, msg ->
                        exporting = false; info = msg
                        if (ok) Toast.makeText(ctx, "Збережено в Movies/DualCam", Toast.LENGTH_LONG).show()
                    }
                }) { Text("Вирізати й зберегти в галерею") }
                OutlinedButton({ file.delete(); onClose() }) { Text("Видалити") }
            }
            if (info.isNotEmpty()) Text(info, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@kotlin.OptIn(UnstableApi::class)
private fun exportClip(ctx: android.content.Context, src: File, startMs: Long, endMs: Long, done: (Boolean, String) -> Unit) {
    val out = File(ctx.cacheDir, "clip_${System.currentTimeMillis()}.mp4")
    val item = MediaItem.Builder().setUri(Uri.fromFile(src))
        .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionMs(startMs).setEndPositionMs(endMs).build())
        .build()
    val transformer = Transformer.Builder(ctx)
        .experimentalSetTrimOptimizationEnabled(true)
        .addListener(object : Transformer.Listener {
            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                try {
                    val v = ContentValues().apply {
                        put(MediaStore.Video.Media.DISPLAY_NAME, "DualCam_${src.nameWithoutExtension}_${startMs / 1000}s.mp4")
                        put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                        put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/DualCam")
                    }
                    val uri = ctx.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, v)!!
                    ctx.contentResolver.openOutputStream(uri)!!.use { o -> out.inputStream().use { it.copyTo(o) } }
                    out.delete(); done(true, "Готово: Movies/DualCam")
                } catch (e: Exception) { done(false, "Помилка збереження: ${e.message}") }
            }
            override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                done(false, "Помилка експорту: ${exportException.message}")
            }
        }).build()
    transformer.start(EditedMediaItem.Builder(item).build(), out.path)
}
