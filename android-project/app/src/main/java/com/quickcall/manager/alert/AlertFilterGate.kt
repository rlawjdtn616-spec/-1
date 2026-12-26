package com.quickcall.manager.alert

import com.quickcall.manager.model.AlarmCategory
import java.security.MessageDigest
import kotlin.math.abs

/**
 * 퀵콜 매니저 알림 필터 게이트 v1.0
 *
 * 파이프라인:
 *   인식 → 후보 판정(불변) → 신뢰도 산출(0~100점) → 필터 게이트(F1~F5) → 출력 스케줄러 → 표본 로그
 *
 * 핵심 불변 원칙:
 * - 긴급알람(URGENT)은 F1(신뢰도)·F3(폭주)·F5(전환/워밍업)에 의해 절대 차단되지 않는다.
 * - F2(Y독립 동일 오더 180초 중복 억제 및 ±150원 경계 흔들림 병합)는 모든 카테고리에 적용된다.
 * - F4(긴급 오디오 우선권): 긴급음 재생 중 확인/소액은 AudioFocus 요청 없이 배너+진동만 출력한다.
 */
object AlertFilterGate {

    const val CONFIDENCE_HIGH_THRESHOLD = 85
    const val CONFIDENCE_MID_THRESHOLD = 60

    const val SCROLL_STABILIZE_MS = 500L
    const val FRAME_STABILITY_REQUIRED = 2
    const val DISAPPEAR_FRAMES_REQUIRED = 3
    const val DISAPPEAR_MS_REQUIRED = 1_500L
    const val SUPPRESS_AFTER_DISAPPEAR_MS = 180_000L
    const val ACCEPT_VISIBLE_REALERT_INTERVAL_MS = 15_000L
    const val MAX_ALERTS_WHILE_ACCEPT_VISIBLE = 2
    const val BOUNDARY_JITTER_WON = 150

    const val BURST_WINDOW_MS = 60_000L
    const val BURST_ENTER_COUNT = 5
    const val BURST_EXIT_COUNT = 2

    const val TRANSITION_GUARD_MS = 700L
    const val STARTUP_WARMUP_MS = 5_000L

    // 긴급알림 폭주 방지 기본값 (사용자 설정 가능: 최소 간격 2.5초, 20초 윈도우 최대 2건)
    const val URGENT_GLOBAL_COOLDOWN_MS = 2_500L
    const val URGENT_BURST_WINDOW_MS = 20_000L
    const val URGENT_BURST_MAX_IN_WINDOW = 2

    @Volatile
    var urgentFloodGuardEnabled: Boolean = true
        private set

    @Volatile
    var urgentFloodCooldownMs: Long = URGENT_GLOBAL_COOLDOWN_MS
        private set

    @Volatile
    var urgentFloodBurstMaxInWindow: Int = URGENT_BURST_MAX_IN_WINDOW
        private set

    @Volatile
    var checkFloodGuardEnabled: Boolean = true
        private set

    @Volatile
    var checkFloodCooldownMs: Long = 2_500L
        private set

    @Volatile
    var checkFloodBurstMaxInWindow: Int = 2
        private set

    @Volatile
    var smallPriceFloodGuardEnabled: Boolean = true
        private set

    @Volatile
    var smallPriceFloodCooldownMs: Long = 2_500L
        private set

    @Volatile
    var smallPriceFloodBurstMaxInWindow: Int = 2
        private set

    @Volatile
    var unverifiedFloodGuardEnabled: Boolean = true
        private set

    @Volatile
    var unverifiedFloodCooldownMs: Long = 3_000L
        private set

    @Volatile
    var unverifiedFloodBurstMaxInWindow: Int = 1
        private set

    @Volatile
    var configuredMinPriceWon: Int = 6_000
        private set

    @Volatile
    var configuredSmallPriceThresholdWon: Int = 6_000
        private set

    @Volatile
    var urgentPostAlertCooldownMs: Long = 0L
        private set

    @Volatile
    var checkPostAlertCooldownMs: Long = 0L
        private set

    @Volatile
    var smallPricePostAlertCooldownMs: Long = 0L
        private set

    enum class ConfidenceGrade(val labelKo: String) {
        HIGH("인식"),
        MEDIUM("중간"),
        LOW("낮음")
    }

    enum class OutputMode {
        NORMAL,
        BANNER_AND_VIBRATE_ONLY,
        SILENT_UNCERTAIN_BANNER,
        SUPPRESSED
    }

    enum class GateReasonCode {
        PASS,
        MID_CONF,
        LOW_CONF,
        DUP_ORDER,
        SCROLL_UNSTABLE,
        FRAME_UNSTABLE,
        BURST_MODE,
        SOUND_SKIPPED_BY_PRIORITY,
        TRANSITION_GUARD,
        WARMUP_GUARD,
        URGENT_FLOOD_GUARD,
        CHECK_FLOOD_GUARD,
        SMALL_PRICE_FLOOD_GUARD,
        UNVERIFIED_FLOOD_GUARD,
        CATEGORY_COOLDOWN
    }

    data class OrderCandidate(
        val appPackage: String,
        val category: AlarmCategory,
        val quickTypeLabel: String,
        val cargoLabel: String,
        val routeText: String,
        val priceWon: Int?,
        val priceSourceLabel: String,
        val orderCode: String? = null,
        val buttonVerified: Boolean = false,
        val isDetailSheet: Boolean = false,
        val isSingleOrderScreen: Boolean = true,
        val hasCrossContamination: Boolean = false,
        val overrideConfidence: Int? = null,
        val dlCalibrationDelta: Int = 0
    )

    data class GateDecision(
        val fingerprint: String,
        val category: AlarmCategory,
        val confidenceScore: Int,
        val confidenceGrade: ConfidenceGrade,
        val outputMode: OutputMode,
        val reasonCode: GateReasonCode,
        val showBanner: Boolean,
        val showUncertainBanner: Boolean,
        val allowVibrate: Boolean,
        val allowSound: Boolean,
        val allowTts: Boolean,
        val burstCountInWindow: Int = 0,
        val isReAlert: Boolean = false
    )

    private data class TrackedOrderState(
        val fingerprint: String,
        val baseKeyWithoutPrice: String,
        var lastPriceWon: Int,
        var consecutiveSeenFrames: Int,
        var missingFrames: Int,
        var lastSeenAtMs: Long,
        var disappearedAtMs: Long? = null,
        val alertedCategories: MutableSet<AlarmCategory> = mutableSetOf(),
        val suppressedUntilByCategory: MutableMap<AlarmCategory, Long> = mutableMapOf(),
        val alertCountByCategory: MutableMap<AlarmCategory, Int> = mutableMapOf(),
        val lastAlertAtMsByCategory: MutableMap<AlarmCategory, Long> = mutableMapOf(),
        var userDismissedUntilMs: Long = 0L
    )

    private val lock = Any()
    private val trackedOrders = LinkedHashMap<String, TrackedOrderState>()
    private var currentFrameSeenKeys = mutableSetOf<String>()

    private var lastScrollEventMs: Long = 0L
    private var lastTransitionEventMs: Long = 0L
    private var serviceStartedAtMs: Long = 0L

    private val burstHistoryMs = ArrayDeque<Long>()
    private var inBurstMode: Boolean = false

    private val urgentBurstHistoryMs = ArrayDeque<Long>()
    private var lastUrgentDispatchMs: Long = 0L
    private var urgentFloodBlockedCount: Int = 0

    private val checkBurstHistoryMs = ArrayDeque<Long>()
    private var lastCheckDispatchMs: Long = 0L
    private var checkFloodBlockedCount: Int = 0

    private val smallPriceBurstHistoryMs = ArrayDeque<Long>()
    private var lastSmallPriceDispatchMs: Long = 0L
    private var smallPriceFloodBlockedCount: Int = 0

    private val unverifiedBurstHistoryMs = ArrayDeque<Long>()
    private var lastUnverifiedDispatchMs: Long = 0L
    private var unverifiedFloodBlockedCount: Int = 0

    private val lastCategoryRingMs = mutableMapOf<AlarmCategory, Long>()

    fun resetAll(nowMs: Long = 0L) {
        synchronized(lock) {
            trackedOrders.clear()
            currentFrameSeenKeys.clear()
            lastScrollEventMs = 0L
            lastTransitionEventMs = 0L
            serviceStartedAtMs = nowMs
            burstHistoryMs.clear()
            inBurstMode = false
            urgentBurstHistoryMs.clear()
            lastUrgentDispatchMs = 0L
            urgentFloodBlockedCount = 0
            checkFloodGuardEnabled = true
            checkBurstHistoryMs.clear()
            lastCheckDispatchMs = 0L
            checkFloodBlockedCount = 0
            smallPriceFloodGuardEnabled = true
            smallPriceBurstHistoryMs.clear()
            lastSmallPriceDispatchMs = 0L
            smallPriceFloodBlockedCount = 0
            unverifiedFloodGuardEnabled = true
            unverifiedBurstHistoryMs.clear()
            lastUnverifiedDispatchMs = 0L
            unverifiedFloodBlockedCount = 0
            urgentPostAlertCooldownMs = 0L
            checkPostAlertCooldownMs = 0L
            smallPricePostAlertCooldownMs = 0L
            lastCategoryRingMs.clear()
        }
    }

    fun getUrgentFloodBlockedCount(): Int = synchronized(lock) { urgentFloodBlockedCount }

    fun getCheckFloodBlockedCount(): Int = synchronized(lock) { checkFloodBlockedCount }

    fun getSmallPriceFloodBlockedCount(): Int = synchronized(lock) { smallPriceFloodBlockedCount }

    fun getUnverifiedFloodBlockedCount(): Int = synchronized(lock) { unverifiedFloodBlockedCount }

    fun configurePriceThresholds(minPriceWon: Int, smallPriceThresholdWon: Int) {
        synchronized(lock) {
            configuredMinPriceWon = minPriceWon.coerceIn(0, 1_000_000)
            configuredSmallPriceThresholdWon = smallPriceThresholdWon.coerceIn(100, 1_000_000)
        }
    }

    fun configureUrgentFloodLimit(enabled: Boolean, cooldownMs: Long, maxInWindow: Int) {
        synchronized(lock) {
            urgentFloodGuardEnabled = enabled
            urgentFloodCooldownMs = cooldownMs.coerceIn(500L, 15_000L)
            urgentFloodBurstMaxInWindow = maxInWindow.coerceIn(1, 10)
        }
    }

    fun configureCheckFloodLimit(enabled: Boolean, cooldownMs: Long, maxInWindow: Int) {
        synchronized(lock) {
            checkFloodGuardEnabled = enabled
            checkFloodCooldownMs = cooldownMs.coerceIn(500L, 15_000L)
            checkFloodBurstMaxInWindow = maxInWindow.coerceIn(1, 10)
        }
    }

    fun configureSmallPriceFloodLimit(enabled: Boolean, cooldownMs: Long, maxInWindow: Int) {
        synchronized(lock) {
            smallPriceFloodGuardEnabled = enabled
            smallPriceFloodCooldownMs = cooldownMs.coerceIn(500L, 15_000L)
            smallPriceFloodBurstMaxInWindow = maxInWindow.coerceIn(1, 10)
        }
    }

    fun configureUnverifiedFloodLimit(enabled: Boolean, cooldownMs: Long, maxInWindow: Int) {
        synchronized(lock) {
            unverifiedFloodGuardEnabled = enabled
            unverifiedFloodCooldownMs = cooldownMs.coerceIn(500L, 15_000L)
            unverifiedFloodBurstMaxInWindow = maxInWindow.coerceIn(1, 10)
        }
    }

    fun configureCategoryCooldowns(urgentSeconds: Int, checkSeconds: Int, smallPriceSeconds: Int) {
        synchronized(lock) {
            urgentPostAlertCooldownMs = urgentSeconds.coerceIn(0, 300) * 1000L
            checkPostAlertCooldownMs = checkSeconds.coerceIn(0, 300) * 1000L
            smallPricePostAlertCooldownMs = smallPriceSeconds.coerceIn(0, 300) * 1000L
        }
    }

    fun resetCategoryCooldowns() {
        synchronized(lock) {
            lastCategoryRingMs.clear()
        }
    }

    fun resetUrgentFloodBlockedCount() {
        synchronized(lock) {
            urgentFloodBlockedCount = 0
            urgentBurstHistoryMs.clear()
            lastUrgentDispatchMs = 0L
        }
    }

    fun resetCheckFloodBlockedCount() {
        synchronized(lock) {
            checkFloodBlockedCount = 0
            checkBurstHistoryMs.clear()
            lastCheckDispatchMs = 0L
        }
    }

    fun resetSmallPriceFloodBlockedCount() {
        synchronized(lock) {
            smallPriceFloodBlockedCount = 0
            smallPriceBurstHistoryMs.clear()
            lastSmallPriceDispatchMs = 0L
        }
    }

    fun resetUnverifiedFloodBlockedCount() {
        synchronized(lock) {
            unverifiedFloodBlockedCount = 0
            unverifiedBurstHistoryMs.clear()
            lastUnverifiedDispatchMs = 0L
        }
    }

    fun onServiceStarted(nowMs: Long = System.currentTimeMillis()) {
        synchronized(lock) {
            serviceStartedAtMs = nowMs
        }
    }

    fun onScrollEvent(nowMs: Long = System.currentTimeMillis()) {
        synchronized(lock) {
            lastScrollEventMs = nowMs
        }
    }

    fun onTransitionEvent(nowMs: Long = System.currentTimeMillis()) {
        synchronized(lock) {
            lastTransitionEventMs = nowMs
        }
    }

    fun isInBurstMode(): Boolean = synchronized(lock) { inBurstMode }

    fun markOrderDismissedByUser(fingerprint: String, nowMs: Long = System.currentTimeMillis()) {
        if (fingerprint.isBlank()) return
        synchronized(lock) {
            val state = trackedOrders[fingerprint]
                ?: trackedOrders.values.firstOrNull { it.fingerprint == fingerprint || fingerprint.startsWith(it.fingerprint) }
            if (state != null) {
                state.userDismissedUntilMs = nowMs + SUPPRESS_AFTER_DISAPPEAR_MS
                for (cat in AlarmCategory.entries) {
                    state.suppressedUntilByCategory[cat] = nowMs + SUPPRESS_AFTER_DISAPPEAR_MS
                    state.alertCountByCategory[cat] = MAX_ALERTS_WHILE_ACCEPT_VISIBLE
                }
            }
        }
    }

    /**
     * 새 프레임 시작 시 호출. 직전 프레임에 보이지 않은 오더들의 누락 프레임/시간을 갱신해
     * 3프레임 또는 1.5초 이상 사라진 오더에 180초 재알림 억제 구간을 확정한다.
     */
    fun beginFrame(activeFingerprintsInFrame: Set<String>, nowMs: Long = System.currentTimeMillis()) {
        synchronized(lock) {
            currentFrameSeenKeys = activeFingerprintsInFrame.toMutableSet()
            val toRemove = mutableListOf<String>()
            for ((key, state) in trackedOrders) {
                if (activeFingerprintsInFrame.contains(key)) {
                    state.missingFrames = 0
                    state.disappearedAtMs = null
                    state.lastSeenAtMs = nowMs
                } else {
                    state.missingFrames += 1
                    val missingDurationMs = nowMs - state.lastSeenAtMs
                    val consideredDisappeared =
                        state.missingFrames >= DISAPPEAR_FRAMES_REQUIRED ||
                            missingDurationMs >= DISAPPEAR_MS_REQUIRED
                    if (consideredDisappeared && state.disappearedAtMs == null) {
                        state.disappearedAtMs = nowMs
                        for (cat in state.alertedCategories) {
                            state.suppressedUntilByCategory[cat] = nowMs + SUPPRESS_AFTER_DISAPPEAR_MS
                        }
                        state.alertedCategories.clear()
                        state.alertCountByCategory.clear()
                        state.consecutiveSeenFrames = 0
                    }
                    val latestSuppressUntil = maxOf(
                        state.suppressedUntilByCategory.values.maxOrNull() ?: 0L,
                        state.userDismissedUntilMs
                    )
                    if (consideredDisappeared && nowMs > latestSuppressUntil + 30_000L && missingDurationMs > 30_000L) {
                        toRemove.add(key)
                    }
                }
            }
            for (k in toRemove) {
                trackedOrders.remove(k)
            }
        }
    }

    /**
     * Y축 좌표와 무관한 오더 고유 지문 생성.
     * - 주문번호(KJ...)가 있으면 최우선 사용
     * - 없으면 app|quickType|cargo|routeHash|price
     */
    fun buildFingerprint(candidate: OrderCandidate): String {
        val code = candidate.orderCode?.trim()?.uppercase()
        if (!code.isNullOrBlank()) {
            return "code:$code"
        }
        val base = buildBaseKeyWithoutPrice(candidate)
        val price = candidate.priceWon ?: 0
        return "$base|$price"
    }

    private fun buildBaseKeyWithoutPrice(candidate: OrderCandidate): String {
        val app = candidate.appPackage.trim().lowercase().ifBlank { "default" }
        val type = candidate.quickTypeLabel.replace(Regex("\\s+"), "").trim()
        val cargo = candidate.cargoLabel.replace(Regex("\\s+"), "").trim()
        val cleanedRoute = candidate.routeText
            .replace(Regex("""\d[\d.,]*\s*(?:km|m|분|시간|초)""", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("""\d{1,3}(?:,\d{3})+\s*(?:원|P|p)?"""), " ")
            .replace(Regex("""\b\d{1,2}\s*:\s*\d{1,2}\b"""), " ")
            .replace(Regex("""[·•\[\]()<>|,/\s]+"""), " ")
            .trim()
        val routeHash = sha256Short(cleanedRoute.ifBlank { "noroute" })
        return "$app|$type|$cargo|$routeHash"
    }

    /**
     * v1.0 신뢰도 산출 (0~100점)
     */
    fun computeConfidenceScore(candidate: OrderCandidate, consecutiveFrames: Int = 2): Int {
        candidate.overrideConfidence?.let { return it.coerceIn(0, 100) }
        var score = 20

        // 1) 단가 및 출처 명확성 (최대 +35)
        val price = candidate.priceWon
        if (price != null && price >= 100) {
            score += 22
            val src = candidate.priceSourceLabel
            if (src.contains("최종") || src.contains("수락") || src.contains("예상") || src.contains("P")) {
                score += 13
            } else if (src.isNotBlank()) {
                score += 7
            }
        }

        // 2) 퀵 유형 + 물품 크기 명확성 (최대 +20)
        if (candidate.quickTypeLabel.isNotBlank() && !candidate.quickTypeLabel.contains("미감지")) {
            score += 12
        }
        if (candidate.cargoLabel.isNotBlank()) {
            score += 8
        }

        // 3) 버튼 검증 상태 (최대 +15)
        if (candidate.buttonVerified) {
            score += 15
        } else if (candidate.isDetailSheet) {
            score += 6
        }

        // 4) 연속 프레임 안정성 (최대 +10)
        score += when {
            consecutiveFrames >= 2 -> 10
            consecutiveFrames == 1 -> 4
            else -> 0
        }

        // 5) 행 혼입 감점 (-25)
        if (candidate.hasCrossContamination) {
            score -= 25
        }

        // 6) 다중 오더 화면 미세 불확실 보정 (-4)
        if (!candidate.isSingleOrderScreen && !candidate.buttonVerified) {
            score -= 4
        }

        // 7) 온디바이스 딥러닝(MLP) 신뢰 정확도 보정 (-16 ~ +16)
        score += candidate.dlCalibrationDelta.coerceIn(-16, 16)

        return score.coerceIn(0, 100)
    }

    fun gradeForScore(score: Int): ConfidenceGrade = when {
        score >= CONFIDENCE_HIGH_THRESHOLD -> ConfidenceGrade.HIGH
        score >= CONFIDENCE_MID_THRESHOLD -> ConfidenceGrade.MEDIUM
        else -> ConfidenceGrade.LOW
    }

    /**
     * 단일 후보에 대해 F1~F5 필터 게이트를 순서대로 적용해 최종 출력 결정을 반환한다.
     */
    fun evaluateCandidate(
        candidate: OrderCandidate,
        nowMs: Long = System.currentTimeMillis(),
        isUrgentAudioPlaying: Boolean = false,
        requireTwoFrameStability: Boolean = true,
        isAutoTouchActive: Boolean = false
    ): GateDecision {
        synchronized(lock) {
            val baseKey = buildBaseKeyWithoutPrice(candidate)
            val rawFingerprint = buildFingerprint(candidate)

            val effectiveFingerprint = findMergedFingerprintLocked(
                rawFingerprint = rawFingerprint,
                baseKey = baseKey,
                priceWon = candidate.priceWon ?: 0,
                nowMs = nowMs
            )

            val state = trackedOrders.getOrPut(effectiveFingerprint) {
                TrackedOrderState(
                    fingerprint = effectiveFingerprint,
                    baseKeyWithoutPrice = baseKey,
                    lastPriceWon = candidate.priceWon ?: 0,
                    consecutiveSeenFrames = 0,
                    missingFrames = 0,
                    lastSeenAtMs = nowMs
                )
            }

            if (candidate.priceWon != null && candidate.priceWon > 0) {
                state.lastPriceWon = candidate.priceWon
            }
            state.consecutiveSeenFrames += 1
            state.missingFrames = 0
            state.lastSeenAtMs = nowMs
            state.disappearedAtMs = null

            val confidence = computeConfidenceScore(candidate, state.consecutiveSeenFrames)
            val grade = gradeForScore(confidence)
            val isUrgent = candidate.category == AlarmCategory.URGENT

            // --- F2: 동일 오더 중복 억제 + 수락 유지 시 최대 1회 추가 재알림 ---
            if (nowMs < state.userDismissedUntilMs) {
                return suppressDecision(effectiveFingerprint, candidate.category, confidence, grade, GateReasonCode.DUP_ORDER)
            }
            val suppressedUntil = state.suppressedUntilByCategory[candidate.category] ?: 0L
            val alreadyAlertedWhileVisible = state.alertedCategories.contains(candidate.category) &&
                state.disappearedAtMs == null
            val alertCount = state.alertCountByCategory[candidate.category] ?: 0
            val lastAlertAt = state.lastAlertAtMsByCategory[candidate.category] ?: 0L
            val boundaryCrossDup = isBoundaryJitterDuplicateLocked(state, candidate.category, nowMs)

            // 수락 버튼이 계속 떠 있는 동일 오더는 최초 1회 이후 일정 간격 경과 시 정확히 1회만 재알림 허용 (총 2회),
            // 단 자동터치가 작동 중일 때는 15초 재알림을 억제해 긴급알림 폭주와 터치 방해를 원천 차단한다.
            val allowSingleAcceptVisibleReAlert = !isAutoTouchActive &&
                alreadyAlertedWhileVisible &&
                candidate.buttonVerified &&
                alertCount == 1 &&
                (nowMs - lastAlertAt) >= ACCEPT_VISIBLE_REALERT_INTERVAL_MS &&
                !boundaryCrossDup

            if (!allowSingleAcceptVisibleReAlert && (alreadyAlertedWhileVisible || nowMs < suppressedUntil || boundaryCrossDup)) {
                return suppressDecision(effectiveFingerprint, candidate.category, confidence, grade, GateReasonCode.DUP_ORDER)
            }

            // --- F5: 전환 보호(0.7초) & 서비스 시작 워밍업(5초) — 긴급 제외 ---
            if (!isUrgent) {
                if (serviceStartedAtMs > 0L && (nowMs - serviceStartedAtMs) in 0L until STARTUP_WARMUP_MS) {
                    return suppressDecision(effectiveFingerprint, candidate.category, confidence, grade, GateReasonCode.WARMUP_GUARD)
                }
                if (lastTransitionEventMs > 0L && (nowMs - lastTransitionEventMs) in 0L until TRANSITION_GUARD_MS) {
                    return suppressDecision(effectiveFingerprint, candidate.category, confidence, grade, GateReasonCode.TRANSITION_GUARD)
                }
            }

            // --- F2: 스크롤 직후 0.5초 안정화 & 2프레임 연속 안정 — 긴급은 스크롤 직후에도 즉시 통과 가능 ---
            if (!isUrgent) {
                if (lastScrollEventMs > 0L && (nowMs - lastScrollEventMs) in 0L until SCROLL_STABILIZE_MS) {
                    return suppressDecision(effectiveFingerprint, candidate.category, confidence, grade, GateReasonCode.SCROLL_UNSTABLE)
                }
                if (requireTwoFrameStability && state.consecutiveSeenFrames < FRAME_STABILITY_REQUIRED) {
                    return suppressDecision(effectiveFingerprint, candidate.category, confidence, grade, GateReasonCode.FRAME_UNSTABLE)
                }
            }

            // --- 카테고리별 알림 후 쿨타임 (긴급 / 확인 / 소액 독립 설정: 울린 후 해당 시간 동안 재울림 방지) ---
            val categoryCooldownMs = when (candidate.category) {
                AlarmCategory.URGENT -> urgentPostAlertCooldownMs
                AlarmCategory.CHECK -> checkPostAlertCooldownMs
                AlarmCategory.SMALL_PRICE -> smallPricePostAlertCooldownMs
            }
            if (categoryCooldownMs > 0L) {
                val lastRingAt = lastCategoryRingMs[candidate.category] ?: 0L
                if (lastRingAt > 0L && (nowMs - lastRingAt) in 0L until categoryCooldownMs) {
                    return suppressDecision(
                        effectiveFingerprint,
                        candidate.category,
                        confidence,
                        grade,
                        GateReasonCode.CATEGORY_COOLDOWN
                    )
                }
            }

            // --- 긴급알람 폭주 방지 게이트 (사용자 설정 가능: 최소 쿨다운 + 20초 윈도우 최대 허용 건수) ---
            if (isUrgent && urgentFloodGuardEnabled) {
                while (urgentBurstHistoryMs.isNotEmpty() && nowMs - urgentBurstHistoryMs.first() > URGENT_BURST_WINDOW_MS) {
                    urgentBurstHistoryMs.removeFirst()
                }
                val cdMs = urgentFloodCooldownMs
                val maxCap = urgentFloodBurstMaxInWindow
                val inGlobalCooldown = lastUrgentDispatchMs > 0L && (nowMs - lastUrgentDispatchMs) in 0L until cdMs
                val overWindowLimit = urgentBurstHistoryMs.size >= maxCap
                if (inGlobalCooldown || overWindowLimit) {
                    urgentFloodBlockedCount += 1
                    return suppressDecision(
                        effectiveFingerprint,
                        candidate.category,
                        confidence,
                        grade,
                        GateReasonCode.URGENT_FLOOD_GUARD
                    )
                }
                lastUrgentDispatchMs = nowMs
                urgentBurstHistoryMs.addLast(nowMs)
            }

            // --- 불확실(저신뢰) 배너 폭주 방지 게이트 ---
            if (!isUrgent && grade == ConfidenceGrade.LOW && unverifiedFloodGuardEnabled) {
                while (unverifiedBurstHistoryMs.isNotEmpty() && nowMs - unverifiedBurstHistoryMs.first() > URGENT_BURST_WINDOW_MS) {
                    unverifiedBurstHistoryMs.removeFirst()
                }
                val cdMs = unverifiedFloodCooldownMs
                val maxCap = unverifiedFloodBurstMaxInWindow
                val inUnverifiedCooldown = lastUnverifiedDispatchMs > 0L && (nowMs - lastUnverifiedDispatchMs) in 0L until cdMs
                val overUnverifiedLimit = unverifiedBurstHistoryMs.size >= maxCap
                if (inUnverifiedCooldown || overUnverifiedLimit) {
                    unverifiedFloodBlockedCount += 1
                    return suppressDecision(
                        effectiveFingerprint,
                        candidate.category,
                        confidence,
                        grade,
                        GateReasonCode.UNVERIFIED_FLOOD_GUARD
                    )
                }
                lastUnverifiedDispatchMs = nowMs
                unverifiedBurstHistoryMs.addLast(nowMs)
            }

            // --- 확인알람 폭주 방지 게이트 (독립 설정: 최소 간격 + 20초 윈도우 최대 허용 건수) ---
            if (candidate.category == AlarmCategory.CHECK && grade != ConfidenceGrade.LOW && checkFloodGuardEnabled) {
                while (checkBurstHistoryMs.isNotEmpty() && nowMs - checkBurstHistoryMs.first() > URGENT_BURST_WINDOW_MS) {
                    checkBurstHistoryMs.removeFirst()
                }
                val cdMs = checkFloodCooldownMs
                val maxCap = checkFloodBurstMaxInWindow
                val inCheckCooldown = lastCheckDispatchMs > 0L && (nowMs - lastCheckDispatchMs) in 0L until cdMs
                val overCheckLimit = checkBurstHistoryMs.size >= maxCap
                if (inCheckCooldown || overCheckLimit) {
                    checkFloodBlockedCount += 1
                    return suppressDecision(
                        effectiveFingerprint,
                        candidate.category,
                        confidence,
                        grade,
                        GateReasonCode.CHECK_FLOOD_GUARD
                    )
                }
                lastCheckDispatchMs = nowMs
                checkBurstHistoryMs.addLast(nowMs)
            }

            // --- 소액알람 폭주 방지 게이트 (독립 설정: 최소 간격 + 20초 윈도우 최대 허용 건수) ---
            if (candidate.category == AlarmCategory.SMALL_PRICE && grade != ConfidenceGrade.LOW && smallPriceFloodGuardEnabled) {
                while (smallPriceBurstHistoryMs.isNotEmpty() && nowMs - smallPriceBurstHistoryMs.first() > URGENT_BURST_WINDOW_MS) {
                    smallPriceBurstHistoryMs.removeFirst()
                }
                val cdMs = smallPriceFloodCooldownMs
                val maxCap = smallPriceFloodBurstMaxInWindow
                val inSmallCooldown = lastSmallPriceDispatchMs > 0L && (nowMs - lastSmallPriceDispatchMs) in 0L until cdMs
                val overSmallLimit = smallPriceBurstHistoryMs.size >= maxCap
                if (inSmallCooldown || overSmallLimit) {
                    smallPriceFloodBlockedCount += 1
                    return suppressDecision(
                        effectiveFingerprint,
                        candidate.category,
                        confidence,
                        grade,
                        GateReasonCode.SMALL_PRICE_FLOOD_GUARD
                    )
                }
                lastSmallPriceDispatchMs = nowMs
                smallPriceBurstHistoryMs.addLast(nowMs)
            }

            // 발동 대상 확정 → 중복 방지 및 재알림 횟수 + 카테고리별 마지막 울림 시각 기록
            lastCategoryRingMs[candidate.category] = nowMs
            state.alertedCategories.add(candidate.category)
            val nextCount = if (allowSingleAcceptVisibleReAlert) MAX_ALERTS_WHILE_ACCEPT_VISIBLE else 1
            state.alertCountByCategory[candidate.category] = nextCount
            state.lastAlertAtMsByCategory[candidate.category] = nowMs
            state.suppressedUntilByCategory[candidate.category] = nowMs + SUPPRESS_AFTER_DISAPPEAR_MS

            // --- 긴급알람: F1/F3/F5로 절대 차단하지 않고 항상 정상 발동 (폭주 방어 통과 시) ---
            if (isUrgent) {
                return GateDecision(
                    fingerprint = effectiveFingerprint,
                    category = candidate.category,
                    confidenceScore = confidence,
                    confidenceGrade = grade,
                    outputMode = OutputMode.NORMAL,
                    reasonCode = GateReasonCode.PASS,
                    showBanner = true,
                    showUncertainBanner = false,
                    allowVibrate = true,
                    allowSound = true,
                    allowTts = true,
                    isReAlert = allowSingleAcceptVisibleReAlert
                )
            }

            // --- F3: 폭주 보호 (확인·소액 대상, 60초 내 5건+ 진입 / 2건 이하 해제) ---
            updateBurstWindowLocked(nowMs, recordNewEvent = true)
            val burstCount = burstHistoryMs.size

            // --- F1: 신뢰도 등급별 출력 정책 (확인·소액만) ---
            if (grade == ConfidenceGrade.LOW) {
                return GateDecision(
                    fingerprint = effectiveFingerprint,
                    category = candidate.category,
                    confidenceScore = confidence,
                    confidenceGrade = grade,
                    outputMode = OutputMode.SILENT_UNCERTAIN_BANNER,
                    reasonCode = GateReasonCode.LOW_CONF,
                    showBanner = true,
                    showUncertainBanner = true,
                    allowVibrate = false,
                    allowSound = false,
                    allowTts = false,
                    burstCountInWindow = burstCount
                )
            }

            if (grade == ConfidenceGrade.MEDIUM) {
                return GateDecision(
                    fingerprint = effectiveFingerprint,
                    category = candidate.category,
                    confidenceScore = confidence,
                    confidenceGrade = grade,
                    outputMode = OutputMode.BANNER_AND_VIBRATE_ONLY,
                    reasonCode = GateReasonCode.MID_CONF,
                    showBanner = true,
                    showUncertainBanner = false,
                    allowVibrate = true,
                    allowSound = false,
                    allowTts = false,
                    burstCountInWindow = burstCount
                )
            }

            // --- F4: 긴급음 재생 중이면 확인/소액은 AudioFocus 요청 없이 배너+진동만 ---
            if (isUrgentAudioPlaying) {
                return GateDecision(
                    fingerprint = effectiveFingerprint,
                    category = candidate.category,
                    confidenceScore = confidence,
                    confidenceGrade = grade,
                    outputMode = OutputMode.BANNER_AND_VIBRATE_ONLY,
                    reasonCode = GateReasonCode.SOUND_SKIPPED_BY_PRIORITY,
                    showBanner = true,
                    showUncertainBanner = false,
                    allowVibrate = true,
                    allowSound = false,
                    allowTts = false,
                    burstCountInWindow = burstCount
                )
            }

            // --- F3: 폭주 요약 모드 중이면 배너+진동만 (소리 생략) ---
            if (inBurstMode) {
                return GateDecision(
                    fingerprint = effectiveFingerprint,
                    category = candidate.category,
                    confidenceScore = confidence,
                    confidenceGrade = grade,
                    outputMode = OutputMode.BANNER_AND_VIBRATE_ONLY,
                    reasonCode = GateReasonCode.BURST_MODE,
                    showBanner = true,
                    showUncertainBanner = false,
                    allowVibrate = true,
                    allowSound = false,
                    allowTts = false,
                    burstCountInWindow = burstCount
                )
            }

            return GateDecision(
                fingerprint = effectiveFingerprint,
                category = candidate.category,
                confidenceScore = confidence,
                confidenceGrade = grade,
                outputMode = OutputMode.NORMAL,
                reasonCode = GateReasonCode.PASS,
                showBanner = true,
                showUncertainBanner = false,
                allowVibrate = true,
                allowSound = true,
                allowTts = true,
                burstCountInWindow = burstCount
            )
        }
    }

    /**
     * 다중 오더를 단가 높은 순으로 정렬하여 F2 순서 규칙을 보장한다.
     */
    fun <T> sortByPriceDescending(items: List<T>, priceSelector: (T) -> Int?): List<T> {
        return items.sortedByDescending { priceSelector(it) ?: 0 }
    }

    fun refreshBurstState(nowMs: Long = System.currentTimeMillis()): Boolean {
        synchronized(lock) {
            updateBurstWindowLocked(nowMs, recordNewEvent = false)
            return inBurstMode
        }
    }

    private fun updateBurstWindowLocked(nowMs: Long, recordNewEvent: Boolean) {
        while (burstHistoryMs.isNotEmpty() && nowMs - burstHistoryMs.first() > BURST_WINDOW_MS) {
            burstHistoryMs.removeFirst()
        }
        if (recordNewEvent) {
            burstHistoryMs.addLast(nowMs)
        }
        val count = burstHistoryMs.size
        if (!inBurstMode && count >= BURST_ENTER_COUNT) {
            inBurstMode = true
        } else if (inBurstMode && count <= BURST_EXIT_COUNT) {
            inBurstMode = false
        }
    }

    private fun findMergedFingerprintLocked(
        rawFingerprint: String,
        baseKey: String,
        priceWon: Int,
        nowMs: Long
    ): String {
        if (trackedOrders.containsKey(rawFingerprint)) return rawFingerprint
        if (rawFingerprint.startsWith("code:")) return rawFingerprint

        val match = trackedOrders.values.firstOrNull { existing ->
            existing.baseKeyWithoutPrice == baseKey &&
                priceWon > 0 &&
                existing.lastPriceWon > 0 &&
                abs(existing.lastPriceWon - priceWon) <= BOUNDARY_JITTER_WON &&
                (nowMs - existing.lastSeenAtMs) in 0L..SUPPRESS_AFTER_DISAPPEAR_MS
        }
        return match?.fingerprint ?: rawFingerprint
    }

    private fun isBoundaryJitterDuplicateLocked(
        state: TrackedOrderState,
        category: AlarmCategory,
        nowMs: Long
    ): Boolean {
        // 5,990원(소액) ↔ 6,010원(긴급) 경계 흔들림 시 이미 한쪽이 최근 억제 중이면 교차 오발 차단
        val opposite = when (category) {
            AlarmCategory.URGENT -> AlarmCategory.SMALL_PRICE
            AlarmCategory.SMALL_PRICE -> AlarmCategory.URGENT
            AlarmCategory.CHECK -> return false
        }
        val oppositeUntil = state.suppressedUntilByCategory[opposite] ?: 0L
        return state.alertedCategories.contains(opposite) || nowMs < oppositeUntil
    }

    private fun suppressDecision(
        fingerprint: String,
        category: AlarmCategory,
        confidence: Int,
        grade: ConfidenceGrade,
        reason: GateReasonCode
    ): GateDecision = GateDecision(
        fingerprint = fingerprint,
        category = category,
        confidenceScore = confidence,
        confidenceGrade = grade,
        outputMode = OutputMode.SUPPRESSED,
        reasonCode = reason,
        showBanner = false,
        showUncertainBanner = false,
        allowVibrate = false,
        allowSound = false,
        allowTts = false
    )

    private fun sha256Short(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return bytes.take(6).joinToString("") { "%02x".format(it) }
    }
}
