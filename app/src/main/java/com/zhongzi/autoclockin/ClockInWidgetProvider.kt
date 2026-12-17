package com.zhongzi.autoclockin

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.view.View
import android.widget.RemoteViews

class ClockInWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        for (id in appWidgetIds) {
            updateSingleWidget(context, appWidgetManager, id)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_TOGGLE_GUARD) {
            val cm = ConfigManager(context)
            val cfg = cm.getConfig()
            val nextEnabled = !cfg.enabled
            cm.saveConfig(cfg.copy(enabled = nextEnabled))
            AlarmScheduler.scheduleAll(context)
            if (nextEnabled) {
                KeepAliveService.start(context)
            }
            cm.appendLog("INFO", if (nextEnabled) "通过桌面小组件开启自动打卡守护" else "通过桌面小组件暂停自动打卡守护")
            updateAllWidgets(context)
        }
    }

    companion object {
        const val ACTION_TOGGLE_GUARD = "com.zhongzi.autoclockin.ACTION_TOGGLE_GUARD"

        fun updateAllWidgets(context: Context) {
            try {
                val appCtx = context.applicationContext
                val mgr = AppWidgetManager.getInstance(appCtx)
                val ids = mgr.getAppWidgetIds(ComponentName(appCtx, ClockInWidgetProvider::class.java))
                if (ids.isEmpty()) return
                for (id in ids) {
                    updateSingleWidget(appCtx, mgr, id)
                }
            } catch (_: Exception) {}
        }

        private fun updateSingleWidget(context: Context, mgr: AppWidgetManager, widgetId: Int) {
            val cm = ConfigManager(context)
            val cfg = AlarmScheduler.ensureTodayTargets(cm)
            val today = ConfigManager.todayStr()

            val mStatus = if (cfg.lastMorningRecordDate == today) {
                cfg.lastMorningStatus
            } else if (cfg.lastMorningSuccessDate == today) {
                "SUCCESS"
            } else {
                ""
            }
            val eStatus = if (cfg.lastEveningRecordDate == today) {
                cfg.lastEveningStatus
            } else if (cfg.lastEveningSuccessDate == today) {
                "SUCCESS"
            } else {
                ""
            }

            val mActual = if (cfg.lastMorningRecordDate == today) cfg.lastMorningActualTime else ""
            val eActual = if (cfg.lastEveningRecordDate == today) cfg.lastEveningActualTime else ""
            val mSource = if (cfg.lastMorningRecordDate == today) cfg.lastMorningSource else ""
            val eSource = if (cfg.lastEveningRecordDate == today) cfg.lastEveningSource else ""
            val hasFailure = (mStatus == "FAILED" || eStatus == "FAILED")

            val views = RemoteViews(context.packageName, R.layout.widget_clockin)

            if (hasFailure) {
                views.setImageViewResource(R.id.ivWidgetBg, R.drawable.bg_widget_art_warning)
                views.setImageViewResource(R.id.ivWidgetMascot, R.drawable.ic_widget_mascot_alert)
                views.setTextColor(R.id.tvWidgetTitle, Color.parseColor("#991B1B"))
                views.setViewVisibility(R.id.tvWidgetAlertBadge, View.VISIBLE)
            } else {
                views.setImageViewResource(R.id.ivWidgetBg, R.drawable.bg_widget_art_normal)
                views.setImageViewResource(R.id.ivWidgetMascot, R.drawable.ic_widget_mascot_happy)
                views.setTextColor(R.id.tvWidgetTitle, Color.parseColor("#0F172A"))
                views.setViewVisibility(R.id.tvWidgetAlertBadge, View.GONE)
            }

            if (cfg.enabled) {
                views.setInt(R.id.btnWidgetGuardToggle, "setBackgroundResource", R.drawable.bg_widget_toggle_on)
                views.setTextViewText(R.id.tvWidgetGuardLabel, "守护开")
            } else {
                views.setInt(R.id.btnWidgetGuardToggle, "setBackgroundResource", R.drawable.bg_widget_toggle_off)
                views.setTextViewText(R.id.tvWidgetGuardLabel, "守护关")
            }

            val isLocationMode = cfg.clockInMode == "location"
            val mPlanLabel = if (isLocationMode) {
                val (ms, me) = LocationFenceHelper.calcLocationWindow("morning", cfg.morningTime)
                "围栏 $ms-$me"
            } else {
                "计划 ${cfg.todayMorningTargetTime.ifBlank { cfg.morningTime }}"
            }
            val ePlanLabel = if (isLocationMode) {
                val (es, ee) = LocationFenceHelper.calcLocationWindow("evening", cfg.eveningTime)
                "围栏 $es-$ee"
            } else {
                "计划 ${cfg.todayEveningTargetTime.ifBlank { cfg.eveningTime }}"
            }

            views.setTextViewText(R.id.tvMorningPlanned, mPlanLabel)
            bindSubCard(
                views = views,
                boxId = R.id.boxMorning,
                iconId = R.id.ivMorningStatus,
                titleId = R.id.tvMorningTitle,
                tagId = R.id.tvMorningSourceTag,
                actualId = R.id.tvMorningActual,
                status = mStatus,
                actualTime = mActual,
                source = mSource,
                guardEnabled = cfg.enabled
            )

            views.setTextViewText(R.id.tvEveningPlanned, ePlanLabel)
            bindSubCard(
                views = views,
                boxId = R.id.boxEvening,
                iconId = R.id.ivEveningStatus,
                titleId = R.id.tvEveningTitle,
                tagId = R.id.tvEveningSourceTag,
                actualId = R.id.tvEveningActual,
                status = eStatus,
                actualTime = eActual,
                source = eSource,
                guardEnabled = cfg.enabled
            )

            val openAppIntent = Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            val openAppPi = PendingIntent.getActivity(
                context,
                widgetId,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widgetRoot, openAppPi)

            val toggleIntent = Intent(context, ClockInWidgetProvider::class.java).apply {
                action = ACTION_TOGGLE_GUARD
            }
            val togglePi = PendingIntent.getBroadcast(
                context,
                7701,
                toggleIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.btnWidgetGuardToggle, togglePi)

            mgr.updateAppWidget(widgetId, views)
        }

        private fun bindSubCard(
            views: RemoteViews,
            boxId: Int,
            iconId: Int,
            titleId: Int,
            tagId: Int,
            actualId: Int,
            status: String,
            actualTime: String,
            source: String,
            guardEnabled: Boolean
        ) {
            when (status) {
                "SUCCESS" -> {
                    views.setInt(boxId, "setBackgroundResource", R.drawable.bg_widget_sub_success)
                    views.setImageViewResource(iconId, R.drawable.ic_widget_status_success)
                    views.setTextColor(titleId, Color.parseColor("#166534"))
                    views.setTextViewText(actualId, actualTime.ifBlank { "已打卡" })
                    views.setTextColor(actualId, Color.parseColor("#15803D"))
                    when (source) {
                        "AUTO" -> {
                            views.setViewVisibility(tagId, View.VISIBLE)
                            views.setTextViewText(tagId, "自动")
                            views.setInt(tagId, "setBackgroundResource", R.drawable.bg_widget_tag_auto)
                        }
                        "MANUAL" -> {
                            views.setViewVisibility(tagId, View.VISIBLE)
                            views.setTextViewText(tagId, "手动")
                            views.setInt(tagId, "setBackgroundResource", R.drawable.bg_widget_tag_manual)
                        }
                        else -> {
                            views.setViewVisibility(tagId, View.GONE)
                        }
                    }
                }
                "FAILED" -> {
                    views.setInt(boxId, "setBackgroundResource", R.drawable.bg_widget_sub_failed)
                    views.setImageViewResource(iconId, R.drawable.ic_widget_status_failed)
                    views.setTextColor(titleId, Color.parseColor("#991B1B"))
                    views.setTextViewText(actualId, "打卡失败")
                    views.setTextColor(actualId, Color.parseColor("#DC2626"))
                    views.setViewVisibility(tagId, View.GONE)
                }
                else -> {
                    views.setInt(boxId, "setBackgroundResource", R.drawable.bg_widget_sub_pending)
                    views.setImageViewResource(iconId, R.drawable.ic_widget_status_pending)
                    views.setTextColor(titleId, Color.parseColor("#1E293B"))
                    views.setTextViewText(actualId, if (guardEnabled) "待打卡" else "已暂停")
                    views.setTextColor(actualId, Color.parseColor(if (guardEnabled) "#334155" else "#94A3B8"))
                    views.setViewVisibility(tagId, View.GONE)
                }
            }
        }
    }
}
