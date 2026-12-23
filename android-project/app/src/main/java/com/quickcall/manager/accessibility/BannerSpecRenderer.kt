package com.quickcall.manager.accessibility

import android.animation.Animator
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.quickcall.manager.alert.AlertFilterGate
import com.quickcall.manager.model.AutoTouchBannerMode
import com.quickcall.manager.model.UrgentAlertStyle
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tanh

/**
 * 퀵콜 매니저 사이버펑크 밀리터리 HUD & 프리미엄 적색경보 배너 렌더러 (v1.7.0)
 *
 * - 긴급알람 2종 스타일 완벽 지원:
 *   1) PREMIUM_HUD (퀵긴급 프리미엄 경보):
 *      회전 사이렌 엠블럼 + 네 모서리 적/백 교차 섬광 + 회전 코닉 네온 테두리 + 대각 광선 스윕 +
 *      하단 해저드 띠 + 상단 카운트다운 바 + 굴러 올라가는 단가 + 순차 점등 5-bar 신뢰도 +
 *      마지막 2초 진정(Settle) 단계 + 전체화면 인트로 + 화면 전체 경보 띠
 *   2) RED_ALERT_CARD (퀵긴급 적색경보 속보 카드):
 *      22dp 8각 챔퍼 + 회전 적/황/백 코닉 프레임 + 상단 해저드 띠 + 3구 사선 경광 램프 +
 *      대형 레이더 사이렌 + 카운트업 단가 + 호박색 사선 칩 + 세그먼트 시안 신뢰도 바 +
 *      흐르는 속보 자막(Marquee) + 확인하고 닫기 버튼
 * - 확인알람(CONFIRM)은 원형 시안 체크(✓) 엠블럼 적용, 소액(MICRO)/불확실(UNVERIFIED)은 기존 HUD 규격 유지
 * - Reduced Motion / 움직임 줄이기(calmMode) 시 모든 점멸·회전·인트로 비활성화
 */
object BannerSpecRenderer {

    enum class BannerKind(
        val tagText: String,
        val neonColor: Int,
        val subColor: Int,
        val tintAlpha: Int,
        val blinkDot: Boolean
    ) {
        URGENT("URGENT · 긴급", 0xFFFF3B4E.toInt(), 0xFFFF9AA3.toInt(), 58, true),
        CONFIRM("CONFIRM · 확인", 0xFF22D3EE.toInt(), 0xFF7DE8FA.toInt(), 42, false),
        MICRO("MICRO · 소액", 0xFF34F5C5.toInt(), 0xFF8FFAE0.toInt(), 40, false),
        UNVERIFIED("UNVERIFIED · 불확실", 0xFFFBBF24.toInt(), 0xFFFCD571.toInt(), 38, false)
    }

    data class SpecBannerData(
        val id: String,
        val orderId: String,
        val kind: BannerKind,
        val priceWon: Int?,
        val typeCargoLine: String,
        val metaPrefix: String,
        val metaText: String,
        val confidenceScore: Int,
        val confidenceGrade: AlertFilterGate.ConfidenceGrade,
        val vibrateOnly: Boolean = false,
        val silentOnly: Boolean = false,
        val prioritySoundSkipped: Boolean = false,
        val dlBoostPoints: Int = 0
    )

    data class UrgentVisualConfig(
        val style: UrgentAlertStyle = UrgentAlertStyle.PREMIUM_HUD,
        val introEnabled: Boolean = true,
        val screenBandEnabled: Boolean = true,
        val bandGlow: Float = 1.0f,
        val displaySeconds: Int = 60,
        val calmMode: Boolean = false,
        val opticalBarEnabled: Boolean = true,
        val opticalPreset: String = "police_rb",
        val opticalPattern: String = "police_rb",
        val opticalFrameMode: String = "frame_plus",
        val opticalFrameColor: String = "red",
        val opticalLensEnabled: Boolean = true,
        val opticalLensStyle: String = "triangle",
        val opticalLensStrobe: String = "sync",
        val opticalLensColor: String = "auto",
        val opticalCellFillMode: String = "pattern",
        val opticalDotMatrix: String = "full",
        val opticalStrobeSpeed: String = "urgent",
        val opticalHazardStripe: Boolean = false,
        val opticalBrightnessPct: Int = 130,
        val opticalGlowPct: Int = 140,
        val opticalSaturationPct: Int = 150,
        val opticalModuleMask: Int = 0b11111111,
        val soundTitle: String = "시스템 알림 설정 따름",
        val cooldownSeconds: Int = 180
    )

    object OpticalCatalog {
        val PATTERNS: List<Pair<String, String>> = listOf(
            "steady_all" to "전체 상시",
            "alt_4color" to "교차 4색",
            "lr_split" to "좌우 교대",
            "police_rb" to "경찰 경광등",
            "police_chase" to "경찰 추격",
            "lr_full" to "좌우 전체교차",
            "seq_run" to "순차 러닝",
            "localizer" to "로컬라이저",
            "laser_scan" to "레이저 스캔",
            "bounce" to "왕복 바운스",
            "double_split" to "더블 스플릿",
            "edge_in" to "양끝 수렴",
            "center_blast" to "중앙 폭발",
            "tactical_3" to "전술 3연사",
            "odd_even" to "짝홀 파도",
            "quad_slam" to "4단 슬램",
            "all_flash" to "전체 점멸",
            "solid_hold" to "정지 점등"
        )
        val FRAME_MODES: List<Pair<String, String>> = listOf(
            "frame_off" to "프레임 끔",
            "frame_plus" to "프레임+내부 동시",
            "frame_only" to "프레임만(내부암전)",
            "frame_white_cells" to "프레임+백색 4×3"
        )
        val FRAME_COLORS: List<Pair<String, String>> = listOf(
            "auto" to "모듈 색연동",
            "red" to "레이저 레드",
            "amber" to "고휘도 앰버",
            "cyan" to "레이저 시안",
            "blue" to "경찰 블루",
            "emerald" to "에메랄드",
            "purple" to "네온 퍼플",
            "white" to "제논 화이트",
            "rb_split" to "적·청 분할"
        )
        val LENS_STYLES: List<Pair<String, String>> = listOf(
            "triangle" to "삼각 경고",
            "beacon" to "경광등 비콘",
            "linear" to "리니어 경광",
            "chevron" to "대피 화살표",
            "octagon" to "긴급 정지각",
            "diamond" to "재난 마름모",
            "biohazard" to "생체 위험",
            "double_strobe" to "더블 스트로브",
            "siren" to "경보 사이렌",
            "radiation" to "방사능 경고",
            "bell" to "심각 경보종",
            "protocol" to "최후 프로토콜",
            "lockdown" to "격리 봉쇄",
            "dispatch" to "긴급 출동",
            "voltage" to "고압 위험",
            "shield" to "방호 안전"
        )
        val LENS_STROBES: List<Pair<String, String>> = listOf(
            "sync" to "모듈 연동",
            "indep" to "독립 섬광",
            "breath" to "호흡 펄스",
            "alt" to "교차 점멸",
            "solid" to "상시 고정"
        )
        val LENS_COLORS: List<Pair<String, String>> = listOf(
            "auto" to "자동",
            "white" to "화이트",
            "red" to "적색",
            "amber" to "황색",
            "cyan" to "시안",
            "green" to "그린",
            "purple" to "보라",
            "cycle" to "자동순환"
        )
        val CELL_FILLS: List<Pair<String, String>> = listOf(
            "pattern" to "패턴 색연동",
            "border_only" to "테두리 발광",
            "dot_sync" to "알갱이 색연동",
            "cycle" to "자동 색전환",
            "off" to "채움 끔"
        )
        val DOT_MODES: List<Pair<String, String>> = listOf(
            "off" to "끔",
            "subtle" to "은은한 도트",
            "full" to "최대 상시발광",
            "strobe" to "레이저 섬광",
            "pulse" to "파동 펄스",
            "beat" to "박자 알갱이"
        )
        val SPEEDS: List<Pair<String, String>> = listOf(
            "slow" to "느림",
            "normal" to "표준",
            "urgent" to "긴급",
            "hyper" to "초긴급"
        )
        fun labelOf(list: List<Pair<String, String>>, key: String): String =
            list.firstOrNull { it.first == key }?.second ?: key
    }

    private data class ResponsiveMetrics(
        val widthDp: Float,
        val isNarrow: Boolean,
        val isWide: Boolean,
        val emblemDp: Int,
        val confirmEmblemDp: Int,
        val radarDp: Int,
        val padHDp: Int,
        val padVDp: Int,
        val tagSp: Float,
        val priceUrgentSp: Float,
        val priceRedCardSp: Float,
        val priceStdSp: Float,
        val wonUnitSp: Float,
        val typeSp: Float,
        val metaSp: Float,
        val scoreSp: Float,
        val gradeSp: Float,
        val meterBarW: Float,
        val meterBaseH: Float,
        val meterStepH: Float
    )

    private fun computeResponsiveMetrics(context: Context, priceWon: Int?): ResponsiveMetrics {
        val dm = context.resources.displayMetrics
        val widthDp = if (dm.density > 0f) dm.widthPixels / dm.density else 390f
        val isNarrow = widthDp < 385f
        val isWide = widthDp >= 580f
        val digitCount = (priceWon ?: 0).coerceAtLeast(0).toString().length
        val digitScale = when {
            digitCount >= 7 -> 0.82f
            digitCount == 6 -> 0.91f
            else -> 1.0f
        }
        return when {
            isNarrow -> ResponsiveMetrics(
                widthDp = widthDp,
                isNarrow = true,
                isWide = false,
                emblemDp = 34,
                confirmEmblemDp = 30,
                radarDp = 64,
                padHDp = 8,
                padVDp = 7,
                tagSp = 9.5f,
                priceUrgentSp = (21.5f * digitScale).coerceAtLeast(16.5f),
                priceRedCardSp = (26f * digitScale).coerceAtLeast(20f),
                priceStdSp = (18.5f * digitScale).coerceAtLeast(15f),
                wonUnitSp = 11.5f,
                typeSp = 12f,
                metaSp = 10.5f,
                scoreSp = 12f,
                gradeSp = 9.5f,
                meterBarW = 3.5f,
                meterBaseH = 5f,
                meterStepH = 2.8f
            )
            isWide -> ResponsiveMetrics(
                widthDp = widthDp,
                isNarrow = false,
                isWide = true,
                emblemDp = 48,
                confirmEmblemDp = 42,
                radarDp = 96,
                padHDp = 14,
                padVDp = 11,
                tagSp = 11.5f,
                priceUrgentSp = (27.5f * digitScale).coerceAtLeast(21f),
                priceRedCardSp = (38f * digitScale).coerceAtLeast(28f),
                priceStdSp = (23f * digitScale).coerceAtLeast(18f),
                wonUnitSp = 14.5f,
                typeSp = 15f,
                metaSp = 12.5f,
                scoreSp = 15.5f,
                gradeSp = 11f,
                meterBarW = 5f,
                meterBaseH = 7f,
                meterStepH = 4f
            )
            else -> ResponsiveMetrics(
                widthDp = widthDp,
                isNarrow = false,
                isWide = false,
                emblemDp = 40,
                confirmEmblemDp = 36,
                radarDp = 80,
                padHDp = 10,
                padVDp = 9,
                tagSp = 10.5f,
                priceUrgentSp = (24f * digitScale).coerceAtLeast(18.5f),
                priceRedCardSp = (32f * digitScale).coerceAtLeast(24f),
                priceStdSp = (20.5f * digitScale).coerceAtLeast(16.5f),
                wonUnitSp = 13f,
                typeSp = 13.5f,
                metaSp = 11.5f,
                scoreSp = 13.5f,
                gradeSp = 10f,
                meterBarW = 4.2f,
                meterBaseH = 6f,
                meterStepH = 3.3f
            )
        }
    }

    class BannerViewHandle(
        val view: View,
        private val onSettle: () -> Unit = {},
        private val onCleanup: () -> Unit = {}
    ) {
        fun enterSettlePhase() = onSettle()
        fun cleanup() = onCleanup()
    }

    class EdgeBandHandle(
        val view: View,
        private val onFadeOut: () -> Unit,
        private val onCleanup: () -> Unit
    ) {
        fun fadeOutForSettle() = onFadeOut()
        fun cleanup() = onCleanup()
    }

    private const val COLOR_BG_DEEP = 0xFF05080D.toInt()
    private const val COLOR_BG_RADIAL = 0xFF0E1A2B.toInt()
    private const val COLOR_BG_URGENT_RADIAL = 0xFF2A0710.toInt()
    private const val COLOR_HUD_BLACK = 0xFF000000.toInt()
    private const val COLOR_TEXT_WHITE = 0xFFFFFFFF.toInt()
    private const val COLOR_TEXT_TYPE = 0xFFDCEBFA.toInt()
    private const val COLOR_TEXT_URGENT_TYPE = 0xFFFFD7DB.toInt()
    private const val COLOR_TEXT_META = 0xFF9FB3C8.toInt()
    private const val COLOR_BAR_UNLIT = 0xFF26323F.toInt()
    private const val COLOR_AMBER = 0xFFFFC22E.toInt()
    private const val COLOR_RED_ALERT = 0xFFFF2D46.toInt()

    private var cachedGridTile: Bitmap? = null
    private var cachedGridDensity: Float = -1f

    fun litBarsForScore(score: Int): Int {
        val clamped = score.coerceIn(0, 100)
        return (clamped / 20.0).roundToInt().coerceIn(0, 5)
    }

    fun isReducedMotionEnabled(context: Context): Boolean {
        return try {
            val scale = Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1.0f
            )
            scale == 0f
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Galaxy Z Fold5 등에서 사용자가 시스템 글꼴 크기를 크게 설정하더라도
     * 고정 밀도 HUD 배너/인트로 레이아웃이 깨지거나 겹치지 않도록 fontScale을 안전하게 보정한다.
     */
    private fun TextView.setHudSp(sp: Float) {
        val dm = context.resources.displayMetrics
        val fontScale = context.resources.configuration.fontScale.coerceIn(0.92f, 1.06f)
        setTextSize(TypedValue.COMPLEX_UNIT_PX, sp * dm.density * fontScale)
    }

    private fun pxFromDp(context: Context, dp: Float): Int =
        (dp * context.resources.displayMetrics.density).roundToInt()

    fun buildTopHudBar(
        context: Context,
        statusChipText: String,
        isActive: Boolean,
        isUrgentOn: Boolean = false,
        minimized: Boolean = true,
        bannerMode: AutoTouchBannerMode = if (minimized) AutoTouchBannerMode.MICRO_PILL else AutoTouchBannerMode.EXPANDED,
        floodBlockedCount: Int = 0,
        onToggleMinimize: (() -> Unit)? = null,
        onMoveToNotification: (() -> Unit)? = null
    ): LinearLayout {
        val d = context.resources.displayMetrics.density
        val chipColor = when {
            isUrgentOn -> BannerKind.URGENT.neonColor
            isActive -> BannerKind.MICRO.neonColor
            else -> BannerKind.CONFIRM.neonColor
        }
        val chipSubColor = when {
            isUrgentOn -> BannerKind.URGENT.subColor
            isActive -> BannerKind.MICRO.subColor
            else -> BannerKind.CONFIRM.subColor
        }

        if (bannerMode != AutoTouchBannerMode.EXPANDED) {
            // 초소형 미니 점 캡슐 (우측 상단 정렬로 화면 가림 최소화)
            return LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )

                val pillBox = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding((7 * d).roundToInt(), (2 * d).roundToInt(), (6 * d).roundToInt(), (2 * d).roundToInt())
                    background = ChamferCardDrawable(
                        density = d,
                        chamferDp = 7f,
                        neonColor = chipColor,
                        subColor = chipSubColor,
                        tintAlpha = 46,
                        gridShader = null
                    )
                    isClickable = onToggleMinimize != null
                    if (onToggleMinimize != null) {
                        setOnClickListener { onToggleMinimize() }
                    }

                    val dotView = TextView(context).apply {
                        text = "●"
                        setHudSp(8.5f)
                        setTextColor(chipColor)
                        setPadding(0, 0, (4 * d).roundToInt(), 0)
                        maxLines = 1
                        includeFontPadding = false
                    }
                    addView(dotView)

                    val ultraShortLabel = TextView(context).apply {
                        text = statusChipText
                        typeface = Typeface.MONOSPACE
                        setHudSp(8.8f)
                        letterSpacing = 0.02f
                        setTextColor(if (isUrgentOn) BannerKind.URGENT.subColor else COLOR_TEXT_WHITE)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        includeFontPadding = false
                    }
                    addView(ultraShortLabel)

                    if (floodBlockedCount > 0) {
                        val floodBadge = TextView(context).apply {
                            text = "폭주$floodBlockedCount"
                            typeface = Typeface.MONOSPACE
                            setHudSp(7.8f)
                            setTextColor(Color.parseColor("#FCD34D"))
                            setPadding((5 * d).roundToInt(), 0, 0, 0)
                            maxLines = 1
                            includeFontPadding = false
                        }
                        addView(floodBadge)
                    }

                    if (onMoveToNotification != null) {
                        val notifBtn = TextView(context).apply {
                            text = "알림창"
                            typeface = Typeface.DEFAULT_BOLD
                            setHudSp(8.0f)
                            setTextColor(Color.parseColor("#7DE8FA"))
                            setPadding((6 * d).roundToInt(), (1 * d).roundToInt(), (4 * d).roundToInt(), (1 * d).roundToInt())
                            isClickable = true
                            setOnClickListener { onMoveToNotification() }
                            maxLines = 1
                            includeFontPadding = false
                        }
                        addView(notifBtn)
                    }

                    val expandChevron = TextView(context).apply {
                        text = "▾"
                        typeface = Typeface.MONOSPACE
                        setHudSp(8.8f)
                        setTextColor(COLOR_TEXT_TYPE)
                        setPadding((2 * d).roundToInt(), 0, 0, 0)
                        maxLines = 1
                        includeFontPadding = false
                    }
                    addView(expandChevron)
                }
                addView(
                    pillBox,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                )
            }
        }

        val padH = (10 * d).roundToInt()
        val padV = (4 * d).roundToInt()

        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(COLOR_HUD_BLACK)
            setPadding(padH, padV, padH, padV)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )

            val leftTitle = TextView(context).apply {
                text = if (floodBlockedCount > 0) {
                    "QUICKCALL // 최우선 · 폭주차단 $floodBlockedCount"
                } else {
                    "QUICKCALL // 터치 최우선"
                }
                typeface = Typeface.MONOSPACE
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                letterSpacing = 0.06f
                setTextColor(COLOR_TEXT_TYPE)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            addView(leftTitle)

            val rightChip = TextView(context).apply {
                text = "● $statusChipText"
                typeface = Typeface.MONOSPACE
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
                letterSpacing = 0.03f
                setTextColor(if (isUrgentOn) BannerKind.URGENT.subColor else chipColor)
                setPadding((7 * d).roundToInt(), (2 * d).roundToInt(), (7 * d).roundToInt(), (2 * d).roundToInt())
                background = ChamferCardDrawable(
                    density = d,
                    chamferDp = 4f,
                    neonColor = chipColor,
                    subColor = chipSubColor,
                    tintAlpha = 28,
                    gridShader = null
                )
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            addView(rightChip)

            if (onMoveToNotification != null) {
                val notifMoveBtn = TextView(context).apply {
                    text = "알림창"
                    typeface = Typeface.DEFAULT_BOLD
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.8f)
                    setTextColor(Color.parseColor("#7DE8FA"))
                    setPadding((7 * d).roundToInt(), (2 * d).roundToInt(), (4 * d).roundToInt(), (2 * d).roundToInt())
                    isClickable = true
                    setOnClickListener { onMoveToNotification() }
                }
                addView(notifMoveBtn)
            }

            if (onToggleMinimize != null) {
                val minimizeBtn = TextView(context).apply {
                    text = "초소형 ▴"
                    typeface = Typeface.MONOSPACE
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.8f)
                    setTextColor(COLOR_TEXT_TYPE)
                    setPadding((6 * d).roundToInt(), (2 * d).roundToInt(), (2 * d).roundToInt(), (2 * d).roundToInt())
                    isClickable = true
                    setOnClickListener { onToggleMinimize() }
                }
                addView(minimizeBtn)
            }
        }
    }

    /**
     * 하위 호환용 단일 View 반환 진입점
     */
    fun buildBannerView(
        context: Context,
        data: SpecBannerData,
        onTapDismiss: (() -> Unit)? = null
    ): View {
        return buildBannerHandle(context, data, UrgentVisualConfig(), onTapDismiss).view
    }

    /**
     * 전체 배너 핸들 생성 (진정 단계/정리 메서드 포함)
     */
    fun buildBannerHandle(
        context: Context,
        data: SpecBannerData,
        urgentConfig: UrgentVisualConfig = UrgentVisualConfig(),
        onTapDismiss: (() -> Unit)? = null
    ): BannerViewHandle {
        val calm = urgentConfig.calmMode || isReducedMotionEnabled(context)
        // 단가 미확인 + 낮은 신뢰도(65% 미만) 오더가 적색 긴급 카드로 오표시되지 않도록 불확실(황색) 카드로 안전 표시
        val effectiveData = if (
            data.kind == BannerKind.URGENT &&
            (data.priceWon == null || data.priceWon <= 0) &&
            data.confidenceScore < 65
        ) {
            data.copy(kind = BannerKind.UNVERIFIED)
        } else {
            data
        }
        return when {
            effectiveData.kind == BannerKind.URGENT && urgentConfig.style == UrgentAlertStyle.RED_ALERT_CARD -> {
                buildRedAlertCardHandle(context, effectiveData, urgentConfig, calm, onTapDismiss)
            }
            effectiveData.kind == BannerKind.URGENT -> {
                buildPremiumHudUrgentHandle(context, effectiveData, urgentConfig, calm, onTapDismiss)
            }
            else -> {
                buildStandardHudBannerHandle(context, effectiveData, calm, onTapDismiss)
            }
        }
    }

    /**
     * 스타일 1: 퀵긴급 프리미엄 경보 (PREMIUM_HUD — 시뮬레이터 1:1 센터형 디자인)
     */
    private fun buildPremiumHudUrgentHandle(
        context: Context,
        data: SpecBannerData,
        config: UrgentVisualConfig,
        calm: Boolean,
        onTapDismiss: (() -> Unit)?
    ): BannerViewHandle {
        val d = context.resources.displayMetrics.density
        val m = computeResponsiveMetrics(context, data.priceWon)
        val gridShader = getOrCreateGridShader(d)
        val animators = mutableListOf<Animator>()
        val handler = Handler(Looper.getMainLooper())
        val startedAtMs = System.currentTimeMillis()
        val durationMs = (config.displaySeconds.coerceIn(5, 300) * 1000L)
        val rxTimeText = SimpleDateFormat("HH:mm:ss", Locale.KOREA).format(Date(startedAtMs))
        val shortOrderId = data.orderId.let { raw ->
            if (raw.startsWith("Q-")) raw
            else {
                val tail = raw.takeLast(4).uppercase(Locale.US).replace(Regex("[^A-Z0-9]"), "X")
                "Q-${tail.ifBlank { "0000" }}"
            }
        }

        // 외곽 래퍼 (4모서리 섬광이 클리핑되지 않도록 약간의 패딩)
        val wrapper = FrameLayout(context).apply {
            clipChildren = false
            clipToPadding = false
            val wrapPad = if (m.isNarrow) 4 else 6
            setPadding((wrapPad * d).roundToInt(), (wrapPad * d).roundToInt(), (wrapPad * d).roundToInt(), (wrapPad * d).roundToInt())
            if (onTapDismiss != null) {
                isClickable = true
                setOnClickListener { onTapDismiss() }
            }
        }

        // 애니메이션 배경 드로어블 (회전 코닉 테두리 + 대각 스윕 + 하단 해저드 띠)
        val urgentBg = PremiumUrgentCardDrawable(
            density = d,
            chamferDp = if (m.isNarrow) 12f else 14f,
            gridShader = gridShader,
            calm = calm
        )

        val innerBox = FrameLayout(context).apply {
            background = urgentBg
            elevation = 8f * d
        }

        // 상단 8모듈 광학 스포트라이트 하향 콘 발광 레이어
        val spotlightCone = if (config.opticalBarEnabled) {
            SpotlightConeView(context).apply {
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    (128 * d).roundToInt(),
                    Gravity.TOP
                )
            }
        } else null
        if (spotlightCone != null) {
            innerBox.addView(spotlightCone)
        }

        // 상단 카운트다운 프로그레스 바 (3dp)
        val progressBar = View(context).apply {
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0xFFFF2A3D.toInt(), Color.WHITE)
            )
            pivotX = 0f
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                (3f * d).roundToInt().coerceAtLeast(3),
                Gravity.TOP
            )
        }
        innerBox.addView(progressBar)

        // 메인 세로 콘텐츠 컬럼 (시뮬레이터 PremiumUrgentBannerCard 1:1 구조)
        val bodyCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                (m.padHDp * d).roundToInt(),
                ((if (m.isNarrow) 7 else 9) * d).roundToInt(),
                (m.padHDp * d).roundToInt(),
                ((if (m.isNarrow) 10 else 12) * d).roundToInt()
            )
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        }

        // 1) 최상단 8모듈 광학 LED 라이트 바 (Fold5에서도 또렷한 높이 + 블룸 여백 확보)
        val opticalBar = if (config.opticalBarEnabled) {
            val barH = ((if (m.isNarrow) 44 else if (m.isWide) 54 else 48) * d).roundToInt()
            OpticalLightbarView(context, config, calm).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    barH
                ).apply {
                    bottomMargin = ((if (m.isNarrow) 7 else 9) * d).roundToInt()
                }
            }
        } else null
        if (opticalBar != null) {
            bodyCol.addView(opticalBar)
        }

        // 2) 중앙 헤드라인 ("긴급 오더 · 즉시 확인") + 우측 경과 타이머 ("00:00") — 겹침 원천 차단 LinearLayout
        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((4 * d).roundToInt(), 0, (4 * d).roundToInt(), (2 * d).roundToInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val headerLeftSpacer = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                pxFromDp(context, 42f),
                1
            )
        }
        val headlineTv = TextView(context).apply {
            text = "긴급 오더 · 즉시 확인"
            typeface = Typeface.DEFAULT_BOLD
            setHudSp(if (m.isNarrow) 11.5f else 13f)
            letterSpacing = 0.03f
            setTextColor(0xFFFFE4E8.toInt())
            setShadowLayer(10f, 0f, 0f, 0xCCFF2A3D.toInt())
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            )
        }
        val timerTv = TextView(context).apply {
            text = "00:00"
            typeface = Typeface.MONOSPACE
            setHudSp(10f)
            setTextColor(0xFFCBD5E1.toInt())
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            maxLines = 1
            includeFontPadding = false
            minWidth = pxFromDp(context, 38f)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = pxFromDp(context, 4f)
            }
        }
        headerRow.addView(headerLeftSpacer)
        headerRow.addView(headlineTv)
        headerRow.addView(timerTv)
        bodyCol.addView(headerRow)

        // 3) 중앙 핵심 단가 (흰색 ↔ 적색 교차 점멸 + 오도미터 롤링) + 유형·물품 배지
        val coreCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, (4 * d).roundToInt(), 0, (5 * d).roundToInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val priceRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        }
        val targetPrice = data.priceWon ?: 0
        val centerPriceSp = when {
            m.isNarrow -> (m.priceUrgentSp + 6.5f).coerceAtLeast(24f)
            m.isWide -> (m.priceUrgentSp + 10.5f).coerceAtLeast(32f)
            else -> (m.priceUrgentSp + 9f).coerceAtLeast(28f)
        }
        val priceTv = TextView(context).apply {
            text = if (targetPrice > 0) String.format("%,d", targetPrice) else "단가 확인"
            typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
            setHudSp(if (targetPrice > 0) centerPriceSp else (centerPriceSp - 4f).coerceAtLeast(19f))
            setTextColor(if (targetPrice > 0) COLOR_TEXT_WHITE else 0xFFFFE59A.toInt())
            setShadowLayer(14f, 0f, 0f, if (targetPrice > 0) 0xFFFF2A3D.toInt() else 0xAAFFB020.toInt())
            maxLines = 1
            includeFontPadding = false
        }
        priceRow.addView(priceTv)

        if (targetPrice > 0) {
            val wonTv = TextView(context).apply {
                text = "원"
                typeface = Typeface.DEFAULT_BOLD
                setHudSp(if (m.isNarrow) 13f else 15f)
                setTextColor(COLOR_TEXT_WHITE)
                setShadowLayer(10f, 0f, 0f, 0xFFFF2A3D.toInt())
                setPadding((3 * d).roundToInt(), 0, 0, (4 * d).roundToInt())
                maxLines = 1
            }
            priceRow.addView(wonTv)
        }
        coreCol.addView(priceRow)

        val cargoBadgeTv = TextView(context).apply {
            text = data.typeCargoLine
            typeface = Typeface.DEFAULT_BOLD
            setHudSp(if (m.isNarrow) 11.2f else 12.5f)
            letterSpacing = 0.03f
            setTextColor(0xFFFFE8EB.toInt())
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(
                (11 * d).roundToInt(),
                (3.5f * d).roundToInt(),
                (11 * d).roundToInt(),
                (3.5f * d).roundToInt()
            )
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xF0060A12.toInt())
                cornerRadius = 6f * d
                setStroke((1f * d).roundToInt().coerceAtLeast(1), 0xB3FF2A3D.toInt())
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (6 * d).roundToInt()
            }
        }
        coreCol.addView(cargoBadgeTv)
        bodyCol.addView(coreCol)

        // 4) 실시간 파형 + Hz 주파수 + 경보음 이름 스트립 (가로 흔들림/오버플로우 차단)
        val waveBox = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(
                (7 * d).roundToInt(),
                (4 * d).roundToInt(),
                (7 * d).roundToInt(),
                (4 * d).roundToInt()
            )
            background = WaveformStripBgDrawable(density = d)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (3 * d).roundToInt()
            }
        }
        val waveCanvas = WaveformStripView(context, calm).apply {
            layoutParams = LinearLayout.LayoutParams(
                ((if (m.isNarrow) 62 else 88) * d).roundToInt(),
                (20 * d).roundToInt()
            ).apply {
                marginEnd = (6 * d).roundToInt()
            }
        }
        val hzValTv = TextView(context).apply {
            text = if (calm) "— Hz" else "1,480 Hz"
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setHudSp(10.2f)
            setTextColor(COLOR_TEXT_WHITE)
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            minWidth = pxFromDp(context, 56f)
            maxLines = 1
            includeFontPadding = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = (7 * d).roundToInt()
            }
        }
        val soundTitleTv = TextView(context).apply {
            text = config.soundTitle.ifBlank { "시스템 알림 설정 따름" }
            setHudSp(10.0f)
            setTextColor(0xFFD6E2F0.toInt())
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            )
        }
        waveBox.addView(waveCanvas)
        waveBox.addView(hzValTv)
        waveBox.addView(soundTitleTv)
        bodyCol.addView(waveBox)

        // 5) 수신 시각(RX) / 오더 ID / 중복 차단 Row (잘림 방지)
        val rxRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((3 * d).roundToInt(), (5 * d).roundToInt(), (3 * d).roundToInt(), 0)
        }
        val rxTv = TextView(context).apply {
            text = "RX $rxTimeText"
            typeface = Typeface.MONOSPACE
            setHudSp(9.2f)
            letterSpacing = 0.02f
            setTextColor(0xFFB4C5D8.toInt())
            maxLines = 1
            includeFontPadding = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = pxFromDp(context, 8f)
            }
        }
        val idCoolTv = TextView(context).apply {
            text = "ID $shortOrderId · 차단 ${config.cooldownSeconds}s"
            typeface = Typeface.MONOSPACE
            setHudSp(9.2f)
            letterSpacing = 0.02f
            setTextColor(0xFFB4C5D8.toInt())
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.END
            includeFontPadding = false
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            )
        }
        rxRow.addView(rxTv)
        rxRow.addView(idCoolTv)
        bodyCol.addView(rxRow)

        // 6) 하단 단가 출처 메타 + 우측 5-bar 신뢰도 미터 (여유 간격 확보)
        val bottomRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((3 * d).roundToInt(), (4 * d).roundToInt(), (3 * d).roundToInt(), 0)
        }
        val dlSuffix = if (data.dlBoostPoints != 0) {
            val sign = if (data.dlBoostPoints > 0) "+" else ""
            " · DL ${sign}${data.dlBoostPoints}p"
        } else {
            ""
        }
        val metaTv = TextView(context).apply {
            text = "${data.metaText}$dlSuffix · 탭하여 닫기"
            setHudSp(9.8f)
            setTextColor(0xFFD6E2F0.toInt())
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setLineSpacing(0f, 1.12f)
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            ).apply {
                marginEnd = pxFromDp(context, 8f)
            }
        }
        bottomRow.addView(metaTv)

        val meterPair = buildConfidenceMeter(
            context = context,
            score = data.confidenceScore,
            gradeLabel = data.confidenceGrade.labelKo,
            neonColor = 0xFFFF2A3D.toInt(),
            subColor = 0xFF9FB0C4.toInt(),
            animateSequential = !calm,
            metrics = m
        )
        bottomRow.addView(meterPair.first)
        animators.addAll(meterPair.second)
        bodyCol.addView(bottomRow)

        innerBox.addView(bodyCol)
        wrapper.addView(
            innerBox,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        )

        // 4모서리 적/백 교차 섬광 오버레이
        val cornerFlashView = CornerFlashOverlayView(context, calm).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        wrapper.addView(cornerFlashView)

        var settled = calm

        // 애니메이션 구동 (calm 아닐 때)
        if (!calm) {
            val driver = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 1100L
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                addUpdateListener { va ->
                    val f = va.animatedValue as Float
                    urgentBg.updatePhase(f)
                    cornerFlashView.updatePhase(f)
                    opticalBar?.updatePhase(f)
                    waveCanvas.updatePhase(f)
                    // 단가 흰색 <-> 적색 네온 고휘도 교차 섬광 (시뮬레이터 qac-price-pulse 동일)
                    if (!settled && targetPrice > 0) {
                        val pulseHot = f < 0.45f
                        priceTv.setTextColor(if (pulseHot) COLOR_TEXT_WHITE else 0xFFFF5E6E.toInt())
                    }
                    // 실시간 주파수 Hz 리드아웃 변동
                    val hzSample = (980 + (sin(f * Math.PI * 4.0) * 620.0)).roundToInt()
                    hzValTv.text = String.format("%,d Hz", hzSample)
                }
            }
            driver.start()
            animators.add(driver)

            // 굴러 올라가는 단가 카운트업 (오도미터 효과)
            if (targetPrice > 0) {
                val priceAnim = ValueAnimator.ofInt(0, targetPrice).apply {
                    duration = 750L
                    interpolator = DecelerateInterpolator(2.2f)
                    addUpdateListener { va ->
                        val v = va.animatedValue as Int
                        priceTv.text = String.format("%,d", v)
                    }
                }
                priceAnim.start()
                animators.add(priceAnim)
            }

            // 도킹 진입 연출
            wrapper.alpha = 0f
            wrapper.translationY = 24f * d
            wrapper.scaleX = 1.05f
            wrapper.scaleY = 1.05f
            wrapper.animate()
                .alpha(1f)
                .translationY(0f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(380L)
                .start()
        }

        // 실시간 경과 시간 + 상단 프로그레스 바 갱신
        val clockRunnable = object : Runnable {
            override fun run() {
                val elapsedMs = (System.currentTimeMillis() - startedAtMs).coerceAtLeast(0L)
                val sec = (elapsedMs / 1000L).toInt()
                timerTv.text = String.format("%02d:%02d", sec / 60, sec % 60)
                val remainFrac = (1f - (elapsedMs.toFloat() / durationMs.toFloat())).coerceIn(0f, 1f)
                progressBar.scaleX = remainFrac
                handler.postDelayed(this, 120L)
            }
        }
        handler.post(clockRunnable)

        return BannerViewHandle(
            view = wrapper,
            onSettle = {
                settled = true
                priceTv.setTextColor(COLOR_TEXT_WHITE)
                hzValTv.text = "— Hz"
                animators.forEach { it.cancel() }
                urgentBg.enterSettle()
                cornerFlashView.enterSettle()
                opticalBar?.enterSettle()
                waveCanvas.enterSettle()
            },
            onCleanup = {
                handler.removeCallbacks(clockRunnable)
                animators.forEach { it.cancel() }
            }
        )
    }

    /**
     * 스타일 2: 퀵긴급 적색경보 속보 카드 (RED_ALERT_CARD)
     */
    private fun buildRedAlertCardHandle(
        context: Context,
        data: SpecBannerData,
        config: UrgentVisualConfig,
        calm: Boolean,
        onTapDismiss: (() -> Unit)?
    ): BannerViewHandle {
        val d = context.resources.displayMetrics.density
        val m = computeResponsiveMetrics(context, data.priceWon)
        val animators = mutableListOf<Animator>()
        val handler = Handler(Looper.getMainLooper())
        val startedAtMs = System.currentTimeMillis()

        val octagonChamferDp = if (m.isNarrow) 16f else 20f
        val cardBg = RedAlertOctagonDrawable(density = d, calm = calm, chamferDp = octagonChamferDp)
        val clipContainer = OctagonClipFrameLayout(context, chamferDp = octagonChamferDp, borderDrawable = cardBg).apply {
            elevation = 10f * d
            if (onTapDismiss != null) {
                isClickable = true
                setOnClickListener { onTapDismiss() }
            }
        }
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        }
        clipContainer.addView(root)

        // 1) 상단 해저드 경고 띠
        val tapeView = HazardTapeView(context, calm).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                ((if (m.isNarrow) 10 else 12) * d).roundToInt()
            )
        }
        root.addView(tapeView)

        // 2) 헤더: 긴급 오더 포착 + 경과 시간 + 3구 사선 경광 램프
        val headRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((m.padHDp * d).roundToInt() + (4 * d).roundToInt(), (7 * d).roundToInt(), (m.padHDp * d).roundToInt() + (4 * d).roundToInt(), (3 * d).roundToInt())
        }
        val titleTv = TextView(context).apply {
            text = "긴급 오더 포착"
            typeface = Typeface.DEFAULT_BOLD
            setHudSp(if (m.isNarrow) 14.5f else if (m.isWide) 19f else 17f)
            setTextColor(COLOR_TEXT_WHITE)
            setShadowLayer(12f, 0f, 0f, COLOR_RED_ALERT)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        headRow.addView(titleTv)

        val headTimerTv = TextView(context).apply {
            text = "00:00"
            typeface = Typeface.MONOSPACE
            setHudSp(10.0f)
            setTextColor(0xFFCBD5E1.toInt())
            maxLines = 1
            includeFontPadding = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = (7 * d).roundToInt()
            }
        }
        headRow.addView(headTimerTv)

        val lampRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val lampViews = mutableListOf<View>()
        for (i in 0 until 3) {
            val lamp = View(context).apply {
                setBackgroundColor(COLOR_RED_ALERT)
                rotation = -14f
                layoutParams = LinearLayout.LayoutParams(
                    ((if (m.isNarrow) 7 else 9) * d).roundToInt(),
                    ((if (m.isNarrow) 13 else 16) * d).roundToInt()
                ).apply {
                    marginStart = (4 * d).roundToInt()
                }
            }
            if (!calm) {
                val pulse = ObjectAnimator.ofFloat(lamp, View.ALPHA, 1f, 0.14f).apply {
                    duration = 550L
                    startDelay = i * 180L
                    repeatMode = ValueAnimator.REVERSE
                    repeatCount = ValueAnimator.INFINITE
                }
                pulse.start()
                animators.add(pulse)
            }
            lampViews.add(lamp)
            lampRow.addView(lamp)
        }
        headRow.addView(lampRow)
        root.addView(headRow)

        // 2-B) 8모듈 광학 LED 바 (M1~M8 균일 휘도 · 단색 경보 렌즈)
        val redCardOpticalBar = if (config.opticalBarEnabled) {
            val barH = ((if (m.isNarrow) 30 else if (m.isWide) 38 else 34) * d).roundToInt()
            OpticalLightbarView(context, config, calm).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    barH
                ).apply {
                    marginStart = (m.padHDp * d).roundToInt() + (2 * d).roundToInt()
                    marginEnd = (m.padHDp * d).roundToInt() + (2 * d).roundToInt()
                    topMargin = (2 * d).roundToInt()
                    bottomMargin = (4 * d).roundToInt()
                }
            }
        } else null
        if (redCardOpticalBar != null) {
            root.addView(redCardOpticalBar)
        }

        // 3) 중앙 레이더 + 사이렌 + 대형 단가 행
        val heroRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((m.padHDp * d).roundToInt() + (2 * d).roundToInt(), (3 * d).roundToInt(), (m.padHDp * d).roundToInt() + (2 * d).roundToInt(), (4 * d).roundToInt())
        }

        val radarSize = ((if (m.isNarrow) 58 else m.radarDp) * d).roundToInt()
        val radarView = RadarSirenView(context, calm).apply {
            layoutParams = LinearLayout.LayoutParams(radarSize, radarSize).apply {
                marginEnd = ((if (m.isNarrow) 9 else 12) * d).roundToInt()
            }
        }
        heroRow.addView(radarView)

        val heroRight = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val priceLine = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
        }
        val targetPrice = data.priceWon ?: 0
        val wonNumberTv = TextView(context).apply {
            text = if (targetPrice > 0) String.format("%,d", targetPrice) else "단가 확인"
            typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
            setHudSp(if (targetPrice > 0) m.priceRedCardSp else (m.priceRedCardSp - 5f).coerceAtLeast(18f))
            setTextColor(if (targetPrice > 0) COLOR_TEXT_WHITE else 0xFFFFE59A.toInt())
            setShadowLayer(16f, 0f, 0f, COLOR_RED_ALERT)
            maxLines = 1
            includeFontPadding = false
        }
        priceLine.addView(wonNumberTv)
        if (targetPrice > 0) {
            val wonUnitTv = TextView(context).apply {
                text = "원"
                typeface = Typeface.DEFAULT_BOLD
                setHudSp(m.wonUnitSp + 1.5f)
                setTextColor(COLOR_TEXT_WHITE)
                setPadding((3 * d).roundToInt(), 0, 0, (2 * d).roundToInt())
                maxLines = 1
            }
            priceLine.addView(wonUnitTv)
        }
        heroRight.addView(priceLine)

        // 호박색 칩 행 (유형 · 크기 — 잘림 없이 1줄 정렬)
        val chipsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, (5 * d).roundToInt(), 0, 0)
        }
        val tokens = data.typeCargoLine
            .split("·", " ", "+")
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .take(3)
        tokens.forEach { label ->
            val chip = TextView(context).apply {
                text = label
                typeface = Typeface.DEFAULT_BOLD
                setHudSp(if (m.isNarrow) 9.8f else 11.2f)
                setTextColor(COLOR_AMBER)
                maxLines = 1
                includeFontPadding = false
                setPadding((6 * d).roundToInt(), (2.5f * d).roundToInt(), (6 * d).roundToInt(), (2.5f * d).roundToInt())
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(0x28FFC22E)
                    cornerRadius = 3f * d
                    setStroke((1.1f * d).roundToInt().coerceAtLeast(1), COLOR_AMBER)
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = (4 * d).roundToInt() }
            }
            chipsRow.addView(chip)
        }
        heroRight.addView(chipsRow)
        heroRow.addView(heroRight)
        root.addView(heroRow)

        // 4) 신뢰도 세그먼트 바 (시간은 헤더로 분리하여 2줄 어긋남 완전 제거!)
        val statRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((m.padHDp * d).roundToInt() + (2 * d).roundToInt(), (4 * d).roundToInt(), (m.padHDp * d).roundToInt() + (2 * d).roundToInt(), (6 * d).roundToInt())
        }
        val statLabel = TextView(context).apply {
            text = "신뢰도"
            setHudSp(10.5f)
            setTextColor(0xFFAAB8D0.toInt())
            maxLines = 1
            includeFontPadding = false
        }
        val segBar = SegmentedConfidenceBarView(context, data.confidenceScore).apply {
            layoutParams = LinearLayout.LayoutParams(0, (8 * d).roundToInt(), 1f).apply {
                marginStart = (7 * d).roundToInt()
                marginEnd = (7 * d).roundToInt()
            }
        }
        val dlTag = if (data.dlBoostPoints != 0) {
            val sign = if (data.dlBoostPoints > 0) "+" else ""
            " · DL ${sign}${data.dlBoostPoints}p"
        } else ""
        val statVal = TextView(context).apply {
            text = "${data.confidenceScore}% ${data.confidenceGrade.labelKo}$dlTag"
            typeface = Typeface.MONOSPACE
            setHudSp(10.2f)
            setTextColor(0xFF38E1FF.toInt())
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
        }
        statRow.addView(statLabel)
        statRow.addView(segBar)
        statRow.addView(statVal)
        root.addView(statRow)

        // 5) 속보 티커 바 (8각 클립 컨테이너 내부에서 깨끗하게 재단)
        val newsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.WHITE)
        }
        val breakingBadge = TextView(context).apply {
            text = "속보"
            typeface = Typeface.DEFAULT_BOLD
            setHudSp(11.5f)
            setTextColor(Color.WHITE)
            setBackgroundColor(COLOR_RED_ALERT)
            maxLines = 1
            setPadding((10 * d).roundToInt(), (6 * d).roundToInt(), (10 * d).roundToInt(), (6 * d).roundToInt())
        }
        val priceSummary = if (targetPrice > 0) "${String.format("%,d", targetPrice)}원" else "고단가"
        val tickerTv = TextView(context).apply {
            text = "   ${data.typeCargoLine} $priceSummary 오더 포착 (${data.metaText}) · 탭하여 닫기   "
            typeface = Typeface.DEFAULT_BOLD
            setHudSp(11.5f)
            setTextColor(0xFF0A0A0A.toInt())
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.MARQUEE
            marqueeRepeatLimit = -1
            isSelected = !calm
            setPadding((8 * d).roundToInt(), (6 * d).roundToInt(), (8 * d).roundToInt(), (6 * d).roundToInt())
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        newsRow.addView(breakingBadge)
        newsRow.addView(tickerTv)
        root.addView(newsRow)

        // 6) 확인하고 닫기 버튼 (상단 레드 헤어라인 + 8각 하단 챔퍼 내부 깔끔 정렬)
        val closeDivider = View(context).apply {
            setBackgroundColor(0x66FF2D46.toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (1f * d).roundToInt().coerceAtLeast(1)
            )
        }
        root.addView(closeDivider)

        val closeBtn = TextView(context).apply {
            text = "확인하고 닫기"
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setHudSp(12.5f)
            setTextColor(Color.WHITE)
            setBackgroundColor(0xFF18070C.toInt())
            setPadding((16 * d).roundToInt(), (10 * d).roundToInt(), (16 * d).roundToInt(), (11 * d).roundToInt())
            minimumHeight = (42 * d).roundToInt()
            if (onTapDismiss != null) {
                isClickable = true
                setOnClickListener { onTapDismiss() }
            }
        }
        root.addView(closeBtn)

        if (!calm) {
            val driver = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 1600L
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                addUpdateListener { va ->
                    val f = va.animatedValue as Float
                    cardBg.updatePhase(f)
                    clipContainer.invalidate()
                    tapeView.updatePhase(f)
                    radarView.updatePhase(f)
                    redCardOpticalBar?.updatePhase(f)
                }
            }
            driver.start()
            animators.add(driver)

            if (targetPrice > 0) {
                val countUp = ValueAnimator.ofInt(0, targetPrice).apply {
                    duration = 700L
                    interpolator = DecelerateInterpolator(2f)
                    addUpdateListener { va ->
                        wonNumberTv.text = String.format("%,d", va.animatedValue as Int)
                    }
                }
                countUp.start()
                animators.add(countUp)
            }

            clipContainer.alpha = 0f
            clipContainer.scaleX = 1.08f
            clipContainer.scaleY = 1.08f
            clipContainer.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(360L).start()
        }

        val clockRunnable = object : Runnable {
            override fun run() {
                val sec = ((System.currentTimeMillis() - startedAtMs) / 1000L).toInt().coerceAtLeast(0)
                headTimerTv.text = String.format("%02d:%02d", sec / 60, sec % 60)
                handler.postDelayed(this, 500L)
            }
        }
        handler.post(clockRunnable)

        return BannerViewHandle(
            view = clipContainer,
            onSettle = {
                animators.forEach { it.cancel() }
                lampViews.forEach { it.alpha = 0.85f }
                cardBg.enterSettle()
                clipContainer.invalidate()
                radarView.enterSettle()
                redCardOpticalBar?.enterSettle()
            },
            onCleanup = {
                handler.removeCallbacks(clockRunnable)
                animators.forEach { it.cancel() }
            }
        )
    }

    /**
     * 확인(CONFIRM — 시뮬레이터 1:1 2행 시안 카드) · 소액(MICRO) · 불확실(UNVERIFIED) 표준 HUD 배너
     */
    private fun buildStandardHudBannerHandle(
        context: Context,
        data: SpecBannerData,
        calm: Boolean,
        onTapDismiss: (() -> Unit)?
    ): BannerViewHandle {
        val d = context.resources.displayMetrics.density
        val m = computeResponsiveMetrics(context, data.priceWon)
        val gridShader = getOrCreateGridShader(d)

        val suffix = buildString {
            if (data.silentOnly) append(" · 무음")
            else if (data.prioritySoundSkipped) append(" · F4 음생략")
            else if (data.vibrateOnly) append(" · 진동")
        }

        if (data.kind == BannerKind.CONFIRM) {
            val confirmRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(
                    ((if (m.isNarrow) 9 else 11) * d).roundToInt(),
                    ((if (m.isNarrow) 8 else 10) * d).roundToInt(),
                    ((if (m.isNarrow) 10 else 12) * d).roundToInt(),
                    ((if (m.isNarrow) 8 else 10) * d).roundToInt()
                )
                background = ChamferCardDrawable(
                    density = d,
                    chamferDp = if (m.isNarrow) 10f else 12f,
                    neonColor = BannerKind.CONFIRM.neonColor,
                    subColor = BannerKind.CONFIRM.subColor,
                    tintAlpha = BannerKind.CONFIRM.tintAlpha,
                    gridShader = gridShader
                )
                elevation = 6f * d
                if (onTapDismiss != null) {
                    isClickable = true
                    setOnClickListener { onTapDismiss() }
                }
            }

            // 좌측 4dp 네온 시안 강조 바 (시뮬레이터 ConfirmBannerCard 1:1)
            val leftAccentBar = View(context).apply {
                background = android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(0xFF67E8F9.toInt(), BannerKind.CONFIRM.neonColor, 0xFF0891B2.toInt())
                ).apply {
                    cornerRadius = 2f * d
                }
                layoutParams = LinearLayout.LayoutParams(
                    (3.5f * d).roundToInt().coerceAtLeast(3),
                    LinearLayout.LayoutParams.MATCH_PARENT
                ).apply {
                    marginEnd = ((if (m.isNarrow) 8 else 10) * d).roundToInt()
                }
            }
            confirmRow.addView(leftAccentBar)

            val confirmBodyCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            val topRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val confirmTagTv = TextView(context).apply {
                text = "CONFIRM · 확인$suffix"
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                setHudSp(if (m.isNarrow) 10.0f else 11.0f)
                letterSpacing = 0.06f
                setTextColor(0xFF9EEEFF.toInt())
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginEnd = pxFromDp(context, 8f)
                }
            }
            val priceText = if (data.priceWon != null && data.priceWon > 0) {
                "${String.format("%,d", data.priceWon)}원 · ${data.typeCargoLine}"
            } else {
                data.typeCargoLine
            }
            val rightHeadlineTv = TextView(context).apply {
                text = priceText
                typeface = Typeface.DEFAULT_BOLD
                setHudSp(if (m.isNarrow) 11.2f else 12.8f)
                setTextColor(COLOR_TEXT_WHITE)
                gravity = Gravity.END
                maxLines = 2
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            topRow.addView(confirmTagTv)
            topRow.addView(rightHeadlineTv)
            confirmBodyCol.addView(topRow)

            val bottomRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, (4 * d).roundToInt(), 0, 0)
            }
            val tapHint = if (onTapDismiss != null) " · 탭하여 닫기" else ""
            val metaTv = TextView(context).apply {
                text = "${data.metaText}$tapHint"
                setHudSp(10.0f)
                setTextColor(0xFFC7D7E8.toInt())
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = pxFromDp(context, 8f)
                }
            }
            bottomRow.addView(metaTv)

            val confirmMeterPair = buildConfidenceMeter(
                context = context,
                score = data.confidenceScore,
                gradeLabel = data.confidenceGrade.labelKo,
                neonColor = BannerKind.CONFIRM.neonColor,
                subColor = BannerKind.CONFIRM.subColor,
                animateSequential = false,
                metrics = m
            )
            bottomRow.addView(confirmMeterPair.first)
            confirmBodyCol.addView(bottomRow)
            confirmRow.addView(confirmBodyCol)

            if (!calm) {
                confirmRow.alpha = 0f
                confirmRow.translationY = -6f * d
                confirmRow.animate().alpha(1f).translationY(0f).setDuration(160L).start()
            }
            return BannerViewHandle(view = confirmRow)
        }

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(
                (m.padHDp * d).roundToInt(),
                (m.padVDp * d).roundToInt(),
                (m.padHDp * d).roundToInt(),
                (m.padVDp * d).roundToInt()
            )
            background = ChamferCardDrawable(
                density = d,
                chamferDp = if (m.isNarrow) 12f else 14f,
                neonColor = data.kind.neonColor,
                subColor = data.kind.subColor,
                tintAlpha = data.kind.tintAlpha,
                gridShader = gridShader
            )
            elevation = 6f * d
            if (onTapDismiss != null) {
                isClickable = true
                setOnClickListener { onTapDismiss() }
            }
        }

        val leftCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val tagText = TextView(context).apply {
            text = "${data.kind.tagText}$suffix"
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setHudSp(m.tagSp)
            letterSpacing = 0.06f
            setTextColor(data.kind.subColor)
            maxLines = 1
        }
        leftCol.addView(tagText)

        if (data.kind == BannerKind.UNVERIFIED) {
            val headline = TextView(context).apply {
                text = "인식 불확실 — 직접 확인"
                typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
                setHudSp(if (m.isNarrow) 14.5f else 17f)
                setTextColor(data.kind.subColor)
                maxLines = 2
                ellipsize = null
                setPadding(0, (2 * d).roundToInt(), 0, 0)
            }
            leftCol.addView(headline)
        } else {
            val priceRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.BOTTOM
                setPadding(0, (2 * d).roundToInt(), 0, 0)
            }
            if (data.priceWon != null && data.priceWon > 0) {
                val priceTv = TextView(context).apply {
                    text = String.format("%,d", data.priceWon)
                    typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
                    setHudSp(m.priceStdSp)
                    setTextColor(COLOR_TEXT_WHITE)
                    maxLines = 1
                    includeFontPadding = false
                }
                val wonTv = TextView(context).apply {
                    text = "원"
                    typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
                    setHudSp(m.wonUnitSp)
                    setTextColor(data.kind.subColor)
                    setPadding((2 * d).roundToInt(), 0, (6 * d).roundToInt(), (1 * d).roundToInt())
                    maxLines = 1
                }
                priceRow.addView(priceTv)
                priceRow.addView(wonTv)
            }
            val typeTv = TextView(context).apply {
                text = data.typeCargoLine
                typeface = Typeface.DEFAULT_BOLD
                setHudSp(m.typeSp)
                setTextColor(COLOR_TEXT_TYPE)
                maxLines = 2
                ellipsize = null
                setLineSpacing(0f, 1.05f)
            }
            if (m.isWide) {
                typeTv.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                priceRow.addView(typeTv)
                leftCol.addView(priceRow)
            } else {
                if (priceRow.childCount > 0) leftCol.addView(priceRow)
                typeTv.setPadding(0, (2 * d).roundToInt(), 0, 0)
                leftCol.addView(typeTv)
            }
        }

        val tapHint = if (onTapDismiss != null) " · 탭하여 닫기" else ""
        val metaTv = TextView(context).apply {
            text = if (data.kind == BannerKind.UNVERIFIED) {
                "단가 출처 불분명 ▸ ${data.metaText}$tapHint"
            } else {
                "${data.metaPrefix} ▸ ${data.metaText}$tapHint"
            }
            typeface = Typeface.MONOSPACE
            setHudSp(m.metaSp)
            setTextColor(COLOR_TEXT_META)
            maxLines = if (m.isNarrow) 3 else 2
            ellipsize = null
            setLineSpacing(0f, 1.08f)
            setPadding(0, (2 * d).roundToInt(), 0, 0)
        }
        leftCol.addView(metaTv)
        card.addView(leftCol)

        val meterPair = buildConfidenceMeter(
            context = context,
            score = data.confidenceScore,
            gradeLabel = data.confidenceGrade.labelKo,
            neonColor = data.kind.neonColor,
            subColor = data.kind.subColor,
            animateSequential = false,
            metrics = m
        )
        card.addView(meterPair.first)

        if (!calm) {
            card.alpha = 0f
            card.translationY = -6f * d
            card.animate().alpha(1f).translationY(0f).setDuration(160L).start()
        }

        return BannerViewHandle(view = card)
    }

    /**
     * 다중 퀵 오더(2건 이상) 7초 오른쪽 페이지 전환 컴팩트 캐러셀 헤더 바
     * - 화면을 알림으로 덮지 않고 상단 2박스 영역만 유지하면서 고액순으로 1/N ~ N/N 페이지를 순차 전환한다.
     */
    fun buildMultiOrderCarouselBar(
        context: Context,
        currentPageIndex: Int,
        totalPages: Int,
        remainingSeconds: Int,
        calm: Boolean,
        onPrev: () -> Unit,
        onNext: () -> Unit,
        onDismissAll: () -> Unit
    ): Pair<View, () -> Unit> {
        val d = context.resources.displayMetrics.density
        val m = computeResponsiveMetrics(context, null)
        val wrapper = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = ChamferCardDrawable(
                density = d,
                chamferDp = 8f,
                neonColor = BannerKind.CONFIRM.neonColor,
                subColor = BannerKind.CONFIRM.subColor,
                tintAlpha = 36,
                gridShader = null
            )
            elevation = 7f * d
        }

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(
                (m.padHDp * d).roundToInt(),
                (5 * d).roundToInt(),
                (m.padHDp * d).roundToInt(),
                (5 * d).roundToInt()
            )
        }

        val mm = (remainingSeconds.coerceAtLeast(0)) / 60
        val ss = (remainingSeconds.coerceAtLeast(0)) % 60
        val titleTv = TextView(context).apply {
            text = String.format(
                "다중 퀵 %d/%d · 고액순 7초 전환 · %02d:%02d",
                currentPageIndex + 1,
                totalPages,
                mm,
                ss
            )
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (m.isNarrow) 9.8f else 11f)
            setTextColor(COLOR_TEXT_WHITE)
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        row.addView(titleTv)

        val dotsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((4 * d).roundToInt(), 0, (4 * d).roundToInt(), 0)
        }
        val shownDots = min(totalPages, 8)
        for (i in 0 until shownDots) {
            val isActive = i == (currentPageIndex % shownDots)
            val dot = View(context).apply {
                background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    setColor(if (isActive) BannerKind.URGENT.neonColor else 0x669FB3C8)
                }
                val sz = ((if (isActive) 7 else 5) * d).roundToInt()
                layoutParams = LinearLayout.LayoutParams(sz, sz).apply {
                    marginStart = (3 * d).roundToInt()
                }
            }
            dotsRow.addView(dot)
        }
        row.addView(dotsRow)

        val prevBtn = TextView(context).apply {
            text = "‹"
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTextColor(BannerKind.CONFIRM.subColor)
            setPadding((8 * d).roundToInt(), (1 * d).roundToInt(), (8 * d).roundToInt(), (1 * d).roundToInt())
            isClickable = true
            setOnClickListener { onPrev() }
        }
        val nextBtn = TextView(context).apply {
            text = "›"
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTextColor(BannerKind.CONFIRM.subColor)
            setPadding((8 * d).roundToInt(), (1 * d).roundToInt(), (8 * d).roundToInt(), (1 * d).roundToInt())
            isClickable = true
            setOnClickListener { onNext() }
        }
        val closeBtn = TextView(context).apply {
            text = "닫기"
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setTextColor(BannerKind.URGENT.subColor)
            setPadding((6 * d).roundToInt(), (2 * d).roundToInt(), (4 * d).roundToInt(), (2 * d).roundToInt())
            isClickable = true
            setOnClickListener { onDismissAll() }
        }
        row.addView(prevBtn)
        row.addView(nextBtn)
        row.addView(closeBtn)
        wrapper.addView(row)

        // 하단 7초 자동 전환 진행 바
        val progress = View(context).apply {
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(BannerKind.CONFIRM.neonColor, COLOR_AMBER)
            )
            pivotX = 0f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (2.2f * d).roundToInt().coerceAtLeast(2)
            )
        }
        wrapper.addView(progress)

        var progressAnim: ObjectAnimator? = null
        if (!calm) {
            progressAnim = ObjectAnimator.ofFloat(progress, View.SCALE_X, 0f, 1f).apply {
                duration = 7_000L
                interpolator = LinearInterpolator()
            }
            progressAnim.start()
        }

        return wrapper to {
            progressAnim?.cancel()
        }
    }

    /**
     * 전체 화면 인트로 컷인 뷰 (1.15초, 터치 통과)
     */
    fun buildFullscreenIntroView(
        context: Context,
        priceWon: Int?,
        style: UrgentAlertStyle
    ): Pair<View, () -> Unit> {
        val d = context.resources.displayMetrics.density
        val animators = mutableListOf<Animator>()

        val root = FrameLayout(context).apply {
            setBackgroundColor(0xEB1A0208.toInt())
        }

        val topTape = HazardTapeView(context, false).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                (16 * d).roundToInt(),
                Gravity.TOP
            )
        }
        val bottomTape = HazardTapeView(context, false).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                (16 * d).roundToInt(),
                Gravity.BOTTOM
            )
        }
        root.addView(topTape)
        root.addView(bottomTape)

        val centerCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(pxFromDp(context, 20f), 0, pxFromDp(context, 20f), 0)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        }

        if (style == UrgentAlertStyle.PREMIUM_HUD) {
            val radar = RadarSirenView(context, false).apply {
                layoutParams = LinearLayout.LayoutParams((124 * d).roundToInt(), (124 * d).roundToInt()).apply {
                    bottomMargin = (18 * d).roundToInt()
                }
            }
            centerCol.addView(radar)

            val mainTitle = TextView(context).apply {
                text = "긴급 오더 감지"
                typeface = Typeface.DEFAULT_BOLD
                setHudSp(22f)
                letterSpacing = 0.12f
                setTextColor(Color.WHITE)
                setShadowLayer(18f, 0f, 0f, COLOR_RED_ALERT)
                gravity = Gravity.CENTER
                maxLines = 1
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }
            centerCol.addView(mainTitle)

            val subAlpha = TextView(context).apply {
                text = "PRIORITY ALPHA · 긴급 퀵 오더 수신"
                typeface = Typeface.DEFAULT_BOLD
                setHudSp(10.5f)
                letterSpacing = 0.10f
                setTextColor(BannerKind.URGENT.subColor)
                gravity = Gravity.CENTER
                maxLines = 1
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = (6 * d).roundToInt()
                }
            }
            centerCol.addView(subAlpha)

            if (priceWon != null && priceWon > 0) {
                val priceLabel = TextView(context).apply {
                    text = "${String.format("%,d", priceWon)}원"
                    typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
                    setHudSp(30f)
                    setTextColor(Color.WHITE)
                    setShadowLayer(16f, 0f, 0f, COLOR_RED_ALERT)
                    gravity = Gravity.CENTER
                    maxLines = 1
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        topMargin = (10 * d).roundToInt()
                    }
                }
                centerCol.addView(priceLabel)
            }

            val rAnim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 900L
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                addUpdateListener { va ->
                    val f = va.animatedValue as Float
                    radar.updatePhase(f)
                    topTape.updatePhase(f)
                    bottomTape.updatePhase(f)
                }
            }
            rAnim.start()
            animators.add(rAnim)
        } else {
            val subTop = TextView(context).apply {
                text = "적색 경보"
                typeface = Typeface.DEFAULT_BOLD
                setHudSp(13.5f)
                letterSpacing = 0.16f
                setTextColor(BannerKind.URGENT.subColor)
                gravity = Gravity.CENTER
                maxLines = 1
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }
            centerCol.addView(subTop)

            val bigTitle = TextView(context).apply {
                text = "긴급"
                typeface = Typeface.DEFAULT_BOLD
                setHudSp(52f)
                setTextColor(COLOR_RED_ALERT)
                setShadowLayer(24f, 0f, 0f, COLOR_RED_ALERT)
                gravity = Gravity.CENTER
                maxLines = 1
                includeFontPadding = false
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = (8 * d).roundToInt()
                    bottomMargin = (8 * d).roundToInt()
                }
            }
            centerCol.addView(bigTitle)

            val subBot = TextView(context).apply {
                text = if (priceWon != null && priceWon > 0) {
                    "${String.format("%,d", priceWon)}원 · 고단가 오더 포착"
                } else {
                    "고단가 오더 포착"
                }
                typeface = Typeface.DEFAULT_BOLD
                setHudSp(14f)
                letterSpacing = 0.08f
                setTextColor(Color.WHITE)
                setShadowLayer(12f, 0f, 0f, COLOR_RED_ALERT)
                gravity = Gravity.CENTER
                maxLines = 1
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }
            centerCol.addView(subBot)

            val tAnim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 900L
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                addUpdateListener { va ->
                    val f = va.animatedValue as Float
                    topTape.updatePhase(f)
                    bottomTape.updatePhase(f)
                }
            }
            tAnim.start()
            animators.add(tAnim)
        }

        root.addView(centerCol)

        root.alpha = 0f
        root.scaleY = 0.3f
        root.animate()
            .alpha(1f)
            .scaleY(1f)
            .setDuration(210L)
            .start()

        return root to {
            animators.forEach { it.cancel() }
        }
    }

    /**
     * 화면 전체 경보 띠 오버레이 뷰 (터치 완전 통과, 밝기 조절 및 진정 페이드아웃 지원)
     */
    fun buildScreenEdgeBandView(
        context: Context,
        glow: Float,
        calm: Boolean
    ): EdgeBandHandle {
        val bandView = ScreenEdgeBandView(context, glow.coerceIn(0.2f, 1.0f), calm)
        var animator: ValueAnimator? = null
        if (!calm) {
            animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 1600L
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                addUpdateListener { va ->
                    bandView.updatePhase(va.animatedValue as Float)
                }
            }
            animator.start()
        }
        return EdgeBandHandle(
            view = bandView,
            onFadeOut = {
                animator?.cancel()
                bandView.animate().alpha(0f).setDuration(550L).start()
            },
            onCleanup = {
                animator?.cancel()
            }
        )
    }

    private fun buildConfidenceMeter(
        context: Context,
        score: Int,
        gradeLabel: String,
        neonColor: Int,
        subColor: Int,
        animateSequential: Boolean,
        metrics: ResponsiveMetrics = computeResponsiveMetrics(context, null)
    ): Pair<LinearLayout, List<Animator>> {
        val d = context.resources.displayMetrics.density
        val litCount = litBarsForScore(score)
        val createdAnims = mutableListOf<Animator>()

        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setPadding(((if (metrics.isNarrow) 5 else 8) * d).roundToInt(), 0, 0, 0)

            val barsRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.BOTTOM
            }
            for (i in 0 until 5) {
                val barW = (metrics.meterBarW * d).roundToInt().coerceAtLeast(3)
                val barH = ((metrics.meterBaseH + i * metrics.meterStepH) * d).roundToInt()
                val isLit = i < litCount
                val bar = View(context).apply {
                    setBackgroundColor(if (isLit) neonColor else COLOR_BAR_UNLIT)
                    if (animateSequential && isLit) alpha = 0.15f
                    layoutParams = LinearLayout.LayoutParams(barW, barH).apply {
                        if (i > 0) marginStart = ((if (metrics.isNarrow) 2f else 2.5f) * d).roundToInt().coerceAtLeast(2)
                    }
                }
                if (animateSequential && isLit) {
                    val litAnim = ObjectAnimator.ofFloat(bar, View.ALPHA, 0.15f, 1f).apply {
                        duration = 240L
                        startDelay = 160L + i * 110L
                    }
                    litAnim.start()
                    createdAnims.add(litAnim)
                }
                barsRow.addView(bar)
            }
            addView(barsRow)

            val pgRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.BOTTOM
                setPadding(0, (3 * d).roundToInt(), 0, 0)
            }
            val pctTv = TextView(context).apply {
                text = "${score.coerceIn(0, 100)}%"
                typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
                setHudSp(metrics.scoreSp)
                setTextColor(COLOR_TEXT_WHITE)
                maxLines = 1
                includeFontPadding = false
            }
            val gradeTv = TextView(context).apply {
                text = " $gradeLabel"
                typeface = Typeface.DEFAULT_BOLD
                setHudSp(metrics.gradeSp)
                setTextColor(subColor)
                maxLines = 1
                includeFontPadding = false
            }
            pgRow.addView(pctTv)
            pgRow.addView(gradeTv)
            addView(pgRow)
        }
        return col to createdAnims
    }

    private fun getOrCreateGridShader(density: Float): BitmapShader? {
        return try {
            if (cachedGridTile == null || cachedGridDensity != density) {
                val size = (28f * density).roundToInt().coerceAtLeast(16)
                val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
                val c = Canvas(bmp)
                val gridPaint = Paint().apply {
                    color = Color.argb(15, 34, 211, 238)
                    strokeWidth = 1f
                }
                c.drawLine(0f, 0f, size.toFloat(), 0f, gridPaint)
                c.drawLine(0f, 0f, 0f, size.toFloat(), gridPaint)

                val scanPaint = Paint().apply {
                    color = Color.argb(8, 255, 255, 255)
                    strokeWidth = 1f
                }
                val step = (3f * density).roundToInt().coerceAtLeast(2)
                var y = 0
                while (y < size) {
                    c.drawLine(0f, y.toFloat(), size.toFloat(), y.toFloat(), scanPaint)
                    y += step
                }
                cachedGridTile = bmp
                cachedGridDensity = density
            }
            cachedGridTile?.let { BitmapShader(it, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT) }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * 공통 벡터 사이렌 아이콘 드로잉 헬퍼
     */
    private fun drawSirenVector(canvas: Canvas, cx: Float, cy: Float, radius: Float, bright: Boolean, amberRays: Boolean = false) {
        val scale = radius / 48f
        canvas.save()
        canvas.translate(cx - 50f * scale, cy - 45f * scale)
        canvas.scale(scale, scale)

        // 돔
        val domePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = if (bright) 0xFFFF3B4E.toInt() else 0xFFB81E2E.toInt()
        }
        val domePath = Path().apply {
            moveTo(24f, 66f)
            lineTo(24f, 40f)
            arcTo(RectF(24f, 14f, 76f, 66f), 180f, 180f, false)
            lineTo(76f, 66f)
            close()
        }
        canvas.drawPath(domePath, domePaint)

        // 하이라이트 아크
        val hiPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 6f
            strokeCap = Paint.Cap.ROUND
            color = Color.WHITE
        }
        val hiPath = Path().apply {
            moveTo(35f, 58f)
            lineTo(35f, 41f)
            arcTo(RectF(35f, 26f, 65f, 56f), 180f, 80f, false)
        }
        canvas.drawPath(hiPath, hiPaint)

        // 받침대
        val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = 0xFFDCE6F5.toInt()
        }
        val basePath = Path().apply {
            moveTo(14f, 68f)
            lineTo(86f, 68f)
            lineTo(92f, 84f)
            lineTo(8f, 84f)
            close()
        }
        canvas.drawPath(basePath, basePaint)

        // 방사형 광선
        val rayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 5.5f
            strokeCap = Paint.Cap.ROUND
            color = if (amberRays) COLOR_AMBER else 0xFFFF9AA3.toInt()
            alpha = if (bright) 255 else 155
        }
        canvas.drawLine(50f, 10f, 50f, 1f, rayPaint)
        canvas.drawLine(24f, 20f, 16f, 12f, rayPaint)
        canvas.drawLine(76f, 20f, 84f, 12f, rayPaint)
        canvas.drawLine(13f, 42f, 2f, 42f, rayPaint)
        canvas.drawLine(87f, 42f, 98f, 42f, rayPaint)

        canvas.restore()
    }

    /**
     * 원형 사이렌 엠블럼 뷰 (회전 빔 + 점멸 돔)
     */
    private class SirenEmblemView(context: Context, private val calm: Boolean) : View(context) {
        private var phase = 0f
        private var settled = calm
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = 0x99FF3B4E.toInt()
        }
        private val beamPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val rotMatrix = Matrix()

        fun updatePhase(p: Float) {
            if (settled) return
            phase = p
            invalidate()
        }

        fun enterSettle() {
            settled = true
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            val r = min(cx, cy) - 3f
            if (r <= 4f) return

            bgPaint.shader = RadialGradient(cx, cy, r, 0xFF4A0814.toInt(), 0xFF12030A.toInt(), Shader.TileMode.CLAMP)
            canvas.drawCircle(cx, cy, r, bgPaint)

            ringPaint.strokeWidth = 2f
            canvas.drawCircle(cx, cy, r, ringPaint)

            if (!settled) {
                val sweep = SweepGradient(
                    cx, cy,
                    intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, 0xCCFF3B4E.toInt(), Color.WHITE, Color.TRANSPARENT),
                    floatArrayOf(0f, 0.65f, 0.84f, 0.92f, 1f)
                )
                rotMatrix.setRotate(phase * 360f, cx, cy)
                sweep.setLocalMatrix(rotMatrix)
                beamPaint.shader = sweep
                beamPaint.strokeWidth = r * 0.28f
                canvas.drawCircle(cx, cy, r - beamPaint.strokeWidth * 0.35f, beamPaint)
            }

            val bright = settled || phase < 0.5f
            drawSirenVector(canvas, cx, cy, r * 0.68f, bright = bright)
        }
    }

    /**
     * 네 모서리 프레넬 광학 글린트 (배너 밖으로 삐져나오지 않는 세련된 내측 모서리 하이라이트)
     */
    private class CornerFlashOverlayView(context: Context, private val calm: Boolean) : View(context) {
        private var phase = 0f
        private var settled = calm
        private val glintPaint = Paint(Paint.ANTI_ALIAS_FLAG)

        fun updatePhase(p: Float) {
            if (settled) return
            phase = p
            invalidate()
        }

        fun enterSettle() {
            settled = true
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            if (settled) return
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val d = resources.displayMetrics.density
            val inset = 9.5f * d

            // 대각선 짝 A (좌상·우하)
            drawGlintAt(canvas, inset, inset, 1f, 1f, phase, d)
            drawGlintAt(canvas, w - inset, h - inset, -1f, -1f, phase, d)

            // 대각선 짝 B (우상·좌하 — 0.5 위상차)
            val phaseB = (phase + 0.5f) % 1f
            drawGlintAt(canvas, w - inset, inset, -1f, 1f, phaseB, d)
            drawGlintAt(canvas, inset, h - inset, 1f, -1f, phaseB, d)
        }

        private fun drawGlintAt(
            canvas: Canvas,
            x: Float,
            y: Float,
            dirX: Float,
            dirY: Float,
            p: Float,
            d: Float
        ) {
            if (p > 0.60f) return
            val norm = p / 0.60f
            val alpha = if (norm < 0.25f) norm / 0.25f else (1f - (norm - 0.25f) / 0.75f)
            val color = if (norm < 0.30f) Color.WHITE else BannerKind.URGENT.neonColor
            val glowR = (7.5f * d) * (0.65f + 0.45f * sin(norm * Math.PI).toFloat())
            val arm = 6.0f * d

            // 내측 부드러운 방사형 글로우
            glintPaint.style = Paint.Style.FILL
            glintPaint.shader = RadialGradient(x, y, glowR, color, Color.TRANSPARENT, Shader.TileMode.CLAMP)
            glintPaint.alpha = (alpha * 185f).roundToInt().coerceIn(0, 255)
            canvas.drawCircle(x, y, glowR, glintPaint)

            // 배너 내측 방향 L-브래킷 정밀 하이라이트 (외부 돌출 0px)
            glintPaint.shader = null
            glintPaint.style = Paint.Style.STROKE
            glintPaint.strokeCap = Paint.Cap.ROUND
            glintPaint.color = color
            glintPaint.strokeWidth = 1.6f * d
            glintPaint.alpha = (alpha * 225f).roundToInt().coerceIn(0, 255)
            canvas.drawLine(x, y, x + dirX * arm, y, glintPaint)
            canvas.drawLine(x, y, x, y + dirY * arm, glintPaint)
        }
    }

    /**
     * 프리미엄 긴급 배너 카드 드로어블 (14dp 챔퍼 + 회전 코닉 보더 + 대각 스윕 + 하단 해저드 띠)
     */
    private class PremiumUrgentCardDrawable(
        private val density: Float,
        private val chamferDp: Float,
        private val gridShader: BitmapShader?,
        private val calm: Boolean
    ) : Drawable() {
        private var phase = 0f
        private var settled = calm
        private val path = Path()
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val sweepPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (2.4f * density).coerceAtLeast(3f)
        }
        private val hazardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val rotMatrix = Matrix()

        fun updatePhase(p: Float) {
            if (settled) return
            phase = p
            invalidateSelf()
        }

        fun enterSettle() {
            settled = true
            invalidateSelf()
        }

        override fun draw(canvas: Canvas) {
            val w = bounds.width().toFloat()
            val h = bounds.height().toFloat()
            if (w <= 0f || h <= 0f) return

            val ch = (chamferDp * density).coerceAtMost(min(w, h) * 0.45f)
            path.reset()
            path.moveTo(ch, 0f)
            path.lineTo(w, 0f)
            path.lineTo(w, h - ch)
            path.lineTo(w - ch, h)
            path.lineTo(0f, h)
            path.lineTo(0f, ch)
            path.close()

            canvas.save()
            canvas.clipPath(path)

            fillPaint.shader = RadialGradient(
                w * 0.2f, 0f, maxOf(w, h) * 1.1f,
                COLOR_BG_URGENT_RADIAL, COLOR_BG_DEEP, Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, w, h, fillPaint)

            if (gridShader != null) {
                gridPaint.shader = gridShader
                canvas.drawRect(0f, 0f, w, h, gridPaint)
            }

            // 대각 광선 스윕
            if (!settled) {
                val sx = w * (1.3f - phase * 1.6f)
                sweepPaint.shader = LinearGradient(
                    sx - w * 0.22f, 0f, sx + w * 0.22f, h * 0.35f,
                    intArrayOf(Color.TRANSPARENT, 0x55FF3B4E, 0x44FFFFFF, 0x55FF3B4E, Color.TRANSPARENT),
                    floatArrayOf(0f, 0.35f, 0.5f, 0.65f, 1f),
                    Shader.TileMode.CLAMP
                )
                canvas.drawRect(0f, 0f, w, h, sweepPaint)
            }

            // 하단 5dp 호박/검정 해저드 경고 띠
            val tapeH = 5f * density
            val stripeW = 10f * density
            val shift = if (settled) 0f else (phase * stripeW * 2f)
            hazardPaint.color = 0xFF140C00.toInt()
            canvas.drawRect(0f, h - tapeH, w, h, hazardPaint)
            hazardPaint.color = COLOR_AMBER
            var x = -stripeW * 2f + shift
            while (x < w + stripeW * 2f) {
                val sp = Path().apply {
                    moveTo(x, h)
                    lineTo(x + stripeW * 0.55f, h)
                    lineTo(x + stripeW * 0.55f + tapeH, h - tapeH)
                    lineTo(x + tapeH, h - tapeH)
                    close()
                }
                canvas.drawPath(sp, hazardPaint)
                x += stripeW
            }

            canvas.restore()

            // 회전 코닉 네온 보더
            if (settled) {
                borderPaint.shader = LinearGradient(
                    0f, 0f, w, h,
                    intArrayOf(BannerKind.URGENT.neonColor, BannerKind.URGENT.subColor, BannerKind.URGENT.neonColor),
                    null,
                    Shader.TileMode.CLAMP
                )
            } else {
                val sweep = SweepGradient(
                    w / 2f, h / 2f,
                    intArrayOf(
                        0xFF4A0D16.toInt(), BannerKind.URGENT.subColor, Color.WHITE,
                        BannerKind.URGENT.neonColor, 0xFF4A0D16.toInt(),
                        BannerKind.URGENT.subColor, Color.WHITE, BannerKind.URGENT.neonColor,
                        0xFF4A0D16.toInt()
                    ),
                    floatArrayOf(0f, 0.16f, 0.24f, 0.32f, 0.50f, 0.66f, 0.74f, 0.82f, 1f)
                )
                rotMatrix.setRotate(phase * 360f, w / 2f, h / 2f)
                sweep.setLocalMatrix(rotMatrix)
                borderPaint.shader = sweep
            }
            canvas.drawPath(path, borderPaint)
        }

        override fun setAlpha(alpha: Int) {
            fillPaint.alpha = alpha
            borderPaint.alpha = alpha
        }

        override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {
            fillPaint.colorFilter = colorFilter
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    /**
     * 적색경보 속보 카드 8각 챔퍼 프레임 드로어블
     */
    private class RedAlertOctagonDrawable(
        private val density: Float,
        private val calm: Boolean,
        private val chamferDp: Float = 20f
    ) : Drawable() {
        private var phase = 0f
        private var settled = calm
        private val path = Path()
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (3f * density).coerceAtLeast(4f)
        }
        private val rotMatrix = Matrix()

        fun updatePhase(p: Float) {
            if (settled) return
            phase = p
            invalidateSelf()
        }

        fun enterSettle() {
            settled = true
            invalidateSelf()
        }

        private fun rebuildPath(w: Float, h: Float) {
            val c = (chamferDp * density).coerceAtMost(min(w, h) * 0.25f)
            path.reset()
            path.moveTo(c, 0f)
            path.lineTo(w - c, 0f)
            path.lineTo(w, c)
            path.lineTo(w, h - c)
            path.lineTo(w - c, h)
            path.lineTo(c, h)
            path.lineTo(0f, h - c)
            path.lineTo(0f, c)
            path.close()
        }

        fun drawBackground(canvas: Canvas) {
            val w = bounds.width().toFloat()
            val h = bounds.height().toFloat()
            if (w <= 0f || h <= 0f) return
            rebuildPath(w, h)
            bgPaint.shader = LinearGradient(
                0f, 0f, w * 0.4f, h,
                0xFF2B0611.toInt(), 0xFF070A14.toInt(),
                Shader.TileMode.CLAMP
            )
            canvas.drawPath(path, bgPaint)
        }

        fun drawBorder(canvas: Canvas) {
            val w = bounds.width().toFloat()
            val h = bounds.height().toFloat()
            if (w <= 0f || h <= 0f) return
            val inset = borderPaint.strokeWidth / 2f
            val c = (chamferDp * density).coerceAtMost(min(w, h) * 0.25f)
            path.reset()
            path.moveTo(c + inset * 0.4f, inset)
            path.lineTo(w - c - inset * 0.4f, inset)
            path.lineTo(w - inset, c + inset * 0.4f)
            path.lineTo(w - inset, h - c - inset * 0.4f)
            path.lineTo(w - c - inset * 0.4f, h - inset)
            path.lineTo(c + inset * 0.4f, h - inset)
            path.lineTo(inset, h - c - inset * 0.4f)
            path.lineTo(inset, c + inset * 0.4f)
            path.close()
            val sweep = SweepGradient(
                w / 2f, h / 2f,
                intArrayOf(
                    COLOR_RED_ALERT, 0xFF330000.toInt(), COLOR_RED_ALERT, Color.WHITE,
                    COLOR_RED_ALERT, 0xFF330000.toInt(), COLOR_AMBER, COLOR_RED_ALERT
                ),
                floatArrayOf(0f, 0.17f, 0.34f, 0.39f, 0.45f, 0.67f, 0.89f, 1f)
            )
            if (!settled) {
                rotMatrix.setRotate(phase * 360f, w / 2f, h / 2f)
                sweep.setLocalMatrix(rotMatrix)
            }
            borderPaint.shader = sweep
            canvas.drawPath(path, borderPaint)
        }

        override fun draw(canvas: Canvas) {
            drawBackground(canvas)
            drawBorder(canvas)
        }

        override fun setAlpha(alpha: Int) { bgPaint.alpha = alpha }
        override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {}
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    /**
     * 적색경보 속보 카드 내부 자식 뷰(상단 해저드 띠·흰 속보 바·닫기 버튼)를 8각 챔퍼 경계 안으로 정확히 클리핑하는 컨테이너
     */
    private class OctagonClipFrameLayout(
        context: Context,
        private val chamferDp: Float,
        private val borderDrawable: RedAlertOctagonDrawable
    ) : FrameLayout(context) {
        private val clipPath = Path()

        init {
            setWillNotDraw(false)
        }

        private fun rebuildClipPath(w: Float, h: Float) {
            val d = resources.displayMetrics.density
            val c = (chamferDp * d).coerceAtMost(min(w, h) * 0.25f)
            clipPath.reset()
            clipPath.moveTo(c, 0f)
            clipPath.lineTo(w - c, 0f)
            clipPath.lineTo(w, c)
            clipPath.lineTo(w, h - c)
            clipPath.lineTo(w - c, h)
            clipPath.lineTo(c, h)
            clipPath.lineTo(0f, h - c)
            clipPath.lineTo(0f, c)
            clipPath.close()
        }

        override fun dispatchDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w > 0f && h > 0f) {
                rebuildClipPath(w, h)
                borderDrawable.setBounds(0, 0, width, height)
                val save = canvas.save()
                canvas.clipPath(clipPath)
                borderDrawable.drawBackground(canvas)
                super.dispatchDraw(canvas)
                canvas.restoreToCount(save)
                // 배경이 아닌 회전 코닉 테두리 선만 자식 뷰(속보 바/닫기 버튼) 위로 깔끔하게 감싸도록 렌더링
                borderDrawable.drawBorder(canvas)
            } else {
                super.dispatchDraw(canvas)
            }
        }
    }

    /**
     * 움직이는 호박/검정 사선 경고 띠 뷰
     */
    private class HazardTapeView(context: Context, private val calm: Boolean) : View(context) {
        private var phase = 0f
        private val bgPaint = Paint().apply { color = 0xFF140C00.toInt() }
        private val stripePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_AMBER }

        fun updatePhase(p: Float) {
            if (calm) return
            phase = p
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            canvas.drawRect(0f, 0f, w, h, bgPaint)
            val d = resources.displayMetrics.density
            val step = 20f * d
            val shift = if (calm) 0f else (phase * step)
            var x = -step * 2f + shift
            while (x < w + step * 2f) {
                val p = Path().apply {
                    moveTo(x, h)
                    lineTo(x + step * 0.5f, h)
                    lineTo(x + step * 0.5f + h, 0f)
                    lineTo(x + h, 0f)
                    close()
                }
                canvas.drawPath(p, stripePaint)
                x += step
            }
        }
    }

    /**
     * 대형 회전 레이더 + 사이렌 뷰 (인트로 및 적색경보 카드 공용)
     */
    private class RadarSirenView(context: Context, private val calm: Boolean) : View(context) {
        private var phase = 0f
        private var settled = calm
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = 0x55FF2D46
            strokeWidth = 2f
        }
        private val outerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = COLOR_RED_ALERT
            strokeWidth = 4f
        }
        private val sweepPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = COLOR_AMBER
            strokeWidth = 3f
        }
        private val rotMatrix = Matrix()

        fun updatePhase(p: Float) {
            if (settled) return
            phase = p
            invalidate()
        }

        fun enterSettle() {
            settled = true
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            val r = min(cx, cy) * 0.84f
            if (r <= 8f) return

            canvas.drawCircle(cx, cy, r * 0.35f, ringPaint)
            canvas.drawCircle(cx, cy, r * 0.68f, ringPaint)
            canvas.drawCircle(cx, cy, r, outerPaint)

            if (!settled) {
                val sweep = SweepGradient(
                    cx, cy,
                    intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, 0xCCFF2D46.toInt()),
                    floatArrayOf(0f, 0.72f, 1f)
                )
                rotMatrix.setRotate(phase * 360f, cx, cy)
                sweep.setLocalMatrix(rotMatrix)
                sweepPaint.shader = sweep
                canvas.drawCircle(cx, cy, r, sweepPaint)

                wavePaint.alpha = ((1f - phase) * 200).roundToInt().coerceIn(0, 255)
                canvas.drawCircle(cx, cy, r * (1f + phase * 0.2f), wavePaint)
            }

            drawSirenVector(canvas, cx, cy, r * 0.56f, bright = true, amberRays = true)
        }
    }

    /**
     * 세그먼트 시안 신뢰도 게이지 바 (적색경보 속보 카드용)
     */
    private class SegmentedConfidenceBarView(context: Context, private val score: Int) : View(context) {
        private val litPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF38E1FF.toInt() }
        private val dimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1F2B3D.toInt() }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val d = resources.displayMetrics.density
            val segW = 6f * d
            val gap = 3f * d
            val total = (w / (segW + gap)).toInt().coerceAtLeast(1)
            val litLimit = ((score.coerceIn(0, 100) / 100f) * total).roundToInt()
            for (i in 0 until total) {
                val x = i * (segW + gap)
                canvas.drawRect(x, 0f, x + segW, h, if (i < litLimit) litPaint else dimPaint)
            }
        }
    }

    /**
     * 화면 전체 외곽 경보 띠 오버레이 (회전 코닉 외곽 테두리 + 호흡하는 적색 내부 비네팅)
     */
    private class ScreenEdgeBandView(
        context: Context,
        private val glow: Float,
        private val calm: Boolean
    ) : View(context) {
        private var phase = 0f
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rotMatrix = Matrix()

        fun updatePhase(p: Float) {
            if (calm) return
            phase = p
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val d = resources.displayMetrics.density

            // 1) 호흡하는 적색 내부 가장자리 비네팅
            val beat = if (calm) 0.35f else (0.12f + 0.72f * (0.5f + 0.5f * cos(phase * Math.PI * 2.0).toFloat()))
            val vignetteAlpha = (beat * glow * 170f).roundToInt().coerceIn(0, 210)
            val edgeDepth = 42f * d
            val redEdge = Color.argb(vignetteAlpha, 255, 59, 78)

            // Top
            edgePaint.shader = LinearGradient(0f, 0f, 0f, edgeDepth, redEdge, Color.TRANSPARENT, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, w, edgeDepth, edgePaint)
            // Bottom
            edgePaint.shader = LinearGradient(0f, h, 0f, h - edgeDepth, redEdge, Color.TRANSPARENT, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, h - edgeDepth, w, h, edgePaint)
            // Left
            edgePaint.shader = LinearGradient(0f, 0f, edgeDepth, 0f, redEdge, Color.TRANSPARENT, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, edgeDepth, h, edgePaint)
            // Right
            edgePaint.shader = LinearGradient(w, 0f, w - edgeDepth, 0f, redEdge, Color.TRANSPARENT, Shader.TileMode.CLAMP)
            canvas.drawRect(w - edgeDepth, 0f, w, h, edgePaint)

            // 2) 외곽 5dp 회전 코닉 네온 테두리
            val stroke = 5f * d
            borderPaint.strokeWidth = stroke
            borderPaint.alpha = (glow * 255f).roundToInt().coerceIn(40, 255)
            if (calm) {
                borderPaint.shader = null
                borderPaint.color = BannerKind.URGENT.neonColor
            } else {
                val sweep = SweepGradient(
                    w / 2f, h / 2f,
                    intArrayOf(
                        Color.TRANSPARENT, BannerKind.URGENT.neonColor, Color.WHITE,
                        BannerKind.URGENT.neonColor, Color.TRANSPARENT,
                        BannerKind.URGENT.neonColor, Color.WHITE, BannerKind.URGENT.neonColor,
                        Color.TRANSPARENT
                    ),
                    floatArrayOf(0f, 0.20f, 0.26f, 0.32f, 0.50f, 0.70f, 0.76f, 0.82f, 1f)
                )
                rotMatrix.setRotate(phase * 360f, w / 2f, h / 2f)
                sweep.setLocalMatrix(rotMatrix)
                borderPaint.shader = sweep
            }
            val half = stroke / 2f
            canvas.drawRect(half, half, w - half, h - half, borderPaint)
        }
    }

    /**
     * 표준 14dp 대각 챔퍼 배경 드로어블 (CONFIRM / MICRO / UNVERIFIED / HUD 칩)
     */
    private class ChamferCardDrawable(
        private val density: Float,
        private val chamferDp: Float,
        private val neonColor: Int,
        private val subColor: Int,
        private val tintAlpha: Int,
        private val gridShader: BitmapShader?
    ) : Drawable() {

        private val path = Path()
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val tintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (1.3f * density).coerceAtLeast(1.6f)
        }

        override fun draw(canvas: Canvas) {
            val b = bounds
            val w = b.width().toFloat()
            val h = b.height().toFloat()
            if (w <= 0f || h <= 0f) return

            val ch = (chamferDp * density).coerceAtMost(minOf(w, h) * 0.45f)
            path.reset()
            path.moveTo(ch, 0f)
            path.lineTo(w, 0f)
            path.lineTo(w, h - ch)
            path.lineTo(w - ch, h)
            path.lineTo(0f, h)
            path.lineTo(0f, ch)
            path.close()

            fillPaint.shader = RadialGradient(
                w * 0.2f,
                h * 0.2f,
                maxOf(w, h) * 0.9f,
                COLOR_BG_RADIAL,
                COLOR_BG_DEEP,
                Shader.TileMode.CLAMP
            )
            canvas.drawPath(path, fillPaint)

            val tintColor = Color.argb(
                tintAlpha.coerceIn(28, 64),
                Color.red(neonColor),
                Color.green(neonColor),
                Color.blue(neonColor)
            )
            tintPaint.shader = LinearGradient(
                0f, 0f, w * 0.7f, h,
                tintColor,
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP
            )
            canvas.drawPath(path, tintPaint)

            if (gridShader != null) {
                gridPaint.shader = gridShader
                canvas.drawPath(path, gridPaint)
            }

            borderPaint.shader = LinearGradient(
                0f, 0f, w, h,
                intArrayOf(neonColor, subColor, neonColor),
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawPath(path, borderPaint)
        }

        override fun setAlpha(alpha: Int) {
            fillPaint.alpha = alpha
            borderPaint.alpha = alpha
        }

        override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {
            fillPaint.colorFilter = colorFilter
            borderPaint.colorFilter = colorFilter
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    internal fun drawOpticalLensGlyph(
        canvas: Canvas,
        style: String,
        cx: Float,
        cy: Float,
        s: Float,
        fillPaint: Paint,
        strokePaint: Paint,
        path: Path = Path()
    ) {
        when (style) {
            "double_strobe" -> {
                canvas.drawRoundRect(cx - s * 0.92f, cy - s * 0.85f, cx - s * 0.18f, cy + s * 0.85f, s * 0.16f, s * 0.16f, strokePaint)
                canvas.drawRoundRect(cx + s * 0.18f, cy - s * 0.85f, cx + s * 0.92f, cy + s * 0.85f, s * 0.16f, s * 0.16f, strokePaint)
                canvas.drawRoundRect(cx - s * 0.92f, cy - s * 0.85f, cx - s * 0.18f, cy + s * 0.85f, s * 0.16f, s * 0.16f, fillPaint)
                canvas.drawRoundRect(cx + s * 0.18f, cy - s * 0.85f, cx + s * 0.92f, cy + s * 0.85f, s * 0.16f, s * 0.16f, fillPaint)
            }
            "linear" -> {
                canvas.drawRoundRect(cx - s * 1.15f, cy - s * 0.34f, cx + s * 1.15f, cy + s * 0.34f, s * 0.2f, s * 0.2f, strokePaint)
                canvas.drawRoundRect(cx - s * 1.15f, cy - s * 0.34f, cx + s * 1.15f, cy + s * 0.34f, s * 0.2f, s * 0.2f, fillPaint)
            }
            "beacon" -> {
                canvas.drawCircle(cx, cy - s * 0.12f, s * 0.62f, strokePaint)
                canvas.drawRect(cx - s * 0.84f, cy + s * 0.42f, cx + s * 0.84f, cy + s * 0.88f, strokePaint)
                canvas.drawCircle(cx, cy - s * 0.12f, s * 0.62f, fillPaint)
                canvas.drawRect(cx - s * 0.84f, cy + s * 0.42f, cx + s * 0.84f, cy + s * 0.88f, fillPaint)
            }
            "chevron" -> {
                path.reset()
                path.moveTo(cx - s * 0.72f, cy - s * 0.78f)
                path.lineTo(cx + s * 0.08f, cy)
                path.lineTo(cx - s * 0.72f, cy + s * 0.78f)
                path.lineTo(cx - s * 0.2f, cy + s * 0.78f)
                path.lineTo(cx + s * 0.72f, cy)
                path.lineTo(cx - s * 0.2f, cy - s * 0.78f)
                path.close()
                canvas.drawPath(path, strokePaint)
                canvas.drawPath(path, fillPaint)
            }
            "octagon" -> {
                val k = s * 0.42f
                path.reset()
                path.moveTo(cx - k, cy - s); path.lineTo(cx + k, cy - s)
                path.lineTo(cx + s, cy - k); path.lineTo(cx + s, cy + k)
                path.lineTo(cx + k, cy + s); path.lineTo(cx - k, cy + s)
                path.lineTo(cx - s, cy + k); path.lineTo(cx - s, cy - k)
                path.close()
                canvas.drawPath(path, strokePaint)
                canvas.drawPath(path, fillPaint)
            }
            "diamond" -> {
                path.reset()
                path.moveTo(cx, cy - s); path.lineTo(cx + s, cy)
                path.lineTo(cx, cy + s); path.lineTo(cx - s, cy)
                path.close()
                canvas.drawPath(path, strokePaint)
                canvas.drawPath(path, fillPaint)
            }
            "biohazard", "radiation" -> {
                for (a in 0 until 3) {
                    val rad = Math.toRadians((a * 120 - 90).toDouble())
                    val px = cx + (cos(rad) * s * 0.46f).toFloat()
                    val py = cy + (sin(rad) * s * 0.46f).toFloat()
                    canvas.drawCircle(px, py, s * 0.36f, strokePaint)
                    canvas.drawCircle(px, py, s * 0.36f, fillPaint)
                }
                val prevStyle = strokePaint.style
                strokePaint.style = Paint.Style.FILL
                canvas.drawCircle(cx, cy, s * 0.24f, strokePaint)
                strokePaint.style = prevStyle
            }
            "siren" -> {
                path.reset()
                path.moveTo(cx - s * 0.8f, cy + s * 0.55f)
                path.lineTo(cx - s * 0.42f, cy - s * 0.72f)
                path.lineTo(cx + s * 0.42f, cy - s * 0.72f)
                path.lineTo(cx + s * 0.8f, cy + s * 0.55f)
                path.close()
                canvas.drawPath(path, strokePaint)
                canvas.drawRect(cx - s, cy + s * 0.55f, cx + s, cy + s * 0.88f, strokePaint)
                canvas.drawPath(path, fillPaint)
                canvas.drawRect(cx - s, cy + s * 0.55f, cx + s, cy + s * 0.88f, fillPaint)
            }
            "bell" -> {
                canvas.drawCircle(cx, cy - s * 0.2f, s * 0.55f, strokePaint)
                canvas.drawRect(cx - s * 0.75f, cy - s * 0.1f, cx + s * 0.75f, cy + s * 0.62f, strokePaint)
                canvas.drawCircle(cx, cy + s * 0.75f, s * 0.22f, strokePaint)
                canvas.drawCircle(cx, cy - s * 0.2f, s * 0.55f, fillPaint)
                canvas.drawRect(cx - s * 0.75f, cy - s * 0.1f, cx + s * 0.75f, cy + s * 0.62f, fillPaint)
                canvas.drawCircle(cx, cy + s * 0.75f, s * 0.22f, fillPaint)
            }
            "protocol" -> {
                canvas.drawCircle(cx, cy, s * 0.88f, strokePaint)
                canvas.drawCircle(cx, cy, s * 0.88f, fillPaint)
                val prevStyle = strokePaint.style
                strokePaint.style = Paint.Style.FILL
                canvas.drawRect(cx - s * 0.16f, cy - s * 0.52f, cx + s * 0.16f, cy + s * 0.18f, strokePaint)
                canvas.drawCircle(cx, cy + s * 0.44f, s * 0.16f, strokePaint)
                strokePaint.style = prevStyle
            }
            "lockdown" -> {
                canvas.drawCircle(cx, cy, s * 0.82f, strokePaint)
                canvas.drawCircle(cx, cy, s * 0.82f, fillPaint)
                val prevW = strokePaint.strokeWidth
                strokePaint.strokeWidth = (s * 0.34f).coerceAtLeast(2f)
                canvas.drawLine(cx - s * 0.56f, cy - s * 0.56f, cx + s * 0.56f, cy + s * 0.56f, strokePaint)
                strokePaint.strokeWidth = prevW
            }
            "dispatch" -> {
                canvas.drawRect(cx - s * 0.24f, cy - s * 0.88f, cx + s * 0.24f, cy + s * 0.88f, strokePaint)
                canvas.drawRect(cx - s * 0.88f, cy - s * 0.24f, cx + s * 0.88f, cy + s * 0.24f, strokePaint)
                canvas.drawRect(cx - s * 0.24f, cy - s * 0.88f, cx + s * 0.24f, cy + s * 0.88f, fillPaint)
                canvas.drawRect(cx - s * 0.88f, cy - s * 0.24f, cx + s * 0.88f, cy + s * 0.24f, fillPaint)
            }
            "voltage" -> {
                path.reset()
                path.moveTo(cx + s * 0.18f, cy - s)
                path.lineTo(cx - s * 0.58f, cy + s * 0.08f)
                path.lineTo(cx + s * 0.06f, cy + s * 0.08f)
                path.lineTo(cx - s * 0.18f, cy + s)
                path.lineTo(cx + s * 0.58f, cy - s * 0.08f)
                path.lineTo(cx - s * 0.06f, cy - s * 0.08f)
                path.close()
                canvas.drawPath(path, strokePaint)
                canvas.drawPath(path, fillPaint)
            }
            "shield" -> {
                path.reset()
                path.moveTo(cx, cy - s)
                path.lineTo(cx + s * 0.85f, cy - s * 0.55f)
                path.lineTo(cx + s * 0.65f, cy + s * 0.35f)
                path.lineTo(cx, cy + s)
                path.lineTo(cx - s * 0.65f, cy + s * 0.35f)
                path.lineTo(cx - s * 0.85f, cy - s * 0.55f)
                path.close()
                canvas.drawPath(path, strokePaint)
                canvas.drawPath(path, fillPaint)
            }
            else -> { // triangle
                path.reset()
                path.moveTo(cx, cy - s)
                path.lineTo(cx + s * 0.96f, cy + s * 0.84f)
                path.lineTo(cx - s * 0.96f, cy + s * 0.84f)
                path.close()
                canvas.drawPath(path, strokePaint)
                canvas.drawPath(path, fillPaint)
            }
        }
    }

    /**
     * 갤럭시 Z 폴드5 실기기 네이티브 8모듈 광학 LED 바
     * (18종 발광 패턴 · 4종 프레임 모드 · 9종 프레임 색 · 16종 단색 경보 렌즈 · 4x3 도트 매트릭스 · 다층 방사형 네온 블룸)
     */
    internal class OpticalLightbarView(
        context: Context,
        private var config: UrgentVisualConfig,
        private var calm: Boolean
    ) : View(context) {
        private var phase = 0f
        private var settled = false
        private val housingPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val bloomPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val bezelGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val bezelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val septumPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val cellPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val cellStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val socketPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = 0xFF04070C.toInt()
        }
        private val dotCoronaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val dotCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val stripePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val emblemPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.WHITE
        }
        private val emblemStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = 0xDD04060B.toInt()
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }
        private val boltPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = 0xFFCBD5E1.toInt()
        }
        private val rectF = RectF()
        private val modRect = RectF()
        private val stripePath = Path()
        private val shapePath = Path()

        fun updateConfig(newConfig: UrgentVisualConfig, newCalm: Boolean) {
            config = newConfig
            calm = newCalm
            invalidate()
        }

        fun updatePhase(p: Float) {
            if (calm || settled) return
            val speedMult = when (config.opticalStrobeSpeed) {
                "slow" -> 0.55f
                "normal" -> 0.85f
                "hyper" -> 1.65f
                else -> 1.15f
            }
            phase = (p * speedMult) % 100f
            invalidate()
        }

        fun enterSettle() {
            settled = true
            invalidate()
        }

        private fun isYellowColor(colorInt: Int): Boolean {
            val r = Color.red(colorInt)
            val g = Color.green(colorInt)
            val b = Color.blue(colorInt)
            return r >= 190 && g >= 140 && b <= 125
        }

        private fun boostSaturation(colorInt: Int, satPct: Int): Int {
            if (satPct <= 105) return colorInt
            val hsv = FloatArray(3)
            Color.colorToHSV(colorInt, hsv)
            val factor = (satPct / 120f).coerceIn(1f, 1.6f)
            hsv[1] = (hsv[1] * factor).coerceIn(0f, 1f)
            return Color.HSVToColor(Color.alpha(colorInt), hsv)
        }

        private fun cycleColor(t: Float): Int {
            val palette = intArrayOf(
                0xFFFF1428.toInt(),
                0xFFFFC400.toInt(),
                0xFF18FF6D.toInt(),
                0xFF00E5FF.toInt(),
                0xFFC42BFF.toInt()
            )
            return palette[((t * palette.size).toInt().mod(palette.size))]
        }

        private fun frameColorPair(): Pair<Int, Int> = when (config.opticalFrameColor) {
            "amber" -> 0xFFFFC400.toInt() to 0xFFFFC400.toInt()
            "cyan" -> 0xFF00E5FF.toInt() to 0xFF00E5FF.toInt()
            "blue" -> 0xFF1F7BFF.toInt() to 0xFF1F7BFF.toInt()
            "emerald" -> 0xFF18FF6D.toInt() to 0xFF18FF6D.toInt()
            "purple" -> 0xFFC42BFF.toInt() to 0xFFC42BFF.toInt()
            "white" -> 0xFFFFFFFF.toInt() to 0xFFFFFFFF.toInt()
            "rb_split" -> 0xFFFF1428.toInt() to 0xFF1F7BFF.toInt()
            "auto" -> {
                val left = moduleBaseColor(0)
                val right = moduleBaseColor(7)
                left to right
            }
            else -> 0xFFFF2438.toInt() to 0xFFFF2438.toInt()
        }

        private fun moduleBaseColor(idx: Int): Int {
            val raw = when {
                config.opticalFrameMode == "frame_white_cells" -> 0xFFFFFFFF.toInt()
                config.opticalPreset == "localizer" -> when (idx) {
                    3, 4 -> 0xFFFFFFFF.toInt()
                    2, 5 -> 0xFF00F0FF.toInt()
                    else -> 0xFFFF1428.toInt()
                }
                config.opticalPreset == "searchlight" -> 0xFFFFC400.toInt()
                config.opticalPreset == "four_hazard" || config.opticalPattern == "alt_4color" -> when (idx % 4) {
                    0 -> 0xFFFF1428.toInt()
                    1 -> 0xFFFFC400.toInt()
                    2 -> 0xFF00F0FF.toInt()
                    else -> 0xFF1F7BFF.toInt()
                }
                config.opticalPreset == "laser_scan" -> 0xFF00F0FF.toInt()
                config.opticalPreset == "steady_all" -> if (idx % 2 == 0) 0xFFFF1428.toInt() else 0xFFFF9800.toInt()
                else -> if (idx < 4) 0xFFFF1428.toInt() else 0xFF1F7BFF.toInt()
            }
            return boostSaturation(raw, config.opticalSaturationPct)
        }

        private fun moduleIntensity(idx: Int): Float {
            if (calm || settled) return 0.78f
            val pat = config.opticalPattern.ifBlank { config.opticalPreset }
            val step = ((phase * 8f).toInt()).mod(8)
            val tick = (phase * 6f).toInt()
            return when (pat) {
                "steady_all", "solid_hold" -> 0.96f
                "all_flash" -> if (tick % 2 == 0) 1.0f else 0.14f
                "odd_even" -> if ((idx % 2 == 0) == (tick % 2 == 0)) 1.0f else 0.16f
                "lr_split", "lr_full", "police_rb" -> {
                    val leftOn = (tick % 2) == 0
                    if ((idx < 4) == leftOn) 1.0f else 0.18f
                }
                "police_chase" -> {
                    val g = tick.mod(4)
                    if (idx / 2 == g) 1.0f else 0.16f
                }
                "seq_run" -> if (idx == step) 1.0f else 0.16f
                "laser_scan", "bounce" -> {
                    val p = (phase * 14f).toInt().mod(14)
                    val target = if (p < 8) p else 14 - p
                    val dist = abs(idx - target)
                    when (dist) {
                        0 -> 1.0f
                        1 -> 0.55f
                        else -> 0.14f
                    }
                }
                "double_split" -> {
                    val d1 = abs(idx - 1.5f)
                    val d2 = abs(idx - 5.5f)
                    val w = (phase * 4f) % 2.2f
                    if (abs(d1 - w) < 0.85f || abs(d2 - w) < 0.85f) 1.0f else 0.18f
                }
                "edge_in" -> {
                    val dist = 3.5f - abs(idx - 3.5f)
                    val w = (phase * 4f) % 4f
                    if (abs(dist - w) < 1.15f) 1.0f else 0.16f
                }
                "localizer", "center_blast" -> {
                    val dist = abs(idx - 3.5f)
                    val w = (phase * 4f) % 4f
                    if (abs(dist - w) < 1.15f) 1.0f else 0.16f
                }
                "tactical_3" -> {
                    val burst = tick.mod(6)
                    if (burst < 3) if (idx < 4 && tick % 2 == 0 || idx >= 4 && tick % 2 == 1) 1.0f else 0.22f else 0.14f
                }
                "quad_slam" -> {
                    val q = tick.mod(2)
                    if ((idx in 0..1 || idx in 4..5) == (q == 0)) 1.0f else 0.18f
                }
                "alt_4color", "four_hazard" -> if ((idx % 4) == (step % 4)) 1.0f else 0.25f
                "searchlight" -> {
                    val sweep = step % 4
                    if ((idx % 4) == sweep || (7 - idx) % 4 == sweep) 1.0f else 0.30f
                }
                else -> {
                    val leftOn = (tick % 2) == 0
                    if ((idx < 4) == leftOn) 1.0f else 0.18f
                }
            }
        }

        private fun resolveLensColor(baseColor: Int): Int = when (config.opticalLensColor) {
            "white" -> 0xFFFFFFFF.toInt()
            "red" -> 0xFFFF2A3D.toInt()
            "amber" -> 0xFFFFC400.toInt()
            "cyan" -> 0xFF00F0FF.toInt()
            "green" -> 0xFF18FF6D.toInt()
            "purple" -> 0xFFC42BFF.toInt()
            "cycle" -> cycleColor(phase * 0.4f)
            else -> if (Color.luminance(baseColor) > 0.7f) 0xFF06090E.toInt() else Color.WHITE
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val d = resources.displayMetrics.density
            val insetY = 4f * d
            val insetX = 3f * d
            val barLeft = insetX
            val barTop = insetY
            val barRight = w - insetX
            val barBottom = h - insetY
            val barW = (barRight - barLeft).coerceAtLeast(16f)
            val barH = (barBottom - barTop).coerceAtLeast(16f)
            val radius = 7f * d
            val glowFactor = (config.opticalGlowPct / 140f).coerceIn(0.45f, 1.7f)
            val brightFactor = (config.opticalBrightnessPct.coerceIn(50, 200) / 130f)
            val isFrameOnly = config.opticalFrameMode == "frame_only"

            // 1) 다크 메탈릭 하우징
            housingPaint.shader = LinearGradient(
                0f, barTop, 0f, barBottom,
                intArrayOf(0xFF141C2B.toInt(), 0xFF04070D.toInt()),
                null,
                Shader.TileMode.CLAMP
            )
            rectF.set(barLeft, barTop, barRight, barBottom)
            canvas.drawRoundRect(rectF, radius, radius, housingPaint)

            val padX = 7f * d
            val padY = 5f * d
            val gap = 3.2f * d
            val availW = (barW - padX * 2f - gap * 7f).coerceAtLeast(16f)
            val modW = availW / 8f
            val modH = (barH - padY * 2f).coerceAtLeast(8f)

            // 2) 활성 모듈 방사형 네온 블룸 (선명한 원색 유지 · 화이트아웃 제거)
            for (idx in 0 until 8) {
                val enabled = !isFrameOnly && ((config.opticalModuleMask shr idx) and 1) == 1
                if (!enabled) continue
                val left = barLeft + padX + idx * (modW + gap)
                val cx = left + modW * 0.5f
                val cy = barTop + padY + modH * 0.5f
                val baseColor = when (config.opticalCellFillMode) {
                    "cycle" -> cycleColor(phase * 0.5f + idx * 0.12f)
                    else -> moduleBaseColor(idx)
                }
                val rawLevel = (moduleIntensity(idx) * brightFactor).coerceIn(0.10f, 1.15f)
                if (rawLevel > 0.25f) {
                    val haloR = max(modW, modH) * (0.85f * glowFactor).coerceIn(0.55f, 1.35f)
                    val haloAlpha = (rawLevel * 110f * glowFactor).roundToInt().coerceIn(18, 165)
                    val haloMid = Color.argb(haloAlpha, Color.red(baseColor), Color.green(baseColor), Color.blue(baseColor))
                    val haloSoft = Color.argb(haloAlpha / 3, Color.red(baseColor), Color.green(baseColor), Color.blue(baseColor))
                    bloomPaint.shader = RadialGradient(
                        cx, cy, haloR,
                        intArrayOf(haloMid, haloSoft, Color.TRANSPARENT),
                        floatArrayOf(0f, 0.55f, 1f),
                        Shader.TileMode.CLAMP
                    )
                    canvas.drawCircle(cx, cy, haloR, bloomPaint)
                }
            }
            bloomPaint.shader = null

            // 3) 외곽 하우징 프레임 발광 (하우징 프레임 발광 기능 유지 + 7개 모듈 간 격벽 발광)
            if (config.opticalFrameMode != "frame_off") {
                val (fcL, fcR) = frameColorPair()
                val glowFcL = Color.argb(110, Color.red(fcL), Color.green(fcL), Color.blue(fcL))
                val glowFcR = Color.argb(110, Color.red(fcR), Color.green(fcR), Color.blue(fcR))
                bezelGlowPaint.strokeWidth = (4.2f * d * glowFactor).coerceIn(2.5f * d, 6.2f * d)
                bezelGlowPaint.shader = LinearGradient(barLeft, 0f, barRight, 0f, glowFcL, glowFcR, Shader.TileMode.CLAMP)
                rectF.set(barLeft + 1f * d, barTop + 1f * d, barRight - 1f * d, barBottom - 1f * d)
                canvas.drawRoundRect(rectF, radius, radius, bezelGlowPaint)
                bezelGlowPaint.shader = null

                bezelPaint.strokeWidth = (1.6f * d * glowFactor.coerceAtMost(1.25f)).coerceIn(1.2f * d, 2.5f * d)
                bezelPaint.shader = LinearGradient(barLeft, 0f, barRight, 0f, fcL, fcR, Shader.TileMode.CLAMP)
                rectF.set(barLeft + 1f * d, barTop + 1f * d, barRight - 1f * d, barBottom - 1f * d)
                canvas.drawRoundRect(rectF, radius, radius, bezelPaint)
                bezelPaint.shader = null

                // 모듈 M1~M8 사이 하우징 프레임 격벽 7개 발광
                septumPaint.strokeWidth = (1.1f * d).coerceAtLeast(1f)
                for (sep in 0 until 7) {
                    val sepX = barLeft + padX + (sep + 1) * modW + sep * gap + gap * 0.5f
                    val useRight = sep >= 4
                    val sepBase = if (useRight) fcR else fcL
                    septumPaint.color = Color.argb(175, Color.red(sepBase), Color.green(sepBase), Color.blue(sepBase))
                    canvas.drawLine(sepX, barTop + 4f * d, sepX, barBottom - 4f * d, septumPaint)
                }
            }

            // 모서리 육각 볼트 4개
            val bOffX = barLeft + 4f * d
            val bOffR = barRight - 4f * d
            val bOffT = barTop + 4f * d
            val bOffB = barBottom - 4f * d
            val bRad = 1.25f * d
            canvas.drawCircle(bOffX, bOffT, bRad, boltPaint)
            canvas.drawCircle(bOffR, bOffT, bRad, boltPaint)
            canvas.drawCircle(bOffX, bOffB, bRad, boltPaint)
            canvas.drawCircle(bOffR, bOffB, bRad, boltPaint)

            // 4) 균일 크기·선명한 색표현 M1~M8 광학 모듈 8개
            for (idx in 0 until 8) {
                val enabled = !isFrameOnly && ((config.opticalModuleMask shr idx) and 1) == 1
                val left = barLeft + padX + idx * (modW + gap)
                modRect.set(left, barTop + padY, left + modW, barTop + padY + modH)

                val baseColor = when (config.opticalCellFillMode) {
                    "cycle" -> cycleColor(phase * 0.5f + idx * 0.12f)
                    else -> moduleBaseColor(idx)
                }
                val rawLevel = if (enabled) (moduleIntensity(idx) * brightFactor).coerceIn(0.10f, 1.25f) else 0.05f
                val levelClamped = rawLevel.coerceIn(0.05f, 1.0f)

                // 네모칸 내부 발광 모드 (과도한 백색 워시아웃 없이 원색 깊이 보존)
                if (enabled && config.opticalCellFillMode != "border_only" && config.opticalCellFillMode != "off") {
                    val topA = (levelClamped * 195f * glowFactor.coerceAtMost(1.15f)).roundToInt().coerceIn(22, 232)
                    val botA = (topA * 0.56f).roundToInt().coerceIn(14, 175)
                    val cTop = Color.argb(topA, Color.red(baseColor), Color.green(baseColor), Color.blue(baseColor))
                    val cBot = Color.argb(botA, Color.red(baseColor), Color.green(baseColor), Color.blue(baseColor))
                    cellPaint.shader = LinearGradient(modRect.left, modRect.top, modRect.left, modRect.bottom, cTop, cBot, Shader.TileMode.CLAMP)
                    canvas.drawRoundRect(modRect, 3.5f * d, 3.5f * d, cellPaint)
                    cellPaint.shader = null
                } else {
                    cellPaint.color = 0xFF060B14.toInt()
                    canvas.drawRoundRect(modRect, 3.5f * d, 3.5f * d, cellPaint)
                }

                // 황색 광원 자동 빗금 또는 4색 빗금 경고무늬
                val showStripe = enabled && rawLevel > 0.25f &&
                    (config.opticalPreset == "four_hazard" || (config.opticalHazardStripe && isYellowColor(baseColor)))
                if (showStripe) {
                    canvas.save()
                    stripePath.reset()
                    stripePath.addRoundRect(modRect, 3.5f * d, 3.5f * d, Path.Direction.CW)
                    canvas.clipPath(stripePath)
                    stripePaint.color = 0xAA06080D.toInt()
                    stripePaint.strokeWidth = 2.0f * d
                    var sx = modRect.left - modH
                    while (sx < modRect.right + modH) {
                        canvas.drawLine(sx, modRect.bottom, sx + modH * 0.75f, modRect.top, stripePaint)
                        sx += 5.2f * d
                    }
                    canvas.restore()
                }

                // 4x3 원형 LED 알갱이 매트릭스 (어두운 반사컵 소켓 + 고채도 원색 돔 + 초정밀 흰 핫코어)
                val dotGain = when (config.opticalDotMatrix) {
                    "off" -> 0f
                    "subtle" -> 0.45f
                    "strobe" -> if (((phase * 12f).toInt() + idx) % 2 == 0) 1.0f else 0.14f
                    "pulse" -> 0.32f + 0.68f * abs(sin(phase * 3.14f + idx * 0.6f))
                    "beat" -> 0.24f + 0.76f * abs(sin(phase * 6.28f))
                    else -> 1.0f
                }
                val dotStepX = modW / 5f
                val dotStepY = modH / 4f
                val dotRadius = min(dotStepX, dotStepY) * 0.35f

                // (a) 12구 어두운 반사컵 소켓 항상 정교하게 배치 (입체감 복구)
                if (config.opticalDotMatrix != "off") {
                    for (row in 1..3) {
                        val cy = modRect.top + row * dotStepY
                        for (col in 1..4) {
                            val cx = modRect.left + col * dotStepX
                            canvas.drawCircle(cx, cy, dotRadius * 1.15f, socketPaint)
                        }
                    }
                }

                // (b) 고채도 원형 LED 알갱이 발광 + 중심 초소형 흰 필라멘트 코어
                if (enabled && dotGain > 0f) {
                    val coronaAlpha = (levelClamped * dotGain * 68f * glowFactor.coerceAtMost(1.3f)).roundToInt().coerceIn(8, 110)
                    dotCoronaPaint.color = Color.argb(
                        coronaAlpha,
                        Color.red(baseColor),
                        Color.green(baseColor),
                        Color.blue(baseColor)
                    )
                    val dotAlpha = (levelClamped * dotGain * 255f).roundToInt().coerceIn(32, 255)
                    dotPaint.color = Color.argb(
                        dotAlpha,
                        Color.red(baseColor),
                        Color.green(baseColor),
                        Color.blue(baseColor)
                    )
                    val coreAlpha = ((rawLevel * dotGain * 245f).roundToInt()).coerceIn(0, 255)
                    dotCorePaint.color = Color.argb(coreAlpha, 255, 255, 255)

                    for (row in 1..3) {
                        val cy = modRect.top + row * dotStepY
                        for (col in 1..4) {
                            val cx = modRect.left + col * dotStepX
                            canvas.drawCircle(cx, cy, dotRadius * 1.42f, dotCoronaPaint)
                            canvas.drawCircle(cx, cy, dotRadius * 0.90f, dotPaint)
                            if (rawLevel > 0.34f && dotGain > 0.38f) {
                                canvas.drawCircle(cx, cy, dotRadius * 0.30f, dotCorePaint)
                            }
                        }
                    }
                }

                // 16종 광학 모듈 단색 경보 렌즈
                val lensPulse = when (config.opticalLensStrobe) {
                    "indep" -> if (((phase * 10f).toInt() + idx) % 2 == 0) 1f else 0.2f
                    "breath" -> 0.35f + 0.65f * abs(sin(phase * 2.5f))
                    "alt" -> if ((idx % 2 == 0) == ((phase * 6f).toInt() % 2 == 0)) 1f else 0.15f
                    "solid" -> 1f
                    else -> levelClamped
                }
                if (enabled && config.opticalLensEnabled && lensPulse >= 0.35f) {
                    val cx = modRect.centerX()
                    val cy = modRect.centerY()
                    val s = min(modW, modH) * 0.29f
                    emblemPaint.color = resolveLensColor(baseColor)
                    emblemPaint.alpha = (lensPulse * 245f).roundToInt().coerceIn(95, 255)
                    emblemStrokePaint.strokeWidth = 1.1f * d
                    drawOpticalLensGlyph(canvas, config.opticalLensStyle, cx, cy, s, emblemPaint, emblemStrokePaint, shapePath)
                }

                // 모듈 테두리
                val borderAlpha = when {
                    config.opticalCellFillMode == "border_only" && enabled -> (levelClamped * 255f).roundToInt().coerceIn(130, 255)
                    enabled && rawLevel > 0.35f -> 225
                    else -> 80
                }
                cellStrokePaint.strokeWidth = if (config.opticalCellFillMode == "border_only") 1.6f * d else 1.0f * d
                cellStrokePaint.color = Color.argb(
                    borderAlpha,
                    Color.red(baseColor),
                    Color.green(baseColor),
                    Color.blue(baseColor)
                )
                canvas.drawRoundRect(modRect, 3.5f * d, 3.5f * d, cellStrokePaint)
            }
        }
    }

    /**
     * 광학 바 아래로 떨어지는 적색 스포트라이트 콘 (시뮬레이터 qac-loc-price-cone 1:1)
     */
    private class SpotlightConeView(context: Context) : View(context) {
        private val conePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            conePaint.shader = RadialGradient(
                w * 0.5f,
                h * 0.24f,
                maxOf(w * 0.52f, h),
                intArrayOf(0x3DFF2438.toInt(), 0x1AFF2438.toInt(), Color.TRANSPARENT),
                floatArrayOf(0f, 0.48f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, w, h, conePaint)
        }
    }

    /**
     * 실시간 오디오 파형 스트립 배경 (상하 적색 1dp 라인 + 반투명 검정)
     */
    private class WaveformStripBgDrawable(private val density: Float) : Drawable() {
        private val bgPaint = Paint().apply { color = 0xEA050910.toInt() }
        private val linePaint = Paint().apply {
            color = 0x66FF2A3D.toInt()
            strokeWidth = (1f * density).coerceAtLeast(1f)
        }
        override fun draw(canvas: Canvas) {
            val w = bounds.width().toFloat()
            val h = bounds.height().toFloat()
            if (w <= 0f || h <= 0f) return
            canvas.drawRect(0f, 0f, w, h, bgPaint)
            canvas.drawLine(0f, 0f, w, 0f, linePaint)
            canvas.drawLine(0f, h - linePaint.strokeWidth, w, h - linePaint.strokeWidth, linePaint)
        }
        override fun setAlpha(alpha: Int) { bgPaint.alpha = alpha }
        override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {}
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    /**
     * 실시간 적색 파형 오실로스코프 뷰 (LiveWaveformStrip 1:1)
     */
    private class WaveformStripView(context: Context, private val calm: Boolean) : View(context) {
        private var phase = 0f
        private var settled = calm
        private val path = Path()
        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = 0x55FF2A3D.toInt()
        }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        fun updatePhase(p: Float) {
            if (settled) return
            phase = p
            invalidate()
        }

        fun enterSettle() {
            settled = true
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 8f || h <= 4f) return
            val d = resources.displayMetrics.density
            val amp = if (settled) h * 0.06f else h * 0.36f
            val midY = h / 2f
            val cyc = 5.5f
            val sp = phase * Math.PI.toFloat() * 4f

            path.reset()
            val steps = 36
            for (i in 0..steps) {
                val frac = i.toFloat() / steps.toFloat()
                val x = frac * w
                val wave = tanh(2.4f * sin(frac * cyc * 6.283f + sp))
                val y = midY - wave * amp
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }

            if (!settled) {
                glowPaint.strokeWidth = 3.8f * d
                canvas.drawPath(path, glowPaint)
            }
            strokePaint.color = if (settled) 0xFF552028.toInt() else 0xFFFF4A5C.toInt()
            strokePaint.strokeWidth = 1.6f * d
            canvas.drawPath(path, strokePaint)
        }
    }
}
