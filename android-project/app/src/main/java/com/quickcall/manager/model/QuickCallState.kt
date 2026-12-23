package com.quickcall.manager.model

import android.graphics.Rect
import com.quickcall.manager.ocr.KeywordMatcher
import com.quickcall.manager.ocr.PriceParser
import com.quickcall.manager.ocr.QuickType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class OcrRunState {
    IDLE,
    RUNNING,
    PAUSED
}

enum class FoldDisplayMode {
    COVER_SCREEN,
    UNFOLDED_MAIN,
    UNKNOWN
}

data class DisplayGeometry(
    val widthPx: Int = 0,
    val heightPx: Int = 0,
    val densityDpi: Int = 0,
    val rotationDegrees: Int = 0,
    val foldMode: FoldDisplayMode = FoldDisplayMode.UNKNOWN,
    val isLandscape: Boolean = false
) {
    fun summaryKorean(): String {
        val modeLabel = when (foldMode) {
            FoldDisplayMode.COVER_SCREEN -> "접은 화면(커버)"
            FoldDisplayMode.UNFOLDED_MAIN -> "펼친 화면(메인)"
            FoldDisplayMode.UNKNOWN -> "화면 확인 중"
        }
        val orientLabel = if (isLandscape) "가로" else "세로"
        return "$modeLabel · ${widthPx}x${heightPx} · ${densityDpi}dpi · $orientLabel"
    }
}

data class AcceptButtonVerification(
    val isVerified: Boolean = false,
    val boundsInScreen: Rect? = null,
    val confidenceReason: String = "수락 버튼 미확인",
    val rejectedDetailsButtonCount: Int = 0,
    val popupBlocked: Boolean = false,
    val isCompactCardButton: Boolean = false,
    val screenWidthPx: Int = 0,
    val screenHeightPx: Int = 0
)

data class DetectionEvent(
    val tokenId: Long = 0L,
    val quickTypeLabel: String = "퀵 유형 미확인",
    val detectedQuickTypes: List<QuickType> = emptyList(),
    val matchedCargoKeywords: List<String> = emptyList(),
    val matchedKeywords: List<String> = emptyList(),
    val detectedPricesWon: List<Int> = emptyList(),
    val primaryPriceWon: Int? = null,
    val priceSourceLabel: String = "단가",
    val priceConditionMet: Boolean = false,
    val priceSummaryKorean: String = "단가 미인식",
    val detectedAtEpochMs: Long = 0L,
    val screenFingerprint: String = "",
    val acceptButton: AcceptButtonVerification = AcceptButtonVerification(),
    val clickConsumed: Boolean = false
)

data class DetectionLogEntry(
    val timestampText: String,
    val message: String,
    val isError: Boolean = false
)

data class QuickCallUiState(
    val runState: OcrRunState = OcrRunState.IDLE,
    val displayGeometry: DisplayGeometry = DisplayGeometry(),
    val minPriceWon: Int = PriceParser.DEFAULT_MIN_PRICE_WON,
    val priceFilterEnabled: Boolean = true,
    val alarmEnabled: Boolean = true,
    val ocrAlarmEnabled: Boolean = true,
    val autoTouchEnabled: Boolean = false,
    val autoTouchBannerMode: AutoTouchBannerMode = AutoTouchBannerMode.STATUS_BAR,
    val autoTouchBannerMinimized: Boolean = true,
    val urgentFloodGuardEnabled: Boolean = true,
    val urgentFloodCooldownMs: Long = 2_500L,
    val urgentFloodMaxInWindow: Int = 2,
    val urgentFloodBlockedCount: Int = 0,
    val autoTouchStatusMessage: String = "자동 터치 꺼짐 (알림 + 수동 확인 클릭 모드)",
    val enabledQuickTypes: Set<QuickType> = QuickType.ALL_TYPES.toSet(),
    val enabledCargoKeywords: Set<String> = KeywordMatcher.CARGO_KEYWORDS.toSet(),
    val lastDetection: DetectionEvent? = null,
    val clickStatusMessage: String = "사용자 확인 대기 중",
    val lastErrorMessage: String? = null,
    val accessibilityConnected: Boolean = false,
    val targetAllApps: Boolean = true,
    val targetAppPackages: Set<String> = emptySet(),
    val targetAppSummary: String = "모든 앱 (화면 전체)",
    val blacklistEnabled: Boolean = true,
    val excludedKeywords: Set<String> = setOf("생수", "케이크"),
    val blacklistExceptionPriceWon: Int = 25000,
    val ttsEnabled: Boolean = true,
    val urgentAlarmEnabled: Boolean = true,
    val checkAlarmEnabled: Boolean = true,
    val smallPriceAlarmEnabled: Boolean = true,
    val urgentSoundEnabled: Boolean = true,
    val checkSoundEnabled: Boolean = true,
    val smallPriceSoundEnabled: Boolean = true,
    val urgentTargetAllApps: Boolean = true,
    val urgentTargetAppPackages: Set<String> = emptySet(),
    val urgentTargetAppSummary: String = "모든 앱 (화면 전체)",
    val checkTargetAllApps: Boolean = true,
    val checkTargetAppPackages: Set<String> = emptySet(),
    val checkTargetAppSummary: String = "모든 앱 (화면 전체)",
    val smallPriceTargetAllApps: Boolean = true,
    val smallPriceTargetAppPackages: Set<String> = emptySet(),
    val smallPriceTargetAppSummary: String = "모든 앱 (화면 전체)",
    val urgentSoundUri: String? = null,
    val urgentSoundTitle: String = "시스템 알림 설정 따름",
    val checkSoundUri: String? = null,
    val checkSoundTitle: String = "시스템 알림 설정 따름",
    val smallPriceSoundUri: String? = null,
    val smallPriceSoundTitle: String = "시스템 알림 설정 따름",
    val urgentAlertStyle: UrgentAlertStyle = UrgentAlertStyle.PREMIUM_HUD,
    val urgentIntroEnabled: Boolean = true,
    val urgentScreenBandEnabled: Boolean = true,
    val urgentBandGlow: Float = 1.0f,
    val urgentDisplaySeconds: Int = 60,
    val urgentCalmMode: Boolean = false,
    val urgentAutoCaptureLearningEnabled: Boolean = true,
    val opticalBarEnabled: Boolean = true,
    val opticalPreset: String = "police_rb",
    val opticalLensStyle: String = "triangle",
    val opticalHazardStripe: Boolean = false,
    val opticalBrightnessPct: Int = 130,
    val opticalModuleMask: Int = 0b11111111,
    val dlCapturedCount: Int = 0,
    val dlTrainedSteps: Int = 0,
    val dlAccuracyPct: Int = 82,
    val dlLastBoostPoints: Int = 0,
    val dlLastCapturePath: String? = null,
    val logs: List<DetectionLogEntry> = emptyList()
)

enum class AutoTouchBannerMode(val prefValue: String, val labelKo: String, val shortLabel: String) {
    STATUS_BAR("STATUS_BAR", "상단 시간·배터리 줄 (화면 침범 0%)", "시간줄"),
    NOTIFICATION_ONLY("NOTIFICATION", "위 알림창만 (오버레이 0%)", "알림창만"),
    MICRO_PILL("MICRO_PILL", "초소형 미니 점", "미니 점"),
    EXPANDED("EXPANDED", "전체 HUD 바", "전체 바");

    companion object {
        fun fromPref(value: String?, legacyMinimized: Boolean = true): AutoTouchBannerMode {
            val matched = entries.firstOrNull { it.prefValue == value }
            if (matched != null) return matched
            return if (legacyMinimized) STATUS_BAR else EXPANDED
        }
    }
}

enum class UrgentAlertStyle(val prefValue: String, val labelKo: String) {
    PREMIUM_HUD("PREMIUM_HUD", "프리미엄 HUD 경보"),
    RED_ALERT_CARD("RED_ALERT_CARD", "적색경보 속보 카드");

    companion object {
        fun fromPref(value: String?): UrgentAlertStyle {
            return entries.firstOrNull { it.prefValue == value } ?: PREMIUM_HUD
        }
    }
}

enum class AlarmCategory {
    URGENT,
    CHECK,
    SMALL_PRICE
}

object QuickCallStateRepository {
    const val APP_VERSION = "1.8.5"
    const val APP_VERSION_CODE = 14
    const val VERSION_CHANGELOG_INLINE =
        "페이지·배너별 컨트롤러 탭 전면 분리(OCR·필터/알람1·2·3/배너·LED/자동터치/권한·로그) · Fold5 스크롤 피로 제거"

    private val _uiState = MutableStateFlow(QuickCallUiState())
    val uiState: StateFlow<QuickCallUiState> = _uiState.asStateFlow()

    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.KOREA)

    private const val AUTO_TOUCH_WAITING_MSG =
        "자동터치 최우선 감시 중 ('수락' 사라질 때까지 연속 터치 · 긴급알림 중에도 우선 실행)"

    fun setRunState(newState: OcrRunState, logMessage: String? = null) {
        _uiState.update { current ->
            val next = current.copy(
                runState = newState,
                lastErrorMessage = if (newState == OcrRunState.IDLE) null else current.lastErrorMessage
            )
            if (logMessage != null) appendLogInternal(next, logMessage, isError = false) else next
        }
    }

    fun setAlarmEnabled(enabled: Boolean, logMessage: String? = null) {
        _uiState.update { current ->
            val next = current.copy(alarmEnabled = enabled)
            val msg = logMessage ?: if (enabled) {
                "일반 알람 켜짐 (접근성·팝업 감지 시 긴급/확인 알람)"
            } else {
                "일반 알람 꺼짐 (접근성·팝업 소리/배너 중단)"
            }
            appendLogInternal(next, msg, isError = false)
        }
    }

    fun setOcrAlarmEnabled(enabled: Boolean, logMessage: String? = null) {
        _uiState.update { current ->
            val next = current.copy(ocrAlarmEnabled = enabled)
            val msg = logMessage ?: if (enabled) {
                "OCR 알림 켜짐 (화면공유·스크린샷 OCR 인식 시 긴급/확인 알람)"
            } else {
                "OCR 알림 꺼짐 (OCR 화면 인식 알림 무음·배너 숨김)"
            }
            appendLogInternal(next, msg, isError = false)
        }
    }

    fun setAutoTouchEnabled(enabled: Boolean, logMessage: String? = null) {
        _uiState.update { current ->
            val statusText = if (enabled) {
                AUTO_TOUCH_WAITING_MSG
            } else {
                "자동 터치 꺼짐 (알림 + 수동 확인 클릭 모드)"
            }
            val next = current.copy(
                autoTouchEnabled = enabled,
                autoTouchStatusMessage = statusText
            )
            val msg = logMessage ?: if (enabled) {
                "오더카드 자동터치 최우선 켜짐 (긴급알림 중에도 터치 무조건 최우선 · 옵션 유지)"
            } else {
                "오더카드 자동 수락 터치 꺼짐"
            }
            appendLogInternal(next, msg, isError = false)
        }
    }

    fun setAutoTouchBannerMode(mode: AutoTouchBannerMode, logChange: Boolean = true) {
        _uiState.update { current ->
            val next = current.copy(
                autoTouchBannerMode = mode,
                autoTouchBannerMinimized = (mode != AutoTouchBannerMode.EXPANDED)
            )
            if (!logChange) return@update next
            val msg = when (mode) {
                AutoTouchBannerMode.STATUS_BAR ->
                    "자동터치 배너: 상단 시간·배터리 줄 고정 (앱 화면 침범 0%)"
                AutoTouchBannerMode.NOTIFICATION_ONLY ->
                    "자동터치 배너: 위 알림창만 표시 (화면 오버레이 0%)"
                AutoTouchBannerMode.MICRO_PILL ->
                    "자동터치 배너: 초소형 미니 점 모드 (경보 시 자동 숨김)"
                AutoTouchBannerMode.EXPANDED ->
                    "자동터치 배너: 전체 HUD 바 확장 모드 (경보 시 자동 숨김)"
            }
            appendLogInternal(next, msg, isError = false)
        }
    }

    fun setAutoTouchBannerMinimized(minimized: Boolean, logChange: Boolean = true) {
        setAutoTouchBannerMode(
            if (minimized) AutoTouchBannerMode.STATUS_BAR else AutoTouchBannerMode.EXPANDED,
            logChange = logChange
        )
    }

    fun setUrgentFloodLimit(
        enabled: Boolean,
        cooldownMs: Long,
        maxInWindow: Int,
        logChange: Boolean = true
    ) {
        val safeCooldown = cooldownMs.coerceIn(500L, 15_000L)
        val safeMax = maxInWindow.coerceIn(1, 10)
        com.quickcall.manager.alert.AlertFilterGate.configureUrgentFloodLimit(enabled, safeCooldown, safeMax)
        _uiState.update { current ->
            val next = current.copy(
                urgentFloodGuardEnabled = enabled,
                urgentFloodCooldownMs = safeCooldown,
                urgentFloodMaxInWindow = safeMax
            )
            if (!logChange) return@update next
            val msg = if (enabled) {
                val secStr = String.format(Locale.US, "%.1f초", safeCooldown / 1000.0)
                "긴급 폭주 제한 설정: 켜짐 (최소 간격 $secStr · 20초 내 최대 ${safeMax}건)"
            } else {
                "긴급 폭주 제한 설정: 꺼짐 (연속 긴급알람 제한 해제)"
            }
            appendLogInternal(next, msg, isError = false)
        }
    }

    fun resetUrgentFloodBlockedCount() {
        com.quickcall.manager.alert.AlertFilterGate.resetUrgentFloodBlockedCount()
        _uiState.update { current ->
            val next = current.copy(urgentFloodBlockedCount = 0)
            appendLogInternal(next, "긴급 폭주 차단 기록 초기화됨", isError = false)
        }
    }

    fun recordUrgentFloodBlocked(totalCount: Int) {
        _uiState.update { current ->
            current.copy(urgentFloodBlockedCount = totalCount)
        }
    }

    fun updateAutoTouchProgress(statusMessage: String, logMessage: String? = null) {
        _uiState.update { current ->
            val next = current.copy(
                autoTouchStatusMessage = statusMessage,
                clickStatusMessage = statusMessage
            )
            if (logMessage != null) appendLogInternal(next, logMessage, isError = false) else next
        }
    }

    /**
     * 한 건의 오더카드 수락이 끝나거나 '수락' 버튼이 사라져도 자동 터치 옵션(autoTouchEnabled)은 끄지 않고 유지한다.
     */
    fun finishCurrentCardAutoTouch(reason: String) {
        _uiState.update { current ->
            val next = current.copy(
                autoTouchStatusMessage = reason,
                clickStatusMessage = reason
            )
            appendLogInternal(next, reason, isError = false)
        }
    }

    fun setPriceRule(minPriceWon: Int, enabled: Boolean) {
        val safeMin = minPriceWon.coerceIn(0, 1_000_000)
        _uiState.update { current ->
            val msg = if (enabled) {
                "알림·자동터치 단가 기준 변경: ${PriceParser.formatWon(safeMin)} 이상"
            } else {
                "단가 기준 꺼짐 (유형·검색어 일치 시 실행)"
            }
            val next = current.copy(
                minPriceWon = safeMin,
                priceFilterEnabled = enabled
            )
            appendLogInternal(next, msg, isError = false)
        }
    }

    fun setQuickTypeEnabled(quickType: QuickType, enabled: Boolean) {
        _uiState.update { current ->
            val updated = current.enabledQuickTypes.toMutableSet()
            if (enabled) updated.add(quickType) else updated.remove(quickType)
            val next = current.copy(enabledQuickTypes = updated)
            val actionLabel = if (enabled) "감지 켜짐" else "감지 꺼짐"
            appendLogInternal(next, "퀵 유형 [${quickType.badgeText}] $actionLabel", isError = false)
        }
    }

    fun setCargoKeywordEnabled(keyword: String, enabled: Boolean) {
        _uiState.update { current ->
            val updated = current.enabledCargoKeywords.toMutableSet()
            if (enabled) updated.add(keyword) else updated.remove(keyword)
            val next = current.copy(enabledCargoKeywords = updated)
            val actionLabel = if (enabled) "감지 켜짐" else "감지 꺼짐"
            appendLogInternal(next, "물품 크기 [$keyword] $actionLabel", isError = false)
        }
    }

    fun setTargetAppRule(targetAllApps: Boolean, packages: Set<String>, summaryLabel: String) {
        _uiState.update { current ->
            val effectiveAll = targetAllApps || packages.isEmpty()
            val cleanPackages = if (effectiveAll) emptySet() else packages
            val cleanSummary = if (effectiveAll) "모든 앱 (화면 전체)" else summaryLabel
            val next = current.copy(
                targetAllApps = effectiveAll,
                targetAppPackages = cleanPackages,
                targetAppSummary = cleanSummary
            )
            appendLogInternal(next, "접근성 터치 적용 앱 변경: $cleanSummary", isError = false)
        }
    }

    fun setBlacklistRule(enabled: Boolean, keywords: Set<String>, exceptionPriceWon: Int) {
        val safePrice = exceptionPriceWon.coerceIn(0, 1_000_000)
        val cleanKeywords = keywords.map { it.trim() }.filter { it.isNotBlank() }.toSet()
        _uiState.update { current ->
            val summary = if (cleanKeywords.isEmpty()) "없음" else cleanKeywords.joinToString(", ")
            val msg = if (enabled) {
                "기피 단어·지역 2단계 필터: [$summary] 감지 시 기본 차단 (${PriceParser.formatWon(safePrice)} 이상 확인알람)"
            } else {
                "기피 단어·지역 필터 꺼짐"
            }
            val next = current.copy(
                blacklistEnabled = enabled,
                excludedKeywords = cleanKeywords,
                blacklistExceptionPriceWon = safePrice
            )
            appendLogInternal(next, msg, isError = false)
        }
    }

    fun setTtsEnabled(enabled: Boolean) {
        _uiState.update { current ->
            val msg = if (enabled) {
                "음성(TTS) 알림 켜짐 (오더 요약 한국어 음성 안내)"
            } else {
                "음성(TTS) 알림 꺼짐 (사이렌·차임벨만 출력)"
            }
            val next = current.copy(ttsEnabled = enabled)
            appendLogInternal(next, msg, isError = false)
        }
    }

    fun setAlarmCategoryEnabled(category: AlarmCategory, enabled: Boolean) {
        _uiState.update { current ->
            val (next, label) = when (category) {
                AlarmCategory.URGENT -> current.copy(urgentAlarmEnabled = enabled) to "긴급알람 (6,000원+ / 3조건)"
                AlarmCategory.CHECK -> current.copy(checkAlarmEnabled = enabled) to "확인알람 (검색어 기준)"
                AlarmCategory.SMALL_PRICE -> current.copy(smallPriceAlarmEnabled = enabled) to "소액 퀵 알람 (6,000원 미만 전체)"
            }
            val msg = if (enabled) "$label 켜짐" else "$label 꺼짐"
            appendLogInternal(next, msg, isError = false)
        }
    }

    fun setSmallPriceAlarmEnabled(enabled: Boolean) {
        setAlarmCategoryEnabled(AlarmCategory.SMALL_PRICE, enabled)
    }

    fun setAlarmCategorySoundEnabled(category: AlarmCategory, enabled: Boolean) {
        _uiState.update { current ->
            val (next, label) = when (category) {
                AlarmCategory.URGENT -> current.copy(urgentSoundEnabled = enabled) to "긴급알람 알림음"
                AlarmCategory.CHECK -> current.copy(checkSoundEnabled = enabled) to "확인알람 알림음"
                AlarmCategory.SMALL_PRICE -> current.copy(smallPriceSoundEnabled = enabled) to "소액 퀵 알람 알림음"
            }
            val msg = if (enabled) "$label 켜짐 (설정된 알림음 재생)" else "$label 꺼짐 (배너·진동만 표시, 무음)"
            appendLogInternal(next, msg, isError = false)
        }
    }

    fun setAlarmCategorySoundRule(category: AlarmCategory, soundUri: String?, soundTitle: String) {
        val cleanTitle = soundTitle.ifBlank { "시스템 알림 설정 따름" }
        _uiState.update { current ->
            val (next, label) = when (category) {
                AlarmCategory.URGENT -> current.copy(
                    urgentSoundUri = soundUri,
                    urgentSoundTitle = cleanTitle
                ) to "긴급알람"
                AlarmCategory.CHECK -> current.copy(
                    checkSoundUri = soundUri,
                    checkSoundTitle = cleanTitle
                ) to "확인알람"
                AlarmCategory.SMALL_PRICE -> current.copy(
                    smallPriceSoundUri = soundUri,
                    smallPriceSoundTitle = cleanTitle
                ) to "소액 퀵 알람"
            }
            appendLogInternal(next, "$label 알림음 변경: $cleanTitle", isError = false)
        }
    }

    fun setAlarmCategoryTargetAppRule(
        category: AlarmCategory,
        targetAllApps: Boolean,
        packages: Set<String>,
        summaryLabel: String
    ) {
        _uiState.update { current ->
            val effectiveAll = targetAllApps || packages.isEmpty()
            val cleanPackages = if (effectiveAll) emptySet() else packages
            val cleanSummary = if (effectiveAll) "모든 앱 (화면 전체)" else summaryLabel
            val (next, label) = when (category) {
                AlarmCategory.URGENT -> current.copy(
                    urgentTargetAllApps = effectiveAll,
                    urgentTargetAppPackages = cleanPackages,
                    urgentTargetAppSummary = cleanSummary
                ) to "긴급알람"
                AlarmCategory.CHECK -> current.copy(
                    checkTargetAllApps = effectiveAll,
                    checkTargetAppPackages = cleanPackages,
                    checkTargetAppSummary = cleanSummary
                ) to "확인알람"
                AlarmCategory.SMALL_PRICE -> current.copy(
                    smallPriceTargetAllApps = effectiveAll,
                    smallPriceTargetAppPackages = cleanPackages,
                    smallPriceTargetAppSummary = cleanSummary
                ) to "소액 퀵 알람"
            }
            appendLogInternal(next, "$label 적용 앱 변경: $cleanSummary", isError = false)
        }
    }

    fun setUrgentAlertStyle(style: UrgentAlertStyle) {
        _uiState.update { current ->
            val next = current.copy(urgentAlertStyle = style)
            appendLogInternal(next, "긴급 경보 스타일 변경: ${style.labelKo}", isError = false)
        }
    }

    fun setUrgentIntroEnabled(enabled: Boolean) {
        _uiState.update { current ->
            val next = current.copy(urgentIntroEnabled = enabled)
            val msg = if (enabled) "긴급 전체화면 인트로 연출 켜짐" else "긴급 전체화면 인트로 연출 꺼짐"
            appendLogInternal(next, msg, isError = false)
        }
    }

    fun setUrgentScreenBandEnabled(enabled: Boolean) {
        _uiState.update { current ->
            val next = current.copy(urgentScreenBandEnabled = enabled)
            val msg = if (enabled) "화면 전체 적색 경보 띠 켜짐" else "화면 전체 적색 경보 띠 꺼짐"
            appendLogInternal(next, msg, isError = false)
        }
    }

    fun setUrgentBandGlow(glow: Float) {
        val clamped = glow.coerceIn(0.2f, 1.0f)
        _uiState.update { current ->
            current.copy(urgentBandGlow = clamped)
        }
    }

    fun setUrgentDisplaySeconds(seconds: Int) {
        val valid = seconds.coerceIn(5, 180)
        _uiState.update { current ->
            val next = current.copy(urgentDisplaySeconds = valid)
            val label = if (valid >= 60 && valid % 60 == 0) "${valid / 60}분(${valid}초)" else "${valid}초"
            appendLogInternal(next, "긴급 경보 표시 시간 변경: $label (배너 터치 시 즉시 종료 · 다중 오더 수락 유지 시 3분)", isError = false)
        }
    }

    fun setUrgentCalmMode(enabled: Boolean) {
        _uiState.update { current ->
            val next = current.copy(urgentCalmMode = enabled)
            val msg = if (enabled) "긴급 경보 움직임 줄이기(안정 모드) 켜짐" else "긴급 경보 움직임 줄이기 꺼짐"
            appendLogInternal(next, msg, isError = false)
        }
    }

    fun setUrgentAutoCaptureLearningEnabled(enabled: Boolean) {
        _uiState.update { current ->
            val next = current.copy(urgentAutoCaptureLearningEnabled = enabled)
            val msg = if (enabled) {
                "긴급 오더 1장 자동 캡처 및 온디바이스 딥러닝 켜짐"
            } else {
                "긴급 오더 자동 캡처 및 온디바이스 딥러닝 꺼짐"
            }
            appendLogInternal(next, msg, isError = false)
        }
    }

    fun setOpticalBarEnabled(enabled: Boolean) {
        _uiState.update { current ->
            val next = current.copy(opticalBarEnabled = enabled)
            appendLogInternal(next, if (enabled) "8모듈 광학 LED 바 표시 켜짐 (M1~M8 균일 휘도)" else "8모듈 광학 LED 바 꺼짐", isError = false)
        }
    }

    fun setOpticalPreset(preset: String) {
        _uiState.update { current ->
            val next = current.copy(opticalPreset = preset)
            val label = when (preset) {
                "localizer" -> "로컬라이저"
                "searchlight" -> "단색 탐조등"
                "four_hazard" -> "4색 빗금"
                else -> "경찰 적·청"
            }
            appendLogInternal(next, "8모듈 광학 바 패턴 변경: $label", isError = false)
        }
    }

    fun setOpticalLensStyle(style: String) {
        _uiState.update { current ->
            current.copy(opticalLensStyle = style)
        }
    }

    fun setOpticalHazardStripe(enabled: Boolean) {
        _uiState.update { current ->
            val next = current.copy(opticalHazardStripe = enabled)
            appendLogInternal(next, if (enabled) "광학 바 황색 셀 자동 빗금 경고무늬 켜짐" else "광학 바 빗금 경고무늬 꺼짐", isError = false)
        }
    }

    fun setOpticalBrightnessPct(pct: Int) {
        val clamped = pct.coerceIn(80, 200)
        _uiState.update { current ->
            current.copy(opticalBrightnessPct = clamped)
        }
    }

    fun updateDeepLearningStats(
        capturedCount: Int,
        trainedSteps: Int,
        accuracyPct: Int,
        lastBoostPoints: Int,
        lastCapturePath: String?,
        logMessage: String? = null
    ) {
        _uiState.update { current ->
            val next = current.copy(
                dlCapturedCount = capturedCount,
                dlTrainedSteps = trainedSteps,
                dlAccuracyPct = accuracyPct,
                dlLastBoostPoints = lastBoostPoints,
                dlLastCapturePath = lastCapturePath
            )
            if (logMessage != null) appendLogInternal(next, logMessage, isError = false) else next
        }
    }

    fun restoreFilterSelection(
        quickTypes: Set<QuickType>,
        cargoKeywords: Set<String>,
        minPriceWon: Int,
        priceFilterEnabled: Boolean,
        alarmEnabled: Boolean = true,
        ocrAlarmEnabled: Boolean = true,
        autoTouchEnabled: Boolean,
        targetAllApps: Boolean = true,
        targetAppPackages: Set<String> = emptySet(),
        targetAppSummary: String = "모든 앱 (화면 전체)",
        blacklistEnabled: Boolean = true,
        excludedKeywords: Set<String> = setOf("생수", "케이크"),
        blacklistExceptionPriceWon: Int = 25000,
        ttsEnabled: Boolean = true,
        smallPriceAlarmEnabled: Boolean = true,
        urgentAlarmEnabled: Boolean = true,
        checkAlarmEnabled: Boolean = true,
        urgentSoundEnabled: Boolean = true,
        checkSoundEnabled: Boolean = true,
        smallPriceSoundEnabled: Boolean = true,
        urgentTargetAllApps: Boolean = true,
        urgentTargetAppPackages: Set<String> = emptySet(),
        urgentTargetAppSummary: String = "모든 앱 (화면 전체)",
        checkTargetAllApps: Boolean = true,
        checkTargetAppPackages: Set<String> = emptySet(),
        checkTargetAppSummary: String = "모든 앱 (화면 전체)",
        smallPriceTargetAllApps: Boolean = true,
        smallPriceTargetAppPackages: Set<String> = emptySet(),
        smallPriceTargetAppSummary: String = "모든 앱 (화면 전체)",
        urgentSoundUri: String? = null,
        urgentSoundTitle: String = "시스템 알림 설정 따름",
        checkSoundUri: String? = null,
        checkSoundTitle: String = "시스템 알림 설정 따름",
        smallPriceSoundUri: String? = null,
        smallPriceSoundTitle: String = "시스템 알림 설정 따름",
        urgentAlertStyle: UrgentAlertStyle = UrgentAlertStyle.PREMIUM_HUD,
        urgentIntroEnabled: Boolean = true,
        urgentScreenBandEnabled: Boolean = true,
        urgentBandGlow: Float = 1.0f,
        urgentDisplaySeconds: Int = 60,
        urgentCalmMode: Boolean = false,
        urgentAutoCaptureLearningEnabled: Boolean = true,
        autoTouchBannerMinimized: Boolean = true,
        autoTouchBannerMode: AutoTouchBannerMode = if (autoTouchBannerMinimized) AutoTouchBannerMode.STATUS_BAR else AutoTouchBannerMode.EXPANDED,
        urgentFloodGuardEnabled: Boolean = true,
        urgentFloodCooldownMs: Long = 2_500L,
        urgentFloodMaxInWindow: Int = 2,
        opticalBarEnabled: Boolean = true,
        opticalPreset: String = "police_rb",
        opticalLensStyle: String = "triangle",
        opticalHazardStripe: Boolean = false,
        opticalBrightnessPct: Int = 130
    ) {
        val safeCooldown = urgentFloodCooldownMs.coerceIn(500L, 15_000L)
        val safeMax = urgentFloodMaxInWindow.coerceIn(1, 10)
        com.quickcall.manager.alert.AlertFilterGate.configureUrgentFloodLimit(
            urgentFloodGuardEnabled,
            safeCooldown,
            safeMax
        )
        _uiState.update { current ->
            val effectiveAll = targetAllApps || targetAppPackages.isEmpty()
            val effUrgentAll = urgentTargetAllApps || urgentTargetAppPackages.isEmpty()
            val effCheckAll = checkTargetAllApps || checkTargetAppPackages.isEmpty()
            val effSmallAll = smallPriceTargetAllApps || smallPriceTargetAppPackages.isEmpty()
            current.copy(
                enabledQuickTypes = quickTypes,
                enabledCargoKeywords = cargoKeywords,
                minPriceWon = minPriceWon.coerceIn(0, 1_000_000),
                priceFilterEnabled = priceFilterEnabled,
                alarmEnabled = alarmEnabled,
                ocrAlarmEnabled = ocrAlarmEnabled,
                autoTouchEnabled = autoTouchEnabled,
                autoTouchBannerMode = autoTouchBannerMode,
                autoTouchBannerMinimized = autoTouchBannerMode != AutoTouchBannerMode.EXPANDED,
                urgentFloodGuardEnabled = urgentFloodGuardEnabled,
                urgentFloodCooldownMs = safeCooldown,
                urgentFloodMaxInWindow = safeMax,
                targetAllApps = effectiveAll,
                targetAppPackages = if (effectiveAll) emptySet() else targetAppPackages,
                targetAppSummary = if (effectiveAll) "모든 앱 (화면 전체)" else targetAppSummary,
                blacklistEnabled = blacklistEnabled,
                excludedKeywords = excludedKeywords,
                blacklistExceptionPriceWon = blacklistExceptionPriceWon.coerceIn(0, 1_000_000),
                ttsEnabled = ttsEnabled,
                urgentAlarmEnabled = urgentAlarmEnabled,
                checkAlarmEnabled = checkAlarmEnabled,
                smallPriceAlarmEnabled = smallPriceAlarmEnabled,
                urgentSoundEnabled = urgentSoundEnabled,
                checkSoundEnabled = checkSoundEnabled,
                smallPriceSoundEnabled = smallPriceSoundEnabled,
                urgentTargetAllApps = effUrgentAll,
                urgentTargetAppPackages = if (effUrgentAll) emptySet() else urgentTargetAppPackages,
                urgentTargetAppSummary = if (effUrgentAll) "모든 앱 (화면 전체)" else urgentTargetAppSummary,
                checkTargetAllApps = effCheckAll,
                checkTargetAppPackages = if (effCheckAll) emptySet() else checkTargetAppPackages,
                checkTargetAppSummary = if (effCheckAll) "모든 앱 (화면 전체)" else checkTargetAppSummary,
                smallPriceTargetAllApps = effSmallAll,
                smallPriceTargetAppPackages = if (effSmallAll) emptySet() else smallPriceTargetAppPackages,
                smallPriceTargetAppSummary = if (effSmallAll) "모든 앱 (화면 전체)" else smallPriceTargetAppSummary,
                urgentSoundUri = urgentSoundUri,
                urgentSoundTitle = urgentSoundTitle.ifBlank { "시스템 알림 설정 따름" },
                checkSoundUri = checkSoundUri,
                checkSoundTitle = checkSoundTitle.ifBlank { "시스템 알림 설정 따름" },
                smallPriceSoundUri = smallPriceSoundUri,
                smallPriceSoundTitle = smallPriceSoundTitle.ifBlank { "시스템 알림 설정 따름" },
                urgentAlertStyle = urgentAlertStyle,
                urgentIntroEnabled = urgentIntroEnabled,
                urgentScreenBandEnabled = urgentScreenBandEnabled,
                urgentBandGlow = urgentBandGlow.coerceIn(0.2f, 1.0f),
                urgentDisplaySeconds = urgentDisplaySeconds.coerceIn(5, 180),
                urgentCalmMode = urgentCalmMode,
                urgentAutoCaptureLearningEnabled = urgentAutoCaptureLearningEnabled,
                opticalBarEnabled = opticalBarEnabled,
                opticalPreset = opticalPreset.ifBlank { "police_rb" },
                opticalLensStyle = opticalLensStyle.ifBlank { "triangle" },
                opticalHazardStripe = opticalHazardStripe,
                opticalBrightnessPct = opticalBrightnessPct.coerceIn(80, 200),
                autoTouchStatusMessage = if (autoTouchEnabled) {
                    AUTO_TOUCH_WAITING_MSG
                } else {
                    "자동 터치 꺼짐 (알림 + 수동 확인 클릭 모드)"
                }
            )
        }
    }

    fun updateDisplayGeometry(geometry: DisplayGeometry) {
        _uiState.update { current ->
            val resolutionChanged = current.displayGeometry.widthPx != geometry.widthPx ||
                current.displayGeometry.heightPx != geometry.heightPx ||
                current.displayGeometry.foldMode != geometry.foldMode
            val invalidatedDetection = if (resolutionChanged) null else current.lastDetection
            val next = current.copy(
                displayGeometry = geometry,
                lastDetection = invalidatedDetection,
                clickStatusMessage = if (resolutionChanged && current.lastDetection != null) {
                    "화면 크기·폴드 상태 변경으로 버튼 좌표를 재계산합니다."
                } else {
                    current.clickStatusMessage
                }
            )
            if (resolutionChanged && geometry.widthPx > 0) {
                appendLogInternal(next, "화면 변경 감지: ${geometry.summaryKorean()}", isError = false)
            } else {
                next
            }
        }
    }

    fun updateDetection(event: DetectionEvent?, logMessage: String? = null) {
        _uiState.update { current ->
            val next = current.copy(lastDetection = event)
            if (logMessage != null) appendLogInternal(next, logMessage, isError = false) else next
        }
    }

    fun markClickConsumed(tokenId: Long, statusMessage: String, isError: Boolean = false) {
        _uiState.update { current ->
            val updatedDetection = current.lastDetection?.let {
                if (it.tokenId == tokenId) it.copy(clickConsumed = true) else it
            }
            val next = current.copy(
                lastDetection = updatedDetection,
                clickStatusMessage = statusMessage,
                lastErrorMessage = if (isError) statusMessage else null
            )
            appendLogInternal(next, statusMessage, isError = isError)
        }
    }

    fun setAccessibilityConnected(connected: Boolean) {
        _uiState.update { it.copy(accessibilityConnected = connected) }
    }

    fun addLog(message: String, isError: Boolean = false) {
        _uiState.update { current ->
            val next = if (isError) current.copy(lastErrorMessage = message) else current
            appendLogInternal(next, message, isError = isError)
        }
    }

    fun clearLogs() {
        _uiState.update { it.copy(logs = emptyList(), lastErrorMessage = null) }
    }

    private fun appendLogInternal(
        state: QuickCallUiState,
        message: String,
        isError: Boolean
    ): QuickCallUiState {
        val entry = DetectionLogEntry(
            timestampText = timeFormat.format(Date()),
            message = message,
            isError = isError
        )
        val updatedLogs = (listOf(entry) + state.logs).take(60)
        return state.copy(logs = updatedLogs)
    }
}
