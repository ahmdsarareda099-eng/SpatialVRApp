package com.spatialvr

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Bundle
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity(), SensorEventListener {

    private lateinit var rootLayout: FrameLayout
    private lateinit var previewView: PreviewView
    private lateinit var vrBgView: View
    private lateinit var spatialContainer: FrameLayout
    private lateinit var floatingWindow: LinearLayout
    private lateinit var windowTitleBar: LinearLayout
    private lateinit var windowTitleText: TextView
    private lateinit var webView: WebView
    private lateinit var dockLayout: LinearLayout
    private lateinit var statusHud: TextView
    private lateinit var overlayView: SpatialOverlayView

    private lateinit var cameraExecutor: ExecutorService
    private lateinit var handTracker: HandTracker
    private lateinit var sensorManager: SensorManager
    private var rotSensor: Sensor? = null

    private var passthroughEnabled = true
    private var useFrontCamera = false
    private var baseYaw = 0f
    private var basePitch = 0f
    private var hasBaseOrientation = false
    private var headOffsetX = 0f
    private var headOffsetY = 0f

    private var winBaseX = 0f
    private var winBaseY = 0f
    private var wasPinching = false
    private var pinchingWeb = false
    private var draggingWindow = false
    private var dragStartHandX = 0f
    private var dragStartHandY = 0f
    private var dragStartWinX = 0f
    private var dragStartWinY = 0f
    private var webDownTime = 0L

    private val dockButtons = mutableListOf<View>()

    private val camPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startCamera()
        else Toast.makeText(this, "Camera permission required", Toast.LENGTH_LONG).show()
    }

    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemBars()

        cameraExecutor = Executors.newSingleThreadExecutor()
        sensorManager = getSystemService(SENSOR_SERVICE) as SensorManager
        rotSensor = sensorManager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)

        buildUi()

        handTracker = HandTracker(this) { state ->
            runOnUiThread { onHandUpdate(state) }
        }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            == PackageManager.PERMISSION_GRANTED
        ) {
            startCamera()
        } else {
            camPermLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    private fun buildUi() {
        rootLayout = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
        }

        previewView = PreviewView(this).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
        rootLayout.addView(previewView, matchParent())

        vrBgView = View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#050816"), Color.parseColor("#0F172A"), Color.parseColor("#1E1B4B"))
            )
            visibility = View.GONE
        }
        rootLayout.addView(vrBgView, matchParent())

        spatialContainer = FrameLayout(this)
        rootLayout.addView(spatialContainer, matchParent())

        // Floating WebView Window
        floatingWindow = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg("#CC0F172A", "#6638BDF8", 24f, 2)
            elevation = 16f
        }

        windowTitleBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = roundedBg("#991E293B", "#33FFFFFF", 20f, 1)
        }

        windowTitleText = TextView(this).apply {
            text = "YouTube"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnBack = miniBtn("<") { if (webView.canGoBack()) webView.goBack() }
        val btnReload = miniBtn("R") { webView.reload() }
        windowTitleBar.addView(windowTitleText)
        windowTitleBar.addView(btnBack)
        windowTitleBar.addView(btnReload)
        floatingWindow.addView(windowTitleBar, LinearLayout.LayoutParams(match(), dp(38)))

        webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            settings.userAgentString = settings.userAgentString.replace("; wv", "")
            webViewClient = WebViewClient()
            webChromeClient = WebChromeClient()
            setBackgroundColor(Color.parseColor("#0B1120"))
            loadUrl("https://m.youtube.com")
        }
        floatingWindow.addView(webView, LinearLayout.LayoutParams(match(), 0, 1f))

        val winW = dp(520)
        val winH = dp(260)
        val winLp = FrameLayout.LayoutParams(winW, winH, Gravity.CENTER).apply {
            bottomMargin = dp(28)
        }
        spatialContainer.addView(floatingWindow, winLp)

        // Allow touch dragging via title bar as fallback
        windowTitleBar.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    dragStartHandX = e.rawX
                    dragStartHandY = e.rawY
                    dragStartWinX = winBaseX
                    dragStartWinY = winBaseY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    winBaseX = dragStartWinX + (e.rawX - dragStartHandX)
                    winBaseY = dragStartWinY + (e.rawY - dragStartHandY)
                    applyWindowTransform()
                    true
                }
                else -> false
            }
        }

        // Top HUD Controls
        val topHud = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        statusHud = TextView(this).apply {
            text = "HAND: Searching"
            setTextColor(Color.parseColor("#38BDF8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            background = roundedBg("#AA0F172A", "#4438BDF8", 14f, 1)
            setPadding(dp(10), dp(4), dp(10), dp(4))
        }
        val btnBg = hudBtn("VR BG") {
            passthroughEnabled = !passthroughEnabled
            previewView.visibility = if (passthroughEnabled) View.VISIBLE else View.GONE
            vrBgView.visibility = if (passthroughEnabled) View.GONE else View.VISIBLE
        }
        val btnCam = hudBtn("CAM") {
            useFrontCamera = !useFrontCamera
            handTracker.setFrontCamera(useFrontCamera)
            startCamera()
        }
        val btnReset = hudBtn("CENTER") {
            hasBaseOrientation = false
            winBaseX = 0f
            winBaseY = 0f
            applyWindowTransform()
        }
        topHud.addView(statusHud)
        topHud.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        topHud.addView(btnBg)
        topHud.addView(btnCam)
        topHud.addView(btnReset)
        rootLayout.addView(topHud, FrameLayout.LayoutParams(match(), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))

        // Floating App Dock (levshft style)
        dockLayout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = roundedBg("#BB0F172A", "#55FFFFFF", 28f, 1)
            setPadding(dp(10), dp(6), dp(10), dp(6))
        }
        val apps = listOf(
            "YT" to ("YouTube" to "https://m.youtube.com"),
            "G" to ("Google" to "https://www.google.com"),
            "GPT" to ("ChatGPT" to "https://chatgpt.com"),
            "GEM" to ("Gemini" to "https://gemini.google.com"),
            "WA" to ("WhatsApp" to "https://web.whatsapp.com"),
            "TT" to ("TikTok" to "https://www.tiktok.com"),
            "IG" to ("Instagram" to "https://www.instagram.com")
        )
        apps.forEach { (label, pair) ->
            val b = Button(this).apply {
                text = label
                isAllCaps = false
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                background = roundedBg("#CC1E293B", "#6638BDF8", 18f, 1)
                setPadding(dp(8), 0, dp(8), 0)
                setOnClickListener {
                    windowTitleText.text = pair.first
                    webView.loadUrl(pair.second)
                }
            }
            val lp = LinearLayout.LayoutParams(dp(50), dp(36)).apply {
                marginStart = dp(4)
                marginEnd = dp(4)
            }
            dockLayout.addView(b, lp)
            dockButtons.add(b)
        }
        dockButtons.add(btnBg)
        dockButtons.add(btnCam)
        dockButtons.add(btnReset)

        val dockLp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        ).apply { bottomMargin = dp(10) }
        spatialContainer.addView(dockLayout, dockLp)

        overlayView = SpatialOverlayView(this)
        rootLayout.addView(overlayView, matchParent())

        setContentView(rootLayout)
    }

    private fun onHandUpdate(state: HandState) {
        statusHud.text = "HAND: ${state.statusText}"
        overlayView.updateState(state)

        val screenX = state.cursorX * rootLayout.width
        val screenY = state.cursorY * rootLayout.height
        val pinching = state.isPinching

        if (state.detected && pinching && !wasPinching) {
            // Check dock/HUD buttons first
            val hitBtn = dockButtons.firstOrNull { isPointInView(screenX, screenY, it) }
            if (hitBtn != null) {
                hitBtn.performClick()
            } else if (isPointInView(screenX, screenY, windowTitleBar)) {
                draggingWindow = true
                dragStartHandX = screenX
                dragStartHandY = screenY
                dragStartWinX = winBaseX
                dragStartWinY = winBaseY
            } else if (isPointInView(screenX, screenY, webView)) {
                pinchingWeb = true
                webDownTime = SystemClock.uptimeMillis()
                dispatchToWeb(screenX, screenY, MotionEvent.ACTION_DOWN)
            }
        } else if (state.detected && pinching && wasPinching) {
            if (draggingWindow) {
                winBaseX = dragStartWinX + (screenX - dragStartHandX)
                winBaseY = dragStartWinY + (screenY - dragStartHandY)
                applyWindowTransform()
            } else if (pinchingWeb) {
                dispatchToWeb(screenX, screenY, MotionEvent.ACTION_MOVE)
            }
        } else if (!pinching && wasPinching) {
            if (pinchingWeb) {
                dispatchToWeb(screenX, screenY, MotionEvent.ACTION_UP)
            }
            pinchingWeb = false
            draggingWindow = false
        }
        wasPinching = pinching
    }

    private fun dispatchToWeb(screenX: Float, screenY: Float, action: Int) {
        val loc = IntArray(2)
        webView.getLocationOnScreen(loc)
        val localX = (screenX - loc[0]).coerceIn(0f, webView.width.toFloat())
        val localY = (screenY - loc[1]).coerceIn(0f, webView.height.toFloat())
        val event = MotionEvent.obtain(
            webDownTime, SystemClock.uptimeMillis(), action, localX, localY, 0
        )
        webView.dispatchTouchEvent(event)
        event.recycle()
    }

    private fun isPointInView(x: Float, y: Float, v: View): Boolean {
        if (v.visibility != View.VISIBLE) return false
        val loc = IntArray(2)
        v.getLocationOnScreen(loc)
        return x >= loc[0] && x <= loc[0] + v.width && y >= loc[1] && y <= loc[1] + v.height
    }

    private fun applyWindowTransform() {
        floatingWindow.translationX = winBaseX + headOffsetX
        floatingWindow.translationY = winBaseY + headOffsetY
    }

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val provider = future.get()
            val preview = Preview.Builder().build().also {
                it.setSurfaceProvider(previewView.surfaceProvider)
            }
            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
                .also {
                    it.setAnalyzer(cameraExecutor) { proxy ->
                        handTracker.processFrame(proxy)
                    }
                }
            val selector = if (useFrontCamera) {
                CameraSelector.DEFAULT_FRONT_CAMERA
            } else {
                CameraSelector.DEFAULT_BACK_CAMERA
            }
            try {
                provider.unbindAll()
                provider.bindToLifecycle(this, selector, preview, analysis)
            } catch (e: Exception) {
                statusHud.text = "CAM ERR"
            }
        }, ContextCompat.getMainExecutor(this))
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type != Sensor.TYPE_GAME_ROTATION_VECTOR) return
        val rotMatrix = FloatArray(9)
        val orient = FloatArray(3)
        SensorManager.getRotationMatrixFromVector(rotMatrix, event.values)
        SensorManager.getOrientation(rotMatrix, orient)
        val yaw = orient[0]
        val pitch = orient[1]
        if (!hasBaseOrientation) {
            baseYaw = yaw
            basePitch = pitch
            hasBaseOrientation = true
        }
        val dYaw = normalizeAngle(yaw - baseYaw)
        val dPitch = normalizeAngle(pitch - basePitch)
        val targetX = (-dYaw * 240f).coerceIn(-360f, 360f)
        val targetY = (dPitch * 200f).coerceIn(-220f, 220f)
        headOffsetX += (targetX - headOffsetX) * 0.18f
        headOffsetY += (targetY - headOffsetY) * 0.18f
        applyWindowTransform()
    }

    private fun normalizeAngle(a: Float): Float {
        var v = a
        while (v > Math.PI) v -= (2f * Math.PI).toFloat()
        while (v < -Math.PI) v += (2f * Math.PI).toFloat()
        return v
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onResume() {
        super.onResume()
        rotSensor?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
        }
    }

    override fun onPause() {
        super.onPause()
        sensorManager.unregisterListener(this)
    }

    override fun onDestroy() {
        super.onDestroy()
        handTracker.close()
        cameraExecutor.shutdown()
    }

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).let {
            it.hide(WindowInsetsCompat.Type.systemBars())
            it.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    private fun miniBtn(txt: String, onClick: () -> Unit): Button = Button(this).apply {
        text = txt
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        background = roundedBg("#66334155", "#44FFFFFF", 12f, 1)
        layoutParams = LinearLayout.LayoutParams(dp(34), dp(26)).apply { marginStart = dp(6) }
        setOnClickListener { onClick() }
    }

    private fun hudBtn(txt: String, onClick: () -> Unit): Button = Button(this).apply {
        text = txt
        isAllCaps = false
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        background = roundedBg("#BB0F172A", "#6638BDF8", 14f, 1)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(30)).apply {
            marginStart = dp(6)
        }
        setPadding(dp(10), 0, dp(10), 0)
        setOnClickListener { onClick() }
    }

    private fun roundedBg(fill: String, stroke: String, radiusDp: Float, strokePx: Int) =
        GradientDrawable().apply {
            setColor(Color.parseColor(fill))
            setStroke(strokePx, Color.parseColor(stroke))
            cornerRadius = radiusDp * resources.displayMetrics.density
        }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun match() = ViewGroup.LayoutParams.MATCH_PARENT
    private fun matchParent() = FrameLayout.LayoutParams(match(), match())
}
