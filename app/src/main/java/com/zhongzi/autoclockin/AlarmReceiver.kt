package com.zhongzi.autoclockin

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            KeepAliveService.start(context)
            AlarmScheduler.scheduleAll(context)
            return
        }
        if (intent.action == ACTION_CLOCK_IN) {
            val mode = intent.getStringExtra("mode") ?: "morning"
            KeepAliveService.start(context)
            AlarmScheduler.scheduleAll(context)
            ClockInExecutor.runAsync(context.applicationContext, mode, isManualTest = false)
        }
    }

    companion object {
        const val ACTION_CLOCK_IN = "com.zhongzi.autoclockin.ACTION_CLOCK_IN"
    }
}
