package com.zhongzi.autoclockin

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.trinadhthatakula.wadb.Wadb
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

object WirelessAdbHelper {

    const val IDENTITY_NAME = "zhongzi_autoclockin"
    const val DISPLAY_NAME = "我来帮你打卡"

    fun isWirelessAdbSupported(): Boolean {
        return try {
            Wadb.isSupported()
        } catch (_: Exception) {
            false
        }
    }

    fun hasWriteSecureSettings(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.WRITE_SECURE_SETTINGS
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun ensureAccessibilityEnabled(context: Context, forceToggle: Boolean = false): Boolean {
        if (!hasWriteSecureSettings(context)) return false
        return try {
            val resolver = context.contentResolver
            val serviceId = "${context.packageName}/${ClockInAccessibilityService::class.java.name}"
            val current = Settings.Secure.getString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
            val list = current.split(":").filter { it.isNotBlank() }.toMutableList()

            if (list.contains(serviceId) && (forceToggle || ClockInAccessibilityService.instance == null)) {
                val without = list.filter { it != serviceId }.joinToString(":")
                Settings.Secure.putString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, without)
                Thread.sleep(120)
            }

            if (!list.contains(serviceId)) {
                list.add(serviceId)
            }
            Settings.Secure.putString(
                resolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                list.joinToString(":")
            )
            Settings.Secure.putInt(resolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
            ConfigManager(context).appendLog("INFO", "已通过 WRITE_SECURE_SETTINGS 自动拉起无障碍服务")
            true
        } catch (e: Exception) {
            ConfigManager(context).appendLog("WARN", "自拉起无障碍失败: ${e.message}")
            false
        }
    }

    /**
     * 获取当前存活的无障碍服务；若已被系统断开，则通过 WRITE_SECURE_SETTINGS 瞬间重拉并等待新实例连接
     */
    suspend fun getFreshAccessibilityService(
        context: Context,
        forceReenable: Boolean = false
    ): ClockInAccessibilityService? {
        val current = ClockInAccessibilityService.instance
        if (!forceReenable && current != null && current.isAlive()) {
            return current
        }
        if (hasWriteSecureSettings(context)) {
            if (forceReenable || current == null || !current.isAlive()) {
                ClockInAccessibilityService.instance = null
                ensureAccessibilityEnabled(context, forceToggle = true)
                for (i in 0 until 24) {
                    delay(100)
                    val fresh = ClockInAccessibilityService.instance
                    if (fresh != null) {
                        delay(60)
                        return fresh
                    }
                }
            }
        }
        return ClockInAccessibilityService.instance
    }

    /**
     * 通过 mDNS 自动发现当前无线调试连接端口（主线程注册，最多等待 timeoutMs）
     */
    suspend fun discoverConnectionPortOnce(context: Context, timeoutMs: Long = 12000L): Int? {
        val deferred = CompletableDeferred<Int?>()
        val mainHandler = Handler(Looper.getMainLooper())
        var closeSession: (() -> Unit)? = null

        mainHandler.post {
            try {
                val s = Wadb.discoverConnectionPort(
                    context.applicationContext,
                    { port ->
                        if (port != null && !deferred.isCompleted) {
                            deferred.complete(port)
                        }
                    },
                    { err ->
                        ConfigManager(context).appendLog("WARN", "发现连接端口异常: $err")
                    }
                )
                closeSession = { s.close() }
            } catch (e: Exception) {
                if (!deferred.isCompleted) deferred.complete(null)
            }
        }

        val port = withTimeoutOrNull(timeoutMs) { deferred.await() }
        mainHandler.post {
            try {
                closeSession?.invoke()
            } catch (_: Exception) {}
        }
        return port
    }

    /**
     * 完整执行：无线调试配对 -> 自动发现连接端口 -> 本地 ADB 执行 pm grant WRITE_SECURE_SETTINGS -> 拉起无障碍
     */
    suspend fun pairAndGrantPermanentPermission(
        context: Context,
        pairingPort: Int,
        pairingCode: String
    ): Pair<Boolean, String> {
        val cm = ConfigManager(context)
        if (!isWirelessAdbSupported()) {
            return false to "当前系统低于 Android 12，不支持本机免电脑无线调试配对，请使用电脑 USB 执行授权命令。"
        }
        val cleanCode = pairingCode.trim()
        if (pairingPort !in 1..65535 || cleanCode.length != 6) {
            return false to "配对端口或 6 位配对码格式不正确"
        }

        return try {
            cm.appendLog("INFO", "开始无线调试配对 (端口 $pairingPort)...")
            Wadb.pair(
                port = pairingPort,
                pairingCode = cleanCode,
                identityName = IDENTITY_NAME,
                displayName = DISPLAY_NAME
            )
            cm.appendLog("INFO", "无线调试配对成功，正在自动发现调试连接端口...")

            delay(800)
            val connPort = discoverConnectionPortOnce(context, 12000L)
                ?: return false to "配对已成功，但未发现无线调试连接端口，请确认「无线调试」开关保持开启后重试。"

            cm.appendLog("INFO", "已发现调试端口 $connPort，正在执行永久自拉起授权...")
            val pkg = context.packageName
            val cmd = "am force-stop com.vivo.safecenter 2>/dev/null; " +
                "pm grant $pkg android.permission.WRITE_SECURE_SETTINGS; " +
                "appops set $pkg ACCESS_RESTRICTED_SETTINGS allow; " +
                "appops set $pkg android:access_restricted_settings allow"
            var outText = ""
            Wadb.connect(connPort, identityName = IDENTITY_NAME).use { session ->
                val res = session.shell(cmd)
                outText = "${res.stdout} ${res.stderr}".trim()
                cm.appendLog("INFO", "授权+解除受限命令退出码=${res.exitCode} 输出=$outText")
            }

            if (hasWriteSecureSettings(context)) {
                delay(300)
                ensureAccessibilityEnabled(context, forceToggle = true)
                true to "永久授权成功！重启手机后依然有效，现在可以关闭「无线调试」开关了。"
            } else {
                false to "授权命令已执行但权限未生效 ($outText)，请检查手机是否开启了“禁止权限监控”。"
            }
        } catch (e: Exception) {
            val err = e.message ?: e.javaClass.simpleName
            cm.appendLog("ERROR", "内置无线调试授权失败: $err")
            false to "配对或授权失败：$err（请确认配对码未过期且手机已连接 Wi-Fi）"
        }
    }

    /**
     * 已配对过无线调试的设备：开启「无线调试」开关后直接连接执行解除受限设置 + 永久授权
     */
    fun quickUnlockRestrictedAsync(
        context: Context,
        onResult: (Boolean, String) -> Unit
    ) {
        CoroutineScope(Dispatchers.IO).launch {
            val appCtx = context.applicationContext
            val cm = ConfigManager(appCtx)
            try {
                cm.appendLog("INFO", "正在扫描已配对的无线调试端口以解除受限设置...")
                val connPort = discoverConnectionPortOnce(appCtx, 12000L)
                if (connPort == null) {
                    onResult(false, "未发现无线调试端口：请先在开发者选项中打开「无线调试」开关，或走下方重新配对码流程。")
                    return@launch
                }
                val pkg = appCtx.packageName
                val cmd = "am force-stop com.vivo.safecenter 2>/dev/null; " +
                    "pm grant $pkg android.permission.WRITE_SECURE_SETTINGS; " +
                    "appops set $pkg ACCESS_RESTRICTED_SETTINGS allow; " +
                    "appops set $pkg android:access_restricted_settings allow"
                var outText = ""
                Wadb.connect(connPort, identityName = IDENTITY_NAME).use { session ->
                    val res = session.shell(cmd)
                    outText = "${res.stdout} ${res.stderr}".trim()
                    cm.appendLog("INFO", "直连解除受限退出码=${res.exitCode} 输出=$outText")
                }
                delay(300)
                ensureAccessibilityEnabled(appCtx, forceToggle = true)
                onResult(true, "已通过无线调试重置手机管家拦截、解除受限设置并重拉无障碍！现在可关闭无线调试并点「测上班」验证。")
            } catch (e: Exception) {
                val err = e.message ?: e.javaClass.simpleName
                cm.appendLog("ERROR", "直连解除受限失败: $err")
                onResult(false, "直连失败（可能配对记录已失效）：$err，请使用「重新配对授权」。")
            }
        }
    }

    fun isAccessibilityEnabledInSettings(context: Context): Boolean {
        return try {
            val resolver = context.contentResolver
            val enabled = Settings.Secure.getInt(resolver, Settings.Secure.ACCESSIBILITY_ENABLED, 0) == 1
            if (!enabled) return false
            val current = Settings.Secure.getString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
            val serviceId = "${context.packageName}/${ClockInAccessibilityService::class.java.name}"
            current.split(":").any { it.equals(serviceId, ignoreCase = true) }
        } catch (_: Exception) {
            false
        }
    }

    /**
     * 打卡前静默自愈：当检测到无障碍被手机管家(com.vivo.safecenter)秒清时，
     * 利用 WRITE_SECURE_SETTINGS 临时开启无线调试 -> 静默执行 am force-stop com.vivo.safecenter + 放行受限设置
     * -> 立即还原关闭无线调试 -> 重拉无障碍。
     * 仅在已连 Wi-Fi 且已完成过应用内无线调试配对时生效；失败则快速返回 false 交由兜底强提醒。
     */
    suspend fun autoHealViaWirelessAdb(context: Context): Boolean {
        val appCtx = context.applicationContext
        val cm = ConfigManager(appCtx)
        if (!hasWriteSecureSettings(appCtx) || !isWirelessAdbSupported()) return false

        val resolver = appCtx.contentResolver
        val wasWifiAdbOn = try {
            Settings.Global.getInt(resolver, "adb_wifi_enabled", 0)
        } catch (_: Exception) {
            0
        }
        var toggledWifiAdb = false

        return try {
            if (wasWifiAdbOn == 0) {
                try {
                    Settings.Global.putInt(resolver, "adb_wifi_enabled", 1)
                    toggledWifiAdb = true
                    cm.appendLog("INFO", "自愈流程：已临时开启无线调试，正在发现本机调试端口...")
                    delay(1200)
                } catch (e: Exception) {
                    cm.appendLog("WARN", "自愈流程：无法自动开启无线调试 (${e.message})")
                }
            }
            val connPort = discoverConnectionPortOnce(appCtx, 5500L)
            if (connPort == null) {
                cm.appendLog("WARN", "自愈流程：未发现本机无线调试端口（可能未连 Wi-Fi 或尚未完成应用内配对）")
                return false
            }
            val pkg = appCtx.packageName
            val cmd = "am force-stop com.vivo.safecenter 2>/dev/null; " +
                "pm grant $pkg android.permission.WRITE_SECURE_SETTINGS; " +
                "appops set $pkg ACCESS_RESTRICTED_SETTINGS allow; " +
                "appops set $pkg android:access_restricted_settings allow"
            Wadb.connect(connPort, identityName = IDENTITY_NAME).use { session ->
                val res = session.shell(cmd)
                val outText = "${res.stdout} ${res.stderr}".trim()
                cm.appendLog("INFO", "打卡前静默自愈已执行退出码=${res.exitCode} 输出=$outText")
            }
            delay(300)
            ensureAccessibilityEnabled(appCtx, forceToggle = true)
            true
        } catch (e: Exception) {
            cm.appendLog("WARN", "打卡前静默自愈失败: ${e.message ?: e.javaClass.simpleName}")
            false
        } finally {
            if (toggledWifiAdb) {
                try {
                    Settings.Global.putInt(resolver, "adb_wifi_enabled", 0)
                    cm.appendLog("INFO", "自愈流程：已自动还原关闭无线调试开关")
                } catch (_: Exception) {}
            }
        }
    }

    fun pairAndGrantAsync(
        context: Context,
        pairingPort: Int,
        pairingCode: String,
        onResult: (Boolean, String) -> Unit
    ) {
        CoroutineScope(Dispatchers.IO).launch {
            val (ok, msg) = pairAndGrantPermanentPermission(context.applicationContext, pairingPort, pairingCode)
            onResult(ok, msg)
        }
    }
}
