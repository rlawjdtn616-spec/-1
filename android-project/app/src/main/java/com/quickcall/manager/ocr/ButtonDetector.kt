package com.quickcall.manager.ocr

import android.graphics.Rect
import com.google.mlkit.vision.text.Text
import com.quickcall.manager.model.AcceptButtonVerification
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * 버튼 판별 안전 모듈:
 * 1. '상세보기', '넘기기', '작게 보기', '픽업 완료하기', '배송 완료하기', '길안내', '확인했어요', '확인', '배정 취소' 등은 절대 수락 대상으로 보지 않는다.
 * 2. 플로팅 오더카드가 화면 상단~하단 어디로 위아래 이동하더라도(4%~98%) 금액+수락 청록색 박스 위치를 정확히 인식한다.
 * 3. '상세보기' 문구가 버튼 내부 또는 바로 옆에 겹쳐 있으면 클릭을 원천 차단한다.
 * 4. '오더 유형 안내', '확인했어요' 등 모달 팝업이 화면을 가린 경우 오인식을 차단한다.
 * 5. 앱 자체 알림/HUD 문구('수락이 사라질', '자동 터치' 등)는 오인식하지 않는다.
 */
object ButtonDetector {

    private val EXCLUDED_BUTTON_TEXTS = listOf(
        "상세보기",
        "상세 보기",
        "상세",
        "자세히",
        "넘기기",
        "간략히보기",
        "간략히 보기",
        "작게보기",
        "작게 보기",
        "픽업완료하기",
        "픽업 완료하기",
        "배송완료하기",
        "배송 완료하기",
        "길안내",
        "확인했어요",
        "배정취소",
        "배정 취소",
        "물품준비요청",
        "픽업출발",
        "추가요금안내",
        "도움이필요하신가요",
        "리스트설정"
    )

    private val POPUP_BLOCKING_PHRASES = listOf(
        "확인했어요",
        "오더번호안내",
        "다른물품을잘못전달받지",
        "오더유형안내",
        "카카오T비즈니스회원의",
        "제휴퀵서비스사의오더"
    )

    private val WHITESPACE_REGEX = Regex("\\s+")
    private val COMBINED_ACCEPT_REGEX = Regex("""^[\d,]+\s*(?:원|P|p|℗|©|®|O|●)?\s*(?:수락|수락하기|콜수락|콜수락하기|오더수락|바로수락)$""")
    private val NOISE_PREFIX_SUFFIX_REGEX = Regex("""^[·.\[\]()>•●○P원p℗©®\s]+|[·.\[\]()>•●○P원p℗©®\s]+$""")

    fun isExcludedButtonText(rawText: String): Boolean {
        val compact = rawText.trim().replace(WHITESPACE_REGEX, "")
        if (compact.isEmpty()) return false
        return EXCLUDED_BUTTON_TEXTS.any { compact.contains(it.replace(WHITESPACE_REGEX, "")) }
    }

    fun isAcceptButtonText(rawText: String): Boolean {
        val compact = rawText.trim().replace(WHITESPACE_REGEX, "")
        if (compact.isEmpty() || isExcludedButtonText(compact)) return false
        if (KeywordMatcher.isSelfAppOrNotificationLine(rawText)) return false
        if (compact == "수락하기" ||
            compact == "콜수락하기" ||
            compact == "콜수락" ||
            compact == "오더수락" ||
            compact == "바로수락" ||
            compact == "수락" ||
            COMBINED_ACCEPT_REGEX.matches(compact)
        ) {
            return true
        }
        val stripped = compact.replace(NOISE_PREFIX_SUFFIX_REGEX, "")
        return stripped == "수락" ||
            stripped == "수락하기" ||
            stripped == "콜수락" ||
            stripped == "콜수락하기" ||
            stripped == "오더수락" ||
            stripped == "바로수락"
    }

    private data class LineBox(
        val raw: String,
        val compact: String,
        val box: Rect
    )

    fun detectAcceptButtons(
        visionText: Text,
        screenWidthPx: Int,
        screenHeightPx: Int,
        densityDpi: Int,
        excludeOverlayRects: List<Rect> = emptyList()
    ): List<AcceptButtonVerification> {
        if (screenWidthPx <= 0 || screenHeightPx <= 0) return emptyList()

        val allLines = mutableListOf<LineBox>()
        for (block in visionText.textBlocks) {
            for (line in block.lines) {
                val raw = line.text.trim()
                val box = line.boundingBox ?: continue
                if (raw.isEmpty() || KeywordMatcher.isSelfAppOrNotificationLine(raw)) continue
                if (excludeOverlayRects.any { Rect.intersects(it, box) }) continue
                allLines.add(LineBox(raw, raw.replace(WHITESPACE_REGEX, ""), box))
            }
        }

        val fullTextNormalized = allLines.joinToString("") { it.compact }
        val hasBlockingPopup = POPUP_BLOCKING_PHRASES.any { phrase ->
            fullTextNormalized.contains(phrase.replace(WHITESPACE_REGEX, ""))
        }
        if (hasBlockingPopup) return emptyList()

        val detailsBoxes = allLines
            .filter { it.compact.contains("상세보기") || it.compact == "상세" }
            .map { it.box }

        val candidates = mutableListOf<Pair<Rect, Boolean>>()
        val densityScale = max(densityDpi / 160f, 1f)
        val minButtonWidthPx = (44f * densityScale).toInt()
        val minButtonHeightPx = (28f * densityScale).toInt()

        for (line in allLines) {
            if (!isAcceptButtonText(line.raw)) continue

            val stripped = line.compact.replace(NOISE_PREFIX_SUFFIX_REGEX, "")
            val isCompactCardAccept = line.compact == "수락" ||
                stripped == "수락" ||
                line.compact == "콜수락" ||
                line.compact == "오더수락" ||
                line.compact == "바로수락" ||
                COMBINED_ACCEPT_REGEX.matches(line.compact)

            // 청록색 오더카드 박스 안에서 바로 위에 표시된 금액 라인이 있으면 박스 영역에 포함
            val pairedPriceBox = if (line.compact == "수락" || stripped == "수락") {
                findPairedPriceAboveAccept(line.box, allLines)
            } else {
                null
            }

            val expanded = expandTextBoxToButtonBounds(
                textBox = line.box,
                pairedPriceBox = pairedPriceBox,
                isCompactAccept = isCompactCardAccept,
                screenWidthPx = screenWidthPx,
                screenHeightPx = screenHeightPx,
                densityDpi = densityDpi
            )

            // 상세보기 글자가 버튼 영역 내부 또는 같은 버튼 위치에 겹쳐 있으면 절대 후보로 허용하지 않음
            val overlapsDetails = detailsBoxes.any { detailBox ->
                val padded = Rect(
                    expanded.left - 24,
                    expanded.top - 24,
                    expanded.right + 24,
                    expanded.bottom + 24
                )
                Rect.intersects(padded, detailBox)
            }
            if (overlapsDetails) continue

            val w = expanded.width()
            val h = expanded.height()
            val insideScreen = expanded.left >= 0 && expanded.top >= 0 &&
                expanded.right <= screenWidthPx && expanded.bottom <= screenHeightPx
            // 플로팅 오더카드가 상단~하단 어디로 이동하더라도 인식 (상단 상태바 직하 4% ~ 98%)
            val inSafeVerticalBand = expanded.centerY() >= (screenHeightPx * 0.04f) &&
                expanded.centerY() <= (screenHeightPx * 0.98f)

            if (insideScreen && inSafeVerticalBand && w >= minButtonWidthPx && h >= minButtonHeightPx) {
                val isDup = candidates.any { (prevRect, _) -> rectsMostlySameButton(prevRect, expanded) }
                if (!isDup) {
                    candidates.add(expanded to isCompactCardAccept)
                }
            }
        }

        return candidates
            .sortedBy { it.first.top }
            .map { (rect, isCompact) ->
                AcceptButtonVerification(
                    isVerified = true,
                    boundsInScreen = rect,
                    confidenceReason = if (isCompact) {
                        "오더카드 '수락' 청록색 박스 확인 (${rect.width()}x${rect.height()}px)"
                    } else {
                        "수락하기 버튼 확인 완료 (${rect.width()}x${rect.height()}px)"
                    },
                    rejectedDetailsButtonCount = detailsBoxes.size,
                    popupBlocked = false,
                    isCompactCardButton = isCompact,
                    screenWidthPx = screenWidthPx,
                    screenHeightPx = screenHeightPx
                )
            }
    }

    private fun rectsMostlySameButton(a: Rect, b: Rect): Boolean {
        val inter = Rect(max(a.left, b.left), max(a.top, b.top), min(a.right, b.right), min(a.bottom, b.bottom))
        if (inter.width() <= 0 || inter.height() <= 0) return false
        val interArea = inter.width().toLong() * inter.height().toLong()
        val minArea = min(a.width().toLong() * a.height().toLong(), b.width().toLong() * b.height().toLong())
        return minArea > 0 && interArea * 100L / minArea >= 55L
    }

    fun detectAcceptButton(
        visionText: Text,
        screenWidthPx: Int,
        screenHeightPx: Int,
        densityDpi: Int,
        excludeOverlayRects: List<Rect> = emptyList()
    ): AcceptButtonVerification {
        if (screenWidthPx <= 0 || screenHeightPx <= 0) {
            return AcceptButtonVerification(
                isVerified = false,
                confidenceReason = "화면 해상도 정보 없음"
            )
        }

        val visibleLines = mutableListOf<LineBox>()
        var rejectedDetailsCount = 0
        for (block in visionText.textBlocks) {
            for (line in block.lines) {
                val trimmed = line.text.trim()
                val box = line.boundingBox
                if (trimmed.isEmpty() || KeywordMatcher.isSelfAppOrNotificationLine(trimmed)) continue
                if (box != null && excludeOverlayRects.any { Rect.intersects(it, box) }) continue
                val compactLine = trimmed.replace(WHITESPACE_REGEX, "")
                if (compactLine.contains("상세")) {
                    rejectedDetailsCount++
                }
                if (box != null) {
                    visibleLines.add(LineBox(trimmed, compactLine, box))
                }
            }
        }

        val fullTextNormalized = visibleLines.joinToString("") { it.compact }
        val hasBlockingPopup = POPUP_BLOCKING_PHRASES.any { phrase ->
            fullTextNormalized.contains(phrase.replace(WHITESPACE_REGEX, ""))
        }

        if (hasBlockingPopup) {
            return AcceptButtonVerification(
                isVerified = false,
                boundsInScreen = null,
                confidenceReason = "안내 팝업(오더 유형·오더번호 안내)이 화면을 가려 클릭을 차단했습니다.",
                rejectedDetailsButtonCount = rejectedDetailsCount,
                popupBlocked = true,
                screenWidthPx = screenWidthPx,
                screenHeightPx = screenHeightPx
            )
        }

        val verifiedList = detectAcceptButtons(
            visionText = visionText,
            screenWidthPx = screenWidthPx,
            screenHeightPx = screenHeightPx,
            densityDpi = densityDpi,
            excludeOverlayRects = excludeOverlayRects
        )
        if (verifiedList.isEmpty()) {
            val detailNotice = if (rejectedDetailsCount > 0) {
                "('상세보기' ${rejectedDetailsCount}건은 수락 대상에서 제외됨)"
            } else {
                ""
            }
            return AcceptButtonVerification(
                isVerified = false,
                boundsInScreen = null,
                confidenceReason = "실제 '수락'/'수락하기' 버튼이 확인되지 않았습니다. $detailNotice".trim(),
                rejectedDetailsButtonCount = rejectedDetailsCount,
                popupBlocked = false,
                screenWidthPx = screenWidthPx,
                screenHeightPx = screenHeightPx
            )
        }

        return verifiedList.first().copy(rejectedDetailsButtonCount = rejectedDetailsCount)
    }

    private fun findPairedPriceAboveAccept(acceptBox: Rect, allLines: List<LineBox>): Rect? {
        val maxVerticalGap = max(acceptBox.height() * 2.8f, 140f)
        return allLines
            .filter { line ->
                val b = line.box
                val isAbove = b.bottom <= (acceptBox.top + acceptBox.height() * 0.4f) &&
                    (acceptBox.top - b.bottom) <= maxVerticalGap
                val horizontalOverlap = abs(b.centerX() - acceptBox.centerX()) <= max(acceptBox.width() * 1.6f, 140f)
                isAbove && horizontalOverlap && PriceParser.extractPricesFromLine(line.raw).isNotEmpty()
            }
            .minByOrNull { abs(acceptBox.top - it.box.bottom) }
            ?.box
    }

    private fun expandTextBoxToButtonBounds(
        textBox: Rect,
        pairedPriceBox: Rect?,
        isCompactAccept: Boolean,
        screenWidthPx: Int,
        screenHeightPx: Int,
        densityDpi: Int
    ): Rect {
        val densityScale = max(densityDpi / 160f, 1f)
        val padX = (if (isCompactAccept) 42f else 48f) * densityScale
        val padTop = (if (isCompactAccept) 24f else 16f) * densityScale
        val padBottom = 16f * densityScale

        val topAnchor = if (pairedPriceBox != null) min(textBox.top, pairedPriceBox.top) else textBox.top
        val leftAnchor = if (pairedPriceBox != null) min(textBox.left, pairedPriceBox.left) else textBox.left
        val rightAnchor = if (pairedPriceBox != null) max(textBox.right, pairedPriceBox.right) else textBox.right

        return Rect(
            max(0, leftAnchor - padX.toInt()),
            max(0, topAnchor - padTop.toInt()),
            min(screenWidthPx, rightAnchor + padX.toInt()),
            min(screenHeightPx, textBox.bottom + padBottom.toInt())
        )
    }
}
