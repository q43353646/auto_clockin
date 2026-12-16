package com.zhongzi.autoclockin

import android.graphics.Bitmap
import android.graphics.Color
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

enum class CircleState {
    BLUE_READY,
    RED_LOCATING,
    NONE
}

data class CircleScanResult(
    val state: CircleState,
    val centerX: Float,
    val centerY: Float,
    val blueRatio: Float,
    val redRatio: Float
)

data class OcrPageState(
    val allText: String,
    val leftBoxText: String,
    val rightBoxText: String,
    val circleAreaText: String
) {
    fun isOnClockInPage(): Boolean {
        return allText.contains("打卡") ||
            allText.contains("上班时间") ||
            allText.contains("下班时间") ||
            allText.contains("考勤") ||
            allText.contains("中资")
    }

    fun isLocatingOrOutOfRange(): Boolean {
        return allText.contains("定位中") ||
            allText.contains("正在定位") ||
            allText.contains("不在考勤范围") ||
            allText.contains("定位失败") ||
            allText.contains("未进入考勤")
    }

    /**
     * 校验左侧（上班）或右侧（下班）红框区域是否已出现正常打卡/已打卡标记
     */
    fun isSideClockedIn(mode: String): Boolean {
        val zone = if (mode == "morning") leftBoxText else rightBoxText
        if (zone.isBlank()) return false
        if (zone.contains("正常打卡") || zone.contains("已打卡") || zone.contains("外勤") || zone.contains("迟到") || zone.contains("早退")) {
            return true
        }
        if (zone.contains("未打卡")) return false
        // 卡片本身固定有 1 个排班时间（09:00:00 / 18:00:00），打卡成功后会出现第 2 个时间戳（如 08:36:06）
        val timeMatches = TIME_REGEX.findAll(zone).count()
        return timeMatches >= 2
    }

    fun extractClockInTime(mode: String): String? {
        val zone = if (mode == "morning") leftBoxText else rightBoxText
        val normalized = zone.replace('：', ':')
        val times = TIME_REGEX.findAll(normalized)
            .map { it.value.replace(" ", "") }
            .toList()
        val nonShift = times.lastOrNull { it != "09:00:00" && it != "18:00:00" }
        if (nonShift != null) return nonShift
        return if (times.size >= 2) times.last() else null
    }

    companion object {
        private val TIME_REGEX = Regex("\\d{1,2}\\s*:\\s*\\d{2}\\s*:\\s*\\d{2}")
    }
}

object VisualOcrAnalyzer {

    private val chineseRecognizer by lazy {
        TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    }

    /**
     * 扫描中下部打卡圆圈区域（X: 22%~78%, Y: 42%~70%，避开顶部蓝色统计卡和底部导航栏）
     * 返回圆圈状态（蓝圈就绪 / 红圈定位中 / 未加载）以及蓝圈真实像素圆心坐标
     */
    fun analyzeCircle(bitmap: Bitmap): CircleScanResult {
        val w = bitmap.width
        val h = bitmap.height
        val xStart = (w * 0.22f).toInt().coerceIn(0, w - 1)
        val xEnd = (w * 0.78f).toInt().coerceIn(xStart + 1, w)
        val yStart = (h * 0.42f).toInt().coerceIn(0, h - 1)
        val yEnd = (h * 0.70f).toInt().coerceIn(yStart + 1, h)

        val step = 4
        val hsv = FloatArray(3)
        var total = 0
        var blueCount = 0
        var redCount = 0
        var sumBlueX = 0.0
        var sumBlueY = 0.0

        var y = yStart
        while (y < yEnd) {
            var x = xStart
            while (x < xEnd) {
                val px = bitmap.getPixel(x, y)
                Color.RGBToHSV(Color.red(px), Color.green(px), Color.blue(px), hsv)
                val hue = hsv[0]
                val sat = hsv[1]
                val value = hsv[2]
                total++

                if (hue in 190f..242f && sat >= 0.30f && value >= 0.28f) {
                    blueCount++
                    sumBlueX += x
                    sumBlueY += y
                } else if ((hue <= 22f || hue >= 338f) && sat >= 0.35f && value >= 0.32f) {
                    redCount++
                }
                x += step
            }
            y += step
        }

        if (total == 0) {
            return CircleScanResult(CircleState.NONE, w * 0.5f, h * 0.53f, 0f, 0f)
        }
        val blueRatio = blueCount.toFloat() / total.toFloat()
        val redRatio = redCount.toFloat() / total.toFloat()

        return when {
            blueRatio >= 0.08f && blueCount > redCount * 2 -> {
                val cx = (sumBlueX / blueCount).toFloat()
                val cy = (sumBlueY / blueCount).toFloat()
                CircleScanResult(CircleState.BLUE_READY, cx, cy, blueRatio, redRatio)
            }
            redRatio >= 0.08f -> {
                CircleScanResult(CircleState.RED_LOCATING, w * 0.5f, h * 0.53f, blueRatio, redRatio)
            }
            else -> {
                CircleScanResult(CircleState.NONE, w * 0.5f, h * 0.53f, blueRatio, redRatio)
            }
        }
    }

    /**
     * 辅助颜色判断：检查左侧（上班）或右侧（下班）卡片区是否出现“正常打卡”蓝色小标签
     */
    fun hasNormalBadgeBlue(bitmap: Bitmap, mode: String): Boolean {
        val w = bitmap.width
        val h = bitmap.height
        val xStart = (w * if (mode == "morning") 0.05f else 0.52f).toInt().coerceIn(0, w - 1)
        val xEnd = (w * if (mode == "morning") 0.48f else 0.95f).toInt().coerceIn(xStart + 1, w)
        val yStart = (h * 0.34f).toInt().coerceIn(0, h - 1)
        val yEnd = (h * 0.42f).toInt().coerceIn(yStart + 1, h)

        val step = 3
        val hsv = FloatArray(3)
        var total = 0
        var blueCount = 0

        var y = yStart
        while (y < yEnd) {
            var x = xStart
            while (x < xEnd) {
                val px = bitmap.getPixel(x, y)
                Color.RGBToHSV(Color.red(px), Color.green(px), Color.blue(px), hsv)
                total++
                if (hsv[0] in 192f..238f && hsv[1] >= 0.25f && hsv[2] >= 0.35f) {
                    blueCount++
                }
                x += step
            }
            y += step
        }
        return total > 0 && (blueCount.toFloat() / total.toFloat()) >= 0.03f
    }

    /**
     * 使用本地离线 ML Kit 中文模型识别整页及各区域文字（完全离线，不依赖 Google Play 服务）
     */
    suspend fun recognizeText(bitmap: Bitmap): OcrPageState? {
        return try {
            val image = InputImage.fromBitmap(bitmap, 0)
            val deferred = CompletableDeferred<OcrPageState?>()
            val w = bitmap.width.toFloat().coerceAtLeast(1f)
            val h = bitmap.height.toFloat().coerceAtLeast(1f)

            chineseRecognizer.process(image)
                .addOnSuccessListener { visionText ->
                    val allSb = StringBuilder()
                    val leftSb = StringBuilder()
                    val rightSb = StringBuilder()
                    val circleSb = StringBuilder()

                    for (block in visionText.textBlocks) {
                        for (line in block.lines) {
                            val txt = line.text.trim()
                            if (txt.isEmpty()) continue
                            allSb.append(txt).append(' ')
                            val box = line.boundingBox ?: continue
                            val cxRatio = box.centerX() / w
                            val cyRatio = box.centerY() / h
                            if (cyRatio in 0.28f..0.44f) {
                                if (cxRatio < 0.50f) {
                                    leftSb.append(txt).append(' ')
                                } else {
                                    rightSb.append(txt).append(' ')
                                }
                            } else if (cyRatio in 0.42f..0.74f) {
                                circleSb.append(txt).append(' ')
                            }
                        }
                    }

                    val state = OcrPageState(
                        allText = allSb.toString().trim(),
                        leftBoxText = leftSb.toString().trim(),
                        rightBoxText = rightSb.toString().trim(),
                        circleAreaText = circleSb.toString().trim()
                    )
                    if (!deferred.isCompleted) deferred.complete(state)
                }
                .addOnFailureListener {
                    if (!deferred.isCompleted) deferred.complete(null)
                }

            withTimeoutOrNull(4500L) { deferred.await() }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * 锁屏数字键盘离线 OCR 兜底：识别下半屏 0-9 数字键的真实屏幕中心坐标
     */
    suspend fun findKeypadDigits(bitmap: Bitmap): Map<String, Pair<Float, Float>> {
        return try {
            val image = InputImage.fromBitmap(bitmap, 0)
            val deferred = CompletableDeferred<Map<String, Pair<Float, Float>>>()
            val h = bitmap.height.toFloat().coerceAtLeast(1f)

            chineseRecognizer.process(image)
                .addOnSuccessListener { visionText ->
                    val map = mutableMapOf<String, Pair<Float, Float>>()
                    for (block in visionText.textBlocks) {
                        for (line in block.lines) {
                            // 优先按最小词元(element)匹配单个数字，避免同行 1 2 3 被合并成一整行
                            for (el in line.elements) {
                                val t = el.text.trim()
                                val box = el.boundingBox ?: continue
                                if (t.length == 1 && t[0] in '0'..'9' && (box.centerY() / h) >= 0.32f) {
                                    map[t] = box.centerX().toFloat() to box.centerY().toFloat()
                                }
                            }
                            val lt = line.text.trim()
                            val lbox = line.boundingBox
                            if (lbox != null && lt.length == 1 && lt[0] in '0'..'9' && (lbox.centerY() / h) >= 0.32f) {
                                map.putIfAbsent(lt, lbox.centerX().toFloat() to lbox.centerY().toFloat())
                            }
                        }
                    }
                    if (!deferred.isCompleted) deferred.complete(map)
                }
                .addOnFailureListener {
                    if (!deferred.isCompleted) deferred.complete(emptyMap())
                }
            withTimeoutOrNull(3500L) { deferred.await() } ?: emptyMap()
        } catch (_: Exception) {
            emptyMap()
        }
    }
}
