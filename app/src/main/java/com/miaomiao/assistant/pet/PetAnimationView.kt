package com.miaomiao.assistant.pet

import android.content.Context
import android.graphics.Canvas
import android.graphics.Movie
import android.os.SystemClock
import android.view.View
import android.view.MotionEvent
import android.view.ViewConfiguration
import java.util.concurrent.Executors

/** Native GIF playback also works on API 24; no WebView, network or desktop runtime. */
@Suppress("DEPRECATION")
class PetAnimationView(context: Context) : View(context) {
    private val decoder = Executors.newSingleThreadExecutor()
    private val cache = object : LinkedHashMap<String, Movie>(3, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Movie>?): Boolean = size > 2
    }
    private var movie: Movie? = null
    private var began = 0L
    @Volatile private var generation = 0
    @Volatile private var disposed = false
    private var paused = false
    private var loop = true
    private var completed: (() -> Unit)? = null
    var failed: (() -> Unit)? = null
    /** Returns whether this gesture has crossed the drag threshold. Preview views leave this null. */
    var pointer: ((MotionEvent) -> Boolean)? = null
    private var longPressed = false
    private val longPress = Runnable { if (!disposed && !paused) longPressed = performLongClick() }

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        contentDescription = "大肥鱼宠物，点击互动，拖动移动，长按打开设置"
    }

    fun play(animation: PetAssets.Animation, repeat: Boolean, ended: (() -> Unit)? = null) {
        if (disposed) return
        val token = ++generation
        loop = repeat
        completed = ended
        fun install(value: Movie?) {
            if (disposed || token != generation) return
            if (value == null) { failed?.invoke(); return }
            cache[animation.file] = value
            movie = value
            began = SystemClock.uptimeMillis()
            invalidate()
        }
        cache[animation.file]?.let { install(it); return }
        movie = null
        invalidate()
        decoder.execute {
            if (disposed || token != generation) return@execute
            val loaded = runCatching { context.assets.open("dsh_pet/${animation.file}").use(Movie::decodeStream) }.getOrNull()
            post { install(loaded) }
        }
    }

    fun pause(value: Boolean) {
        if (paused == value) return
        paused = value
        if (value) removeCallbacks(longPress)
        if (!value) { began = SystemClock.uptimeMillis(); invalidate() }
    }

    override fun performClick(): Boolean = super.performClick()

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val listener = pointer ?: return super.onTouchEvent(event)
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
            MotionEvent.ACTION_CANCEL -> removeCallbacks(longPress)
        }
        return true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val frame = movie ?: return
        val duration = frame.duration().coerceAtLeast(1)
        val elapsed = (SystemClock.uptimeMillis() - began).coerceAtLeast(0L)
        frame.setTime(if (!loop && elapsed >= duration) duration - 1 else (elapsed % duration).toInt())
        val scale = minOf(width.toFloat() / frame.width().coerceAtLeast(1), height.toFloat() / frame.height().coerceAtLeast(1))
        canvas.save()
        canvas.translate((width - frame.width() * scale) / 2, (height - frame.height() * scale) / 2)
        canvas.scale(scale, scale)
        frame.draw(canvas, 0f, 0f)
        canvas.restore()
        if (paused || disposed) return
        if (!loop && elapsed >= duration) {
            val callback = completed
            completed = null
            val token = generation
            callback?.let { post { if (!disposed && token == generation) it() } }
        } else postInvalidateDelayed(83L)
    }

    fun dispose() {
        disposed = true
        generation++
        completed = null
        failed = null
        pointer = null
        removeCallbacks(longPress)
        movie = null
        cache.clear()
        decoder.shutdownNow()
    }
}
