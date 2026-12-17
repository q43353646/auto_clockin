package com.zhongzi.autoclockin

import android.Manifest
import android.annotation.SuppressLint
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.MotionEvent
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.materialswitch.MaterialSwitch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private lateinit var cm: ConfigManager
    private lateinit var tvStatusSummary: TextView

    private lateinit var tvStepBasicStatus: TextView
    private lateinit var btnStepBasic: TextView
    private lateinit var tvStepBatteryStatus: TextView
    private lateinit var btnStepBattery: TextView
    private lateinit var tvStepSecureStatus: TextView
    private lateinit var btnWirelessAuth: TextView
    private lateinit var tvStepLocationStatus: TextView
    private lateinit var btnTestLocation: TextView

    private lateinit var layoutManualPair: LinearLayout
    private lateinit var tvManualPairToggle: TextView
    private lateinit var etPairPort: EditText
    private lateinit var etPairCode: EditText

    private lateinit var cbEnabled: MaterialSwitch
    private lateinit var tabModeTime: TextView
    private lateinit var tabModeLocation: TextView
    private lateinit var layoutLocationFenceConfig: LinearLayout
    private lateinit var webMap: WebView
    private lateinit var tvTargetCoords: TextView
    private lateinit var etRadiusMeters: EditText
    private lateinit var tvMorningTimeValue: TextView
    private lateinit var tvEveningTimeValue: TextView
    private lateinit var tvMorningWindowPill: TextView
    private lateinit var tvEveningWindowPill: TextView
    private lateinit var rowJitter: LinearLayout
    private lateinit var etJitter: EditText

    private lateinit var etPin: EditText
    private lateinit var btnTogglePinVisibility: TextView
    private lateinit var cbAutoLock: MaterialSwitch
    private lateinit var cbActiveCountdown: MaterialSwitch
    private lateinit var cbPocketTouchShield: MaterialSwitch

    private lateinit var layoutAdvanced: LinearLayout
    private lateinit var tvAdvancedToggle: TextView
    private lateinit var etMpName: EditText
    private lateinit var etSwipeSec: EditText
    private lateinit var etOpenWaitSec: EditText
    private lateinit var etPostClickSec: EditText
    private lateinit var etUnlockRetry: EditText
    private lateinit var etClockInRetry: EditText
    private lateinit var etHomeWaitMs: EditText
    private lateinit var etSwipeDurationMs: EditText
    private lateinit var etPinDigitGapMs: EditText
    private lateinit var etClickX: EditText
    private lateinit var etClickY: EditText
    private lateinit var tvLogs: TextView

    private var selectedMode = "time"
    private var selectedMorningTime = "08:55"
    private var selectedEveningTime = "18:00"
    private var selectedTargetLat = Double.NaN
    private var selectedTargetLng = Double.NaN
    private var selectedTargetName = "公司打卡点"
    private var lastCurrentLat = Double.NaN
    private var lastCurrentLng = Double.NaN
    private var mapLoaded = false
    private var pinVisible = false
    private var liveLocationJob: Job? = null
    private var hasAutoCenteredOnce = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        cm = ConfigManager(this)

        // 适配 Android 15 状态栏安全区
        val header = findViewById<View>(R.id.headerContainer)
        val baseTopPad = header.paddingTop
        ViewCompat.setOnApplyWindowInsetsListener(header) { v, insets ->
            val topInset = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top
            v.setPadding(v.paddingLeft, baseTopPad + topInset, v.paddingRight, v.paddingBottom)
            insets
        }

        bindViews()
        setupMapWebView()
        loadConfigIntoUi()
        KeepAliveService.start(this)
        AlarmScheduler.scheduleAll(this)
        bindActions()
        requestPostNotificationIfNeeded()
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
        ClockInWidgetProvider.updateAllWidgets(this)
        if (selectedMode == "location") {
            startForegroundLocationPolling()
        }
    }

    override fun onPause() {
        super.onPause()
        stopForegroundLocationPolling()
    }

    override fun onDestroy() {
        super.onDestroy()
        uiScope.cancel()
    }

    private fun bindViews() {
        tvStatusSummary = findViewById(R.id.tvStatusSummary)
        tvStepBasicStatus = findViewById(R.id.tvStepBasicStatus)
        btnStepBasic = findViewById(R.id.btnStepBasic)
        tvStepBatteryStatus = findViewById(R.id.tvStepBatteryStatus)
        btnStepBattery = findViewById(R.id.btnStepBattery)
        tvStepSecureStatus = findViewById(R.id.tvStepSecureStatus)
        btnWirelessAuth = findViewById(R.id.btnWirelessAuth)
        tvStepLocationStatus = findViewById(R.id.tvStepLocationStatus)
        btnTestLocation = findViewById(R.id.btnTestLocation)

        layoutManualPair = findViewById(R.id.layoutManualPair)
        tvManualPairToggle = findViewById(R.id.tvManualPairToggle)
        etPairPort = findViewById(R.id.etPairPort)
        etPairCode = findViewById(R.id.etPairCode)

        cbEnabled = findViewById(R.id.cbEnabled)
        tabModeTime = findViewById(R.id.tabModeTime)
        tabModeLocation = findViewById(R.id.tabModeLocation)
        layoutLocationFenceConfig = findViewById(R.id.layoutLocationFenceConfig)
        webMap = findViewById(R.id.webMap)
        tvTargetCoords = findViewById(R.id.tvTargetCoords)
        etRadiusMeters = findViewById(R.id.etRadiusMeters)
        tvMorningTimeValue = findViewById(R.id.tvMorningTimeValue)
        tvEveningTimeValue = findViewById(R.id.tvEveningTimeValue)
        tvMorningWindowPill = findViewById(R.id.tvMorningWindowPill)
        tvEveningWindowPill = findViewById(R.id.tvEveningWindowPill)
        rowJitter = findViewById(R.id.rowJitter)
        etJitter = findViewById(R.id.etJitter)

        etPin = findViewById(R.id.etPin)
        btnTogglePinVisibility = findViewById(R.id.btnTogglePinVisibility)
        cbAutoLock = findViewById(R.id.cbAutoLock)
        cbActiveCountdown = findViewById(R.id.cbActiveCountdown)
        cbPocketTouchShield = findViewById(R.id.cbPocketTouchShield)

        layoutAdvanced = findViewById(R.id.layoutAdvanced)
        tvAdvancedToggle = findViewById(R.id.tvAdvancedToggle)
        etMpName = findViewById(R.id.etMpName)
        etSwipeSec = findViewById(R.id.etSwipeSec)
        etOpenWaitSec = findViewById(R.id.etOpenWaitSec)
        etPostClickSec = findViewById(R.id.etPostClickSec)
        etUnlockRetry = findViewById(R.id.etUnlockRetry)
        etClockInRetry = findViewById(R.id.etClockInRetry)
        etHomeWaitMs = findViewById(R.id.etHomeWaitMs)
        etSwipeDurationMs = findViewById(R.id.etSwipeDurationMs)
        etPinDigitGapMs = findViewById(R.id.etPinDigitGapMs)
        etClickX = findViewById(R.id.etClickX)
        etClickY = findViewById(R.id.etClickY)
        tvLogs = findViewById(R.id.tvLogs)
    }

    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    private fun setupMapWebView() {
        webMap.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            cacheMode = WebSettings.LOAD_DEFAULT
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        }
        webMap.setOnTouchListener { v, event ->
            if (event.action == MotionEvent.ACTION_DOWN || event.action == MotionEvent.ACTION_MOVE) {
                v.parent.requestDisallowInterceptTouchEvent(true)
            } else if (event.action == MotionEvent.ACTION_UP || event.action == MotionEvent.ACTION_CANCEL) {
                v.parent.requestDisallowInterceptTouchEvent(false)
            }
            false
        }
        webMap.addJavascriptInterface(object {
            @JavascriptInterface
            fun onTargetSelected(lat: Double, lng: Double) {
                runOnUiThread {
                    selectedTargetLat = lat
                    selectedTargetLng = lng
                    updateTargetCoordsText()
                    Toast.makeText(this@MainActivity, "已选中打卡点，记得点击下方「保存配置」", Toast.LENGTH_SHORT).show()
                }
            }
        }, "AndroidBridge")
        webMap.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                mapLoaded = true
                pushStateToMap(recenter = true)
            }
        }
        webMap.loadUrl("file:///android_asset/map_picker.html")
    }

    private fun pushStateToMap(recenter: Boolean) {
        if (!mapLoaded) return
        val tLatJs = if (!selectedTargetLat.isNaN()) String.format(Locale.US, "%.6f", selectedTargetLat) else "null"
        val tLngJs = if (!selectedTargetLng.isNaN()) String.format(Locale.US, "%.6f", selectedTargetLng) else "null"
        val cLatJs = if (!lastCurrentLat.isNaN()) String.format(Locale.US, "%.6f", lastCurrentLat) else "null"
        val cLngJs = if (!lastCurrentLng.isNaN()) String.format(Locale.US, "%.6f", lastCurrentLng) else "null"
        val radius = etRadiusMeters.text.toString().trim().toIntOrNull()?.coerceIn(50, 5000) ?: 200
        val safeName = selectedTargetName.replace("'", "\\'")
        val js = "window.updateMapState($tLatJs, $tLngJs, $radius, '$safeName', $cLatJs, $cLngJs, $recenter);"
        webMap.evaluateJavascript(js, null)
    }

    private fun bindActions() {
        findViewById<View>(R.id.btnTutorial).setOnClickListener { showTutorialDialog() }

        btnStepBasic.setOnClickListener { guideBasicPermissions() }
        btnStepBattery.setOnClickListener {
            Toast.makeText(
                this,
                "请点右上角 •••「允许受限设置」，并在权限里开启「锁屏显示/后台弹出界面」、电池设为无限制",
                Toast.LENGTH_LONG
            ).show()
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
        btnWirelessAuth.setOnClickListener { startWirelessPairingGuide() }
        btnTestLocation.setOnClickListener { testCurrentLocation(setAsTarget = false) }
        findViewById<View>(R.id.btnLocateMe).setOnClickListener { testCurrentLocation(setAsTarget = true) }
        findViewById<View>(R.id.btnEditCoords).setOnClickListener { showManualCoordDialog() }
        findViewById<View>(R.id.btnManualPairRun).setOnClickListener { runManualWirelessPairing() }

        tabModeTime.setOnClickListener { applyModeUi("time") }
        tabModeLocation.setOnClickListener { applyModeUi("location") }

        findViewById<View>(R.id.btnRadiusMinus).setOnClickListener { adjustRadius(-50) }
        findViewById<View>(R.id.btnRadiusPlus).setOnClickListener { adjustRadius(50) }
        etRadiusMeters.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                pushStateToMap(recenter = false)
            }
        })

        findViewById<View>(R.id.btnPickMorning).setOnClickListener {
            showTimePicker(selectedMorningTime) { picked ->
                selectedMorningTime = picked
                tvMorningTimeValue.text = picked
                updateWindowPills()
            }
        }
        findViewById<View>(R.id.btnPickEvening).setOnClickListener {
            showTimePicker(selectedEveningTime) { picked ->
                selectedEveningTime = picked
                tvEveningTimeValue.text = picked
                updateWindowPills()
            }
        }

        btnTogglePinVisibility.setOnClickListener {
            pinVisible = !pinVisible
            etPin.inputType = if (pinVisible) {
                InputType.TYPE_CLASS_NUMBER
            } else {
                InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            }
            etPin.setSelection(etPin.text.length)
            btnTogglePinVisibility.text = if (pinVisible) "隐藏" else "显示"
        }

        findViewById<View>(R.id.btnToggleManualPair).setOnClickListener {
            val showing = layoutManualPair.visibility == View.VISIBLE
            layoutManualPair.visibility = if (showing) View.GONE else View.VISIBLE
            tvManualPairToggle.text = if (showing) "展开 ▼" else "收起 ▲"
        }
        findViewById<View>(R.id.btnToggleAdvanced).setOnClickListener {
            val showing = layoutAdvanced.visibility == View.VISIBLE
            layoutAdvanced.visibility = if (showing) View.GONE else View.VISIBLE
            tvAdvancedToggle.text = if (showing) "展开 ▼" else "收起 ▲"
        }

        cbEnabled.setOnCheckedChangeListener { _, checked ->
            cm.saveConfig(cm.getConfig().copy(enabled = checked))
            AlarmScheduler.scheduleAll(this)
            if (checked) KeepAliveService.start(this)
            ClockInWidgetProvider.updateAllWidgets(this)
            refreshStatus()
        }
        cbPocketTouchShield.setOnCheckedChangeListener { _, checked ->
            cm.saveConfig(cm.getConfig().copy(enablePocketTouchShield = checked))
        }

        findViewById<View>(R.id.btnSave).setOnClickListener { saveUiToConfig() }
        findViewById<View>(R.id.btnTestMorning).setOnClickListener { runManualTest("morning") }
        findViewById<View>(R.id.btnTestEvening).setOnClickListener { runManualTest("evening") }
        findViewById<View>(R.id.btnRefreshLogs).setOnClickListener { refreshStatus() }
        findViewById<View>(R.id.btnClearLogs).setOnClickListener {
            cm.clearLogs()
            refreshStatus()
        }
    }

    private fun adjustRadius(delta: Int) {
        val cur = etRadiusMeters.text.toString().trim().toIntOrNull() ?: 200
        val next = (cur + delta).coerceIn(50, 5000)
        etRadiusMeters.setText(next.toString())
        pushStateToMap(recenter = true)
    }

    private fun applyModeUi(mode: String) {
        selectedMode = if (mode == "location") "location" else "time"
        val isLoc = selectedMode == "location"
        if (isLoc) {
            tabModeLocation.setBackgroundResource(R.drawable.bg_pill_blue_solid)
            tabModeLocation.setTextColor(Color.WHITE)
            tabModeTime.background = null
            tabModeTime.setTextColor(Color.parseColor("#64748B"))
        } else {
            tabModeTime.setBackgroundResource(R.drawable.bg_pill_blue_solid)
            tabModeTime.setTextColor(Color.WHITE)
            tabModeLocation.background = null
            tabModeLocation.setTextColor(Color.parseColor("#64748B"))
        }
        layoutLocationFenceConfig.visibility = if (isLoc) View.VISIBLE else View.GONE
        tvMorningWindowPill.visibility = if (isLoc) View.VISIBLE else View.GONE
        tvEveningWindowPill.visibility = if (isLoc) View.VISIBLE else View.GONE
        rowJitter.visibility = if (isLoc) View.GONE else View.VISIBLE
        updateWindowPills()
        if (isLoc) {
            pushStateToMap(recenter = true)
            startForegroundLocationPolling()
        } else {
            stopForegroundLocationPolling()
        }
    }

    private fun updateWindowPills() {
        val (ms, me) = LocationFenceHelper.calcLocationWindow("morning", selectedMorningTime)
        val (es, ee) = LocationFenceHelper.calcLocationWindow("evening", selectedEveningTime)
        tvMorningWindowPill.text = "$ms-$me"
        tvEveningWindowPill.text = "$es-$ee"
    }

    private fun updateTargetCoordsText() {
        if (!selectedTargetLat.isNaN() && !selectedTargetLng.isNaN()) {
            tvTargetCoords.text = String.format(
                Locale.US,
                "%s：%.5f, %.5f",
                selectedTargetName,
                selectedTargetLat,
                selectedTargetLng
            )
            tvTargetCoords.setTextColor(Color.parseColor("#334155"))
        } else {
            tvTargetCoords.text = "打卡点：未设置（点击地图或一键定位）"
            tvTargetCoords.setTextColor(Color.parseColor("#64748B"))
        }
    }

    private fun startForegroundLocationPolling() {
        if (liveLocationJob?.isActive == true) return
        if (!LocationFenceHelper.hasLocationPermission(this)) return
        liveLocationJob = uiScope.launch {
            while (isActive && selectedMode == "location") {
                val loc = withContext(Dispatchers.Default) {
                    LocationFenceHelper.fetchCurrentLocationGcj02(applicationContext, timeoutMs = 4500L)
                }
                if (loc != null) {
                    lastCurrentLat = loc.lat
                    lastCurrentLng = loc.lng
                    val shouldRecenter = !hasAutoCenteredOnce && selectedTargetLat.isNaN()
                    if (!hasAutoCenteredOnce) hasAutoCenteredOnce = true
                    pushStateToMap(recenter = shouldRecenter)
                    updateLocationStatusPreview()
                }
                delay(5000L)
            }
        }
    }

    private fun stopForegroundLocationPolling() {
        liveLocationJob?.cancel()
        liveLocationJob = null
    }

    private fun updateLocationStatusPreview() {
        val radius = etRadiusMeters.text.toString().trim().toIntOrNull()?.coerceIn(50, 5000) ?: 200
        if (!selectedTargetLat.isNaN() && !selectedTargetLng.isNaN() && !lastCurrentLat.isNaN() && !lastCurrentLng.isNaN()) {
            val dist = LocationFenceHelper.distanceMeters(lastCurrentLat, lastCurrentLng, selectedTargetLat, selectedTargetLng)
            val inRange = dist <= radius
            tvStepLocationStatus.text = if (inRange) {
                "当前距离公司 ${dist}m（范围内）"
            } else {
                "当前距离公司 ${dist}m（超出 ${radius}m 范围）"
            }
            tvStepLocationStatus.setTextColor(Color.parseColor(if (inRange) "#16A34A" else "#DC2626"))
        } else if (!lastCurrentLat.isNaN() && !lastCurrentLng.isNaN()) {
            tvStepLocationStatus.text = String.format(Locale.US, "当前定位 (%.5f, %.5f)", lastCurrentLat, lastCurrentLng)
            tvStepLocationStatus.setTextColor(Color.parseColor("#16A34A"))
        }
    }

    private fun testCurrentLocation(setAsTarget: Boolean) {
        if (!LocationFenceHelper.hasLocationPermission(this)) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                101
            )
            return
        }
        tvStepLocationStatus.text = "正在获取当前位置..."
        tvStepLocationStatus.setTextColor(Color.parseColor("#2563EB"))

        uiScope.launch {
            val loc = withContext(Dispatchers.Default) {
                LocationFenceHelper.fetchCurrentLocationGcj02(applicationContext, timeoutMs = 8000L)
            }
            if (loc == null) {
                tvStepLocationStatus.text = "定位失败，请检查系统定位开关"
                tvStepLocationStatus.setTextColor(Color.parseColor("#DC2626"))
                Toast.makeText(this@MainActivity, "未能获取当前位置，请打开手机定位开关后重试", Toast.LENGTH_LONG).show()
                return@launch
            }
            lastCurrentLat = loc.lat
            lastCurrentLng = loc.lng
            if (setAsTarget) {
                selectedTargetLat = loc.lat
                selectedTargetLng = loc.lng
                updateTargetCoordsText()
                Toast.makeText(this@MainActivity, "已将当前位置设为打卡点，记得点「保存配置」", Toast.LENGTH_SHORT).show()
            }
            pushStateToMap(recenter = true)

            val radius = etRadiusMeters.text.toString().trim().toIntOrNull()?.coerceIn(50, 5000) ?: 200
            if (!selectedTargetLat.isNaN() && !selectedTargetLng.isNaN()) {
                val dist = LocationFenceHelper.distanceMeters(loc.lat, loc.lng, selectedTargetLat, selectedTargetLng)
                val inRange = dist <= radius
                tvStepLocationStatus.text = if (inRange) {
                    "当前距离公司 ${dist}m（范围内）"
                } else {
                    "当前距离公司 ${dist}m（超出 ${radius}m 范围）"
                }
                tvStepLocationStatus.setTextColor(Color.parseColor(if (inRange) "#16A34A" else "#DC2626"))
            } else {
                tvStepLocationStatus.text = String.format(Locale.US, "定位成功 (%.5f, %.5f)", loc.lat, loc.lng)
                tvStepLocationStatus.setTextColor(Color.parseColor("#16A34A"))
            }
        }
    }

    private fun showManualCoordDialog() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
        }
        val etName = EditText(this).apply {
            hint = "地点名称（如 公司打卡点）"
            setText(selectedTargetName)
        }
        val etLatLng = EditText(this).apply {
            hint = "纬度,经度（GCJ-02，如 39.9087,116.3975）"
            if (!selectedTargetLat.isNaN() && !selectedTargetLng.isNaN()) {
                setText(String.format(Locale.US, "%.6f,%.6f", selectedTargetLat, selectedTargetLng))
            }
        }
        box.addView(etName)
        box.addView(etLatLng)

        AlertDialog.Builder(this)
            .setTitle("手动设置打卡地点")
            .setView(box)
            .setPositiveButton("确定") { _, _ ->
                val name = etName.text.toString().trim().ifEmpty { "公司打卡点" }
                val parts = etLatLng.text.toString().trim().replace("，", ",").split(",")
                val lat = parts.getOrNull(0)?.trim()?.toDoubleOrNull()
                val lng = parts.getOrNull(1)?.trim()?.toDoubleOrNull()
                if (lat != null && lng != null && lat in -90.0..90.0 && lng in -180.0..180.0) {
                    selectedTargetName = name
                    selectedTargetLat = lat
                    selectedTargetLng = lng
                    updateTargetCoordsText()
                    pushStateToMap(recenter = true)
                    Toast.makeText(this, "已更新地图坐标，记得点击「保存配置」", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "坐标格式有误，请输入：纬度,经度", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showTutorialDialog() {
        val guide = """
            【1. 首次配置（按首页 1→2→3→4 顺序）】
            1. 点「应用管理」：右上角「•••」开启「允许受限设置」，并把权限里的「锁屏显示 / 后台弹出界面」打开、电池设为无限制；
            2. 点「基础权限」：依次允许通知、悬浮窗、定位（若使用指定地点打卡，建议在系统位置权限中选「始终允许」）；
            3. 点「无线调试永久授权」：配对一次重启永久生效，完全不需要手动开无障碍；
            4. 在地图上点「一键定位当前位置」或直接点击地图设置公司打卡点，再点「测定位」确认距离正常。

            【2. 两种打卡模式】
            • 指定时间打卡：到达设定时间自动校验当前位置（在范围内则打卡，不在范围内静默跳过）；
            • 指定地点打卡：工作日仅在「上班前 1 小时」和「下班后 1 小时」窗口内低耗电监听位置，首次进入打卡范围立即自动打卡并停止定位。

            【3. 随时中止运行中的任务】
            打卡执行期间，按手机侧边任意「音量键」即可立刻中止。
        """.trimIndent()

        AlertDialog.Builder(this)
            .setTitle("使用教程")
            .setMessage(guide)
            .setPositiveButton("知道了", null)
            .setNeutralButton("打开应用详情页") { _, _ ->
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            }
            .show()
    }

    private fun guideBasicPermissions() {
        val notifOk = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (!notifOk) {
            requestPostNotificationIfNeeded()
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }
        if (!LocationFenceHelper.hasLocationPermission(this)) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                101
            )
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !LocationFenceHelper.hasBackgroundLocationPermission(this)) {
            AlertDialog.Builder(this)
                .setTitle("建议开启「始终允许」后台定位")
                .setMessage("熄屏状态下进行位置围栏监听与位置校验需要后台定位权限，请在接下来的系统页选择「始终允许」。")
                .setPositiveButton("去设置") { _, _ ->
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                    } else {
                        ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION), 102)
                    }
                }
                .setNegativeButton("稍后", null)
                .show()
            return
        }
        Toast.makeText(this, "通知、悬浮窗、后台定位权限已全部就绪", Toast.LENGTH_SHORT).show()
    }

    private fun showTimePicker(currentHHMM: String, onPicked: (String) -> Unit) {
        val parts = currentHHMM.split(":")
        val h = parts.getOrNull(0)?.toIntOrNull() ?: 8
        val m = parts.getOrNull(1)?.toIntOrNull() ?: 55
        TimePickerDialog(this, { _, hourOfDay, minute ->
            onPicked(String.format(Locale.CHINA, "%02d:%02d", hourOfDay, minute))
        }, h, m, true).show()
    }

    private fun startWirelessPairingGuide() {
        if (WirelessAdbHelper.hasWriteSecureSettings(this)) {
            AlertDialog.Builder(this)
                .setTitle("无线调试授权与无障碍修复")
                .setMessage(
                    "已拥有永久自拉起权限。若遇到「无障碍开关秒弹回 / 无法滑动 / 可见标签=0」，说明手机管家拦截或 Android 15 受限设置触发了保护。\n\n" +
                        "打开「开发者选项 → 无线调试」开关后，点下方按钮即可一键重置手机管家拦截、解除受限设置并重拉无障碍。"
                )
                .setPositiveButton("直连一键修复无障碍") { _, _ ->
                    Toast.makeText(this, "正在连接无线调试修复无障碍与重置手机管家拦截...", Toast.LENGTH_LONG).show()
                    WirelessAdbHelper.quickUnlockRestrictedAsync(this) { ok, msg ->
                        runOnUiThread {
                            refreshStatus()
                            AlertDialog.Builder(this)
                                .setTitle(if (ok) "受限设置已解除" else "解除受限提示")
                                .setMessage(msg)
                                .setPositiveButton("确定", null)
                                .show()
                        }
                    }
                }
                .setNeutralButton("重新配对授权") { _, _ ->
                    WirelessPairingService.start(this)
                    openDeveloperOptions()
                }
                .setNegativeButton("仅重拉无障碍") { _, _ ->
                    WirelessAdbHelper.ensureAccessibilityEnabled(this, forceToggle = true)
                    window.decorView.postDelayed({ refreshStatus() }, 800)
                }
                .show()
            return
        }
        if (!WirelessAdbHelper.isWirelessAdbSupported()) {
            AlertDialog.Builder(this)
                .setTitle("当前系统低于 Android 12")
                .setMessage(
                    "本机免电脑无线调试配对需要 Android 12 及以上系统。\n\n" +
                        "可用电脑 USB 连接后执行一次：\n" +
                        "adb shell pm grant $packageName android.permission.WRITE_SECURE_SETTINGS"
                )
                .setPositiveButton("知道了", null)
                .show()
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPostNotificationIfNeeded()
            Toast.makeText(this, "请先完成第 2 步开启通知权限", Toast.LENGTH_LONG).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("一键无线调试永久授权")
            .setMessage(
                "操作步骤（请先连接 Wi-Fi）：\n" +
                    "1. 点下方进入「开发者选项」\n" +
                    "2. 打开「无线调试」→ 点「使用配对码配对设备」\n" +
                    "3. 下拉通知栏，在「发现配对服务」通知里直接输入 6 位配对码即可"
            )
            .setPositiveButton("开始监听并去开发者选项") { _, _ ->
                WirelessPairingService.start(this)
                openDeveloperOptions()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun openDeveloperOptions() {
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
        } catch (_: Exception) {
            Toast.makeText(this, "请先在「关于手机」连续点击版本号 7 次开启开发者选项", Toast.LENGTH_LONG).show()
            try {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            } catch (_: Exception) {}
        }
    }

    private fun runManualWirelessPairing() {
        val port = etPairPort.text.toString().trim().toIntOrNull() ?: -1
        val code = etPairCode.text.toString().trim()
        if (port !in 1..65535 || code.length != 6) {
            Toast.makeText(this, "请输入正确的配对端口和 6 位配对码", Toast.LENGTH_SHORT).show()
            return
        }
        Toast.makeText(this, "正在配对并执行永久授权...", Toast.LENGTH_SHORT).show()
        WirelessAdbHelper.pairAndGrantAsync(this, port, code) { ok, msg ->
            runOnUiThread {
                refreshStatus()
                AlertDialog.Builder(this)
                    .setTitle(if (ok) "永久授权成功" else "手动配对提示")
                    .setMessage(msg)
                    .setPositiveButton("确定", null)
                    .show()
            }
        }
    }

    private fun requestPostNotificationIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 100)
            }
        }
    }

    private fun loadConfigIntoUi() {
        val cfg = AlarmScheduler.ensureTodayTargets(cm)
        selectedMode = cfg.clockInMode
        selectedMorningTime = cfg.morningTime
        selectedEveningTime = cfg.eveningTime
        selectedTargetLat = cfg.targetLat
        selectedTargetLng = cfg.targetLng
        selectedTargetName = cfg.targetLocationName

        tvMorningTimeValue.text = cfg.morningTime
        tvEveningTimeValue.text = cfg.eveningTime
        etRadiusMeters.setText(cfg.targetRadiusMeters.toString())
        etJitter.setText(cfg.jitterMinutes.toString())
        cbEnabled.isChecked = cfg.enabled
        etPin.setText(cfg.pinCode)
        cbAutoLock.isChecked = cfg.autoLockAfter
        cbActiveCountdown.isChecked = cfg.useActiveCountdown
        cbPocketTouchShield.isChecked = cfg.enablePocketTouchShield

        etMpName.setText(cfg.miniProgramName)
        etSwipeSec.setText(cfg.swipeIntervalSec.toString())
        etOpenWaitSec.setText(cfg.openAppWaitSec.toString())
        etPostClickSec.setText(cfg.postClickWaitSec.toString())
        etUnlockRetry.setText(cfg.unlockRetryCount.toString())
        etClockInRetry.setText(cfg.clockInRetryCount.toString())
        etHomeWaitMs.setText(cfg.homeWaitMs.toString())
        etSwipeDurationMs.setText(cfg.swipeDurationMs.toString())
        etPinDigitGapMs.setText(cfg.pinDigitGapMs.toString())
        etClickX.setText(cfg.fallbackClickXRatio.toString())
        etClickY.setText(cfg.fallbackClickYRatio.toString())

        applyModeUi(selectedMode)
        updateTargetCoordsText()
        pushStateToMap(recenter = true)
    }

    private fun saveUiToConfig() {
        val radius = etRadiusMeters.text.toString().trim().toIntOrNull()?.coerceIn(50, 5000) ?: 200
        if (selectedMode == "location" && (selectedTargetLat.isNaN() || selectedTargetLng.isNaN())) {
            Toast.makeText(this, "请先在地图上点击或「一键定位当前位置」设置打卡点", Toast.LENGTH_LONG).show()
            return
        }
        val old = cm.getConfig()
        val updated = old.copy(
            clockInMode = selectedMode,
            morningTime = selectedMorningTime,
            eveningTime = selectedEveningTime,
            jitterMinutes = etJitter.text.toString().trim().toIntOrNull()?.coerceIn(0, 60) ?: 0,
            targetLat = selectedTargetLat,
            targetLng = selectedTargetLng,
            targetRadiusMeters = radius,
            targetLocationName = selectedTargetName.ifBlank { "公司打卡点" },
            pinCode = etPin.text.toString().trim(),
            miniProgramName = etMpName.text.toString().trim().ifEmpty { "中资安全助手" },
            autoLockAfter = cbAutoLock.isChecked,
            useActiveCountdown = cbActiveCountdown.isChecked,
            enablePocketTouchShield = cbPocketTouchShield.isChecked,
            swipeIntervalSec = etSwipeSec.text.toString().trim().toFloatOrNull()?.coerceIn(0.25f, 10.0f) ?: 0.7f,
            openAppWaitSec = etOpenWaitSec.text.toString().trim().toFloatOrNull()?.coerceIn(4.0f, 45.0f) ?: 15.0f,
            postClickWaitSec = etPostClickSec.text.toString().trim().toFloatOrNull()?.coerceIn(0.8f, 20.0f) ?: 1.6f,
            unlockRetryCount = etUnlockRetry.text.toString().trim().toIntOrNull()?.coerceIn(0, 2) ?: 1,
            clockInRetryCount = etClockInRetry.text.toString().trim().toIntOrNull()?.coerceIn(0, 5) ?: 1,
            homeWaitMs = etHomeWaitMs.text.toString().trim().toIntOrNull()?.coerceIn(200, 2000) ?: 450,
            swipeDurationMs = etSwipeDurationMs.text.toString().trim().toIntOrNull()?.coerceIn(150, 1000) ?: 300,
            pinDigitGapMs = etPinDigitGapMs.text.toString().trim().toIntOrNull()?.coerceIn(40, 500) ?: 75,
            fallbackClickXRatio = etClickX.text.toString().trim().toFloatOrNull()?.coerceIn(0.05f, 0.95f) ?: 0.50f,
            fallbackClickYRatio = etClickY.text.toString().trim().toFloatOrNull()?.coerceIn(0.05f, 0.95f) ?: 0.53f,
            todayTargetDate = ""
        )
        cm.saveConfig(updated)
        AlarmScheduler.scheduleAll(this)
        if (updated.enabled) KeepAliveService.start(this)
        ClockInWidgetProvider.updateAllWidgets(this)
        refreshStatus()
        pushStateToMap(recenter = true)
        Toast.makeText(this, "配置已保存并生效", Toast.LENGTH_SHORT).show()
        if (selectedMode == "location" && !LocationFenceHelper.hasBackgroundLocationPermission(this)) {
            AlertDialog.Builder(this)
                .setTitle("请确认已开启「始终允许」定位")
                .setMessage("指定地点打卡在熄屏监听围栏时需要后台定位权限，否则 Android 15 会拦截后台定位服务。")
                .setPositiveButton("去应用权限设置") { _, _ ->
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                }
                .setNegativeButton("稍后", null)
                .show()
        }
    }

    private fun runManualTest(mode: String) {
        if (ClockInAccessibilityService.instance == null && !WirelessAdbHelper.hasWriteSecureSettings(this)) {
            AlertDialog.Builder(this)
                .setTitle("尚未完成永久授权")
                .setMessage("请先完成首页第 3 步【无线调试永久授权】。")
                .setPositiveButton("去授权") { _, _ -> startWirelessPairingGuide() }
                .setNegativeButton("取消", null)
                .show()
            return
        }
        Toast.makeText(this, "即将开始测试，运行中按任意音量键可随时中止", Toast.LENGTH_SHORT).show()
        window.decorView.postDelayed({
            ClockInExecutor.runAsync(applicationContext, mode, isManualTest = true) { ok, msg ->
                runOnUiThread {
                    refreshStatus()
                    if (!ok && msg != "已手动中止本次任务") {
                        AlertDialog.Builder(this)
                            .setTitle("测试未成功")
                            .setMessage(msg)
                            .setPositiveButton("确定", null)
                            .show()
                    } else {
                        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                    }
                }
            }
        }, 800)
    }

    private fun refreshStatus() {
        val cfg = AlarmScheduler.ensureTodayTargets(cm)
        val today = ConfigManager.todayStr()
        val mState = if (cfg.lastMorningSuccessDate == today) "已打" else "待打"
        val eState = if (cfg.lastEveningSuccessDate == today) "已打" else "待打"
        var summary = if (cfg.clockInMode == "location") {
            val (ms, me) = LocationFenceHelper.calcLocationWindow("morning", cfg.morningTime)
            val (es, ee) = LocationFenceHelper.calcLocationWindow("evening", cfg.eveningTime)
            "今日围栏：上班 $ms-$me ($mState)  |  下班 $es-$ee ($eState)"
        } else {
            "今日计划：上班 ${cfg.todayMorningTargetTime} ($mState)  |  下班 ${cfg.todayEveningTargetTime} ($eState)"
        }
        if (!cfg.enabled) summary += "\n[自动打卡守护已暂停]"
        tvStatusSummary.text = summary

        // 1. 电池无限制
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val batOk = pm.isIgnoringBatteryOptimizations(packageName)
        tvStepBatteryStatus.text = if (batOk) "电池无限制已开" else "请进应用管理解除受限并设为无限制"
        tvStepBatteryStatus.setTextColor(Color.parseColor(if (batOk) "#16A34A" else "#DC2626"))

        // 2. 基础权限（含后台定位提示）
        val notifOk = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        val ovOk = Settings.canDrawOverlays(this)
        val locOk = LocationFenceHelper.hasLocationPermission(this)
        val bgLocOk = LocationFenceHelper.hasBackgroundLocationPermission(this)
        val missingBasic = mutableListOf<String>()
        if (!notifOk) missingBasic.add("通知")
        if (!ovOk) missingBasic.add("悬浮窗")
        if (!locOk) missingBasic.add("定位")
        else if (!bgLocOk) missingBasic.add("后台定位")
        if (missingBasic.isEmpty()) {
            tvStepBasicStatus.text = "已全部就绪"
            tvStepBasicStatus.setTextColor(Color.parseColor("#16A34A"))
            btnStepBasic.text = "已就绪"
            btnStepBasic.setBackgroundResource(R.drawable.bg_pill_green_soft)
            btnStepBasic.setTextColor(Color.parseColor("#15803D"))
        } else {
            tvStepBasicStatus.text = "待开启：${missingBasic.joinToString("、")}"
            tvStepBasicStatus.setTextColor(Color.parseColor("#DC2626"))
            btnStepBasic.text = "去开启"
            btnStepBasic.setBackgroundResource(R.drawable.bg_pill_blue_soft)
            btnStepBasic.setTextColor(Color.parseColor("#1D4ED8"))
        }

        // 3. 无线调试永久授权
        val secOk = WirelessAdbHelper.hasWriteSecureSettings(this)
        tvStepSecureStatus.text = if (secOk) "已永久授权 · 自动拉起无障碍" else "未授权 · 配对一次重启永久有效"
        tvStepSecureStatus.setTextColor(Color.parseColor(if (secOk) "#16A34A" else "#DC2626"))
        btnWirelessAuth.text = if (secOk) "已授权" else "一键授权"
        btnWirelessAuth.setBackgroundResource(if (secOk) R.drawable.bg_pill_blue_solid else R.drawable.bg_pill_blue_soft)
        btnWirelessAuth.setTextColor(Color.parseColor(if (secOk) "#FFFFFF" else "#1D4ED8"))

        // 4. 位置状态预览
        if (cfg.hasTargetLocation() && !lastCurrentLat.isNaN() && !lastCurrentLng.isNaN()) {
            val dist = LocationFenceHelper.distanceMeters(lastCurrentLat, lastCurrentLng, cfg.targetLat, cfg.targetLng)
            val inRange = dist <= cfg.targetRadiusMeters
            tvStepLocationStatus.text = if (inRange) "当前距离公司 ${dist}m（范围内）" else "当前距离公司 ${dist}m（超出范围）"
            tvStepLocationStatus.setTextColor(Color.parseColor(if (inRange) "#16A34A" else "#DC2626"))
        } else if (cfg.hasTargetLocation()) {
            tvStepLocationStatus.text = "已设打卡点（半径 ${cfg.targetRadiusMeters}m），点右侧测定位"
            tvStepLocationStatus.setTextColor(Color.parseColor("#64748B"))
        }

        tvLogs.text = cm.getLogsText()
    }
}
