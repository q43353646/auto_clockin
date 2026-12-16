package com.zhongzi.autoclockin

import android.Manifest
import android.app.TimePickerDialog
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.widget.Button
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

class MainActivity : AppCompatActivity() {

    private lateinit var cm: ConfigManager
    private lateinit var tvStatusSummary: TextView

    private lateinit var tvStepBasicStatus: TextView
    private lateinit var btnStepBasic: Button
    private lateinit var tvStepBatteryStatus: TextView
    private lateinit var btnStepBattery: Button
    private lateinit var tvStepSecureStatus: TextView
    private lateinit var btnWirelessAuth: Button
    private lateinit var tvStepWifiStatus: TextView

    private lateinit var layoutManualPair: LinearLayout
    private lateinit var tvManualPairToggle: TextView
    private lateinit var etPairPort: EditText
    private lateinit var etPairCode: EditText

    private lateinit var cbEnabled: MaterialSwitch
    private lateinit var tvMorningTimeValue: TextView
    private lateinit var tvEveningTimeValue: TextView
    private lateinit var etJitter: EditText
    private lateinit var etWifiSsids: EditText
    private lateinit var etPin: EditText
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

    private var selectedMorningTime = "08:45"
    private var selectedEveningTime = "18:05"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        cm = ConfigManager(this)

        // 修复 Android 15 全面屏状态栏与顶部标题重叠
        val header = findViewById<View>(R.id.headerContainer)
        val baseTopPad = header.paddingTop
        ViewCompat.setOnApplyWindowInsetsListener(header) { v, insets ->
            val topInset = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top
            v.setPadding(v.paddingLeft, baseTopPad + topInset, v.paddingRight, v.paddingBottom)
            insets
        }

        tvStatusSummary = findViewById(R.id.tvStatusSummary)
        tvStepBasicStatus = findViewById(R.id.tvStepBasicStatus)
        btnStepBasic = findViewById(R.id.btnStepBasic)
        tvStepBatteryStatus = findViewById(R.id.tvStepBatteryStatus)
        btnStepBattery = findViewById(R.id.btnStepBattery)
        tvStepSecureStatus = findViewById(R.id.tvStepSecureStatus)
        btnWirelessAuth = findViewById(R.id.btnWirelessAuth)
        tvStepWifiStatus = findViewById(R.id.tvStepWifiStatus)

        layoutManualPair = findViewById(R.id.layoutManualPair)
        tvManualPairToggle = findViewById(R.id.tvManualPairToggle)
        etPairPort = findViewById(R.id.etPairPort)
        etPairCode = findViewById(R.id.etPairCode)

        cbEnabled = findViewById(R.id.cbEnabled)
        tvMorningTimeValue = findViewById(R.id.tvMorningTimeValue)
        tvEveningTimeValue = findViewById(R.id.tvEveningTimeValue)
        etJitter = findViewById(R.id.etJitter)
        etWifiSsids = findViewById(R.id.etWifiSsids)
        etPin = findViewById(R.id.etPin)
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

        loadConfigIntoUi()
        KeepAliveService.start(this)
        AlarmScheduler.scheduleAll(this)

        findViewById<View>(R.id.btnPinWidget).setOnClickListener { requestPinClockInWidget() }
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
        findViewById<Button>(R.id.btnLocationWifi).setOnClickListener {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.ACCESS_FINE_LOCATION), 101)
            } else {
                val ssid = ClockInExecutor.getCurrentWifiSsid(this)
                if (ssid.isNotEmpty()) {
                    tvStepWifiStatus.text = "当前 Wi-Fi：$ssid"
                    tvStepWifiStatus.setTextColor(Color.parseColor("#166534"))
                    Toast.makeText(this, "当前 Wi-Fi: $ssid", Toast.LENGTH_LONG).show()
                } else {
                    tvStepWifiStatus.text = "未读到 Wi-Fi（请连 Wi-Fi 并开定位）"
                    tvStepWifiStatus.setTextColor(Color.parseColor("#DC2626"))
                    Toast.makeText(this, "未读到 Wi-Fi SSID（请确认已连 Wi-Fi 且定位开关已打开）", Toast.LENGTH_LONG).show()
                }
            }
        }
        findViewById<Button>(R.id.btnManualPairRun).setOnClickListener { runManualWirelessPairing() }

        findViewById<LinearLayout>(R.id.btnPickMorning).setOnClickListener {
            showTimePicker(selectedMorningTime) { picked ->
                selectedMorningTime = picked
                tvMorningTimeValue.text = picked
            }
        }
        findViewById<LinearLayout>(R.id.btnPickEvening).setOnClickListener {
            showTimePicker(selectedEveningTime) { picked ->
                selectedEveningTime = picked
                tvEveningTimeValue.text = picked
            }
        }
        findViewById<LinearLayout>(R.id.btnToggleManualPair).setOnClickListener {
            val showing = layoutManualPair.visibility == View.VISIBLE
            layoutManualPair.visibility = if (showing) View.GONE else View.VISIBLE
            tvManualPairToggle.text = if (showing) "展开 ▼" else "收起 ▲"
        }
        findViewById<LinearLayout>(R.id.btnToggleAdvanced).setOnClickListener {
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

        findViewById<Button>(R.id.btnSave).setOnClickListener { saveUiToConfig() }
        findViewById<Button>(R.id.btnTestMorning).setOnClickListener { runManualTest("morning") }
        findViewById<Button>(R.id.btnTestEvening).setOnClickListener { runManualTest("evening") }
        findViewById<Button>(R.id.btnRefreshLogs).setOnClickListener { refreshStatus() }
        findViewById<Button>(R.id.btnClearLogs).setOnClickListener {
            cm.clearLogs()
            refreshStatus()
        }

        requestPostNotificationIfNeeded()
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
        ClockInWidgetProvider.updateAllWidgets(this)
    }

    private fun requestPinClockInWidget() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = AppWidgetManager.getInstance(this)
            val provider = ComponentName(this, ClockInWidgetProvider::class.java)
            if (mgr.isRequestPinAppWidgetSupported) {
                val ok = mgr.requestPinAppWidget(provider, null, null)
                if (ok) {
                    Toast.makeText(this, "请在弹窗中确认添加到桌面", Toast.LENGTH_SHORT).show()
                    return
                }
            }
        }
        Toast.makeText(this, "请在桌面长按空白处 → 原子组件 → 最底部「安卓微件」中添加「我来帮你打卡」", Toast.LENGTH_LONG).show()
    }

    private fun showTutorialDialog() {
        val guide = """
            【1. 首次权限配置（按首页 ①→②→③→④ 顺序）】
            ① 点「应用管理」进入系统应用详情页：先点右上角「•••」开启「允许受限设置」（不解除受限无法开悬浮窗），顺手把「电池/耗电管理」设为无限制与允许后台高耗电；
            ② 点「基础权限」依次允许通知、悬浮窗、定位权限；
            ③ 点「无线调试永久授权」，按提示开启无线调试并在通知栏输入 6 位配对码即可（仅需做一次，重启手机永久有效，之后可关闭无线调试，也完全不需要手动开无障碍）；
            ④ 连上公司 Wi-Fi 后点「测 Wi-Fi」，把名称填到下方配置里并保存。

            【2. 把打卡小程序放到桌面（必做）】
            打开微信 → 进入「中资安全助手」小程序 → 点右上角「•••」→ 选择「添加到桌面」。

            【3. 国产手机后台保活（vivo / OriginOS 推荐）】
            应用详情页 → 权限：开启「锁屏显示」与「后台弹出界面」（熄屏定时自动亮屏必开）；电池/耗电管理 → 勾选「允许后台高耗电」。

            【4. 随时中止运行中的任务】
            任务运行期间，随时按一下手机侧边任意「音量键」（音量+ / 音量-）即可立刻中止（通知栏也保留了备用停止按钮）；开启「口袋防误触护盾」后，打卡期间屏幕物理触摸会被自动拦截，避免在兜里误触。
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
        val locOk = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!locOk) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.ACCESS_FINE_LOCATION), 101)
            return
        }
        Toast.makeText(this, "通知、悬浮窗、定位权限已全部开启", Toast.LENGTH_SHORT).show()
    }

    private fun showTimePicker(currentHHMM: String, onPicked: (String) -> Unit) {
        val parts = currentHHMM.split(":")
        val h = parts.getOrNull(0)?.toIntOrNull() ?: 8
        val m = parts.getOrNull(1)?.toIntOrNull() ?: 45
        TimePickerDialog(this, { _, hourOfDay, minute ->
            onPicked(String.format("%02d:%02d", hourOfDay, minute))
        }, h, m, true).show()
    }

    private fun startWirelessPairingGuide() {
        if (WirelessAdbHelper.hasWriteSecureSettings(this)) {
            WirelessAdbHelper.ensureAccessibilityEnabled(this, forceToggle = true)
            Toast.makeText(this, "已拥有永久自拉起权限，打卡时会自动拉起无障碍", Toast.LENGTH_LONG).show()
            window.decorView.postDelayed({ refreshStatus() }, 800)
            return
        }

        if (!WirelessAdbHelper.isWirelessAdbSupported()) {
            AlertDialog.Builder(this)
                .setTitle("当前系统低于 Android 12")
                .setMessage(
                    "本机免电脑无线调试配对需要 Android 12 及以上系统。\n\n" +
                        "您可以用电脑 USB 连接手机后执行一次：\n" +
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
            Toast.makeText(this, "请先完成第 ② 步开启通知权限，才能在通知栏输入 6 位配对码", Toast.LENGTH_LONG).show()
            return
        }

        AlertDialog.Builder(this)
            .setTitle("一键无线调试永久授权（仅需一次）")
            .setMessage(
                "操作步骤（请确保手机已连 Wi-Fi）：\n" +
                    "1. 点下方按钮进入「开发者选项」\n" +
                    "2. 打开「无线调试」→ 点「使用配对码配对设备」（保持弹窗别关）\n" +
                    "3. 下拉顶部通知栏，在「发现配对服务」通知里直接输入 6 位配对码发送即可\n\n" +
                    "授权成功后重启手机永久有效，之后可随时关闭无线调试。"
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
            Toast.makeText(this, "请输入正确的 5 位配对端口和 6 位配对码", Toast.LENGTH_SHORT).show()
            return
        }
        Toast.makeText(this, "正在配对并执行永久授权，请稍候...", Toast.LENGTH_SHORT).show()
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
        val today = ConfigManager.todayStr()
        selectedMorningTime = cfg.morningTime
        selectedEveningTime = cfg.eveningTime
        tvMorningTimeValue.text = cfg.morningTime
        tvEveningTimeValue.text = cfg.eveningTime

        cbEnabled.isChecked = cfg.enabled
        etJitter.setText(cfg.jitterMinutes.toString())
        etWifiSsids.setText(cfg.wifiSsids)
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
    }

    private fun saveUiToConfig() {
        val old = cm.getConfig()
        val updated = old.copy(
            morningTime = selectedMorningTime,
            eveningTime = selectedEveningTime,
            jitterMinutes = etJitter.text.toString().trim().toIntOrNull()?.coerceIn(0, 60) ?: 5,
            wifiSsids = etWifiSsids.text.toString().trim(),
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
        Toast.makeText(this, "配置已保存并更新今日计划", Toast.LENGTH_SHORT).show()
    }

    private fun runManualTest(mode: String) {
        if (ClockInAccessibilityService.instance == null && !WirelessAdbHelper.hasWriteSecureSettings(this)) {
            AlertDialog.Builder(this)
                .setTitle("尚未完成永久授权")
                .setMessage("请先完成首页第 ③ 步【无线调试永久授权】（免装其他 App，仅需一次）。")
                .setPositiveButton("去授权") { _, _ ->
                    startWirelessPairingGuide()
                }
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
        var summary = "今日计划：上班 ${cfg.todayMorningTargetTime} ($mState)  |  下班 ${cfg.todayEveningTargetTime} ($eState)"
        if (!cfg.enabled) summary += "\n[自动打卡守护已暂停]"
        tvStatusSummary.text = summary

        // ① 基础权限汇总
        val notifOk = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        val ovOk = Settings.canDrawOverlays(this)
        val locOk = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val missingBasic = mutableListOf<String>()
        if (!notifOk) missingBasic.add("通知")
        if (!ovOk) missingBasic.add("悬浮窗")
        if (!locOk) missingBasic.add("定位")
        if (missingBasic.isEmpty()) {
            tvStepBasicStatus.text = "已全部就绪"
            tvStepBasicStatus.setTextColor(Color.parseColor("#166534"))
            btnStepBasic.text = "已就绪"
        } else {
            tvStepBasicStatus.text = "待开启：${missingBasic.joinToString("、")}"
            tvStepBasicStatus.setTextColor(Color.parseColor("#DC2626"))
            btnStepBasic.text = "去开启"
        }

        // ② 电池无限制
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val batOk = pm.isIgnoringBatteryOptimizations(packageName)
        tvStepBatteryStatus.text = if (batOk) "电池无限制已开 · 点右侧可进应用管理" else "请进应用管理解除受限并设为无限制"
        tvStepBatteryStatus.setTextColor(Color.parseColor(if (batOk) "#166534" else "#DC2626"))
        btnStepBattery.text = "应用管理"

        // ③ 无线调试永久授权
        val secOk = WirelessAdbHelper.hasWriteSecureSettings(this)
        tvStepSecureStatus.text = if (secOk) "已永久授权 · 打卡时自动拉起无障碍" else "未授权 · 仅需配对一次重启仍有效"
        tvStepSecureStatus.setTextColor(Color.parseColor(if (secOk) "#166534" else "#DC2626"))
        btnWirelessAuth.text = if (secOk) "已授权" else "一键授权"

        // ④ Wi-Fi 状态
        if (locOk) {
            val ssid = ClockInExecutor.getCurrentWifiSsid(this)
            if (ssid.isNotEmpty()) {
                tvStepWifiStatus.text = "当前 Wi-Fi：$ssid"
                tvStepWifiStatus.setTextColor(Color.parseColor("#166534"))
            }
        }

        tvLogs.text = cm.getLogsText()
    }
}
