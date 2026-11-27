package com.dualcam.app

import android.content.Context
import android.net.Uri

data class CameraConfig(
    val host: String = "",
    val onvifPort: Int = 80,
    val rtspPort: Int = 554,
    val user: String = "admin",
    val password: String = "",
    val path1: String = "/stream0",
    val path2: String = "/stream1",
) {
    fun rtspUrl(path: String): String {
        val p = if (path.startsWith("/")) path else "/$path"
        val cred = if (user.isNotEmpty()) "${Uri.encode(user)}:${Uri.encode(password)}@" else ""
        return "rtsp://$cred$host:$rtspPort$p"
    }

    companion object {
        private const val PREFS = "camera"
        fun load(c: Context): CameraConfig {
            val s = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val d = CameraConfig()
            return CameraConfig(
                s.getString("host", d.host)!!, s.getInt("onvifPort", d.onvifPort),
                s.getInt("rtspPort", d.rtspPort), s.getString("user", d.user)!!,
                s.getString("password", d.password)!!, s.getString("path1", d.path1)!!,
                s.getString("path2", d.path2)!!,
            )
        }

        fun save(c: Context, v: CameraConfig) {
            c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString("host", v.host).putInt("onvifPort", v.onvifPort)
                .putInt("rtspPort", v.rtspPort).putString("user", v.user)
                .putString("password", v.password).putString("path1", v.path1)
                .putString("path2", v.path2).apply()
        }
    }
}
