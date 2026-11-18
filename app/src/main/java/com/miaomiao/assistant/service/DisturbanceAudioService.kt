package com.miaomiao.assistant.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.MediaPlayer
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.content.ContextCompat
import com.miaomiao.assistant.MainActivity
import com.miaomiao.assistant.core.DisturbanceMode
import com.miaomiao.assistant.core.RandomAudioSession
import kotlin.random.Random

/** Process-only state. Selecting a mode never arms playback across reboot or process death. */
object DisturbanceAudioState {
    data class Status(val mode: DisturbanceMode? = null, val streams: Int = 0, val message: String = "未启动")
    var current = Status()
        private set
    private val observers = linkedSetOf<(Status) -> Unit>()
    fun observe(observer: (Status) -> Unit) { observers += observer; observer(current) }
    fun remove(observer: (Status) -> Unit) { observers -= observer }
    internal fun update(status: Status) {
        current = status
        observers.toList().forEach { it(status) }
    }
}

/** Explicitly started local media, independent from accessibility and QQ message handling. */
class DisturbanceAudioService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
    private lateinit var audio: AudioManager
    private lateinit var session: MediaSession
    private lateinit var queue: RandomAudioSession
    private var focusRequest: AudioFocusRequest? = null
    private var hasFocus = false
    private var timerWake: PowerManager.WakeLock? = null
    private var receiverRegistered = false
    private var ending = false
    private var stoppingReason = "已停止"
    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT ->
                finish("播放被通话或其他音频中断，请手动重新启动")
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK ->
                finish("其他应用需要音频，播放已停止")
        }
    }
    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) finish("耳机已断开，播放已停止")
        }
    }

    override fun onCreate() {
        super.onCreate()
        audio = getSystemService(AudioManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "打扰模式音频", NotificationManager.IMPORTANCE_LOW).apply {
                setSound(null, null)
                enableVibration(false)
            })
        session = MediaSession(this, "DisturbanceAudio").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onStop() { finish("已停止") }
                override fun onPause() { finish("已停止") }
            }, main)
            setPlaybackState(PlaybackState.Builder().setActions(PlaybackState.ACTION_STOP or PlaybackState.ACTION_PAUSE)
                .setState(PlaybackState.STATE_STOPPED, 0, 0f).build())
        }
        ContextCompat.registerReceiver(this, noisyReceiver, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            ContextCompat.RECEIVER_NOT_EXPORTED)
        receiverRegistered = true
        val clips = runCatching {
            assets.list("disturbance_audio").orEmpty().filter { it.endsWith(".mp3") || it.endsWith(".m4a") }.sorted()
        }.getOrDefault(emptyList())
        queue = RandomAudioSession(clips, schedule = { delay, task ->
            val runnable = Runnable { task() }
            main.postDelayed(runnable, delay)
            RandomAudioSession.Cancel { main.removeCallbacks(runnable) }
        }, play = ::play, choose = { Random.nextInt(it) }, changed = { mode, streams, error ->
            if (mode == null) {
                if (!ending) finish(error ?: "已停止")
            } else {
                val message = if (streams > 0) "播放中 · $streams 路音频" else "等待下一分钟播放"
                DisturbanceAudioState.update(DisturbanceAudioState.Status(mode, streams, message))
            }
        })
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            finish("已停止")
            return START_NOT_STICKY
        }
        val mode = DisturbanceMode.parse(intent?.getStringExtra(EXTRA_MODE))
        if (intent?.action != ACTION_START || mode == null) {
            finish("未启动")
            return START_NOT_STICKY
        }
        ending = true
        queue.stop()
        ending = false
        releaseTimerWake()
        try {
            val notification = notification(mode)
            if (Build.VERSION.SDK_INT >= 29)
                startForeground(NOTIFICATION, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            else startForeground(NOTIFICATION, notification)
            if (!requestFocus()) {
                finish("当前无法获得音频焦点，请稍后重试")
                return START_NOT_STICKY
            }
            // Keep the minute clock running while the screen is off between clips.
            if (mode == DisturbanceMode.MINUTE) {
                timerWake = getSystemService(PowerManager::class.java).newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK, "$packageName:disturbance-minute").apply {
                    setReferenceCounted(false)
                    @Suppress("WakelockTimeout")
                    acquire()
                }
            }
            session.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, mode.title).build())
            session.setPlaybackState(PlaybackState.Builder().setActions(PlaybackState.ACTION_STOP or PlaybackState.ACTION_PAUSE)
                .setState(PlaybackState.STATE_PLAYING, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f).build())
            session.isActive = true
            queue.start(mode)
        } catch (_: Exception) {
            finish("音频服务未能启动，请返回设置后重试")
        }
        return START_NOT_STICKY
    }

    @Suppress("DEPRECATION")
    private fun requestFocus(): Boolean {
        if (hasFocus) return true
        hasFocus = if (Build.VERSION.SDK_INT >= 26) {
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(attributes)
                .setWillPauseWhenDucked(true).setOnAudioFocusChangeListener(focusListener, main).build()
            focusRequest = request
            audio.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        } else audio.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC,
            AudioManager.AUDIOFOCUS_GAIN) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        return hasFocus
    }

    private fun play(file: String, volume: Float, ended: (Boolean) -> Unit): RandomAudioSession.Playback {
        val player = MediaPlayer()
        var released = false
        var watchdog: Runnable? = null
        fun complete(success: Boolean) { if (!released) ended(success) }
        val playback = RandomAudioSession.Playback {
            if (!released) {
                released = true
                watchdog?.let(main::removeCallbacks)
                player.setOnPreparedListener(null)
                player.setOnCompletionListener(null)
                player.setOnErrorListener(null)
                runCatching { player.release() }
            }
        }
        try {
            player.setAudioAttributes(attributes)
            player.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK)
            player.setVolume(volume, volume)
            player.setOnCompletionListener { complete(true) }
            player.setOnErrorListener { _, _, _ -> complete(false); true }
            player.setOnPreparedListener {
                if (!released) {
                    watchdog?.let(main::removeCallbacks)
                    runCatching {
                        player.start()
                        watchdog = Runnable { complete(false) }.also {
                            main.postDelayed(it, player.duration.toLong().coerceIn(1_000L, 3_600_000L) + 5_000L)
                        }
                    }.onFailure { complete(false) }
                }
            }
            assets.openFd("disturbance_audio/$file").use {
                player.setDataSource(it.fileDescriptor, it.startOffset, it.length)
            }
            watchdog = Runnable { complete(false) }.also { main.postDelayed(it, 8_000L) }
            player.prepareAsync()
        } catch (error: Exception) {
            playback.release()
            throw error
        }
        return playback
    }

    @Suppress("DEPRECATION")
    private fun notification(mode: DisturbanceMode): Notification {
        val open = PendingIntent.getActivity(this, NOTIFICATION, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, NOTIFICATION, Intent(this, DisturbanceAudioService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL) else Notification.Builder(this)
        return builder.setSmallIcon(android.R.drawable.ic_media_play).setContentTitle("${mode.title}运行中")
            .setContentText("点击停止结束所有音频；音量跟随媒体音量").setContentIntent(open)
            .setOngoing(true).setOnlyAlertOnce(true).setCategory(Notification.CATEGORY_TRANSPORT)
            .addAction(android.R.drawable.ic_media_pause, "停止", stop)
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0)).build()
    }

    private fun releaseTimerWake() {
        timerWake?.let { if (it.isHeld) it.release() }
        timerWake = null
    }

    private fun finish(message: String) {
        if (ending) return
        ending = true
        stoppingReason = message
        if (::queue.isInitialized) queue.stop()
        releaseTimerWake()
        DisturbanceAudioState.update(DisturbanceAudioState.Status(message = message))
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        ending = true
        if (::queue.isInitialized) queue.stop()
        main.removeCallbacksAndMessages(null)
        releaseTimerWake()
        if (Build.VERSION.SDK_INT >= 26) focusRequest?.let { audio.abandonAudioFocusRequest(it) }
        else {
            @Suppress("DEPRECATION")
            audio.abandonAudioFocus(focusListener)
        }
        hasFocus = false
        if (receiverRegistered) unregisterReceiver(noisyReceiver)
        if (::session.isInitialized) { session.isActive = false; session.release() }
        DisturbanceAudioState.update(DisturbanceAudioState.Status(message = stoppingReason))
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL = "disturbance_audio"
        private const val NOTIFICATION = 6210
        private const val ACTION_START = "com.miaomiao.assistant.audio.START"
        private const val ACTION_STOP = "com.miaomiao.assistant.audio.STOP"
        private const val EXTRA_MODE = "mode"

        fun start(context: Context, mode: DisturbanceMode) {
            DisturbanceAudioState.update(DisturbanceAudioState.Status(mode, 0, "正在启动…"))
            runCatching {
                ContextCompat.startForegroundService(context,
                    Intent(context, DisturbanceAudioService::class.java).setAction(ACTION_START).putExtra(EXTRA_MODE, mode.name))
            }.onFailure { DisturbanceAudioState.update(DisturbanceAudioState.Status(message = "系统未允许启动，请从设置页重试")) }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, DisturbanceAudioService::class.java))
            DisturbanceAudioState.update(DisturbanceAudioState.Status(message = "已停止"))
        }
    }
}
