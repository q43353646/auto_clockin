package com.zhongzi.autoclockin

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Calendar
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

data class GcjLocation(
    val lat: Double,
    val lng: Double,
    val accuracyMeters: Float,
    val provider: String
)

data class FenceCheckResult(
    val passed: Boolean,
    val skipped: Boolean,
    val distanceMeters: Int,
    val current: GcjLocation?,
    val message: String
)

object LocationFenceHelper {
    private const val EARTH_RADIUS_M = 6378137.0
    private const val EE = 0.00669342162296594323

    fun hasLocationPermission(context: Context): Boolean {
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    fun hasBackgroundLocationPermission(context: Context): Boolean {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) return hasLocationPermission(context)
        return ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
    }

    /**
     * 标准 WGS-84 转中国火星坐标 GCJ-02（高德底图坐标系）
     */
    fun wgs84ToGcj02(wgsLat: Double, wgsLng: Double): Pair<Double, Double> {
        if (outOfChina(wgsLat, wgsLng)) return wgsLat to wgsLng
        var dLat = transformLat(wgsLng - 105.0, wgsLat - 35.0)
        var dLng = transformLng(wgsLng - 105.0, wgsLat - 35.0)
        val radLat = wgsLat / 180.0 * PI
        var magic = sin(radLat)
        magic = 1 - EE * magic * magic
        val sqrtMagic = sqrt(magic)
        dLat = (dLat * 180.0) / ((EARTH_RADIUS_M * (1 - EE)) / (magic * sqrtMagic) * PI)
        dLng = (dLng * 180.0) / (EARTH_RADIUS_M / sqrtMagic * cos(radLat) * PI)
        return (wgsLat + dLat) to (wgsLng + dLng)
    }

    private fun outOfChina(lat: Double, lng: Double): Boolean {
        return lng < 72.004 || lng > 137.8347 || lat < 0.8293 || lat > 55.8271
    }

    private fun transformLat(x: Double, y: Double): Double {
        var ret = -100.0 + 2.0 * x + 3.0 * y + 0.2 * y * y + 0.1 * x * y + 0.2 * sqrt(abs(x))
        ret += (20.0 * sin(6.0 * x * PI) + 20.0 * sin(2.0 * x * PI)) * 2.0 / 3.0
        ret += (20.0 * sin(y * PI) + 40.0 * sin(y / 3.0 * PI)) * 2.0 / 3.0
        ret += (160.0 * sin(y / 12.0 * PI) + 320.0 * sin(y * PI / 30.0)) * 2.0 / 3.0
        return ret
    }

    private fun transformLng(x: Double, y: Double): Double {
        var ret = 300.0 + x + 2.0 * y + 0.1 * x * x + 0.1 * x * y + 0.1 * sqrt(abs(x))
        ret += (20.0 * sin(6.0 * x * PI) + 20.0 * sin(2.0 * x * PI)) * 2.0 / 3.0
        ret += (20.0 * sin(x * PI) + 40.0 * sin(x / 3.0 * PI)) * 2.0 / 3.0
        ret += (150.0 * sin(x / 12.0 * PI) + 300.0 * sin(x / 30.0 * PI)) * 2.0 / 3.0
        return ret
    }

    /**
     * Haversine 球面距离（单位：米）
     */
    fun distanceMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Int {
        val rLat1 = Math.toRadians(lat1)
        val rLat2 = Math.toRadians(lat2)
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(rLat1) * cos(rLat2) * sin(dLng / 2) * sin(dLng / 2)
        val c = 2 * atan2(sqrt(a), sqrt(1 - a))
        return (EARTH_RADIUS_M * c).toInt()
    }

    /**
     * 同时监听 GPS + 网络定位（基站/Wi-Fi 辅助），写字楼室内也能秒出位置
     */
    @SuppressLint("MissingPermission")
    suspend fun fetchCurrentLocationGcj02(context: Context, timeoutMs: Long = 7000L): GcjLocation? {
        if (!hasLocationPermission(context)) return null
        val lm = context.applicationContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return null

        // 优先检查 45 秒内、精度较好的最新系统缓存定位，避免重复等星
        val nowMs = System.currentTimeMillis()
        val cached = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .mapNotNull { provider ->
                try {
                    if (lm.isProviderEnabled(provider)) lm.getLastKnownLocation(provider) else null
                } catch (_: Exception) {
                    null
                }
            }
            .filter { nowMs - it.time in 0..45_000L && it.accuracy <= 150f }
            .minByOrNull { it.accuracy }

        if (cached != null) {
            val (gLat, gLng) = wgs84ToGcj02(cached.latitude, cached.longitude)
            return GcjLocation(gLat, gLng, cached.accuracy, cached.provider ?: "cached")
        }

        val deferred = CompletableDeferred<Location?>()
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                if (!deferred.isCompleted) {
                    deferred.complete(location)
                }
            }

            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}
        }

        val registered = withContext(Dispatchers.Main) {
            var any = false
            for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
                try {
                    if (lm.isProviderEnabled(provider)) {
                        lm.requestLocationUpdates(provider, 1000L, 0f, listener, Looper.getMainLooper())
                        any = true
                    }
                } catch (_: Exception) {}
            }
            any
        }

        val fresh = if (registered) {
            try {
                withTimeoutOrNull(timeoutMs) { deferred.await() }
            } finally {
                withContext(Dispatchers.Main) {
                    try {
                        lm.removeUpdates(listener)
                    } catch (_: Exception) {}
                }
            }
        } else {
            null
        }

        val chosen = fresh ?: listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .mapNotNull { provider ->
                try {
                    lm.getLastKnownLocation(provider)
                } catch (_: Exception) {
                    null
                }
            }
            .maxByOrNull { it.time }

        return chosen?.let {
            val (gLat, gLng) = wgs84ToGcj02(it.latitude, it.longitude)
            GcjLocation(gLat, gLng, it.accuracy, it.provider ?: "unknown")
        }
    }

    /**
     * 位置围栏守卫校验：未设点时跳过；已设点时判断是否在 targetRadiusMeters 内
     */
    suspend fun checkInFence(context: Context, cfg: AppConfig, timeoutMs: Long = 7000L): FenceCheckResult {
        if (!cfg.hasTargetLocation()) {
            return FenceCheckResult(
                passed = true,
                skipped = true,
                distanceMeters = -1,
                current = null,
                message = "未设置打卡地点，跳过位置校验"
            )
        }
        val loc = fetchCurrentLocationGcj02(context, timeoutMs)
            ?: return FenceCheckResult(
                passed = false,
                skipped = false,
                distanceMeters = -1,
                current = null,
                message = "未能获取当前位置（请开启系统定位开关及始终允许定位权限）"
            )

        val dist = distanceMeters(loc.lat, loc.lng, cfg.targetLat, cfg.targetLng)
        val radius = cfg.targetRadiusMeters.coerceIn(50, 5000)
        return if (dist <= radius) {
            FenceCheckResult(
                passed = true,
                skipped = false,
                distanceMeters = dist,
                current = loc,
                message = "当前距离公司 ${dist}m（在 ${radius}m 范围内）"
            )
        } else {
            FenceCheckResult(
                passed = false,
                skipped = false,
                distanceMeters = dist,
                current = loc,
                message = "当前距离公司 ${dist}m（超出 ${radius}m 范围）"
            )
        }
    }

    /**
     * 计算指定地点打卡的 1 小时监听窗口：
     * - morning: [基准时间 - 60分钟, 基准时间]
     * - evening: [基准时间, 基准时间 + 60分钟]
     */
    fun calcLocationWindow(mode: String, baseHHMM: String): Pair<String, String> {
        val parts = baseHHMM.split(":")
        val h = parts.getOrNull(0)?.toIntOrNull() ?: if (mode == "morning") 8 else 18
        val m = parts.getOrNull(1)?.toIntOrNull() ?: if (mode == "morning") 55 else 0
        val baseMin = h * 60 + m
        val startMin: Int
        val endMin: Int
        if (mode == "morning") {
            startMin = (baseMin - 60).coerceAtLeast(0)
            endMin = baseMin.coerceAtMost(23 * 60 + 59)
        } else {
            startMin = baseMin.coerceAtLeast(0)
            endMin = (baseMin + 60).coerceAtMost(23 * 60 + 59)
        }
        return formatMinutes(startMin) to formatMinutes(endMin)
    }

    fun isNowInWindow(mode: String, baseHHMM: String): Boolean {
        val (startStr, endStr) = calcLocationWindow(mode, baseHHMM)
        val startMin = parseMinutes(startStr)
        val endMin = parseMinutes(endStr)
        val cal = Calendar.getInstance()
        val nowMin = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        return nowMin in startMin..endMin
    }

    fun windowEndMillisToday(mode: String, baseHHMM: String): Long {
        val (_, endStr) = calcLocationWindow(mode, baseHHMM)
        val endMin = parseMinutes(endStr)
        return Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, endMin / 60)
            set(Calendar.MINUTE, endMin % 60)
            set(Calendar.SECOND, 59)
            set(Calendar.MILLISECOND, 999)
        }.timeInMillis
    }

    private fun parseMinutes(hhmm: String): Int {
        val p = hhmm.split(":")
        val h = p.getOrNull(0)?.toIntOrNull() ?: 0
        val m = p.getOrNull(1)?.toIntOrNull() ?: 0
        return h * 60 + m
    }

    private fun formatMinutes(total: Int): String {
        val safe = total.coerceIn(0, 23 * 60 + 59)
        return String.format(Locale.CHINA, "%02d:%02d", safe / 60, safe % 60)
    }
}
