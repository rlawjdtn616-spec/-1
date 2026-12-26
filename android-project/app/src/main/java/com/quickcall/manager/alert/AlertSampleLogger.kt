package com.quickcall.manager.alert

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 기능명세 v2.7.0 — 온디바이스 비공개 정밀 판정·걸러짐 표본 로거.
 *
 * - 외부 전송 없음 (기기 앱 내부 전용 파일 alert_samples_v1.json 에만 저장)
 * - 30일 보존 후 자동 만료 정리 (최대 1,500건 누적)
 * - 5대 분류체계(긴급/확인/소액/불확실/걸러짐) 및 직관적 한글 사유 사전 제공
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
        val source: String,
        val detail: String = ""
    )

    data class ThresholdProposal(
        val sampleCount: Int,
        val isReady: Boolean,
        val suggestedHighThreshold: Int,
        val suggestedMidThreshold: Int,
        val summaryKo: String
    )

    data class FilteredReasonStat(
        val reasonCode: String,
        val reasonKo: String,
        val count: Int,
        val lastPriceWon: Int?,
        val lastTimeMs: Long
    )

    data class ClassificationStats(
        val totalEvaluated: Int,
        val urgentCount: Int,
        val confirmCount: Int,
        val microCount: Int,
        val unverifiedCount: Int,
        val filteredCount: Int,
        val filteredReasons: List<FilteredReasonStat>
    )

    private data class ReasonAcc(
        var count: Int,
        var lastPrice: Int?,
        var lastTime: Long,
        var lastDetail: String
    )

    private val CATEGORY_LABELS_KO = mapOf(
        "URGENT" to "긴급 오더",
        "CONFIRM" to "확인 알림",
        "CHECK" to "확인 알림",
        "MICRO" to "소액 퀵",
        "SMALL_PRICE" to "소액 퀵",
        "UNVERIFIED" to "불확실(무음)",
        "FILTERED" to "걸러진 알림"
    )

    private val REASON_LABELS_KO = mapOf(
        "PASS" to "정상 통과 · 모든 감지 조건 충족",
        "MID_CONF" to "중간 신뢰도(60~84%) · 오탐 방지용 배너+진동만 출력",
        "LOW_CONF" to "낮은 신뢰도(60% 미만) · 소리 차단 후 불확실(무음) 배너만 표시",
        "DUP_ORDER" to "동일 오더 중복 감지(180초 억제) · 같은 오더 재울림 차단",
        "SCROLL_UNSTABLE" to "화면 스크롤 이동 중 · 흔들림 안정화 대기",
        "FRAME_UNSTABLE" to "연속 프레임 검증 미완료 · 오인식 방지 대기",
        "BURST_MODE" to "폭주 요약 모드 · 다량 오더 수신으로 알림음 생략(진동/배너)",
        "SOUND_SKIPPED_BY_PRIORITY" to "긴급 오디오 우선권(F4) · 긴급 경보음 재생 중 보조음 생략",
        "TRANSITION_GUARD" to "화면 전환 직후(0.7초) · 잔상 오감지 보호 구간",
        "WARMUP_GUARD" to "서비스 시작 직후(5초) · 초기 워밍업 보호 구간",
        "URGENT_FLOOD_GUARD" to "긴급 폭주 방지 · 짧은 간격 재발령/상한 초과 차단",
        "CHECK_FLOOD_GUARD" to "확인 폭주 방지 · 짧은 간격 확인알람 반복 차단",
        "SMALL_PRICE_FLOOD_GUARD" to "소액 폭주 방지 · 짧은 간격 소액알람 반복 차단",
        "UNVERIFIED_FLOOD_GUARD" to "불확실 폭주 방지 · 저신뢰 배너 연발 차단",
        "CATEGORY_COOLDOWN" to "카테고리 쿨타임 적용 중 · 설정된 재알림 대기 시간",
        "URGENT_GUARD" to "긴급 폭주/쿨타임 보호 · 무음 배너만 유지",
        "BLACKLIST_BLOCKED" to "제외 키워드(블랙리스트) 감지 · 알림 및 자동터치 차단",
        "BELOW_MIN_PRICE" to "기준단가 미달 · 설정 최소금액보다 낮아 긴급/터치 제외",
        "NON_QUICK_SERVICE" to "비퀵 서비스(택시·대리 등) · 퀵 오더가 아니므로 제외",
        "ASSIGNED_SCREEN" to "배정 완료/내 오더 화면 · 이미 수락된 오더 중복 알림 차단",
        "POPUP_BLOCKED" to "안내 팝업 가림 감지 · 오터치 방지를 위해 차단",
        "NO_ACCEPT_BUTTON" to "수락 버튼 없음(상세보기/정보카드) · 자동터치 대상 제외",
        "CATEGORY_DISABLED" to "알람 스위치 꺼짐 · 사용자가 해당 카테고리 알림 비활성화",
        "APP_EXCLUDED" to "대상 앱 제외 · 허용 목록에 없는 앱 화면이므로 무시",
        "SCREEN_OFF_SMALL_DISABLED" to "화면 꺼짐 소액 차단 · 꺼진 화면에서 소액 알림 꺼짐 설정",
        "CONDITION_MISMATCH" to "유형·크기 조건 불일치 · 선택된 퀵/물품 크기 외 오더"
    )

    private val OUTPUT_MODE_LABELS_KO = mapOf(
        "NORMAL" to "정상 출력(배너+알림음)",
        "BANNER_VIBRATE" to "배너+진동(음 생략)",
        "BANNER_AND_VIBRATE_ONLY" to "배너+진동(음 생략)",
        "SILENT_UNCERTAIN" to "불확실 무음 배너",
        "SILENT_UNCERTAIN_BANNER" to "불확실 무음 배너",
        "COOLDOWN_OR_FLOOD_SILENT" to "쿨타임·폭주 무음 유지",
        "SUPPRESSED" to "차단·걸러짐(미출력)",
        "FILTERED_OUT" to "차단·걸러짐(미출력)"
    )

    fun categoryLabelKo(category: String): String =
        CATEGORY_LABELS_KO[category] ?: category

    fun reasonLabelKo(reasonCode: String, detail: String = ""): String {
        val base = REASON_LABELS_KO[reasonCode]
        return when {
            base != null && detail.isNotBlank() -> "$base ($detail)"
            base != null -> base
            detail.isNotBlank() -> detail
            reasonCode.isNotBlank() -> reasonCode
            else -> "기타 필터 기준"
        }
    }

    fun outputModeLabelKo(outputMode: String): String =
        OUTPUT_MODE_LABELS_KO[outputMode] ?: outputMode

    fun isFiltered(entry: SampleEntry): Boolean {
        if (entry.category == "FILTERED") return true
        if (entry.outputMode == "SUPPRESSED" ||
            entry.outputMode == "FILTERED_OUT" ||
            entry.outputMode == "COOLDOWN_OR_FLOOD_SILENT"
        ) {
            return true
        }
        val r = entry.reasonCode
        return r.contains("FLOOD_GUARD") ||
            r.contains("COOLDOWN") ||
            r.contains("BLOCKED") ||
            r == "DUP_ORDER" ||
            r == "NON_QUICK_SERVICE" ||
            r == "BELOW_MIN_PRICE" ||
            r == "ASSIGNED_SCREEN" ||
            r == "APP_EXCLUDED" ||
            r == "CATEGORY_DISABLED" ||
            r == "CONDITION_MISMATCH" ||
            r == "NO_ACCEPT_BUTTON" ||
            r == "SCREEN_OFF_SMALL_DISABLED"
    }

    private val lock = Any()
    private val inMemoryCache = mutableListOf<SampleEntry>()
    private var loadedFromDisk = false
    private val lastFilteredRecordedAt = HashMap<String, Long>()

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

    /**
     * 걸러진 알림(미발령/차단)을 동일 사유+핑거프린트 기준 8초 디듀프 후 누적 기록한다.
     */
    fun recordFiltered(
        context: Context?,
        fingerprint: String,
        priceWon: Int?,
        confidenceScore: Int,
        reasonCode: String,
        source: String,
        detail: String = ""
    ) {
        val now = System.currentTimeMillis()
        val key = "$reasonCode|$fingerprint"
        synchronized(lock) {
            val prev = lastFilteredRecordedAt[key] ?: 0L
            if (now - prev < 8_000L) return
            lastFilteredRecordedAt[key] = now
            if (lastFilteredRecordedAt.size > 200) {
                val cutoff = now - 60_000L
                lastFilteredRecordedAt.entries.removeAll { it.value < cutoff }
            }
        }
        val grade = when {
            confidenceScore >= 85 -> "인식"
            confidenceScore >= 60 -> "중간"
            else -> "낮음"
        }
        record(
            context,
            SampleEntry(
                timestampMs = now,
                category = "FILTERED",
                fingerprint = fingerprint,
                priceWon = priceWon,
                confidenceScore = confidenceScore,
                confidenceGrade = grade,
                outputMode = "FILTERED_OUT",
                reasonCode = reasonCode,
                source = source,
                detail = detail
            )
        )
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

    fun computeClassificationStats(
        context: Context? = null,
        nowMs: Long = System.currentTimeMillis()
    ): ClassificationStats {
        val list = getAllSamples(context, nowMs)
        var urgent = 0
        var confirm = 0
        var micro = 0
        var unverified = 0
        var filtered = 0

        val reasonMap = LinkedHashMap<String, ReasonAcc>()

        for (item in list) {
            if (isFiltered(item)) {
                filtered++
                val acc = reasonMap[item.reasonCode]
                if (acc != null) {
                    acc.count++
                    if (item.timestampMs >= acc.lastTime) {
                        acc.lastTime = item.timestampMs
                        acc.lastPrice = item.priceWon
                        if (item.detail.isNotBlank()) acc.lastDetail = item.detail
                    }
                } else {
                    reasonMap[item.reasonCode] = ReasonAcc(1, item.priceWon, item.timestampMs, item.detail)
                }
            } else {
                when (item.category) {
                    "URGENT" -> urgent++
                    "CONFIRM", "CHECK" -> confirm++
                    "MICRO", "SMALL_PRICE" -> micro++
                    "UNVERIFIED" -> unverified++
                    else -> filtered++
                }
            }
        }

        val sortedReasons = reasonMap.entries
            .map { (code, acc) ->
                FilteredReasonStat(
                    reasonCode = code,
                    reasonKo = reasonLabelKo(code, acc.lastDetail),
                    count = acc.count,
                    lastPriceWon = acc.lastPrice,
                    lastTimeMs = acc.lastTime
                )
            }
            .sortedByDescending { it.count }

        return ClassificationStats(
            totalEvaluated = list.size,
            urgentCount = urgent,
            confirmCount = confirm,
            microCount = micro,
            unverifiedCount = unverified,
            filteredCount = filtered,
            filteredReasons = sortedReasons
        )
    }

    fun buildFilteredReasonsSummaryKo(context: Context? = null): String {
        val stats = computeClassificationStats(context)
        if (stats.filteredReasons.isEmpty()) {
            return "걸러진 알림 없음 · 차단/억제된 오더가 발생하면 사유별로 자동 분류됩니다."
        }
        val fmt = SimpleDateFormat("HH:mm", Locale.KOREA)
        return stats.filteredReasons.take(5).joinToString("\n") { r ->
            val priceStr = r.lastPriceWon?.let { " · 최근 ${String.format(Locale.KOREA, "%,d원", it)}" } ?: ""
            val tStr = if (r.lastTimeMs > 0L) " (${fmt.format(Date(r.lastTimeMs))})" else ""
            "• [${r.count}건] ${r.reasonKo}$priceStr$tStr"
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
                    put("categoryKo", categoryLabelKo(item.category))
                    put("isFiltered", isFiltered(item))
                    put("fingerprint", item.fingerprint)
                    put("priceWon", item.priceWon ?: JSONObject.NULL)
                    put("confidenceScore", item.confidenceScore)
                    put("confidenceGrade", item.confidenceGrade)
                    put("outputMode", item.outputMode)
                    put("outputModeKo", outputModeLabelKo(item.outputMode))
                    put("reasonCode", item.reasonCode)
                    put("reasonKo", reasonLabelKo(item.reasonCode, item.detail))
                    put("detail", item.detail)
                    put("source", item.source)
                }
            )
        }
        return arr.toString(2)
    }

    fun clearAll(context: Context? = null) {
        synchronized(lock) {
            inMemoryCache.clear()
            lastFilteredRecordedAt.clear()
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
                        source = o.optString("source", ""),
                        detail = o.optString("detail", "")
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
                        put("detail", item.detail)
                    }
                )
            }
            val file = File(context.filesDir, FILE_NAME)
            file.writeText(arr.toString(), Charsets.UTF_8)
        } catch (_: Exception) {
        }
    }
}
