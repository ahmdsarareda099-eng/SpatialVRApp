package com.spatialvr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.SystemClock
import android.util.Log
import androidx.camera.core.ImageProxy
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import kotlin.math.hypot

data class HandState(
    val detected: Boolean = false,
    val cursorX: Float = 0.5f,
    val cursorY: Float = 0.5f,
    val isPinching: Boolean = false,
    val landmarks: List<Pair<Float, Float>> = emptyList(),
    val statusText: String = "Searching"
)

class HandTracker(
    context: Context,
    private val onResult: (HandState) -> Unit
) {
    private var handLandmarker: HandLandmarker? = null
    private var isFrontCamera = false
    private var smoothX = 0.5f
    private var smoothY = 0.5f
    private var isPinching = false

    init {
        try {
            val baseOptions = BaseOptions.builder()
                .setDelegate(Delegate.CPU)
                .setModelAssetPath("hand_landmarker.task")
                .build()
            val options = HandLandmarker.HandLandmarkerOptions.builder()
                .setBaseOptions(baseOptions)
                .setMinHandDetectionConfidence(0.5f)
                .setMinHandPresenceConfidence(0.5f)
                .setMinTrackingConfidence(0.5f)
                .setNumHands(1)
                .setRunningMode(RunningMode.LIVE_STREAM)
                .setResultListener(this::handleResult)
                .setErrorListener { e ->
                    Log.e("HandTracker", "MediaPipe error", e)
                }
                .build()
            handLandmarker = HandLandmarker.createFromOptions(context, options)
        } catch (e: Exception) {
            Log.e("HandTracker", "Init failed", e)
            onResult(HandState(statusText = "InitErr: ${e.message}"))
        }
    }

    fun setFrontCamera(front: Boolean) {
        isFrontCamera = front
    }

    fun processFrame(imageProxy: ImageProxy) {
        val landmarker = handLandmarker
        if (landmarker == null) {
            imageProxy.close()
            return
        }
        try {
            val rawBitmap = imageProxy.toBitmap()
            val rotation = imageProxy.imageInfo.rotationDegrees
            val matrix = Matrix().apply {
                if (rotation != 0) postRotate(rotation.toFloat())
                if (isFrontCamera) postScale(-1f, 1f, rawBitmap.width / 2f, rawBitmap.height / 2f)
            }
            val rotated = Bitmap.createBitmap(
                rawBitmap, 0, 0, rawBitmap.width, rawBitmap.height, matrix, true
            )
            if (rotated !== rawBitmap) rawBitmap.recycle()
            val mpImage = BitmapImageBuilder(rotated).build()
            landmarker.detectAsync(mpImage, SystemClock.uptimeMillis())
        } catch (e: Exception) {
            Log.e("HandTracker", "Frame error", e)
        } finally {
            imageProxy.close()
        }
    }

    private fun handleResult(result: HandLandmarkerResult, @Suppress("UNUSED_PARAMETER") input: Any) {
        val hands = result.landmarks()
        if (hands.isEmpty()) {
            isPinching = false
            onResult(HandState(detected = false, cursorX = smoothX, cursorY = smoothY, statusText = "No hand"))
            return
        }
        val lm = hands[0]
        val indexTip = lm[8]
        val thumbTip = lm[4]
        val wrist = lm[0]
        val midMcp = lm[9]

        val handSize = hypot(midMcp.x() - wrist.x(), midMcp.y() - wrist.y()).coerceAtLeast(0.05f)
        val pinchDist = hypot(thumbTip.x() - indexTip.x(), thumbTip.y() - indexTip.y())
        val pinchRatio = pinchDist / handSize

        isPinching = if (isPinching) pinchRatio < 0.42f else pinchRatio < 0.28f

        val alpha = if (isPinching) 0.28f else 0.42f
        smoothX += (indexTip.x() - smoothX) * alpha
        smoothY += (indexTip.y() - smoothY) * alpha

        val points = lm.map { Pair(it.x(), it.y()) }
        onResult(
            HandState(
                detected = true,
                cursorX = smoothX.coerceIn(0f, 1f),
                cursorY = smoothY.coerceIn(0f, 1f),
                isPinching = isPinching,
                landmarks = points,
                statusText = if (isPinching) "PINCH" else "TRACKING"
            )
        )
    }

    fun close() {
        try {
            handLandmarker?.close()
        } catch (_: Exception) {}
        handLandmarker = null
    }
}
