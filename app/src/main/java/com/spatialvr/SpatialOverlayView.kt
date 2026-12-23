package com.spatialvr

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import kotlin.math.max

class SpatialOverlayView(context: Context) : View(context) {
    private var state = HandState()

    private val bonePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(180, 56, 189, 248)
        strokeWidth = 4f
        style = Paint.Style.STROKE
    }
    private val jointPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(230, 224, 242, 254)
        style = Paint.Style.FILL
    }
    private val cursorRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        strokeWidth = 5f
        style = Paint.Style.STROKE
    }
    private val cursorFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(190, 56, 189, 248)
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

    fun mapToView(nx: Float, ny: Float, frameW: Int, frameH: Int, viewW: Int, viewH: Int): Pair<Float, Float> {
        val fw = frameW.coerceAtLeast(1).toFloat()
        val fh = frameH.coerceAtLeast(1).toFloat()
        val vw = viewW.coerceAtLeast(1).toFloat()
        val vh = viewH.coerceAtLeast(1).toFloat()
        val scale = max(vw / fw, vh / fh)
        val scaledW = fw * scale
        val scaledH = fh * scale
        val offsetX = (vw - scaledW) * 0.5f
        val offsetY = (vh - scaledH) * 0.5f
        return Pair(nx * scaledW + offsetX, ny * scaledH + offsetY)
    }

    fun updateState(newState: HandState) {
        state = newState
        postInvalidateOnAnimation()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!state.detected) return

        val pts = state.landmarks
        if (pts.size >= 21) {
            val mapped = pts.map { mapToView(it.first, it.second, state.frameW, state.frameH, width, height) }
            for ((a, b) in connections) {
                canvas.drawLine(mapped[a].first, mapped[a].second, mapped[b].first, mapped[b].second, bonePaint)
            }
            for ((x, y) in mapped) {
                canvas.drawCircle(x, y, 5f, jointPaint)
            }
        }

        val (cx, cy) = mapToView(state.cursorX, state.cursorY, state.frameW, state.frameH, width, height)
        if (state.isPinching) {
            cursorFill.color = Color.argb(235, 34, 197, 94)
            cursorRing.color = Color.argb(255, 187, 247, 208)
            canvas.drawCircle(cx, cy, 16f, cursorFill)
            canvas.drawCircle(cx, cy, 26f, cursorRing)
        } else {
            cursorFill.color = Color.argb(180, 56, 189, 248)
            cursorRing.color = Color.WHITE
            canvas.drawCircle(cx, cy, 9f, cursorFill)
            canvas.drawCircle(cx, cy, 19f, cursorRing)
        }
    }
}
