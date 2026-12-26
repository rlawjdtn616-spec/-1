package com.quickcall.manager.ocr

import android.graphics.PointF
import android.graphics.Rect
import com.google.mlkit.vision.text.Text
import com.quickcall.manager.model.AcceptButtonVerification
import com.quickcall.manager.model.AutoTouchSpeedMode
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/**
 * 화면 유형(모달 팝업 / 배정 화면 / 단일 오더 상세 / 다중 오더 목록·카드)을 먼저 판별하고,
 * 다중 오더 화면에서는 Y축(및 2열 그리드 X축)을 기준으로 배정건별 범위를 정확히 분리해
 * 퀵 유형·물품 크기·단가·수락 버튼을 건별로 매칭하는 통합 평가기.
 */
object AutoAcceptEvaluator {

    val ASSIGNMENT_SCREEN_MARKERS = listOf(
        "픽업지로출발",
        "픽업을완료해",
        "배송을완료해",
        "픽업완료하기",
        "배송완료하기",
        "물품준비요청",
        "배정취소",
        "오더번호안내",
        "고객에게오더번호",
        "최대합짐개수",
        "한차배송신청내역",
        "전체핀보기",
        "예약오더입니다",
        "출발시간까지기다려주세요",
        "도착예상",
        "고객에게안내중",
        "접수자연락하기",
        "도움이필요하신가요",
        "추가요금안내"
    )

    private val ASSIGNMENT_TIME_REMAINING_REGEX = Regex("""(?:배송|픽업)\s*\d+\s*분\s*남음""")

    fun isAssignedOrderScreenCompact(compactFullText: String): Boolean {
        return ASSIGNMENT_SCREEN_MARKERS.any { compactFullText.contains(it) } ||
            ASSIGNMENT_TIME_REMAINING_REGEX.containsMatchIn(compactFullText)
    }

    private val POPUP_BLOCKING_PHRASES = listOf(
        "확인했어요",
        "오더번호안내",
        "다른물품을잘못전달받지",
        "오더유형안내",
        "카카오T비즈니스회원의",
        "제휴퀵서비스사의오더"
    )

    private val DETAIL_SHEET_STRONG_MARKERS = listOf(
        "최종수익",
        "예상수익",
        "총수익",
        "서포트오더",
        "물품정보"
    )

    data class NodeSnapshot(
        val windowId: Int,
        val text: String,
        val contentDescription: String,
        val bounds: Rect,
        val isClickable: Boolean,
        val clickableContainerBounds: Rect? = null
    ) {
        val primaryLabel: String
            get() = when {
                text.isNotBlank() && contentDescription.isNotBlank() && text != contentDescription ->
                    "$text $contentDescription"
                text.isNotBlank() -> text
                else -> contentDescription
            }.trim()
    }

    data class OrderAlertItem(
        val quickTypeInfo: QuickTypeClassification,
        val priceEval: PriceParser.PriceEvaluation,
        val match: KeywordMatcher.MatchResult,
        val buttonStatus: AcceptButtonVerification,
        val cardKey: String,
        val isDetailSheet: Boolean = false,
        val rawText: String = "",
        val hasCrossContamination: Boolean = false
    )

    data class CardEvaluationBundle(
        val quickTypeInfo: QuickTypeClassification,
        val priceEval: PriceParser.PriceEvaluation,
        val match: KeywordMatcher.MatchResult,
        val buttonStatus: AcceptButtonVerification,
        val hasAssignmentTransition: Boolean,
        val hasQualifyingAcceptCard: Boolean,
        val screenTypeLabel: String = "",
        val parsedOrderCount: Int = 0,
        val parsedOrderSummaries: List<String> = emptyList(),
        val activeCardKey: String = "",
        val evaluatedOrders: List<OrderAlertItem> = emptyList()
    )

    private data class GeoItem(
        val text: String,
        val box: Rect,
        val windowId: Int = 0
    )

    private data class BadgeRowAnchor(
        val box: Rect,
        val isNonQuick: Boolean,
        val label: String
    )

    private data class OrderSegment(
        val region: Rect,
        val button: AcceptButtonVerification?,
        val lines: List<String>
    )

    private data class EvaluatedSegment(
        val segment: OrderSegment,
        val quickTypeInfo: QuickTypeClassification,
        val priceEval: PriceParser.PriceEvaluation,
        val match: KeywordMatcher.MatchResult,
        val buttonStatus: AcceptButtonVerification,
        val summaryLine: String,
        val cardKey: String
    ) {
        val isQualifyingWithButton: Boolean
            get() = !quickTypeInfo.isNonQuickService &&
                match.conditionMatched &&
                priceEval.meetsCondition &&
                buttonStatus.isVerified &&
                buttonStatus.boundsInScreen != null &&
                !buttonStatus.popupBlocked

        val isQualifyingRow: Boolean
            get() = !quickTypeInfo.isNonQuickService &&
                match.conditionMatched &&
                priceEval.meetsCondition
    }

    fun nextHumanTouchDelayMs(mode: AutoTouchSpeedMode = AutoTouchSpeedMode.AVERAGE): Long =
        Random.nextLong(mode.minDelayMs, mode.maxDelayMs + 1L)

    fun nextHumanStrokeDurationMs(mode: AutoTouchSpeedMode = AutoTouchSpeedMode.AVERAGE): Long =
        Random.nextLong(mode.minStrokeMs, mode.maxStrokeMs + 1L)

    fun pickHumanTapPoint(rect: Rect): PointF {
        val marginX = min(6, max(1, rect.width() / 6))
        val marginY = min(6, max(1, rect.height() / 6))
        val jitterX = max(1, min(8, rect.width() / 8))
        val jitterY = max(1, min(6, rect.height() / 8))

        val offsetX = Random.nextInt(-jitterX, jitterX + 1)
        val offsetY = Random.nextInt(-jitterY, jitterY + 1)

        val minX = rect.left + marginX
        val maxX = max(minX, rect.right - marginX)
        val minY = rect.top + marginY
        val maxY = max(minY, rect.bottom - marginY)

        val tapX = (rect.centerX() + offsetX).coerceIn(minX, maxX).toFloat()
        val tapY = (rect.centerY() + offsetY).coerceIn(minY, maxY).toFloat()
        return PointF(tapX, tapY)
    }

    fun evaluateVisionText(
        visionText: Text,
        widthSnapshot: Int,
        heightSnapshot: Int,
        dpiSnapshot: Int,
        minPriceWon: Int,
        priceFilterEnabled: Boolean,
        enabledQuickTypes: Set<QuickType>,
        enabledCargoKeywords: Set<String>,
        excludedCardKeys: Set<String> = emptySet(),
        now: Long = System.currentTimeMillis(),
        excludedKeywords: Set<String> = emptySet(),
        blacklistEnabled: Boolean = false,
        blacklistExceptionPriceWon: Int = 25000,
        smallPriceAlarmEnabled: Boolean = true,
        smallPriceThresholdWon: Int = PriceParser.DEFAULT_MIN_PRICE_WON,
        excludeOverlayRects: List<Rect> = emptyList()
    ): CardEvaluationBundle {
        val buttonStatus = ButtonDetector.detectAcceptButton(
            visionText = visionText,
            screenWidthPx = widthSnapshot,
            screenHeightPx = heightSnapshot,
            densityDpi = dpiSnapshot,
            excludeOverlayRects = excludeOverlayRects
        )
        if (buttonStatus.popupBlocked) {
            return CardEvaluationBundle(
                quickTypeInfo = QuickTypeClassifier.classify(visionText, screenHeightPx = heightSnapshot),
                priceEval = PriceParser.evaluateRawText("", minPriceWon, priceFilterEnabled),
                match = KeywordMatcher.evaluate(
                    ocrFullText = "",
                    enabledQuickTypes = enabledQuickTypes,
                    enabledCargoKeywords = enabledCargoKeywords,
                    priceSatisfied = false,
                    minPriceThresholdWon = minPriceWon,
                    priceFilterEnabled = priceFilterEnabled,
                    smallPriceThresholdWon = smallPriceThresholdWon,
                    nowEpochMs = now,
                    recordCooldown = false,
                    excludedKeywords = excludedKeywords,
                    blacklistEnabled = blacklistEnabled,
                    blacklistExceptionPriceWon = blacklistExceptionPriceWon
                ),
                buttonStatus = buttonStatus,
                hasAssignmentTransition = false,
                hasQualifyingAcceptCard = false,
                screenTypeLabel = "안내 팝업 가림"
            )
        }

        val allButtons = ButtonDetector.detectAcceptButtons(
            visionText = visionText,
            screenWidthPx = widthSnapshot,
            screenHeightPx = heightSnapshot,
            densityDpi = dpiSnapshot,
            excludeOverlayRects = excludeOverlayRects
        )

        val geoItems = mutableListOf<GeoItem>()
        val sanitizedLinesList = mutableListOf<String>()
        for (block in visionText.textBlocks) {
            for (line in block.lines) {
                val trimmed = line.text.trim()
                if (trimmed.isEmpty() || KeywordMatcher.isSelfAppOrNotificationLine(trimmed)) continue
                val box = line.boundingBox
                if (box != null && isInsideExcludedOverlay(box, excludeOverlayRects)) continue
                sanitizedLinesList.add(trimmed)
                if (box != null) {
                    geoItems.add(GeoItem(trimmed, box))
                }
            }
        }
        val sanitizedLines = sanitizedLinesList.toList()
        val sanitizedFullText = sanitizedLines.joinToString("\n")
        val compactFullText = sanitizedFullText.replace(" ", "").replace("\n", "")
        val hasAssignmentTransition = isAssignedOrderScreenCompact(compactFullText)
        val hasDetailSheetMarker = isSingleDetailSheetText(compactFullText, allButtons)

        if (hasDetailSheetMarker) {
            val allowCompactOverAssignment = buttonStatus.isCompactCardButton && buttonStatus.isVerified
            val blockedByAssignment = hasAssignmentTransition && !allowCompactOverAssignment
            val quickTypeInfo = QuickTypeClassifier.classifyRawLines(sanitizedLines)
            val priceEval = PriceParser.evaluate(
                visionText = visionText,
                minPriceWon = minPriceWon,
                filterEnabled = priceFilterEnabled,
                acceptButtonBounds = buttonStatus.boundsInScreen,
                excludeOverlayRects = excludeOverlayRects
            )
            val detailYBucket = (buttonStatus.boundsInScreen?.centerY() ?: 0) / 140
            val rawMatch = KeywordMatcher.evaluate(
                ocrFullText = sanitizedFullText,
                quickTypeClassification = quickTypeInfo,
                enabledQuickTypes = enabledQuickTypes,
                enabledCargoKeywords = enabledCargoKeywords,
                priceSatisfied = priceEval.meetsCondition,
                primaryPriceWon = priceEval.primaryPriceWon,
                minPriceThresholdWon = minPriceWon,
                priceFilterEnabled = priceFilterEnabled,
                smallPriceThresholdWon = smallPriceThresholdWon,
                nowEpochMs = now,
                recordCooldown = !blockedByAssignment,
                excludedKeywords = excludedKeywords,
                blacklistEnabled = blacklistEnabled,
                blacklistExceptionPriceWon = blacklistExceptionPriceWon,
                smallPriceAlarmEnabled = smallPriceAlarmEnabled,
                isDetailSheet = true,
                buttonVerified = buttonStatus.isVerified,
                yBucketHint = detailYBucket
            )
            val match = if (blockedByAssignment) {
                rawMatch.copy(
                    shouldTriggerNewAlert = false,
                    shouldTriggerCheckAlert = false,
                    shouldTriggerSmallPriceAlert = false
                )
            } else {
                rawMatch
            }
            val detailCardKey = computeCardKey(sanitizedLines, buttonStatus.boundsInScreen, priceEval.primaryPriceWon)
            val isExhaustedCard = excludedCardKeys.contains(detailCardKey)
            val hasQualifying = !blockedByAssignment &&
                !isExhaustedCard &&
                buttonStatus.isVerified &&
                buttonStatus.boundsInScreen != null &&
                match.conditionMatched &&
                priceEval.meetsCondition

            val rowSummary = formatRowSummary(1, quickTypeInfo, priceEval, buttonStatus)
            val singleItem = if (!blockedByAssignment && !quickTypeInfo.isNonQuickService) {
                listOf(
                    OrderAlertItem(
                        quickTypeInfo = quickTypeInfo,
                        priceEval = priceEval,
                        match = match,
                        buttonStatus = buttonStatus,
                        cardKey = detailCardKey,
                        isDetailSheet = true,
                        rawText = sanitizedFullText,
                        hasCrossContamination = false
                    )
                )
            } else {
                emptyList()
            }
            return CardEvaluationBundle(
                quickTypeInfo = quickTypeInfo,
                priceEval = priceEval,
                match = match,
                buttonStatus = buttonStatus,
                hasAssignmentTransition = blockedByAssignment,
                hasQualifyingAcceptCard = hasQualifying,
                screenTypeLabel = if (blockedByAssignment) "배정 완료 화면" else "오더 상세 시트 (단일 건)",
                parsedOrderCount = 1,
                parsedOrderSummaries = listOf(rowSummary),
                activeCardKey = detailCardKey,
                evaluatedOrders = singleItem
            )
        }

        val bundle = evaluateMultiRowItems(
            geoItems = geoItems,
            buttons = allButtons,
            fallbackButtonStatus = buttonStatus,
            screenWidthPx = widthSnapshot,
            screenHeightPx = heightSnapshot,
            densityDpi = dpiSnapshot,
            minPriceWon = minPriceWon,
            priceFilterEnabled = priceFilterEnabled,
            enabledQuickTypes = enabledQuickTypes,
            enabledCargoKeywords = enabledCargoKeywords,
            excludedCardKeys = excludedCardKeys,
            hasAssignmentTransition = hasAssignmentTransition,
            rawScreenTextFallback = sanitizedFullText,
            now = now,
            excludedKeywords = excludedKeywords,
            blacklistEnabled = blacklistEnabled,
            blacklistExceptionPriceWon = blacklistExceptionPriceWon,
            smallPriceAlarmEnabled = smallPriceAlarmEnabled,
            smallPriceThresholdWon = smallPriceThresholdWon
        )
        return bundle
    }

    private fun isInsideExcludedOverlay(box: Rect, excludeOverlayRects: List<Rect>): Boolean {
        if (excludeOverlayRects.isEmpty()) return false
        return excludeOverlayRects.any { overlay ->
            Rect.intersects(overlay, box) || overlay.contains(box.centerX(), box.centerY())
        }
    }

    fun evaluateAccessibilityNodes(
        nodes: List<NodeSnapshot>,
        screenWidthPx: Int,
        screenHeightPx: Int,
        densityDpi: Int,
        minPriceWon: Int,
        priceFilterEnabled: Boolean,
        enabledQuickTypes: Set<QuickType>,
        enabledCargoKeywords: Set<String>,
        excludedCardKeys: Set<String> = emptySet(),
        now: Long = System.currentTimeMillis(),
        excludedKeywords: Set<String> = emptySet(),
        blacklistEnabled: Boolean = false,
        blacklistExceptionPriceWon: Int = 25000,
        smallPriceAlarmEnabled: Boolean = true,
        smallPriceThresholdWon: Int = PriceParser.DEFAULT_MIN_PRICE_WON
    ): CardEvaluationBundle {
        if (nodes.isEmpty() || screenWidthPx <= 0 || screenHeightPx <= 0) {
            return emptyBundle("접근성 화면 노드가 비어 있습니다.")
        }

        val filteredNodes = nodes.filter { node ->
            val label = node.primaryLabel
            label.isNotBlank() && !KeywordMatcher.isSelfAppOrNotificationLine(label)
        }
        val allLabels = filteredNodes.map { it.primaryLabel }
        val fullCompact = allLabels.joinToString("").replace(" ", "").replace("\n", "")
        val hasBlockingPopup = POPUP_BLOCKING_PHRASES.any { fullCompact.contains(it.replace(" ", "")) }
        if (hasBlockingPopup) {
            val blockedBtn = AcceptButtonVerification(
                isVerified = false,
                popupBlocked = true,
                confidenceReason = "안내 팝업(오더 유형·오더번호 안내)이 화면을 가려 클릭을 차단했습니다.",
                screenWidthPx = screenWidthPx,
                screenHeightPx = screenHeightPx
            )
            return CardEvaluationBundle(
                quickTypeInfo = QuickTypeClassifier.classifyRawLines(allLabels.take(2)),
                priceEval = PriceParser.evaluateRawText("", minPriceWon, priceFilterEnabled),
                match = KeywordMatcher.evaluate(
                    ocrFullText = "",
                    enabledQuickTypes = enabledQuickTypes,
                    enabledCargoKeywords = enabledCargoKeywords,
                    priceSatisfied = false,
                    minPriceThresholdWon = minPriceWon,
                    priceFilterEnabled = priceFilterEnabled,
                    smallPriceThresholdWon = smallPriceThresholdWon,
                    nowEpochMs = now,
                    recordCooldown = false,
                    excludedKeywords = excludedKeywords,
                    blacklistEnabled = blacklistEnabled,
                    blacklistExceptionPriceWon = blacklistExceptionPriceWon
                ),
                buttonStatus = blockedBtn,
                hasAssignmentTransition = false,
                hasQualifyingAcceptCard = false,
                screenTypeLabel = "안내 팝업 가림"
            )
        }

        val hasAssignmentTransition = isAssignedOrderScreenCompact(fullCompact)

        val detailsNodes = filteredNodes.filter { node ->
            val compact = node.primaryLabel.replace(" ", "")
            compact.contains("상세보기") || compact == "상세"
        }

        val densityScale = max(densityDpi / 160f, 1f)
        val minButtonWidthPx = (40f * densityScale).toInt()
        val minButtonHeightPx = (24f * densityScale).toInt()

        val verifiedCandidates = mutableListOf<AcceptButtonVerification>()

        for (node in filteredNodes) {
            val label = node.primaryLabel
            if (label.isEmpty() || !ButtonDetector.isAcceptButtonText(label)) continue

            val rawContainer = node.clickableContainerBounds ?: node.bounds
            val buttonRect = Rect(
                max(0, rawContainer.left),
                max(0, rawContainer.top),
                min(screenWidthPx, rawContainer.right),
                min(screenHeightPx, rawContainer.bottom)
            )

            // 클릭 컨테이너 전체가 카드 폭 전체(예: 화면 72% 초과)인 비정상 바운드면 텍스트 박스 기준으로만 보정
            val effectiveRect = if (buttonRect.width() > screenWidthPx * 0.72f && node.bounds.width() < buttonRect.width()) {
                val padX = (40f * densityScale).toInt()
                val padY = (18f * densityScale).toInt()
                Rect(
                    max(0, node.bounds.left - padX),
                    max(0, node.bounds.top - padY),
                    min(screenWidthPx, node.bounds.right + padX),
                    min(screenHeightPx, node.bounds.bottom + padY)
                )
            } else {
                buttonRect
            }

            if (effectiveRect.width() < minButtonWidthPx || effectiveRect.height() < minButtonHeightPx) {
                continue
            }
            if (effectiveRect.centerY() < screenHeightPx * 0.03f || effectiveRect.centerY() > screenHeightPx * 0.98f) {
                continue
            }

            val overlapsDetails = detailsNodes.any { detailNode ->
                val expanded = Rect(
                    effectiveRect.left - 20,
                    effectiveRect.top - 20,
                    effectiveRect.right + 20,
                    effectiveRect.bottom + 20
                )
                Rect.intersects(expanded, detailNode.bounds)
            }
            if (overlapsDetails) continue

            val compact = label.replace(" ", "")
            val isCompact = !compact.contains("수락하기") && effectiveRect.width() <= (screenWidthPx * 0.48f).toInt()

            verifiedCandidates.add(
                AcceptButtonVerification(
                    isVerified = true,
                    boundsInScreen = effectiveRect,
                    confidenceReason = if (isCompact) {
                        "접근성 오더카드 '수락' 박스 확인 (${effectiveRect.width()}x${effectiveRect.height()}px)"
                    } else {
                        "접근성 '수락하기' 버튼 확인 (${effectiveRect.width()}x${effectiveRect.height()}px)"
                    },
                    rejectedDetailsButtonCount = detailsNodes.size,
                    popupBlocked = false,
                    isCompactCardButton = isCompact,
                    screenWidthPx = screenWidthPx,
                    screenHeightPx = screenHeightPx
                )
            )
        }

        val sortedButtons = verifiedCandidates.sortedBy { it.boundsInScreen?.top ?: Int.MAX_VALUE }
        val fallbackBtn = sortedButtons.firstOrNull() ?: AcceptButtonVerification(
            isVerified = false,
            boundsInScreen = null,
            confidenceReason = if (detailsNodes.isNotEmpty()) {
                "접근성 '수락' 버튼 미확인 ('상세보기' ${detailsNodes.size}건 제외됨)"
            } else {
                "접근성 '수락'/'수락하기' 버튼 미확인"
            },
            rejectedDetailsButtonCount = detailsNodes.size,
            popupBlocked = false,
            screenWidthPx = screenWidthPx,
            screenHeightPx = screenHeightPx
        )

        if (isSingleDetailSheetText(fullCompact, sortedButtons)) {
            val allowCompactOverAssignment = fallbackBtn.isCompactCardButton && fallbackBtn.isVerified
            val blockedByAssignment = hasAssignmentTransition && !allowCompactOverAssignment
            val rawScreenText = allLabels.joinToString("\n")
            val quickTypeInfo = QuickTypeClassifier.classifyRawLines(allLabels)
            val priceEval = PriceParser.evaluateRawText(rawScreenText, minPriceWon, priceFilterEnabled)
            val detailYBucket = (fallbackBtn.boundsInScreen?.centerY() ?: 0) / 140
            val rawMatch = KeywordMatcher.evaluate(
                ocrFullText = rawScreenText,
                quickTypeClassification = quickTypeInfo,
                enabledQuickTypes = enabledQuickTypes,
                enabledCargoKeywords = enabledCargoKeywords,
                priceSatisfied = priceEval.meetsCondition,
                primaryPriceWon = priceEval.primaryPriceWon,
                minPriceThresholdWon = minPriceWon,
                priceFilterEnabled = priceFilterEnabled,
                smallPriceThresholdWon = smallPriceThresholdWon,
                nowEpochMs = now,
                recordCooldown = !blockedByAssignment,
                excludedKeywords = excludedKeywords,
                blacklistEnabled = blacklistEnabled,
                blacklistExceptionPriceWon = blacklistExceptionPriceWon,
                smallPriceAlarmEnabled = smallPriceAlarmEnabled,
                isDetailSheet = true,
                buttonVerified = fallbackBtn.isVerified,
                yBucketHint = detailYBucket
            )
            val match = if (blockedByAssignment) {
                rawMatch.copy(
                    shouldTriggerNewAlert = false,
                    shouldTriggerCheckAlert = false,
                    shouldTriggerSmallPriceAlert = false
                )
            } else {
                rawMatch
            }
            val detailCardKey = computeCardKey(allLabels, fallbackBtn.boundsInScreen, priceEval.primaryPriceWon)
            val isExhaustedCard = excludedCardKeys.contains(detailCardKey)
            val hasQualifying = !blockedByAssignment &&
                !isExhaustedCard &&
                fallbackBtn.isVerified &&
                fallbackBtn.boundsInScreen != null &&
                match.conditionMatched &&
                priceEval.meetsCondition

            val singleItem = if (!blockedByAssignment && !quickTypeInfo.isNonQuickService) {
                listOf(
                    OrderAlertItem(
                        quickTypeInfo = quickTypeInfo,
                        priceEval = priceEval,
                        match = match,
                        buttonStatus = fallbackBtn,
                        cardKey = detailCardKey,
                        isDetailSheet = true,
                        rawText = rawScreenText,
                        hasCrossContamination = false
                    )
                )
            } else {
                emptyList()
            }
            return CardEvaluationBundle(
                quickTypeInfo = quickTypeInfo,
                priceEval = priceEval,
                match = match,
                buttonStatus = fallbackBtn,
                hasAssignmentTransition = blockedByAssignment,
                hasQualifyingAcceptCard = hasQualifying,
                screenTypeLabel = if (blockedByAssignment) "배정 완료 화면" else "오더 상세 시트 (단일 건)",
                parsedOrderCount = 1,
                parsedOrderSummaries = listOf(formatRowSummary(1, quickTypeInfo, priceEval, fallbackBtn)),
                activeCardKey = detailCardKey,
                evaluatedOrders = singleItem
            )
        }

        val geoItems = filteredNodes
            .map { GeoItem(it.primaryLabel, it.bounds, it.windowId) }

        return evaluateMultiRowItems(
            geoItems = geoItems,
            buttons = sortedButtons,
            fallbackButtonStatus = fallbackBtn,
            screenWidthPx = screenWidthPx,
            screenHeightPx = screenHeightPx,
            densityDpi = densityDpi,
            minPriceWon = minPriceWon,
            priceFilterEnabled = priceFilterEnabled,
            enabledQuickTypes = enabledQuickTypes,
            enabledCargoKeywords = enabledCargoKeywords,
            excludedCardKeys = excludedCardKeys,
            hasAssignmentTransition = hasAssignmentTransition,
            rawScreenTextFallback = allLabels.joinToString("\n"),
            now = now,
            excludedKeywords = excludedKeywords,
            blacklistEnabled = blacklistEnabled,
            blacklistExceptionPriceWon = blacklistExceptionPriceWon,
            smallPriceAlarmEnabled = smallPriceAlarmEnabled,
            smallPriceThresholdWon = smallPriceThresholdWon
        )
    }

    private fun isSingleDetailSheetText(
        compactFullText: String,
        buttons: List<AcceptButtonVerification>
    ): Boolean {
        if (buttons.any { it.isCompactCardButton }) return false
        val hasStrongDetailMarker = DETAIL_SHEET_STRONG_MARKERS.any { compactFullText.contains(it) }
        val hasSkipAndAccept = compactFullText.contains("넘기기") && compactFullText.contains("수락하기")
        return hasStrongDetailMarker || hasSkipAndAccept
    }

    private fun evaluateMultiRowItems(
        geoItems: List<GeoItem>,
        buttons: List<AcceptButtonVerification>,
        fallbackButtonStatus: AcceptButtonVerification,
        screenWidthPx: Int,
        screenHeightPx: Int,
        densityDpi: Int,
        minPriceWon: Int,
        priceFilterEnabled: Boolean,
        enabledQuickTypes: Set<QuickType>,
        enabledCargoKeywords: Set<String>,
        excludedCardKeys: Set<String>,
        hasAssignmentTransition: Boolean,
        rawScreenTextFallback: String,
        now: Long,
        excludedKeywords: Set<String> = emptySet(),
        blacklistEnabled: Boolean = false,
        blacklistExceptionPriceWon: Int = 25000,
        smallPriceAlarmEnabled: Boolean = true,
        smallPriceThresholdWon: Int = PriceParser.DEFAULT_MIN_PRICE_WON
    ): CardEvaluationBundle {
        val segments = buildOrderSegments(
            geoItems = geoItems,
            buttons = buttons,
            screenWidthPx = screenWidthPx,
            screenHeightPx = screenHeightPx,
            densityDpi = densityDpi
        )

        if (segments.isEmpty()) {
            val allowCompactOverAssignment = fallbackButtonStatus.isCompactCardButton && fallbackButtonStatus.isVerified
            val blockedByAssignment = hasAssignmentTransition && !allowCompactOverAssignment
            val sanitizedFallback = rawScreenTextFallback
                .lines()
                .filter { !KeywordMatcher.isSelfAppOrNotificationLine(it) && !KeywordMatcher.isPickerUiChromeLine(it) }
                .joinToString("\n")
            val quickTypeInfo = QuickTypeClassifier.classifyRawLines(sanitizedFallback.lines())
            val priceEval = PriceParser.evaluateRawText(sanitizedFallback, minPriceWon, priceFilterEnabled)
            val isDetailFallback = fallbackButtonStatus.isVerified && !fallbackButtonStatus.isCompactCardButton
            val fallbackYBucket = (fallbackButtonStatus.boundsInScreen?.centerY() ?: 0) / 140
            val rawMatch = KeywordMatcher.evaluate(
                ocrFullText = sanitizedFallback,
                quickTypeClassification = quickTypeInfo,
                enabledQuickTypes = enabledQuickTypes,
                enabledCargoKeywords = enabledCargoKeywords,
                priceSatisfied = priceEval.meetsCondition,
                primaryPriceWon = priceEval.primaryPriceWon,
                minPriceThresholdWon = minPriceWon,
                priceFilterEnabled = priceFilterEnabled,
                smallPriceThresholdWon = smallPriceThresholdWon,
                nowEpochMs = now,
                recordCooldown = !blockedByAssignment,
                excludedKeywords = excludedKeywords,
                blacklistEnabled = blacklistEnabled,
                blacklistExceptionPriceWon = blacklistExceptionPriceWon,
                smallPriceAlarmEnabled = smallPriceAlarmEnabled,
                isDetailSheet = isDetailFallback,
                buttonVerified = fallbackButtonStatus.isVerified,
                yBucketHint = fallbackYBucket
            )
            val match = if (blockedByAssignment) {
                rawMatch.copy(
                    shouldTriggerNewAlert = false,
                    shouldTriggerCheckAlert = false,
                    shouldTriggerSmallPriceAlert = false
                )
            } else {
                rawMatch
            }
            val fallbackCardKey = computeCardKey(
                lines = sanitizedFallback.lines(),
                buttonBounds = fallbackButtonStatus.boundsInScreen,
                primaryPriceWon = priceEval.primaryPriceWon
            )
            val isExhaustedCard = excludedCardKeys.contains(fallbackCardKey)
            val hasQualifying = !blockedByAssignment &&
                !isExhaustedCard &&
                !fallbackButtonStatus.popupBlocked &&
                fallbackButtonStatus.isVerified &&
                fallbackButtonStatus.boundsInScreen != null &&
                match.conditionMatched &&
                priceEval.meetsCondition

            val fallbackOrders = if (!blockedByAssignment && !quickTypeInfo.isNonQuickService) {
                listOf(
                    OrderAlertItem(
                        quickTypeInfo = quickTypeInfo,
                        priceEval = priceEval,
                        match = match,
                        buttonStatus = fallbackButtonStatus,
                        cardKey = fallbackCardKey,
                        isDetailSheet = isDetailFallback,
                        rawText = sanitizedFallback,
                        hasCrossContamination = false
                    )
                )
            } else {
                emptyList()
            }
            return CardEvaluationBundle(
                quickTypeInfo = quickTypeInfo,
                priceEval = priceEval,
                match = match,
                buttonStatus = fallbackButtonStatus,
                hasAssignmentTransition = blockedByAssignment,
                hasQualifyingAcceptCard = hasQualifying,
                screenTypeLabel = if (blockedByAssignment) "배정 완료 화면" else "화면 스캔",
                parsedOrderCount = 0,
                activeCardKey = fallbackCardKey,
                evaluatedOrders = fallbackOrders
            )
        }

        val prelimEvaluated = segments.mapIndexed { index, segment ->
            val segLines = segment.lines.filter { !KeywordMatcher.isSelfAppOrNotificationLine(it) }
            val segText = segLines.joinToString("\n")
            val segQuickType = QuickTypeClassifier.classifyRawLines(segLines)
            val segPrice = PriceParser.evaluateRawText(segText, minPriceWon, priceFilterEnabled)
            val segButton = segment.button ?: AcceptButtonVerification(
                isVerified = false,
                boundsInScreen = null,
                confidenceReason = "해당 행('${segQuickType.displayLabel}')에 수락 버튼 없음 (목록 행)",
                rejectedDetailsButtonCount = fallbackButtonStatus.rejectedDetailsButtonCount,
                popupBlocked = false,
                screenWidthPx = screenWidthPx,
                screenHeightPx = screenHeightPx
            )
            val segYBucket = segment.region.centerY() / 140
            val segMatch = KeywordMatcher.evaluateOrderRow(
                ocrFullText = segText,
                quickTypeClassification = segQuickType,
                enabledQuickTypes = enabledQuickTypes,
                enabledCargoKeywords = enabledCargoKeywords,
                priceSatisfied = segPrice.meetsCondition,
                primaryPriceWon = segPrice.primaryPriceWon,
                minPriceThresholdWon = minPriceWon,
                priceFilterEnabled = priceFilterEnabled,
                smallPriceThresholdWon = smallPriceThresholdWon,
                nowEpochMs = now,
                recordCooldown = false,
                excludedKeywords = excludedKeywords,
                blacklistEnabled = blacklistEnabled,
                blacklistExceptionPriceWon = blacklistExceptionPriceWon,
                smallPriceAlarmEnabled = smallPriceAlarmEnabled,
                isDetailSheet = false,
                buttonVerified = segButton.isVerified,
                yBucketHint = segYBucket
            )
            val segCardKey = computeCardKey(
                lines = segLines,
                buttonBounds = segButton.boundsInScreen,
                primaryPriceWon = segPrice.primaryPriceWon
            )
            EvaluatedSegment(
                segment = segment,
                quickTypeInfo = segQuickType,
                priceEval = segPrice,
                match = segMatch,
                buttonStatus = segButton,
                summaryLine = formatRowSummary(index + 1, segQuickType, segPrice, segButton),
                cardKey = segCardKey
            )
        }

        // 단가 높은 순서대로 정렬 (동일 단가는 상단 Y축 우선)
        val priceDescendingEvaluated = prelimEvaluated.sortedWith(
            compareByDescending<EvaluatedSegment> { it.priceEval.primaryPriceWon ?: 0 }
                .thenBy { it.segment.region.top }
                .thenBy { it.segment.region.left }
        )

        val winner = priceDescendingEvaluated.firstOrNull { it.isQualifyingWithButton && !excludedCardKeys.contains(it.cardKey) }
            ?: priceDescendingEvaluated.firstOrNull { it.isQualifyingWithButton }
            ?: priceDescendingEvaluated.firstOrNull { !it.quickTypeInfo.isNonQuickService && it.match.shouldTriggerNewAlert }
            ?: priceDescendingEvaluated.firstOrNull { !it.quickTypeInfo.isNonQuickService && it.match.shouldTriggerSmallPriceAlert }
            ?: priceDescendingEvaluated.firstOrNull { it.isQualifyingRow }
            ?: priceDescendingEvaluated.firstOrNull { !it.quickTypeInfo.isNonQuickService && it.match.shouldTriggerCheckAlert }
            ?: priceDescendingEvaluated.firstOrNull { !it.quickTypeInfo.isNonQuickService && it.quickTypeInfo.hasQuickBadge }
            ?: priceDescendingEvaluated.first()

        val allowCompactOverAssignment = winner.buttonStatus.isCompactCardButton && winner.buttonStatus.isVerified
        val blockedByAssignment = hasAssignmentTransition && !allowCompactOverAssignment

        // 단가 높은 순서대로 Y축 개별 오더 각각에 대해 1회씩만 알람 판정 & 중복 방지 기록
        val recordedOrders = mutableListOf<OrderAlertItem>()
        var winnerRecordedMatch: KeywordMatcher.MatchResult? = null

        for (segEval in priceDescendingEvaluated) {
            if (segEval.quickTypeInfo.isNonQuickService) continue
            val segText = segEval.segment.lines
                .filter { !KeywordMatcher.isSelfAppOrNotificationLine(it) }
                .joinToString("\n")
            val segYBucket = segEval.segment.region.centerY() / 140
            val rawRowMatch = KeywordMatcher.evaluateOrderRow(
                ocrFullText = segText,
                quickTypeClassification = segEval.quickTypeInfo,
                enabledQuickTypes = enabledQuickTypes,
                enabledCargoKeywords = enabledCargoKeywords,
                priceSatisfied = segEval.priceEval.meetsCondition,
                primaryPriceWon = segEval.priceEval.primaryPriceWon,
                minPriceThresholdWon = minPriceWon,
                priceFilterEnabled = priceFilterEnabled,
                smallPriceThresholdWon = smallPriceThresholdWon,
                nowEpochMs = now,
                recordCooldown = !blockedByAssignment,
                excludedKeywords = excludedKeywords,
                blacklistEnabled = blacklistEnabled,
                blacklistExceptionPriceWon = blacklistExceptionPriceWon,
                smallPriceAlarmEnabled = smallPriceAlarmEnabled,
                isDetailSheet = false,
                buttonVerified = segEval.buttonStatus.isVerified,
                yBucketHint = segYBucket
            )
            val effectiveRowMatch = if (blockedByAssignment) {
                rawRowMatch.copy(
                    shouldTriggerNewAlert = false,
                    shouldTriggerCheckAlert = false,
                    shouldTriggerSmallPriceAlert = false
                )
            } else {
                rawRowMatch
            }
            if (segEval.cardKey == winner.cardKey && winnerRecordedMatch == null) {
                winnerRecordedMatch = effectiveRowMatch
            }
            val hasCross = segText.contains("대리") || segText.contains("도보") || segText.contains("화물")
            recordedOrders.add(
                OrderAlertItem(
                    quickTypeInfo = segEval.quickTypeInfo,
                    priceEval = segEval.priceEval,
                    match = effectiveRowMatch,
                    buttonStatus = segEval.buttonStatus,
                    cardKey = segEval.cardKey,
                    isDetailSheet = false,
                    rawText = segText,
                    hasCrossContamination = hasCross
                )
            )
        }

        val recordedMatch = winnerRecordedMatch ?: if (blockedByAssignment) {
            winner.match.copy(
                shouldTriggerNewAlert = false,
                shouldTriggerCheckAlert = false,
                shouldTriggerSmallPriceAlert = false
            )
        } else {
            winner.match
        }

        val isExhaustedCard = excludedCardKeys.contains(winner.cardKey)
        val hasQualifying = !blockedByAssignment && !isExhaustedCard && winner.isQualifyingWithButton

        val screenLabel = when {
            blockedByAssignment -> "배정 완료 화면"
            prelimEvaluated.size == 1 && winner.buttonStatus.isCompactCardButton -> "플로팅 오더카드 (1건)"
            prelimEvaluated.size >= 2 -> "오더 목록/카드 화면 (${prelimEvaluated.size}건 단가순 Y축 분리)"
            else -> "오더카드 화면 (1건)"
        }

        return CardEvaluationBundle(
            quickTypeInfo = winner.quickTypeInfo,
            priceEval = winner.priceEval,
            match = recordedMatch,
            buttonStatus = winner.buttonStatus,
            hasAssignmentTransition = blockedByAssignment,
            hasQualifyingAcceptCard = hasQualifying,
            screenTypeLabel = screenLabel,
            parsedOrderCount = prelimEvaluated.size,
            parsedOrderSummaries = priceDescendingEvaluated.map { it.summaryLine },
            activeCardKey = winner.cardKey,
            evaluatedOrders = recordedOrders
        )
    }

    /**
     * 동일 오더카드 여부를 판별하는 안정 키를 생성한다.
     * - 거리(km/m/분/시간/초) 및 시각(HH:MM) 미세 변동은 정규화하여 같은 카드로 묶고,
     *   버튼 Y축 버킷과 단가를 함께 반영해 15회 제한이 동일 카드에서 정확히 잠기도록 한다.
     */
    fun computeCardKey(
        lines: List<String>,
        buttonBounds: Rect?,
        primaryPriceWon: Int?
    ): String {
        val cleanedTokens = lines
            .asSequence()
            .filter { it.isNotBlank() && !KeywordMatcher.isSelfAppOrNotificationLine(it) }
            .flatMap { line ->
                line.replace(Regex("""\d[\d.,]*\s*(?:km|m|분|시간|초)""", RegexOption.IGNORE_CASE), " ")
                    .replace(Regex("""\b\d{1,2}\s*:\s*\d{1,2}\b"""), " ")
                    .replace(Regex("""[·•\[\]()<>|,/]+"""), " ")
                    .split(Regex("\\s+"))
                    .asSequence()
            }
            .map { it.trim() }
            .filter { it.length >= 2 || it == "퀵" }
            .distinct()
            .sorted()
            .take(10)
            .joinToString(" ")
        val yBucket = (buttonBounds?.centerY() ?: 0) / 140
        return "${primaryPriceWon ?: 0}|y$yBucket|$cleanedTokens"
    }

    /**
     * 같은 Y축(및 2열 카드 시 X축 좌/우 열)을 기준으로 화면 내 개별 배정건 경계를 분리한다.
     * - 수락 버튼이 있는 카드가 폭 1열이면 0..screenWidthPx 전체 폭을 유지해 폴드5 펼친 화면에서도
     *   좌측의 [퀵]/[급송]/[소형] 배지가 잘리지 않게 한다.
     * - 수락 버튼이 없는 목록 화면(21,480 / 2,500 / 27,000 등)에서는 우측 단가·좌측 배지 Y좌표를
     *   기준으로 각 행을 분리해 [대리] 27,000원이 [퀵] 행의 단가로 섞이지 않게 한다.
     */
    private fun buildOrderSegments(
        geoItems: List<GeoItem>,
        buttons: List<AcceptButtonVerification>,
        screenWidthPx: Int,
        screenHeightPx: Int,
        densityDpi: Int
    ): List<OrderSegment> {
        if (geoItems.isEmpty() && buttons.isEmpty()) return emptyList()

        val densityScale = max(densityDpi / 160f, 1f)
        val filterChipBarYs = geoItems
            .filter { item ->
                val compact = item.text.replace(Regex("[\\s▾▼⌄^>✓]+"), "")
                compact.contains("도보배송") || compact.contains("하차배송") || compact.contains("한차배송")
            }
            .map { it.box.centerY() }
        val chipRowTol = (28f * densityScale).toInt().coerceAtLeast(24)

        val filteredItems = geoItems.filter { item ->
            val topOk = item.box.bottom >= (screenHeightPx * 0.03f).toInt()
            val bottomOk = item.box.top <= (screenHeightPx * 0.97f).toInt()
            val compact = item.text.replace(Regex("[\\s✓]+"), "")
            val uiChrome = compact == "리스트설정" || compact == "추천순" || compact == "거리순" ||
                compact == "최신순" || compact.startsWith("카드를당겨서") ||
                KeywordMatcher.isPickerUiChromeLine(item.text)
            val onTopFilterChipRow = filterChipBarYs.any { chipY ->
                abs(item.box.centerY() - chipY) <= chipRowTol
            } || (item.box.centerY() < (screenHeightPx * 0.14f).toInt() && (compact == "대리" || compact == "한차"))
            topOk && bottomOk && !uiChrome && !onTopFilterChipRow
        }

        val result = mutableListOf<OrderSegment>()
        val buttonRects = buttons.mapNotNull { btn -> btn.boundsInScreen?.let { btn to it } }
        val buttonRegions = mutableListOf<Rect>()

        // 1) 수락 버튼이 확인된 오더카드부터 Y축(+ 좌/우 열) 기준으로 분리
        val badgeAnchorsAll = extractBadgeRowAnchors(filteredItems, densityScale)

        for ((btn, bRect) in buttonRects) {
            val rowRegion = computeRowRegionForButton(
                bounds = bRect,
                allButtons = buttons,
                badgeAnchors = badgeAnchorsAll,
                screenWidthPx = screenWidthPx,
                screenHeightPx = screenHeightPx,
                densityScale = densityScale
            )
            buttonRegions.add(rowRegion)
            val matchedItems = filteredItems.filter { item ->
                rowRegion.contains(item.box.centerX(), item.box.centerY()) || Rect.intersects(bRect, item.box)
            }
            val lines = groupItemsIntoVisualLines(matchedItems, densityScale)
            result.add(OrderSegment(region = rowRegion, button = btn, lines = lines))
        }

        // 2) 버튼 영역 밖에 남아있는 목록 행(예: 21,480 / 도보 2,500 / 대리 27,000 등)도 Y축 기준으로 각각 분리
        val remainingItems = filteredItems.filter { item ->
            buttonRegions.none { reg -> reg.contains(item.box.centerX(), item.box.centerY()) }
        }

        if (remainingItems.isNotEmpty()) {
            val listSegments = segmentUnbuttonedListRows(
                items = remainingItems,
                screenWidthPx = screenWidthPx,
                screenHeightPx = screenHeightPx,
                densityScale = densityScale
            )
            result.addAll(listSegments)
        }

        return result.sortedWith(compareBy<OrderSegment> { it.region.top }.thenBy { it.region.left })
    }

    private fun extractBadgeRowAnchors(
        items: List<GeoItem>,
        densityScale: Float
    ): List<BadgeRowAnchor> {
        val singleBadges = mutableListOf<Triple<Rect, Boolean, String>>()

        for (item in items) {
            val parts = item.text.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
            if (parts.isEmpty()) continue
            val firstNonQuick = parts.firstOrNull { QuickTypeClassifier.isNonQuickBadgeToken(it) != null }
            val hasQuick = parts.any { QuickTypeClassifier.isQuickAnchorToken(it) }
            val hasStandaloneType = parts.any { part ->
                val clean = part.replace(Regex("[^가-힣]"), "")
                QuickType.SUB_TYPES.any { it.shortLabel == clean } || clean == "일반"
            }

            if (hasQuick) {
                singleBadges.add(Triple(item.box, false, "퀵"))
            } else if (firstNonQuick != null) {
                val label = QuickTypeClassifier.isNonQuickBadgeToken(firstNonQuick) ?: firstNonQuick
                singleBadges.add(Triple(item.box, true, label))
            } else if (hasStandaloneType && item.box.width() < 260 * densityScale) {
                singleBadges.add(Triple(item.box, false, item.text.trim()))
            }
        }

        if (singleBadges.isEmpty()) return emptyList()

        val merged = mutableListOf<BadgeRowAnchor>()
        val yMergeTol = (20f * densityScale).toInt().coerceAtLeast(18)

        for ((box, isNonQuick, label) in singleBadges.sortedWith(compareBy<Triple<Rect, Boolean, String>> { it.first.top }.thenBy { it.first.left })) {
            val sameLineIdx = merged.indexOfFirst { existing ->
                abs(existing.box.centerY() - box.centerY()) <= yMergeTol &&
                    abs(existing.box.centerX() - box.centerX()) <= (360f * densityScale).toInt()
            }
            if (sameLineIdx >= 0) {
                val prev = merged[sameLineIdx]
                val unionRect = Rect(prev.box).apply { union(box) }
                val keepNonQuick = prev.isNonQuick && isNonQuick
                merged[sameLineIdx] = BadgeRowAnchor(
                    box = unionRect,
                    isNonQuick = keepNonQuick,
                    label = if (!isNonQuick) label else prev.label
                )
            } else {
                merged.add(BadgeRowAnchor(box, isNonQuick, label))
            }
        }
        return merged.sortedBy { it.box.top }
    }

    private fun segmentUnbuttonedListRows(
        items: List<GeoItem>,
        screenWidthPx: Int,
        screenHeightPx: Int,
        densityScale: Float
    ): List<OrderSegment> {
        val badgeAnchors = extractBadgeRowAnchors(items, densityScale)
            .filter { it.box.centerX() < (screenWidthPx * 0.72f).toInt() }
            .sortedBy { it.box.top }

        val rightPriceAnchors = items
            .filter { item ->
                item.box.centerX() >= (screenWidthPx * 0.50f).toInt() &&
                    PriceParser.extractPricesFromLine(item.text).isNotEmpty()
            }
            .sortedBy { it.box.centerY() }

        val maxRowHeight = (155f * densityScale).toInt().coerceAtLeast(220)
        val topPadding = (14f * densityScale).toInt().coerceAtLeast(14)

        val bands = mutableListOf<IntRange>()

        if (badgeAnchors.isNotEmpty()) {
            for (i in badgeAnchors.indices) {
                val anchor = badgeAnchors[i]
                val prevBottom = if (i == 0) {
                    max(0, anchor.box.top - topPadding)
                } else {
                    bands[i - 1].last + 1
                }
                val startY = if (i == 0) {
                    max(0, anchor.box.top - topPadding)
                } else {
                    max(prevBottom, anchor.box.top - 10)
                }

                val nextAnchorTop = badgeAnchors.getOrNull(i + 1)?.box?.top
                val endY = if (nextAnchorTop != null) {
                    max(startY + 20, nextAnchorTop - 10)
                } else {
                    min(screenHeightPx, anchor.box.top + maxRowHeight)
                }
                bands.add(startY..endY)
            }
        } else if (rightPriceAnchors.isNotEmpty()) {
            val halfRow = (85f * densityScale).toInt().coerceAtLeast(110)
            for (i in rightPriceAnchors.indices) {
                val p = rightPriceAnchors[i]
                val prevCenter = rightPriceAnchors.getOrNull(i - 1)?.box?.centerY()
                val nextCenter = rightPriceAnchors.getOrNull(i + 1)?.box?.centerY()
                val startY = if (prevCenter != null) {
                    max(0, (prevCenter + p.box.centerY()) / 2)
                } else {
                    max(0, p.box.centerY() - halfRow)
                }
                val endY = if (nextCenter != null) {
                    min(screenHeightPx, (p.box.centerY() + nextCenter) / 2 - 1)
                } else {
                    min(screenHeightPx, p.box.centerY() + halfRow)
                }
                bands.add(startY..max(startY + 20, endY))
            }
        } else {
            return emptyList()
        }

        // 첫 배지 위쪽에 별도 단가 행(배지가 화면 위로 잘린 행)이 남아있다면 별도 행으로 분리
        val firstBandTop = bands.firstOrNull()?.first ?: screenHeightPx
        val orphanTopPrices = rightPriceAnchors.filter { it.box.centerY() < firstBandTop - 8 }
        if (orphanTopPrices.isNotEmpty()) {
            val pTop = orphanTopPrices.last()
            val extraEnd = firstBandTop - 1
            val extraStart = max(0, min(pTop.box.top - topPadding, extraEnd - maxRowHeight))
            if (extraEnd > extraStart + 12) {
                bands.add(0, extraStart..extraEnd)
            }
        }

        return bands.mapNotNull { yRange ->
            val region = Rect(0, yRange.first, screenWidthPx, yRange.last)
            val bandItems = items.filter { item -> item.box.centerY() in yRange }
            val lines = groupItemsIntoVisualLines(bandItems, densityScale)
            if (lines.isEmpty()) null else OrderSegment(region = region, button = null, lines = lines)
        }
    }

    private fun groupItemsIntoVisualLines(
        items: List<GeoItem>,
        densityScale: Float
    ): List<String> {
        if (items.isEmpty()) return emptyList()
        val yTol = (18f * densityScale).toInt().coerceAtLeast(16)
        val sorted = items.sortedWith(compareBy<GeoItem> { it.box.centerY() }.thenBy { it.box.left })
        val rows = mutableListOf<MutableList<GeoItem>>()
        for (item in sorted) {
            val existingRow = rows.firstOrNull { row ->
                abs(row.first().box.centerY() - item.box.centerY()) <= yTol
            }
            if (existingRow != null) {
                existingRow.add(item)
            } else {
                rows.add(mutableListOf(item))
            }
        }
        return rows.map { row ->
            row.sortedBy { it.box.left }.joinToString(" ") { it.text.trim() }
        }
    }

    private fun computeRowRegionForButton(
        bounds: Rect,
        allButtons: List<AcceptButtonVerification>,
        badgeAnchors: List<BadgeRowAnchor>,
        screenWidthPx: Int,
        screenHeightPx: Int,
        densityScale: Float
    ): Rect {
        val padY = (bounds.height() * 0.35f).toInt().coerceIn(24, 72)

        val sameRowLeftSiblingRight = allButtons
            .mapNotNull { it.boundsInScreen }
            .filter { other ->
                other != bounds &&
                    other.right <= bounds.left &&
                    abs(other.centerY() - bounds.centerY()) <= max(bounds.height(), other.height())
            }
            .maxOfOrNull { it.right }

        val sameRowRightSiblingLeft = allButtons
            .mapNotNull { it.boundsInScreen }
            .filter { other ->
                other != bounds &&
                    other.left >= bounds.right &&
                    abs(other.centerY() - bounds.centerY()) <= max(bounds.height(), other.height())
            }
            .minOfOrNull { it.left }

        val cardLeft = if (sameRowLeftSiblingRight != null) {
            (sameRowLeftSiblingRight + 8).coerceAtLeast(0)
        } else {
            // 단일 열 카드/목록에서는 폴드5 펼친 화면(1812px)에서도 좌측 배지가 잘리지 않게 왼쪽 끝(0)까지 포함
            0
        }

        val cardRight = if (sameRowRightSiblingLeft != null) {
            (sameRowRightSiblingLeft - 8).coerceAtMost(screenWidthPx)
        } else {
            screenWidthPx
        }

        // 같은 열(column)의 위·아래 인접 버튼과 겹치지 않게 Y축 분리
        val sameColumnButtons = allButtons.mapNotNull { it.boundsInScreen }.filter { other ->
            other != bounds && other.centerX() in cardLeft..cardRight
        }
        val aboveButtonBottom = sameColumnButtons
            .filter { it.bottom <= bounds.top + 8 }
            .maxOfOrNull { it.bottom }
        val belowButtonTop = sameColumnButtons
            .filter { it.top >= bounds.bottom - 8 }
            .minOfOrNull { it.top }

        var cardTop = if (aboveButtonBottom != null) {
            max(0, (aboveButtonBottom + bounds.top) / 2)
        } else {
            max(0, bounds.top - padY)
        }

        var cardBottom = if (belowButtonTop != null) {
            min(screenHeightPx, (bounds.bottom + belowButtonTop) / 2 - 1)
        } else {
            min(screenHeightPx, bounds.bottom + padY)
        }

        // 아래쪽에 별도 목록 행 배지([퀵], [도보], [대리])가 떨어져 있으면 그 이전까지만 카드 범위로 제한
        val listBoundaryMargin = (24f * densityScale).toInt().coerceAtLeast(24)
        val belowBadgeTop = badgeAnchors
            .filter { b ->
                b.box.centerX() in cardLeft..cardRight &&
                    b.box.top > bounds.bottom + listBoundaryMargin
            }
            .minOfOrNull { it.box.top }

        if (belowBadgeTop != null) {
            cardBottom = min(cardBottom, belowBadgeTop - 8)
        }

        if (cardBottom <= cardTop) {
            cardBottom = min(screenHeightPx, bounds.bottom + 8)
            cardTop = max(0, bounds.top - 8)
        }

        return Rect(cardLeft, cardTop, cardRight, cardBottom)
    }

    /** 기존 호출부 호환용 헬퍼 */
    fun computeCardRegionBounds(
        bounds: Rect,
        allButtons: List<AcceptButtonVerification>,
        screenWidthPx: Int,
        screenHeightPx: Int
    ): Rect = computeRowRegionForButton(
        bounds = bounds,
        allButtons = allButtons,
        badgeAnchors = emptyList(),
        screenWidthPx = screenWidthPx,
        screenHeightPx = screenHeightPx,
        densityScale = 2.5f
    )

    private fun formatRowSummary(
        index: Int,
        quickType: QuickTypeClassification,
        priceEval: PriceParser.PriceEvaluation,
        button: AcceptButtonVerification
    ): String {
        val priceTxt = priceEval.primaryPriceWon?.let { PriceParser.formatWon(it) } ?: "단가없음"
        val btnTxt = if (button.isVerified) "수락버튼" else "버튼없음"
        return "${index}건:[${quickType.displayLabel} · $priceTxt · $btnTxt]"
    }

    private fun emptyBundle(reason: String): CardEvaluationBundle {
        return CardEvaluationBundle(
            quickTypeInfo = QuickTypeClassifier.classifyRawLines(emptyList()),
            priceEval = PriceParser.evaluateRawText("", PriceParser.DEFAULT_MIN_PRICE_WON, true),
            match = KeywordMatcher.evaluate("", recordCooldown = false),
            buttonStatus = AcceptButtonVerification(isVerified = false, confidenceReason = reason),
            hasAssignmentTransition = false,
            hasQualifyingAcceptCard = false
        )
    }
}
