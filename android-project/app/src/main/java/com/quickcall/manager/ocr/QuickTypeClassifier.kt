package com.quickcall.manager.ocr

import android.graphics.Rect
import com.google.mlkit.vision.text.Text
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

enum class QuickType(val shortLabel: String, val badgeText: String) {
    GENERAL("일반", "일반 퀵"),
    RESERVATION("예약", "예약"),
    EXPRESS("급송", "급송"),
    HALF_DAY("반나절", "반나절"),
    AFFILIATE("제휴", "제휴"),
    BIZ("비즈", "비즈");

    companion object {
        val SUB_TYPES: List<QuickType> = listOf(
            EXPRESS,
            HALF_DAY,
            RESERVATION,
            AFFILIATE,
            BIZ
        )

        val ALL_TYPES: List<QuickType> = listOf(
            GENERAL,
            RESERVATION,
            EXPRESS,
            HALF_DAY,
            AFFILIATE,
            BIZ
        )

        fun fromShortLabel(label: String): QuickType? =
            ALL_TYPES.firstOrNull { it.shortLabel == label }
    }
}

data class QuickTypeClassification(
    val hasQuickBadge: Boolean,
    val isGeneralQuick: Boolean,
    val subTypes: List<QuickType>,
    val detectedTypes: List<QuickType>,
    val displayLabel: String,
    val badgeRowBounds: Rect? = null,
    val isNonQuickService: Boolean = false,
    val nonQuickServiceLabel: String? = null
)

/**
 * 카카오 T 픽커 화면 및 오더 행/카드의 퀵 유형을 판별한다.
 * - [퀵] 단독 배지이거나 [퀵] 옆에 크기(초소형·소형·중형)만 있거나 [일반] 배지가 있으면 '일반 퀵'으로 분류한다.
 * - [퀵] 옆에 '예약', '급송', '반나절', '제휴', '비즈' 배지가 있으면 해당 조합으로 분류한다.
 * - [도보], [대리], [화물], [택배], [용달] 등 퀵이 아닌 배정건은 퀵 오더에서 명확히 제외한다.
 */
object QuickTypeClassifier {

    val NON_QUICK_SERVICE_BADGES: List<String> = listOf(
        "도보",
        "대리",
        "화물",
        "택배",
        "용달",
        "배달",
        "한차"
    )

    private val NON_BADGE_PROSE_MARKERS = listOf(
        "퀵비",
        "퀵배송회원",
        "퀵서비스",
        "퀵 서비스",
        "서비스사",
        "회원",
        "오더입니다",
        "오더는",
        "유의사항",
        "오더번호안내",
        "오더유형안내",
        "카드를당겨서",
        "오더 3건",
        "오더 2건",
        "오더 1건",
        "도보배송",
        "하차배송",
        "한차배송",
        "퀵서포트모드",
        "서포트모드",
        "오더카드대기",
        "리스트설정",
        "가까운순",
        "카드설정",
        "수요지도",
        "최대합짐개수",
        "한차배송신청내역"
    )

    private data class TokenBox(
        val text: String,
        val box: Rect,
        val lineText: String
    )

    fun isNonQuickBadgeToken(token: String): String? {
        val clean = token.replace(Regex("[^가-힣]"), "")
        if (clean.isEmpty()) return null
        return NON_QUICK_SERVICE_BADGES.firstOrNull { it == clean }
    }

    fun isQuickAnchorToken(token: String): Boolean {
        val clean = token.replace(Regex("[^가-힣]"), "")
        if (clean.isEmpty() || clean.contains("단거리")) return false
        if (clean == "퀵") return true
        if (clean.startsWith("퀵") && clean.length <= 8) {
            val rest = clean.removePrefix("퀵")
            return QuickType.SUB_TYPES.any { rest.contains(it.shortLabel) } ||
                rest.contains("일반") ||
                rest.contains("초소형") ||
                rest.contains("소형") ||
                rest.contains("중형") ||
                rest == "배송"
        }
        return false
    }

    fun classify(
        visionText: Text,
        acceptButtonBounds: Rect? = null,
        screenHeightPx: Int = 0,
        cardVerticalBand: IntRange? = null,
        cardRegionBounds: Rect? = null
    ): QuickTypeClassification {
        val tokens = mutableListOf<TokenBox>()

        for (block in visionText.textBlocks) {
            for (line in block.lines) {
                val lineTrimmed = line.text.trim()
                if (isProseLine(lineTrimmed)) continue

                for (element in line.elements) {
                    val text = element.text.trim()
                    val box = element.boundingBox ?: continue
                    if (cardRegionBounds != null && !cardRegionBounds.contains(box.centerX(), box.centerY())) {
                        continue
                    } else if (cardRegionBounds == null && cardVerticalBand != null &&
                        (box.centerY() < cardVerticalBand.first || box.centerY() > cardVerticalBand.last)
                    ) {
                        continue
                    }
                    if (text.isNotEmpty()) {
                        tokens.add(TokenBox(text = text, box = box, lineText = lineTrimmed))
                    }
                }
            }
        }

        if (tokens.isEmpty()) {
            return if (cardRegionBounds != null || cardVerticalBand != null) {
                buildResult(hasQuickBadge = false, subTypes = emptyList(), badgeRowBounds = null)
            } else {
                classifyRawLines(visionText.text.lines())
            }
        }

        val quickAnchors = tokens.filter { token ->
            isQuickAnchorToken(token.text)
        }

        if (quickAnchors.isEmpty()) {
            val nonQuickToken = tokens.firstNotNullOfOrNull { t ->
                isNonQuickBadgeToken(t.text)?.let { label -> label to t.box }
            }
            if (nonQuickToken != null) {
                return QuickTypeClassification(
                    hasQuickBadge = false,
                    isGeneralQuick = false,
                    subTypes = emptyList(),
                    detectedTypes = emptyList(),
                    displayLabel = "${nonQuickToken.first} (퀵 아님)",
                    badgeRowBounds = nonQuickToken.second,
                    isNonQuickService = true,
                    nonQuickServiceLabel = nonQuickToken.first
                )
            }

            val standaloneSubTypes = extractSubTypesFromTokens(tokens.map { it.text })
            val hasCargoBadge = hasCargoBadgeInTokens(tokens.map { it.text })
            if (standaloneSubTypes.isNotEmpty() && hasCargoBadge) {
                return buildResult(hasQuickBadge = true, subTypes = standaloneSubTypes, badgeRowBounds = null)
            }

            return if (cardRegionBounds != null || cardVerticalBand != null) {
                buildResult(hasQuickBadge = false, subTypes = emptyList(), badgeRowBounds = null)
            } else {
                classifyRawLines(visionText.text.lines())
            }
        }

        val clusters = quickAnchors.map { anchor ->
            buildClusterForAnchor(anchor, tokens)
        }

        return selectBestCluster(
            clusters = clusters,
            acceptButtonBounds = acceptButtonBounds,
            screenHeightPx = screenHeightPx
        )
    }

    fun classifyRawLines(rawLines: List<String>): QuickTypeClassification {
        val lineClusters = mutableListOf<QuickTypeClassification>()
        val standalonePureSubTypes = linkedSetOf<QuickType>()
        var hasAnyQuickAnchor = false
        var detectedNonQuickLabel: String? = null

        for (raw in rawLines) {
            val line = raw.trim()
            if (line.isEmpty() || isProseLine(line) || KeywordMatcher.isPickerUiChromeLine(line)) continue

            val parts = line.split(Regex("\\s+")).filter { it.isNotBlank() }
            val hasStandaloneQuick = parts.any { isQuickAnchorToken(it) }
            val subTypes = extractSubTypesFromTokens(parts)
            val hasCargoBadge = hasCargoBadgeInTokens(parts)
            val nonQuickOnLine = parts.firstNotNullOfOrNull { isNonQuickBadgeToken(it) }

            if (hasStandaloneQuick) {
                hasAnyQuickAnchor = true
                lineClusters.add(buildResult(hasQuickBadge = true, subTypes = subTypes, badgeRowBounds = null))
            } else if (subTypes.isNotEmpty() && hasCargoBadge && nonQuickOnLine == null) {
                lineClusters.add(buildResult(hasQuickBadge = true, subTypes = subTypes, badgeRowBounds = null))
            } else if (subTypes.isNotEmpty() && nonQuickOnLine == null && parts.all {
                    val c = it.replace(Regex("[^가-힣]"), "")
                    c.isNotEmpty() && isPureBadgeCompoundToken(c)
                }
            ) {
                standalonePureSubTypes.addAll(subTypes)
            } else if (detectedNonQuickLabel == null && nonQuickOnLine != null) {
                detectedNonQuickLabel = nonQuickOnLine
            }
        }

        if (lineClusters.isEmpty()) {
            if (detectedNonQuickLabel != null) {
                return QuickTypeClassification(
                    hasQuickBadge = false,
                    isGeneralQuick = false,
                    subTypes = emptyList(),
                    detectedTypes = emptyList(),
                    displayLabel = "$detectedNonQuickLabel (퀵 아님)",
                    badgeRowBounds = null,
                    isNonQuickService = true,
                    nonQuickServiceLabel = detectedNonQuickLabel
                )
            }
            return QuickTypeClassification(
                hasQuickBadge = false,
                isGeneralQuick = false,
                subTypes = emptyList(),
                detectedTypes = emptyList(),
                displayLabel = "퀵 유형 미확인",
                badgeRowBounds = null
            )
        }

        if (hasAnyQuickAnchor && standalonePureSubTypes.isNotEmpty() &&
            lineClusters.size == 1 && lineClusters.first().isGeneralQuick
        ) {
            return buildResult(
                hasQuickBadge = true,
                subTypes = standalonePureSubTypes.toList(),
                badgeRowBounds = lineClusters.first().badgeRowBounds
            )
        }

        return mergeClustersIfNeeded(lineClusters)
    }

    private fun buildClusterForAnchor(
        anchor: TokenBox,
        allTokens: List<TokenBox>
    ): QuickTypeClassification {
        val anchorRect = anchor.box
        val rowToleranceY = max(anchorRect.height() * 1.25f, 26f)
        val maxRightDistance = max(anchorRect.width() * 10, 520)

        val nearbyTokens = allTokens
            .filter { token ->
                val yDiff = abs(token.box.centerY() - anchorRect.centerY())
                val horizontallyNear = token.box.left >= (anchorRect.left - anchorRect.width()) &&
                    token.box.left <= (anchorRect.right + maxRightDistance)
                yDiff <= rowToleranceY && horizontallyNear
            }
            .sortedBy { it.box.left }

        val subTypes = extractSubTypesFromTokens(nearbyTokens.map { it.text })

        val mergedRect = Rect(anchorRect)
        for (token in nearbyTokens) {
            val matched = extractSubTypesFromTokens(listOf(token.text))
            if (matched.isNotEmpty() || isQuickAnchorToken(token.text)) {
                mergedRect.left = min(mergedRect.left, token.box.left)
                mergedRect.top = min(mergedRect.top, token.box.top)
                mergedRect.right = max(mergedRect.right, token.box.right)
                mergedRect.bottom = max(mergedRect.bottom, token.box.bottom)
            }
        }

        return buildResult(
            hasQuickBadge = true,
            subTypes = subTypes,
            badgeRowBounds = mergedRect
        )
    }

    private fun selectBestCluster(
        clusters: List<QuickTypeClassification>,
        acceptButtonBounds: Rect?,
        screenHeightPx: Int
    ): QuickTypeClassification {
        if (clusters.size == 1) return clusters.first()

        if (acceptButtonBounds != null && screenHeightPx > 0) {
            val maxCardSpanPx = (screenHeightPx * 0.30f).toInt()
            val cardMatched = clusters
                .filter { cluster ->
                    val box = cluster.badgeRowBounds ?: return@filter false
                    box.top <= (acceptButtonBounds.bottom + 40) &&
                        (acceptButtonBounds.top - box.top) <= maxCardSpanPx
                }
                .minByOrNull { cluster ->
                    abs(acceptButtonBounds.centerY() - (cluster.badgeRowBounds?.centerY() ?: 0))
                }
            if (cardMatched != null) return cardMatched
        }

        return mergeClustersIfNeeded(clusters)
    }

    private fun mergeClustersIfNeeded(clusters: List<QuickTypeClassification>): QuickTypeClassification {
        if (clusters.size == 1) return clusters.first()

        val first = clusters.minByOrNull { it.badgeRowBounds?.top ?: Int.MAX_VALUE } ?: clusters.first()
        val allTypes = linkedSetOf<QuickType>()
        clusters.forEach { cluster -> allTypes.addAll(cluster.detectedTypes) }

        val distinctLabels = clusters.map { it.displayLabel }.distinct()
        val combinedLabel = if (distinctLabels.size == 1) {
            distinctLabels.first()
        } else {
            distinctLabels.joinToString(" / ")
        }

        return QuickTypeClassification(
            hasQuickBadge = true,
            isGeneralQuick = clusters.any { it.isGeneralQuick },
            subTypes = allTypes.filter { it != QuickType.GENERAL },
            detectedTypes = allTypes.toList(),
            displayLabel = combinedLabel,
            badgeRowBounds = first.badgeRowBounds
        )
    }

    private fun buildResult(
        hasQuickBadge: Boolean,
        subTypes: List<QuickType>,
        badgeRowBounds: Rect?
    ): QuickTypeClassification {
        if (!hasQuickBadge) {
            return QuickTypeClassification(
                hasQuickBadge = false,
                isGeneralQuick = false,
                subTypes = emptyList(),
                detectedTypes = emptyList(),
                displayLabel = "퀵 유형 미확인",
                badgeRowBounds = badgeRowBounds
            )
        }

        val isGeneral = subTypes.isEmpty()
        val detectedTypes = if (isGeneral) listOf(QuickType.GENERAL) else subTypes
        val displayLabel = if (isGeneral) {
            QuickType.GENERAL.badgeText
        } else {
            "퀵 · ${subTypes.joinToString(" · ") { it.badgeText }}"
        }

        return QuickTypeClassification(
            hasQuickBadge = true,
            isGeneralQuick = isGeneral,
            subTypes = subTypes,
            detectedTypes = detectedTypes,
            displayLabel = displayLabel,
            badgeRowBounds = badgeRowBounds
        )
    }

    private fun extractSubTypesFromTokens(tokens: List<String>): List<QuickType> {
        val found = linkedSetOf<QuickType>()
        for (rawToken in tokens) {
            val clean = rawToken.replace(Regex("[^가-힣]"), "")
            if (clean.isEmpty() || clean.contains("퀵비") || clean.contains("단거리")) continue
            if (!isPureBadgeCompoundToken(clean)) continue
            for (subType in QuickType.SUB_TYPES) {
                if (clean.contains(subType.shortLabel)) {
                    found.add(subType)
                }
            }
        }
        return found.toList()
    }

    private fun hasCargoBadgeInTokens(tokens: List<String>): Boolean {
        for (rawToken in tokens) {
            val clean = rawToken.replace(Regex("[^가-힣]"), "")
            if (clean.isEmpty() || clean.contains("퀵비")) continue
            if (!isPureBadgeCompoundToken(clean)) continue
            if (clean.contains("초소형") || clean.contains("소형") || clean.contains("중형")) {
                return true
            }
        }
        return false
    }

    private fun isPureBadgeCompoundToken(cleanKorean: String): Boolean {
        if (cleanKorean.length > 12) return false
        var remaining = cleanKorean.removePrefix("퀵")
        val badgePieces = QuickType.SUB_TYPES.map { it.shortLabel } + listOf(
            "일반",
            "초소형",
            "소형",
            "중형",
            "승용차",
            "승",
            "오토바이",
            "다마스",
            "라보",
            "배송"
        )
        var progressed = true
        while (remaining.isNotEmpty() && progressed) {
            progressed = false
            for (piece in badgePieces) {
                if (remaining.startsWith(piece)) {
                    remaining = remaining.removePrefix(piece)
                    progressed = true
                    break
                }
            }
        }
        return remaining.isEmpty()
    }

    private fun isProseLine(line: String): Boolean {
        val compact = line.replace(" ", "")
        if (compact.length > 65) return true
        if (KeywordMatcher.isPickerUiChromeLine(line)) return true
        return NON_BADGE_PROSE_MARKERS.any { marker ->
            compact.contains(marker.replace(" ", ""))
        }
    }
}
