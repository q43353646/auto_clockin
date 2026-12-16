package com.zhongzi.autoclockin

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.WindowManager
import androidx.core.app.NotificationCompat

/**
 * 1 像素透明亮屏闪现页：绕过 Android 14/15 与 OriginOS 5 对后台 WakeLock 亮屏的静默拦截，
 * 利用官方 turnScreenOn + showWhenLocked + FullScreenIntent 通道可靠点亮熄屏设备，随后立刻自关闭。
 */
class WakeScreenActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        @Suppress("DEPRECATION")
        window.addFlags(
            WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        )
        window.setLayout(1, 1)

        // 额外叠加短时 WakeLock 作为双保险
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            @Suppress("DEPRECATION")
            val wl = pm.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                "ZhongziAutoClockIn:WakeActivity"
            )
            wl.acquire(1500L)
        } catch (_: Exception) {}

        Handler(Looper.getMainLooper()).postDelayed({
            if (!isFinishing) {
                finish()
                @Suppress("DEPRECATION")
                overridePendingTransition(0, 0)
            }
        }, 420L)
    }

    companion object {
        private const val CH_WAKE = "zhongzi_screen_wake"
        private const val NOTIF_WAKE_ID = 8099

        fun wake(context: Context) {
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, WakeScreenActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_NO_ANIMATION or
                        Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                )
            }

            // 1) 通过高优先级 FullScreenIntent 通知唤醒（锁屏熄屏时系统级亮屏通道）
            try {
                val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    val ch = NotificationChannel(CH_WAKE, "熄屏自动亮屏通道", NotificationManager.IMPORTANCE_HIGH).apply {
                        setSound(null, null)
                        enableVibration(false)
                        setShowBadge(false)
                    }
                    nm.createNotificationChannel(ch)
                }
                val pi = PendingIntent.getActivity(
                    appCtx,
                    NOTIF_WAKE_ID,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val notif = NotificationCompat.Builder(appCtx, CH_WAKE)
                    .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                    .setContentTitle("正在唤醒屏幕准备打卡")
                    .setPriority(NotificationCompat.PRIORITY_MAX)
                    .setCategory(NotificationCompat.CATEGORY_ALARM)
                    .setSilent(true)
                    .setFullScreenIntent(pi, true)
                    .setAutoCancel(true)
                    .build()
                nm.notify(NOTIF_WAKE_ID, notif)
                Handler(Looper.getMainLooper()).postDelayed({
                    try { nm.cancel(NOTIF_WAKE_ID) } catch (_: Exception) {}
                }, 900L)
            } catch (_: Exception) {}

            // 2) 同时直接拉起透明亮屏页（已开悬浮窗/后台弹出界面权限时毫秒级响应）
            try {
                appCtx.startActivity(intent)
            } catch (_: Exception) {}
        }
    }
}
