package com.dualcam.app

import android.content.Context
import android.media.MediaCodec
import android.media.MediaMuxer
import android.os.Handler
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.MediaFormatUtil
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.FormatHolder
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.common.MediaItem
import java.io.File

/**
 * Записує стислий відеопотік (H.264/H.265) без перекодування прямо під час перегляду:
 * відеорендерер ExoPlayer віддає сюди кожен пакет, а ми пишемо його у MP4 через MediaMuxer.
 */
@UnstableApi
class StreamRecorder {
    private var muxer: MediaMuxer? = null
    private var track = -1
    private var baseUs = -1L
    private var lastUs = 0L
    private var file: File? = null
    @Volatile var recording = false
        private set
    @Volatile var lastError: String? = null

    @Synchronized fun start(target: File) {
        file = target; recording = true; lastError = null
        muxer = null; track = -1; baseUs = -1L; lastUs = 0L
    }

    @Synchronized fun stop(): File? {
        recording = false
        val f = file
        val m = muxer
        muxer = null
        if (m == null) { f?.delete(); return null }
        return try { m.stop(); m.release(); f } catch (e: Exception) { f?.delete(); null }
    }

    @Synchronized fun onSample(format: Format, buffer: DecoderInputBuffer) {
        if (!recording) return
        val data = buffer.data ?: return
        if (muxer == null) {
            if (!buffer.isKeyFrame) return // починаємо запис з ключового кадру
            try {
                val mf = MediaFormatUtil.createMediaFormatFromFormat(format)
                if (format.sampleMimeType == MimeTypes.VIDEO_H265) {
                    val all = format.initializationData.fold(ByteArray(0)) { a, b -> a + b }
                    if (all.isNotEmpty()) mf.setByteBuffer("csd-0", java.nio.ByteBuffer.wrap(all))
                    mf.removeKey("csd-1"); mf.removeKey("csd-2")
                }
                if (format.width <= 0) { mf.setInteger("width", 1920); mf.setInteger("height", 1080) }
                val m = MediaMuxer(file!!.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                track = m.addTrack(mf); m.start(); muxer = m
                baseUs = buffer.timeUs
            } catch (e: Exception) {
                lastError = e.message; recording = false; return
            }
        }
        val ts = maxOf(buffer.timeUs - baseUs, lastUs); lastUs = ts
        val info = MediaCodec.BufferInfo()
        val d = data.duplicate()
        info.set(d.position(), d.remaining(), ts, if (buffer.isKeyFrame) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
        try { muxer!!.writeSampleData(track, d, info) } catch (e: Exception) { lastError = e.message }
    }
}

@UnstableApi
private class RecordingVideoRenderer(
    context: Context, handler: Handler?, listener: androidx.media3.exoplayer.video.VideoRendererEventListener?,
    private val recorder: StreamRecorder,
) : MediaCodecVideoRenderer(context, MediaCodecSelector.DEFAULT, 5000, false, handler, listener, 50) {
    private var inFormat: Format? = null

    override fun onInputFormatChanged(formatHolder: FormatHolder): DecoderReuseEvaluation? {
        inFormat = formatHolder.format
        return super.onInputFormatChanged(formatHolder)
    }

    override fun onQueueInputBuffer(buffer: DecoderInputBuffer) {
        inFormat?.let { recorder.onSample(it, buffer) }
        super.onQueueInputBuffer(buffer)
    }
}

@UnstableApi
fun buildRtspPlayer(context: Context, recorder: StreamRecorder): ExoPlayer {
    val renderers = RenderersFactory { handler, videoListener, _, _, _ ->
        arrayOf<Renderer>(RecordingVideoRenderer(context, handler, videoListener, recorder))
    }
    return ExoPlayer.Builder(context, renderers).build()
}

@UnstableApi
fun ExoPlayer.playRtsp(url: String) {
    val src = RtspMediaSource.Factory().setForceUseRtpTcp(true).createMediaSource(MediaItem.fromUri(url))
    setMediaSource(src); prepare(); playWhenReady = true
}
