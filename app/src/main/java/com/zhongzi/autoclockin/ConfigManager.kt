package com.zhongzi.autoclockin

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class AppConfig(
    val enabled: Boolean = true,
    val clockInMode: String = "time", // "time" = 指定时间打卡, "location" = 指定地点打卡
    val morningTime: String = "08:55",
    val eveningTime: String = "18:00",
    val jitterMinutes: Int = 0,
    val targetLat: Double = Double.NaN, // GCJ-02 纬度
    val targetLng: Double = Double.NaN, // GCJ-02 经度
    val targetRadiusMeters: Int = 200,
    val targetLocationName: String = "公司打卡点",
    val pinCode: String = "",
    val miniProgramName: String = "中资安全助手",
    val miniProgramShortName: String = "中资安",
    val autoLockAfter: Boolean = true,
    val useActiveCountdown: Boolean = true,
    val enablePocketTouchShield: Boolean = true,
    val unlockRetryCount: Int = 1,
    val clockInRetryCount: Int = 1,
    val swipeIntervalSec: Float = 0.7f,
    val homeWaitMs: Int = 450,
    val swipeDurationMs: Int = 300,
    val pinDigitGapMs: Int = 75,
    val openAppWaitSec: Float = 15.0f,
    val postClickWaitSec: Float = 1.6f,
    val fallbackClickXRatio: Float = 0.50f,
    val fallbackClickYRatio: Float = 0.53f,
    val lastMorningSuccessDate: String = "",
    val lastEveningSuccessDate: String = "",
    val todayTargetDate: String = "",
    val todayMorningTargetTime: String = "",
    val todayEveningTargetTime: String = "",
    val lastMorningStatus: String = "",
    val lastMorningActualTime: String = "",
    val lastMorningRecordDate: String = "",
    val lastEveningStatus: String = "",
    val lastEveningActualTime: String = "",
    val lastEveningRecordDate: String = "",
    val lastMorningSource: String = "",
    val lastEveningSource: String = ""
) {
    fun hasTargetLocation(): Boolean {
        return !targetLat.isNaN() && !targetLng.isNaN() &&
            targetLat in -90.0..90.0 && targetLng in -180.0..180.0 &&
            !(targetLat == 0.0 && targetLng == 0.0)
    }
}

class ConfigManager(private val context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("zhongzi_clockin_prefs", Context.MODE_PRIVATE)

    private val securePrefs: SharedPreferences by lazy {
        try {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                context,
                "zhongzi_clockin_secure",
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (_: Exception) {
            prefs
        }
    }

    fun getConfig(): AppConfig {
        val rawLat = prefs.getString("targetLat", "") ?: ""
        val rawLng = prefs.getString("targetLng", "") ?: ""
        val parsedLat = rawLat.toDoubleOrNull() ?: Double.NaN
        val parsedLng = rawLng.toDoubleOrNull() ?: Double.NaN
        val rawMode = prefs.getString("clockInMode", "time") ?: "time"
        val safeMode = if (rawMode == "location") "location" else "time"

        return AppConfig(
            enabled = prefs.getBoolean("enabled", true),
            clockInMode = safeMode,
            morningTime = prefs.getString("morningTime", "08:55") ?: "08:55",
            eveningTime = prefs.getString("eveningTime", "18:00") ?: "18:00",
            jitterMinutes = prefs.getInt("jitterMinutes", 0).coerceIn(0, 60),
            targetLat = parsedLat,
            targetLng = parsedLng,
            targetRadiusMeters = prefs.getInt("targetRadiusMeters", 200).coerceIn(50, 5000),
            targetLocationName = prefs.getString("targetLocationName", "公司打卡点") ?: "公司打卡点",
            pinCode = securePrefs.getString("pinCode", "") ?: "",
            miniProgramName = prefs.getString("miniProgramName", "中资安全助手") ?: "中资安全助手",
            miniProgramShortName = prefs.getString("miniProgramShortName", "中资安") ?: "中资安",
            autoLockAfter = prefs.getBoolean("autoLockAfter", true),
            useActiveCountdown = prefs.getBoolean("useActiveCountdown", true),
            enablePocketTouchShield = prefs.getBoolean("enablePocketTouchShield", true),
            unlockRetryCount = prefs.getInt("unlockRetryCount", 1).coerceIn(0, 2),
            clockInRetryCount = prefs.getInt("clockInRetryCount", 1).coerceIn(0, 5),
            swipeIntervalSec = prefs.getFloat("swipeIntervalSec", 0.7f),
            homeWaitMs = prefs.getInt("homeWaitMs", 450).coerceIn(200, 2000),
            swipeDurationMs = prefs.getInt("swipeDurationMs", 300).coerceIn(150, 1000),
            pinDigitGapMs = prefs.getInt("pinDigitGapMs", 75).coerceIn(40, 500),
            openAppWaitSec = prefs.getFloat("openAppWaitSec", 15.0f),
            postClickWaitSec = prefs.getFloat("postClickWaitSec", 1.6f),
            fallbackClickXRatio = prefs.getFloat("fallbackClickXRatio", 0.50f),
            fallbackClickYRatio = prefs.getFloat("fallbackClickYRatio", 0.53f),
            lastMorningSuccessDate = prefs.getString("lastMorningSuccessDate", "") ?: "",
            lastEveningSuccessDate = prefs.getString("lastEveningSuccessDate", "") ?: "",
            todayTargetDate = prefs.getString("todayTargetDate", "") ?: "",
            todayMorningTargetTime = prefs.getString("todayMorningTargetTime", "") ?: "",
            todayEveningTargetTime = prefs.getString("todayEveningTargetTime", "") ?: "",
            lastMorningStatus = prefs.getString("lastMorningStatus", "") ?: "",
            lastMorningActualTime = prefs.getString("lastMorningActualTime", "") ?: "",
            lastMorningRecordDate = prefs.getString("lastMorningRecordDate", "") ?: "",
            lastEveningStatus = prefs.getString("lastEveningStatus", "") ?: "",
            lastEveningActualTime = prefs.getString("lastEveningActualTime", "") ?: "",
            lastEveningRecordDate = prefs.getString("lastEveningRecordDate", "") ?: "",
            lastMorningSource = prefs.getString("lastMorningSource", "") ?: "",
            lastEveningSource = prefs.getString("lastEveningSource", "") ?: ""
        )
    }

    fun saveConfig(cfg: AppConfig) {
        val latStr = if (!cfg.targetLat.isNaN()) String.format(Locale.US, "%.6f", cfg.targetLat) else ""
        val lngStr = if (!cfg.targetLng.isNaN()) String.format(Locale.US, "%.6f", cfg.targetLng) else ""
        prefs.edit()
            .putBoolean("enabled", cfg.enabled)
            .putString("clockInMode", if (cfg.clockInMode == "location") "location" else "time")
            .putString("morningTime", cfg.morningTime)
            .putString("eveningTime", cfg.eveningTime)
            .putInt("jitterMinutes", cfg.jitterMinutes.coerceIn(0, 60))
            .putString("targetLat", latStr)
            .putString("targetLng", lngStr)
            .putInt("targetRadiusMeters", cfg.targetRadiusMeters.coerceIn(50, 5000))
            .putString("targetLocationName", cfg.targetLocationName.ifBlank { "公司打卡点" })
            .putString("miniProgramName", cfg.miniProgramName)
            .putString("miniProgramShortName", cfg.miniProgramShortName)
            .putBoolean("autoLockAfter", cfg.autoLockAfter)
            .putBoolean("useActiveCountdown", cfg.useActiveCountdown)
            .putBoolean("enablePocketTouchShield", cfg.enablePocketTouchShield)
            .putInt("unlockRetryCount", cfg.unlockRetryCount.coerceIn(0, 2))
            .putInt("clockInRetryCount", cfg.clockInRetryCount.coerceIn(0, 5))
            .putFloat("swipeIntervalSec", cfg.swipeIntervalSec)
            .putInt("homeWaitMs", cfg.homeWaitMs.coerceIn(200, 2000))
            .putInt("swipeDurationMs", cfg.swipeDurationMs.coerceIn(150, 1000))
            .putInt("pinDigitGapMs", cfg.pinDigitGapMs.coerceIn(40, 500))
            .putFloat("openAppWaitSec", cfg.openAppWaitSec)
            .putFloat("postClickWaitSec", cfg.postClickWaitSec)
            .putFloat("fallbackClickXRatio", cfg.fallbackClickXRatio)
            .putFloat("fallbackClickYRatio", cfg.fallbackClickYRatio)
            .putString("lastMorningSuccessDate", cfg.lastMorningSuccessDate)
            .putString("lastEveningSuccessDate", cfg.lastEveningSuccessDate)
            .putString("todayTargetDate", cfg.todayTargetDate)
            .putString("todayMorningTargetTime", cfg.todayMorningTargetTime)
            .putString("todayEveningTargetTime", cfg.todayEveningTargetTime)
            .putString("lastMorningStatus", cfg.lastMorningStatus)
            .putString("lastMorningActualTime", cfg.lastMorningActualTime)
            .putString("lastMorningRecordDate", cfg.lastMorningRecordDate)
            .putString("lastEveningStatus", cfg.lastEveningStatus)
            .putString("lastEveningActualTime", cfg.lastEveningActualTime)
            .putString("lastEveningRecordDate", cfg.lastEveningRecordDate)
            .putString("lastMorningSource", cfg.lastMorningSource)
            .putString("lastEveningSource", cfg.lastEveningSource)
            .apply()
        securePrefs.edit().putString("pinCode", cfg.pinCode).apply()
    }

    fun getCachedHoliday(dateStr: String): Boolean? {
        val raw = prefs.getString("holiday_cache", "{}") ?: "{}"
        return try {
            val obj = JSONObject(raw)
            if (obj.has(dateStr)) obj.getBoolean(dateStr) else null
        } catch (_: Exception) {
            null
        }
    }

    fun putCachedHoliday(dateStr: String, isWorkday: Boolean) {
        try {
            val raw = prefs.getString("holiday_cache", "{}") ?: "{}"
            val obj = JSONObject(raw)
            obj.put(dateStr, isWorkday)
            prefs.edit().putString("holiday_cache", obj.toString()).apply()
        } catch (_: Exception) {}
    }

    fun appendLog(level: String, message: String) {
        try {
            val raw = prefs.getString("logs", "[]") ?: "[]"
            val arr = JSONArray(raw)
            val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(Date())
            arr.put("[$ts] [$level] $message")
            val trimmed = JSONArray()
            val start = maxOf(0, arr.length() - 120)
            for (i in start until arr.length()) {
                trimmed.put(arr.getString(i))
            }
            prefs.edit().putString("logs", trimmed.toString()).apply()
        } catch (_: Exception) {}
    }

    fun getLogsText(): String {
        return try {
            val raw = prefs.getString("logs", "[]") ?: "[]"
            val arr = JSONArray(raw)
            val sb = StringBuilder()
            for (i in arr.length() - 1 downTo 0) {
                sb.append(arr.getString(i)).append('\n')
            }
            if (sb.isEmpty()) "暂无执行日志" else sb.toString().trim()
        } catch (_: Exception) {
            "暂无执行日志"
        }
    }

    fun clearLogs() {
        prefs.edit().putString("logs", "[]").apply()
    }

    companion object {
        fun todayStr(): String = SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(Date())
        fun nowTimeStr(): String = SimpleDateFormat("HH:mm:ss", Locale.CHINA).format(Date())
    }
}
