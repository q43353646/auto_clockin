package com.zhongzi.autoclockin

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 指定地点打卡模式下的 1 小时窗口位置监听前台服务：
 * - 上班监听窗：[上班基准 - 1h, 上班基准]
 * - 下班监听窗：[下班基准, 下班基准 + 1h]
 * 窗口内每 15 秒检测一次当前位置；首次命中打卡范围立即停止定位并拉起自动打卡；窗口结束自动停止释放电量。
 */
class LocationWatchService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var watchJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopWatchingAndSelf()
            return START_NOT_STICKY
        }

        val mode = intent?.getStringExtra(EXTRA_MODE) ?: "morning"
        val label = if (mode == "morning") "上班" else "下班"
        val cm = ConfigManager(this)
        val cfg = cm.getConfig()
        val baseTime = if (mode == "morning") cfg.morningTime else cfg.eveningTime
        val (winStart, winEnd) = LocationFenceHelper.calcLocationWindow(mode, baseTime)

        startForegroundSafely(buildNotification("围栏监听中：${label}打卡", "监听窗口 $winStart-$winEnd · 到达 ${cfg.targetRadiusMeters}m 内自动打卡"))

        val prevJob = watchJob
        var myJob: Job? = null
        myJob = scope.launch {
            prevJob?.cancel()
            try {
                if (!cfg.enabled || cfg.clockInMode != "location") {
                    stopWatchingAndSelf()
                    return@launch
                }
                if (!cfg.hasTargetLocation()) {
                    cm.appendLog("WARN", "指定地点打卡监听未启动：尚未设置公司打卡地点")
                    stopWatchingAndSelf()
                    return@launch
                }
                val today = ConfigManager.todayStr()
                val alreadyDone = if (mode == "morning") {
                    cfg.lastMorningSuccessDate == today
                } else {
                    cfg.lastEveningSuccessDate == today
                }
                if (alreadyDone) {
                    cm.appendLog("INFO", "今日${label}已打卡，跳过本次围栏监听")
                    stopWatchingAndSelf()
                    return@launch
                }
                val isWorkday = HolidayChecker.isWorkday(cm, today)
                if (!isWorkday) {
                    cm.appendLog("INFO", "今日 ($today) 为休息日/节假日，跳过${label}围栏监听")
                    stopWatchingAndSelf()
                    return@launch
                }

                val deadlineMs = LocationFenceHelper.windowEndMillisToday(mode, baseTime)
                cm.appendLog("INFO", "启动${label}围栏监听（窗口 $winStart-$winEnd，半径 ${cfg.targetRadiusMeters}m）")

                var round = 0
                while (isActive && System.currentTimeMillis() <= deadlineMs) {
                    val latest = cm.getConfig()
                    if (!latest.enabled || latest.clockInMode != "location") {
                        cm.appendLog("INFO", "守护已关闭或已切换模式，结束${label}围栏监听")
                        break
                    }
                    val doneNow = if (mode == "morning") {
                        latest.lastMorningSuccessDate == today
                    } else {
                        latest.lastEveningSuccessDate == today
                    }
                    if (doneNow) {
                        cm.appendLog("INFO", "今日${label}已完成，结束围栏监听")
                        break
                    }

                    round++
                    val res = LocationFenceHelper.checkInFence(applicationContext, latest, timeoutMs = 6000L)
                    if (res.passed && !res.skipped) {
                        cm.appendLog("INFO", "围栏命中！${res.message}，立即触发${label}自动打卡")
                        ClockInExecutor.runAsync(applicationContext, mode, isManualTest = false)
                        break
                    } else if (round == 1 || round % 4 == 0) {
                        cm.appendLog("INFO", "围栏轮询第${round}次：${res.message}")
                    }

                    delay(15_000L)
                }

                if (System.currentTimeMillis() > deadlineMs) {
                    cm.appendLog("INFO", "${label}围栏监听窗口 ($winStart-$winEnd) 已结束，自动停止定位以节省电量")
                }
            } finally {
                if (watchJob === myJob) {
                    stopWatchingAndSelf()
                }
            }
        }
        watchJob = myJob

        return START_NOT_STICKY
    }

    private fun startForegroundSafely(notification: Notification) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            } else {
                startForeground(NOTIF_ID, notification)
            }
        } catch (_: Exception) {
            try {
                startForeground(NOTIF_ID, notification)
            } catch (_: Exception) {}
        }
    }

    private fun buildNotification(title: String, text: String): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL_ID, "位置围栏监听", NotificationManager.IMPORTANCE_LOW)
            nm.createNotificationChannel(ch)
        }
        val pi = PendingIntent.getActivity(
            this,
            5101,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(pi)
            .build()
    }

    private fun stopWatchingAndSelf() {
        watchJob?.cancel()
        watchJob = null
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Exception) {}
        stopSelf()
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
    }

    companion object {
        private const val CHANNEL_ID = "clockin_location_watch"
        private const val NOTIF_ID = 1004
        const val ACTION_STOP = "com.zhongzi.autoclockin.ACTION_STOP_LOCATION_WATCH"
        const val EXTRA_MODE = "mode"

        fun start(context: Context, mode: String) {
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, LocationWatchService::class.java).apply {
                putExtra(EXTRA_MODE, mode)
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    appCtx.startForegroundService(intent)
                } else {
                    appCtx.startService(intent)
                }
            } catch (e: Exception) {
                val cm = ConfigManager(appCtx)
                val msg = "启动围栏定位服务被系统拦截（请确认位置权限已设为「始终允许」）: ${e.message}"
                cm.appendLog("ERROR", msg)
                try {
                    val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        nm.createNotificationChannel(
                            NotificationChannel(CHANNEL_ID, "位置围栏监听", NotificationManager.IMPORTANCE_HIGH)
                        )
                    }
                    val notif = NotificationCompat.Builder(appCtx, CHANNEL_ID)
                        .setSmallIcon(android.R.drawable.ic_dialog_alert)
                        .setContentTitle("围栏监听启动失败")
                        .setContentText("请进系统权限将位置改为「始终允许」")
                        .setAutoCancel(true)
                        .build()
                    nm.notify(NOTIF_ID + 1, notif)
                } catch (_: Exception) {}
            }
        }

        fun stop(context: Context) {
            try {
                context.stopService(Intent(context, LocationWatchService::class.java))
            } catch (_: Exception) {}
        }
    }
}
