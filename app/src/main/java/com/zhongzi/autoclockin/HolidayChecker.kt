package com.zhongzi.autoclockin

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar

object HolidayChecker {
    fun isWorkday(configManager: ConfigManager, dateStr: String = ConfigManager.todayStr()): Boolean {
        configManager.getCachedHoliday(dateStr)?.let { return it }

        var result: Boolean? = null
        try {
            val url = URL("https://timor.tech/api/holiday/info/$dateStr")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 5000
                setRequestProperty("User-Agent", "Mozilla/5.0")
            }
            if (conn.responseCode == 200) {
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val json = JSONObject(body)
                if (json.optInt("code", -1) == 0 && json.has("type")) {
                    val typeObj = json.getJSONObject("type")
                    val t = typeObj.optInt("type", -1)
                    if (t in 0..3) {
                        result = (t == 0 || t == 3)
                        configManager.appendLog("INFO", "节假日校验 $dateStr: ${typeObj.optString("name")} -> 工作日=$result")
                    }
                }
            }
            conn.disconnect()
        } catch (e: Exception) {
            configManager.appendLog("WARN", "节假日接口异常，使用星期兜底: ${e.message}")
        }

        if (result == null) {
            val cal = Calendar.getInstance()
            val dow = cal.get(Calendar.DAY_OF_WEEK)
            result = dow in Calendar.MONDAY..Calendar.FRIDAY
            configManager.appendLog("INFO", "离线工作日兜底 $dateStr -> $result")
        }

        configManager.putCachedHoliday(dateStr, result)
        return result
    }
}
