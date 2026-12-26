package com.quickcall.manager.alert

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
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
 * 퀵콜 매니저 온디바이스 퀵오더 자동 캡처 · 휴대폰 갤러리 저장(MediaStore) · 딥러닝 분석 리포트 엔진 (v2.7.0)
 *
 * - 외부 서버 통신 0%: 모든 캡처 이미지 저장, 시각 특징 추출, 3계층 신경망(16 → 12 → 8 → 1)
 *   순전파/역전파 학습, 경험 리플레이(Experience Replay)가 스마트폰 내부에서만 수행된다.
 * - 실제 휴대폰 갤러리 연동: saveToGallery=true 시 Android 10+(API 29+) MediaStore를 통해
 *   권한 팝업 없이 `Pictures/QuickCall_Orders` 앨범에 JPEG 원본을 자동 저장하고,
 *   Android 9 이하는 공개 Pictures 폴더 + MediaScannerConnection으로 갤러리에 즉시 노출한다.
 * - 정교한 분석 파일(JSON / 엑셀 호환 UTF-8 BOM CSV)을 Downloads 폴더에 직접 저장한다.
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
    const val GALLERY_ALBUM_NAME = "QuickCall_Orders"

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
        val label: Double, // 1.0 = 유효 오더, 0.0 = 오탐/불확실
        val visualTealRatio: Float,
        val visualSharpness: Float,
        val predictedProb: Double,
        val category: String = "URGENT",
        val priceSourceLabel: String = "수락버튼 단가",
        val galleryPath: String? = null,
        val outcomeReason: String = ""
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
        val totalLifetimeCaptured: Int = 0,
        val gallerySavedCount: Int = 0,
        val positiveCount: Int = 0,
        val negativeCount: Int = 0,
        val trainedSteps: Int = 0,
        val estimatedAccuracyPct: Int = 82,
        val recentLoss: Double = 0.24,
        val lastBoostPoints: Int = 0,
        val lastCapturePath: String? = null,
        val lastGalleryPath: String? = null,
        val categoryCounts: Map<String, Int> = emptyMap()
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
    private var totalLifetimeCaptured = 0
    private var gallerySavedCount = 0
    private var lastCapturePath: String? = null
    private var lastGalleryPath: String? = null
    private val categoryCounts = LinkedHashMap<String, Int>().apply {
        put("URGENT", 0)
        put("CONFIRM", 0)
        put("MICRO", 0)
        put("UNVERIFIED", 0)
    }
    private val samples = ArrayList<CaptureSampleRecord>()

    init {
        initDeterministicWeightsLocked()
    }

    private fun initDeterministicWeightsLocked() {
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

    fun ensureLoaded(context: Context) {
        synchronized(lock) {
            if (initialized) return
            initialized = true
            try {
                loadWeightsLocked(File(context.filesDir, WEIGHTS_FILE_NAME))
                loadDatasetLocked(File(context.filesDir, DATASET_FILE_NAME))
                if (totalLifetimeCaptured < samples.size) {
                    totalLifetimeCaptured = samples.size
                }
            } catch (_: Exception) {
            }
        }
    }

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

                if (g >= 110 && g <= 220 && b >= 100 && b <= 205 && (g - r) >= 24 && (b - r) >= 14) {
                    tealCount++
                }
                if (y >= 205 && abs(r - g) < 22 && abs(g - b) < 22) {
                    lightCardCount++
                }
                if (r >= 185 && g <= 120 && b <= 110 && (r - g) >= 65) {
                    redAmberCount++
                }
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

        return doubleArrayOf(
            hasValidPrice,
            normalizedPriceLog,
            priceSourceStrength,
            if (input.hasLiteralQuickBadge) 1.0 else 0.2,
            quickTypeStrength,
            cargoPresent,
            buttonScore,
            singleScreenScore,
            cleanRowScore,
            stabilityScore,
            input.visual.tealAcceptColorRatio.toDouble(),
            input.visual.cardWhiteLuminanceRatio.toDouble(),
            input.visual.badgeRedAmberRatio.toDouble(),
            input.visual.badgeBlueCyanRatio.toDouble(),
            input.visual.edgeSharpness.toDouble(),
            sourceCrossCheck
        )
    }

    fun predictAndCalibrate(
        baseConfidenceScore: Int,
        input: OrderFeatureInput
    ): PredictionResult {
        synchronized(lock) {
            val x = buildFeatureVector(input)
            val prob = forwardLocked(x).output
            val similarity = computePositiveCentroidSimilarityLocked(x)
            val sampleCount = samples.size

            val maturity = min(1.0, 0.20 + sampleCount * 0.06)
            val combinedNeural = (prob * 0.72 + similarity * 0.28).coerceIn(0.0, 1.0)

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
     * 퀵 오더 카드가 표출될 때 내부 캡처 + 실제 휴대폰 갤러리(MediaStore) 자동 저장 + 온디바이스 딥러닝 수행.
     */
    fun recordAndLearnUrgentCapture(
        context: Context?,
        fingerprint: String,
        input: OrderFeatureInput,
        capturedBitmap: Bitmap?,
        isTruePositiveLabel: Boolean = true,
        category: String = "URGENT",
        saveToGallery: Boolean = true,
        outcomeReason: String = ""
    ): EngineStats {
        if (context != null) {
            ensureLoaded(context)
        }
        val normalizedCat = when (category) {
            "CHECK", "CONFIRM" -> "CONFIRM"
            "SMALL_PRICE", "MICRO" -> "MICRO"
            "UNVERIFIED" -> "UNVERIFIED"
            else -> "URGENT"
        }
        val visual = if (capturedBitmap != null) {
            extractVisualFeatures(capturedBitmap)
        } else {
            input.visual
        }
        val enrichedInput = input.copy(visual = visual)
        val imagePath = if (context != null && capturedBitmap != null) {
            saveCaptureBitmap(context, capturedBitmap, fingerprint, normalizedCat)
        } else {
            null
        }
        val savedGalleryPath = if (context != null && capturedBitmap != null && saveToGallery) {
            saveBitmapToGallery(context, capturedBitmap, normalizedCat, enrichedInput.priceWon)
        } else {
            null
        }

        synchronized(lock) {
            val x = buildFeatureVector(enrichedInput)
            val label = if (normalizedCat == "UNVERIFIED") 0.0 else if (isTruePositiveLabel) 1.0 else 0.0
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
                predictedProb = beforeProb,
                category = normalizedCat,
                priceSourceLabel = enrichedInput.priceSourceLabel.ifBlank { "수락버튼 단가" },
                galleryPath = savedGalleryPath,
                outcomeReason = outcomeReason.ifBlank { AlertSampleLogger.categoryLabelKo(normalizedCat) }
            )

            val existingIdx = samples.indexOfLast { it.fingerprint == fingerprint }
            if (existingIdx >= 0) {
                samples[existingIdx] = record
            } else {
                samples.add(record)
                totalLifetimeCaptured += 1
                categoryCounts[normalizedCat] = (categoryCounts[normalizedCat] ?: 0) + 1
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
            if (savedGalleryPath != null) {
                gallerySavedCount += 1
                lastGalleryPath = savedGalleryPath
            }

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
     * 실제 휴대폰 갤러리(`Pictures/QuickCall_Orders`)에 캡처 JPEG를 자동 저장한다.
     * - Android 10+(Q): MediaStore Scoped Storage (별도 저장소 권한 팝업 없이 즉시 저장)
     * - Android 9 이하: 공용 Pictures 폴더 + MediaScannerConnection 즉시 색인
     */
    fun saveBitmapToGallery(
        context: Context,
        bitmap: Bitmap,
        category: String,
        priceWon: Int?
    ): String? {
        return try {
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
            val priceTag = priceWon?.takeIf { it > 0 }?.toString() ?: "0"
            val fileName = "quickcall_${category}_${stamp}_${priceTag}.jpg"
            val relativePath = "${Environment.DIRECTORY_PICTURES}/$GALLERY_ALBUM_NAME"

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    put(MediaStore.Images.Media.RELATIVE_PATH, relativePath)
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val collection: Uri = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                val itemUri = resolver.insert(collection, values) ?: return null
                val savedOk = resolver.openOutputStream(itemUri)?.use { out ->
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)
                } ?: false
                if (!savedOk) {
                    resolver.delete(itemUri, null, null)
                    return null
                }
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(itemUri, values, null, null)
                "$relativePath/$fileName"
            } else {
                @Suppress("DEPRECATION")
                val pubDir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                    GALLERY_ALBUM_NAME
                )
                if (!pubDir.exists()) pubDir.mkdirs()
                val outFile = File(pubDir, fileName)
                FileOutputStream(outFile).use { out ->
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)
                }
                MediaScannerConnection.scanFile(
                    context,
                    arrayOf(outFile.absolutePath),
                    arrayOf("image/jpeg"),
                    null
                )
                "$relativePath/$fileName"
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * 분석 파일(JSON / CSV)을 휴대폰 Downloads 폴더에 직접 저장하고 표시용 경로를 반환한다.
     */
    fun saveTextToDownloads(
        context: Context,
        fileName: String,
        mimeType: String,
        content: String
    ): Pair<Uri?, String?> {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, mimeType)
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                if (uri != null) {
                    resolver.openOutputStream(uri)?.use { out ->
                        out.write(content.toByteArray(Charsets.UTF_8))
                    }
                    values.clear()
                    values.put(MediaStore.Downloads.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                    return uri to "Downloads/$fileName"
                }
            }
            val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
            if (!dir.exists()) dir.mkdirs()
            val file = File(dir, fileName)
            file.writeText(content, Charsets.UTF_8)
            Uri.fromFile(file) to file.absolutePath
        } catch (_: Exception) {
            null to null
        }
    }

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

    fun getStats(context: Context? = null): EngineStats {
        if (context != null) ensureLoaded(context)
        return synchronized(lock) { buildStatsLocked() }
    }

    fun getRecentSamples(limit: Int = 20): List<CaptureSampleRecord> = synchronized(lock) {
        samples.takeLast(limit).reversed()
    }

    /**
     * 온디바이스 딥러닝 가중치, 앱 내부 캡처, 누적 통계 및 판정 로그를 초기화한다.
     * (주의: 실제 휴대폰 갤러리 `Pictures/QuickCall_Orders` 원본 사진은 안전하게 보존된다.)
     */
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
            totalLifetimeCaptured = 0
            gallerySavedCount = 0
            lastCapturePath = null
            lastGalleryPath = null
            categoryCounts["URGENT"] = 0
            categoryCounts["CONFIRM"] = 0
            categoryCounts["MICRO"] = 0
            categoryCounts["UNVERIFIED"] = 0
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

    /**
     * 시뮬레이터와 1:1 동일한 전문 JSON 분석 리포트를 생성한다.
     */
    fun buildProfessionalAnalyticsReportJson(context: Context, appVersion: String): String {
        ensureLoaded(context)
        val snap = getStats()
        val evalLogs = AlertSampleLogger.getAllSamples(context)
        val clsStats = AlertSampleLogger.computeClassificationStats(context)
        val proposal = AlertSampleLogger.computeThresholdProposal(context)
        val isoFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSZ", Locale.US)
        val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.KOREA)

        val avgTeal = synchronized(lock) {
            if (samples.isEmpty()) 0 else ((samples.map { it.visualTealRatio }.average()) * 100).roundToInt()
        }
        val avgSharp = synchronized(lock) {
            if (samples.isEmpty()) 0 else ((samples.map { it.visualSharpness }.average()) * 100).roundToInt()
        }

        val root = JSONObject().apply {
            put("schemaVersion", "2.7.0")
            put("appVersion", appVersion)
            put("generatedAt", isoFmt.format(Date()))
            put("environment", "ANDROID_DEVICE_ON_DEVICE")
            put("privacy", "외부 서버 전송 0% · 기기 내부 전용 저장소 + 사용자 갤러리(Pictures/$GALLERY_ALBUM_NAME)")
            put("model", JSONObject().apply {
                put("architecture", "MLP 16 -> 12 -> 8 -> 1 (LeakyReLU + BCE + L2 + Experience Replay)")
                put("estimatedAccuracyPct", snap.estimatedAccuracyPct)
                put("recentLoss", String.format(Locale.US, "%.4f", snap.recentLoss).toDouble())
                put("trainedSteps", snap.trainedSteps)
                put("lastBoostPoints", snap.lastBoostPoints)
                put("totalLifetimeCaptured", snap.totalLifetimeCaptured)
                put("storedCaptureCount", snap.capturedCount)
                put("gallerySavedCount", snap.gallerySavedCount)
                put("lastGalleryPath", snap.lastGalleryPath ?: JSONObject.NULL)
                put("positiveCount", snap.positiveCount)
                put("negativeCount", snap.negativeCount)
                put("avgTealAcceptButtonPct", avgTeal)
                put("avgImageSharpnessPct", avgSharp)
            })
            put("classificationSummary", JSONObject().apply {
                put("totalEvaluated", clsStats.totalEvaluated)
                put("urgentCount", clsStats.urgentCount)
                put("confirmCount", clsStats.confirmCount)
                put("microCount", clsStats.microCount)
                put("unverifiedCount", clsStats.unverifiedCount)
                put("filteredTotal", clsStats.filteredCount)
                put("cumulativeDlCategoryCounts", JSONObject().apply {
                    snap.categoryCounts.forEach { (k, v) -> put(k, v) }
                })
                put("filteredReasons", JSONArray().apply {
                    for (r in clsStats.filteredReasons) {
                        put(JSONObject().apply {
                            put("reasonCode", r.reasonCode)
                            put("reasonKo", r.reasonKo)
                            put("count", r.count)
                            put("lastPriceWon", r.lastPriceWon ?: JSONObject.NULL)
                            put("lastTime", if (r.lastTimeMs > 0L) timeFmt.format(Date(r.lastTimeMs)) else "")
                        })
                    }
                })
            })
            put("thresholdProposal", JSONObject().apply {
                put("sampleCount", proposal.sampleCount)
                put("minRequired", AlertSampleLogger.PROPOSAL_MIN_SAMPLES)
                put("ready", proposal.isReady)
                put("summaryKo", proposal.summaryKo)
            })
            put("capturedLearningSamples", JSONArray().apply {
                val recents = synchronized(lock) { samples.toList().reversed() }
                for (s in recents) {
                    put(JSONObject().apply {
                        put("id", s.id)
                        put("timestamp", timeFmt.format(Date(s.timestampMs)))
                        put("category", s.category)
                        put("categoryKo", AlertSampleLogger.categoryLabelKo(s.category))
                        put("quickTypeLabel", s.quickTypeLabel)
                        put("cargoLabel", s.cargoLabel)
                        put("priceWon", s.priceWon ?: JSONObject.NULL)
                        put("priceSourceLabel", s.priceSourceLabel)
                        put("gallerySaved", !s.galleryPath.isNullOrBlank())
                        put("galleryPath", s.galleryPath ?: "")
                        put("labelKo", if (s.label >= 0.5) "정확함(양성)" else "오탐(음성)")
                        put("predictedProbPct", (s.predictedProb * 100.0).roundToInt())
                        put("visualTealPct", (s.visualTealRatio * 100f).roundToInt())
                        put("visualSharpnessPct", (s.visualSharpness * 100f).roundToInt())
                        put("outcomeReason", s.outcomeReason)
                    })
                }
            })
            put("evaluatedAndFilteredLogs", JSONArray().apply {
                for (e in evalLogs.reversed()) {
                    put(JSONObject().apply {
                        put("time", timeFmt.format(Date(e.timestampMs)))
                        put("category", e.category)
                        put("categoryKo", AlertSampleLogger.categoryLabelKo(e.category))
                        put("isFiltered", AlertSampleLogger.isFiltered(e))
                        put("priceWon", e.priceWon ?: JSONObject.NULL)
                        put("confidenceScore", e.confidenceScore)
                        put("confidenceGrade", e.confidenceGrade)
                        put("outputMode", e.outputMode)
                        put("outputModeKo", AlertSampleLogger.outputModeLabelKo(e.outputMode))
                        put("reasonCode", e.reasonCode)
                        put("reasonKo", AlertSampleLogger.reasonLabelKo(e.reasonCode, e.detail))
                        put("detail", e.detail)
                        put("source", e.source)
                    })
                }
            })
        }
        return root.toString(2)
    }

    /**
     * 엑셀에서 바로 한글 깨짐 없이 열 수 있는 UTF-8 BOM CSV 분석 리포트를 생성한다.
     */
    fun buildProfessionalAnalyticsCsv(context: Context): String {
        ensureLoaded(context)
        fun esc(v: Any?): String {
            val s = v?.toString() ?: ""
            val escaped = s.replace("\"", "\"\"")
            return "\"$escaped\""
        }
        val timeFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.KOREA)
        val sb = StringBuilder()
        sb.append('\uFEFF')
        sb.append(
            listOf("기록구분", "시각", "분류", "걸러짐여부", "단가(원)", "신뢰도(%)", "등급", "출력모드", "사유코드", "직관적사유(한글)", "상세/경로", "출처")
                .joinToString(",") { esc(it) }
        ).append('\n')

        val evalLogs = AlertSampleLogger.getAllSamples(context).reversed()
        for (r in evalLogs) {
            sb.append(
                listOf(
                    "판정로그",
                    timeFmt.format(Date(r.timestampMs)),
                    AlertSampleLogger.categoryLabelKo(r.category),
                    if (AlertSampleLogger.isFiltered(r)) "걸러짐" else "통과",
                    r.priceWon ?: "",
                    r.confidenceScore,
                    r.confidenceGrade,
                    AlertSampleLogger.outputModeLabelKo(r.outputMode),
                    r.reasonCode,
                    AlertSampleLogger.reasonLabelKo(r.reasonCode, r.detail),
                    r.detail,
                    r.source
                ).joinToString(",") { esc(it) }
            ).append('\n')
        }
        val recents = synchronized(lock) { samples.toList().reversed() }
        for (s in recents) {
            sb.append(
                listOf(
                    "DL캡처",
                    timeFmt.format(Date(s.timestampMs)),
                    AlertSampleLogger.categoryLabelKo(s.category),
                    if (s.label >= 0.5) "양성학습" else "오탐보정",
                    s.priceWon ?: "",
                    (s.predictedProb * 100.0).roundToInt(),
                    if (s.label >= 0.5) "정확함" else "오탐",
                    if (!s.galleryPath.isNullOrBlank()) "갤러리저장" else "내부저장",
                    s.priceSourceLabel,
                    s.outcomeReason,
                    "${s.quickTypeLabel} ${s.cargoLabel} · ${s.galleryPath ?: s.imagePath ?: ""}",
                    "ON_DEVICE_DL"
                ).joinToString(",") { esc(it) }
            ).append('\n')
        }
        return sb.toString()
    }

    private fun getCaptureDirectory(context: Context): File {
        val base = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: context.filesDir
        return File(base, CAPTURE_DIR_NAME).apply {
            if (!exists()) mkdirs()
        }
    }

    private fun saveCaptureBitmap(
        context: Context,
        bitmap: Bitmap,
        fingerprint: String,
        category: String
    ): String? {
        return try {
            val dir = getCaptureDirectory(context)
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val safeFp = fingerprint.replace(Regex("[^a-zA-Z0-9_-]"), "").take(12).ifBlank { "order" }
            val file = File(dir, "${category.lowercase(Locale.US)}_${stamp}_${safeFp}.jpg")
            FileOutputStream(file).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 82, out)
            }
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
            for (j in 0 until FEATURE_DIM) sum += row[j] * x[j]
            h1Pre[i] = sum
            h1[i] = if (sum > 0.0) sum else 0.05 * sum
        }

        val h2Pre = DoubleArray(HIDDEN2_DIM)
        val h2 = DoubleArray(HIDDEN2_DIM)
        for (i in 0 until HIDDEN2_DIM) {
            var sum = b2[i]
            val row = w2[i]
            for (j in 0 until HIDDEN1_DIM) sum += row[j] * h1[j]
            h2Pre[i] = sum
            h2[i] = if (sum > 0.0) sum else 0.05 * sum
        }

        var logit = b3
        for (i in 0 until HIDDEN2_DIM) logit += w3[i] * h2[i]
        return ForwardCache(h1Pre, h1, h2Pre, h2, logit, sigmoid(logit))
    }

    private fun trainOneStepLocked(x: DoubleArray, target: Double): Double {
        val cache = forwardLocked(x)
        val eps = 1e-7
        val p = cache.output.coerceIn(eps, 1.0 - eps)
        val loss = -(target * ln(p) + (1.0 - target) * ln(1.0 - p))
        val dLogit = cache.output - target

        val dH2 = DoubleArray(HIDDEN2_DIM)
        for (i in 0 until HIDDEN2_DIM) {
            dH2[i] = dLogit * w3[i]
            w3[i] -= LEARNING_RATE * (dLogit * cache.h2[i] + L2_DECAY * w3[i])
        }
        b3 -= LEARNING_RATE * dLogit

        val dH1 = DoubleArray(HIDDEN1_DIM)
        for (i in 0 until HIDDEN2_DIM) {
            val delta2 = dH2[i] * (if (cache.h2Pre[i] > 0.0) 1.0 else 0.05)
            for (j in 0 until HIDDEN1_DIM) {
                dH1[j] += delta2 * w2[i][j]
                w2[i][j] -= LEARNING_RATE * (delta2 * cache.h1[j] + L2_DECAY * w2[i][j])
            }
            b2[i] -= LEARNING_RATE * delta2
        }

        for (i in 0 until HIDDEN1_DIM) {
            val delta1 = dH1[i] * (if (cache.h1Pre[i] > 0.0) 1.0 else 0.05)
            for (j in 0 until FEATURE_DIM) {
                w1[i][j] -= LEARNING_RATE * (delta1 * x[j] + L2_DECAY * w1[i][j])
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
            for (i in 0 until FEATURE_DIM) centroid[i] += s.features[i]
        }
        for (i in 0 until FEATURE_DIM) centroid[i] /= positives.size.toDouble()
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
            val pred = if (forwardLocked(s.features).output >= 0.5) 1.0 else 0.0
            if (pred == s.label) correct++
        }
        val empirical = correct.toDouble() / samples.size.toDouble()
        val blendWeight = min(0.85, samples.size / 12.0)
        return ((0.84 * (1.0 - blendWeight) + empirical * blendWeight) * 100.0).roundToInt().coerceIn(55, 99)
    }

    private fun buildStatsLocked(): EngineStats = EngineStats(
        capturedCount = samples.size,
        totalLifetimeCaptured = max(totalLifetimeCaptured, samples.size),
        gallerySavedCount = gallerySavedCount,
        positiveCount = samples.count { it.label >= 0.5 },
        negativeCount = samples.count { it.label < 0.5 },
        trainedSteps = trainedSteps,
        estimatedAccuracyPct = computeEstimatedAccuracyLocked(),
        recentLoss = recentLoss,
        lastBoostPoints = lastBoostPoints,
        lastCapturePath = lastCapturePath,
        lastGalleryPath = lastGalleryPath,
        categoryCounts = categoryCounts.toMap()
    )

    private fun saveWeightsLocked(file: File) {
        val catJson = JSONObject().apply {
            categoryCounts.forEach { (k, v) -> put(k, v) }
        }
        val root = JSONObject().apply {
            put("trainedSteps", trainedSteps)
            put("recentLoss", recentLoss)
            put("lastBoostPoints", lastBoostPoints)
            put("totalLifetimeCaptured", totalLifetimeCaptured)
            put("gallerySavedCount", gallerySavedCount)
            put("lastCapturePath", lastCapturePath ?: "")
            put("lastGalleryPath", lastGalleryPath ?: "")
            put("categoryCounts", catJson)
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
        totalLifetimeCaptured = root.optInt("totalLifetimeCaptured", 0)
        gallerySavedCount = root.optInt("gallerySavedCount", 0)
        lastCapturePath = root.optString("lastCapturePath", "").ifBlank { null }
        lastGalleryPath = root.optString("lastGalleryPath", "").ifBlank { null }
        root.optJSONObject("categoryCounts")?.let { cc ->
            for (key in listOf("URGENT", "CONFIRM", "MICRO", "UNVERIFIED")) {
                categoryCounts[key] = cc.optInt(key, categoryCounts[key] ?: 0)
            }
        }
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
                put("category", s.category)
                put("priceSourceLabel", s.priceSourceLabel)
                put("galleryPath", s.galleryPath ?: "")
                put("outcomeReason", s.outcomeReason)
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
                    predictedProb = o.optDouble("predictedProb", 0.85),
                    category = o.optString("category", "URGENT"),
                    priceSourceLabel = o.optString("priceSourceLabel", "수락버튼 단가"),
                    galleryPath = o.optString("galleryPath", "").ifBlank { null },
                    outcomeReason = o.optString("outcomeReason", "")
                )
            )
        }
    }
}
