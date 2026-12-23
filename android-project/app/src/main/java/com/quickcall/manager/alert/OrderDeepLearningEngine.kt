package com.quickcall.manager.alert

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Environment
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 퀵콜 매니저 온디바이스 긴급 오더 자동 캡처 & 딥러닝(MLP 신경망) 신뢰 정확도 학습 엔진 (v1.7.0)
 *
 * - 외부 서버 통신 0%: 모든 캡처 이미지 저장, 시각 특징 추출, 3계층 신경망(16 → 12 → 8 → 1)
 *   순전파/역전파 학습, 경험 리플레이(Experience Replay)가 스마트폰 내부에서만 수행된다.
 * - 긴급 퀵 오더가 감지될 때마다 화면을 1장 캡처해 전용 폴더에 저장하고,
 *   시각 특징(청록 수락 버튼 색채 밀도·배지 색채·카드 밝기·선명도) + 구조 특징(단가·출처·유형·버튼·안정도)
 *   16차원 벡터를 추출해 즉시 온라인 학습을 수행하여 누적할수록 오더 신뢰 정확도를 높인다.
 */
object OrderDeepLearningEngine {

    const val FEATURE_DIM = 16
    private const val HIDDEN1_DIM = 12
    private const val HIDDEN2_DIM = 8
    private const val MAX_STORED_CAPTURES = 120
    private const val LEARNING_RATE = 0.085
    private const val L2_DECAY = 0.0005

    private const val WEIGHTS_FILE_NAME = "dl_urgent_weights_v1.json"
    private const val DATASET_FILE_NAME = "dl_urgent_dataset_v1.json"
    private const val CAPTURE_DIR_NAME = "QuickCallUrgentCaptures"

    data class VisualFeatureSummary(
        val tealAcceptColorRatio: Float = 0.22f,
        val cardWhiteLuminanceRatio: Float = 0.45f,
        val badgeRedAmberRatio: Float = 0.08f,
        val badgeBlueCyanRatio: Float = 0.12f,
        val edgeSharpness: Float = 0.72f,
        val capturedBitmapAvailable: Boolean = false
    )

    data class OrderFeatureInput(
        val appPackage: String,
        val quickTypeLabel: String,
        val cargoLabel: String,
        val priceWon: Int?,
        val priceSourceLabel: String,
        val hasLiteralQuickBadge: Boolean,
        val buttonVerified: Boolean,
        val isSingleOrderScreen: Boolean,
        val hasCrossContamination: Boolean,
        val consecutiveFrames: Int,
        val isOcrSource: Boolean,
        val visual: VisualFeatureSummary = VisualFeatureSummary()
    )

    data class CaptureSampleRecord(
        val id: String,
        val timestampMs: Long,
        val fingerprint: String,
        val quickTypeLabel: String,
        val cargoLabel: String,
        val priceWon: Int?,
        val imagePath: String?,
        val features: DoubleArray,
        val label: Double, // 1.0 = 유효 긴급 오더, 0.0 = 오탐/기각
        val visualTealRatio: Float,
        val visualSharpness: Float,
        val predictedProb: Double
    )

    data class PredictionResult(
        val neuralProbability: Double,
        val visualSimilarity: Double,
        val confidenceDeltaPoints: Int,
        val calibratedScore: Int,
        val learnedSampleCount: Int,
        val modelAccuracyPct: Int
    )

    data class EngineStats(
        val capturedCount: Int = 0,
        val positiveCount: Int = 0,
        val trainedSteps: Int = 0,
        val estimatedAccuracyPct: Int = 82,
        val recentLoss: Double = 0.24,
        val lastBoostPoints: Int = 0,
        val lastCapturePath: String? = null
    )

    // 16 -> 12 -> 8 -> 1 MLP 가중치
    private val lock = Any()
    private var initialized = false
    private var w1 = Array(HIDDEN1_DIM) { DoubleArray(FEATURE_DIM) }
    private var b1 = DoubleArray(HIDDEN1_DIM)
    private var w2 = Array(HIDDEN2_DIM) { DoubleArray(HIDDEN1_DIM) }
    private var b2 = DoubleArray(HIDDEN2_DIM)
    private var w3 = DoubleArray(HIDDEN2_DIM)
    private var b3 = 0.0

    private var trainedSteps = 0
    private var recentLoss = 0.22
    private var lastBoostPoints = 0
    private var lastCapturePath: String? = null
    private val samples = ArrayList<CaptureSampleRecord>()

    init {
        initDeterministicWeightsLocked()
    }

    private fun initDeterministicWeightsLocked() {
        // 도메인 사전 지식을 반영한 안정적 초기 가중치 (초기부터 신뢰도 추론이 자연스럽게 동작)
        val domainPrior = doubleArrayOf(
            0.65, 0.45, 0.60, 0.70, 0.35, 0.45, 0.75, 0.30,
            0.80, 0.45, 0.55, 0.35, 0.30, 0.30, 0.50, 0.55
        )
        for (i in 0 until HIDDEN1_DIM) {
            b1[i] = -0.15 + (i % 3) * 0.06
            for (j in 0 until FEATURE_DIM) {
                val harmonic = (((i * 7 + j * 13) % 11) - 5) * 0.03
                w1[i][j] = domainPrior[j] * 0.28 + harmonic
            }
        }
        for (i in 0 until HIDDEN2_DIM) {
            b2[i] = -0.10 + (i % 2) * 0.05
            for (j in 0 until HIDDEN1_DIM) {
                val harmonic = (((i * 5 + j * 11) % 9) - 4) * 0.04
                w2[i][j] = 0.22 + harmonic
            }
        }
        for (i in 0 until HIDDEN2_DIM) {
            w3[i] = 0.30 + (i % 3) * 0.05
        }
        b3 = -1.15
    }

    /**
     * 앱 시작 또는 서비스 연결 시 저장된 가중치와 학습 데이터셋을 기기 내부에서 복원한다.
     */
    fun ensureLoaded(context: Context) {
        synchronized(lock) {
            if (initialized) return
            initialized = true
            try {
                loadWeightsLocked(File(context.filesDir, WEIGHTS_FILE_NAME))
                loadDatasetLocked(File(context.filesDir, DATASET_FILE_NAME))
            } catch (_: Exception) {
                // 손상 시 초기 가중치 유지
            }
        }
    }

    /**
     * 캡처된 화면 Bitmap에서 청록 수락 버튼 비율·카드 밝기·배지 색채·선명도 시각 특징을 고속 추출한다.
     */
    fun extractVisualFeatures(bitmap: Bitmap?): VisualFeatureSummary {
        if (bitmap == null || bitmap.isRecycled || bitmap.width < 16 || bitmap.height < 16) {
            return VisualFeatureSummary(capturedBitmapAvailable = false)
        }
        return try {
            val sampleW = 64
            val sampleH = 64
            val scaled = Bitmap.createScaledBitmap(bitmap, sampleW, sampleH, true)
            val pixels = IntArray(sampleW * sampleH)
            scaled.getPixels(pixels, 0, sampleW, 0, 0, sampleW, sampleH)
            if (scaled != bitmap) {
                scaled.recycle()
            }

            var tealCount = 0
            var lightCardCount = 0
            var redAmberCount = 0
            var blueCyanCount = 0
            var gradSum = 0.0
            var gradCount = 0
            val total = pixels.size.coerceAtLeast(1)

            val luma = IntArray(pixels.size)
            for (idx in pixels.indices) {
                val c = pixels[idx]
                val r = Color.red(c)
                val g = Color.green(c)
                val b = Color.blue(c)
                val y = (r * 299 + g * 587 + b * 114) / 1000
                luma[idx] = y

                // 카카오 T 픽커 수락 버튼 청록(#16A394 ~ #1FB5A3) 계열 픽셀 검출
                if (g >= 110 && g <= 220 && b >= 100 && b <= 205 && (g - r) >= 24 && (b - r) >= 14) {
                    tealCount++
                }
                // 흰색/밝은 오더카드 배경 픽셀 검출
                if (y >= 205 && abs(r - g) < 22 && abs(g - b) < 22) {
                    lightCardCount++
                }
                // 급송/긴급 빨강·주황 배지 픽셀
                if (r >= 185 && g <= 120 && b <= 110 && (r - g) >= 65) {
                    redAmberCount++
                }
                // 반나절/제휴 파랑·시안 배지 픽셀
                if (b >= 175 && r <= 125 && (b - r) >= 50) {
                    blueCyanCount++
                }
            }

            for (row in 1 until sampleH - 1) {
                val rowOff = row * sampleW
                for (col in 1 until sampleW - 1) {
                    val idx = rowOff + col
                    val gx = abs(luma[idx + 1] - luma[idx - 1])
                    val gy = abs(luma[idx + sampleW] - luma[idx - sampleW])
                    gradSum += (gx + gy)
                    gradCount++
                }
            }

            val avgGrad = if (gradCount > 0) gradSum / gradCount else 0.0
            val sharpness = (avgGrad / 48.0).coerceIn(0.0, 1.0).toFloat()

            VisualFeatureSummary(
                tealAcceptColorRatio = (tealCount.toFloat() / total * 4.2f).coerceIn(0f, 1f),
                cardWhiteLuminanceRatio = (lightCardCount.toFloat() / total * 1.4f).coerceIn(0f, 1f),
                badgeRedAmberRatio = (redAmberCount.toFloat() / total * 8.0f).coerceIn(0f, 1f),
                badgeBlueCyanRatio = (blueCyanCount.toFloat() / total * 8.0f).coerceIn(0f, 1f),
                edgeSharpness = sharpness,
                capturedBitmapAvailable = true
            )
        } catch (_: Exception) {
            VisualFeatureSummary(capturedBitmapAvailable = false)
        }
    }

    /**
     * 16차원 멀티모달 특징 벡터 생성
     */
    fun buildFeatureVector(input: OrderFeatureInput): DoubleArray {
        val price = (input.priceWon ?: 0).coerceAtLeast(0)
        val hasValidPrice = if (price >= 100) 1.0 else 0.0
        val normalizedPriceLog = if (price >= 100) {
            ((log10(price.toDouble()) - 2.0) / 4.0).coerceIn(0.0, 1.0)
        } else {
            0.0
        }
        val src = input.priceSourceLabel
        val priceSourceStrength = when {
            src.contains("최종") || src.contains("예상") || src.contains("총") -> 1.0
            src.contains("수락") || src.contains("P") -> 0.92
            src.contains("배송비") || src.contains("운임") || src.contains("배정") -> 0.75
            src.isNotBlank() && !src.contains("착불") -> 0.55
            src.contains("착불") -> 0.30
            else -> 0.10
        }
        val quickTypeStrength = when {
            input.quickTypeLabel.contains("급송") -> 1.0
            input.quickTypeLabel.contains("비즈") || input.quickTypeLabel.contains("제휴") -> 0.90
            input.quickTypeLabel.contains("예약") || input.quickTypeLabel.contains("반나절") -> 0.85
            input.quickTypeLabel.contains("퀵") || input.quickTypeLabel.contains("일반") -> 0.75
            else -> 0.15
        }
        val cargoPresent = if (input.cargoLabel.isNotBlank()) 1.0 else 0.25
        val buttonScore = if (input.buttonVerified) 1.0 else 0.20
        val singleScreenScore = if (input.isSingleOrderScreen) 1.0 else 0.55
        val cleanRowScore = if (!input.hasCrossContamination) 1.0 else 0.0
        val stabilityScore = (input.consecutiveFrames.coerceIn(0, 4) / 4.0)
        val sourceCrossCheck = if (input.isOcrSource && input.visual.capturedBitmapAvailable) 0.95 else 0.72

        val raw = doubleArrayOf(
            hasValidPrice,                                  // 0: 유효 단가 여부
            normalizedPriceLog,                             // 1: 로그 정규화 단가
            priceSourceStrength,                            // 2: 단가 출처 강도
            if (input.hasLiteralQuickBadge) 1.0 else 0.2,   // 3: '퀵' 배지 직접 확인
            quickTypeStrength,                              // 4: 퀵 세부 유형 강도
            cargoPresent,                                   // 5: 물품 크기 확인
            buttonScore,                                    // 6: 수락 버튼 실좌표 검증
            singleScreenScore,                              // 7: 단일 카드 여부
            cleanRowScore,                                  // 8: 행 혼입 없음
            stabilityScore,                                 // 9: 연속 프레임 안정도
            input.visual.tealAcceptColorRatio.toDouble(),   // 10: 캡처 청록 수락버튼 색채 밀도
            input.visual.cardWhiteLuminanceRatio.toDouble(),// 11: 캡처 카드 밝기 대비
            input.visual.badgeRedAmberRatio.toDouble(),     // 12: 캡처 급송/긴급 배지 색채
            input.visual.badgeBlueCyanRatio.toDouble(),     // 13: 캡처 반나절/퀵 배지 색채
            input.visual.edgeSharpness.toDouble(),          // 14: 캡처 선명도
            sourceCrossCheck                                // 15: 접근성+OCR 교차 신뢰도
        )
        return raw
    }

    /**
     * 현재 학습된 온디바이스 신경망으로 오더 신뢰도 보정값과 최종 점수를 추론한다.
     */
    fun predictAndCalibrate(
        baseConfidenceScore: Int,
        input: OrderFeatureInput
    ): PredictionResult {
        synchronized(lock) {
            val x = buildFeatureVector(input)
            val prob = forwardLocked(x).output
            val similarity = computePositiveCentroidSimilarityLocked(x)
            val sampleCount = samples.size

            // 학습 표본이 쌓일수록 신경망 가중치 반영 비중(0.25 -> 1.0)을 점진적으로 상향
            val maturity = min(1.0, 0.20 + sampleCount * 0.06)
            val combinedNeural = (prob * 0.72 + similarity * 0.28).coerceIn(0.0, 1.0)

            // 중립선 0.55 기준: 확실한 학습 패턴은 최대 +16점 보정, 오탐 유사 패턴은 최대 -16점 감점
            val rawDelta = ((combinedNeural - 0.55) * 34.0 * maturity).roundToInt()
            val clampedDelta = rawDelta.coerceIn(-16, 16)
            val calibrated = (baseConfidenceScore + clampedDelta).coerceIn(0, 100)

            return PredictionResult(
                neuralProbability = prob,
                visualSimilarity = similarity,
                confidenceDeltaPoints = clampedDelta,
                calibratedScore = calibrated,
                learnedSampleCount = sampleCount,
                modelAccuracyPct = computeEstimatedAccuracyLocked()
            )
        }
    }

    /**
     * 긴급 퀵 오더가 감지되었을 때 화면 사진 1장을 저장하고 즉시 온디바이스 딥러닝(역전파 + 리플레이)을 수행한다.
     */
    fun recordAndLearnUrgentCapture(
        context: Context?,
        fingerprint: String,
        input: OrderFeatureInput,
        capturedBitmap: Bitmap?,
        isTruePositiveLabel: Boolean = true
    ): EngineStats {
        val visual = if (capturedBitmap != null) {
            extractVisualFeatures(capturedBitmap)
        } else {
            input.visual
        }
        val enrichedInput = input.copy(visual = visual)
        val imagePath = if (context != null && capturedBitmap != null) {
            saveCaptureBitmap(context, capturedBitmap, fingerprint)
        } else {
            null
        }

        synchronized(lock) {
            val x = buildFeatureVector(enrichedInput)
            val label = if (isTruePositiveLabel) 1.0 else 0.0
            val beforeProb = forwardLocked(x).output

            val record = CaptureSampleRecord(
                id = "cap_${System.currentTimeMillis()}_${samples.size}",
                timestampMs = System.currentTimeMillis(),
                fingerprint = fingerprint,
                quickTypeLabel = enrichedInput.quickTypeLabel,
                cargoLabel = enrichedInput.cargoLabel,
                priceWon = enrichedInput.priceWon,
                imagePath = imagePath,
                features = x,
                label = label,
                visualTealRatio = visual.tealAcceptColorRatio,
                visualSharpness = visual.edgeSharpness,
                predictedProb = beforeProb
            )

            // 동일 fingerprint가 이미 최근에 학습되었다면 중복 누적 방지
            val existingIdx = samples.indexOfLast { it.fingerprint == fingerprint }
            if (existingIdx >= 0) {
                samples[existingIdx] = record
            } else {
                samples.add(record)
                while (samples.size > MAX_STORED_CAPTURES) {
                    val removed = samples.removeAt(0)
                    removed.imagePath?.let { path ->
                        try {
                            File(path).delete()
                        } catch (_: Exception) {
                        }
                    }
                }
            }

            // 온라인 역전파 + 경험 리플레이 (신규 표본 3회 + 과거 표본 최대 12개 미니배치)
            var lossAccum = 0.0
            var lossCount = 0
            repeat(3) {
                lossAccum += trainOneStepLocked(x, label)
                lossCount++
            }
            val replayCount = min(12, samples.size)
            if (replayCount > 1) {
                val step = max(1, samples.size / replayCount)
                var idx = samples.size - 1
                var taken = 0
                while (idx >= 0 && taken < replayCount) {
                    val s = samples[idx]
                    lossAccum += trainOneStepLocked(s.features, s.label)
                    lossCount++
                    idx -= step
                    taken++
                }
            }

            trainedSteps += 1
            if (lossCount > 0) {
                recentLoss = (recentLoss * 0.6) + ((lossAccum / lossCount) * 0.4)
            }
            val afterProb = forwardLocked(x).output
            val similarity = computePositiveCentroidSimilarityLocked(x)
            val maturity = min(1.0, 0.20 + samples.size * 0.06)
            lastBoostPoints = (((afterProb * 0.72 + similarity * 0.28) - 0.55) * 34.0 * maturity)
                .roundToInt()
                .coerceIn(-16, 16)
            if (imagePath != null) {
                lastCapturePath = imagePath
            }

            if (context != null) {
                try {
                    saveWeightsLocked(File(context.filesDir, WEIGHTS_FILE_NAME))
                    saveDatasetLocked(File(context.filesDir, DATASET_FILE_NAME))
                } catch (_: Exception) {
                }
            }
            return buildStatsLocked()
        }
    }

    /**
     * 사용자가 저장된 캡처 표본에 대해 "정확함" 또는 "오탐" 피드백을 줄 때 가중치를 즉시 재학습한다.
     */
    fun applyUserFeedback(context: Context?, sampleId: String, isTruePositive: Boolean): EngineStats {
        synchronized(lock) {
            val idx = samples.indexOfFirst { it.id == sampleId }
            if (idx >= 0) {
                val targetLabel = if (isTruePositive) 1.0 else 0.0
                val updated = samples[idx].copy(label = targetLabel)
                samples[idx] = updated
                var lossSum = 0.0
                repeat(6) {
                    lossSum += trainOneStepLocked(updated.features, targetLabel)
                }
                trainedSteps += 1
                recentLoss = (recentLoss * 0.6) + ((lossSum / 6.0) * 0.4)
                if (context != null) {
                    try {
                        saveWeightsLocked(File(context.filesDir, WEIGHTS_FILE_NAME))
                        saveDatasetLocked(File(context.filesDir, DATASET_FILE_NAME))
                    } catch (_: Exception) {
                    }
                }
            }
            return buildStatsLocked()
        }
    }

    fun getStats(): EngineStats = synchronized(lock) { buildStatsLocked() }

    fun getRecentSamples(limit: Int = 20): List<CaptureSampleRecord> = synchronized(lock) {
        samples.takeLast(limit).reversed()
    }

    fun resetAll(context: Context? = null): EngineStats {
        synchronized(lock) {
            samples.forEach { rec ->
                rec.imagePath?.let { path ->
                    try {
                        File(path).delete()
                    } catch (_: Exception) {
                    }
                }
            }
            samples.clear()
            trainedSteps = 0
            recentLoss = 0.22
            lastBoostPoints = 0
            lastCapturePath = null
            initDeterministicWeightsLocked()
            if (context != null) {
                try {
                    File(context.filesDir, WEIGHTS_FILE_NAME).delete()
                    File(context.filesDir, DATASET_FILE_NAME).delete()
                    val dir = getCaptureDirectory(context)
                    dir.listFiles()?.forEach { it.delete() }
                } catch (_: Exception) {
                }
            }
            return buildStatsLocked()
        }
    }

    private fun getCaptureDirectory(context: Context): File {
        val base = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: context.filesDir
        return File(base, CAPTURE_DIR_NAME).apply {
            if (!exists()) mkdirs()
        }
    }

    private fun saveCaptureBitmap(context: Context, bitmap: Bitmap, fingerprint: String): String? {
        return try {
            val dir = getCaptureDirectory(context)
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val safeFp = fingerprint.replace(Regex("[^a-zA-Z0-9_-]"), "").take(12).ifBlank { "order" }
            val file = File(dir, "urgent_${stamp}_${safeFp}.jpg")
            FileOutputStream(file).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 82, out)
            }
            // 오래된 이미지 정리 (최대 MAX_STORED_CAPTURES 장 유지)
            val files = dir.listFiles()?.sortedByDescending { it.lastModified() }.orEmpty()
            if (files.size > MAX_STORED_CAPTURES) {
                files.drop(MAX_STORED_CAPTURES).forEach { it.delete() }
            }
            file.absolutePath
        } catch (_: Exception) {
            null
        }
    }

    private data class ForwardCache(
        val h1Pre: DoubleArray,
        val h1: DoubleArray,
        val h2Pre: DoubleArray,
        val h2: DoubleArray,
        val logit: Double,
        val output: Double
    )

    private fun sigmoid(z: Double): Double {
        val clamped = z.coerceIn(-30.0, 30.0)
        return 1.0 / (1.0 + exp(-clamped))
    }

    private fun forwardLocked(x: DoubleArray): ForwardCache {
        val h1Pre = DoubleArray(HIDDEN1_DIM)
        val h1 = DoubleArray(HIDDEN1_DIM)
        for (i in 0 until HIDDEN1_DIM) {
            var sum = b1[i]
            val row = w1[i]
            for (j in 0 until FEATURE_DIM) {
                sum += row[j] * x[j]
            }
            h1Pre[i] = sum
            h1[i] = if (sum > 0.0) sum else 0.05 * sum // LeakyReLU
        }

        val h2Pre = DoubleArray(HIDDEN2_DIM)
        val h2 = DoubleArray(HIDDEN2_DIM)
        for (i in 0 until HIDDEN2_DIM) {
            var sum = b2[i]
            val row = w2[i]
            for (j in 0 until HIDDEN1_DIM) {
                sum += row[j] * h1[j]
            }
            h2Pre[i] = sum
            h2[i] = if (sum > 0.0) sum else 0.05 * sum
        }

        var logit = b3
        for (i in 0 until HIDDEN2_DIM) {
            logit += w3[i] * h2[i]
        }
        val out = sigmoid(logit)
        return ForwardCache(h1Pre, h1, h2Pre, h2, logit, out)
    }

    private fun trainOneStepLocked(x: DoubleArray, target: Double): Double {
        val cache = forwardLocked(x)
        val eps = 1e-7
        val p = cache.output.coerceIn(eps, 1.0 - eps)
        val loss = -(target * ln(p) + (1.0 - target) * ln(1.0 - p))

        // Output gradient (BCE + Sigmoid)
        val dLogit = cache.output - target

        val dH2 = DoubleArray(HIDDEN2_DIM)
        for (i in 0 until HIDDEN2_DIM) {
            dH2[i] = dLogit * w3[i]
            val gradW3 = dLogit * cache.h2[i] + L2_DECAY * w3[i]
            w3[i] -= LEARNING_RATE * gradW3
        }
        b3 -= LEARNING_RATE * dLogit

        val dH1 = DoubleArray(HIDDEN1_DIM)
        for (i in 0 until HIDDEN2_DIM) {
            val actDeriv = if (cache.h2Pre[i] > 0.0) 1.0 else 0.05
            val delta2 = dH2[i] * actDeriv
            for (j in 0 until HIDDEN1_DIM) {
                dH1[j] += delta2 * w2[i][j]
                val gradW2 = delta2 * cache.h1[j] + L2_DECAY * w2[i][j]
                w2[i][j] -= LEARNING_RATE * gradW2
            }
            b2[i] -= LEARNING_RATE * delta2
        }

        for (i in 0 until HIDDEN1_DIM) {
            val actDeriv = if (cache.h1Pre[i] > 0.0) 1.0 else 0.05
            val delta1 = dH1[i] * actDeriv
            for (j in 0 until FEATURE_DIM) {
                val gradW1 = delta1 * x[j] + L2_DECAY * w1[i][j]
                w1[i][j] -= LEARNING_RATE * gradW1
            }
            b1[i] -= LEARNING_RATE * delta1
        }

        return loss
    }

    private fun computePositiveCentroidSimilarityLocked(x: DoubleArray): Double {
        val positives = samples.filter { it.label >= 0.5 }
        if (positives.isEmpty()) return 0.72
        val centroid = DoubleArray(FEATURE_DIM)
        for (s in positives) {
            for (i in 0 until FEATURE_DIM) {
                centroid[i] += s.features[i]
            }
        }
        for (i in 0 until FEATURE_DIM) {
            centroid[i] /= positives.size.toDouble()
        }
        var dot = 0.0
        var normA = 0.0
        var normB = 0.0
        for (i in 0 until FEATURE_DIM) {
            dot += x[i] * centroid[i]
            normA += x[i] * x[i]
            normB += centroid[i] * centroid[i]
        }
        if (normA <= 1e-9 || normB <= 1e-9) return 0.5
        return (dot / (sqrt(normA) * sqrt(normB))).coerceIn(0.0, 1.0)
    }

    private fun computeEstimatedAccuracyLocked(): Int {
        if (samples.isEmpty()) return 84
        var correct = 0
        for (s in samples) {
            val p = forwardLocked(s.features).output
            val pred = if (p >= 0.5) 1.0 else 0.0
            if (pred == s.label) correct++
        }
        val empirical = (correct.toDouble() / samples.size.toDouble())
        val basePrior = 0.84
        val blendWeight = min(0.85, samples.size / 12.0)
        val blended = basePrior * (1.0 - blendWeight) + empirical * blendWeight
        return (blended * 100.0).roundToInt().coerceIn(55, 99)
    }

    private fun buildStatsLocked(): EngineStats = EngineStats(
        capturedCount = samples.size,
        positiveCount = samples.count { it.label >= 0.5 },
        trainedSteps = trainedSteps,
        estimatedAccuracyPct = computeEstimatedAccuracyLocked(),
        recentLoss = recentLoss,
        lastBoostPoints = lastBoostPoints,
        lastCapturePath = lastCapturePath
    )

    private fun saveWeightsLocked(file: File) {
        val root = JSONObject().apply {
            put("trainedSteps", trainedSteps)
            put("recentLoss", recentLoss)
            put("lastBoostPoints", lastBoostPoints)
            put("lastCapturePath", lastCapturePath ?: "")
            put("b3", b3)
            put("w3", JSONArray().apply { w3.forEach { put(it) } })
            put("b2", JSONArray().apply { b2.forEach { put(it) } })
            put("b1", JSONArray().apply { b1.forEach { put(it) } })
            put("w2", JSONArray().apply {
                w2.forEach { row -> put(JSONArray().apply { row.forEach { put(it) } }) }
            })
            put("w1", JSONArray().apply {
                w1.forEach { row -> put(JSONArray().apply { row.forEach { put(it) } }) }
            })
        }
        file.writeText(root.toString(), Charsets.UTF_8)
    }

    private fun loadWeightsLocked(file: File) {
        if (!file.exists()) return
        val root = JSONObject(file.readText(Charsets.UTF_8))
        trainedSteps = root.optInt("trainedSteps", 0)
        recentLoss = root.optDouble("recentLoss", 0.22)
        lastBoostPoints = root.optInt("lastBoostPoints", 0)
        lastCapturePath = root.optString("lastCapturePath", "").ifBlank { null }
        b3 = root.optDouble("b3", b3)
        root.optJSONArray("w3")?.let { arr ->
            for (i in 0 until min(HIDDEN2_DIM, arr.length())) w3[i] = arr.optDouble(i, w3[i])
        }
        root.optJSONArray("b2")?.let { arr ->
            for (i in 0 until min(HIDDEN2_DIM, arr.length())) b2[i] = arr.optDouble(i, b2[i])
        }
        root.optJSONArray("b1")?.let { arr ->
            for (i in 0 until min(HIDDEN1_DIM, arr.length())) b1[i] = arr.optDouble(i, b1[i])
        }
        root.optJSONArray("w2")?.let { rows ->
            for (i in 0 until min(HIDDEN2_DIM, rows.length())) {
                val r = rows.optJSONArray(i) ?: continue
                for (j in 0 until min(HIDDEN1_DIM, r.length())) w2[i][j] = r.optDouble(j, w2[i][j])
            }
        }
        root.optJSONArray("w1")?.let { rows ->
            for (i in 0 until min(HIDDEN1_DIM, rows.length())) {
                val r = rows.optJSONArray(i) ?: continue
                for (j in 0 until min(FEATURE_DIM, r.length())) w1[i][j] = r.optDouble(j, w1[i][j])
            }
        }
    }

    private fun saveDatasetLocked(file: File) {
        val arr = JSONArray()
        for (s in samples) {
            arr.put(JSONObject().apply {
                put("id", s.id)
                put("timestampMs", s.timestampMs)
                put("fingerprint", s.fingerprint)
                put("quickTypeLabel", s.quickTypeLabel)
                put("cargoLabel", s.cargoLabel)
                put("priceWon", s.priceWon ?: JSONObject.NULL)
                put("imagePath", s.imagePath ?: "")
                put("label", s.label)
                put("visualTealRatio", s.visualTealRatio.toDouble())
                put("visualSharpness", s.visualSharpness.toDouble())
                put("predictedProb", s.predictedProb)
                put("features", JSONArray().apply { s.features.forEach { put(it) } })
            })
        }
        file.writeText(arr.toString(), Charsets.UTF_8)
    }

    private fun loadDatasetLocked(file: File) {
        if (!file.exists()) return
        val arr = JSONArray(file.readText(Charsets.UTF_8))
        samples.clear()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val fArr = o.optJSONArray("features") ?: continue
            if (fArr.length() != FEATURE_DIM) continue
            val feats = DoubleArray(FEATURE_DIM) { idx -> fArr.optDouble(idx, 0.0) }
            samples.add(
                CaptureSampleRecord(
                    id = o.optString("id", "cap_$i"),
                    timestampMs = o.optLong("timestampMs", 0L),
                    fingerprint = o.optString("fingerprint", ""),
                    quickTypeLabel = o.optString("quickTypeLabel", ""),
                    cargoLabel = o.optString("cargoLabel", ""),
                    priceWon = if (o.isNull("priceWon")) null else o.optInt("priceWon"),
                    imagePath = o.optString("imagePath", "").ifBlank { null },
                    features = feats,
                    label = o.optDouble("label", 1.0),
                    visualTealRatio = o.optDouble("visualTealRatio", 0.22).toFloat(),
                    visualSharpness = o.optDouble("visualSharpness", 0.72).toFloat(),
                    predictedProb = o.optDouble("predictedProb", 0.85)
                )
            )
        }
    }
}
