package com.dualcam.app

import android.util.Base64
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Мінімальний ONVIF-клієнт (SOAP по HTTP): профілі, RTSP-адреси та PTZ. */
object Onvif {
    data class Profile(val token: String, val name: String, val streamUri: String?)
    data class Info(val mediaUrl: String?, val ptzUrl: String?, val profiles: List<Profile>)

    private fun wsse(user: String, pass: String): String {
        val nonce = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val created = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date())
        val sha = MessageDigest.getInstance("SHA-1")
        sha.update(nonce); sha.update(created.toByteArray()); sha.update(pass.toByteArray())
        val digest = Base64.encodeToString(sha.digest(), Base64.NO_WRAP)
        return """<Security xmlns="http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-wssecurity-secext-1.0.xsd"><UsernameToken><Username>$user</Username><Password Type="http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-username-token-profile-1.0#PasswordDigest">$digest</Password><Nonce EncodingType="http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-soap-message-security-1.0#Base64Binary">${Base64.encodeToString(nonce, Base64.NO_WRAP)}</Nonce><Created xmlns="http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-wssecurity-utility-1.0.xsd">$created</Created></UsernameToken></Security>"""
    }

    private fun call(url: String, cfg: CameraConfig, body: String): String {
        val env = """<?xml version="1.0" encoding="utf-8"?><s:Envelope xmlns:s="http://www.w3.org/2003/05/soap-envelope"><s:Header>${wsse(cfg.user, cfg.password)}</s:Header><s:Body>$body</s:Body></s:Envelope>"""
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"; c.doOutput = true
            c.connectTimeout = 5000; c.readTimeout = 8000
            c.setRequestProperty("Content-Type", "application/soap+xml; charset=utf-8")
            c.outputStream.use { it.write(env.toByteArray()) }
            val stream = if (c.responseCode in 200..299) c.inputStream else c.errorStream
            val text = stream?.bufferedReader()?.readText().orEmpty()
            if (c.responseCode !in 200..299) error("ONVIF HTTP ${c.responseCode}: ${text.take(200)}")
            return text
        } finally { c.disconnect() }
    }

    private fun first(xml: String, tag: String): String? =
        Regex("<(?:\\w+:)?$tag[^>]*>(.*?)</(?:\\w+:)?$tag>", RegexOption.DOT_MATCHES_ALL)
            .find(xml)?.groupValues?.get(1)?.trim()

    /** Перепризначає хост у XAddr, бо камери часто повертають внутрішню адресу. */
    private fun fixHost(xaddr: String, cfg: CameraConfig): String {
        val u = URL(xaddr)
        return "http://${cfg.host}:${if (u.port == -1) cfg.onvifPort else u.port}${u.path}"
    }

    fun discover(cfg: CameraConfig): Info {
        val dev = "http://${cfg.host}:${cfg.onvifPort}/onvif/device_service"
        val caps = call(dev, cfg, """<GetCapabilities xmlns="http://www.onvif.org/ver10/device/wsdl"><Category>All</Category></GetCapabilities>""")
        val media = Regex("<(?:\\w+:)?Media>.*?<(?:\\w+:)?XAddr>(.*?)</", RegexOption.DOT_MATCHES_ALL)
            .find(caps)?.groupValues?.get(1)?.let { fixHost(it, cfg) }
        val ptz = Regex("<(?:\\w+:)?PTZ>.*?<(?:\\w+:)?XAddr>(.*?)</", RegexOption.DOT_MATCHES_ALL)
            .find(caps)?.groupValues?.get(1)?.let { fixHost(it, cfg) }
        if (media == null) return Info(null, ptz, emptyList())
        val prof = call(media, cfg, """<GetProfiles xmlns="http://www.onvif.org/ver10/media/wsdl"/>""")
        val profiles = Regex("<(?:\\w+:)?Profiles[^>]*token=\"([^\"]+)\"[^>]*>(.*?)</(?:\\w+:)?Profiles>", RegexOption.DOT_MATCHES_ALL)
            .findAll(prof).map { m ->
                val token = m.groupValues[1]
                val name = first(m.groupValues[2], "Name") ?: token
                val uri = runCatching {
                    first(call(media, cfg, """<GetStreamUri xmlns="http://www.onvif.org/ver10/media/wsdl"><StreamSetup><Stream xmlns="http://www.onvif.org/ver10/schema">RTP-Unicast</Stream><Transport xmlns="http://www.onvif.org/ver10/schema"><Protocol>RTSP</Protocol></Transport></StreamSetup><ProfileToken>$token</ProfileToken></GetStreamUri>"""), "Uri")
                }.getOrNull()
                Profile(token, name, uri)
            }.toList()
        return Info(media, ptz, profiles)
    }

    fun move(ptzUrl: String, cfg: CameraConfig, token: String, x: Float, y: Float, zoom: Float = 0f) {
        call(ptzUrl, cfg, """<ContinuousMove xmlns="http://www.onvif.org/ver20/ptz/wsdl"><ProfileToken>$token</ProfileToken><Velocity><PanTilt xmlns="http://www.onvif.org/ver10/schema" x="$x" y="$y"/><Zoom xmlns="http://www.onvif.org/ver10/schema" x="$zoom"/></Velocity></ContinuousMove>""")
    }

    fun stop(ptzUrl: String, cfg: CameraConfig, token: String) {
        call(ptzUrl, cfg, """<Stop xmlns="http://www.onvif.org/ver20/ptz/wsdl"><ProfileToken>$token</ProfileToken><PanTilt>true</PanTilt><Zoom>true</Zoom></Stop>""")
    }

    fun gotoHome(ptzUrl: String, cfg: CameraConfig, token: String) {
        call(ptzUrl, cfg, """<GotoHomePosition xmlns="http://www.onvif.org/ver20/ptz/wsdl"><ProfileToken>$token</ProfileToken></GotoHomePosition>""")
    }
}
