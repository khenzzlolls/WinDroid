package com.windroid.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.hypot

class MousePadView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xff718096.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }
    private val knob = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xffcbd5e1.toInt()
        style = Paint.Style.FILL
    }
    private val center = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xff475569.toInt()
        style = Paint.Style.FILL
    }
    private var activeX = 0f
    private var activeY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var active = false
    var onMove: ((Int, Int) -> Unit)? = null

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val radius = minOf(width, height) * 0.39f
        canvas.drawCircle(cx, cy, radius, ring)
        canvas.drawCircle(cx, cy, 4f, center)
        val kx = if (active) activeX else cx
        val ky = if (active) activeY else cy
        canvas.drawCircle(kx, ky, radius * 0.32f, knob)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val cx = width / 2f
        val cy = height / 2f
        val radius = minOf(width, height) * 0.36f
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                active = true
                lastX = event.x
                lastY = event.y
                activeX = event.x.coerceIn(cx - radius, cx + radius)
                activeY = event.y.coerceIn(cy - radius, cy + radius)
                parent?.requestDisallowInterceptTouchEvent(true)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - lastX
                val dy = event.y - lastY
                val distance = hypot(event.x - cx, event.y - cy).coerceAtLeast(1f)
                val factor = if (distance > radius) radius / distance else 1f
                activeX = cx + (event.x - cx) * factor
                activeY = cy + (event.y - cy) * factor
                lastX = event.x
                lastY = event.y
                onMove?.invoke((dx * 2.2f).toInt(), (dy * 2.2f).toInt())
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                active = false
                invalidate()
                return true
            }
        }
        return true
    }
}