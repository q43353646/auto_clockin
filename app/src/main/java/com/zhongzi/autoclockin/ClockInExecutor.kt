package com.zhongzi.autoclockin

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.PixelFormat
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

object ClockInExecutor {

    private enum class RunOutcome {
        SUCCESS,
        ALREADY_CLOCKED_IN,
        FAILED,
        CANCELLED
    }

    private const val NOTIF_ID_RUNNING = 8050
    private const val CHANNEL_RESULT = "zhongzi_clockin_result"
    private const val CHANNEL_RUNNING = "zhongzi_clockin_running"

    private val running = AtomicBoolean(false)
    private val cancelledByUser = AtomicBoolean(false)

    @Volatile
    private var activeJob: Job? = null

    @Volatile
    private var touchShieldView: View? = null

    @Volatile
    private var touchShieldLp: WindowManager.LayoutParams? = null

    @Volatile
    private var lastScreenshotTimeMs: Long = 0L

    fun isRunning(): Boolean = running.get()

    /**
     * 随时急停当前正在运行的打卡任务（音量键 / 通知栏按钮共用）
     */
    fun stopRunningTask(context: Context) {
        if (!running.get()) {
            hideTouchShield(context)
            hideRunningNotification(context)
            return
        }
        cancelledByUser.set(true)
        activeJob?.cancel(CancellationException("USER_CANCELLED"))
        activeJob = null
        hideTouchShield(context)
        hideRunningNotification(context)
        ConfigManager(context).appendLog("WARN", "用户已手动中止当前打卡任务")
        Handler(Looper.getMainLooper()).post {
            Toast.makeText(context.applicationContext, "已中止本次打卡任务", Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * 全屏透明口袋防误触护盾：拦截兜里物理触摸，不影响截屏视觉识别与 OCR
     */
    private fun showTouchShield(context: Context) {
        if (!Settings.canDrawOverlays(context)) return
        Handler(Looper.getMainLooper()).post {
            try {
                hideTouchShieldImmediate(context)
                val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
                val shield = View(context).apply {
                    setBackgroundColor(Color.TRANSPARENT)
                    setOnTouchListener { _, _ -> true }
                }
                val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                } else {
                    @Suppress("DEPRECATION")
                    WindowManager.LayoutParams.TYPE_PHONE
                }
                val lp = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    type,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT
                )
                wm.addView(shield, lp)
                touchShieldView = shield
                touchShieldLp = lp
            } catch (_: Exception) {}
        }
    }

    /**
     * 仅在无障碍执行点击/滑动瞬间放行手势，执行完毕立刻恢复防误触拦截
     */
    suspend fun setTouchShieldPassThrough(context: Context, passThrough: Boolean) {
        val v = touchShieldView ?: return
        val lp = touchShieldLp ?: return
        val done = CompletableDeferred<Unit>()
        Handler(Looper.getMainLooper()).post {
            try {
                if (touchShieldView === v && v.isAttachedToWindow) {
                    val baseFlags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                    lp.flags = if (passThrough) {
                        baseFlags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    } else {
                        baseFlags
                    }
                    val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
                    wm.updateViewLayout(v, lp)
                }
            } catch (_: Exception) {
            } finally {
                if (!done.isCompleted) done.complete(Unit)
            }
        }
        done.await()
        if (passThrough) delay(50)
    }

    private fun hideTouchShieldImmediate(context: Context) {
        val v = touchShieldView ?: return
        touchShieldView = null
        touchShieldLp = null
        try {
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            wm.removeView(v)
        } catch (_: Exception) {}
    }

    private fun hideTouchShield(context: Context) {
        Handler(Looper.getMainLooper()).post {
            hideTouchShieldImmediate(context)
        }
    }

    private fun showRunningNotification(context: Context, modeLabel: String) {
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL_RUNNING, "打卡执行中控制", NotificationManager.IMPORTANCE_LOW)
                )
            }
            val stopIntent = Intent(context, StopTaskReceiver::class.java).apply {
                action = StopTaskReceiver.ACTION_STOP_CLOCKIN
            }
            val stopPi = PendingIntent.getBroadcast(
                context,
                8051,
                stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notif = NotificationCompat.Builder(context, CHANNEL_RUNNING)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setLargeIcon(BitmapFactory.decodeResource(context.resources, R.mipmap.ic_launcher))
                .setContentTitle("正在执行$modeLabel...")
                .setContentText("按任意音量键或点下方按钮可随时中止任务")
                .setOngoing(true)
                .addAction(0, "■ 停止打卡", stopPi)
                .build()
            nm.notify(NOTIF_ID_RUNNING, notif)
        } catch (_: Exception) {}
    }

    private fun hideRunningNotification(context: Context) {
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(NOTIF_ID_RUNNING)
        } catch (_: Exception) {}
    }

    fun getCurrentWifiSsid(context: Context): String {
        return try {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            if (!wm.isWifiEnabled) return ""
            @Suppress("DEPRECATION")
            val raw = wm.connectionInfo?.ssid ?: return ""
            val clean = raw.trim('"')
            if (clean == "<unknown ssid>" || clean == "0x") "" else clean
        } catch (_: Exception) {
            ""
        }
    }

    private fun checkCompanyWifi(context: Context, ssids: String): Pair<Boolean, String> {
        if (ssids.isBlank()) return true to "未绑定公司 Wi-Fi，跳过校验"
        val cur = getCurrentWifiSsid(context)
        if (cur.isBlank()) return false to "未读取到 Wi-Fi SSID（请确认已连 Wi-Fi 且开启位置权限/定位开关）"
        val allowed = ssids.split(",", "，", "\n").map { it.trim() }.filter { it.isNotEmpty() }
        return if (allowed.any { it.equals(cur, ignoreCase = true) }) {
            true to "已连接公司 Wi-Fi: $cur"
        } else {
            false to "当前 Wi-Fi [$cur] 不在公司列表 [$ssids] 中"
        }
    }

    private suspend fun confirmIfUserActive(context: Context, service: ClockInAccessibilityService, modeLabel: String): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        if (!pm.isInteractive || service.isDeviceLocked()) return true
        if (!Settings.canDrawOverlays(context)) return true

        val deferred = CompletableDeferred<Boolean>()
        val mainHandler = Handler(Looper.getMainLooper())
        mainHandler.post {
            try {
                val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
                val box = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setBackgroundColor(Color.parseColor("#E61E293B"))
                    setPadding(36, 28, 36, 28)
                }
                val tv = TextView(context).apply {
                    setTextColor(Color.WHITE)
                    textSize = 15f
                    text = "5 秒后自动执行$modeLabel..."
                }
                val btn = Button(context).apply {
                    text = "取消本次自动打卡"
                    setOnClickListener {
                        if (!deferred.isCompleted) deferred.complete(false)
                    }
                }
                box.addView(tv)
                box.addView(btn)

                val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                } else {
                    @Suppress("DEPRECATION")
                    WindowManager.LayoutParams.TYPE_PHONE
                }
                val lp = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    type,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                    y = 220
                }
                wm.addView(box, lp)

                var sec = 5
                val tick = object : Runnable {
                    override fun run() {
                        if (deferred.isCompleted || cancelledByUser.get()) {
                            try { wm.removeView(box) } catch (_: Exception) {}
                            if (!deferred.isCompleted) deferred.complete(false)
                            return
                        }
                        if (sec <= 0) {
                            try { wm.removeView(box) } catch (_: Exception) {}
                            deferred.complete(true)
                            return
                        }
                        tv.text = "${sec} 秒后自动执行$modeLabel..."
                        sec--
                        mainHandler.postDelayed(this, 1000)
                    }
                }
                mainHandler.post(tick)
            } catch (_: Exception) {
                if (!deferred.isCompleted) deferred.complete(true)
            }
        }
        return deferred.await()
    }

    /**
     * 统一发送打卡结果通知（成功 / 已手动打过卡 / 失败）
     */
    private fun sendResultNotification(context: Context, title: String, detail: String) {
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val ch = NotificationChannel(CHANNEL_RESULT, "打卡结果通知（成功/失败/已打）", NotificationManager.IMPORTANCE_HIGH)
                nm.createNotificationChannel(ch)
            }
            val pi = PendingIntent.getActivity(
                context,
                8001,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notif = NotificationCompat.Builder(context, CHANNEL_RESULT)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setLargeIcon(BitmapFactory.decodeResource(context.resources, R.mipmap.ic_launcher))
                .setContentTitle(title)
                .setContentText(detail)
                .setStyle(NotificationCompat.BigTextStyle().bigText(detail))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build()
            nm.notify(8100 + (System.currentTimeMillis() % 100).toInt(), notif)
        } catch (_: Exception) {}
    }

    private fun launchFallbackAlarm(context: Context, cm: ConfigManager, modeLabel: String, reason: String) {
        cm.appendLog("WARN", "触发全屏兜底闹钟提醒 ($modeLabel): $reason")
        val intent = Intent(context, FallbackAlarmActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra("modeLabel", modeLabel)
            putExtra("reason", reason)
        }
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val chId = "zhongzi_alarm_fallback"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val ch = NotificationChannel(chId, "打卡兜底强提醒", NotificationManager.IMPORTANCE_HIGH)
                nm.createNotificationChannel(ch)
            }
            val pi = PendingIntent.getActivity(
                context,
                9001,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notif = NotificationCompat.Builder(context, chId)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle("该${modeLabel}啦！")
                .setContentText(reason)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setFullScreenIntent(pi, true)
                .setAutoCancel(true)
                .build()
            nm.notify(9001, notif)
        } catch (_: Exception) {}

        try {
            context.startActivity(intent)
        } catch (_: Exception) {}
    }

    /**
     * 安全截屏：保证两次 takeScreenshot 至少间隔 1.1s 防止 Android 11+ 限流(errorCode=3)，断联自动重拉
     */
    private suspend fun safeCaptureBitmap(context: Context): Pair<ClockInAccessibilityService?, Bitmap?> {
        val elapsed = System.currentTimeMillis() - lastScreenshotTimeMs
        if (elapsed in 0L until 1100L) {
            delay(1100L - elapsed)
        }
        var svc = WirelessAdbHelper.getFreshAccessibilityService(context, forceReenable = false)
        lastScreenshotTimeMs = System.currentTimeMillis()
        var bmp = svc?.captureScreenBitmap()
        if (bmp == null && !cancelledByUser.get()) {
            delay(1150L)
            svc = WirelessAdbHelper.getFreshAccessibilityService(context, forceReenable = true)
            lastScreenshotTimeMs = System.currentTimeMillis()
            bmp = svc?.captureScreenBitmap()
        }
        return svc to bmp
    }

    /**
     * 只要 OCR 扫到小程序打卡页，就顺手把左右两侧（上班/下班）的真实打卡时间同步到配置与桌面小组件，
     * 避免测试点击或复查兜底时用当前手机时间覆盖小程序里的真实打卡时间。
     */
    private fun syncBothSidesFromOcr(context: Context, cm: ConfigManager, ocr: OcrPageState?, newlyAutoMode: String? = null) {
        if (ocr == null || !ocr.isOnClockInPage()) return
        val today = ConfigManager.todayStr()
        var cfg = cm.getConfig()
        var changed = false

        if (ocr.isSideClockedIn("morning")) {
            val mt = ocr.extractClockInTime("morning")
            val curTime = if (cfg.lastMorningRecordDate == today) cfg.lastMorningActualTime else ""
            val curSrc = if (cfg.lastMorningRecordDate == today) cfg.lastMorningSource else ""
            val nextTime = mt ?: curTime
            val nextSrc = when {
                curSrc == "AUTO" -> "AUTO"
                newlyAutoMode == "morning" && curSrc != "MANUAL" -> "AUTO"
                else -> "MANUAL"
            }
            if (cfg.lastMorningActualTime != nextTime ||
                cfg.lastMorningRecordDate != today ||
                cfg.lastMorningStatus != "SUCCESS" ||
                cfg.lastMorningSource != nextSrc
            ) {
                cfg = cfg.copy(
                    lastMorningSuccessDate = today,
                    lastMorningStatus = "SUCCESS",
                    lastMorningActualTime = nextTime,
                    lastMorningRecordDate = today,
                    lastMorningSource = nextSrc
                )
                changed = true
            }
        }
        if (ocr.isSideClockedIn("evening")) {
            val et = ocr.extractClockInTime("evening")
            val curTime = if (cfg.lastEveningRecordDate == today) cfg.lastEveningActualTime else ""
            val curSrc = if (cfg.lastEveningRecordDate == today) cfg.lastEveningSource else ""
            val nextTime = et ?: curTime
            val nextSrc = when {
                curSrc == "AUTO" -> "AUTO"
                newlyAutoMode == "evening" && curSrc != "MANUAL" -> "AUTO"
                else -> "MANUAL"
            }
            if (cfg.lastEveningActualTime != nextTime ||
                cfg.lastEveningRecordDate != today ||
                cfg.lastEveningStatus != "SUCCESS" ||
                cfg.lastEveningSource != nextSrc
            ) {
                cfg = cfg.copy(
                    lastEveningSuccessDate = today,
                    lastEveningStatus = "SUCCESS",
                    lastEveningActualTime = nextTime,
                    lastEveningRecordDate = today,
                    lastEveningSource = nextSrc
                )
                changed = true
            }
        }
        if (changed) {
            cm.saveConfig(cfg)
            ClockInWidgetProvider.updateAllWidgets(context)
        }
    }

    /**
     * 阶段2：动态视觉(蓝/红圈) + 离线中文 OCR 轮询等待 -> 精准点圆心 -> OCR 终极确认红框标记
     */
    private suspend fun performVisualOcrClockIn(
        context: Context,
        mode: String,
        isManualTest: Boolean,
        cfg: AppConfig,
        cm: ConfigManager
    ): Pair<RunOutcome, String> {
        val label = if (mode == "morning") "上班打卡" else "下班打卡"
        val sideName = if (mode == "morning") "左侧(上班)" else "右侧(下班)"
        val maxWaitMs = (cfg.openAppWaitSec * 1000f).toLong().coerceIn(4000L, 45000L)
        val postClickWaitMs = (cfg.postClickWaitSec * 1000f).toLong().coerceIn(800L, 20000L)

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            cm.appendLog("INFO", "系统低于 Android 11，等待 ${cfg.openAppWaitSec}s 后按固定坐标点击")
            delay(maxWaitMs)
            val dm = context.resources.displayMetrics
            val cx = dm.widthPixels * cfg.fallbackClickXRatio
            val cy = dm.heightPixels * cfg.fallbackClickYRatio
            val svc = WirelessAdbHelper.getFreshAccessibilityService(context, forceReenable = true)
            val ok = svc?.clickPoint(cx, cy, 50L) == true
            if (!ok) return RunOutcome.FAILED to "点击蓝圈失败"
            delay(postClickWaitMs)
            return RunOutcome.SUCCESS to "${label}已点击提交"
        }

        var launchStartTimeMs = System.currentTimeMillis()
        var deadline = launchStartTimeMs + maxWaitMs
        var readyX = -1f
        var readyY = -1f
        var round = 0
        var lastStatusNote = "未进入打卡页面"
        var relaunchAttempted = false
        var consecutiveOffPageRounds = 0

        while (System.currentTimeMillis() < deadline) {
            if (cancelledByUser.get()) return RunOutcome.CANCELLED to "用户已手动中止"
            round++
            val (scanSvc, bmp) = safeCaptureBitmap(context)
            var shouldRelaunchReason: String? = null

            if (bmp != null) {
                try {
                    val circle = VisualOcrAnalyzer.analyzeCircle(bmp)
                    val ocr = VisualOcrAnalyzer.recognizeText(bmp)
                    val fgPkg = scanSvc?.getForegroundPackageName() ?: ""
                    syncBothSidesFromOcr(context, cm, ocr)

                    // 无论定时还是手动测试：确认在打卡页后，OCR 文字或蓝色打卡标签任一命中即判已打卡，立刻跳过点击
                    val hitByOcr = ocr != null && ocr.isOnClockInPage() && ocr.isSideClockedIn(mode)
                    val hitByBadge = ocr != null && ocr.isOnClockInPage() && VisualOcrAnalyzer.hasNormalBadgeBlue(bmp, mode)
                    if (hitByOcr || hitByBadge) {
                        val clockTime = ocr?.extractClockInTime(mode)
                        val timeHint = if (clockTime != null) "（打卡时间 $clockTime）" else ""
                        val hitSource = if (hitByOcr) "OCR" else "蓝色打卡标签"
                        cm.appendLog("INFO", "第${round}次扫描：${hitSource} 发现${sideName}已有打卡记录$timeHint，跳过重复点击")
                        return RunOutcome.ALREADY_CLOCKED_IN to "检测到今日${label}已手动完成$timeHint，已跳过重复操作"
                    }

                    val onClockInPage = (ocr != null && ocr.isOnClockInPage()) || circle.state != CircleState.NONE
                    if (onClockInPage) {
                        consecutiveOffPageRounds = 0
                    } else {
                        consecutiveOffPageRounds++
                    }

                    when (circle.state) {
                        CircleState.BLUE_READY -> {
                            val ocrBusy = ocr != null && ocr.isLocatingOrOutOfRange()
                            val ocrValid = ocr == null || ocr.isOnClockInPage()
                            if (ocrBusy) {
                                lastStatusNote = "OCR 提示定位中或不在考勤范围"
                                cm.appendLog("INFO", "第${round}次扫描：见蓝圈但 $lastStatusNote，继续等待...")
                            } else if (!ocrValid) {
                                lastStatusNote = "当前界面非打卡页"
                                consecutiveOffPageRounds++
                                cm.appendLog("INFO", "第${round}次扫描：尚未进入打卡页，继续等待...")
                            } else {
                                readyX = circle.centerX
                                readyY = circle.centerY
                                cm.appendLog(
                                    "INFO",
                                    "第${round}次扫描就绪！蓝圈圆心 (${readyX.toInt()}, ${readyY.toInt()})，蓝色占比 ${(circle.blueRatio * 100).toInt()}%"
                                )
                                break
                            }
                        }
                        CircleState.RED_LOCATING -> {
                            lastStatusNote = "红圈定位中/未进入考勤范围"
                            cm.appendLog(
                                "INFO",
                                "第${round}次扫描：检测到红圈 (占比 ${(circle.redRatio * 100).toInt()}%)，定位中继续等待..."
                            )
                        }
                        CircleState.NONE -> {
                            lastStatusNote = "小程序页面仍在加载"
                            cm.appendLog("INFO", "第${round}次扫描：页面加载中，尚未出现打卡圆圈...")
                        }
                    }

                    // 首次打开闪退/白屏自检：最多自动返回桌面重拉 1 次
                    if (!relaunchAttempted && !cancelledByUser.get() && consecutiveOffPageRounds >= 2) {
                        val elapsed = System.currentTimeMillis() - launchStartTimeMs
                        val leftWeChat = fgPkg.isNotEmpty() && fgPkg != "com.tencent.mm" && fgPkg != context.packageName
                        val onWeChatHome = ocr != null && !ocr.isOnClockInPage() &&
                            (ocr.allText.contains("通讯录") || ocr.allText.contains("发现"))
                        shouldRelaunchReason = when {
                            elapsed >= 3500L && leftWeChat -> "检测到已退回桌面或非微信界面 ($fgPkg)"
                            elapsed >= 3500L && onWeChatHome -> "检测到小程序已退回微信主界面"
                            elapsed >= 5500L && consecutiveOffPageRounds >= 3 -> "连续 ${consecutiveOffPageRounds} 次未检测到打卡页（疑似小程序闪退或白屏）"
                            else -> null
                        }
                    }
                } finally {
                    bmp.recycle()
                }
            } else {
                cm.appendLog("WARN", "第${round}次静默截屏为空，等待重试...")
            }

            if (shouldRelaunchReason != null && !relaunchAttempted && !cancelledByUser.get()) {
                relaunchAttempted = true
                cm.appendLog("WARN", "$shouldRelaunchReason，正在自动返回桌面重拉小程序（第 2 次尝试）...")
                val relaunchSvc = WirelessAdbHelper.getFreshAccessibilityService(context, forceReenable = true)
                if (relaunchSvc == null) {
                    return RunOutcome.FAILED to "首次打开疑似闪退，自动重拉时无法拉起无障碍服务"
                }
                val (reopened, reopenMsg) = relaunchSvc.openMiniProgramFromDesktop(cfg, cm)
                if (!reopened) {
                    return RunOutcome.FAILED to "首次打开疑似闪退，自动重拉小程序失败：$reopenMsg"
                }
                consecutiveOffPageRounds = 0
                launchStartTimeMs = System.currentTimeMillis()
                deadline = launchStartTimeMs + maxWaitMs
                lastStatusNote = "已自动重拉小程序，重新等待蓝圈"
                continue
            }

            delay(120)
        }

        if (cancelledByUser.get()) return RunOutcome.CANCELLED to "用户已手动中止"
        if (readyX < 0f || readyY < 0f) {
            return RunOutcome.FAILED to "超过 ${cfg.openAppWaitSec}s 未检测到就绪蓝圈（最后状态：$lastStatusNote），已放弃盲点"
        }

        var clickSvc = WirelessAdbHelper.getFreshAccessibilityService(context, forceReenable = false)
        var clickedOk = clickSvc?.clickPoint(readyX, readyY, 50L) == true
        cm.appendLog("INFO", "点击蓝圈圆心 (${readyX.toInt()}, ${readyY.toInt()}) -> $clickedOk")
        if (!clickedOk && !cancelledByUser.get()) {
            cm.appendLog("WARN", "首次点击返回 false，重新拉起无障碍重试...")
            clickSvc = WirelessAdbHelper.getFreshAccessibilityService(context, forceReenable = true)
            clickedOk = clickSvc?.clickPoint(readyX, readyY, 50L) == true
            cm.appendLog("INFO", "重试点击蓝圈圆心 (${readyX.toInt()}, ${readyY.toInt()}) -> $clickedOk")
        }
        if (!clickedOk) {
            return RunOutcome.FAILED to "点击蓝圈失败（无障碍服务被系统拦截）"
        }

        delay(postClickWaitMs)
        var verifiedByOcr = false
        var verifiedTime: String? = null
        var sawExplicitUnclocked = false

        for (attempt in 1..2) {
            if (cancelledByUser.get()) return RunOutcome.CANCELLED to "用户已手动中止"
            val (_, verifyBmp) = safeCaptureBitmap(context)
            if (verifyBmp != null) {
                try {
                    val ocr = VisualOcrAnalyzer.recognizeText(verifyBmp)
                    val badgeBlue = VisualOcrAnalyzer.hasNormalBadgeBlue(verifyBmp, mode)
                    syncBothSidesFromOcr(context, cm, ocr, newlyAutoMode = mode)
                    if (ocr != null) {
                        val zoneText = if (mode == "morning") ocr.leftBoxText else ocr.rightBoxText
                        cm.appendLog("INFO", "点后第${attempt}次 OCR 复查${sideName}: [$zoneText] (蓝标=$badgeBlue)")
                        if (ocr.allText.contains("不在考勤范围") || ocr.allText.contains("定位失败")) {
                            return RunOutcome.FAILED to "OCR 检测到失败提示：不在考勤范围或定位失败"
                        }
                        if (ocr.isSideClockedIn(mode) || badgeBlue) {
                            verifiedByOcr = true
                            verifiedTime = ocr.extractClockInTime(mode)
                            break
                        }
                        if (zoneText.contains("未打卡")) {
                            sawExplicitUnclocked = true
                        }
                    } else if (badgeBlue) {
                        verifiedByOcr = true
                        break
                    }
                } finally {
                    verifyBmp.recycle()
                }
            }
            if (attempt == 1) delay(900)
        }

        if (verifiedByOcr) {
            val tHint = if (verifiedTime != null) " ($verifiedTime)" else ""
            return RunOutcome.SUCCESS to "${label}成功，OCR 已确认${sideName}正常打卡$tHint"
        }
        if (sawExplicitUnclocked) {
            return RunOutcome.FAILED to "已点击蓝圈 (${readyX.toInt()}, ${readyY.toInt()})，但 OCR 复查${sideName}仍显示“未打卡”，请手动确认"
        }
        return RunOutcome.SUCCESS to "${label}已精准点击蓝圈提交（复查截屏未完整读取，请留意打卡记录）"
    }

    private suspend fun performGoHomeAndLock(context: Context, shouldLock: Boolean, cm: ConfigManager) {
        val freshSvc = WirelessAdbHelper.getFreshAccessibilityService(context, forceReenable = true)
        if (freshSvc != null) {
            freshSvc.goHomeAndLock(shouldLock, cm)
        } else {
            cm.appendLog("WARN", "返回桌面/自动锁屏失败：无法重新拉起无障碍服务")
        }
    }

    private val TIME_EXTRACT_REGEX = Regex("\\b(\\d{1,2}:\\d{2}:\\d{2})\\b")

    private fun recordClockInStatus(
        context: Context,
        cm: ConfigManager,
        mode: String,
        today: String,
        status: String,
        actualTime: String,
        source: String
    ) {
        val latest = cm.getConfig()
        val updated = if (mode == "morning") {
            latest.copy(
                lastMorningSuccessDate = if (status == "SUCCESS") today else latest.lastMorningSuccessDate,
                lastMorningStatus = status,
                lastMorningActualTime = actualTime,
                lastMorningRecordDate = today,
                lastMorningSource = source
            )
        } else {
            latest.copy(
                lastEveningSuccessDate = if (status == "SUCCESS") today else latest.lastEveningSuccessDate,
                lastEveningStatus = status,
                lastEveningActualTime = actualTime,
                lastEveningRecordDate = today,
                lastEveningSource = source
            )
        }
        cm.saveConfig(updated)
        ClockInWidgetProvider.updateAllWidgets(context)
    }

    fun runAsync(
        context: Context,
        mode: String,
        isManualTest: Boolean,
        onComplete: ((Boolean, String) -> Unit)? = null
    ) {
        if (!running.compareAndSet(false, true)) {
            onComplete?.invoke(false, "已有打卡任务正在运行")
            return
        }
        cancelledByUser.set(false)

        val appCtx = context.applicationContext
        val modeLabel = if (mode == "morning") "上班打卡" else "下班打卡"

        activeJob = CoroutineScope(Dispatchers.IO).launch {
            val cm = ConfigManager(appCtx)
            try {
                val cfg = cm.getConfig()
                val today = ConfigManager.todayStr()

                // 前置跳过（节假日 / 请假 / 未连公司 Wi-Fi）保持静默不发通知
                if (!isManualTest) {
                    if (!cfg.enabled) return@launch
                    if (!HolidayChecker.isWorkday(cm, today)) {
                        cm.appendLog("INFO", "今天 ($today) 为休息日/法定节假日，跳过执行")
                        return@launch
                    }
                    val (wifiOk, wifiMsg) = checkCompanyWifi(appCtx, cfg.wifiSsids)
                    if (!wifiOk) {
                        cm.appendLog("INFO", "Wi-Fi 守卫拦截: $wifiMsg")
                        return@launch
                    }
                    cm.appendLog("INFO", wifiMsg)
                }

                // 真正进入执行阶段：展示通知栏控制通知（运行中按任意音量键即可急停）
                showRunningNotification(appCtx, modeLabel)

                val service1 = WirelessAdbHelper.getFreshAccessibilityService(appCtx, forceReenable = false)
                if (service1 == null) {
                    val msg = "无障碍服务未开启或已被系统回收"
                    cm.appendLog("ERROR", msg)
                    recordClockInStatus(appCtx, cm, mode, today, "FAILED", "", "")
                    sendResultNotification(appCtx, "${modeLabel}失败 (${ConfigManager.nowTimeStr()})", msg)
                    if (!isManualTest) launchFallbackAlarm(appCtx, cm, modeLabel, msg)
                    onComplete?.invoke(false, msg)
                    return@launch
                }

                if (cfg.useActiveCountdown && !isManualTest) {
                    if (!confirmIfUserActive(appCtx, service1, modeLabel)) {
                        cm.appendLog("INFO", "用户取消了本次$modeLabel")
                        return@launch
                    }
                }

                val maxUnlockAttempts = 1 + cfg.unlockRetryCount.coerceIn(0, 2)
                var unlocked = false
                for (attempt in 1..maxUnlockAttempts) {
                    if (cancelledByUser.get()) {
                        onComplete?.invoke(false, "已手动中止本次任务")
                        return@launch
                    }
                    if (attempt > 1) {
                        cm.appendLog("WARN", "锁屏解锁第 ${attempt - 1} 次失败，1 秒后进行第 $attempt/$maxUnlockAttempts 次尝试...")
                        delay(1000)
                    }
                    val unlockSvc = if (attempt == 1) {
                        service1
                    } else {
                        WirelessAdbHelper.getFreshAccessibilityService(appCtx, forceReenable = true) ?: service1
                    }
                    unlocked = unlockSvc.wakeAndUnlock(cfg.pinCode, cm)
                    if (unlocked) break
                }

                if (!unlocked) {
                    val msg = "锁屏亮屏或密码解锁连续 $maxUnlockAttempts 次失败，请确认已开启「锁屏显示/后台弹出界面」并手动打卡"
                    cm.appendLog("ERROR", msg)
                    recordClockInStatus(appCtx, cm, mode, today, "FAILED", "", "")
                    sendResultNotification(appCtx, "${modeLabel}失败 (${ConfigManager.nowTimeStr()})", msg)
                    if (!isManualTest) launchFallbackAlarm(appCtx, cm, modeLabel, msg)
                    onComplete?.invoke(false, msg)
                    return@launch
                }

                if (cfg.enablePocketTouchShield) {
                    showTouchShield(appCtx)
                }

                val maxClockInAttempts = 1 + cfg.clockInRetryCount.coerceIn(0, 5)
                var outcome = RunOutcome.FAILED
                var msg = "打开小程序或打卡未完成"
                for (attempt in 1..maxClockInAttempts) {
                    if (cancelledByUser.get()) {
                        outcome = RunOutcome.CANCELLED
                        msg = "已手动中止本次任务"
                        break
                    }
                    if (attempt > 1) {
                        cm.appendLog("WARN", "第 ${attempt - 1} 轮打卡失败（$msg），正在进行第 $attempt/$maxClockInAttempts 轮完整重试...")
                        delay(800)
                    }
                    val openSvc = if (attempt == 1) {
                        WirelessAdbHelper.getFreshAccessibilityService(appCtx, forceReenable = false) ?: service1
                    } else {
                        WirelessAdbHelper.getFreshAccessibilityService(appCtx, forceReenable = true)
                    }
                    if (openSvc == null) {
                        outcome = RunOutcome.FAILED
                        msg = "无障碍服务未能拉起"
                        continue
                    }
                    val (opened, openMsg) = openSvc.openMiniProgramFromDesktop(cfg, cm)
                    if (!opened) {
                        outcome = RunOutcome.FAILED
                        msg = "打开小程序失败: $openMsg"
                        continue
                    }
                    val res = performVisualOcrClockIn(appCtx, mode, isManualTest, cfg, cm)
                    outcome = res.first
                    msg = res.second
                    if (outcome != RunOutcome.FAILED) {
                        break
                    }
                }
                val now = ConfigManager.nowTimeStr()
                val ocrMatchedTime = TIME_EXTRACT_REGEX.find(msg)?.groupValues?.get(1)
                val latestCfg = cm.getConfig()
                val existingRealTime = if (mode == "morning") {
                    if (latestCfg.lastMorningRecordDate == today) latestCfg.lastMorningActualTime else ""
                } else {
                    if (latestCfg.lastEveningRecordDate == today) latestCfg.lastEveningActualTime else ""
                }
                val existingSource = if (mode == "morning") {
                    if (latestCfg.lastMorningRecordDate == today) latestCfg.lastMorningSource else ""
                } else {
                    if (latestCfg.lastEveningRecordDate == today) latestCfg.lastEveningSource else ""
                }
                // 严格只保留 OCR 读出的真实打卡时间，绝不用当前手机时间充数
                val finalRealTime = ocrMatchedTime ?: existingRealTime
                when (outcome) {
                    RunOutcome.SUCCESS -> {
                        val finalSource = if (existingSource == "MANUAL") "MANUAL" else "AUTO"
                        recordClockInStatus(appCtx, cm, mode, today, "SUCCESS", finalRealTime, finalSource)
                        cm.appendLog("INFO", "完成: $msg")
                        sendResultNotification(appCtx, "${modeLabel}成功 ($now)", msg)
                        performGoHomeAndLock(appCtx, cfg.autoLockAfter, cm)
                        onComplete?.invoke(true, msg)
                    }
                    RunOutcome.ALREADY_CLOCKED_IN -> {
                        val finalSource = if (existingSource == "AUTO") "AUTO" else "MANUAL"
                        recordClockInStatus(appCtx, cm, mode, today, "SUCCESS", finalRealTime, finalSource)
                        cm.appendLog("INFO", "已手动打卡: $msg")
                        sendResultNotification(appCtx, "${modeLabel}已手动完成 ($now)", msg)
                        performGoHomeAndLock(appCtx, cfg.autoLockAfter, cm)
                        onComplete?.invoke(true, msg)
                    }
                    RunOutcome.FAILED -> {
                        val existingStatus = if (mode == "morning") {
                            if (latestCfg.lastMorningRecordDate == today) latestCfg.lastMorningStatus else ""
                        } else {
                            if (latestCfg.lastEveningRecordDate == today) latestCfg.lastEveningStatus else ""
                        }
                        if (existingStatus != "SUCCESS") {
                            recordClockInStatus(appCtx, cm, mode, today, "FAILED", "", "")
                        } else {
                            cm.appendLog("INFO", "今日${modeLabel}已有成功记录，本次异常失败不覆盖小组件状态")
                        }
                        cm.appendLog("ERROR", "未成功: $msg")
                        sendResultNotification(appCtx, "${modeLabel}失败 ($now)", msg)
                        if (!isManualTest) launchFallbackAlarm(appCtx, cm, modeLabel, msg)
                        onComplete?.invoke(false, msg)
                    }
                    RunOutcome.CANCELLED -> {
                        onComplete?.invoke(false, "已手动中止本次任务")
                    }
                }
            } catch (_: CancellationException) {
                onComplete?.invoke(false, "已手动中止本次任务")
            } catch (e: Exception) {
                val msg = "执行异常: ${e.message}"
                cm.appendLog("ERROR", msg)
                sendResultNotification(appCtx, "${modeLabel}失败 (${ConfigManager.nowTimeStr()})", msg)
                if (!isManualTest) launchFallbackAlarm(appCtx, cm, modeLabel, msg)
                onComplete?.invoke(false, msg)
            } finally {
                hideTouchShield(appCtx)
                hideRunningNotification(appCtx)
                activeJob = null
                running.set(false)
            }
        }
    }
}
