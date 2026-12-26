package com.quickcall.manager.ocr

import java.security.MessageDigest
import java.util.LinkedHashMap

/**
 * 퀵콜 매니저 정밀 알람 엔진:
 * - 비퀵(도보·대리·화물·택배·용달·배달·한차) 및 자체 UI/알림/로그 텍스트 완전 차단
 * - 긴급알람(6,000원+ 무조건 또는 검색어 3가지+ 충족) 1회 발동 + 확인알람 1회 발동 (무한 반복 차단)
 * - 소액 퀵 알람(6,000원 미만 모든 금액: 100~5,999원 + 수락/수락하기) + 조건 충족 시 확인알람 동시 지원
 * - 다중 오더 Y축 건별 독립 중복 억제(단가 높은 순서대로 건별 1회씩만 알림)
 */
object KeywordMatcher {

    val CARGO_KEYWORDS: List<String> = listOf("초소형", "소형", "중형")

    /** 확인알람 서브 검색어 단어군 ('단거리' 절대 제외) */
    val CHECK_SUB_KEYWORDS: List<String> = listOf(
        "제휴",
        "비즈",
        "예약",
        "착불",
        "급송",
        "반나절",
        "초소형",
        "소형",
        "중형",
        "수락"
    )

    /** 긴급알람 후보 키워드군 (금액 제외 키워드 10종) */
    val URGENT_CANDIDATE_KEYWORDS: List<String> = listOf(
        "퀵",
        "제휴",
        "비즈",
        "예약",
        "착불",
        "급송",
        "반나절",
        "초소형",
        "소형",
        "중형"
    )

    private val SMALL_CARGO_REGEX = Regex("(?<!초)소형")
    private val ORDER_CODE_REGEX = Regex("""KJ[A-Z0-9]{4,8}""")
    private val VOLATILE_DISTANCE_REGEX = Regex("""\d[\d.,]*\s*(?:km|m|분|시간|초)""", RegexOption.IGNORE_CASE)
    private val VOLATILE_TIME_REGEX = Regex("""\b\d{1,2}\s*:\s*\d{1,2}\b""")
    private val LOG_LINE_PREFIX_REGEX = Regex("""^\d{2}:\d{2}:\d{2}\s*\[(?:기록|오류)]""")

    private const val SAME_ORDER_SUPPRESS_MS = 180_000L
    private const val JITTER_DEBOUNCE_MS = 12_000L
    private const val CACHE_MAX_ENTRIES = 48
    private const val MAX_ALERTS_PER_SCREEN = 2
    private const val SCREEN_CONTEXT_SIMILARITY = 0.25

    private data class AlertRecord(
        val key: String,
        val priceWon: Int,
        val yBucket: Int,
        val tokens: Set<String>,
        val timestampMs: Long
    )

    private var lastFingerprint: String = ""
    private var lastSummaryKey: String = ""
    private var lastOrderAlertKey: String = ""
    private var lastAlertEpochMs: Long = 0L
    private var lastUrgentScreenTokens: Set<String> = emptySet()

    private var lastCheckAlertKey: String = ""
    private var lastCheckAlertEpochMs: Long = 0L
    private var lastCheckScreenTokens: Set<String> = emptySet()

    private var lastSmallPriceKey: String = ""
    private var lastSmallPriceAlertEpochMs: Long = 0L
    private var lastSmallPriceScreenTokens: Set<String> = emptySet()

    private var activeScreenTokens: Set<String> = emptySet()
    private var activeScreenUpdatedMs: Long = 0L
    private var urgentCountInActiveScreen: Int = 0
    private var checkCountInActiveScreen: Int = 0
    private var smallPriceCountInActiveScreen: Int = 0

    private val recentUrgentAlerts = object : LinkedHashMap<String, AlertRecord>(CACHE_MAX_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, AlertRecord>?): Boolean =
            size > CACHE_MAX_ENTRIES
    }

    private val recentCheckAlerts = object : LinkedHashMap<String, AlertRecord>(CACHE_MAX_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, AlertRecord>?): Boolean =
            size > CACHE_MAX_ENTRIES
    }

    private val recentSmallPriceAlerts = object : LinkedHashMap<String, AlertRecord>(CACHE_MAX_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, AlertRecord>?): Boolean =
            size > CACHE_MAX_ENTRIES
    }

    data class MatchResult(
        val quickType: QuickTypeClassification,
        val matchedCargoKeywords: List<String>,
        val matchedKeywords: List<String>,
        val conditionMatched: Boolean,
        val summaryLabel: String,
        val screenFingerprint: String,
        val shouldTriggerNewAlert: Boolean,
        val visibleCheckKeywords: List<String> = emptyList(),
        val shouldTriggerCheckAlert: Boolean = false,
        val checkAlertReason: String = "",
        val urgentMatchedKeywords: List<String> = emptyList(),
        val isBlacklisted: Boolean = false,
        val blacklistedKeyword: String? = null,
        val isBlacklistExceptionHighProfit: Boolean = false,
        val isSmallPriceQuick: Boolean = false,
        val shouldTriggerSmallPriceAlert: Boolean = false,
        val smallPriceAlertReason: String = "",
        val isUrgentCandidate: Boolean = false,
        val isCheckCandidate: Boolean = false,
        val isSmallPriceCandidate: Boolean = false,
        val detectedOrderCode: String? = null,
        val canonicalTokens: Set<String> = emptySet()
    )

    /**
     * 알림창·배너·HUD·로그 등 퀵콜 매니저 자체 UI 텍스트인지 판별하여 재인식 무한 루프를 차단한다.
     */
    fun isSelfAppOrNotificationLine(rawLine: String): Boolean {
        val trimmed = rawLine.trim()
        if (trimmed.isEmpty()) return false
        if (LOG_LINE_PREFIX_REGEX.containsMatchIn(trimmed)) return true
        val compact = trimmed.replace(Regex("\\s+"), "")
        return compact.contains("확인알람") ||
            compact.contains("긴급알람") ||
            compact.contains("확인알림") ||
            compact.contains("긴급알림") ||
            compact.contains("소액알람") ||
            compact.contains("소액알림") ||
            compact.contains("소액퀵") ||
            compact.contains("소액단가") ||
            compact.contains("퀵콜매니저") ||
            compact.contains("퀵콜") ||
            compact.contains("QuickCall") ||
            compact.contains("자동터치") ||
            compact.contains("자동수락") ||
            compact.contains("작동창") ||
            compact.contains("터치작동중") ||
            compact.contains("인식상태") ||
            compact.contains("인식된검색어") ||
            compact.contains("인식된단가") ||
            compact.contains("인식된항목") ||
            compact.contains("인식된퀵유형") ||
            compact.contains("감지할퀵유형") ||
            compact.contains("감지검색어") ||
            compact.contains("감지기록") ||
            compact.contains("감지및수락") ||
            compact.contains("수락버튼인식") ||
            compact.contains("수락버튼확인") ||
            compact.contains("수락가능") ||
            compact.contains("단가알림") ||
            compact.contains("화면공유OCR") ||
            compact.contains("화면공유없이") ||
            compact.contains("접근성단독") ||
            compact.contains("파란배너") ||
            compact.contains("빨간배너") ||
            compact.contains("청록배너") ||
            compact.contains("직접확인권장") ||
            compact.contains("기사직접") ||
            compact.contains("화면을확인") ||
            compact.contains("화면확인필요") ||
            compact.contains("감지되었습니다") ||
            compact.contains("오더카드자동") ||
            compact.contains("수락이사라질") ||
            compact.contains("전체앱") ||
            compact.contains("적용앱") ||
            compact.contains("URGENT") ||
            compact.contains("CONFIRM") ||
            compact.contains("MICRO") ||
            compact.contains("UNVERIFIED") ||
            compact.contains("QUICKCALL") ||
            compact.contains("AUTO-TOUCH") ||
            compact.contains("인식불확실") ||
            compact.contains("단가출처불분명") ||
            compact.contains("com.quickcall.manager")
    }

    fun isPickerUiChromeLine(rawLine: String): Boolean {
        val compact = rawLine.replace(Regex("[\\s▾▼⌄^>✓]+"), "")
        if (compact.isEmpty()) return false
        return compact == "퀵배송" ||
            compact == "도보배송" ||
            compact == "하차배송" ||
            compact == "한차배송" ||
            compact == "신규" ||
            compact == "내오더" ||
            (compact.startsWith("내오더") && compact.length <= 6) ||
            compact.contains("도보배송") ||
            compact.contains("하차배송") ||
            compact.contains("한차배송") ||
            compact.contains("퀵서포트모드") ||
            compact.contains("서포트모드") ||
            compact.contains("오더카드대기") ||
            compact.contains("리스트설정") ||
            compact.contains("가까운순") ||
            compact.contains("추천순") ||
            compact.contains("거리순") ||
            compact.contains("최신순") ||
            compact.contains("카드설정") ||
            compact.contains("수요지도") ||
            compact.contains("최대합짐개수") ||
            compact.contains("한차배송신청내역")
    }

    fun matchCargoSizes(normalizedText: String): List<String> {
        val sanitized = normalizedText.replace("단거리", " ")
        val matched = mutableListOf<String>()
        if (sanitized.contains("초소형")) {
            matched.add("초소형")
        }
        if (SMALL_CARGO_REGEX.containsMatchIn(sanitized)) {
            matched.add("소형")
        }
        if (sanitized.contains("중형")) {
            matched.add("중형")
        }
        return matched
    }

    fun findVisibleCheckKeywords(ocrFullText: String): List<String> {
        if (ocrFullText.isBlank()) return emptyList()
        val found = linkedSetOf<String>()

        for (rawLine in ocrFullText.lines()) {
            val trimmed = rawLine.trim().replace("단거리", " ")
            if (trimmed.isEmpty()) continue
            if (isSelfAppOrNotificationLine(trimmed)) continue
            if (isPickerUiChromeLine(trimmed)) continue

            val compactLine = trimmed.replace(Regex("\\s+"), "")
            if (compactLine.length > 70 ||
                compactLine.contains("유의사항") ||
                compactLine.contains("영수증") ||
                compactLine.contains("계좌")
            ) {
                continue
            }

            val lineTokens = trimmed.split(Regex("\\s+")).filter { it.isNotBlank() }
            val lineHasNonQuickBadge = lineTokens.any { QuickTypeClassifier.isNonQuickBadgeToken(it) != null }
            val lineHasQuickBadge = lineTokens.any { QuickTypeClassifier.isQuickAnchorToken(it) }
            if (lineHasNonQuickBadge && !lineHasQuickBadge) {
                continue
            }

            if (!compactLine.contains("상세보기") && !compactLine.contains("상세")) {
                if (compactLine.contains("수락하기") || compactLine.contains("수락")) {
                    found.add("수락")
                }
            }

            if (compactLine.contains("착불")) {
                found.add("착불")
            }

            matchCargoSizes(trimmed).forEach { found.add(it) }

            for (rawToken in lineTokens) {
                val clean = rawToken.replace(Regex("[^가-힣]"), "")
                if (clean.isEmpty() || clean.contains("퀵비") || clean.contains("단거리")) continue
                if (clean == "퀵" || (clean.startsWith("퀵") && clean.length <= 8)) {
                    found.add("퀵")
                }
                for (sub in QuickType.SUB_TYPES) {
                    if (clean.contains(sub.shortLabel) && clean.length <= 10) {
                        found.add(sub.shortLabel)
                    }
                }
            }
        }

        val orderedAll = listOf("퀵") + CHECK_SUB_KEYWORDS
        return orderedAll.filter { found.contains(it) }
    }

    @Synchronized
    fun evaluate(
        ocrFullText: String,
        quickTypeClassification: QuickTypeClassification = QuickTypeClassifier.classifyRawLines(ocrFullText.lines()),
        enabledQuickTypes: Set<QuickType> = QuickType.ALL_TYPES.toSet(),
        enabledCargoKeywords: Set<String> = CARGO_KEYWORDS.toSet(),
        priceSatisfied: Boolean = true,
        primaryPriceWon: Int? = null,
        minPriceThresholdWon: Int = PriceParser.DEFAULT_MIN_PRICE_WON,
        priceFilterEnabled: Boolean = true,
        smallPriceThresholdWon: Int = PriceParser.DEFAULT_MIN_PRICE_WON,
        nowEpochMs: Long = System.currentTimeMillis(),
        recordCooldown: Boolean = true,
        excludedKeywords: Set<String> = emptySet(),
        blacklistEnabled: Boolean = false,
        blacklistExceptionPriceWon: Int = 25000,
        smallPriceAlarmEnabled: Boolean = true,
        isDetailSheet: Boolean = false,
        buttonVerified: Boolean = false,
        yBucketHint: Int = -1
    ): MatchResult {
        return evaluateInternal(
            ocrFullText = ocrFullText,
            quickTypeClassification = quickTypeClassification,
            enabledQuickTypes = enabledQuickTypes,
            enabledCargoKeywords = enabledCargoKeywords,
            priceSatisfied = priceSatisfied,
            primaryPriceWon = primaryPriceWon,
            minPriceThresholdWon = minPriceThresholdWon,
            priceFilterEnabled = priceFilterEnabled,
            smallPriceThresholdWon = smallPriceThresholdWon,
            nowEpochMs = nowEpochMs,
            recordCooldown = recordCooldown,
            excludedKeywords = excludedKeywords,
            blacklistEnabled = blacklistEnabled,
            blacklistExceptionPriceWon = blacklistExceptionPriceWon,
            smallPriceAlarmEnabled = smallPriceAlarmEnabled,
            isDetailSheet = isDetailSheet,
            buttonVerified = buttonVerified,
            yBucketHint = yBucketHint,
            enforceActiveScreenCap = true
        )
    }

    /**
     * 다중 오더 화면의 Y축 개별 오더 평가용:
     * 각 오더별로 1회씩만(긴급/소액 + 확인) 울리도록 건별 중복 억제를 독립 수행하며,
     * 한 화면에 여러 건이 있어도 2건 상한에 막히지 않고 모든 신규 건을 단가순으로 1회씩 알린다.
     */
    @Synchronized
    fun evaluateOrderRow(
        ocrFullText: String,
        quickTypeClassification: QuickTypeClassification,
        enabledQuickTypes: Set<QuickType>,
        enabledCargoKeywords: Set<String>,
        priceSatisfied: Boolean,
        primaryPriceWon: Int?,
        minPriceThresholdWon: Int,
        priceFilterEnabled: Boolean = true,
        smallPriceThresholdWon: Int = PriceParser.DEFAULT_MIN_PRICE_WON,
        nowEpochMs: Long,
        recordCooldown: Boolean,
        excludedKeywords: Set<String> = emptySet(),
        blacklistEnabled: Boolean = false,
        blacklistExceptionPriceWon: Int = 25000,
        smallPriceAlarmEnabled: Boolean = true,
        isDetailSheet: Boolean = false,
        buttonVerified: Boolean = false,
        yBucketHint: Int = -1
    ): MatchResult {
        return evaluateInternal(
            ocrFullText = ocrFullText,
            quickTypeClassification = quickTypeClassification,
            enabledQuickTypes = enabledQuickTypes,
            enabledCargoKeywords = enabledCargoKeywords,
            priceSatisfied = priceSatisfied,
            primaryPriceWon = primaryPriceWon,
            minPriceThresholdWon = minPriceThresholdWon,
            priceFilterEnabled = priceFilterEnabled,
            smallPriceThresholdWon = smallPriceThresholdWon,
            nowEpochMs = nowEpochMs,
            recordCooldown = recordCooldown,
            excludedKeywords = excludedKeywords,
            blacklistEnabled = blacklistEnabled,
            blacklistExceptionPriceWon = blacklistExceptionPriceWon,
            smallPriceAlarmEnabled = smallPriceAlarmEnabled,
            isDetailSheet = isDetailSheet,
            buttonVerified = buttonVerified,
            yBucketHint = yBucketHint,
            enforceActiveScreenCap = false
        )
    }

    private fun evaluateInternal(
        ocrFullText: String,
        quickTypeClassification: QuickTypeClassification,
        enabledQuickTypes: Set<QuickType>,
        enabledCargoKeywords: Set<String>,
        priceSatisfied: Boolean,
        primaryPriceWon: Int?,
        minPriceThresholdWon: Int,
        priceFilterEnabled: Boolean,
        smallPriceThresholdWon: Int,
        nowEpochMs: Long,
        recordCooldown: Boolean,
        excludedKeywords: Set<String>,
        blacklistEnabled: Boolean,
        blacklistExceptionPriceWon: Int,
        smallPriceAlarmEnabled: Boolean,
        isDetailSheet: Boolean,
        buttonVerified: Boolean,
        yBucketHint: Int,
        enforceActiveScreenCap: Boolean
    ): MatchResult {
        val sanitizedLines = ocrFullText.lines()
            .filter { !isSelfAppOrNotificationLine(it) && !isPickerUiChromeLine(it) }
            .map { it.replace("단거리", " ") }
        val sanitizedFullText = sanitizedLines.joinToString("\n")
        val normalized = normalizeText(sanitizedFullText)

        // 2단계 가중치 필터 (기피 단어·지역 검사)
        val matchedBlacklist = if (blacklistEnabled && excludedKeywords.isNotEmpty()) {
            excludedKeywords.firstOrNull { kw ->
                val clean = kw.trim()
                clean.isNotBlank() && (normalized.contains(clean) || sanitizedLines.any { it.contains(clean) })
            }
        } else null

        val isBlacklistFound = matchedBlacklist != null
        val isHighProfitException = isBlacklistFound && primaryPriceWon != null && primaryPriceWon >= blacklistExceptionPriceWon

        val visibleCheckKeywordsRaw = if (quickTypeClassification.isNonQuickService) {
            emptyList()
        } else {
            findVisibleCheckKeywords(sanitizedFullText)
        }
        val visibleCheckKeywords = if (!quickTypeClassification.isNonQuickService &&
            buttonVerified &&
            !visibleCheckKeywordsRaw.contains("수락")
        ) {
            (listOf("퀵") + CHECK_SUB_KEYWORDS).filter { kw ->
                kw == "수락" || visibleCheckKeywordsRaw.contains(kw)
            }
        } else {
            visibleCheckKeywordsRaw
        }

        val allCargoOnCard = matchCargoSizes(normalized)
        val matchedCargo = allCargoOnCard.filter { cargo ->
            enabledCargoKeywords.contains(cargo)
        }

        val quickTypeMatched = quickTypeClassification.detectedTypes.any { type ->
            enabledQuickTypes.contains(type)
        }

        val combinedLabels = linkedSetOf<String>()
        if (quickTypeClassification.hasQuickBadge) {
            quickTypeClassification.detectedTypes
                .filter { enabledQuickTypes.contains(it) }
                .forEach { combinedLabels.add(it.shortLabel) }
        }
        matchedCargo.forEach { combinedLabels.add(it) }

        val conditionMatched = when {
            isBlacklistFound -> false
            quickTypeClassification.isNonQuickService -> false
            !quickTypeClassification.hasQuickBadge -> false
            else -> {
                val cargoOkay = if (allCargoOnCard.isNotEmpty() && enabledCargoKeywords.isNotEmpty()) {
                    matchedCargo.isNotEmpty()
                } else {
                    true
                }
                quickTypeMatched && cargoOkay
            }
        }
        val matchedList = combinedLabels.toList()

        val summaryParts = mutableListOf<String>()
        if (isBlacklistFound && !isHighProfitException) {
            summaryParts.add("[기피단어 '$matchedBlacklist'] 차단됨")
        } else if (isHighProfitException) {
            summaryParts.add("[기피단어 '$matchedBlacklist'] 고단가 예외")
        } else if (quickTypeClassification.isNonQuickService) {
            summaryParts.add(quickTypeClassification.displayLabel)
        } else {
            if (quickTypeClassification.hasQuickBadge) {
                summaryParts.add(quickTypeClassification.displayLabel)
            }
            if (matchedCargo.isNotEmpty()) {
                summaryParts.add(matchedCargo.joinToString("·"))
            }
            if (summaryParts.isEmpty() && visibleCheckKeywords.contains("퀵")) {
                summaryParts.add("일반 퀵")
            }
        }
        val summaryLabel = if (summaryParts.isNotEmpty()) {
            summaryParts.joinToString(" · ")
        } else {
            "미감지"
        }

        val canonicalTokens = extractCanonicalScreenTokens(sanitizedFullText)
        val stableBody = canonicalTokens.sorted().joinToString(" ")
        val fingerprint = sha256Short(
            "$stableBody|${quickTypeClassification.displayLabel}|${matchedCargo.joinToString(",")}|${primaryPriceWon ?: 0}"
        )

        val effectiveMinPriceWon = if (minPriceThresholdWon > 0) {
            minPriceThresholdWon
        } else {
            PriceParser.DEFAULT_MIN_PRICE_WON
        }
        val urgentPriceMet = primaryPriceWon != null && primaryPriceWon >= effectiveMinPriceWon
        val belowMinPriceWhenFilterOn = priceFilterEnabled &&
            primaryPriceWon != null &&
            primaryPriceWon < minPriceThresholdWon
        val isCheckPriceMet = urgentPriceMet || (!priceFilterEnabled && priceSatisfied)
        val hasLiteralQuick = visibleCheckKeywords.contains("퀵")
        val hasAnyQuickOrder = hasLiteralQuick || quickTypeClassification.hasQuickBadge
        val hasAcceptWord = buttonVerified || visibleCheckKeywords.contains("수락")

        val isSameActiveScreenContext = enforceActiveScreenCap &&
            activeScreenTokens.isNotEmpty() &&
            canonicalTokens.isNotEmpty() &&
            (nowEpochMs - activeScreenUpdatedMs) in 0L until SAME_ORDER_SUPPRESS_MS &&
            jaccardSimilarity(canonicalTokens, activeScreenTokens) >= SCREEN_CONTEXT_SIMILARITY

        val effectiveUrgentScreenCount = if (isSameActiveScreenContext) urgentCountInActiveScreen else 0
        val effectiveCheckScreenCount = if (isSameActiveScreenContext) checkCountInActiveScreen else 0
        val effectiveSmallPriceScreenCount = if (isSameActiveScreenContext) smallPriceCountInActiveScreen else 0

        // 소액 퀵 판별: 사용자 설정 소액 기준 금액(기본 6,000원) 미만 + 기준단가 미만 + 실제 퀵 + 수락/수락하기 버튼
        val effectiveSmallThreshold = smallPriceThresholdWon.coerceAtLeast(100)
        val isSmallPriceWon = primaryPriceWon != null &&
            primaryPriceWon in 100 until effectiveSmallThreshold &&
            (!priceFilterEnabled || primaryPriceWon < minPriceThresholdWon)
        val isSmallPriceQuickOrder = !quickTypeClassification.isNonQuickService &&
            !isBlacklistFound &&
            hasAnyQuickOrder &&
            hasAcceptWord &&
            isSmallPriceWon

        // 긴급알람 후보 키워드 판정 (기준단가 및 단가 포함 3조건 연동)
        val urgentMatchedCandidates = mutableListOf<String>()
        for (candidate in URGENT_CANDIDATE_KEYWORDS) {
            val hasCandidate = when (candidate) {
                "퀵" -> hasLiteralQuick || quickTypeClassification.hasQuickBadge
                "초소형", "소형", "중형" -> {
                    if (isDetailSheet && !urgentPriceMet) {
                        matchedCargo.contains(candidate)
                    } else {
                        allCargoOnCard.contains(candidate)
                    }
                }
                "착불" -> visibleCheckKeywords.contains("착불") || normalized.contains("착불")
                else -> {
                    val detectedTypeMatch = quickTypeClassification.detectedTypes.any { it.shortLabel == candidate } ||
                        visibleCheckKeywords.contains(candidate)
                    if (isDetailSheet && !urgentPriceMet) {
                        val subTypeEnum = QuickType.fromShortLabel(candidate)
                        detectedTypeMatch && (subTypeEnum == null || enabledQuickTypes.contains(subTypeEnum))
                    } else {
                        detectedTypeMatch
                    }
                }
            }
            if (hasCandidate) {
                urgentMatchedCandidates.add(candidate)
            }
        }

        val detailSheetFilterMatched = if (isDetailSheet) {
            conditionMatched || urgentPriceMet
        } else {
            true
        }

        val totalUrgentItemCount = (if (urgentPriceMet) 1 else 0) + urgentMatchedCandidates.size
        val hasThreeOrMoreUrgentItems = !belowMinPriceWhenFilterOn &&
            hasAnyQuickOrder &&
            detailSheetFilterMatched &&
            totalUrgentItemCount >= 3
        val hasMinPriceQuick = hasAnyQuickOrder && urgentPriceMet

        // 기준단가 이상 퀵 또는 단가 미만 차단 없이 3조건 충족 시 긴급알람
        val isEmergencyMatched = !quickTypeClassification.isNonQuickService &&
            !isBlacklistFound &&
            !isSmallPriceQuickOrder &&
            !belowMinPriceWhenFilterOn &&
            (hasMinPriceQuick || hasThreeOrMoreUrgentItems)

        val orderCodeMatch = ORDER_CODE_REGEX.find(normalized)?.value
        val stableOrderTokenSignature = canonicalTokens
            .filterNot { it == "수락" || it == "수락하기" }
            .sorted()
            .take(6)
            .joinToString(",")

        val summaryKey = "${quickTypeClassification.displayLabel}|${allCargoOnCard.joinToString(",")}"
        val orderAlertKey = if (orderCodeMatch != null) {
            "$orderCodeMatch|${primaryPriceWon ?: 0}"
        } else {
            "$summaryKey|${primaryPriceWon ?: 0}|$stableOrderTokenSignature"
        }

        pruneExpiredRecords(recentUrgentAlerts, nowEpochMs, SAME_ORDER_SUPPRESS_MS)
        var shouldTriggerUrgent = false
        if (isEmergencyMatched) {
            val isRepeatedUrgent = isOrderAlreadyRecorded(
                cache = recentUrgentAlerts,
                orderKey = orderAlertKey,
                primaryPriceWon = primaryPriceWon ?: 0,
                yBucket = yBucketHint,
                canonicalTokens = canonicalTokens,
                nowEpochMs = nowEpochMs
            )
            val isSameScreen = enforceActiveScreenCap && fingerprint == lastFingerprint
            val similarity = jaccardSimilarity(canonicalTokens, lastUrgentScreenTokens)
            val isJitterWithinScreen = enforceActiveScreenCap && lastAlertEpochMs > 0L && (
                (similarity >= 0.50 && (nowEpochMs - lastAlertEpochMs) < SAME_ORDER_SUPPRESS_MS) ||
                    (similarity >= 0.30 && (nowEpochMs - lastAlertEpochMs) < JITTER_DEBOUNCE_MS)
                )

            shouldTriggerUrgent = (!enforceActiveScreenCap || effectiveUrgentScreenCount < MAX_ALERTS_PER_SCREEN) &&
                !isSameScreen &&
                !isRepeatedUrgent &&
                !isJitterWithinScreen

            if (shouldTriggerUrgent && recordCooldown) {
                lastFingerprint = fingerprint
                lastSummaryKey = summaryKey
                lastOrderAlertKey = orderAlertKey
                lastAlertEpochMs = nowEpochMs
                lastUrgentScreenTokens = canonicalTokens
                recentUrgentAlerts[orderAlertKey] = AlertRecord(
                    key = orderAlertKey,
                    priceWon = primaryPriceWon ?: 0,
                    yBucket = yBucketHint,
                    tokens = canonicalTokens,
                    timestampMs = nowEpochMs
                )
            }
        }

        // 확인알람 조건 검증:
        // - 기피단어 고단가 예외 OR 일반 퀵 + ('수락/수락하기' 또는 '6,000원 이상')
        // - 상세 시트('수락하기' 화면)는 사용자 검색어 기준 일치 또는 6,000원 이상 시 울림
        // - 소액 퀵 알람일 때도 알림 조건(퀵 + 수락 + 검색어 등)이 맞으면 확인알람도 함께 뜸!
        val subKeywordsPresent = visibleCheckKeywords.filter { CHECK_SUB_KEYWORDS.contains(it) }
        val detailCheckAllowed = if (isDetailSheet && !urgentPriceMet) {
            val anySelectedSub = quickTypeClassification.detectedTypes.any { enabledQuickTypes.contains(it) } ||
                matchedCargo.isNotEmpty() ||
                (allCargoOnCard.isEmpty() && enabledQuickTypes.contains(QuickType.GENERAL))
            anySelectedSub
        } else {
            true
        }
        val normalCheckConditionMet = !quickTypeClassification.isNonQuickService &&
            !isBlacklistFound &&
            hasLiteralQuick &&
            detailCheckAllowed &&
            (hasAcceptWord || isCheckPriceMet)
        val checkConditionMet = normalCheckConditionMet || isHighProfitException

        val checkReason = when {
            isHighProfitException ->
                "기피단어 [${matchedBlacklist}] 포함 고단가(${PriceParser.formatWon(primaryPriceWon!!)}) — 확인 필요"
            checkConditionMet -> {
                val parts = mutableListOf("퀵")
                parts.addAll(subKeywordsPresent)
                if (isCheckPriceMet && primaryPriceWon != null) {
                    parts.add(PriceParser.formatWon(primaryPriceWon))
                }
                parts.distinct().joinToString(" + ")
            }
            else -> ""
        }

        val checkKey = if (checkConditionMet) {
            val sortedWords = (listOf("퀵") + subKeywordsPresent).distinct().sorted().joinToString(",")
            "$sortedWords|${primaryPriceWon ?: 0}|$isHighProfitException|$stableOrderTokenSignature"
        } else {
            ""
        }

        pruneExpiredRecords(recentCheckAlerts, nowEpochMs, SAME_ORDER_SUPPRESS_MS)
        val isRepeatedCheck = checkKey.isNotEmpty() && isOrderAlreadyRecorded(
            cache = recentCheckAlerts,
            orderKey = checkKey,
            primaryPriceWon = primaryPriceWon ?: 0,
            yBucket = yBucketHint,
            canonicalTokens = canonicalTokens,
            nowEpochMs = nowEpochMs
        )
        val checkSimilarity = jaccardSimilarity(canonicalTokens, lastCheckScreenTokens)
        val isCheckJitterWithinScreen = enforceActiveScreenCap && lastCheckAlertEpochMs > 0L && (
            (checkSimilarity >= 0.50 && (nowEpochMs - lastCheckAlertEpochMs) < SAME_ORDER_SUPPRESS_MS) ||
                (checkSimilarity >= 0.30 && (nowEpochMs - lastCheckAlertEpochMs) < JITTER_DEBOUNCE_MS)
            )

        val shouldTriggerCheck = checkConditionMet &&
            (!enforceActiveScreenCap || effectiveCheckScreenCount < MAX_ALERTS_PER_SCREEN) &&
            !isRepeatedCheck &&
            !isCheckJitterWithinScreen &&
            (!enforceActiveScreenCap || checkKey != lastCheckAlertKey || (nowEpochMs - lastCheckAlertEpochMs) >= SAME_ORDER_SUPPRESS_MS)

        // 소액 퀵 수락 알람 (< 6,000원 모든 금액: 4,000원대/3,000원대/2,000원대/1,000원대 + 수락)
        val smallPriceReason = if (isSmallPriceQuickOrder) {
            val priceStr = primaryPriceWon?.let { PriceParser.formatWon(it) } ?: "소액 단가"
            "소액 퀵 수락 [$summaryLabel] $priceStr"
        } else ""

        val smallPriceKey = if (isSmallPriceQuickOrder) {
            "$summaryLabel|${primaryPriceWon ?: 0}|$stableOrderTokenSignature"
        } else {
            ""
        }
        pruneExpiredRecords(recentSmallPriceAlerts, nowEpochMs, SAME_ORDER_SUPPRESS_MS)
        val isRepeatedSmallPrice = smallPriceKey.isNotEmpty() && isOrderAlreadyRecorded(
            cache = recentSmallPriceAlerts,
            orderKey = smallPriceKey,
            primaryPriceWon = primaryPriceWon ?: 0,
            yBucket = yBucketHint,
            canonicalTokens = canonicalTokens,
            nowEpochMs = nowEpochMs
        )
        val smallPriceSimilarity = jaccardSimilarity(canonicalTokens, lastSmallPriceScreenTokens)
        val isSmallPriceJitter = enforceActiveScreenCap && lastSmallPriceAlertEpochMs > 0L && (
            (smallPriceSimilarity >= 0.50 && (nowEpochMs - lastSmallPriceAlertEpochMs) < SAME_ORDER_SUPPRESS_MS) ||
                (smallPriceSimilarity >= 0.30 && (nowEpochMs - lastSmallPriceAlertEpochMs) < JITTER_DEBOUNCE_MS)
            )

        val shouldTriggerSmallPrice = isSmallPriceQuickOrder &&
            smallPriceAlarmEnabled &&
            (!enforceActiveScreenCap || effectiveSmallPriceScreenCount < MAX_ALERTS_PER_SCREEN) &&
            !isRepeatedSmallPrice &&
            !isSmallPriceJitter &&
            (!enforceActiveScreenCap || smallPriceKey != lastSmallPriceKey || (nowEpochMs - lastSmallPriceAlertEpochMs) >= SAME_ORDER_SUPPRESS_MS)

        if (enforceActiveScreenCap && recordCooldown && canonicalTokens.isNotEmpty()) {
            if (!isSameActiveScreenContext) {
                activeScreenTokens = canonicalTokens
                activeScreenUpdatedMs = nowEpochMs
                urgentCountInActiveScreen = if (shouldTriggerUrgent) 1 else 0
                checkCountInActiveScreen = if (shouldTriggerCheck) 1 else 0
                smallPriceCountInActiveScreen = if (shouldTriggerSmallPrice) 1 else 0
            } else {
                activeScreenUpdatedMs = nowEpochMs
                if (shouldTriggerUrgent) {
                    urgentCountInActiveScreen = effectiveUrgentScreenCount + 1
                }
                if (shouldTriggerCheck) {
                    checkCountInActiveScreen = effectiveCheckScreenCount + 1
                }
                if (shouldTriggerSmallPrice) {
                    smallPriceCountInActiveScreen = effectiveSmallPriceScreenCount + 1
                }
            }
        }

        if (shouldTriggerCheck && recordCooldown && checkKey.isNotEmpty()) {
            lastCheckAlertKey = checkKey
            lastCheckAlertEpochMs = nowEpochMs
            lastCheckScreenTokens = canonicalTokens
            recentCheckAlerts[checkKey] = AlertRecord(
                key = checkKey,
                priceWon = primaryPriceWon ?: 0,
                yBucket = yBucketHint,
                tokens = canonicalTokens,
                timestampMs = nowEpochMs
            )
        }

        if (shouldTriggerSmallPrice && recordCooldown && smallPriceKey.isNotEmpty()) {
            lastSmallPriceKey = smallPriceKey
            lastSmallPriceAlertEpochMs = nowEpochMs
            lastSmallPriceScreenTokens = canonicalTokens
            recentSmallPriceAlerts[smallPriceKey] = AlertRecord(
                key = smallPriceKey,
                priceWon = primaryPriceWon ?: 0,
                yBucket = yBucketHint,
                tokens = canonicalTokens,
                timestampMs = nowEpochMs
            )
        }

        return MatchResult(
            quickType = quickTypeClassification,
            matchedCargoKeywords = matchedCargo,
            matchedKeywords = matchedList,
            conditionMatched = conditionMatched,
            summaryLabel = summaryLabel,
            screenFingerprint = fingerprint,
            shouldTriggerNewAlert = shouldTriggerUrgent,
            visibleCheckKeywords = visibleCheckKeywords,
            shouldTriggerCheckAlert = shouldTriggerCheck,
            checkAlertReason = checkReason,
            urgentMatchedKeywords = urgentMatchedCandidates,
            isBlacklisted = isBlacklistFound,
            blacklistedKeyword = matchedBlacklist,
            isBlacklistExceptionHighProfit = isHighProfitException,
            isSmallPriceQuick = isSmallPriceQuickOrder,
            shouldTriggerSmallPriceAlert = shouldTriggerSmallPrice,
            smallPriceAlertReason = smallPriceReason,
            isUrgentCandidate = isEmergencyMatched,
            isCheckCandidate = checkConditionMet,
            isSmallPriceCandidate = isSmallPriceQuickOrder && smallPriceAlarmEnabled,
            detectedOrderCode = orderCodeMatch,
            canonicalTokens = canonicalTokens
        )
    }

    private fun hasCheckPriceThresholdOrMore(primaryPriceWon: Int?, thresholdWon: Int): Boolean =
        primaryPriceWon != null && primaryPriceWon >= thresholdWon

    private fun isOrderAlreadyRecorded(
        cache: Map<String, AlertRecord>,
        orderKey: String,
        primaryPriceWon: Int,
        yBucket: Int,
        canonicalTokens: Set<String>,
        nowEpochMs: Long
    ): Boolean {
        val exact = cache[orderKey]
        if (exact != null && (nowEpochMs - exact.timestampMs) < SAME_ORDER_SUPPRESS_MS) {
            return true
        }
        return cache.values.any { record ->
            val age = nowEpochMs - record.timestampMs
            if (age !in 0L until SAME_ORDER_SUPPRESS_MS) return@any false
            val sim = jaccardSimilarity(canonicalTokens, record.tokens)
            val samePrice = primaryPriceWon > 0 && record.priceWon == primaryPriceWon
            val sameYBucket = yBucket >= 0 && record.yBucket == yBucket
            (samePrice && sim >= 0.45) ||
                (samePrice && sameYBucket && age < JITTER_DEBOUNCE_MS) ||
                (sim >= 0.72 && age < JITTER_DEBOUNCE_MS)
        }
    }

    @Synchronized
    fun resetDeduplication() {
        lastFingerprint = ""
        lastSummaryKey = ""
        lastOrderAlertKey = ""
        lastAlertEpochMs = 0L
        lastUrgentScreenTokens = emptySet()
        lastCheckAlertKey = ""
        lastCheckAlertEpochMs = 0L
        lastCheckScreenTokens = emptySet()
        lastSmallPriceKey = ""
        lastSmallPriceAlertEpochMs = 0L
        lastSmallPriceScreenTokens = emptySet()
        activeScreenTokens = emptySet()
        activeScreenUpdatedMs = 0L
        urgentCountInActiveScreen = 0
        checkCountInActiveScreen = 0
        smallPriceCountInActiveScreen = 0
        recentUrgentAlerts.clear()
        recentCheckAlerts.clear()
        recentSmallPriceAlerts.clear()
    }

    private fun extractCanonicalScreenTokens(sanitizedFullText: String): Set<String> {
        val cleaned = sanitizedFullText
            .replace(VOLATILE_DISTANCE_REGEX, " ")
            .replace(VOLATILE_TIME_REGEX, " ")
            .replace(Regex("[·•\\[\\]()<>|,/]+"), " ")
        return cleaned
            .split(Regex("\\s+"))
            .asSequence()
            .map { it.trim() }
            .filter { token ->
                token.length >= 2 || token == "퀵"
            }
            .toSet()
    }

    private fun jaccardSimilarity(a: Set<String>, b: Set<String>): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val intersection = a.count { b.contains(it) }
        val union = a.size + b.size - intersection
        return if (union <= 0) 0.0 else intersection.toDouble() / union.toDouble()
    }

    private fun pruneExpiredRecords(cache: MutableMap<String, AlertRecord>, nowEpochMs: Long, ttlMs: Long) {
        val it = cache.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            if (nowEpochMs - entry.value.timestampMs > ttlMs) {
                it.remove()
            }
        }
    }

    private fun normalizeText(input: String): String {
        return input
            .replace("\r", " ")
            .replace("\n", " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun sha256Short(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return bytes.take(8).joinToString("") { "%02x".format(it) }
    }
}
