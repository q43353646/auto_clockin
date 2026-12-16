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
    val morningTime: String = "08:45",
    val eveningTime: String = "18:05",
    val jitterMinutes: Int = 5,
    val wifiSsids: String = "",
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
)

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
        return AppConfig(
            enabled = prefs.getBoolean("enabled", true),
            morningTime = prefs.getString("morningTime", "08:45") ?: "08:45",
            eveningTime = prefs.getString("eveningTime", "18:05") ?: "18:05",
            jitterMinutes = prefs.getInt("jitterMinutes", 5),
            wifiSsids = prefs.getString("wifiSsids", "") ?: "",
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
        prefs.edit()
            .putBoolean("enabled", cfg.enabled)
            .putString("morningTime", cfg.morningTime)
            .putString("eveningTime", cfg.eveningTime)
            .putInt("jitterMinutes", cfg.jitterMinutes)
            .putString("wifiSsids", cfg.wifiSsids)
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
            val keys = obj.keys().asSequence().toList().sorted()
            if (keys.size > 14) {
                for (i in 0 until keys.size - 14) {
                    obj.remove(keys[i])
                }
            }
            prefs.edit().putString("holiday_cache", obj.toString()).apply()
        } catch (_: Exception) {}
    }

    fun appendLog(level: String, msg: String) {
        val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(Date())
        val line = "[$ts] [$level] $msg"
        val arr = try {
            JSONArray(prefs.getString("logs", "[]") ?: "[]")
        } catch (_: Exception) {
            JSONArray()
        }
        val next = JSONArray()
        next.put(line)
        for (i in 0 until minOf(arr.length(), 79)) {
            next.put(arr.getString(i))
        }
        prefs.edit().putString("logs", next.toString()).apply()
    }

    fun getLogsText(): String {
        return try {
            val arr = JSONArray(prefs.getString("logs", "[]") ?: "[]")
            if (arr.length() == 0) return "暂无日志"
            val sb = StringBuilder()
            for (i in 0 until arr.length()) {
                sb.append(arr.getString(i)).append("\n")
            }
            sb.toString().trim()
        } catch (_: Exception) {
            "暂无日志"
        }
    }

    fun clearLogs() {
        prefs.edit().putString("logs", "[]").apply()
    }

    companion object {
        fun todayStr(): String {
            return SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(Date())
        }

        fun nowTimeStr(): String {
            return SimpleDateFormat("HH:mm:ss", Locale.CHINA).format(Date())
        }
    }
}
