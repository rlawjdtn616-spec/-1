package com.quickcall.manager.alert

import com.quickcall.manager.model.AlarmCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OrderDeepLearningEngineTest {

    @Before
    fun setUp() {
        OrderDeepLearningEngine.resetAll(null)
        AlertFilterGate.resetAll(nowMs = 0L)
    }

    private fun sampleUrgentInput(
        priceWon: Int = 22500,
        quickType: String = "퀵 급송",
        cargo: String = "중형",
        hasLiteralQuick: Boolean = true,
        buttonVerified: Boolean = true,
        hasCrossContamination: Boolean = false
    ): OrderDeepLearningEngine.OrderFeatureInput {
        return OrderDeepLearningEngine.OrderFeatureInput(
            appPackage = "com.kakao.taxi.driver",
            quickTypeLabel = quickType,
            cargoLabel = cargo,
            priceWon = priceWon,
            priceSourceLabel = "수락P",
            hasLiteralQuickBadge = hasLiteralQuick,
            buttonVerified = buttonVerified,
            isSingleOrderScreen = true,
            hasCrossContamination = hasCrossContamination,
            consecutiveFrames = 3,
            isOcrSource = true,
            visual = OrderDeepLearningEngine.VisualFeatureSummary(
                tealAcceptColorRatio = 0.78f,
                cardWhiteLuminanceRatio = 0.68f,
                badgeRedAmberRatio = 0.42f,
                badgeBlueCyanRatio = 0.25f,
                edgeSharpness = 0.85f,
                capturedBitmapAvailable = true
            )
        )
    }

    @Test
    fun featureVector_has16DimensionsWithinUnitRange() {
        val features = OrderDeepLearningEngine.buildFeatureVector(sampleUrgentInput())
        assertEquals(OrderDeepLearningEngine.FEATURE_DIM, features.size)
        for (value in features) {
            assertTrue("Feature value $value should be in [0.0, 1.0]", value in 0.0..1.0)
        }
    }

    @Test
    fun onlineLearning_improvesProbabilityAndCalibrationAfterCaptures() {
        val input = sampleUrgentInput()
        val before = OrderDeepLearningEngine.predictAndCalibrate(baseConfidenceScore = 76, input = input)

        for (i in 1..6) {
            OrderDeepLearningEngine.recordAndLearnUrgentCapture(
                context = null,
                fingerprint = "urgent_fp_$i",
                input = input.copy(priceWon = 18000 + i * 1000),
                capturedBitmap = null,
                isTruePositiveLabel = true
            )
        }

        val after = OrderDeepLearningEngine.predictAndCalibrate(baseConfidenceScore = 76, input = input)
        val stats = OrderDeepLearningEngine.getStats()

        assertEquals(6, stats.capturedCount)
        assertEquals(6, stats.positiveCount)
        assertEquals(6, stats.trainedSteps)
        assertTrue(
            "Expected neuralProbability (${after.neuralProbability}) to stay strong vs before (${before.neuralProbability})",
            after.neuralProbability >= before.neuralProbability - 0.001 && after.neuralProbability >= 0.95
        )
        assertTrue(
            "Expected confidence delta (${after.confidenceDeltaPoints}) > before (${before.confidenceDeltaPoints})",
            after.confidenceDeltaPoints > before.confidenceDeltaPoints
        )
        assertTrue("Expected positive confidence delta after positive learning", after.confidenceDeltaPoints > 0)
        assertTrue("Calibrated score should improve", after.calibratedScore > 76)
        assertTrue("Estimated accuracy should be >= 85%", stats.estimatedAccuracyPct >= 85)
    }

    @Test
    fun negativeFeedback_reducesFalsePositivePrediction() {
        val noisyInput = sampleUrgentInput(
            priceWon = 6500,
            quickType = "일반",
            cargo = "",
            hasLiteralQuick = false,
            buttonVerified = false,
            hasCrossContamination = true
        ).copy(
            visual = OrderDeepLearningEngine.VisualFeatureSummary(
                tealAcceptColorRatio = 0.05f,
                cardWhiteLuminanceRatio = 0.15f,
                badgeRedAmberRatio = 0.0f,
                badgeBlueCyanRatio = 0.0f,
                edgeSharpness = 0.2f,
                capturedBitmapAvailable = true
            )
        )

        OrderDeepLearningEngine.recordAndLearnUrgentCapture(
            context = null,
            fingerprint = "fp_false_alarm",
            input = noisyInput,
            capturedBitmap = null,
            isTruePositiveLabel = true
        )
        val sampleId = OrderDeepLearningEngine.getRecentSamples(1).first().id
        val beforeFeedback = OrderDeepLearningEngine.predictAndCalibrate(60, noisyInput)

        OrderDeepLearningEngine.applyUserFeedback(null, sampleId, isTruePositive = false)
        OrderDeepLearningEngine.applyUserFeedback(null, sampleId, isTruePositive = false)

        val afterFeedback = OrderDeepLearningEngine.predictAndCalibrate(60, noisyInput)
        assertTrue(
            "Expected probability to drop after negative feedback (${afterFeedback.neuralProbability} < ${beforeFeedback.neuralProbability})",
            afterFeedback.neuralProbability < beforeFeedback.neuralProbability
        )
    }

    @Test
    fun filterGate_appliesDlCalibrationDeltaAndClampsTo100() {
        val baseCandidate = AlertFilterGate.OrderCandidate(
            appPackage = "com.kakao.taxi.driver",
            category = AlarmCategory.URGENT,
            quickTypeLabel = "퀵 급송",
            cargoLabel = "중형",
            routeText = "순천 승주읍 -> 순천 연향동",
            priceWon = 22500,
            priceSourceLabel = "수락P",
            orderCode = "KJ9001",
            buttonVerified = true,
            isDetailSheet = false,
            isSingleOrderScreen = true,
            hasCrossContamination = false,
            dlCalibrationDelta = 0
        )

        val baseScore = AlertFilterGate.computeConfidenceScore(baseCandidate, consecutiveFrames = 2)
        val boostedScore = AlertFilterGate.computeConfidenceScore(
            baseCandidate.copy(dlCalibrationDelta = 12),
            consecutiveFrames = 2
        )
        val penalizedScore = AlertFilterGate.computeConfidenceScore(
            baseCandidate.copy(dlCalibrationDelta = -16),
            consecutiveFrames = 2
        )

        assertTrue("Boosted score ($boostedScore) should be <= 100 and >= base ($baseScore)", boostedScore in baseScore..100)
        assertEquals((baseScore - 16).coerceIn(0, 100), penalizedScore)
    }

    @Test
    fun acceptVisibleReAlert_allowsExactlyOneMoreAlertThenSuppresses() {
        val candidate = AlertFilterGate.OrderCandidate(
            appPackage = "com.kakao.taxi.driver",
            category = AlarmCategory.URGENT,
            quickTypeLabel = "퀵 급송",
            cargoLabel = "소형",
            routeText = "순천 조례동 -> 광양 마동",
            priceWon = 36800,
            priceSourceLabel = "수락P",
            orderCode = "KJ7001",
            buttonVerified = true,
            isSingleOrderScreen = true
        )

        // 1차 최초 알림 발동
        val first = AlertFilterGate.evaluateCandidate(candidate, nowMs = 10_000L)
        assertEquals(AlertFilterGate.OutputMode.NORMAL, first.outputMode)
        assertFalse(first.isReAlert)

        // 5초 뒤에는 중복 억제
        val tooSoon = AlertFilterGate.evaluateCandidate(candidate, nowMs = 15_000L)
        assertEquals(AlertFilterGate.OutputMode.SUPPRESSED, tooSoon.outputMode)

        // 수락 버튼이 계속 떠 있는 상태로 15초 이상 경과 → 정확히 1회 추가 재알림 허용
        val second = AlertFilterGate.evaluateCandidate(candidate, nowMs = 26_000L)
        assertEquals(AlertFilterGate.OutputMode.NORMAL, second.outputMode)
        assertTrue(second.isReAlert)

        // 3차 이후에는 수락이 계속 떠 있어도 완전 중복 억제
        val third = AlertFilterGate.evaluateCandidate(candidate, nowMs = 50_000L)
        assertEquals(AlertFilterGate.OutputMode.SUPPRESSED, third.outputMode)
        assertEquals(AlertFilterGate.GateReasonCode.DUP_ORDER, third.reasonCode)
    }

    @Test
    fun userTapDismiss_preventsEvenSingleReAlert() {
        val candidate = AlertFilterGate.OrderCandidate(
            appPackage = "com.kakao.taxi.driver",
            category = AlarmCategory.URGENT,
            quickTypeLabel = "퀵 급송",
            cargoLabel = "소형",
            routeText = "순천 조례동 -> 광양 마동",
            priceWon = 36800,
            priceSourceLabel = "수락P",
            orderCode = "KJ7002",
            buttonVerified = true,
            isSingleOrderScreen = true
        )

        val first = AlertFilterGate.evaluateCandidate(candidate, nowMs = 10_000L)
        assertEquals(AlertFilterGate.OutputMode.NORMAL, first.outputMode)

        // 사용자가 배너를 터치해 닫음 → 수락이 남아 있어도 재알림 금지
        AlertFilterGate.markOrderDismissedByUser(first.fingerprint, nowMs = 12_000L)
        val afterDismiss = AlertFilterGate.evaluateCandidate(candidate, nowMs = 30_000L)
        assertEquals(AlertFilterGate.OutputMode.SUPPRESSED, afterDismiss.outputMode)
        assertEquals(AlertFilterGate.GateReasonCode.DUP_ORDER, afterDismiss.reasonCode)
    }

    @Test
    fun resetAll_clearsSamplesAndSteps() {
        OrderDeepLearningEngine.recordAndLearnUrgentCapture(
            context = null,
            fingerprint = "fp_reset",
            input = sampleUrgentInput(),
            capturedBitmap = null,
            isTruePositiveLabel = true
        )
        assertEquals(1, OrderDeepLearningEngine.getStats().capturedCount)

        val resetStats = OrderDeepLearningEngine.resetAll(null)
        assertEquals(0, resetStats.capturedCount)
        assertEquals(0, resetStats.trainedSteps)
        assertEquals(0, resetStats.lastBoostPoints)
    }
}
