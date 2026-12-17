package com.zhongzi.autoclockin

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.PowerManager
import android.view.Display
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

class ClockInAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        val caps = serviceInfo?.capabilities ?: 0
        val canRead = (caps and AccessibilityServiceInfo.CAPABILITY_CAN_RETRIEVE_WINDOW_CONTENT) != 0
        val canGesture = (caps and AccessibilityServiceInfo.CAPABILITY_CAN_PERFORM_GESTURES) != 0
        val canKeys = (caps and AccessibilityServiceInfo.CAPABILITY_CAN_REQUEST_FILTER_KEY_EVENTS) != 0
        ConfigManager(this).appendLog("INFO", "无障碍服务已连接 (读屏=$canRead 手势=$canGesture 音量键=$canKeys)")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onKeyEvent(event: KeyEvent?): Boolean {
        if (event != null &&
            event.action == KeyEvent.ACTION_DOWN &&
            (event.keyCode == KeyEvent.KEYCODE_VOLUME_UP || event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) &&
            ClockInExecutor.isRunning()
        ) {
            ClockInExecutor.stopRunningTask(applicationContext)
            return true
        }
        return super.onKeyEvent(event)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        super.onDestroy()
        if (instance === this) instance = null
    }

    fun isAlive(): Boolean {
        return try {
            rootInActiveWindow != null
        } catch (_: Exception) {
            false
        }
    }

    fun getForegroundPackageName(): String {
        return try {
            rootInActiveWindow?.packageName?.toString() ?: ""
        } catch (_: Exception) {
            ""
        }
    }

    fun screenWidth(): Int = resources.displayMetrics.widthPixels
    fun screenHeight(): Int = resources.displayMetrics.heightPixels

    /**
     * Android 11+ 无障碍静默截屏（免录屏弹窗、免 Shell）
     */
    suspend fun captureScreenBitmap(): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return try {
            val deferred = CompletableDeferred<Bitmap?>()
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        try {
                            val hw = Bitmap.wrapHardwareBuffer(screenshot.hardwareBuffer, screenshot.colorSpace)
                            val soft = hw?.copy(Bitmap.Config.ARGB_8888, false)
                            hw?.recycle()
                            screenshot.hardwareBuffer.close()
                            if (!deferred.isCompleted) deferred.complete(soft)
                        } catch (_: Exception) {
                            try { screenshot.hardwareBuffer.close() } catch (_: Exception) {}
                            if (!deferred.isCompleted) deferred.complete(null)
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        ConfigManager(this@ClockInAccessibilityService).appendLog("WARN", "静默截屏返回失败码: $errorCode")
                        if (!deferred.isCompleted) deferred.complete(null)
                    }
                }
            )
            withTimeoutOrNull(3000L) { deferred.await() }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * 纯点按手势（无位移，避免小程序判定为微滑动），超时返回 false 防止误报
     */
    suspend fun clickPoint(x: Float, y: Float, pressDurationMs: Long = 100L): Boolean {
        ClockInExecutor.setTouchShieldPassThrough(applicationContext, true)
        return try {
            val path = Path().apply {
                moveTo(x, y)
            }
            val stroke = GestureDescription.StrokeDescription(path, 0, pressDurationMs)
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            val deferred = CompletableDeferred<Boolean>()
            val dispatched = dispatchGesture(gesture, object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    if (!deferred.isCompleted) deferred.complete(true)
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    if (!deferred.isCompleted) deferred.complete(false)
                }
            }, null)
            if (!dispatched) return false
            withTimeoutOrNull(pressDurationMs + 1500L) { deferred.await() } ?: false
        } catch (_: Exception) {
            false
        } finally {
            ClockInExecutor.setTouchShieldPassThrough(applicationContext, false)
        }
    }

    suspend fun swipePoints(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long): Boolean {
        ClockInExecutor.setTouchShieldPassThrough(applicationContext, true)
        return try {
            val path = Path().apply {
                moveTo(x1, y1)
                lineTo(x2, y2)
            }
            val stroke = GestureDescription.StrokeDescription(path, 0, durationMs)
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            val deferred = CompletableDeferred<Boolean>()
            val dispatched = dispatchGesture(gesture, object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    if (!deferred.isCompleted) deferred.complete(true)
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    if (!deferred.isCompleted) deferred.complete(false)
                }
            }, null)
            if (!dispatched) return false
            withTimeoutOrNull(durationMs + 1500L) { deferred.await() } ?: false
        } catch (_: Exception) {
            false
        } finally {
            ClockInExecutor.setTouchShieldPassThrough(applicationContext, false)
        }
    }

    fun findNodesContaining(textQuery: String): List<AccessibilityNodeInfo> {
        val root = try {
            rootInActiveWindow
        } catch (_: Exception) {
            null
        } ?: return emptyList()
        val out = mutableListOf<AccessibilityNodeInfo>()
        fun dfs(node: AccessibilityNodeInfo?) {
            if (node == null) return
            val t = node.text?.toString() ?: ""
            val d = node.contentDescription?.toString() ?: ""
            if (t.contains(textQuery, ignoreCase = true) || d.contains(textQuery, ignoreCase = true)) {
                out.add(node)
            }
            for (i in 0 until node.childCount) {
                dfs(node.getChild(i))
            }
        }
        dfs(root)
        return out
    }

    /**
     * 遍历所有系统交互窗口（兼容 Android 12+ / OriginOS 独立锁屏窗口）查找数字键节点
     */
    private fun findExactDigitNode(digit: String): AccessibilityNodeInfo? {
        val roots = mutableListOf<AccessibilityNodeInfo>()
        try {
            windows?.forEach { win ->
                win.root?.let { roots.add(it) }
            }
        } catch (_: Exception) {}
        try {
            rootInActiveWindow?.let { r ->
                if (roots.none { it == r }) roots.add(r)
            }
        } catch (_: Exception) {}

        val altDesc1 = "数字 $digit"
        val altDesc2 = "数字$digit"
        var matched: AccessibilityNodeInfo? = null

        fun dfs(node: AccessibilityNodeInfo?) {
            if (node == null || matched != null) return
            val t = node.text?.toString()?.trim() ?: ""
            val d = node.contentDescription?.toString()?.trim() ?: ""
            if (t == digit || d == digit || d == altDesc1 || d == altDesc2) {
                val r = Rect()
                node.getBoundsInScreen(r)
                if (r.width() > 0 && r.height() > 0) {
                    matched = node
                    return
                }
            }
            for (i in 0 until node.childCount) {
                dfs(node.getChild(i))
            }
        }

        for (root in roots) {
            dfs(root)
            if (matched != null) break
        }
        return matched
    }

    fun isDeviceLocked(): Boolean {
        val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        return km.isKeyguardLocked
    }

    private suspend fun tryEnterPinViaNodesOrOcr(pin: String, digitGapMs: Long, cm: ConfigManager): Boolean {
        // 1) 优先尝试多窗口无障碍节点（最快，0 截屏开销）
        val firstDigit = pin.firstOrNull()?.toString() ?: return false
        var hasNodes = false
        for (i in 0 until 3) {
            if (findExactDigitNode(firstDigit) != null) {
                hasNodes = true
                break
            }
            delay(150)
        }

        if (hasNodes) {
            var missingCount = 0
            for ((idx, ch) in pin.withIndex()) {
                val node = findExactDigitNode(ch.toString())
                if (node != null) {
                    val r = Rect()
                    node.getBoundsInScreen(r)
                    clickPoint(r.centerX().toFloat(), r.centerY().toFloat(), 45L)
                    delay(digitGapMs)
                } else {
                    missingCount++
                    cm.appendLog("WARN", "未找到锁屏数字键 (第 ${idx + 1} 位)")
                }
            }
            return missingCount == 0
        }

        // 2) 若系统防偷窥隐藏了锁屏键盘无障碍节点，切换离线 OCR 直接定位 0-9 屏幕坐标
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            cm.appendLog("INFO", "无障碍未读取到锁屏键盘节点，切换离线 OCR 识别数字坐标...")
            val bmp = captureScreenBitmap()
            if (bmp != null) {
                val digitMap = try {
                    VisualOcrAnalyzer.findKeypadDigits(bmp)
                } finally {
                    bmp.recycle()
                }
                if (digitMap.size >= 6) {
                    var missingCount = 0
                    for ((idx, ch) in pin.withIndex()) {
                        val pt = digitMap[ch.toString()]
                        if (pt != null) {
                            clickPoint(pt.first, pt.second, 45L)
                            delay(digitGapMs)
                        } else {
                            missingCount++
                            cm.appendLog("WARN", "OCR 未识别到锁屏数字键 (第 ${idx + 1} 位)")
                        }
                    }
                    return missingCount == 0
                } else {
                    cm.appendLog("WARN", "OCR 仅识别到 ${digitMap.size} 个数字键，密码键盘可能未弹出")
                }
            } else {
                cm.appendLog("WARN", "锁屏状态截屏返回为空，无法 OCR 识别数字键盘")
            }
        }
        return false
    }

    @Suppress("DEPRECATION")
    suspend fun wakeAndUnlock(pinCode: String, cm: ConfigManager): Boolean {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (!pm.isInteractive) {
            cm.appendLog("INFO", "设备处于熄屏状态，正在通过官方亮屏通道唤醒屏幕...")
            WakeScreenActivity.wake(applicationContext)
            try {
                val wl = pm.newWakeLock(
                    PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP or PowerManager.ON_AFTER_RELEASE,
                    "ZhongziAutoClockIn:WakeLock"
                )
                wl.acquire(3500L)
            } catch (_: Exception) {}

            // 动态等待屏幕真正点亮（最快 100ms，最多等 2.2s）
            for (i in 0 until 22) {
                if (pm.isInteractive) break
                delay(100)
            }
            if (!pm.isInteractive) {
                cm.appendLog("ERROR", "屏幕未能点亮：请在系统应用管理中为本应用开启「锁屏显示」和「后台弹出界面」权限")
                return false
            }
            delay(260)
        }

        if (!isDeviceLocked()) return true

        val pin = pinCode.trim()
        if (pin.isBlank()) {
            cm.appendLog("ERROR", "设备处于锁屏状态且未填写锁屏数字密码")
            return false
        }

        val w = screenWidth().toFloat()
        val h = screenHeight().toFloat()

        // 最多尝试 2 次上滑调出密码盘（首次上滑若被锁屏动画吞掉，补滑一次）
        for (swipeAttempt in 1..2) {
            swipePoints(w * 0.5f, h * 0.80f, w * 0.5f, h * 0.24f, if (swipeAttempt == 1) 260L else 320L)
            delay(if (swipeAttempt == 1) 380L else 480L)

            if (!isDeviceLocked()) return true

            val digitGapMs = cm.getConfig().pinDigitGapMs.toLong().coerceIn(40L, 500L)
            val enteredAll = tryEnterPinViaNodesOrOcr(pin, digitGapMs, cm)
            if (enteredAll) {
                for (i in 0 until 6) {
                    if (!isDeviceLocked()) break
                    delay(90)
                }
                if (isDeviceLocked()) {
                    for (okLabel in listOf("确定", "完成", "确认", "OK")) {
                        val okNode = findExactDigitNode(okLabel)
                        if (okNode != null) {
                            val r = Rect()
                            okNode.getBoundsInScreen(r)
                            clickPoint(r.centerX().toFloat(), r.centerY().toFloat(), 45L)
                            delay(260)
                            break
                        }
                    }
                }
                break
            } else if (swipeAttempt == 1 && isDeviceLocked()) {
                cm.appendLog("WARN", "首次上滑后未检测到密码键盘，正在补滑一次...")
            }
        }

        val unlocked = !isDeviceLocked()
        cm.appendLog(if (unlocked) "INFO" else "ERROR", if (unlocked) "自动亮屏解锁成功" else "密码解锁失败")
        return unlocked
    }

    suspend fun openMiniProgramFromDesktop(cfg: AppConfig, cm: ConfigManager): Pair<Boolean, String> {
        val curPkg = try {
            rootInActiveWindow?.packageName?.toString() ?: ""
        } catch (_: Exception) {
            ""
        }
        if (curPkg == "com.tencent.mm" &&
            (findNodesContaining("中资数据打卡").isNotEmpty() || findNodesContaining("点击按钮进行打卡").isNotEmpty())
        ) {
            cm.appendLog("INFO", "当前已在小程序页面内")
            return true to "已在小程序页面内"
        }

        val swipeWaitMs = (cfg.swipeIntervalSec * 1000f).toLong().coerceIn(250L, 10000L)
        val homeWaitMs = cfg.homeWaitMs.toLong().coerceIn(200L, 2000L)
        val swipeDurationMs = cfg.swipeDurationMs.toLong().coerceIn(150L, 1000L)

        cm.appendLog("INFO", "返回桌面查找 [${cfg.miniProgramName}] 快捷方式...")
        performGlobalAction(GLOBAL_ACTION_HOME)
        delay(homeWaitMs)
        performGlobalAction(GLOBAL_ACTION_HOME)
        delay(homeWaitMs)

        val patterns = listOf(cfg.miniProgramName, cfg.miniProgramShortName).filter { it.isNotBlank() }
        var targetNode: AccessibilityNodeInfo? = null
        var matchedText = ""

        val wInt = screenWidth()
        val hInt = screenHeight()
        val w = wInt.toFloat()
        val h = hInt.toFloat()

        fun isOnScreen(r: Rect): Boolean {
            return r.width() > 0 && r.height() > 0 &&
                r.centerX() in 1 until wInt &&
                r.centerY() in 1 until hInt
        }

        fun getAllRoots(): List<AccessibilityNodeInfo> {
            val roots = mutableListOf<AccessibilityNodeInfo>()
            try {
                rootInActiveWindow?.let { roots.add(it) }
            } catch (_: Exception) {}
            try {
                windows?.forEach { win ->
                    val r = win.root
                    if (r != null && roots.none { it == r }) roots.add(r)
                }
            } catch (_: Exception) {}
            return roots
        }

        // 仅采集当前屏幕可见区域内的图标文字（多窗口兜底，排除 OriginOS 离屏缓存节点）
        fun collectVisiblePageFingerprint(): Pair<String, Int> {
            val roots = getAllRoots()
            val labels = mutableListOf<String>()
            val r = Rect()
            fun dfs(n: AccessibilityNodeInfo?) {
                if (n == null || labels.size >= 40) return
                val t = n.text?.toString()?.trim()
                if (!t.isNullOrEmpty()) {
                    n.getBoundsInScreen(r)
                    if (isOnScreen(r) && r.centerY() in (hInt * 0.08f).toInt()..(hInt * 0.85f).toInt()) {
                        labels.add("$t@${r.centerX() / 100},${r.centerY() / 100}")
                    }
                }
                for (i in 0 until n.childCount) dfs(n.getChild(i))
            }
            for (root in roots) {
                dfs(root)
                if (labels.isNotEmpty()) break
            }
            return labels.joinToString("|") to labels.size
        }

        fun searchCurrentPage(): AccessibilityNodeInfo? {
            val roots = getAllRoots()
            var found: AccessibilityNodeInfo? = null
            fun dfs(node: AccessibilityNodeInfo?, query: String) {
                if (node == null || found != null) return
                val t = node.text?.toString() ?: ""
                val d = node.contentDescription?.toString() ?: ""
                if (t.contains(query, ignoreCase = true) || d.contains(query, ignoreCase = true)) {
                    val r = Rect()
                    node.getBoundsInScreen(r)
                    if (isOnScreen(r)) {
                        found = node
                        return
                    }
                }
                for (i in 0 until node.childCount) dfs(node.getChild(i), query)
            }
            for (p in patterns) {
                for (root in roots) {
                    dfs(root, p)
                    if (found != null) {
                        matchedText = p
                        return found
                    }
                }
            }
            return null
        }

        targetNode = searchCurrentPage()
        var (prevFp, page0Count) = collectVisiblePageFingerprint()
        cm.appendLog("INFO", "桌面初始页可见标签数: $page0Count")

        // 向右逐页查找（最多翻 8 页）；真实校验 swipePoints 返回值，防止手势被拒空跑 8 次
        var consecutiveSwipeReject = 0
        for (page in 0 until 8) {
            if (targetNode != null) break
            cm.appendLog("INFO", "桌面第 ${page + 1} 次向右翻页查找 (手势 ${swipeDurationMs}ms / 等待 ${cfg.swipeIntervalSec}s)")
            val swiped = swipePoints(w * 0.85f, h * 0.5f, w * 0.15f, h * 0.5f, swipeDurationMs)
            if (!swiped) {
                consecutiveSwipeReject++
                cm.appendLog("WARN", "第 ${page + 1} 次桌面翻页手势被系统拒绝 (dispatchGesture=false)")
                if (consecutiveSwipeReject >= 2) {
                    return false to "桌面翻页手势被系统拦截，请进「应用管理」重新确认已开启「允许受限设置」并重试"
                }
                delay(400)
                continue
            }
            consecutiveSwipeReject = 0
            delay(swipeWaitMs)
            targetNode = searchCurrentPage()
            if (targetNode != null) break
            val (curFp, _) = collectVisiblePageFingerprint()
            if (curFp.isNotEmpty() && curFp == prevFp) {
                cm.appendLog("INFO", "已到达桌面最末页（当前屏可见图标无变化），停止翻页")
                break
            }
            prevFp = curFp
        }

        if (targetNode == null) {
            return false to "桌面未找到 [${cfg.miniProgramName}] 快捷方式，请先在小程序右上角 ••• 添加到桌面"
        }

        val r = Rect()
        targetNode.getBoundsInScreen(r)
        cm.appendLog("INFO", "找到桌面图标 [$matchedText] (${r.centerX()}, ${r.centerY()})，正在点击...")
        val tapOk = clickPoint(r.centerX().toFloat(), r.centerY().toFloat(), 50L)
        if (!tapOk) {
            return false to "点击桌面快捷方式失败"
        }
        cm.appendLog("INFO", "已点击桌面图标，开始视觉+OCR 动态监测蓝圈就绪...")
        delay(900)
        return true to "已启动小程序"
    }

    suspend fun goHomeAndLock(shouldLock: Boolean, cm: ConfigManager): Boolean {
        val homeOk = performGlobalAction(GLOBAL_ACTION_HOME)
        delay(260)
        if (!shouldLock) {
            cm.appendLog("INFO", "已返回桌面 -> $homeOk")
            return homeOk
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val lockOk = performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
            cm.appendLog("INFO", "已返回桌面并执行自动锁屏 -> $lockOk")
            lockOk
        } else {
            cm.appendLog("WARN", "当前安卓版本低于 9.0，不支持无障碍自动锁屏")
            false
        }
    }

    companion object {
        @Volatile
        var instance: ClockInAccessibilityService? = null
    }
}
