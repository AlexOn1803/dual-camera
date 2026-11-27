package com.dualcam.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SettingsScreen(cfg: CameraConfig, modifier: Modifier, onSave: (CameraConfig) -> Unit) {
    var host by remember { mutableStateOf(cfg.host) }
    var onvif by remember { mutableStateOf(cfg.onvifPort.toString()) }
    var rtsp by remember { mutableStateOf(cfg.rtspPort.toString()) }
    var user by remember { mutableStateOf(cfg.user) }
    var pass by remember { mutableStateOf(cfg.password) }
    var p1 by remember { mutableStateOf(cfg.path1) }
    var p2 by remember { mutableStateOf(cfg.path2) }
    var log by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }
    var found by remember { mutableStateOf<List<LanScan.Host>>(emptyList()) }
    var scanMsg by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    fun build() = CameraConfig(host.trim(), onvif.toIntOrNull() ?: 80, rtsp.toIntOrNull() ?: 554, user, pass, p1, p2)

    Column(modifier.padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Підключення до камери", style = MaterialTheme.typography.titleLarge)
        Text("Камера і телефон мають бути в одній Wi-Fi мережі. IP дивіться в роутері або в застосунку Cam720. " +
            "У Cam720 увімкніть ONVIF/RTSP (якщо є) та задайте пароль пристрою.", style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(host, { host = it }, label = { Text("IP камери") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedButton(enabled = !scanning, onClick = {
            scanning = true; found = emptyList(); scanMsg = "Сканування мережі…"
            scope.launch {
                val (me, hosts) = LanScan.scan()
                found = hosts; scanning = false
                scanMsg = when {
                    me == null -> "Телефон не підключений до Wi-Fi"
                    hosts.isEmpty() -> "Ваш IP: $me. Пристроїв з відкритими портами не знайдено"
                    else -> "Ваш IP: $me. Натисніть на пристрій, щоб підставити його IP (554 = RTSP, найімовірніше камера):"
                }
            }
        }) { Text(if (scanning) "Сканування…" else "Знайти камеру в мережі") }
        if (scanMsg.isNotEmpty()) Text(scanMsg, style = MaterialTheme.typography.bodySmall)
        found.forEach { h ->
            OutlinedButton({ host = h.ip }, Modifier.fillMaxWidth()) { Text("${h.ip}   порти: ${h.ports.joinToString()}") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(onvif, { onvif = it }, label = { Text("ONVIF порт") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
            OutlinedTextField(rtsp, { rtsp = it }, label = { Text("RTSP порт") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(user, { user = it }, label = { Text("Логін") }, singleLine = true, modifier = Modifier.weight(1f))
            OutlinedTextField(pass, { pass = it }, label = { Text("Пароль") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), modifier = Modifier.weight(1f))
        }
        OutlinedTextField(p1, { p1 = it }, label = { Text("RTSP шлях, об'єктив 1") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(p2, { p2 = it }, label = { Text("RTSP шлях, об'єктив 2") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ onSave(build()); log = "Збережено" }) { Text("Зберегти") }
            OutlinedButton(enabled = !busy && host.isNotBlank(), onClick = {
                val c = build(); onSave(c); busy = true; log = "Пошук через ONVIF…"
                scope.launch {
                    log = withContext(Dispatchers.IO) {
                        runCatching {
                            val info = Onvif.discover(c)
                            buildString {
                                append("PTZ: ${info.ptzUrl ?: "немає"}\n")
                                if (info.profiles.isEmpty()) append("Профілів не знайдено\n")
                                info.profiles.forEach { append("• ${it.name}: ${it.streamUri ?: "?"}\n") }
                                append("\nВстав шляхи з цих адрес у поля вище (частина після порту).")
                            }
                        }.getOrElse { "Помилка ONVIF: ${it.message}" }
                    }
                    busy = false
                }
            }) { Text("Автопошук (ONVIF)") }
        }
        if (log.isNotEmpty()) Text(log, style = MaterialTheme.typography.bodySmall)
    }
}
