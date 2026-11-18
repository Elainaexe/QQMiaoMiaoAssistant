package com.miaomiao.assistant.service

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.Handler
import com.miaomiao.assistant.R
import com.miaomiao.assistant.util.HistoryLog

/** Local asynchronous audio; notification follows its start rather than the end of the clip. */
internal class GenshinLaunchCue(context: Context, private val handler: Handler) {
    private val app = context.applicationContext
    private val audio = app.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
    private var player: MediaPlayer? = null
    private var focusRequest: AudioFocusRequest? = null
    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
            releaseAudio()
    }
    private var prepareTimeout: Runnable? = null
    private var announcement: Runnable? = null
    var announcementPending = false
        private set

    fun play(allowed: () -> Boolean, announce: () -> Unit) {
        cancel()
        announcementPending = true
        val notice = Runnable {
            announcement = null
            announcementPending = false
            if (allowed()) announce() else cancel()
        }
        announcement = notice
        var scheduled = false
        fun scheduleNotice() {
            if (announcement !== notice || scheduled) return
            scheduled = true
            prepareTimeout?.let(handler::removeCallbacks)
            prepareTimeout = null
            handler.postDelayed(notice, 1_000L)
        }
        try {
            val preparedPlayer = MediaPlayer()
            player = preparedPlayer
            preparedPlayer.setAudioAttributes(attributes)
            preparedPlayer.setOnPreparedListener { ready ->
                if (player !== ready) return@setOnPreparedListener
                if (!allowed()) { cancel(); return@setOnPreparedListener }
                try {
                    if (requestFocus()) {
                        ready.start()
                        HistoryLog.add("原神启动彩蛋：音频已开始，约1秒后显示启动提示")
                    } else {
                        releaseAudio()
                        HistoryLog.add("原神启动彩蛋：当前音频焦点不可用，保留文字提示")
                    }
                } catch (_: Exception) { releaseAudio() }
                scheduleNotice()
            }
            preparedPlayer.setOnCompletionListener { if (player === it) releaseAudio() }
            preparedPlayer.setOnErrorListener { failed, _, _ ->
                if (player === failed) { releaseAudio(); scheduleNotice() }
                true
            }
            app.resources.openRawResourceFd(R.raw.genshin_start).use { source ->
                preparedPlayer.setDataSource(source.fileDescriptor, source.startOffset, source.length)
            }
            prepareTimeout = Runnable { releaseAudio(); scheduleNotice() }.also { handler.postDelayed(it, 3_000L) }
            preparedPlayer.prepareAsync()
        } catch (_: Exception) {
            releaseAudio()
            scheduleNotice()
        }
    }

    @Suppress("DEPRECATION")
    private fun requestFocus(): Boolean {
        val result = if (Build.VERSION.SDK_INT >= 26) {
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(attributes).setOnAudioFocusChangeListener(focusListener, handler).build()
            focusRequest = request
            audio.requestAudioFocus(request)
        } else audio.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        return result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    @Suppress("DEPRECATION")
    private fun releaseAudio() {
        player?.let { runCatching { it.release() } }
        player = null
        if (Build.VERSION.SDK_INT >= 26) focusRequest?.let { audio.abandonAudioFocusRequest(it) }
        else audio.abandonAudioFocus(focusListener)
        focusRequest = null
    }

    fun cancel() {
        prepareTimeout?.let(handler::removeCallbacks)
        announcement?.let(handler::removeCallbacks)
        prepareTimeout = null
        announcement = null
        announcementPending = false
        releaseAudio()
    }
}
