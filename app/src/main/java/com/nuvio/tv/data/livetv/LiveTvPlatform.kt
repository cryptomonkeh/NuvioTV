package com.nuvio.tv.data.livetv

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import com.nuvio.app.features.iptv.IptvRepository
import com.nuvio.app.features.iptv.redactIptvCredentials
import com.nuvio.app.port.Logger
import com.nuvio.app.port.PortPlatform

/** Wires HTPC's Live TV engine to Android: private files, logcat (credentials masked), toasts and the score chime. */
object LiveTvPlatform {
    @Volatile private var started = false

    fun init(context: Context) {
        if (started) return
        started = true
        val app = context.applicationContext
        PortPlatform.init(app.filesDir)
        Logger.sink = { level, tag, message, error ->
            val text = redactIptvCredentials(message)
            when (level) {
                5 -> Log.e("LiveTv/$tag", text, error?.let { RedactedError(it) })
                4 -> Log.w("LiveTv/$tag", text)
                3 -> Log.i("LiveTv/$tag", text)
                else -> Log.d("LiveTv/$tag", text)
            }
        }
        val main = Handler(Looper.getMainLooper())
        PortPlatform.toast = { message -> main.post { Toast.makeText(app, message, Toast.LENGTH_LONG).show() } }
        PortPlatform.chime = { favourite ->
            runCatching {
                val tone = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 60)
                tone.startTone(if (favourite) ToneGenerator.TONE_PROP_ACK else ToneGenerator.TONE_PROP_BEEP, 250)
                main.postDelayed({ tone.release() }, 400)
            }
        }
        IptvRepository.ensureLoaded()
    }

    /** Keeps the stack trace but never the message, which can hold a playlist link. */
    private class RedactedError(cause: Throwable) : Throwable(cause::class.java.simpleName) {
        init { stackTrace = cause.stackTrace }
    }
}
