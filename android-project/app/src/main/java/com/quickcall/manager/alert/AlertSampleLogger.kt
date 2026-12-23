package com.quickcall.manager.alert

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 기능명세 v1.0 Section 8 — 온디바이스 비공개 표본 로거.
 *
 * - 외부 전송 없음 (기기 앱 내부 전용 파일 alert_samples_v1.json 에만 저장)
 * - 30일 보존 후 자동 만료 정리
 * - I/O 실패 시 앱 동작에 절대 영향을 주지 않도록 안전 예외 격리
 * - 50건 이상 누적 시 임계치 조정 "제안"만 산출 (자동 적용 금지)
 */
object AlertSampleLogger {

    private const val FILE_NAME = "alert_samples_v1.json"
    private const val RETENTION_MS = 30L * 24L * 60L * 60L * 1000L
    private const val MAX_RECORDS = 1500
    const val PROPOSAL_MIN_SAMPLES = 50

    data class SampleEntry(
        val timestampMs: Long,
        val category: String,
        val fingerprint: String,
        val priceWon: Int?,
        val confidenceScore: Int,
        val confidenceGrade: String,
        val outputMode: String,
        val reasonCode: String,
        val source: String
    )

    data class ThresholdProposal(
        val sampleCount: Int,
        val isReady: Boolean,
        val suggestedHighThreshold: Int,
        val suggestedMidThreshold: Int,
        val summaryKo: String
    )

    private val lock = Any()
    private val inMemoryCache = mutableListOf<SampleEntry>()
    private var loadedFromDisk = false

    fun record(context: Context?, entry: SampleEntry) {
        synchronized(lock) {
            if (context != null && !loadedFromDisk) {
                loadFromDiskLocked(context)
            }
            inMemoryCache.add(entry)
            pruneLocked(entry.timestampMs)
            if (context != null) {
                persistLocked(context)
            }
        }
    }

    fun getAllSamples(context: Context? = null, nowMs: Long = System.currentTimeMillis()): List<SampleEntry> {
        synchronized(lock) {
            if (context != null && !loadedFromDisk) {
                loadFromDiskLocked(context)
            }
            pruneLocked(nowMs)
            return inMemoryCache.toList()
        }
    }

    fun exportJson(context: Context? = null, nowMs: Long = System.currentTimeMillis()): String {
        val list = getAllSamples(context, nowMs)
        val arr = JSONArray()
        for (item in list) {
            arr.put(
                JSONObject().apply {
                    put("timestampMs", item.timestampMs)
                    put("category", item.category)
                    put("fingerprint", item.fingerprint)
                    put("priceWon", item.priceWon ?: JSONObject.NULL)
                    put("confidenceScore", item.confidenceScore)
                    put("confidenceGrade", item.confidenceGrade)
                    put("outputMode", item.outputMode)
                    put("reasonCode", item.reasonCode)
                    put("source", item.source)
                }
            )
        }
        return arr.toString(2)
    }

    fun clearAll(context: Context? = null) {
        synchronized(lock) {
            inMemoryCache.clear()
            loadedFromDisk = true
            if (context != null) {
                try {
                    File(context.filesDir, FILE_NAME).delete()
                } catch (_: Exception) {
                }
            }
        }
    }

    /**
     * 50건 이상 표본이 누적된 경우에만 임계치 조정 "제안"을 계산한다.
     * 반환된 제안값은 절대 AlertFilterGate에 자동 적용되지 않는다.
     */
    fun computeThresholdProposal(
        context: Context? = null,
        nowMs: Long = System.currentTimeMillis()
    ): ThresholdProposal {
        val list = getAllSamples(context, nowMs)
        val count = list.size
        if (count < PROPOSAL_MIN_SAMPLES) {
            return ThresholdProposal(
                sampleCount = count,
                isReady = false,
                suggestedHighThreshold = AlertFilterGate.CONFIDENCE_HIGH_THRESHOLD,
                suggestedMidThreshold = AlertFilterGate.CONFIDENCE_MID_THRESHOLD,
                summaryKo = "표본 ${count}/${PROPOSAL_MIN_SAMPLES}건 — ${PROPOSAL_MIN_SAMPLES}건 누적 후 제안 산출 (자동 적용 안 함)"
            )
        }
        val lowRatio = list.count { it.confidenceScore < AlertFilterGate.CONFIDENCE_MID_THRESHOLD }.toDouble() / count
        val midRatio = list.count {
            it.confidenceScore in AlertFilterGate.CONFIDENCE_MID_THRESHOLD until AlertFilterGate.CONFIDENCE_HIGH_THRESHOLD
        }.toDouble() / count

        val suggestedHigh = when {
            midRatio > 0.35 -> 80
            lowRatio > 0.25 -> 88
            else -> AlertFilterGate.CONFIDENCE_HIGH_THRESHOLD
        }
        val suggestedMid = when {
            lowRatio > 0.30 -> 55
            else -> AlertFilterGate.CONFIDENCE_MID_THRESHOLD
        }
        return ThresholdProposal(
            sampleCount = count,
            isReady = true,
            suggestedHighThreshold = suggestedHigh,
            suggestedMidThreshold = suggestedMid,
            summaryKo = "표본 ${count}건 분석 제안: 높음 ${suggestedHigh}점 / 중간 ${suggestedMid}점 (사용자 확인 전 자동 적용 안 함)"
        )
    }

    private fun pruneLocked(nowMs: Long) {
        val cutoff = nowMs - RETENTION_MS
        inMemoryCache.removeAll { it.timestampMs < cutoff }
        if (inMemoryCache.size > MAX_RECORDS) {
            val drop = inMemoryCache.size - MAX_RECORDS
            repeat(drop) { inMemoryCache.removeAt(0) }
        }
    }

    private fun loadFromDiskLocked(context: Context) {
        loadedFromDisk = true
        try {
            val file = File(context.filesDir, FILE_NAME)
            if (!file.exists()) return
            val raw = file.readText(Charsets.UTF_8)
            val arr = JSONArray(raw)
            inMemoryCache.clear()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                inMemoryCache.add(
                    SampleEntry(
                        timestampMs = o.optLong("timestampMs", 0L),
                        category = o.optString("category", ""),
                        fingerprint = o.optString("fingerprint", ""),
                        priceWon = if (o.isNull("priceWon")) null else o.optInt("priceWon"),
                        confidenceScore = o.optInt("confidenceScore", 0),
                        confidenceGrade = o.optString("confidenceGrade", ""),
                        outputMode = o.optString("outputMode", ""),
                        reasonCode = o.optString("reasonCode", ""),
                        source = o.optString("source", "")
                    )
                )
            }
        } catch (_: Exception) {
        }
    }

    private fun persistLocked(context: Context) {
        try {
            val arr = JSONArray()
            for (item in inMemoryCache) {
                arr.put(
                    JSONObject().apply {
                        put("timestampMs", item.timestampMs)
                        put("category", item.category)
                        put("fingerprint", item.fingerprint)
                        put("priceWon", item.priceWon ?: JSONObject.NULL)
                        put("confidenceScore", item.confidenceScore)
                        put("confidenceGrade", item.confidenceGrade)
                        put("outputMode", item.outputMode)
                        put("reasonCode", item.reasonCode)
                        put("source", item.source)
                    }
                )
            }
            val file = File(context.filesDir, FILE_NAME)
            file.writeText(arr.toString(), Charsets.UTF_8)
        } catch (_: Exception) {
        }
    }
}
