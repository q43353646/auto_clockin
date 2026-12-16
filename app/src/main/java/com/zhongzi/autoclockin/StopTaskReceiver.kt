package com.zhongzi.autoclockin

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class StopTaskReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_STOP_CLOCKIN) {
            ClockInExecutor.stopRunningTask(context.applicationContext)
        }
    }

    companion object {
        const val ACTION_STOP_CLOCKIN = "com.zhongzi.autoclockin.ACTION_STOP_CLOCKIN"
    }
}
