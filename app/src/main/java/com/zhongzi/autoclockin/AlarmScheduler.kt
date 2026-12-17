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
        val m = parts.getOrNull(1)?.toIntOrNull() ?: 55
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
            if (updated.clockInMode == "location") {
                val (ms, me) = LocationFenceHelper.calcLocationWindow("morning", updated.morningTime)
                val (es, ee) = LocationFenceHelper.calcLocationWindow("evening", updated.eveningTime)
                cm.appendLog("INFO", "生成今日围栏窗口 -> 上班 $ms-$me | 下班 $es-$ee")
            } else {
                cm.appendLog("INFO", "生成今日计划 -> 上班 $mTarget | 下班 $eTarget")
            }
            return updated
        }
        return cfg
    }

    fun cancelAll(context: Context) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        cancelOne(context, am, AlarmReceiver.ACTION_CLOCK_IN, "morning", 2001)
        cancelOne(context, am, AlarmReceiver.ACTION_CLOCK_IN, "evening", 2002)
        cancelOne(context, am, AlarmReceiver.ACTION_LOCATION_WATCH, "morning", 2011)
        cancelOne(context, am, AlarmReceiver.ACTION_LOCATION_WATCH, "evening", 2012)
        LocationWatchService.stop(context)
    }

    private fun cancelOne(context: Context, am: AlarmManager, action: String, mode: String, reqCode: Int) {
        val intent = Intent(context, AlarmReceiver::class.java).apply {
            this.action = action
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

    fun scheduleAll(context: Context, autoStartActiveWatch: Boolean = true) {
        val cm = ConfigManager(context)
        val cfg = ensureTodayTargets(cm)
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        if (!cfg.enabled) {
            cancelAll(context)
            return
        }

        if (cfg.clockInMode == "location") {
            // 取消时间模式闹钟，注册地点围栏窗口拉起闹钟
            cancelOne(context, am, AlarmReceiver.ACTION_CLOCK_IN, "morning", 2001)
            cancelOne(context, am, AlarmReceiver.ACTION_CLOCK_IN, "evening", 2002)

            val (mStart, _) = LocationFenceHelper.calcLocationWindow("morning", cfg.morningTime)
            val (eStart, _) = LocationFenceHelper.calcLocationWindow("evening", cfg.eveningTime)
            scheduleOne(context, cm, AlarmReceiver.ACTION_LOCATION_WATCH, "morning", mStart, 2011)
            scheduleOne(context, cm, AlarmReceiver.ACTION_LOCATION_WATCH, "evening", eStart, 2012)

            // 若当前已处于某一有效 1 小时监听窗内且今日该侧未打卡，立即启动围栏监听
            val today = ConfigManager.todayStr()
            if (autoStartActiveWatch && cfg.hasTargetLocation()) {
                when {
                    LocationFenceHelper.isNowInWindow("morning", cfg.morningTime) && cfg.lastMorningSuccessDate != today -> {
                        LocationWatchService.start(context, "morning")
                    }
                    LocationFenceHelper.isNowInWindow("evening", cfg.eveningTime) && cfg.lastEveningSuccessDate != today -> {
                        LocationWatchService.start(context, "evening")
                    }
                }
            }
        } else {
            // 指定时间打卡模式：取消地点围栏监听与闹钟，注册定时打卡闹钟
            cancelOne(context, am, AlarmReceiver.ACTION_LOCATION_WATCH, "morning", 2011)
            cancelOne(context, am, AlarmReceiver.ACTION_LOCATION_WATCH, "evening", 2012)
            LocationWatchService.stop(context)

            scheduleOne(context, cm, AlarmReceiver.ACTION_CLOCK_IN, "morning", cfg.todayMorningTargetTime, 2001)
            scheduleOne(context, cm, AlarmReceiver.ACTION_CLOCK_IN, "evening", cfg.todayEveningTargetTime, 2002)
        }
    }

    private fun scheduleOne(
        context: Context,
        cm: ConfigManager,
        action: String,
        mode: String,
        hhmm: String,
        reqCode: Int
    ) {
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
            this.action = action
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
