package com.quickcall.manager

import com.quickcall.manager.accessibility.BannerSpecRenderer
import com.quickcall.manager.alert.AlertFilterGate
import com.quickcall.manager.alert.AlertSampleLogger
import com.quickcall.manager.model.AlarmCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 퀵콜 매니저 알림 필터 기능명세 v1.0 — Section 10 16개 수용 시나리오 + 사이버펑크 HUD 스펙 검증 테스트.
 */
class AlertFilterGateTest {

    @Before
    fun setUp() {
        AlertFilterGate.resetAll(nowMs = 0L)
        AlertSampleLogger.clearAll(null)
    }

    private fun makeCandidate(
        category: AlarmCategory,
        priceWon: Int? = 8500,
        orderCode: String? = null,
        routeText: String = "순천 조례동 -> 광양 마동",
        priceSource: String = "수락 버튼 단가",
        buttonVerified: Boolean = true,
        overrideConfidence: Int? = null,
        hasCrossContamination: Boolean = false
    ) = AlertFilterGate.OrderCandidate(
        appPackage = "com.kakao.picker",
        category = category,
        quickTypeLabel = "일반 퀵",
        cargoLabel = "소형",
        routeText = routeText,
        priceWon = priceWon,
        priceSourceLabel = priceSource,
        orderCode = orderCode,
        buttonVerified = buttonVerified,
        isDetailSheet = false,
        isSingleOrderScreen = true,
        hasCrossContamination = hasCrossContamination,
        overrideConfidence = overrideConfidence
    )

    @Test
    fun s01_f1HighConfidence_checkNormalOutput() {
        val c = makeCandidate(AlarmCategory.CHECK, overrideConfidence = 92)
        val d = AlertFilterGate.evaluateCandidate(c, nowMs = 10_000L, requireTwoFrameStability = false)
        assertEquals(AlertFilterGate.OutputMode.NORMAL, d.outputMode)
        assertEquals(AlertFilterGate.ConfidenceGrade.HIGH, d.confidenceGrade)
        assertTrue(d.showBanner && d.allowSound && d.allowVibrate)
    }

    @Test
    fun s02_f1MediumConfidence_checkBannerAndVibrateOnly() {
        val c = makeCandidate(AlarmCategory.CHECK, overrideConfidence = 72)
        val d = AlertFilterGate.evaluateCandidate(c, nowMs = 10_000L, requireTwoFrameStability = false)
        assertEquals(AlertFilterGate.OutputMode.BANNER_AND_VIBRATE_ONLY, d.outputMode)
        assertEquals(AlertFilterGate.GateReasonCode.MID_CONF, d.reasonCode)
        assertTrue(d.showBanner && d.allowVibrate && !d.allowSound && !d.allowTts)
    }

    @Test
    fun s03_f1LowConfidence_checkSilentUncertainBannerOnly() {
        val c = makeCandidate(AlarmCategory.CHECK, overrideConfidence = 55)
        val d = AlertFilterGate.evaluateCandidate(c, nowMs = 10_000L, requireTwoFrameStability = false)
        assertEquals(AlertFilterGate.OutputMode.SILENT_UNCERTAIN_BANNER, d.outputMode)
        assertEquals(AlertFilterGate.GateReasonCode.LOW_CONF, d.reasonCode)
        assertTrue(d.showBanner && d.showUncertainBanner && !d.allowVibrate && !d.allowSound && !d.allowTts)
    }

    @Test
    fun s04_f1LowConfidence_smallPriceSilentUncertainBannerOnly() {
        val c = makeCandidate(AlarmCategory.SMALL_PRICE, priceWon = 4300, overrideConfidence = 48)
        val d = AlertFilterGate.evaluateCandidate(c, nowMs = 10_000L, requireTwoFrameStability = false)
        assertEquals(AlertFilterGate.OutputMode.SILENT_UNCERTAIN_BANNER, d.outputMode)
        assertTrue(d.showUncertainBanner && !d.allowSound && !d.allowVibrate)
    }

    @Test
    fun s05_urgentNeverBlockedByLowConfidence() {
        val c = makeCandidate(AlarmCategory.URGENT, priceWon = 9800, overrideConfidence = 45)
        val d = AlertFilterGate.evaluateCandidate(c, nowMs = 10_000L, requireTwoFrameStability = false)
        assertEquals(AlertFilterGate.OutputMode.NORMAL, d.outputMode)
        assertEquals(AlertFilterGate.GateReasonCode.PASS, d.reasonCode)
        assertEquals(45, d.confidenceScore)
        assertTrue(d.showBanner && d.allowSound && d.allowVibrate && d.allowTts)
    }

    @Test
    fun s06_f2SameOrderYIndependentFingerprint_suppressesDuplicateOnScroll() {
        val c1 = makeCandidate(AlarmCategory.URGENT, routeText = "순천 해룡면 3.2km -> 조례동 2.8km", priceWon = 9800)
        val c2 = makeCandidate(AlarmCategory.URGENT, routeText = "순천 해룡면 3.1km -> 조례동 2.9km", priceWon = 9800)
        assertEquals(AlertFilterGate.buildFingerprint(c1), AlertFilterGate.buildFingerprint(c2))

        val d1 = AlertFilterGate.evaluateCandidate(c1, nowMs = 10_000L)
        assertEquals(AlertFilterGate.OutputMode.NORMAL, d1.outputMode)

        val d2 = AlertFilterGate.evaluateCandidate(c2, nowMs = 12_000L)
        assertEquals(AlertFilterGate.OutputMode.SUPPRESSED, d2.outputMode)
        assertEquals(AlertFilterGate.GateReasonCode.DUP_ORDER, d2.reasonCode)
    }

    @Test
    fun s07_f2TwoFrameStability_checkRequiresTwoFrames() {
        val c = makeCandidate(AlarmCategory.CHECK, overrideConfidence = 90)
        val f1 = AlertFilterGate.evaluateCandidate(c, nowMs = 10_000L, requireTwoFrameStability = true)
        assertEquals(AlertFilterGate.GateReasonCode.FRAME_UNSTABLE, f1.reasonCode)

        val f2 = AlertFilterGate.evaluateCandidate(c, nowMs = 10_400L, requireTwoFrameStability = true)
        assertEquals(AlertFilterGate.OutputMode.NORMAL, f2.outputMode)
    }

    @Test
    fun s08_f2BoundaryPriceJitter5990To6010_mergedAsDuplicate() {
        val small = makeCandidate(AlarmCategory.SMALL_PRICE, priceWon = 5990, overrideConfidence = 90)
        val d1 = AlertFilterGate.evaluateCandidate(small, nowMs = 10_000L, requireTwoFrameStability = false)
        assertEquals(AlertFilterGate.OutputMode.NORMAL, d1.outputMode)

        val urgent = makeCandidate(AlarmCategory.URGENT, priceWon = 6010, overrideConfidence = 90)
        val d2 = AlertFilterGate.evaluateCandidate(urgent, nowMs = 10_500L, requireTwoFrameStability = false)
        assertEquals(AlertFilterGate.GateReasonCode.DUP_ORDER, d2.reasonCode)
    }

    @Test
    fun s09_scrollStabilization500ms_holdsCheckAllowsUrgent() {
        AlertFilterGate.onScrollEvent(10_000L)
        val check = makeCandidate(AlarmCategory.CHECK, overrideConfidence = 95)
        val dCheck = AlertFilterGate.evaluateCandidate(check, nowMs = 10_300L, requireTwoFrameStability = false)
        assertEquals(AlertFilterGate.GateReasonCode.SCROLL_UNSTABLE, dCheck.reasonCode)

        val urgent = makeCandidate(AlarmCategory.URGENT, overrideConfidence = 95)
        val dUrgent = AlertFilterGate.evaluateCandidate(urgent, nowMs = 10_300L, requireTwoFrameStability = false)
        assertEquals(AlertFilterGate.OutputMode.NORMAL, dUrgent.outputMode)
    }

    @Test
    fun s10_disappear3FramesAnd180sSuppress_thenReallowsAfter180s() {
        val c = makeCandidate(AlarmCategory.URGENT, orderCode = "KJ12345")
        val fp = AlertFilterGate.buildFingerprint(c)
        val d1 = AlertFilterGate.evaluateCandidate(c, nowMs = 10_000L)
        assertEquals(AlertFilterGate.OutputMode.NORMAL, d1.outputMode)

        // 3프레임 누락 → 사라짐 확정 → 180초 억제 시작
        AlertFilterGate.beginFrame(emptySet(), nowMs = 10_500L)
        AlertFilterGate.beginFrame(emptySet(), nowMs = 11_000L)
        AlertFilterGate.beginFrame(emptySet(), nowMs = 11_500L)

        // 60초 뒤 재등장 → 억제됨
        val dDup = AlertFilterGate.evaluateCandidate(c, nowMs = 70_000L)
        assertEquals(AlertFilterGate.GateReasonCode.DUP_ORDER, dDup.reasonCode)

        // 180초 경과 후 재등장 → 다시 발동 허용
        AlertFilterGate.beginFrame(setOf(fp), nowMs = 195_000L)
        val dAgain = AlertFilterGate.evaluateCandidate(c, nowMs = 195_100L)
        assertEquals(AlertFilterGate.OutputMode.NORMAL, dAgain.outputMode)
    }

    @Test
    fun s11_f3BurstMode_entersAt5AndExitsAt2_urgentUnaffected() {
        var now = 10_000L
        for (i in 1..4) {
            val c = makeCandidate(AlarmCategory.CHECK, orderCode = "KJ000$i", overrideConfidence = 92)
            val d = AlertFilterGate.evaluateCandidate(c, nowMs = now, requireTwoFrameStability = false)
            assertEquals(AlertFilterGate.OutputMode.NORMAL, d.outputMode)
            now += 1_000L
        }
        val c5 = makeCandidate(AlarmCategory.CHECK, orderCode = "KJ0005", overrideConfidence = 92)
        val d5 = AlertFilterGate.evaluateCandidate(c5, nowMs = now, requireTwoFrameStability = false)
        assertEquals(AlertFilterGate.GateReasonCode.BURST_MODE, d5.reasonCode)
        assertTrue(AlertFilterGate.isInBurstMode() && !d5.allowSound && d5.allowVibrate)

        val u = makeCandidate(AlarmCategory.URGENT, orderCode = "KJ9999", overrideConfidence = 92)
        val du = AlertFilterGate.evaluateCandidate(u, nowMs = now + 500L)
        assertEquals(AlertFilterGate.OutputMode.NORMAL, du.outputMode)
        assertTrue(du.allowSound)

        assertFalse(AlertFilterGate.refreshBurstState(now + 65_000L))
    }

    @Test
    fun s12_f4UrgentAudioPriority_skipsCheckSoundAndTts() {
        val check = makeCandidate(AlarmCategory.CHECK, orderCode = "KJ5555", overrideConfidence = 94)
        val d = AlertFilterGate.evaluateCandidate(
            candidate = check,
            nowMs = 20_000L,
            isUrgentAudioPlaying = true,
            requireTwoFrameStability = false
        )
        assertEquals(AlertFilterGate.GateReasonCode.SOUND_SKIPPED_BY_PRIORITY, d.reasonCode)
        assertTrue(d.showBanner && d.allowVibrate && !d.allowSound && !d.allowTts)
    }

    @Test
    fun s13_f5TransitionGuard700ms_blocksCheckAllowsUrgent() {
        AlertFilterGate.onTransitionEvent(30_000L)
        val check = makeCandidate(AlarmCategory.CHECK, orderCode = "KJ7777", overrideConfidence = 95)
        val dBlocked = AlertFilterGate.evaluateCandidate(check, nowMs = 30_400L, requireTwoFrameStability = false)
        assertEquals(AlertFilterGate.GateReasonCode.TRANSITION_GUARD, dBlocked.reasonCode)

        val urgent = makeCandidate(AlarmCategory.URGENT, orderCode = "KJ7778", overrideConfidence = 95)
        val dUrgent = AlertFilterGate.evaluateCandidate(urgent, nowMs = 30_400L)
        assertEquals(AlertFilterGate.OutputMode.NORMAL, dUrgent.outputMode)

        val dAfter = AlertFilterGate.evaluateCandidate(check, nowMs = 30_800L, requireTwoFrameStability = false)
        assertEquals(AlertFilterGate.OutputMode.NORMAL, dAfter.outputMode)
    }

    @Test
    fun s14_f5StartupWarmup5s_blocksCheckAllowsUrgent() {
        AlertFilterGate.onServiceStarted(100_000L)
        val check = makeCandidate(AlarmCategory.CHECK, orderCode = "KJ8801", overrideConfidence = 95)
        val dWarmup = AlertFilterGate.evaluateCandidate(check, nowMs = 103_000L, requireTwoFrameStability = false)
        assertEquals(AlertFilterGate.GateReasonCode.WARMUP_GUARD, dWarmup.reasonCode)

        val urgent = makeCandidate(AlarmCategory.URGENT, orderCode = "KJ8802", overrideConfidence = 95)
        val dUrgent = AlertFilterGate.evaluateCandidate(urgent, nowMs = 103_000L)
        assertEquals(AlertFilterGate.OutputMode.NORMAL, dUrgent.outputMode)

        val dAfter = AlertFilterGate.evaluateCandidate(check, nowMs = 105_500L, requireTwoFrameStability = false)
        assertEquals(AlertFilterGate.OutputMode.NORMAL, dAfter.outputMode)
    }

    @Test
    fun s15_multiOrderSortedByPriceDescending() {
        val orders = listOf("A" to 6200, "B" to 22500, "C" to 13200)
        val sorted = AlertFilterGate.sortByPriceDescending(orders) { it.second }
        assertEquals(listOf("B", "C", "A"), sorted.map { it.first })
    }

    @Test
    fun s16_sampleLogger_50SamplesProposalOnlyNeverAutoApplied() {
        for (i in 1..49) {
            AlertSampleLogger.record(
                null,
                AlertSampleLogger.SampleEntry(
                    timestampMs = 1_000L + i,
                    category = "CHECK",
                    fingerprint = "fp_$i",
                    priceWon = 8800,
                    confidenceScore = 70,
                    confidenceGrade = "중간",
                    outputMode = "BANNER_AND_VIBRATE_ONLY",
                    reasonCode = "MID_CONF",
                    source = "TEST"
                )
            )
        }
        assertFalse(AlertSampleLogger.computeThresholdProposal(null, nowMs = 3_000L).isReady)

        AlertSampleLogger.record(
            null,
            AlertSampleLogger.SampleEntry(
                timestampMs = 2_000L,
                category = "CHECK",
                fingerprint = "fp_50",
                priceWon = 8800,
                confidenceScore = 70,
                confidenceGrade = "중간",
                outputMode = "BANNER_AND_VIBRATE_ONLY",
                reasonCode = "MID_CONF",
                source = "TEST"
            )
        )
        val proposal = AlertSampleLogger.computeThresholdProposal(null, nowMs = 3_000L)
        assertTrue(proposal.isReady)
        assertEquals(50, proposal.sampleCount)
        assertEquals(85, AlertFilterGate.CONFIDENCE_HIGH_THRESHOLD)
        assertEquals(60, AlertFilterGate.CONFIDENCE_MID_THRESHOLD)
    }

    @Test
    fun s17_cyberpunkBannerSpec_5BarConfidenceMeterAndTags() {
        assertEquals(5, BannerSpecRenderer.litBarsForScore(92))
        assertEquals(4, BannerSpecRenderer.litBarsForScore(88))
        assertEquals(4, BannerSpecRenderer.litBarsForScore(72))
        assertEquals(3, BannerSpecRenderer.litBarsForScore(55))
        assertEquals(0, BannerSpecRenderer.litBarsForScore(0))
        assertEquals("URGENT · 긴급", BannerSpecRenderer.BannerKind.URGENT.tagText)
        assertEquals("CONFIRM · 확인", BannerSpecRenderer.BannerKind.CONFIRM.tagText)
        assertEquals("MICRO · 소액", BannerSpecRenderer.BannerKind.MICRO.tagText)
        assertEquals("UNVERIFIED · 불확실", BannerSpecRenderer.BannerKind.UNVERIFIED.tagText)
    }

    @Test
    fun s18_urgentFloodGuard_blocksBackToBackUrgentStorm() {
        val u1 = makeCandidate(AlarmCategory.URGENT, orderCode = "KJ9001", priceWon = 15000)
        val u2 = makeCandidate(AlarmCategory.URGENT, orderCode = "KJ9002", priceWon = 16000)
        val u3 = makeCandidate(AlarmCategory.URGENT, orderCode = "KJ9003", priceWon = 17000)
        val u4 = makeCandidate(AlarmCategory.URGENT, orderCode = "KJ9004", priceWon = 18000)

        val d1 = AlertFilterGate.evaluateCandidate(u1, nowMs = 10_000L)
        assertEquals(AlertFilterGate.OutputMode.NORMAL, d1.outputMode)

        // 0.8초 뒤 연속 긴급 → 글로벌 2.5초 쿨다운으로 폭주 차단
        val d2Blocked = AlertFilterGate.evaluateCandidate(u2, nowMs = 10_800L)
        assertEquals(AlertFilterGate.OutputMode.SUPPRESSED, d2Blocked.outputMode)
        assertEquals(AlertFilterGate.GateReasonCode.URGENT_FLOOD_GUARD, d2Blocked.reasonCode)

        // 3초 뒤 두 번째 긴급 → 통과 (윈도우 내 2건)
        val d2Allowed = AlertFilterGate.evaluateCandidate(u2, nowMs = 13_000L)
        assertEquals(AlertFilterGate.OutputMode.NORMAL, d2Allowed.outputMode)

        // 또 3초 뒤 세 번째 긴급 → 20초 윈도우 2건 상한 초과로 차단
        val d3Blocked = AlertFilterGate.evaluateCandidate(u3, nowMs = 16_000L)
        assertEquals(AlertFilterGate.OutputMode.SUPPRESSED, d3Blocked.outputMode)
        assertEquals(AlertFilterGate.GateReasonCode.URGENT_FLOOD_GUARD, d3Blocked.reasonCode)
        assertTrue(AlertFilterGate.getUrgentFloodBlockedCount() >= 2)

        // 20초 윈도우 경과 후 네 번째 긴급 → 다시 정상 허용
        val d4Allowed = AlertFilterGate.evaluateCandidate(u4, nowMs = 35_000L)
        assertEquals(AlertFilterGate.OutputMode.NORMAL, d4Allowed.outputMode)
    }

    @Test
    fun s19_autoTouchActive_suppressesUrgentReAlert() {
        val c = makeCandidate(AlarmCategory.URGENT, orderCode = "KJ9100", priceWon = 12000, buttonVerified = true)
        val first = AlertFilterGate.evaluateCandidate(c, nowMs = 10_000L, isAutoTouchActive = true)
        assertEquals(AlertFilterGate.OutputMode.NORMAL, first.outputMode)

        // 16초 뒤 수락 버튼이 여전히 보여도 자동터치 가동 중이면 재알림 억제
        val reAlert = AlertFilterGate.evaluateCandidate(c, nowMs = 26_000L, isAutoTouchActive = true)
        assertEquals(AlertFilterGate.OutputMode.SUPPRESSED, reAlert.outputMode)
        assertEquals(AlertFilterGate.GateReasonCode.DUP_ORDER, reAlert.reasonCode)
    }

    @Test
    fun s20_checkFloodGuard_blocksBurstAndCountsBlocked() {
        AlertFilterGate.configureCheckFloodLimit(enabled = true, cooldownMs = 2_500L, maxInWindow = 2)
        val c1 = makeCandidate(AlarmCategory.CHECK, orderCode = "CHK1", overrideConfidence = 92)
        val c2 = makeCandidate(AlarmCategory.CHECK, orderCode = "CHK2", overrideConfidence = 92)
        val c3 = makeCandidate(AlarmCategory.CHECK, orderCode = "CHK3", overrideConfidence = 92)
        val c4 = makeCandidate(AlarmCategory.CHECK, orderCode = "CHK4", overrideConfidence = 92)

        val d1 = AlertFilterGate.evaluateCandidate(c1, nowMs = 10_000L, requireTwoFrameStability = false)
        assertEquals(AlertFilterGate.OutputMode.NORMAL, d1.outputMode)

        val d2Blocked = AlertFilterGate.evaluateCandidate(c2, nowMs = 10_900L, requireTwoFrameStability = false)
        assertEquals(AlertFilterGate.GateReasonCode.CHECK_FLOOD_GUARD, d2Blocked.reasonCode)

        val d2Ok = AlertFilterGate.evaluateCandidate(c2, nowMs = 13_000L, requireTwoFrameStability = false)
        assertEquals(AlertFilterGate.OutputMode.NORMAL, d2Ok.outputMode)

        val d3OverWindow = AlertFilterGate.evaluateCandidate(c3, nowMs = 16_000L, requireTwoFrameStability = false)
        assertEquals(AlertFilterGate.GateReasonCode.CHECK_FLOOD_GUARD, d3OverWindow.reasonCode)
        assertTrue(AlertFilterGate.getCheckFloodBlockedCount() >= 2)

        val d4After = AlertFilterGate.evaluateCandidate(c4, nowMs = 35_000L, requireTwoFrameStability = false)
        assertEquals(AlertFilterGate.OutputMode.NORMAL, d4After.outputMode)
    }

    @Test
    fun s21_categoryCooldowns_independentPerCategoryAndZeroOff() {
        AlertFilterGate.configureUrgentFloodLimit(enabled = false, cooldownMs = 500L, maxInWindow = 10)
        AlertFilterGate.configureCategoryCooldowns(
            urgentSeconds = 30,
            checkSeconds = 10,
            smallPriceSeconds = 0
        )

        val u1 = makeCandidate(AlarmCategory.URGENT, orderCode = "CDU1", priceWon = 20000)
        val u2 = makeCandidate(AlarmCategory.URGENT, orderCode = "CDU2", priceWon = 21000)
        val ch1 = makeCandidate(AlarmCategory.CHECK, orderCode = "CDC1", overrideConfidence = 92)
        val ch2 = makeCandidate(AlarmCategory.CHECK, orderCode = "CDC2", overrideConfidence = 92)
        val sm1 = makeCandidate(AlarmCategory.SMALL_PRICE, orderCode = "CDS1", priceWon = 4500, overrideConfidence = 92)
        val sm2 = makeCandidate(AlarmCategory.SMALL_PRICE, orderCode = "CDS2", priceWon = 4600, overrideConfidence = 92)

        assertEquals(AlertFilterGate.OutputMode.NORMAL, AlertFilterGate.evaluateCandidate(u1, nowMs = 10_000L).outputMode)
        // 긴급 30초 쿨타임 중에도 확인알람(10초)과 소액(0초)은 정상 발동
        assertEquals(AlertFilterGate.OutputMode.NORMAL, AlertFilterGate.evaluateCandidate(ch1, nowMs = 11_000L, requireTwoFrameStability = false).outputMode)
        assertEquals(AlertFilterGate.OutputMode.NORMAL, AlertFilterGate.evaluateCandidate(sm1, nowMs = 11_500L, requireTwoFrameStability = false).outputMode)
        // 소액 쿨타임 0초(끔) -> 즉시 재발동
        assertEquals(AlertFilterGate.OutputMode.NORMAL, AlertFilterGate.evaluateCandidate(sm2, nowMs = 12_000L, requireTwoFrameStability = false).outputMode)

        // 긴급 15초 시점 -> CATEGORY_COOLDOWN 차단, 41초 시점 -> 허용
        val uBlocked = AlertFilterGate.evaluateCandidate(u2, nowMs = 25_000L)
        assertEquals(AlertFilterGate.GateReasonCode.CATEGORY_COOLDOWN, uBlocked.reasonCode)
        assertEquals(AlertFilterGate.OutputMode.NORMAL, AlertFilterGate.evaluateCandidate(u2, nowMs = 41_000L).outputMode)

        // 확인 10초 쿨타임 -> 5초 뒤 차단, 12초 뒤 허용
        val chBlocked = AlertFilterGate.evaluateCandidate(ch2, nowMs = 16_000L, requireTwoFrameStability = false)
        assertEquals(AlertFilterGate.GateReasonCode.CATEGORY_COOLDOWN, chBlocked.reasonCode)
        assertEquals(AlertFilterGate.OutputMode.NORMAL, AlertFilterGate.evaluateCandidate(ch2, nowMs = 22_000L, requireTwoFrameStability = false).outputMode)
    }
}
