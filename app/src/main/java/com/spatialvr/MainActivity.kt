package com.spatialvr

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Outline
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
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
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

data class SpatialWin(
    val id: String,
    val title: String,
    val root: LinearLayout,
    val titleBar: LinearLayout,
    val webView: WebView,
    var anchorX: Float,
    var anchorY: Float,
    var scale: Float = 1f,
    val hitButtons: MutableList<View> = mutableListOf()
)

class MainActivity : AppCompatActivity(), SensorEventListener {

    private lateinit var rootLayout: FrameLayout
    private lateinit var previewView: PreviewView
    private lateinit var vrBgView: View
    private lateinit var spatialLayer: FrameLayout
    private lateinit var dockLayout: LinearLayout
    private lateinit var statusHud: TextView
    private lateinit var btnLock: TextView
    private lateinit var overlayView: SpatialOverlayView

    private lateinit var cameraExecutor: ExecutorService
    private lateinit var handTracker: HandTracker
    private lateinit var sensorManager: SensorManager
    private var rotSensor: Sensor? = null

    private val windows = mutableListOf<SpatialWin>()
    private val globalButtons = mutableListOf<View>()

    private var passthroughEnabled = true
    private var useFrontCamera = false
    private var anchorLocked = false
    private var baseYaw = 0f
    private var basePitch = 0f
    private var hasBaseOrientation = false
    private var headOffsetX = 0f
    private var headOffsetY = 0f

    private var wasPinching = false
    private var activeDragWin: SpatialWin? = null
    private var activeWebWin: SpatialWin? = null
    private var dragStartHandX = 0f
    private var dragStartHandY = 0f
    private var dragStartAnchorX = 0f
    private var dragStartAnchorY = 0f
    private var webDownTime = 0L

    private val rotMatrix = FloatArray(9)
    private val remappedMatrix = FloatArray(9)
    private val orientAngles = FloatArray(3)

    private val camPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startCamera()
        else Toast.makeText(this, "Camera permission required", Toast.LENGTH_LONG).show()
    }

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

    private fun buildUi() {
        rootLayout = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        previewView = PreviewView(this).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
        rootLayout.addView(previewView, matchParent())

        vrBgView = View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    Color.parseColor("#020617"),
                    Color.parseColor("#0F172A"),
                    Color.parseColor("#1E1B4B")
                )
            )
            visibility = View.GONE
        }
        rootLayout.addView(vrBgView, matchParent())

        spatialLayer = FrameLayout(this)
        rootLayout.addView(spatialLayer, matchParent())

        // Top HUD
        val topHud = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        statusHud = TextView(this).apply {
            text = "HAND: Searching"
            setTextColor(Color.parseColor("#38BDF8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            background = roundedBg("#BB0F172A", "#6638BDF8", 16f, 2)
            setPadding(dp(12), dp(5), dp(12), dp(5))
        }
        val btnBg = pillBtn("VR BG") {
            passthroughEnabled = !passthroughEnabled
            previewView.visibility = if (passthroughEnabled) View.VISIBLE else View.GONE
            vrBgView.visibility = if (passthroughEnabled) View.GONE else View.VISIBLE
        }
        val btnCam = pillBtn("CAM") {
            useFrontCamera = !useFrontCamera
            handTracker.setFrontCamera(useFrontCamera)
            startCamera()
        }
        btnLock = pillBtn("ANCHOR: ON") {
            anchorLocked = !anchorLocked
            btnLock.text = if (anchorLocked) "ANCHOR: OFF" else "ANCHOR: ON"
            if (anchorLocked) {
                headOffsetX = 0f
                headOffsetY = 0f
                updateAllWindowTransforms()
            } else {
                hasBaseOrientation = false
            }
        }
        val btnReset = pillBtn("CENTER") {
            hasBaseOrientation = false
            headOffsetX = 0f
            headOffsetY = 0f
            windows.forEachIndexed { idx, w ->
                w.anchorX = (idx - (windows.size - 1) / 2f) * dp(180)
                w.anchorY = -dp(18).toFloat()
                w.scale = 1f
            }
            updateAllWindowTransforms()
        }

        topHud.addView(statusHud)
        topHud.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        topHud.addView(btnBg)
        topHud.addView(btnCam)
        topHud.addView(btnLock)
        topHud.addView(btnReset)
        rootLayout.addView(topHud, FrameLayout.LayoutParams(match(), wrap(), Gravity.TOP))

        globalButtons.addAll(listOf(btnBg, btnCam, btnLock, btnReset))

        // Floating Dock
        dockLayout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = roundedBg("#D00B1120", "#66FFFFFF", 28f, 2)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            elevation = 24f
        }
        val apps = listOf(
            Triple("YT", "YouTube", "https://m.youtube.com"),
            Triple("G", "Google", "https://www.google.com"),
            Triple("GPT", "ChatGPT", "https://chatgpt.com"),
            Triple("GEM", "Gemini", "https://gemini.google.com"),
            Triple("WA", "WhatsApp", "https://web.whatsapp.com"),
            Triple("TT", "TikTok", "https://www.tiktok.com"),
            Triple("IG", "Instagram", "https://www.instagram.com")
        )
        apps.forEach { (short, title, url) ->
            val btn = TextView(this).apply {
                text = short
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                background = roundedBg("#CC1E293B", "#8838BDF8", 18f, 1)
                setOnClickListener { openOrFocusWindow(short, title, url) }
            }
            val lp = LinearLayout.LayoutParams(dp(48), dp(34)).apply {
                marginStart = dp(4)
                marginEnd = dp(4)
            }
            dockLayout.addView(btn, lp)
            globalButtons.add(btn)
        }
        rootLayout.addView(
            dockLayout,
            FrameLayout.LayoutParams(wrap(), wrap(), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = dp(10)
            }
        )

        overlayView = SpatialOverlayView(this)
        rootLayout.addView(overlayView, matchParent())

        setContentView(rootLayout)

        // Open default YouTube window cleanly
        openOrFocusWindow("YT", "YouTube", "https://m.youtube.com")
    }

    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    private fun openOrFocusWindow(id: String, title: String, url: String) {
        val existing = windows.firstOrNull { it.id == id }
        if (existing != null) {
            existing.root.bringToFront()
            return
        }
        if (windows.size >= 3) {
            val oldest = windows.removeAt(0)
            spatialLayer.removeView(oldest.root)
            oldest.webView.destroy()
        }

        val radius = dp(18).toFloat()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg("#E60F172A", "#8838BDF8", 18f, 2)
            elevation = 14f
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, radius)
                }
            }
        }

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#CC1E293B"))
            setPadding(dp(10), dp(4), dp(8), dp(4))
        }
        val titleTv = TextView(this).apply {
            text = title
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            layoutParams = LinearLayout.LayoutParams(0, wrap(), 1f)
        }

        val web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.builtInZoomControls = false
            settings.displayZoomControls = false
            settings.mediaPlaybackRequiresUserGesture = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            settings.userAgentString = settings.userAgentString.replace("; wv", "")
            webViewClient = WebViewClient()
            webChromeClient = WebChromeClient()
            setBackgroundColor(Color.parseColor("#0B1120"))
            loadUrl(url)
        }

        val offsetIdx = windows.size
        val startX = when (offsetIdx) {
            0 -> 0f
            1 -> dp(210).toFloat()
            else -> -dp(210).toFloat()
        }
        val win = SpatialWin(
            id = id,
            title = title,
            root = container,
            titleBar = bar,
            webView = web,
            anchorX = startX,
            anchorY = -dp(18).toFloat()
        )

        val btnBack = iconBtn("<") { if (web.canGoBack()) web.goBack() }
        val btnReload = iconBtn("R") { web.reload() }
        val btnMinus = iconBtn("-") {
            win.scale = (win.scale - 0.12f).coerceIn(0.65f, 1.45f)
            applyTransform(win)
        }
        val btnPlus = iconBtn("+") {
            win.scale = (win.scale + 0.12f).coerceIn(0.65f, 1.45f)
            applyTransform(win)
        }
        val btnClose = iconBtn("X") {
            windows.remove(win)
            spatialLayer.removeView(win.root)
            win.webView.destroy()
        }

        bar.addView(titleTv)
        bar.addView(btnBack)
        bar.addView(btnReload)
        bar.addView(btnMinus)
        bar.addView(btnPlus)
        bar.addView(btnClose)
        win.hitButtons.addAll(listOf(btnBack, btnReload, btnMinus, btnPlus, btnClose))

        container.addView(bar, LinearLayout.LayoutParams(match(), dp(36)))
        container.addView(web, LinearLayout.LayoutParams(match(), 0, 1f))

        bar.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    container.bringToFront()
                    dragStartHandX = e.rawX
                    dragStartHandY = e.rawY
                    dragStartAnchorX = win.anchorX
                    dragStartAnchorY = win.anchorY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    win.anchorX = dragStartAnchorX + (e.rawX - dragStartHandX)
                    win.anchorY = dragStartAnchorY + (e.rawY - dragStartHandY)
                    applyTransform(win)
                    true
                }
                else -> false
            }
        }

        val lp = FrameLayout.LayoutParams(dp(440), dp(245), Gravity.CENTER)
        spatialLayer.addView(container, lp)
        windows.add(win)
        applyTransform(win)
    }

    private fun onHandUpdate(state: HandState) {
        statusHud.text = "HAND: ${state.statusText}"
        overlayView.updateState(state)

        val w = rootLayout.width
        val h = rootLayout.height
        if (w == 0 || h == 0) return

        val (screenX, screenY) = overlayView.mapToView(
            state.cursorX, state.cursorY, state.frameW, state.frameH, w, h
        )
        val pinching = state.isPinching

        if (state.detected && pinching && !wasPinching) {
            val topHitGlobal = globalButtons.firstOrNull { isPointInView(screenX, screenY, it) }
            if (topHitGlobal != null) {
                topHitGlobal.performClick()
            } else {
                // Check topmost windows first (reverse order)
                for (win in windows.asReversed()) {
                    val winBtn = win.hitButtons.firstOrNull { isPointInView(screenX, screenY, it) }
                    if (winBtn != null) {
                        win.root.bringToFront()
                        winBtn.performClick()
                        break
                    } else if (isPointInView(screenX, screenY, win.titleBar)) {
                        win.root.bringToFront()
                        activeDragWin = win
                        dragStartHandX = screenX
                        dragStartHandY = screenY
                        dragStartAnchorX = win.anchorX
                        dragStartAnchorY = win.anchorY
                        break
                    } else if (isPointInView(screenX, screenY, win.webView)) {
                        win.root.bringToFront()
                        activeWebWin = win
                        webDownTime = SystemClock.uptimeMillis()
                        dispatchToWeb(win.webView, screenX, screenY, MotionEvent.ACTION_DOWN)
                        break
                    }
                }
            }
        } else if (state.detected && pinching && wasPinching) {
            activeDragWin?.let { win ->
                win.anchorX = dragStartAnchorX + (screenX - dragStartHandX)
                win.anchorY = dragStartAnchorY + (screenY - dragStartHandY)
                applyTransform(win)
            }
            activeWebWin?.let { win ->
                dispatchToWeb(win.webView, screenX, screenY, MotionEvent.ACTION_MOVE)
            }
        } else if (!pinching && wasPinching) {
            activeWebWin?.let { win ->
                dispatchToWeb(win.webView, screenX, screenY, MotionEvent.ACTION_UP)
            }
            activeDragWin = null
            activeWebWin = null
        }
        wasPinching = pinching
    }

    private fun dispatchToWeb(web: WebView, screenX: Float, screenY: Float, action: Int) {
        val loc = IntArray(2)
        web.getLocationOnScreen(loc)
        val scaleX = if (web.width > 0) web.rootView.scaleX else 1f
        val localX = ((screenX - loc[0]) / scaleX).coerceIn(0f, web.width.toFloat())
        val localY = (screenY - loc[1]).coerceIn(0f, web.height.toFloat())
        val event = MotionEvent.obtain(
            webDownTime, SystemClock.uptimeMillis(), action, localX, localY, 0
        )
        web.dispatchTouchEvent(event)
        event.recycle()
    }

    private fun isPointInView(x: Float, y: Float, v: View): Boolean {
        if (v.visibility != View.VISIBLE) return false
        val loc = IntArray(2)
        v.getLocationOnScreen(loc)
        return x >= loc[0] && x <= loc[0] + v.width * v.scaleX &&
               y >= loc[1] && y <= loc[1] + v.height * v.scaleY
    }

    private fun applyTransform(win: SpatialWin) {
        val maxX = (rootLayout.width * 0.42f).coerceAtLeast(180f)
        val maxY = (rootLayout.height * 0.25f).coerceAtLeast(90f)
        val tx = (win.anchorX + headOffsetX).coerceIn(-maxX, maxX)
        val ty = (win.anchorY + headOffsetY).coerceIn(-maxY, dp(30).toFloat())
        win.root.translationX = tx
        win.root.translationY = ty
        win.root.scaleX = win.scale
        win.root.scaleY = win.scale
    }

    private fun updateAllWindowTransforms() {
        windows.forEach { applyTransform(it) }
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
            } catch (_: Exception) {
                statusHud.text = "CAM ERR"
            }
        }, ContextCompat.getMainExecutor(this))
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (anchorLocked || event.sensor.type != Sensor.TYPE_GAME_ROTATION_VECTOR) return
        SensorManager.getRotationMatrixFromVector(rotMatrix, event.values)
        // Proper landscape coordinate remap
        SensorManager.remapCoordinateSystem(
            rotMatrix, SensorManager.AXIS_Y, SensorManager.AXIS_MINUS_X, remappedMatrix
        )
        SensorManager.getOrientation(remappedMatrix, orientAngles)
        val yaw = orientAngles[0]
        val pitch = orientAngles[1]
        if (!hasBaseOrientation) {
            baseYaw = yaw
            basePitch = pitch
            hasBaseOrientation = true
        }
        val dYaw = normalizeAngle(yaw - baseYaw)
        val dPitch = normalizeAngle(pitch - basePitch)
        val targetX = (-dYaw * 260f).coerceIn(-380f, 380f)
        val targetY = (dPitch * 180f).coerceIn(-160f, 120f)
        headOffsetX += (targetX - headOffsetX) * 0.22f
        headOffsetY += (targetY - headOffsetY) * 0.22f
        updateAllWindowTransforms()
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
        rotSensor?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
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

    private fun iconBtn(txt: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = txt
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        background = roundedBg("#88334155", "#55FFFFFF", 10f, 1)
        layoutParams = LinearLayout.LayoutParams(dp(26), dp(24)).apply { marginStart = dp(4) }
        setOnClickListener { onClick() }
    }

    private fun pillBtn(txt: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = txt
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        background = roundedBg("#CC0F172A", "#6638BDF8", 16f, 1)
        layoutParams = LinearLayout.LayoutParams(wrap(), dp(30)).apply { marginStart = dp(6) }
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
    private fun wrap() = ViewGroup.LayoutParams.WRAP_CONTENT
    private fun matchParent() = FrameLayout.LayoutParams(match(), match())
}
