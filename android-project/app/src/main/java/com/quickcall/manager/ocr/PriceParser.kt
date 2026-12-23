package com.quickcall.manager.ocr

import android.graphics.Rect
import com.google.mlkit.vision.text.Text
import kotlin.math.abs
import kotlin.math.max

/**
 * 카카오 T 픽커 화면에서 실제 오더 수익/단가(원/P)를 추출한다.
 * - '최종 수익', '수락' 버튼 단가, '배송비'를 최우선으로 사용한다.
 * - '유의사항' 고객 메모(예: "퀵비 15000원으로 쳐서")는 항상 제외한다.
 * - '착불' 금액은 '최종 수익'/'배송비'가 함께 표시된 화면에서는 제외하고, 서포트 오더 등 착불만 표시된 카드에서는 보조 단가로 인식한다.
 * - 거리(km/m), 크기(cm), 무게(kg), 시간(16:50/10분), 날짜(6/21), 지번(32-5), 호수(201호) 숫자는 제외한다.
 */
object PriceParser {

    const val DEFAULT_MIN_PRICE_WON = 6_000
    private const val MIN_VALID_PRICE = 1_000
    private const val MIN_VALID_SUFFIX_PRICE = 100
    private const val MAX_VALID_PRICE = 2_000_000

    private const val PRIORITY_FINAL_PROFIT = 4
    private const val PRIORITY_ACCEPT_BUTTON = 3
    private const val PRIORITY_FARE = 2
    private const val PRIORITY_GENERAL = 1
    private const val PRIORITY_COD_FALLBACK = 0

    private val NON_PRICE_UNIT_REGEX = Regex(
        """\d[\d.,]*\s*(?:km|m|cm|mm|kg|g|분|시간|초|건|호|번길|길|박스|층|%)""",
        RegexOption.IGNORE_CASE
    )
    private val TIME_OR_DATE_REGEX = Regex("""\b\d{1,2}\s*[:/]\s*\d{1,2}\b""")
    private val HYPHEN_NUMBER_REGEX = Regex("""\b\d+\s*-\s*\d+\b""")

    private val COMMA_PRICE_REGEX = Regex("""(?<!\d)([1-9]\d{0,2}(?:,\d{3})+)\s*(?:원|P|p)?(?!\d)""")
    private val SUFFIX_PRICE_REGEX = Regex("""(?<!\d)([1-9]\d{2,6})\s*(?:원|P|p)(?!\w)""")

    private val STRICT_EXCLUDED_MARKERS = listOf(
        "유의사항",
        "영수증",
        "계좌",
        "보내드리",
        "쳐서",
        "물품가",
        "상품가",
        "대신결제"
    )

    private val COD_MARKERS = listOf(
        "착불",
        "받아야할현금",
        "현금"
    )

    private val FINAL_PROFIT_MARKERS = listOf("최종수익", "예상수익", "총수익")
    private val FARE_MARKERS = listOf("배송비", "배정단가", "추천가", "기본요금", "운임")

    data class PriceMatch(
        val text: String,
        val amountWon: Int,
        val boundingBox: Rect?,
        val priority: Int,
        val sourceLabel: String
    )

    data class PriceEvaluation(
        val detectedPricesWon: List<Int>,
        val primaryPriceWon: Int?,
        val primarySourceLabel: String,
        val minPriceWon: Int,
        val filterEnabled: Boolean,
        val meetsCondition: Boolean,
        val summaryKorean: String
    )

    private data class LineSnapshot(
        val text: String,
        val compact: String,
        val box: Rect?
    )

    fun evaluate(
        visionText: Text,
        minPriceWon: Int,
        filterEnabled: Boolean,
        acceptButtonBounds: Rect? = null,
        excludeOverlayRects: List<Rect> = emptyList()
    ): PriceEvaluation {
        val allLines = mutableListOf<LineSnapshot>()
        for (block in visionText.textBlocks) {
            for (line in block.lines) {
                val trimmed = line.text.trim()
                val box = line.boundingBox
                if (trimmed.isEmpty()) continue
                if (KeywordMatcher.isSelfAppOrNotificationLine(trimmed)) continue
                if (box != null && excludeOverlayRects.any { Rect.intersects(it, box) }) continue
                allLines.add(
                    LineSnapshot(
                        text = trimmed,
                        compact = trimmed.replace(" ", ""),
                        box = box
                    )
                )
            }
        }

        val finalProfitLabelBoxes = allLines
            .filter { line -> FINAL_PROFIT_MARKERS.any { line.compact.contains(it) } }
            .mapNotNull { it.box }

        val strictExcludedRowBoxes = allLines
            .filter { line -> STRICT_EXCLUDED_MARKERS.any { line.compact.contains(it) } }
            .mapNotNull { it.box }

        val codRowBoxes = allLines
            .filter { line -> COD_MARKERS.any { line.compact.contains(it) } }
            .mapNotNull { it.box }

        val fareLabelBoxes = allLines
            .filter { line -> FARE_MARKERS.any { line.compact.contains(it) } }
            .mapNotNull { it.box }

        val matches = mutableListOf<PriceMatch>()

        for (line in allLines) {
            if (isSameRowOrContains(line, STRICT_EXCLUDED_MARKERS, strictExcludedRowBoxes)) continue

            val amounts = extractPricesFromLine(line.text)
            if (amounts.isEmpty()) continue

            val (priority, sourceLabel) = resolvePriority(
                line = line,
                finalProfitLabelBoxes = finalProfitLabelBoxes,
                fareLabelBoxes = fareLabelBoxes,
                codRowBoxes = codRowBoxes,
                acceptButtonBounds = acceptButtonBounds
            )

            for (amount in amounts) {
                matches.add(
                    PriceMatch(
                        text = line.text,
                        amountWon = amount,
                        boundingBox = line.box,
                        priority = priority,
                        sourceLabel = sourceLabel
                    )
                )
            }
        }

        return buildEvaluation(matches, minPriceWon, filterEnabled)
    }

    /**
     * 특정 수락 청록색 박스(acceptButtonBounds)가 속한 오더카드 범위 내 단가를 우선 평가하고,
     * 카드 내부에 단가가 없으면 전체 화면 기준 단가 평가로 폴백한다.
     */
    fun evaluateForCard(
        visionText: Text,
        minPriceWon: Int,
        filterEnabled: Boolean,
        acceptButtonBounds: Rect,
        cardRegionBounds: Rect? = null
    ): PriceEvaluation {
        val cardMatches = mutableListOf<PriceMatch>()
        val buttonCheckBox = Rect(
            acceptButtonBounds.left - 36,
            acceptButtonBounds.top - 36,
            acceptButtonBounds.right + 36,
            acceptButtonBounds.bottom + 36
        )
        val fallbackBandTop = acceptButtonBounds.top - (acceptButtonBounds.height() * 0.25f).toInt().coerceAtLeast(24)
        val fallbackBandBottom = acceptButtonBounds.bottom + (acceptButtonBounds.height() * 0.25f).toInt().coerceAtLeast(24)

        for (block in visionText.textBlocks) {
            for (line in block.lines) {
                val trimmed = line.text.trim()
                val compact = trimmed.replace(" ", "")
                val box = line.boundingBox ?: continue
                if (STRICT_EXCLUDED_MARKERS.any { compact.contains(it) }) continue

                val inButton = Rect.intersects(buttonCheckBox, box)
                val inSameCard = if (cardRegionBounds != null) {
                    cardRegionBounds.contains(box.centerX(), box.centerY())
                } else {
                    box.centerY() in fallbackBandTop..fallbackBandBottom
                }
                if (!inButton && !inSameCard) continue

                val amounts = extractPricesFromLine(trimmed)
                if (amounts.isEmpty()) continue

                val isFinal = FINAL_PROFIT_MARKERS.any { compact.contains(it) }
                val isCod = COD_MARKERS.any { compact.contains(it) }
                val priority = when {
                    isFinal -> PRIORITY_FINAL_PROFIT
                    inButton -> PRIORITY_ACCEPT_BUTTON
                    isCod -> PRIORITY_COD_FALLBACK
                    else -> PRIORITY_FARE
                }
                val label = when {
                    isFinal -> "최종 수익"
                    inButton -> "수락 박스 단가"
                    isCod -> "착불 단가"
                    else -> "카드 단가"
                }

                for (amount in amounts) {
                    cardMatches.add(PriceMatch(trimmed, amount, box, priority, label))
                }
            }
        }

        if (cardMatches.isNotEmpty()) {
            return buildEvaluation(cardMatches, minPriceWon, filterEnabled)
        }
        return evaluate(visionText, minPriceWon, filterEnabled, acceptButtonBounds)
    }

    fun evaluateRawText(
        rawText: String,
        minPriceWon: Int,
        filterEnabled: Boolean
    ): PriceEvaluation {
        val matches = mutableListOf<PriceMatch>()
        var inMemoSection = false

        for (raw in rawText.lines()) {
            val line = raw.trim()
            if (line.isEmpty() || KeywordMatcher.isSelfAppOrNotificationLine(line)) continue
            val compact = line.replace(" ", "")

            if (compact.contains("유의사항")) {
                inMemoSection = true
            }
            if (FINAL_PROFIT_MARKERS.any { compact.contains(it) } ||
                FARE_MARKERS.any { compact.contains(it) } ||
                COD_MARKERS.any { compact.contains(it) }
            ) {
                inMemoSection = false
            }

            if (inMemoSection || STRICT_EXCLUDED_MARKERS.any { compact.contains(it) }) {
                continue
            }

            val (priority, sourceLabel) = when {
                FINAL_PROFIT_MARKERS.any { compact.contains(it) } -> PRIORITY_FINAL_PROFIT to "최종 수익"
                FARE_MARKERS.any { compact.contains(it) } -> PRIORITY_FARE to "배송비"
                COD_MARKERS.any { compact.contains(it) } -> PRIORITY_COD_FALLBACK to "착불 단가"
                else -> PRIORITY_GENERAL to "인식 단가"
            }

            for (amount in extractPricesFromLine(line)) {
                matches.add(PriceMatch(line, amount, null, priority, sourceLabel))
            }
        }

        return buildEvaluation(matches, minPriceWon, filterEnabled)
    }

    fun extractPricesFromLine(rawLine: String): List<Int> {
        val cleaned = rawLine
            .replace(NON_PRICE_UNIT_REGEX, " ")
            .replace(TIME_OR_DATE_REGEX, " ")
            .replace(HYPHEN_NUMBER_REGEX, " ")

        val results = linkedSetOf<Int>()

        for (match in COMMA_PRICE_REGEX.findAll(cleaned)) {
            val numeric = match.groupValues[1].replace(",", "").toIntOrNull() ?: continue
            if (numeric in MIN_VALID_PRICE..MAX_VALID_PRICE) {
                results.add(numeric)
            }
        }

        for (match in SUFFIX_PRICE_REGEX.findAll(cleaned)) {
            val numeric = match.groupValues[1].toIntOrNull() ?: continue
            if (numeric in MIN_VALID_SUFFIX_PRICE..MAX_VALID_PRICE) {
                results.add(numeric)
            }
        }

        return results.toList()
    }

    private fun isSameRowOrContains(
        line: LineSnapshot,
        markers: List<String>,
        rowBoxes: List<Rect>
    ): Boolean {
        if (markers.any { line.compact.contains(it) }) return true
        val box = line.box ?: return false
        return rowBoxes.any { target ->
            abs(box.centerY() - target.centerY()) <= max(box.height(), target.height()) * 1.4f
        }
    }

    private fun resolvePriority(
        line: LineSnapshot,
        finalProfitLabelBoxes: List<Rect>,
        fareLabelBoxes: List<Rect>,
        codRowBoxes: List<Rect>,
        acceptButtonBounds: Rect?
    ): Pair<Int, String> {
        if (FINAL_PROFIT_MARKERS.any { line.compact.contains(it) }) {
            return PRIORITY_FINAL_PROFIT to "최종 수익"
        }

        val box = line.box
        if (box != null) {
            val sameRowAsFinalProfit = finalProfitLabelBoxes.any { labelBox ->
                abs(box.centerY() - labelBox.centerY()) <= max(box.height(), labelBox.height()) * 1.5f
            }
            if (sameRowAsFinalProfit) {
                return PRIORITY_FINAL_PROFIT to "최종 수익"
            }

            if (acceptButtonBounds != null) {
                val expanded = Rect(
                    acceptButtonBounds.left - 40,
                    acceptButtonBounds.top - 120,
                    acceptButtonBounds.right + 40,
                    acceptButtonBounds.bottom + 40
                )
                if (Rect.intersects(expanded, box)) {
                    return PRIORITY_ACCEPT_BUTTON to "수락 버튼 단가"
                }
            }

            if (isSameRowOrContains(line, COD_MARKERS, codRowBoxes)) {
                return PRIORITY_COD_FALLBACK to "착불 단가"
            }

            val sameRowAsFare = fareLabelBoxes.any { labelBox ->
                abs(box.centerY() - labelBox.centerY()) <= max(box.height(), labelBox.height()) * 1.4f
            }
            if (sameRowAsFare || FARE_MARKERS.any { line.compact.contains(it) }) {
                return PRIORITY_FARE to "배송비"
            }
        } else {
            if (COD_MARKERS.any { line.compact.contains(it) }) {
                return PRIORITY_COD_FALLBACK to "착불 단가"
            }
            if (FARE_MARKERS.any { line.compact.contains(it) }) {
                return PRIORITY_FARE to "배송비"
            }
        }

        return PRIORITY_GENERAL to "인식 단가"
    }

    private fun buildEvaluation(
        matches: List<PriceMatch>,
        minPriceWon: Int,
        filterEnabled: Boolean
    ): PriceEvaluation {
        val nonCodMatches = matches.filter { it.priority > PRIORITY_COD_FALLBACK }
        val activeMatches = if (nonCodMatches.isNotEmpty()) nonCodMatches else matches

        val distinctPrices = activeMatches.map { it.amountWon }.distinct()

        val bestMatch = activeMatches
            .sortedWith(compareByDescending<PriceMatch> { it.priority }.thenByDescending { it.amountWon })
            .firstOrNull()

        val primaryPrice = bestMatch?.amountWon
        val sourceLabel = bestMatch?.sourceLabel ?: "단가"

        val meets = when {
            !filterEnabled -> true
            bestMatch != null && bestMatch.priority >= PRIORITY_FINAL_PROFIT -> bestMatch.amountWon >= minPriceWon
            else -> distinctPrices.any { it >= minPriceWon }
        }

        val summary = when {
            distinctPrices.isEmpty() || primaryPrice == null -> {
                if (filterEnabled) "단가 미인식 (${formatWon(minPriceWon)} 이상 필요)" else "단가 미인식"
            }
            !filterEnabled -> {
                "$sourceLabel ${formatWon(primaryPrice)} (금액 제한 꺼짐)"
            }
            meets -> {
                val qualifyingDisplay = if (bestMatch.priority >= PRIORITY_FINAL_PROFIT) {
                    primaryPrice
                } else {
                    distinctPrices.filter { it >= minPriceWon }.maxOrNull() ?: primaryPrice
                }
                "$sourceLabel ${formatWon(qualifyingDisplay)} (${formatWon(minPriceWon)} 이상 충족)"
            }
            else -> {
                "$sourceLabel ${formatWon(primaryPrice)} (${formatWon(minPriceWon)} 미만 제외)"
            }
        }

        return PriceEvaluation(
            detectedPricesWon = distinctPrices,
            primaryPriceWon = primaryPrice,
            primarySourceLabel = sourceLabel,
            minPriceWon = minPriceWon,
            filterEnabled = filterEnabled,
            meetsCondition = meets,
            summaryKorean = summary
        )
    }

    fun formatWon(amount: Int): String = "%,d원".format(amount)
}
