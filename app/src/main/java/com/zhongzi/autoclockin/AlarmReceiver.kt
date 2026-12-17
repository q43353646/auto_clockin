package com.zhongzi.autoclockin

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val appCtx = context.applicationContext
        val cm = ConfigManager(appCtx)
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED -> {
                cm.appendLog("INFO", "系统开机完成，重新注册守护服务与计划")
                KeepAliveService.start(appCtx)
                AlarmScheduler.scheduleAll(appCtx)
            }
            ACTION_CLOCK_IN -> {
                val mode = intent.getStringExtra("mode") ?: "morning"
                acquireShortWakeLock(appCtx, "clockin_alarm")
                cm.appendLog("INFO", "收到定时打卡闹钟广播 ($mode)，立即拉起执行器")
                KeepAliveService.start(appCtx)
                AlarmScheduler.scheduleAll(appCtx)
                ClockInExecutor.runAsync(appCtx, mode, isManualTest = false)
            }
            ACTION_LOCATION_WATCH -> {
                val mode = intent.getStringExtra("mode") ?: "morning"
                acquireShortWakeLock(appCtx, "location_watch_alarm")
                cm.appendLog("INFO", "收到围栏监听闹钟广播 ($mode)，正在启动位置监听服务")
                KeepAliveService.start(appCtx)
                AlarmScheduler.scheduleAll(appCtx, autoStartActiveWatch = false)
                LocationWatchService.start(appCtx, mode)
            }
        }
    }

    private fun acquireShortWakeLock(context: Context, tagSuffix: String) {
        try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            val wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ZhongziAutoClockIn:$tagSuffix")
            wl.setReferenceCounted(false)
            wl.acquire(20_000L)
        } catch (_: Exception) {}
    }

    companion object {
        const val ACTION_CLOCK_IN = "com.zhongzi.autoclockin.ACTION_CLOCK_IN"
        const val ACTION_LOCATION_WATCH = "com.zhongzi.autoclockin.ACTION_LOCATION_WATCH"
    }
}
