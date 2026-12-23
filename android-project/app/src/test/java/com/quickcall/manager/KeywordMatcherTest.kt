package com.quickcall.manager

import com.quickcall.manager.model.QuickCallStateRepository
import com.quickcall.manager.ocr.AutoAcceptEvaluator
import com.quickcall.manager.ocr.ButtonDetector
import com.quickcall.manager.ocr.KeywordMatcher
import com.quickcall.manager.ocr.PriceParser
import com.quickcall.manager.ocr.QuickType
import com.quickcall.manager.ocr.QuickTypeClassifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class KeywordMatcherTest {

    @Before
    fun setUp() {
        KeywordMatcher.resetDeduplication()
    }

    @Test
    fun classifiesSoloQuickAndCargoSizeCardsAsGeneralQuick() {
        val microCard = QuickTypeClassifier.classifyRawLines(
            listOf(
                "강남 도곡 1.2km",
                "퀵 초소형",
                "9,600 P",
                "수락"
            )
        )
        assertTrue(microCard.hasQuickBadge)
        assertTrue(microCard.isGeneralQuick)
        assertEquals(listOf(QuickType.GENERAL), microCard.detectedTypes)
        assertEquals("일반 퀵", microCard.displayLabel)

        val explicitGeneralCard = QuickTypeClassifier.classifyRawLines(
            listOf(
                "전남 광주 5.2km",
                "퀵 중형 일반",
                "14,700 P",
                "수락"
            )
        )
        assertTrue(explicitGeneralCard.isGeneralQuick)
        assertEquals(listOf(QuickType.GENERAL), explicitGeneralCard.detectedTypes)

        val shortDistFloatingCard = QuickTypeClassifier.classifyRawLines(
            listOf(
                "순천 왕조1 1....",
                "순천 ... 1.8km",
                "퀵 단거리 준비 ...",
                "4,400 P",
                "상세보기"
            )
        )
        assertTrue(shortDistFloatingCard.isGeneralQuick)

        val mediumTruncated = QuickTypeClassifier.classifyRawLines(
            listOf(
                "퀵 중형... 북구 용봉 6,804"
            )
        )
        assertTrue(mediumTruncated.isGeneralQuick)
        assertEquals("일반 퀵", mediumTruncated.displayLabel)
    }

    @Test
    fun classifiesStandaloneReservationBadgeOrderCard() {
        val standaloneRes = QuickTypeClassifier.classifyRawLines(
            listOf(
                "순천 왕조1 1.8km",
                "예약 소형",
                "11,900 P",
                "수락"
            )
        )
        assertTrue(standaloneRes.hasQuickBadge)
        assertFalse(standaloneRes.isGeneralQuick)
        assertEquals(listOf(QuickType.RESERVATION), standaloneRes.detectedTypes)
        assertEquals("퀵 · 예약", standaloneRes.displayLabel)
    }

    @Test
    fun avoidsFalseMatchOfSohyeongInsideChosohyeong() {
        val cargo = KeywordMatcher.matchCargoSizes("퀵 초소형 13:00 배송")
        assertEquals(listOf("초소형"), cargo)
        assertFalse(cargo.contains("소형"))
    }

    @Test
    fun classifiesQuickWithReservationAndMultiBadgeCombos() {
        val res = QuickTypeClassifier.classifyRawLines(
            listOf(
                "퀵 예약",
                "내일 11:00 픽업예약",
                "물품 정보 소형 세 변의 합 100cm 5kg 이하",
                "최종 수익 8,829 P"
            )
        )
        assertEquals(listOf(QuickType.RESERVATION), res.detectedTypes)
        assertEquals("퀵 · 예약", res.displayLabel)

        val expressRes = QuickTypeClassifier.classifyRawLines(listOf("KJ066YS 퀵 급송 예약"))
        assertEquals(listOf(QuickType.EXPRESS, QuickType.RESERVATION), expressRes.detectedTypes)
        assertEquals("퀵 · 급송 · 예약", expressRes.displayLabel)

        val halfDayBiz = QuickTypeClassifier.classifyRawLines(listOf("KJ02GWZ 퀵 반나절 비즈"))
        assertEquals(listOf(QuickType.HALF_DAY, QuickType.BIZ), halfDayBiz.detectedTypes)
        assertEquals("퀵 · 반나절 · 비즈", halfDayBiz.displayLabel)
    }

    @Test
    fun ignoresShopOrAddressNamesContainingSubTypeSubstring() {
        val cardWithBizStore = QuickTypeClassifier.classifyRawLines(
            listOf(
                "비즈타워 1.2km",
                "예약고객센터 3.4km",
                "퀵 소형",
                "9,800 P",
                "수락"
            )
        )
        assertTrue(cardWithBizStore.isGeneralQuick)
        assertEquals(listOf(QuickType.GENERAL), cardWithBizStore.detectedTypes)
        assertEquals("일반 퀵", cardWithBizStore.displayLabel)
    }

    @Test
    fun neverAcceptsDetailsButtonTextAndRecognizesTealAcceptText() {
        assertFalse(ButtonDetector.isAcceptButtonText("상세보기"))
        assertFalse(ButtonDetector.isAcceptButtonText("4,400 P 상세보기"))
        assertTrue(ButtonDetector.isExcludedButtonText("상세보기"))
        assertFalse(ButtonDetector.isAcceptButtonText("넘기기"))
        assertTrue(ButtonDetector.isAcceptButtonText("수락"))
        assertTrue(ButtonDetector.isAcceptButtonText("수락하기"))
        assertTrue(ButtonDetector.isAcceptButtonText("36,800 P 수락"))
        assertTrue(ButtonDetector.isAcceptButtonText("9,800 © 수락"))
        assertTrue(ButtonDetector.isAcceptButtonText("14,700 ℗ 수락"))
        assertTrue(ButtonDetector.isAcceptButtonText("P 수락"))
        assertTrue(ButtonDetector.isAcceptButtonText("[수락]"))
        assertTrue(ButtonDetector.isAcceptButtonText("● 수락"))
    }

    @Test
    fun parsesSupportOrderCodCardAndPrioritizesFinalProfitOnFullSheet() {
        val supportOrderEval = PriceParser.evaluateRawText(
            rawText = """
                퀵 배송 서포트 오더 작게 보기
                강남 도곡 1.2m
                종로 효제 8.9km
                퀵 초소형 13:00 배송
                착불 9,600 P
                넘기기 수락하기
            """.trimIndent(),
            minPriceWon = 6000,
            filterEnabled = true
        )
        assertTrue(supportOrderEval.meetsCondition)
        assertEquals(9600, supportOrderEval.primaryPriceWon)
        assertEquals("착불 단가", supportOrderEval.primarySourceLabel)

        val fullSheetEval = PriceParser.evaluateRawText(
            rawText = """
                퀵
                물품 정보 소형 세 변의 합 100cm 5kg 이하
                유의사항 제품값 영수증이랑 계좌 보내주시면 퀵비 15000원으로 쳐서 이따 오후 18시 30분에 일괄로 같이 보내드리겠습니다
                배송지에서 받아야 할 현금 착불 14,400원
                최종 수익 18,164원
                배송비 11,664원
                넘기기 수락하기
            """.trimIndent(),
            minPriceWon = 6000,
            filterEnabled = true
        )
        assertTrue(fullSheetEval.meetsCondition)
        assertEquals(18164, fullSheetEval.primaryPriceWon)
        assertEquals("최종 수익", fullSheetEval.primarySourceLabel)
        assertFalse(fullSheetEval.detectedPricesWon.contains(15000))
        assertFalse(fullSheetEval.detectedPricesWon.contains(14400))
    }

    @Test
    fun blocksLowFinalProfitEvenWhenCodIsHigh() {
        val priceEval = PriceParser.evaluateRawText(
            rawText = """
                퀵
                유의사항 물품값 25000원
                배송지에서 받아야 할 현금 착불 14,400원
                최종 수익 5,500원
            """.trimIndent(),
            minPriceWon = 6000,
            filterEnabled = true
        )
        assertEquals(5500, priceEval.primaryPriceWon)
        assertFalse(priceEval.meetsCondition)
    }

    @Test
    fun triggersGeneralQuickMicroCardAlert() {
        val lines = listOf(
            "강남 도곡 1.2km 종로 효제 8.9km",
            "퀵 초소형",
            "9,600 P",
            "수락"
        )
        val quickType = QuickTypeClassifier.classifyRawLines(lines)
        val match = KeywordMatcher.evaluate(
            ocrFullText = lines.joinToString("\n"),
            quickTypeClassification = quickType,
            enabledQuickTypes = setOf(QuickType.GENERAL),
            enabledCargoKeywords = setOf("초소형", "소형", "중형"),
            priceSatisfied = true,
            primaryPriceWon = 9600,
            nowEpochMs = 1000L
        )
        assertTrue(match.conditionMatched)
        assertTrue(match.shouldTriggerNewAlert)
        assertEquals("일반 퀵 · 초소형", match.summaryLabel)
    }

    @Test
    fun tracksAutoTouchRetriesAndKeepsOptionEnabledAfterAcceptOrDisappear() {
        QuickCallStateRepository.setAutoTouchEnabled(true)
        assertTrue(QuickCallStateRepository.uiState.value.autoTouchEnabled)

        QuickCallStateRepository.updateAutoTouchProgress(
            statusMessage = "오더카드 자동 수락 연속 터치 (3회 · '수락' 유지 중)",
            logMessage = "오더카드 자동 수락 연속 터치 (3회 · '수락' 유지 중)"
        )
        assertEquals(
            "오더카드 자동 수락 연속 터치 (3회 · '수락' 유지 중)",
            QuickCallStateRepository.uiState.value.autoTouchStatusMessage
        )

        QuickCallStateRepository.finishCurrentCardAutoTouch("오더카드 '수락' 사라짐(3회 터치 완료) — 옵션 유지 중, 다음 오더 대기")
        // 한 건 수락 후에도 옵션은 꺼지지 않고 계속 유지되어야 한다
        assertTrue(QuickCallStateRepository.uiState.value.autoTouchEnabled)
    }

    @Test
    fun generatesHumanLikeTouchIntervalsAndStrokeDurations() {
        repeat(20) {
            val interval = AutoAcceptEvaluator.nextHumanTouchDelayMs()
            val stroke = AutoAcceptEvaluator.nextHumanStrokeDurationMs()
            assertTrue(interval in 330L..564L)
            assertTrue(stroke in 65L..109L)
        }
    }

    @Test
    fun suppressesDuplicateAlertOnIdenticalScreen() {
        val first = KeywordMatcher.evaluate("퀵 급송 예약", priceSatisfied = true, primaryPriceWon = 21480, nowEpochMs = 1000L)
        val second = KeywordMatcher.evaluate("퀵 급송 예약", priceSatisfied = true, primaryPriceWon = 21480, nowEpochMs = 2000L)
        assertTrue(first.shouldTriggerNewAlert)
        assertFalse(second.shouldTriggerNewAlert)
    }

    @Test
    fun suppressesRepeatedAlertEvenWhenDistanceChangesWithinSameOrder() {
        val first = KeywordMatcher.evaluate(
            ocrFullText = "강남 신사 1.2km\n화성 동탄 36km\n퀵 소형\n36,800 P\n수락",
            priceSatisfied = true,
            primaryPriceWon = 36800,
            nowEpochMs = 10_000L
        )
        // 15초 뒤 거리 문구만 살짝 바뀐 동일 오더는 반복 알림 금지
        val secondSameOrder = KeywordMatcher.evaluate(
            ocrFullText = "강남 신사 1.1km\n화성 동탄 36km\n퀵 소형\n36,800 P\n수락",
            priceSatisfied = true,
            primaryPriceWon = 36800,
            nowEpochMs = 25_000L
        )
        assertTrue(first.shouldTriggerNewAlert)
        assertFalse(secondSameOrder.shouldTriggerNewAlert)

        // 조건 변경 등으로 중복 방지를 초기화하면 다시 알림 허용
        KeywordMatcher.resetDeduplication()
        val afterFilterChange = KeywordMatcher.evaluate(
            ocrFullText = "강남 신사 1.1km\n화성 동탄 36km\n퀵 소형\n36,800 P\n수락",
            priceSatisfied = true,
            primaryPriceWon = 36800,
            nowEpochMs = 26_000L
        )
        assertTrue(afterFilterChange.shouldTriggerNewAlert)
    }

    @Test
    fun updatesPerAppAccessibilityTargetSelection() {
        QuickCallStateRepository.setTargetAppRule(
            targetAllApps = false,
            packages = setOf("com.kakaomobility.picker"),
            summaryLabel = "카카오 T 픽커"
        )
        var state = QuickCallStateRepository.uiState.value
        assertFalse(state.targetAllApps)
        assertEquals(setOf("com.kakaomobility.picker"), state.targetAppPackages)
        assertEquals("카카오 T 픽커", state.targetAppSummary)

        QuickCallStateRepository.setTargetAppRule(
            targetAllApps = true,
            packages = emptySet(),
            summaryLabel = "모든 앱 (화면 전체)"
        )
        state = QuickCallStateRepository.uiState.value
        assertTrue(state.targetAllApps)
        assertTrue(state.targetAppPackages.isEmpty())
    }

    @Test
    fun triggersCheckAlertForQuickWithAcceptOrOver6000Won() {
        // 6,000원 미만 + 수락 없음 -> 확인알람 미발동
        val lowPriceCard = KeywordMatcher.evaluate(
            ocrFullText = "남구 효덕 6.0km\n퀵 반나절\n5,832",
            priceSatisfied = false,
            primaryPriceWon = 5832,
            nowEpochMs = 10_000L
        )
        assertFalse(lowPriceCard.shouldTriggerNewAlert)
        assertFalse(lowPriceCard.shouldTriggerCheckAlert)

        // 퀵 + 반나절 + 수락하기 (2가지 키워드 + 단가 미표시) -> 확인알람 발동, 긴급알람 미발동
        val quickWithAcceptOnly = KeywordMatcher.evaluate(
            ocrFullText = "전남 순천\n퀵 반나절 승용차\n내일 13:00 픽업\n넘기기\n수락하기",
            priceSatisfied = false,
            primaryPriceWon = null,
            nowEpochMs = 15_000L
        )
        assertFalse(quickWithAcceptOnly.shouldTriggerNewAlert)
        assertTrue(quickWithAcceptOnly.shouldTriggerCheckAlert)
        assertTrue(quickWithAcceptOnly.visibleCheckKeywords.containsAll(listOf("퀵", "반나절", "수락")))

        // 같은 확인 알람 화면은 3분 이내 반복 울림 억제
        val repeatedCheck = KeywordMatcher.evaluate(
            ocrFullText = "전남 순천\n퀵 반나절 승용차\n내일 13:00 픽업\n넘기기\n수락하기",
            priceSatisfied = false,
            primaryPriceWon = null,
            nowEpochMs = 20_000L
        )
        assertFalse(repeatedCheck.shouldTriggerCheckAlert)

        // '퀵' 글자 없는 일반 예약 화면은 확인알람 미발동
        val nonQuickKeywordsScreen = KeywordMatcher.evaluate(
            ocrFullText = "순천 왕조1\n예약 소형\n수락하기",
            priceSatisfied = false,
            primaryPriceWon = null,
            nowEpochMs = 25_000L
        )
        assertFalse(nonQuickKeywordsScreen.shouldTriggerCheckAlert)
    }

    @Test
    fun recognizesMergedCompoundQuickAndCargoBadgeTokens() {
        val mergedGeneral = QuickTypeClassifier.classifyRawLines(listOf("퀵초소형 9,600 P 수락"))
        assertTrue(mergedGeneral.hasQuickBadge)
        assertTrue(mergedGeneral.isGeneralQuick)

        val mergedExpress = QuickTypeClassifier.classifyRawLines(listOf("급송소형 15,600 P 수락"))
        assertTrue(mergedExpress.hasQuickBadge)
        assertEquals(listOf(QuickType.EXPRESS), mergedExpress.detectedTypes)

        val supportHeader = QuickTypeClassifier.classifyRawLines(listOf("퀵 배송 서포트 오더"))
        assertTrue(supportHeader.hasQuickBadge)
        assertTrue(supportHeader.isGeneralQuick)
    }

    @Test
    fun excludesNonQuickServicesLikeWalkAndDaeriEvenWithHighPrice() {
        val walkRow = QuickTypeClassifier.classifyRawLines(
            listOf("도보 준비 10분", "150m 60분 내", "234m 파리바게트 도곡캐슬", "2,500")
        )
        assertFalse(walkRow.hasQuickBadge)
        assertTrue(walkRow.isNonQuickService)
        assertEquals("도보", walkRow.nonQuickServiceLabel)

        val daeriRow = QuickTypeClassifier.classifyRawLines(
            listOf("대리", "성동구 25분", "150m 수서동 금호동 금호역", "추천가 27,000")
        )
        assertFalse(daeriRow.hasQuickBadge)
        assertTrue(daeriRow.isNonQuickService)
        assertEquals("대리", daeriRow.nonQuickServiceLabel)

        val daeriMatch = KeywordMatcher.evaluate(
            ocrFullText = "대리 소형 추천가 27,000",
            quickTypeClassification = daeriRow,
            enabledQuickTypes = QuickType.ALL_TYPES.toSet(),
            enabledCargoKeywords = setOf("초소형", "소형", "중형"),
            priceSatisfied = true,
            primaryPriceWon = 27000,
            nowEpochMs = 40_000L
        )
        assertFalse(daeriMatch.conditionMatched)
        assertFalse(daeriMatch.shouldTriggerNewAlert)
        assertFalse(daeriMatch.shouldTriggerCheckAlert)
        assertTrue(daeriMatch.visibleCheckKeywords.isEmpty())
    }

    @Test
    fun isolatesMultiRowOrdersAndEnforcesQuickTypeWhenPresent() {
        // 1건: [퀵] [급송] 소형 21,480원
        val row1Lines = listOf("퀵 급송 소형 강남", "3.7km 영등포 여의 학동", "21,480")
        val row1Price = PriceParser.evaluateRawText(row1Lines.joinToString("\n"), 6000, true)
        val row1Type = QuickTypeClassifier.classifyRawLines(row1Lines)
        assertEquals(21480, row1Price.primaryPriceWon)
        assertEquals(listOf(QuickType.EXPRESS), row1Type.detectedTypes)

        // 사용자가 '반나절'을 끄고 '급송'만 켠 상태에서 반나절+소형 15,000원 카드가 뜨면
        // 자동 터치 조건(conditionMatched)은 제외되지만, 6,000원 이상 모든 퀵이므로 긴급알람과 확인알람은 울려야 함
        val halfDayCard = QuickTypeClassifier.classifyRawLines(listOf("퀵 반나절 소형 15,000원"))
        val halfDayRejected = KeywordMatcher.evaluate(
            ocrFullText = "퀵 반나절 소형 15,000원",
            quickTypeClassification = halfDayCard,
            enabledQuickTypes = setOf(QuickType.EXPRESS),
            enabledCargoKeywords = setOf("소형"),
            priceSatisfied = true,
            primaryPriceWon = 15000,
            nowEpochMs = 50_000L
        )
        assertFalse(halfDayRejected.conditionMatched)
        assertTrue(halfDayRejected.shouldTriggerNewAlert)
        assertTrue(halfDayRejected.shouldTriggerCheckAlert)
    }

    @Test
    fun preventsSelfAppNotificationFeedbackLoop() {
        val selfNotificationText = "[확인 알람] 퀵 + 소형 감지 — 화면을 확인해 주세요."
        assertTrue(KeywordMatcher.isSelfAppOrNotificationLine(selfNotificationText))

        val headsUpText = "[긴급알람 · 자동터치] 일반 퀵 · 소형 (36,800원)"
        assertTrue(KeywordMatcher.isSelfAppOrNotificationLine(headsUpText))

        val appNameText = "퀵콜 매니저 실행 중"
        assertTrue(KeywordMatcher.isSelfAppOrNotificationLine(appNameText))

        val regularOrderText = "퀵 소형 36,800 P 수락"
        assertFalse(KeywordMatcher.isSelfAppOrNotificationLine(regularOrderText))
    }

    @Test
    fun checkAlertExcludesStandaloneQuickAndShortDistAndSupportsSimultaneousUrgent() {
        // 1) 퀵 글자 한 글자만 단독으로 있을 때: 확인알람 불가
        val soloQuick = KeywordMatcher.evaluate(
            ocrFullText = "서울 강남 1.2km\n퀵",
            priceSatisfied = false,
            primaryPriceWon = null,
            minPriceThresholdWon = 6000,
            nowEpochMs = 1000L
        )
        assertFalse(soloQuick.shouldTriggerCheckAlert)

        // 2) 단거리는 알림검색어에서 절대 제외
        val shortDist = KeywordMatcher.evaluate(
            ocrFullText = "순천 왕조1 1.8km\n퀵 단거리\n4,400 P\n상세보기",
            priceSatisfied = false,
            primaryPriceWon = 4400,
            minPriceThresholdWon = 6000,
            nowEpochMs = 2000L
        )
        assertFalse(shortDist.shouldTriggerCheckAlert)
        assertFalse(shortDist.visibleCheckKeywords.contains("단거리"))

        // 3) 퀵 + 금액 6,000원 이상: 6,000원 이상 모든 퀵은 긴급알람 무조건 울림 + 확인알람 동시 충족
        val quickWithPrice = KeywordMatcher.evaluate(
            ocrFullText = "강남 학동 3.7km\n퀵\n21,480",
            priceSatisfied = false,
            primaryPriceWon = 21480,
            minPriceThresholdWon = 6000,
            nowEpochMs = 3000L
        )
        assertTrue(quickWithPrice.shouldTriggerCheckAlert)
        assertTrue(quickWithPrice.shouldTriggerNewAlert)
        assertEquals("퀵 + 21,480원", quickWithPrice.checkAlertReason)

        // 4) 퀵 + 수락하기 (금액 6,000원 미만): 확인알람 허용 (퀵+제휴+소형 = 3가지이므로 긴급알람도 충족)
        val quickWithAccept = KeywordMatcher.evaluate(
            ocrFullText = "광양 중마동 2.9km\n퀵 제휴 소형\n수락하기",
            priceSatisfied = false,
            primaryPriceWon = 5000,
            minPriceThresholdWon = 6000,
            nowEpochMs = 4000L
        )
        assertTrue(quickWithAccept.shouldTriggerCheckAlert)
        assertTrue(quickWithAccept.checkAlertReason.startsWith("퀵 + "))

        // 5) 퀵 글자 없이 36,800 P + 수락만 있으면 비퀵/타앱 오알람 방지로 차단
        val noQuickWithAccept = KeywordMatcher.evaluate(
            ocrFullText = "서울 종로\n36,800 P\n수락",
            priceSatisfied = false,
            primaryPriceWon = 36800,
            minPriceThresholdWon = 6000,
            nowEpochMs = 5000L
        )
        assertFalse(noQuickWithAccept.shouldTriggerCheckAlert)
        assertFalse(noQuickWithAccept.shouldTriggerNewAlert)

        // 6) 퀵 + 예약 + 소형 + 8,829 P + 수락하기: 긴급알람과 확인알람 동시 충족!
        KeywordMatcher.resetDeduplication()
        val simultaneous = KeywordMatcher.evaluate(
            ocrFullText = "전남 순천\n퀵 예약\n물품 정보 소형\n최종 수익 8,829 P\n수락하기",
            priceSatisfied = true,
            primaryPriceWon = 8829,
            minPriceThresholdWon = 6000,
            nowEpochMs = 6000L
        )
        assertTrue(simultaneous.shouldTriggerNewAlert)
        assertTrue(simultaneous.shouldTriggerCheckAlert)
        assertEquals("퀵 + 예약 + 소형 + 수락 + 8,829원", simultaneous.checkAlertReason)
    }

    @Test
    fun urgentAlertTriggersUnconditionallyFor6000PlusQuickOr3PlusItems() {
        // 1) 6,000원 이상이면 단독 '퀵'도 무조건 긴급알람!
        val soloQuickOver6000 = KeywordMatcher.evaluate(
            ocrFullText = "강남 역삼\n퀵\n8,000",
            priceSatisfied = true,
            primaryPriceWon = 8000,
            minPriceThresholdWon = 6000,
            nowEpochMs = 1000L
        )
        assertTrue(soloQuickOver6000.shouldTriggerNewAlert)
        assertTrue(soloQuickOver6000.shouldTriggerCheckAlert)

        // 2) 단독 '예약 소형' + 11,900원 (퀵 유형 6,000원 이상) -> 모든 퀵 식별 및 긴급알람!
        val standaloneResOver6000 = KeywordMatcher.evaluate(
            ocrFullText = "순천 왕조1 1.8km\n예약 소형\n11,900 P\n수락",
            priceSatisfied = true,
            primaryPriceWon = 11900,
            minPriceThresholdWon = 6000,
            nowEpochMs = 2000L
        )
        assertTrue(standaloneResOver6000.shouldTriggerNewAlert)

        // 3) 단가 미표시여도 '퀵' + 후보 3가지 이상(퀵 + 급송 + 예약) -> 긴급알람 무조건 발동!
        val threeKeywordsNoPrice = KeywordMatcher.evaluate(
            ocrFullText = "여수 학동\n퀵 급송 예약",
            priceSatisfied = false,
            primaryPriceWon = null,
            minPriceThresholdWon = 6000,
            nowEpochMs = 3000L
        )
        assertTrue(threeKeywordsNoPrice.shouldTriggerNewAlert)

        // 4) '퀵 반나절 5,832원' -> 6,000원 미만 + 2가지만 존재 -> 긴급/확인 모두 미발동
        val twoKeywordsUnder6000 = KeywordMatcher.evaluate(
            ocrFullText = "남구 효덕 6.0km\n퀵 반나절\n5,832",
            priceSatisfied = false,
            primaryPriceWon = 5832,
            minPriceThresholdWon = 6000,
            nowEpochMs = 4000L
        )
        assertFalse(twoKeywordsUnder6000.shouldTriggerNewAlert)
        assertFalse(twoKeywordsUnder6000.shouldTriggerCheckAlert)
    }

    @Test
    fun suppressesJitterReAlertWithinOneSecondAcrossNodesAndOcr() {
        val firstScan = KeywordMatcher.evaluate(
            ocrFullText = "강남 도곡 2.5km 14:20\n퀵 급송 소형\n21,480",
            priceSatisfied = true,
            primaryPriceWon = 21480,
            minPriceThresholdWon = 6000,
            nowEpochMs = 10_000L
        )
        assertTrue(firstScan.shouldTriggerNewAlert)

        // 250ms 간격으로 거리·시간이 미세 변동되며 재스캔되어도 1초에 여러 번 울리지 않아야 함
        val secondScan = KeywordMatcher.evaluate(
            ocrFullText = "강남 도곡 2.4km 14:21\n퀵 급송 소형\n21,480",
            priceSatisfied = true,
            primaryPriceWon = 21480,
            minPriceThresholdWon = 6000,
            nowEpochMs = 10_250L
        )
        assertFalse(secondScan.shouldTriggerNewAlert)
        assertFalse(secondScan.shouldTriggerCheckAlert)
    }

    @Test
    fun blocksCheckAlertForSingleKeywordOrNonQuickApps() {
        val soloSubKeyword = KeywordMatcher.evaluate(
            ocrFullText = "일반 배차 안내\n예약\n화면 확인",
            priceSatisfied = false,
            primaryPriceWon = null,
            minPriceThresholdWon = 6000,
            nowEpochMs = 5_000L
        )
        assertFalse(soloSubKeyword.shouldTriggerNewAlert)
        assertFalse(soloSubKeyword.shouldTriggerCheckAlert)

        val walkAppText = KeywordMatcher.evaluate(
            ocrFullText = "도보 준비 10분\n소형\n수락\n8,500",
            priceSatisfied = true,
            primaryPriceWon = 8500,
            minPriceThresholdWon = 6000,
            nowEpochMs = 6_000L
        )
        assertFalse(walkAppText.conditionMatched)
        assertFalse(walkAppText.shouldTriggerNewAlert)
        assertFalse(walkAppText.shouldTriggerCheckAlert)
    }

    @Test
    fun computesStableCardKeyAcrossVolatileDistanceUpdates() {
        val key1 = AutoAcceptEvaluator.computeCardKey(
            lines = listOf("강남 신사 2.5km", "화성 동탄 36km", "퀵 소형", "36,800 P", "수락"),
            buttonBounds = null,
            primaryPriceWon = 36800
        )
        val key2 = AutoAcceptEvaluator.computeCardKey(
            lines = listOf("강남 신사 2.4km", "화성 동탄 35.8km", "퀵 소형", "36,800 P", "수락"),
            buttonBounds = null,
            primaryPriceWon = 36800
        )
        assertEquals(key1, key2)
    }

    @Test
    fun ignoresKakaoPickerWaitingChromeAndParsesVehicleBadgeRows() {
        // 1) 빈 '신규' 대기 화면의 상/하단 UI 문구(퀵 배송, 도보배송, 하차배송, 서포트모드, 내 오더 등)는 오알람 차단
        val emptyWaitingText = """
            퀵 배송
            도보배송
            하차배송
            대리
            퀵 서포트 모드 1장 받기 1/3건 >
            퀵·도보 오더카드 대기 중..
            리스트 설정
            가까운순
            10km
            서포트모드 7
            카드설정
            수요지도
            신규
            내 오더
        """.trimIndent()
        val emptyType = QuickTypeClassifier.classifyRawLines(emptyWaitingText.lines())
        val emptyEval = KeywordMatcher.evaluate(
            ocrFullText = emptyWaitingText,
            quickTypeClassification = emptyType,
            priceSatisfied = false,
            primaryPriceWon = null,
            nowEpochMs = 1_000L
        )
        assertFalse(emptyType.hasQuickBadge)
        assertFalse(emptyEval.shouldTriggerNewAlert)
        assertFalse(emptyEval.shouldTriggerCheckAlert)

        // 2) [퀵] [반나절] [승] [예약] 목록 행 + 6,561 단가 인식
        val rowLines = listOf("퀵 반나절 승 예약 내일", "순천 서면", "3.9km 순천장천", "6,561")
        val rowType = QuickTypeClassifier.classifyRawLines(rowLines)
        val rowPrice = PriceParser.evaluateRawText(rowLines.joinToString("\n"), 6000, true)
        assertTrue(rowType.hasQuickBadge)
        assertEquals(listOf(QuickType.HALF_DAY, QuickType.RESERVATION), rowType.detectedTypes)
        assertEquals(6561, rowPrice.primaryPriceWon)
        assertTrue(rowPrice.meetsCondition)

        // 3) 지도+바텀시트([퀵] [반나절] [승용차] [예약] + 내일 13:00 픽업예약 + 넘기기 | 수락하기) — 줄 분리도 정상 병합
        val mapSheetLines = listOf(
            "퀵",
            "반나절",
            "승용차",
            "예약",
            "내일 13:00 픽업예약",
            "전남광주 순천시 장천동 풀잎 픽업 3.9km",
            "전남광주 순천시 서면 동산초등학교 배송 4.7km",
            "넘기기",
            "수락하기"
        )
        val mapType = QuickTypeClassifier.classifyRawLines(mapSheetLines)
        val mapPrice = PriceParser.evaluateRawText(mapSheetLines.joinToString("\n"), 6000, true)
        val mapMatch = KeywordMatcher.evaluate(
            ocrFullText = mapSheetLines.joinToString("\n"),
            quickTypeClassification = mapType,
            priceSatisfied = mapPrice.meetsCondition,
            primaryPriceWon = mapPrice.primaryPriceWon,
            nowEpochMs = 2_000L
        )
        assertEquals(listOf(QuickType.HALF_DAY, QuickType.RESERVATION), mapType.detectedTypes)
        assertEquals(null, mapPrice.primaryPriceWon)
        assertTrue(mapMatch.shouldTriggerNewAlert)
        assertTrue(mapMatch.shouldTriggerCheckAlert)
        assertTrue(ButtonDetector.isAcceptButtonText("수락하기"))
        assertFalse(ButtonDetector.isAcceptButtonText("넘기기"))
    }

    @Test
    fun detectsAssignedMyOrderScreensToPreventFalseAlerts() {
        val myOrderTab = "퀵 최대 합짐 개수 6건\n20:01까지\n퀵\n픽업 덕연동 고스트 전자담배\n초소형\n한차배송 신청내역 보기".replace(" ", "")
        val reservedAssigned = "KJTPCPT 배정 취소\n예약 오더입니다 출발 시간까지 기다려주세요\n최종 수익 6,561 P\n물품 준비 요청".replace(" ", "")
        val pickupAssigned = "KJTPZ1D\n픽업을 완료해 주세요\n19:54 도착예상 고객에게 안내 중\n접수자 연락하기\n픽업 완료하기".replace(" ", "")
        val mapAssignedRemaining = "전체 핀 보기\n배송 8분 남음\n급송 퀵\n매곡동 서한이다음 106동\n픽업지: 해룡면\n소형".replace(" ", "")

        assertTrue(AutoAcceptEvaluator.isAssignedOrderScreenCompact(myOrderTab))
        assertTrue(AutoAcceptEvaluator.isAssignedOrderScreenCompact(reservedAssigned))
        assertTrue(AutoAcceptEvaluator.isAssignedOrderScreenCompact(pickupAssigned))
        assertTrue(AutoAcceptEvaluator.isAssignedOrderScreenCompact(mapAssignedRemaining))

        val hanchaRow = QuickTypeClassifier.classifyRawLines(listOf("한차 성동센터 박스당 1,950~4,750"))
        assertTrue(hanchaRow.isNonQuickService)
        assertEquals("한차", hanchaRow.nonQuickServiceLabel)
    }

    @Test
    fun capsEachAlertToLessThanThreeTimesPerScreen() {
        var urgentHits = 0
        var checkHits = 0

        // 동일 화면 내에서 단가가 1,000원씩 바뀌며 5번 연속 스캔되어도 각 알림은 3회 미만(최대 2회)으로 제한
        val prices = listOf(12000, 13000, 14000, 15000, 16000)
        prices.forEachIndexed { idx, price ->
            val res = KeywordMatcher.evaluate(
                ocrFullText = "강남 도곡 2.5km\n화성 동탄 12km\n퀵 급송 소형\n수락\n$price",
                priceSatisfied = true,
                primaryPriceWon = price,
                minPriceThresholdWon = 6000,
                nowEpochMs = 10_000L + idx * 5_000L
            )
            if (res.shouldTriggerNewAlert) urgentHits++
            if (res.shouldTriggerCheckAlert) checkHits++
        }

        assertTrue("Urgent alerts per screen must be < 3, was $urgentHits", urgentHits in 1..2)
        assertTrue("Check alerts per screen must be < 3, was $checkHits", checkHits in 1..2)
    }

    @Test
    fun togglesOcrAlarmIndependently() {
        QuickCallStateRepository.setOcrAlarmEnabled(false)
        assertFalse(QuickCallStateRepository.uiState.value.ocrAlarmEnabled)
        QuickCallStateRepository.setOcrAlarmEnabled(true)
        assertTrue(QuickCallStateRepository.uiState.value.ocrAlarmEnabled)
    }

    @Test
    fun blocksBlacklistedKeywordBelowExceptionPrice() {
        val lines = listOf(
            "강남 신사 2.5km",
            "퀵 소형",
            "생수 10박스 엘리베이터 없음",
            "8,000",
            "수락"
        )
        val text = lines.joinToString("\n")
        val quickType = QuickTypeClassifier.classifyRawLines(lines)
        val match = KeywordMatcher.evaluate(
            ocrFullText = text,
            quickTypeClassification = quickType,
            priceSatisfied = true,
            primaryPriceWon = 8000,
            excludedKeywords = setOf("생수", "케이크"),
            blacklistEnabled = true,
            blacklistExceptionPriceWon = 25000,
            nowEpochMs = 50000L
        )

        assertTrue(match.isBlacklisted)
        assertEquals("생수", match.blacklistedKeyword)
        assertFalse(match.isBlacklistExceptionHighProfit)
        // 1단계 차단: 자동 터치 및 긴급/확인 경보 일체 차단
        assertFalse(match.conditionMatched)
        assertFalse(match.shouldTriggerNewAlert)
        assertFalse(match.shouldTriggerCheckAlert)
    }

    @Test
    fun triggersCheckAlertForBlacklistedHighProfitAboveExceptionPrice() {
        val lines = listOf(
            "강남 신사 2.5km 화성 동탄 36km",
            "퀵 소형",
            "대형 3단 생크림 케이크 조심 운송",
            "28,000",
            "수락"
        )
        val text = lines.joinToString("\n")
        val quickType = QuickTypeClassifier.classifyRawLines(lines)
        val match = KeywordMatcher.evaluate(
            ocrFullText = text,
            quickTypeClassification = quickType,
            priceSatisfied = true,
            primaryPriceWon = 28000,
            excludedKeywords = setOf("생수", "케이크"),
            blacklistEnabled = true,
            blacklistExceptionPriceWon = 25000,
            nowEpochMs = 60000L
        )

        assertTrue(match.isBlacklisted)
        assertEquals("케이크", match.blacklistedKeyword)
        assertTrue(match.isBlacklistExceptionHighProfit)
        // 2단계 고단가 예외: 자동 터치 및 사이렌은 안전을 위해 차단, 파란 배너 확인알람만 허용
        assertFalse(match.conditionMatched)
        assertFalse(match.shouldTriggerNewAlert)
        assertTrue(match.shouldTriggerCheckAlert)
        assertTrue(match.checkAlertReason.contains("기피단어 [케이크] 포함 고단가(28,000원)"))
    }

    @Test
    fun triggersSmallPriceQuickAlertFor4374WonWithAcceptButton() {
        val lines = listOf(
            "순천 왕조1 2.2km",
            "순천 조례 1.8km",
            "퀵 반나절 초소형",
            "4,374 P",
            "수락"
        )
        val text = lines.joinToString("\n")
        val quickType = QuickTypeClassifier.classifyRawLines(lines)
        val match = KeywordMatcher.evaluate(
            ocrFullText = text,
            quickTypeClassification = quickType,
            priceSatisfied = false, // 6,000원 미달
            primaryPriceWon = 4374,
            minPriceThresholdWon = 6000,
            smallPriceAlarmEnabled = true,
            nowEpochMs = 70000L
        )

        assertTrue(match.isSmallPriceQuick)
        assertTrue(match.shouldTriggerSmallPriceAlert)
        assertTrue(match.smallPriceAlertReason.contains("4,374원"))
        // 소액 퀵은 긴급 알람(>=6,000원) 대상은 아님
        assertFalse(match.shouldTriggerNewAlert)
    }

    @Test
    fun triggersSmallPriceQuickAlertFor4197WonGeneralQuick() {
        val lines = listOf(
            "광양 광양 8.7km",
            "광양 광 700m",
            "퀵 소형",
            "4,197 P",
            "수락"
        )
        val text = lines.joinToString("\n")
        val quickType = QuickTypeClassifier.classifyRawLines(lines)
        val match = KeywordMatcher.evaluate(
            ocrFullText = text,
            quickTypeClassification = quickType,
            priceSatisfied = false,
            primaryPriceWon = 4197,
            minPriceThresholdWon = 6000,
            smallPriceAlarmEnabled = true,
            nowEpochMs = 80000L
        )

        assertTrue(match.isSmallPriceQuick)
        assertTrue(match.shouldTriggerSmallPriceAlert)
        assertTrue(match.smallPriceAlertReason.contains("4,197원"))
    }

    @Test
    fun excludesShortDistanceAndDetailsButtonEvenWithSmallPrice() {
        val lines = listOf(
            "순천 조곡 800m",
            "순천 ... 2.0km",
            "퀵 단거리 준비",
            "4,000 P",
            "상세보기"
        )
        val text = lines.joinToString("\n")
        val quickType = QuickTypeClassifier.classifyRawLines(lines)
        val match = KeywordMatcher.evaluate(
            ocrFullText = text,
            quickTypeClassification = quickType,
            priceSatisfied = false,
            primaryPriceWon = 4000,
            minPriceThresholdWon = 6000,
            smallPriceAlarmEnabled = true,
            nowEpochMs = 90000L
        )

        // '단거리' 단어 포함 및 '수락' 버튼 부재('상세보기')로 일체 차단
        assertFalse(match.isSmallPriceQuick)
        assertFalse(match.shouldTriggerSmallPriceAlert)
        assertFalse(match.shouldTriggerNewAlert)
        assertFalse(match.shouldTriggerCheckAlert)
    }

    @Test
    fun suppressesSmallPriceAlertWhenToggledOff() {
        val lines = listOf(
            "광양 광양 8.7km",
            "퀵 소형",
            "4,197 P",
            "수락"
        )
        val match = KeywordMatcher.evaluate(
            ocrFullText = lines.joinToString("\n"),
            priceSatisfied = false,
            primaryPriceWon = 4197,
            minPriceThresholdWon = 6000,
            smallPriceAlarmEnabled = false,
            nowEpochMs = 100000L
        )

        assertTrue(match.isSmallPriceQuick)
        assertFalse(match.shouldTriggerSmallPriceAlert)
    }

    @Test
    fun respectsScreenAlertLimitUnder3TimesForSmallPrice() {
        KeywordMatcher.resetDeduplication()
        val sameText = "광양 광양 8.7km\n퀵 소형\n4,197 P\n수락"
        val r1 = KeywordMatcher.evaluate(sameText, primaryPriceWon = 4197, minPriceThresholdWon = 6000, smallPriceAlarmEnabled = true, nowEpochMs = 1000L)
        val r2 = KeywordMatcher.evaluate(sameText, primaryPriceWon = 4197, minPriceThresholdWon = 6000, smallPriceAlarmEnabled = true, nowEpochMs = 2000L)
        assertTrue(r1.shouldTriggerSmallPriceAlert)
        assertFalse(r2.shouldTriggerSmallPriceAlert)

        KeywordMatcher.resetDeduplication()
        var smallPriceHits = 0
        val prices = listOf(4100, 4200, 4300, 4400, 4500)
        prices.forEachIndexed { idx, price ->
            val res = KeywordMatcher.evaluate(
                ocrFullText = "광양 광양 8.7km\n광양 700m\n퀵 소형\n$price P\n수락",
                priceSatisfied = false,
                primaryPriceWon = price,
                minPriceThresholdWon = 6000,
                smallPriceAlarmEnabled = true,
                nowEpochMs = 10_000L + idx * 5_000L
            )
            if (res.shouldTriggerSmallPriceAlert) smallPriceHits++
        }
        assertTrue("Small-price alerts per screen must be < 3, was $smallPriceHits", smallPriceHits in 1..2)
    }

    @Test
    fun keepsSmallPriceAndCheckAlertDeduplicationIndependent() {
        KeywordMatcher.resetDeduplication()
        val firstSmall = KeywordMatcher.evaluate(
            ocrFullText = "순천 왕조1 2.2km\n순천 조례 1.8km\n퀵 반나절 초소형\n4,374 P\n수락",
            priceSatisfied = false,
            primaryPriceWon = 4374,
            minPriceThresholdWon = 6000,
            smallPriceAlarmEnabled = true,
            nowEpochMs = 1000L
        )
        assertTrue(firstSmall.shouldTriggerSmallPriceAlert)

        // 다른 소액 퀵 건(금액·유형 다름)은 이전 확인알람 키와 무관하게 정상 감지되어야 함
        val secondSmallDifferent = KeywordMatcher.evaluate(
            ocrFullText = "광양 광양 8.7km\n광양 700m\n퀵 소형\n4,197 P\n수락",
            priceSatisfied = false,
            primaryPriceWon = 4197,
            minPriceThresholdWon = 6000,
            smallPriceAlarmEnabled = true,
            nowEpochMs = 2000L
        )
        assertTrue(secondSmallDifferent.shouldTriggerSmallPriceAlert)
    }

    @Test
    fun separatesUrgentCheckSmallPriceTogglesSoundsAndTargetApps() {
        QuickCallStateRepository.setAlarmCategoryEnabled(com.quickcall.manager.model.AlarmCategory.URGENT, false)
        QuickCallStateRepository.setAlarmCategoryEnabled(com.quickcall.manager.model.AlarmCategory.CHECK, true)
        QuickCallStateRepository.setAlarmCategoryEnabled(com.quickcall.manager.model.AlarmCategory.SMALL_PRICE, false)

        QuickCallStateRepository.setAlarmCategorySoundEnabled(com.quickcall.manager.model.AlarmCategory.URGENT, false)
        QuickCallStateRepository.setAlarmCategorySoundEnabled(com.quickcall.manager.model.AlarmCategory.CHECK, true)
        QuickCallStateRepository.setAlarmCategorySoundEnabled(com.quickcall.manager.model.AlarmCategory.SMALL_PRICE, false)

        QuickCallStateRepository.setAlarmCategorySoundRule(
            com.quickcall.manager.model.AlarmCategory.CHECK,
            "content://settings/system/notification_sound",
            "확인 기본음"
        )
        QuickCallStateRepository.setAlarmCategoryTargetAppRule(
            category = com.quickcall.manager.model.AlarmCategory.URGENT,
            targetAllApps = false,
            packages = setOf("com.kakaomobility.picker"),
            summaryLabel = "카카오 T 픽커"
        )
        QuickCallStateRepository.setAlarmCategoryTargetAppRule(
            category = com.quickcall.manager.model.AlarmCategory.CHECK,
            targetAllApps = true,
            packages = emptySet(),
            summaryLabel = "모든 앱 (화면 전체)"
        )

        val state = QuickCallStateRepository.uiState.value
        assertFalse(state.urgentAlarmEnabled)
        assertTrue(state.checkAlarmEnabled)
        assertFalse(state.smallPriceAlarmEnabled)
        assertFalse(state.urgentSoundEnabled)
        assertTrue(state.checkSoundEnabled)
        assertFalse(state.smallPriceSoundEnabled)
        assertEquals("확인 기본음", state.checkSoundTitle)
        assertFalse(state.urgentTargetAllApps)
        assertEquals(setOf("com.kakaomobility.picker"), state.urgentTargetAppPackages)
        assertTrue(state.checkTargetAllApps)
    }

    @Test
    fun smallPrice3000RangeTriggersBothSmallPriceAndCheckAlertWhenMatched() {
        KeywordMatcher.resetDeduplication()
        val lines = listOf(
            "순천 조곡 1.1km",
            "순천 연향 2.0km",
            "퀵 소형",
            "3,400 P",
            "수락"
        )
        val text = lines.joinToString("\n")
        val quickType = QuickTypeClassifier.classifyRawLines(lines)
        val priceEval = PriceParser.evaluateRawText(text, minPriceWon = 6000, filterEnabled = true)
        assertEquals(3400, priceEval.primaryPriceWon)

        val match = KeywordMatcher.evaluate(
            ocrFullText = text,
            quickTypeClassification = quickType,
            priceSatisfied = priceEval.meetsCondition,
            primaryPriceWon = priceEval.primaryPriceWon,
            minPriceThresholdWon = 6000,
            smallPriceAlarmEnabled = true,
            nowEpochMs = 10_000L
        )
        assertTrue(match.isSmallPriceQuick)
        assertTrue(match.shouldTriggerSmallPriceAlert)
        assertTrue(match.shouldTriggerCheckAlert)
        assertFalse(match.shouldTriggerNewAlert)

        // 6,000원 이상이면 소액 퀵 알람 대상에서 제외되고 긴급알람이 울려야 함
        val over6000 = KeywordMatcher.evaluate(
            ocrFullText = "순천 조곡 1.1km\n퀵 소형\n6,000 P\n수락",
            priceSatisfied = true,
            primaryPriceWon = 6000,
            minPriceThresholdWon = 6000,
            smallPriceAlarmEnabled = true,
            nowEpochMs = 20_000L
        )
        assertFalse(over6000.isSmallPriceQuick)
        assertFalse(over6000.shouldTriggerSmallPriceAlert)
        assertTrue(over6000.shouldTriggerNewAlert)
    }

    @Test
    fun filtersSelfAppLogsAndConfigLinesFromOcr() {
        assertTrue(KeywordMatcher.isSelfAppOrNotificationLine("21:56:53 [기록] 확인알람 발동"))
        assertTrue(KeywordMatcher.isSelfAppOrNotificationLine("인식된 검색어: 퀵 + 반나절"))
        assertTrue(KeywordMatcher.isSelfAppOrNotificationLine("긴급알람 적용 앱: 카카오 T 픽커"))
        assertTrue(KeywordMatcher.isSelfAppOrNotificationLine("소액 퀵 수락 [일반 퀵] 4,197원"))
        assertFalse(KeywordMatcher.isSelfAppOrNotificationLine("강남 신사 2.5km 퀵 소형 16,000 P 수락"))
    }

    @Test
    fun detailSheetHonorsUserFiltersBelow6000AndAlwaysUrgentsAbove6000() {
        KeywordMatcher.resetDeduplication()
        // 사용자가 '급송'만 켠 상태에서 반나절+승용차+예약 상세('수락하기', 단가 미표시)는 제외
        val unmatchedDetail = KeywordMatcher.evaluate(
            ocrFullText = "퀵 반나절 승용차 예약\n내일 13:00 픽업예약\n넘기기\n수락하기",
            enabledQuickTypes = setOf(QuickType.EXPRESS),
            enabledCargoKeywords = setOf("소형"),
            priceSatisfied = false,
            primaryPriceWon = null,
            isDetailSheet = true,
            buttonVerified = true,
            nowEpochMs = 1_000L
        )
        assertFalse(unmatchedDetail.shouldTriggerNewAlert)
        assertFalse(unmatchedDetail.shouldTriggerCheckAlert)

        // 단가가 6,000원 이상이면 필터와 무관하게 무조건 단가/긴급 + 확인알람 발동
        val matchedOver6000Detail = KeywordMatcher.evaluate(
            ocrFullText = "퀵 반나절 소형\n최종 수익 9,200원\n넘기기\n수락하기",
            enabledQuickTypes = setOf(QuickType.EXPRESS),
            enabledCargoKeywords = setOf("중형"),
            priceSatisfied = true,
            primaryPriceWon = 9200,
            isDetailSheet = true,
            buttonVerified = true,
            nowEpochMs = 2_000L
        )
        assertTrue(matchedOver6000Detail.shouldTriggerNewAlert)
        assertTrue(matchedOver6000Detail.shouldTriggerCheckAlert)
    }

    @Test
    fun evaluatesMultiOrderRowsInDescendingPriceOrderOnceWithoutInfiniteRepeat() {
        KeywordMatcher.resetDeduplication()
        val rows = listOf(
            "강남 신사 2.5km\n퀵 소형 배송\n16,000 P\n수락" to 16000,
            "마포 공덕 1.8km\n퀵 중형 배송\n20,000 P\n수락" to 20000,
            "서초 교대 1.2km\n퀵 반나절 배송\n22,000 P\n수락" to 22000,
            "인천 부평 2.8km\n퀵 급송 배송\n24,000 P\n수락" to 24000,
            "대구 수성 2.2km\n퀵 예약 배송\n19,000 P\n수락" to 19000
        ).sortedByDescending { it.second }

        val firstPassTriggeredPrices = mutableListOf<Int>()
        rows.forEachIndexed { idx, (text, price) ->
            val qt = QuickTypeClassifier.classifyRawLines(text.lines())
            val res = KeywordMatcher.evaluateOrderRow(
                ocrFullText = text,
                quickTypeClassification = qt,
                enabledQuickTypes = QuickType.ALL_TYPES.toSet(),
                enabledCargoKeywords = KeywordMatcher.CARGO_KEYWORDS.toSet(),
                priceSatisfied = true,
                primaryPriceWon = price,
                minPriceThresholdWon = 6000,
                nowEpochMs = 10_000L,
                recordCooldown = true,
                yBucketHint = idx
            )
            if (res.shouldTriggerNewAlert && res.shouldTriggerCheckAlert) {
                firstPassTriggeredPrices.add(price)
            }
        }
        assertEquals(listOf(24000, 22000, 20000, 19000, 16000), firstPassTriggeredPrices)

        // 동일 화면 재스캔 시 무한 반복 금지 (모두 false)
        val secondPassTriggeredCount = rows.mapIndexed { idx, (text, price) ->
            val qt = QuickTypeClassifier.classifyRawLines(text.lines())
            KeywordMatcher.evaluateOrderRow(
                ocrFullText = text,
                quickTypeClassification = qt,
                enabledQuickTypes = QuickType.ALL_TYPES.toSet(),
                enabledCargoKeywords = KeywordMatcher.CARGO_KEYWORDS.toSet(),
                priceSatisfied = true,
                primaryPriceWon = price,
                minPriceThresholdWon = 6000,
                nowEpochMs = 11_000L,
                recordCooldown = true,
                yBucketHint = idx
            )
        }.count { it.shouldTriggerNewAlert || it.shouldTriggerCheckAlert }
        assertEquals(0, secondPassTriggeredCount)
    }
}
