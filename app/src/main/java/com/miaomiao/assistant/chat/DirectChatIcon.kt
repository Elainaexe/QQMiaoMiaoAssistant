package com.miaomiao.assistant.chat

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable

/** Small locally drawn line icons; no assets are copied from the reference client. */
class DirectChatIcon(private val kind: Kind, private val color: Int) : Drawable() {
    enum class Kind { MENU, NEW_CHAT, MORE, SEND, STOP, COPY, RETRY, SETTINGS, BACK, PAW, THINK,
        PLUS, CLOSE, CAMERA, IMAGE, FILE, SEARCH, PIN, EDIT, MULTI, DELETE, VOICE, KEYBOARD, LIKE, DISLIKE, SHARE }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = this@DirectChatIcon.color
        style = Paint.Style.STROKE; strokeWidth = 1.7f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    override fun draw(canvas: Canvas) {
        val checkpoint = canvas.save()
        canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
        canvas.scale(bounds.width() / 24f, bounds.height() / 24f)
        fun line(x: Float, y: Float, xx: Float, yy: Float) = canvas.drawLine(x, y, xx, yy, paint)
        when (kind) {
            Kind.MENU -> { line(4f, 7f, 20f, 7f); line(4f, 16f, 14f, 16f) }
            Kind.NEW_CHAT -> {
                val path = Path().apply {
                    moveTo(6f, 19f); lineTo(3f, 21f); lineTo(4f, 16f)
                    cubicTo(-1f, 6f, 8f, 0f, 16f, 3f); cubicTo(27f, 7f, 23f, 22f, 11f, 21f); lineTo(6f, 19f)
                }
                canvas.drawPath(path, paint); line(8f, 11f, 17f, 11f); line(12.5f, 6.5f, 12.5f, 15.5f)
            }
            Kind.MORE -> { paint.style = Paint.Style.FILL; for (x in listOf(5f, 12f, 19f)) canvas.drawCircle(x, 12f, 1.5f, paint); paint.style = Paint.Style.STROKE }
            Kind.SEND -> { line(12f, 19f, 12f, 5f); line(6f, 11f, 12f, 5f); line(12f, 5f, 18f, 11f) }
            Kind.STOP -> { paint.style = Paint.Style.FILL; canvas.drawRoundRect(6f, 6f, 18f, 18f, 2f, 2f, paint); paint.style = Paint.Style.STROKE }
            Kind.COPY -> { canvas.drawRoundRect(4f, 7f, 16f, 20f, 3f, 3f, paint); canvas.drawPath(Path().apply { moveTo(9f, 4f); lineTo(17f, 4f); quadTo(20f, 4f, 20f, 7f); lineTo(20f, 15f) }, paint) }
            Kind.RETRY -> { canvas.drawArc(4f, 4f, 20f, 20f, 40f, 305f, false, paint); line(20f, 3f, 20f, 9f); line(14f, 9f, 20f, 9f) }
            Kind.SETTINGS -> {
                canvas.drawCircle(12f, 12f, 7f, paint); canvas.drawCircle(12f, 12f, 2.5f, paint)
                for (i in 0..7) { canvas.save(); canvas.rotate(i * 45f, 12f, 12f); line(12f, 2f, 12f, 5f); canvas.restore() }
            }
            Kind.BACK -> { line(15f, 5f, 8f, 12f); line(8f, 12f, 15f, 19f) }
            Kind.PAW -> {
                paint.style = Paint.Style.FILL
                canvas.drawOval(7f, 12f, 17f, 21f, paint)
                canvas.drawOval(2f, 7f, 7f, 13f, paint); canvas.drawOval(7f, 2f, 12f, 9f, paint)
                canvas.drawOval(13f, 2f, 18f, 9f, paint); canvas.drawOval(18f, 7f, 23f, 13f, paint)
                paint.style = Paint.Style.STROKE
            }
            Kind.THINK -> {
                canvas.drawOval(3f, 7f, 21f, 17f, paint)
                canvas.save(); canvas.rotate(60f, 12f, 12f); canvas.drawOval(3f, 7f, 21f, 17f, paint); canvas.restore()
                canvas.save(); canvas.rotate(-60f, 12f, 12f); canvas.drawOval(3f, 7f, 21f, 17f, paint); canvas.restore()
            }
            Kind.PLUS -> { canvas.drawCircle(12f, 12f, 9f, paint); line(7f, 12f, 17f, 12f); line(12f, 7f, 12f, 17f) }
            Kind.CLOSE -> { canvas.drawCircle(12f, 12f, 9f, paint); line(8f, 8f, 16f, 16f); line(8f, 16f, 16f, 8f) }
            Kind.CAMERA -> {
                canvas.drawPath(Path().apply { moveTo(3f, 7f); lineTo(7f, 7f); lineTo(9f, 4f); lineTo(15f, 4f); lineTo(17f, 7f); lineTo(21f, 7f); lineTo(21f, 20f); lineTo(3f, 20f); close() }, paint)
                canvas.drawCircle(12f, 13f, 4f, paint)
            }
            Kind.IMAGE -> {
                canvas.drawRoundRect(3f, 3f, 21f, 21f, 3f, 3f, paint); canvas.drawCircle(8f, 8f, 1.6f, paint)
                canvas.drawPath(Path().apply { moveTo(4f, 18f); lineTo(11f, 11f); lineTo(15f, 15f); lineTo(18f, 12f); lineTo(21f, 15f) }, paint)
            }
            Kind.FILE -> { canvas.drawPath(Path().apply { moveTo(15f, 7f); lineTo(7f, 15f); cubicTo(3f, 19f, 9f, 25f, 14f, 19f); lineTo(20f, 12f); cubicTo(25f, 5f, 16f, -1f, 11f, 5f); lineTo(5f, 12f) }, paint) }
            Kind.SEARCH -> { canvas.drawCircle(10f, 10f, 6f, paint); line(14.5f, 14.5f, 21f, 21f) }
            Kind.PIN -> { canvas.drawPath(Path().apply { moveTo(9f, 3f); lineTo(20f, 10f); lineTo(16f, 11f); lineTo(12f, 17f); lineTo(5f, 12f); lineTo(9f, 7f); close() }, paint); line(9f, 15f, 4f, 22f) }
            Kind.EDIT -> { canvas.drawPath(Path().apply { moveTo(4f, 20f); lineTo(5f, 14f); lineTo(16f, 3f); lineTo(21f, 8f); lineTo(10f, 19f); close() }, paint); line(4f, 22f, 21f, 22f) }
            Kind.MULTI -> { for (y in listOf(6f, 12f, 18f)) { canvas.drawCircle(5f, y, 1.8f, paint); line(11f, y, 21f, y) } }
            Kind.DELETE -> { line(4f, 6f, 20f, 6f); line(9f, 3f, 15f, 3f); canvas.drawPath(Path().apply { moveTo(6f, 7f); lineTo(7f, 21f); lineTo(17f, 21f); lineTo(18f, 7f) }, paint); line(10f, 10f, 10f, 17f); line(14f, 10f, 14f, 17f) }
            Kind.VOICE -> { canvas.drawRoundRect(9f, 3f, 15f, 15f, 3f, 3f, paint); canvas.drawArc(5f, 6f, 19f, 19f, 0f, 180f, false, paint); line(12f, 19f, 12f, 22f) }
            Kind.KEYBOARD -> {
                canvas.drawRoundRect(2f, 5f, 22f, 20f, 2f, 2f, paint)
                for (y in listOf(9f, 13f)) for (x in listOf(6f, 10f, 14f, 18f)) line(x, y, x, y)
                line(8f, 17f, 16f, 17f)
            }
            Kind.LIKE, Kind.DISLIKE -> {
                canvas.save(); if (kind == Kind.DISLIKE) canvas.rotate(180f, 12f, 12f)
                canvas.drawPath(Path().apply { moveTo(3f, 10f); lineTo(7f, 10f); lineTo(7f, 20f); lineTo(3f, 20f); close(); moveTo(7f, 11f); lineTo(12f, 3f); lineTo(15f, 4f); lineTo(14f, 10f); lineTo(21f, 10f); lineTo(19f, 20f); lineTo(7f, 20f) }, paint); canvas.restore()
            }
            Kind.SHARE -> { canvas.drawPath(Path().apply { moveTo(4f, 19f); cubicTo(6f, 11f, 10f, 10f, 14f, 10f); lineTo(14f, 4f); lineTo(22f, 11f); lineTo(14f, 18f); lineTo(14f, 13f); quadTo(9f, 12f, 4f, 19f) }, paint) }
        }
        canvas.restoreToCount(checkpoint)
    }
    override fun setAlpha(alpha: Int) { paint.alpha = alpha; invalidateSelf() }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter; invalidateSelf() }
    @Deprecated("Deprecated in Java") override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
