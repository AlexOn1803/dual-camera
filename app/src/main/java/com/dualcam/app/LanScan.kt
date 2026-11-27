package com.dualcam.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket

/** Сканує підмережу /24 власного Wi-Fi: шукає пристрої з відкритими RTSP/HTTP портами. */
object LanScan {
    data class Host(val ip: String, val ports: List<Int>)

    private val PORTS = listOf(554, 8554, 80, 8080, 8899, 8000)

    fun localIp(): String? = NetworkInterface.getNetworkInterfaces().toList()
        .filter { it.isUp && !it.isLoopback }
        .flatMap { it.inetAddresses.toList() }
        .filterIsInstance<Inet4Address>()
        .map { it.hostAddress!! }
        .firstOrNull { it.startsWith("192.168.") || it.startsWith("10.") || it.startsWith("172.") }

    private fun open(ip: String, port: Int): Boolean = try {
        Socket().use { it.connect(InetSocketAddress(ip, port), 600); true }
    } catch (_: Exception) { false }

    suspend fun scan(): Pair<String?, List<Host>> = coroutineScope {
        val me = localIp() ?: return@coroutineScope null to emptyList()
        val prefix = me.substringBeforeLast('.')
        val gate = Semaphore(64)
        val hosts = (1..254).map { n ->
            async(Dispatchers.IO) {
                val ip = "$prefix.$n"
                if (ip == me) return@async null
                val ports = PORTS.filter { gate.withPermit { open(ip, it) } }
                if (ports.isEmpty()) null else Host(ip, ports)
            }
        }.awaitAll().filterNotNull()
        me to hosts.sortedWith(compareByDescending<Host> { 554 in it.ports }.thenBy { it.ip.substringAfterLast('.').toInt() })
    }
}
