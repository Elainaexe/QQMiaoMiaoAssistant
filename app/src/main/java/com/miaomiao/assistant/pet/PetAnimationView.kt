package com.miaomiao.assistant.pet

import android.content.Context
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.ViewConfiguration

/** Original-resolution local video with GPU alpha reconstruction, supported on API 24+. */
class PetAnimationView(context: Context) : TextureView(context), TextureView.SurfaceTextureListener {
    enum class Failure { ANIMATION, RENDERER }
    private data class Request(val animation: PetAssets.Animation, val repeat: Boolean, val ended: (() -> Unit)?, val token: Int)
    // Preview belongs to the Activity loop; the floating pet belongs to its own window loop.
    private val owner = Handler(requireNotNull(Looper.myLooper()))
    private var renderer: PetVideoRenderer? = null
    private var videoSurface: Surface? = null
    private var player: MediaPlayer? = null
    private var request: Request? = null
    private var generation = 0
    private var surfaceGeneration = 0
    private var prepared = false
    private var waitingCompletion = false
    private var disposed = false
    private var paused = false
    private var loadTimeout: Runnable? = null
    var failed: ((Failure) -> Unit)? = null
    /** Returns whether this gesture has crossed the drag threshold. Preview views leave this null. */
    var pointer: ((MotionEvent) -> Boolean)? = null
    private var longPressed = false
    private var touchAccepted = false
    private val longPress = Runnable { if (!disposed && !paused) longPressed = performLongClick() }

    init {
        isOpaque = false
        surfaceTextureListener = this
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        contentDescription = "大肥鱼宠物，点击互动，按住拖动甩出，飞行中点击身体计分；通知可管理"
    }

    fun play(animation: PetAssets.Animation, repeat: Boolean, ended: (() -> Unit)? = null) {
        if (disposed) return
        // Repeated sleep/drag commands should not tear down an already playing loop's codec.
        if (repeat && request?.repeat == true && request?.animation == animation) return
        generation++
        releasePlayer()
        request = Request(animation, repeat, ended, generation)
        startRequested()
    }

    private fun startRequested() {
        val pending = request ?: return
        if (disposed || paused) return
        if (!prepared && loadTimeout == null) {
            loadTimeout = Runnable { fail(pending.token) }.also { owner.postDelayed(it, 8_000L) }
        }
        val surface = videoSurface ?: return
        if (player != null) return
        try {
            val video = MediaPlayer()
            player = video
            video.setSurface(surface)
            video.setVolume(0f, 0f)
            video.isLooping = pending.repeat
            video.setOnPreparedListener {
                if (player !== video || request?.token != pending.token || disposed) return@setOnPreparedListener
                loadTimeout?.let(owner::removeCallbacks); loadTimeout = null
                prepared = true
                if (!paused) runCatching { video.start() }.onFailure { fail(pending.token) }
            }
            video.setOnCompletionListener {
                if (player === video && request?.token == pending.token && !disposed) {
                    if (paused) waitingCompletion = true else complete(pending)
                }
            }
            video.setOnErrorListener { _, _, _ ->
                if (player === video) fail(pending.token)
                true
            }
            video.setOnVideoSizeChangedListener { _, width, height ->
                if (player === video && width > 0 && height > 0 && (width != 1280 || height != 360)) fail(pending.token)
            }
            context.assets.openFd("dsh_pet/${pending.animation.file}").use {
                video.setDataSource(it.fileDescriptor, it.startOffset, it.length)
            }
            video.prepareAsync()
        } catch (_: Exception) { fail(pending.token) }
    }

    private fun complete(pending: Request) {
        if (request?.token != pending.token || disposed) return
        request = null
        releasePlayer()
        pending.ended?.invoke()
    }

    private fun fail(token: Int, failure: Failure = Failure.ANIMATION) {
        if (disposed || request?.token != token) return
        request = null
        releasePlayer()
        failed?.invoke(failure)
    }

    private fun releasePlayer() {
        loadTimeout?.let(owner::removeCallbacks); loadTimeout = null
        val video = player
        player = null
        prepared = false
        waitingCompletion = false
        video?.let {
            it.setOnPreparedListener(null); it.setOnCompletionListener(null)
            it.setOnErrorListener(null); it.setOnVideoSizeChangedListener(null)
            runCatching { it.release() }
        }
    }

    fun pause(value: Boolean) {
        if (disposed || paused == value) return
        paused = value
        if (value) {
            touchAccepted = false
            removeCallbacks(longPress)
            loadTimeout?.let(owner::removeCallbacks); loadTimeout = null
            if (prepared) runCatching { player?.pause() }.onFailure { request?.let { fail(it.token) } }
        } else {
            val pending = request
            if (waitingCompletion && pending != null) complete(pending)
            else if (prepared) runCatching { player?.start() }.onFailure { pending?.let { fail(it.token) } }
            else startRequested()
        }
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        if (disposed) return
        val token = ++surfaceGeneration
        renderer = PetVideoRenderer(surface, width, height, owner, ready = { input ->
            if (!disposed && token == surfaceGeneration) {
                videoSurface = input
                startRequested()
            }
        }, failed = { if (!disposed && token == surfaceGeneration) request?.let { fail(it.token, Failure.RENDERER) } })
        startRequested()
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
        renderer?.resize(width, height)
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        surfaceGeneration++
        // Release the codec before the SurfaceTexture it writes into. The GL worker releases output last.
        releasePlayer()
        videoSurface = null
        val old = renderer
        renderer = null
        if (old != null) old.close() else surface.release()
        return false
    }

    override fun performClick(): Boolean = super.performClick()

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val listener = pointer ?: return super.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            // Test the actual composited alpha once per grab, never allocate a bitmap per frame.
            touchAccepted = runCatching {
                val frame = getBitmap(128, 72) ?: return@runCatching false
                try {
                    val x = (event.x / width * frame.width).toInt()
                    val y = (event.y / height * frame.height).toInt()
                    x in 0 until frame.width && y in 0 until frame.height && android.graphics.Color.alpha(frame.getPixel(x, y)) >= 40
                } finally { frame.recycle() }
            }.getOrDefault(false)
        }
        if (!touchAccepted) return false
        if (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
            removeCallbacks(longPress)
            val cancel = MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_CANCEL }
            listener(cancel); cancel.recycle(); touchAccepted = false
            return true
        }
        val dragging = listener(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                longPressed = false
                postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE -> if (dragging) removeCallbacks(longPress)
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress)
                if (!dragging && !longPressed) performClick()
            }
            MotionEvent.ACTION_CANCEL -> { removeCallbacks(longPress); touchAccepted = false }
        }
        return true
    }

    fun dispose() {
        disposed = true
        generation++
        request = null
        failed = null
        pointer = null
        removeCallbacks(longPress)
        touchAccepted = false
        releasePlayer()
        // TextureView teardown calls onSurfaceTextureDestroyed; do not release its output while attached.
    }
}
