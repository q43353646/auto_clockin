package com.zhongzi.autoclockin

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import java.util.Calendar
import kotlin.random.Random

object AlarmScheduler {
    private fun calcJitterTime(baseHHMM: String, jitterMinutes: Int): String {
        val parts = baseHHMM.split(":")
        val h = parts.getOrNull(0)?.toIntOrNull() ?: 8
        val m = parts.getOrNull(1)?.toIntOrNull() ?: 45
        var total = h * 60 + m
        if (jitterMinutes > 0) {
            total += Random.nextInt(0, jitterMinutes + 1)
        }
        val fh = (total / 60) % 24
        val fm = total % 60
        return String.format("%02d:%02d", fh, fm)
    }

    fun ensureTodayTargets(cm: ConfigManager): AppConfig {
        val cfg = cm.getConfig()
        val today = ConfigManager.todayStr()
        if (cfg.todayTargetDate != today || cfg.todayMorningTargetTime.isEmpty() || cfg.todayEveningTargetTime.isEmpty()) {
            val mTarget = calcJitterTime(cfg.morningTime, cfg.jitterMinutes)
            val eTarget = calcJitterTime(cfg.eveningTime, cfg.jitterMinutes)
            val updated = cfg.copy(
                todayTargetDate = today,
                todayMorningTargetTime = mTarget,
                todayEveningTargetTime = eTarget
            )
            cm.saveConfig(updated)
            cm.appendLog("INFO", "生成今日计划 -> 上班 $mTarget | 下班 $eTarget")
            return updated
        }
        return cfg
    }

    fun cancelAll(context: Context) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        cancelOne(context, am, "morning", 2001)
        cancelOne(context, am, "evening", 2002)
    }

    private fun cancelOne(context: Context, am: AlarmManager, mode: String, reqCode: Int) {
        val intent = Intent(context, AlarmReceiver::class.java).apply {
            action = AlarmReceiver.ACTION_CLOCK_IN
            putExtra("mode", mode)
        }
        val pi = PendingIntent.getBroadcast(
            context,
            reqCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        am.cancel(pi)
    }

    fun scheduleAll(context: Context) {
        val cm = ConfigManager(context)
        val cfg = ensureTodayTargets(cm)
        if (!cfg.enabled) {
            cancelAll(context)
            return
        }

        scheduleOne(context, cm, "morning", cfg.todayMorningTargetTime, 2001)
        scheduleOne(context, cm, "evening", cfg.todayEveningTargetTime, 2002)
    }

    private fun scheduleOne(context: Context, cm: ConfigManager, mode: String, hhmm: String, reqCode: Int) {
        val parts = hhmm.split(":")
        val hour = parts.getOrNull(0)?.toIntOrNull() ?: return
        val minute = parts.getOrNull(1)?.toIntOrNull() ?: return

        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= System.currentTimeMillis()) {
                add(Calendar.DAY_OF_MONTH, 1)
            }
        }

        val intent = Intent(context, AlarmReceiver::class.java).apply {
            action = AlarmReceiver.ACTION_CLOCK_IN
            putExtra("mode", mode)
        }
        val pi = PendingIntent.getBroadcast(
            context,
            reqCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val showPi = PendingIntent.getActivity(
            context,
            reqCode + 100,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        try {
            am.setAlarmClock(AlarmManager.AlarmClockInfo(cal.timeInMillis, showPi), pi)
        } catch (e: SecurityException) {
            cm.appendLog("WARN", "注册精确闹钟受限，请在应用权限中开启“闹钟和提醒”: ${e.message}")
        }
    }
}
