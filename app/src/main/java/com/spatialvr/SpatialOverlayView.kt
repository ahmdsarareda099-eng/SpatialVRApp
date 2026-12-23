package com.spatialvr

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View

class SpatialOverlayView(context: Context) : View(context) {
    private var state = HandState()

    private val bonePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(170, 56, 189, 248)
        strokeWidth = 4f
        style = Paint.Style.STROKE
    }
    private val jointPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(220, 224, 242, 254)
        style = Paint.Style.FILL
    }
    private val cursorRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        strokeWidth = 5f
        style = Paint.Style.STROKE
    }
    private val cursorFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(180, 56, 189, 248)
        style = Paint.Style.FILL
    }

    private val connections = arrayOf(
        0 to 1, 1 to 2, 2 to 3, 3 to 4,
        0 to 5, 5 to 6, 6 to 7, 7 to 8,
        5 to 9, 9 to 10, 10 to 11, 11 to 12,
        9 to 13, 13 to 14, 14 to 15, 15 to 16,
        13 to 17, 17 to 18, 18 to 19, 19 to 20,
        0 to 17
    )

    fun updateState(newState: HandState) {
        state = newState
        postInvalidateOnAnimation()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!state.detected) return

        val pts = state.landmarks
        if (pts.size >= 21) {
            for ((a, b) in connections) {
                canvas.drawLine(
                    pts[a].first * width, pts[a].second * height,
                    pts[b].first * width, pts[b].second * height,
                    bonePaint
                )
            }
            for ((x, y) in pts) {
                canvas.drawCircle(x * width, y * height, 5f, jointPaint)
            }
        }

        val cx = state.cursorX * width
        val cy = state.cursorY * height
        if (state.isPinching) {
            cursorFill.color = Color.argb(230, 34, 197, 94)
            cursorRing.color = Color.argb(255, 134, 239, 172)
            canvas.drawCircle(cx, cy, 18f, cursorFill)
            canvas.drawCircle(cx, cy, 28f, cursorRing)
        } else {
            cursorFill.color = Color.argb(170, 56, 189, 248)
            cursorRing.color = Color.WHITE
            canvas.drawCircle(cx, cy, 10f, cursorFill)
            canvas.drawCircle(cx, cy, 20f, cursorRing)
        }
    }
}
