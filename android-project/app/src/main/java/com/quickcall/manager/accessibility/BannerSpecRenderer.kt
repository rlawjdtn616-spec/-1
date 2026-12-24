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
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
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
            "triangle" to "삼각경고",
            "beacon" to "경광비콘",
            "linear" to "리니어",
            "chevron" to "대피화살",
            "octagon" to "긴급정지",
            "diamond" to "마름모",
            "biohazard" to "생체위험",
            "double_strobe" to "더블섬광",
            "siren" to "사이렌",
            "radiation" to "방사능",
            "bell" to "경보종",
            "protocol" to "프로토콜",
            "lockdown" to "격리봉쇄",
            "dispatch" to "긴급출동",
            "voltage" to "고압위험",
            "shield" to "방호안전"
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

        // 외곽 래퍼 (드롭 글로우 후광 + 4모서리 회전 프레넬 비콘이 클리핑되지 않도록 패딩 확보)
        val wrapPadH = if (m.isNarrow) 8 else 10
        val wrapPadTop = if (m.isNarrow) 9 else 11
        val wrapPadBot = if (m.isNarrow) 7 else 9
        val wrapper = FrameLayout(context).apply {
            clipChildren = false
            clipToPadding = false
            setPadding(
                (wrapPadH * d).roundToInt(),
                (wrapPadTop * d).roundToInt(),
                (wrapPadH * d).roundToInt(),
                (wrapPadBot * d).roundToInt()
            )
            if (onTapDismiss != null) {
                isClickable = true
                setOnClickListener { onTapDismiss() }
            }
        }

        // 외곽 방사형 적색 앰비언트 드롭 글로우 후광 (.qac-u-wrap::before)
        val urgentHaloView = OuterGlowHaloView(
            context = context,
            haloColor = BannerKind.URGENT.neonColor,
            calm = calm
        ).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            ).apply {
                leftMargin = (-wrapPadH * d).roundToInt()
                rightMargin = (-wrapPadH * d).roundToInt()
                topMargin = (-wrapPadTop * d).roundToInt()
                bottomMargin = (-wrapPadBot * d).roundToInt()
            }
        }
        wrapper.addView(urgentHaloView)

        // 애니메이션 배경 드로어블 (회전 코닉 테두리 + CRT 스캔라인 + 앰버 코너 브래킷 + 대각 스윕 + 하단 해저드 띠)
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

        // 1) 최상단 8모듈 광학 LED 라이트 바 (아나모픽 십자가 플레어 + 외곽 네온 블룸 여백 확보)
        val opticalBar = if (config.opticalBarEnabled) {
            val barH = ((if (m.isNarrow) 56 else if (m.isWide) 68 else 62) * d).roundToInt()
            OpticalLightbarView(context, config, calm).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    barH
                ).apply {
                    bottomMargin = ((if (m.isNarrow) 5 else 7) * d).roundToInt()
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
            setPadding((14 * d).roundToInt(), (2 * d).roundToInt(), (14 * d).roundToInt(), (2 * d).roundToInt())
            background = android.graphics.drawable.GradientDrawable().apply {
                gradientType = android.graphics.drawable.GradientDrawable.RADIAL_GRADIENT
                gradientRadius = 72f * d
                colors = intArrayOf(0x48FF2A3D, 0x18FF2A3D, Color.TRANSPARENT)
            }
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
            setShadowLayer(12f, 0f, 0f, if (targetPrice > 0) 0xCCFF2A3D.toInt() else 0xAAFFB020.toInt())
            maxLines = 1
            includeFontPadding = false
            letterSpacing = -0.01f
            if (targetPrice > 0) {
                addOnLayoutChangeListener { v, _, top, _, bottom, _, _, _, _ ->
                    val h = (bottom - top).toFloat()
                    if (h > 4f && v is TextView) {
                        v.paint.shader = LinearGradient(
                            0f, 0f, 0f, h,
                            intArrayOf(0xFFFFFFFF.toInt(), 0xFFFFECEF.toInt(), 0xFFFFBAC2.toInt()),
                            floatArrayOf(0f, 0.56f, 1f),
                            Shader.TileMode.CLAMP
                        )
                        v.invalidate()
                    }
                }
            }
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

        // 미세 페이딩 수평 헤어라인 구분선 (텔레메트리 계기판 질서감)
        val metaHairline = View(context).apply {
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Color.TRANSPARENT, 0x38FFFFFF, 0x52FF4A5C, 0x38FFFFFF, Color.TRANSPARENT)
            )
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (0.8f * d).roundToInt().coerceAtLeast(1)
            ).apply {
                topMargin = (5 * d).roundToInt()
                bottomMargin = (3 * d).roundToInt()
            }
        }
        bodyCol.addView(metaHairline)

        // 5) 수신 시각(RX) / 오더 ID / 중복 차단 Row (잘림 방지)
        val rxRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((3 * d).roundToInt(), (2 * d).roundToInt(), (3 * d).roundToInt(), 0)
        }
        val rxTv = TextView(context).apply {
            text = "RX $rxTimeText"
            typeface = Typeface.MONOSPACE
            setHudSp(9.2f)
            letterSpacing = 0.04f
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
            letterSpacing = 0.04f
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

        // 4모서리 회전 프레넬 경광 비콘 오버레이 (.qac-bkc)
        val cornerFlashView = CornerFlashOverlayView(context, calm).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            ).apply {
                leftMargin = (-wrapPadH * d).roundToInt()
                rightMargin = (-wrapPadH * d).roundToInt()
                topMargin = (-wrapPadTop * d).roundToInt()
                bottomMargin = (-wrapPadBot * d).roundToInt()
            }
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
                    urgentHaloView.updatePhase(f)
                    urgentBg.updatePhase(f)
                    cornerFlashView.updatePhase(f)
                    opticalBar?.updatePhase(f)
                    waveCanvas.updatePhase(f)
                    // 단가 메탈릭 화이트→로즈 시어 + 호흡하는 적색 확산 광채 (HDR 플래그십 펄스)
                    if (!settled && targetPrice > 0) {
                        val glowR = 9f + 7f * abs(sin(f * Math.PI.toDouble())).toFloat()
                        priceTv.setShadowLayer(glowR, 0f, 0f, 0xCCFF2A3D.toInt())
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
                urgentHaloView.enterSettle()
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

        val redWrapPad = if (m.isNarrow) 6 else 8
        val redWrapper = FrameLayout(context).apply {
            clipChildren = false
            clipToPadding = false
            setPadding(
                (redWrapPad * d).roundToInt(),
                (redWrapPad * d).roundToInt(),
                (redWrapPad * d).roundToInt(),
                (redWrapPad * d).roundToInt()
            )
            if (onTapDismiss != null) {
                isClickable = true
                setOnClickListener { onTapDismiss() }
            }
        }
        val redHaloView = OuterGlowHaloView(context, COLOR_RED_ALERT, calm).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            ).apply {
                leftMargin = (-redWrapPad * d).roundToInt()
                rightMargin = (-redWrapPad * d).roundToInt()
                topMargin = (-redWrapPad * d).roundToInt()
                bottomMargin = (-redWrapPad * d).roundToInt()
            }
        }
        redWrapper.addView(redHaloView)

        val octagonChamferDp = if (m.isNarrow) 16f else 20f
        val cardBg = RedAlertOctagonDrawable(density = d, calm = calm, chamferDp = octagonChamferDp)
        val clipContainer = OctagonClipFrameLayout(context, chamferDp = octagonChamferDp, borderDrawable = cardBg).apply {
            elevation = 10f * d
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        }
        redWrapper.addView(clipContainer)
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

        // 2) 헤더: 긴급 오더 포착 (시안/레드 크로매틱 글로우) + 경과 시간 + 3구 사선 경광 램프
        val headRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((m.padHDp * d).roundToInt() + (4 * d).roundToInt(), (7 * d).roundToInt(), (m.padHDp * d).roundToInt() + (4 * d).roundToInt(), (3 * d).roundToInt())
        }
        val titleTv = ChromaticTitleView(
            context = context,
            text = "긴급 오더 포착",
            textSizeSp = if (m.isNarrow) 14.5f else if (m.isWide) 19f else 17f
        ).apply {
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

        // 2-B) 8모듈 광학 LED 바 (아나모픽 플레어 + M1~M8 균일 휘도 · 단색 경보 렌즈)
        val redCardOpticalBar = if (config.opticalBarEnabled) {
            val barH = ((if (m.isNarrow) 42 else if (m.isWide) 52 else 46) * d).roundToInt()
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
                setPadding((8 * d).roundToInt(), (2.5f * d).roundToInt(), (8 * d).roundToInt(), (2.5f * d).roundToInt())
                background = SkewChipDrawable(
                    density = d,
                    fillColor = 0x26FFC22E,
                    strokeColor = COLOR_AMBER
                )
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
                    redHaloView.updatePhase(f)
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

            redWrapper.alpha = 0f
            redWrapper.scaleX = 1.08f
            redWrapper.scaleY = 1.08f
            redWrapper.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(360L).start()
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
            view = redWrapper,
            onSettle = {
                animators.forEach { it.cancel() }
                lampViews.forEach { it.alpha = 0.85f }
                redHaloView.enterSettle()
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

            val confirmWrapPad = if (m.isNarrow) 4 else 5
            val confirmWrapper = FrameLayout(context).apply {
                clipChildren = false
                clipToPadding = false
                setPadding(
                    (confirmWrapPad * d).roundToInt(),
                    (confirmWrapPad * d).roundToInt(),
                    (confirmWrapPad * d).roundToInt(),
                    (confirmWrapPad * d).roundToInt()
                )
            }
            val confirmHalo = OuterGlowHaloView(context, BannerKind.CONFIRM.neonColor, true).apply {
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                ).apply {
                    leftMargin = (-confirmWrapPad * d).roundToInt()
                    rightMargin = (-confirmWrapPad * d).roundToInt()
                    topMargin = (-confirmWrapPad * d).roundToInt()
                    bottomMargin = (-confirmWrapPad * d).roundToInt()
                }
            }
            confirmWrapper.addView(confirmHalo)
            confirmWrapper.addView(
                confirmRow,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT
                )
            )

            if (!calm) {
                confirmWrapper.alpha = 0f
                confirmWrapper.translationY = -6f * d
                confirmWrapper.animate().alpha(1f).translationY(0f).setDuration(160L).start()
            }
            return BannerViewHandle(view = confirmWrapper)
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

        val stdWrapPad = if (m.isNarrow) 4 else 5
        val stdWrapper = FrameLayout(context).apply {
            clipChildren = false
            clipToPadding = false
            setPadding(
                (stdWrapPad * d).roundToInt(),
                (stdWrapPad * d).roundToInt(),
                (stdWrapPad * d).roundToInt(),
                (stdWrapPad * d).roundToInt()
            )
        }
        val stdHalo = OuterGlowHaloView(context, data.kind.neonColor, true).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            ).apply {
                leftMargin = (-stdWrapPad * d).roundToInt()
                rightMargin = (-stdWrapPad * d).roundToInt()
                topMargin = (-stdWrapPad * d).roundToInt()
                bottomMargin = (-stdWrapPad * d).roundToInt()
            }
        }
        stdWrapper.addView(stdHalo)
        stdWrapper.addView(
            card,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        )

        if (!calm) {
            stdWrapper.alpha = 0f
            stdWrapper.translationY = -6f * d
            stdWrapper.animate().alpha(1f).translationY(0f).setDuration(160L).start()
        }

        return BannerViewHandle(view = stdWrapper)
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

        // 중앙 레이저 수평 절단 광선 (.qac-hz-line)
        val hzLine = View(context).apply {
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Color.TRANSPARENT, Color.WHITE, COLOR_RED_ALERT, Color.WHITE, Color.TRANSPARENT)
            )
            scaleX = 0f
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                (2.5f * d).roundToInt().coerceAtLeast(2),
                Gravity.CENTER_VERTICAL
            )
        }
        root.addView(hzLine)
        hzLine.animate().scaleX(1f).alpha(0.32f).setStartDelay(80L).setDuration(420L).start()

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
                val bar = GlowingConfidenceBarView(
                    context = context,
                    barColor = if (isLit) neonColor else COLOR_BAR_UNLIT,
                    lit = isLit
                ).apply {
                    if (animateSequential && isLit) alpha = 0.15f
                    layoutParams = LinearLayout.LayoutParams(
                        barW + (4 * d).roundToInt(),
                        barH + (4 * d).roundToInt()
                    ).apply {
                        if (i > 0) marginStart = ((if (metrics.isNarrow) 0.5f else 1f) * d).roundToInt()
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
     * 네 모서리 회전 프레넬 렌즈 비콘 오버레이 (.qac-bkc 1:1 재현)
     * - 외곽 부드러운 ADD 적/백 방사형 후광 + 다크 금속 베젤 + 회전 듀얼컬러 프레넬 돔 + 백색 핀포인트 코어
     */
    private class CornerFlashOverlayView(context: Context, private val calm: Boolean) : View(context) {
        private var phase = 0f
        private var settled = calm
        private val addMode = PorterDuffXfermode(PorterDuff.Mode.ADD)
        private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            xfermode = addMode
        }
        private val housingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = 0xEE14060A.toInt()
        }
        private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = 0xB8FF2A3D.toInt()
        }
        private val domePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            xfermode = addMode
        }
        private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.WHITE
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
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val d = resources.displayMetrics.density
            val off = 10.5f * d

            // 4개 모서리: 시뮬레이터와 동일한 위상 오프셋 (0, -0.3, -0.6, -0.9)
            drawFresnelBeacon(canvas, off, off, phase, d)
            drawFresnelBeacon(canvas, w - off, off, (phase + 0.70f).mod(1f), d)
            drawFresnelBeacon(canvas, off, h - off, (phase + 0.40f).mod(1f), d)
            drawFresnelBeacon(canvas, w - off, h - off, (phase + 0.10f).mod(1f), d)
        }

        private val glintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = 0xE6FFFFFF.toInt()
            strokeCap = Paint.Cap.ROUND
            xfermode = addMode
        }

        private fun drawFresnelBeacon(canvas: Canvas, cx: Float, cy: Float, p: Float, d: Float) {
            val pulse = if (settled) 0.45f else (0.55f + 0.45f * sin(p * Math.PI * 2.0).toFloat().coerceAtLeast(0f))
            val isWhiteHot = !settled && (p < 0.24f || (p in 0.50f..0.72f))
            val mainCol = if (isWhiteHot) Color.WHITE else BannerKind.URGENT.neonColor

            // 1) 정밀 타이트 ADD 사파이어 코로나
            val haloR = (12.5f * d) * (0.85f + 0.22f * pulse)
            val haloA = ((if (settled) 60f else 150f) * pulse).roundToInt().coerceIn(28, 190)
            haloPaint.shader = RadialGradient(
                cx, cy, haloR,
                intArrayOf(
                    Color.argb(haloA, Color.red(mainCol), Color.green(mainCol), Color.blue(mainCol)),
                    Color.argb((haloA * 0.40f).roundToInt(), 255, 42, 61),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.44f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, haloR, haloPaint)
            haloPaint.shader = null

            // 2) 건메탈 리세스 베젤 칼라 + 보석 같은 원형 하우징
            val housingR = 5.4f * d
            canvas.drawCircle(cx, cy, housingR, housingPaint)
            rimPaint.color = 0xFF64748B.toInt()
            rimPaint.strokeWidth = 1.25f * d
            canvas.drawCircle(cx, cy, housingR, rimPaint)
            rimPaint.color = 0xCCFF2A3D.toInt()
            rimPaint.strokeWidth = 0.7f * d
            canvas.drawCircle(cx, cy, housingR - 0.9f * d, rimPaint)

            // 3) 회전 듀얼컬러 프레넬 돔 스윕
            val domeR = 4.0f * d
            if (!settled) {
                val sweep = SweepGradient(
                    cx, cy,
                    intArrayOf(Color.TRANSPARENT, Color.WHITE, Color.TRANSPARENT, 0xFFFF2A3D.toInt(), Color.TRANSPARENT),
                    floatArrayOf(0f, 0.14f, 0.28f, 0.64f, 1f)
                )
                rotMatrix.setRotate(p * 360f, cx, cy)
                sweep.setLocalMatrix(rotMatrix)
                domePaint.shader = sweep
                canvas.drawCircle(cx, cy, domeR, domePaint)
                domePaint.shader = null
            }

            // 4) 백색 핀포인트 코어 + 초정밀 4방 스타 글린트
            corePaint.alpha = if (settled) 155 else (200 + (55 * pulse).roundToInt()).coerceIn(190, 255)
            canvas.drawCircle(cx, cy, 1.55f * d, corePaint)
            if (!settled && pulse > 0.68f) {
                val gLen = 5.2f * d * pulse
                glintPaint.strokeWidth = (0.75f * d).coerceAtLeast(0.8f)
                glintPaint.alpha = (210f * pulse).roundToInt().coerceIn(80, 235)
                canvas.drawLine(cx - gLen, cy, cx + gLen, cy, glintPaint)
                canvas.drawLine(cx, cy - gLen, cx, cy + gLen, glintPaint)
            }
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

        private val innerPath = Path()
        private val innerRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = 0x26FFFFFF
            strokeWidth = (0.85f * density).coerceAtLeast(1f)
        }
        private val catchPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (1.1f * density).coerceAtLeast(1f)
        }
        private val tickPaint = Paint().apply {
            color = 0x2EFFFFFF
            strokeWidth = (0.75f * density).coerceAtLeast(1f)
        }
        private val rivetPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = 0xE6FFE59E.toInt()
        }

        private fun buildChamferPath(target: Path, w: Float, h: Float, ch: Float, ins: Float) {
            target.reset()
            target.moveTo(ch + ins * 0.4f, ins)
            target.lineTo(w - ins, ins)
            target.lineTo(w - ins, h - ch - ins * 0.4f)
            target.lineTo(w - ch - ins * 0.4f, h - ins)
            target.lineTo(ins, h - ins)
            target.lineTo(ins, ch + ins * 0.4f)
            target.close()
        }

        override fun draw(canvas: Canvas) {
            val w = bounds.width().toFloat()
            val h = bounds.height().toFloat()
            if (w <= 0f || h <= 0f) return

            val ch = (chamferDp * density).coerceAtMost(min(w, h) * 0.45f)
            buildChamferPath(path, w, h, ch, 0f)

            canvas.save()
            canvas.clipPath(path)

            fillPaint.shader = RadialGradient(
                w * 0.5f, 0f, maxOf(w, h) * 0.96f,
                0xFF340712.toInt(), 0xFF04060C.toInt(), Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, w, h, fillPaint)

            if (gridShader != null) {
                gridPaint.shader = gridShader
                canvas.drawRect(0f, 0f, w, h, gridPaint)
            }

            // 수평 초미세 브러시드 스캔라인 질감
            val scanPaint = Paint().apply {
                color = 0x09FFFFFF
                strokeWidth = (0.8f * density).coerceAtLeast(1f)
            }
            val scanStep = (3.2f * density).coerceAtLeast(2.8f)
            var sy = 0f
            while (sy < h) {
                canvas.drawLine(0f, sy, w, sy, scanPaint)
                sy += scanStep
            }

            // 상단 사파이어 글래스 수평 캐치라이트
            catchPaint.shader = LinearGradient(
                ch, 0f, w - 4f * density, 0f,
                intArrayOf(Color.TRANSPARENT, 0x66FFFFFF, 0xCCFFFFFF.toInt(), 0x66FFFFFF, Color.TRANSPARENT),
                floatArrayOf(0f, 0.22f, 0.5f, 0.78f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawLine(ch, 1.4f * density, w - 4f * density, 1.4f * density, catchPaint)
            catchPaint.shader = null

            // 크로노그래프 마이크로 레인지파인더 눈금 (하단 엣지 + 상단 코너)
            val tickStep = 9f * density
            var tx = ch + 14f * density
            var ti = 0
            while (tx < w - ch - 14f * density) {
                val th = if (ti % 5 == 0) 3.8f * density else 2.0f * density
                tickPaint.color = if (ti % 5 == 0) 0x42FFFFFF else 0x1AFFFFFF
                canvas.drawLine(tx, h - 6.8f * density - th, tx, h - 6.8f * density, tickPaint)
                tx += tickStep
                ti++
            }

            // 대각 광선 스윕 (화이트+크림슨 아나모픽 유리 반사)
            if (!settled) {
                val sx = w * (1.35f - phase * 1.7f)
                sweepPaint.shader = LinearGradient(
                    sx - w * 0.24f, 0f, sx + w * 0.24f, h * 0.36f,
                    intArrayOf(Color.TRANSPARENT, 0x38FF2A3D, 0x2EFFFFFF, 0x38FF2A3D, Color.TRANSPARENT),
                    floatArrayOf(0f, 0.36f, 0.5f, 0.64f, 1f),
                    Shader.TileMode.CLAMP
                )
                canvas.drawRect(0f, 0f, w, h, sweepPaint)
            }

            // 하단 슬림 4dp 머시닝 앰버/카본 해저드 경고 띠
            val tapeH = 4f * density
            val stripeW = 10f * density
            val shift = if (settled) 0f else (phase * stripeW * 2f)
            hazardPaint.color = 0xFF100B06.toInt()
            canvas.drawRect(0f, h - tapeH, w, h, hazardPaint)
            hazardPaint.color = 0xE6FFC22E.toInt()
            var x = -stripeW * 2f + shift
            while (x < w + stripeW * 2f) {
                val sp = Path().apply {
                    moveTo(x, h)
                    lineTo(x + stripeW * 0.46f, h)
                    lineTo(x + stripeW * 0.46f + tapeH, h - tapeH)
                    lineTo(x + tapeH, h - tapeH)
                    close()
                }
                canvas.drawPath(sp, hazardPaint)
                x += stripeW
            }
            catchPaint.shader = null
            catchPaint.color = 0x48FFFFFF
            canvas.drawLine(0f, h - tapeH, w, h - tapeH, catchPaint)

            // 4개 머시닝 메탈릭 앰버 코너 L-브래킷 + 코너 마이크로 리벳 핀
            val brPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = (1.55f * density).coerceAtLeast(1.5f)
                strokeCap = Paint.Cap.SQUARE
                shader = LinearGradient(
                    0f, 0f, w, h,
                    intArrayOf(0xE6FFE59E.toInt(), 0xE6FFC22E.toInt(), 0xE6D99A14.toInt()),
                    null,
                    Shader.TileMode.CLAMP
                )
            }
            val brLen = 12f * density
            val bx = 5.5f * density
            val bt = 5.5f * density
            val bb = h - 9.5f * density
            canvas.drawLine(bx, bt, bx + brLen, bt, brPaint)
            canvas.drawLine(bx, bt, bx, bt + brLen, brPaint)
            canvas.drawLine(w - bx, bt, w - bx - brLen, bt, brPaint)
            canvas.drawLine(w - bx, bt, w - bx, bt + brLen, brPaint)
            canvas.drawLine(bx, bb, bx + brLen, bb, brPaint)
            canvas.drawLine(bx, bb, bx, bb - brLen, brPaint)
            canvas.drawLine(w - bx, bb, w - bx - brLen, bb, brPaint)
            canvas.drawLine(w - bx, bb, w - bx, bb - brLen, brPaint)

            val rRad = 1.05f * density
            canvas.drawCircle(bx + 2.4f * density, bt + 2.4f * density, rRad, rivetPaint)
            canvas.drawCircle(w - bx - 2.4f * density, bt + 2.4f * density, rRad, rivetPaint)
            canvas.drawCircle(bx + 2.4f * density, bb - 2.4f * density, rRad, rivetPaint)
            canvas.drawCircle(w - bx - 2.4f * density, bb - 2.4f * density, rRad, rivetPaint)

            canvas.restore()

            // 이중 머시닝 베벨 (내부 유리 림 + 외곽 회전 코닉 네온 보더)
            buildChamferPath(innerPath, w, h, ch, 3.0f * density)
            canvas.drawPath(innerPath, innerRimPaint)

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
                0xFF360613.toInt(), 0xFF050812.toInt(),
                Shader.TileMode.CLAMP
            )
            canvas.drawPath(path, bgPaint)
            val scanPaint = Paint().apply {
                color = 0x0AFFFFFF
                strokeWidth = (1f * density).coerceAtLeast(1f)
            }
            val step = (3f * density).coerceAtLeast(2.5f)
            var sy = 0f
            while (sy < h) {
                canvas.drawLine(0f, sy, w, sy, scanPaint)
                sy += step
            }
        }

        private val innerOctPath = Path()
        private val innerRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = 0x33FFFFFF
            strokeWidth = (0.9f * density).coerceAtLeast(1f)
        }

        fun drawBorder(canvas: Canvas) {
            val w = bounds.width().toFloat()
            val h = bounds.height().toFloat()
            if (w <= 0f || h <= 0f) return
            val inset = borderPaint.strokeWidth / 2f
            val c = (chamferDp * density).coerceAtMost(min(w, h) * 0.25f)

            // 내부 머시닝 유리 베벨 림
            val inOff = borderPaint.strokeWidth + 2.4f * density
            innerOctPath.reset()
            innerOctPath.moveTo(c + inOff * 0.4f, inOff)
            innerOctPath.lineTo(w - c - inOff * 0.4f, inOff)
            innerOctPath.lineTo(w - inOff, c + inOff * 0.4f)
            innerOctPath.lineTo(w - inOff, h - c - inOff * 0.4f)
            innerOctPath.lineTo(w - c - inOff * 0.4f, h - inOff)
            innerOctPath.lineTo(c + inOff * 0.4f, h - inOff)
            innerOctPath.lineTo(inOff, h - c - inOff * 0.4f)
            innerOctPath.lineTo(inOff, c + inOff * 0.4f)
            innerOctPath.close()
            canvas.drawPath(innerOctPath, innerRimPaint)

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

        private val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = 0x36FF6E7D
            strokeWidth = 1f
        }
        private val blipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = 0xFFFFE59A.toInt()
        }
        private val glassPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

        override fun onDraw(canvas: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            val r = min(cx, cy) * 0.84f
            if (r <= 8f) return

            // 딥 옵시디언 글래스 하우징 백플레이트
            glassPaint.shader = RadialGradient(
                cx, cy, r,
                intArrayOf(0xFF1D060C.toInt(), 0xFF060910.toInt()),
                null,
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, r, glassPaint)
            glassPaint.shader = null

            // 정밀 십자 레티클 + 동심원
            canvas.drawLine(cx - r, cy, cx + r, cy, axisPaint)
            canvas.drawLine(cx, cy - r, cx, cy + r, axisPaint)
            canvas.drawCircle(cx, cy, r * 0.35f, ringPaint)
            canvas.drawCircle(cx, cy, r * 0.68f, ringPaint)

            // 30도 단위 방위 눈금 12개
            for (deg in 0 until 360 step 30) {
                val rad = Math.toRadians(deg.toDouble())
                val len = if (deg % 90 == 0) r * 0.14f else r * 0.08f
                val cosA = cos(rad).toFloat()
                val sinA = sin(rad).toFloat()
                canvas.drawLine(cx + cosA * (r - len), cy + sinA * (r - len), cx + cosA * r, cy + sinA * r, axisPaint)
            }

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

                // 스캔 라인과 동기화된 타겟 락 블립
                val bx = cx + r * 0.48f
                val by = cy - r * 0.34f
                val bAlpha = ((0.3f + 0.7f * sin(phase * Math.PI * 2.0).toFloat().coerceAtLeast(0f)) * 255).roundToInt()
                blipPaint.alpha = bAlpha.coerceIn(70, 255)
                canvas.drawCircle(bx, by, r * 0.075f, blipPaint)

                wavePaint.alpha = ((1f - phase) * 200).roundToInt().coerceIn(0, 255)
                canvas.drawCircle(cx, cy, r * (1f + phase * 0.18f), wavePaint)
            }

            canvas.drawCircle(cx, cy, r, outerPaint)
            drawSirenVector(canvas, cx, cy, r * 0.56f, bright = true, amberRays = true)

            // 상단 사파이어 돔 유리 반사광 크레센트
            glassPaint.shader = LinearGradient(
                cx, cy - r, cx, cy - r * 0.1f,
                intArrayOf(0x36FFFFFF, Color.TRANSPARENT),
                null,
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy - r * 0.18f, r * 0.72f, glassPaint)
            glassPaint.shader = null
        }
    }

    /**
     * 세그먼트 시안 신뢰도 게이지 바 (적색경보 속보 카드용 — ADD 네온 글로우 포함)
     */
    private class SegmentedConfidenceBarView(context: Context, private val score: Int) : View(context) {
        private val litPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF38E1FF.toInt() }
        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x6638E1FF
            xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)
        }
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
                if (i < litLimit) {
                    canvas.drawRect(x - 1f * d, -1f * d, x + segW + 1f * d, h + 1f * d, glowPaint)
                    canvas.drawRect(x, 0f, x + segW, h, litPaint)
                } else {
                    canvas.drawRect(x, 0f, x + segW, h, dimPaint)
                }
            }
        }
    }

    /**
     * 외곽 앰비언트 방사형 드롭 글로우 후광 뷰 (.qac-u-wrap::before / .qc-red-wrap::before 대체)
     */
    private class OuterGlowHaloView(
        context: Context,
        private val haloColor: Int,
        private val calm: Boolean
    ) : View(context) {
        private var phase = 0f
        private var settled = calm
        private val addPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)
        }
        private val rectF = RectF()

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
            if (w <= 0f || h <= 0f) return
            val d = resources.displayMetrics.density
            val breathe = if (settled) 0.42f else (0.72f + 0.28f * sin(phase * Math.PI * 2.0).toFloat())
            val r = Color.red(haloColor)
            val g = Color.green(haloColor)
            val b = Color.blue(haloColor)

            // 외곽 부드러운 3겹 가산 글로우 테두리
            val alphas = intArrayOf(
                (26f * breathe).roundToInt().coerceIn(8, 55),
                (44f * breathe).roundToInt().coerceIn(12, 85),
                (70f * breathe).roundToInt().coerceIn(18, 125)
            )
            val insets = floatArrayOf(1f * d, 4f * d, 7f * d)
            for (k in alphas.indices) {
                addPaint.color = Color.argb(alphas[k], r, g, b)
                val ins = insets[k]
                rectF.set(ins, ins, w - ins, h - ins)
                canvas.drawRoundRect(rectF, 16f * d, 16f * d, addPaint)
            }
        }
    }

    /**
     * 적색경보 속보 카드 시안/레드 크로매틱 글리치 헤드라인 뷰 (시뮬레이터 textShadow 1:1)
     */
    private class ChromaticTitleView(
        context: Context,
        private val text: String,
        private val textSizeSp: Float
    ) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.DEFAULT_BOLD
            isSubpixelText = true
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val sp = resources.displayMetrics.scaledDensity
            paint.textSize = textSizeSp * sp
            val fm = paint.fontMetrics
            val h = (fm.descent - fm.ascent + 6f * resources.displayMetrics.density).roundToInt()
            val w = MeasureSpec.getSize(widthMeasureSpec)
            setMeasuredDimension(w, resolveSize(h, heightMeasureSpec))
        }

        override fun onDraw(canvas: Canvas) {
            val d = resources.displayMetrics.density
            val sp = resources.displayMetrics.scaledDensity
            paint.textSize = textSizeSp * sp
            val fm = paint.fontMetrics
            val baseY = (height - (fm.descent - fm.ascent)) * 0.5f - fm.ascent

            // 우측 +2dp 시안 글리치 에코
            paint.clearShadowLayer()
            paint.color = 0xCC38E1FF.toInt()
            canvas.drawText(text, 2.0f * d, baseY, paint)

            // 좌측 -2dp 적색 글리치 에코
            paint.color = 0xCCFF2D46.toInt()
            canvas.drawText(text, -1.6f * d, baseY, paint)

            // 전면 순백 + 적색 네온 발광 본문
            paint.color = Color.WHITE
            paint.setShadowLayer(12f, 0f, 0f, COLOR_RED_ALERT)
            canvas.drawText(text, 0f, baseY, paint)
        }
    }

    /**
     * -10° 사선 평행사변형 호박색 칩 드로어블 (시뮬레이터 skewX(-10deg) 1:1)
     */
    private class SkewChipDrawable(
        private val density: Float,
        private val fillColor: Int,
        private val strokeColor: Int
    ) : Drawable() {
        private val path = Path()
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = fillColor
        }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (1.2f * density).coerceAtLeast(1.2f)
            color = strokeColor
        }

        private val glossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

        override fun draw(canvas: Canvas) {
            val w = bounds.width().toFloat()
            val h = bounds.height().toFloat()
            if (w <= 0f || h <= 0f) return
            val skew = (h * 0.17f).coerceAtMost(5f * density)
            val pad = strokePaint.strokeWidth * 0.5f
            path.reset()
            path.moveTo(skew + pad, pad)
            path.lineTo(w - pad, pad)
            path.lineTo(w - skew - pad, h - pad)
            path.lineTo(pad, h - pad)
            path.close()
            canvas.drawPath(path, fillPaint)
            glossPaint.shader = LinearGradient(
                0f, 0f, 0f, h * 0.55f,
                intArrayOf(0x38FFFFFF, Color.TRANSPARENT),
                null,
                Shader.TileMode.CLAMP
            )
            canvas.drawPath(path, glossPaint)
            glossPaint.shader = null
            canvas.drawPath(path, strokePaint)
        }

        override fun setAlpha(alpha: Int) {
            fillPaint.alpha = alpha
            strokePaint.alpha = alpha
        }

        override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {}

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    /**
     * 5-bar 네온 발광 신뢰도 게이지 막대 뷰
     */
    private class GlowingConfidenceBarView(
        context: Context,
        private val barColor: Int,
        private val lit: Boolean
    ) : View(context) {
        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)
        }
        private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = barColor
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val d = resources.displayMetrics.density
            val pad = 2f * d
            if (lit) {
                glowPaint.color = Color.argb(120, Color.red(barColor), Color.green(barColor), Color.blue(barColor))
                canvas.drawRoundRect(0f, 0f, w, h, 2f * d, 2f * d, glowPaint)
            }
            canvas.drawRect(pad, pad, w - pad, h - pad, barPaint)
        }
    }

    /**
     * 화면 전체 외곽 경보 띠 오버레이 (듀얼 레이어 .qac-rim 회전 코닉 네온 + 호흡하는 적색 내부 비네팅)
     */
    private class ScreenEdgeBandView(
        context: Context,
        private val glow: Float,
        private val calm: Boolean
    ) : View(context) {
        private var phase = 0f
        private val glowHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)
        }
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
            val beat = if (calm) 0.38f else (0.18f + 0.72f * (0.5f + 0.5f * cos(phase * Math.PI * 2.0).toFloat()))
            val vignetteAlpha = (beat * glow * 185f).roundToInt().coerceIn(0, 225)
            val edgeDepth = 52f * d
            val redEdge = Color.argb(vignetteAlpha, 255, 42, 61)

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

            val stroke = 4.5f * d
            val half = stroke / 2f
            val sweep = if (calm) null else SweepGradient(
                w / 2f, h / 2f,
                intArrayOf(
                    Color.TRANSPARENT, BannerKind.URGENT.neonColor, Color.WHITE,
                    BannerKind.URGENT.neonColor, Color.TRANSPARENT,
                    BannerKind.URGENT.neonColor, Color.WHITE, BannerKind.URGENT.neonColor,
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.20f, 0.26f, 0.32f, 0.50f, 0.70f, 0.76f, 0.82f, 1f)
            ).also {
                rotMatrix.setRotate(phase * 360f, w / 2f, h / 2f)
                it.setLocalMatrix(rotMatrix)
            }

            // 2) 외곽 넓은 ADD 네온 헤일로 링 (.qac-rim i:nth-child(2) blur 대체)
            if (sweep != null) {
                val wideStroke = 15f * d
                glowHaloPaint.strokeWidth = wideStroke
                glowHaloPaint.alpha = (glow * 125f).roundToInt().coerceIn(28, 175)
                glowHaloPaint.shader = sweep
                val wHalf = wideStroke / 2f
                canvas.drawRect(wHalf * 0.5f, wHalf * 0.5f, w - wHalf * 0.5f, h - wHalf * 0.5f, glowHaloPaint)
            }

            // 3) 선명한 4.5dp 회전 코닉 네온 테두리
            borderPaint.strokeWidth = stroke
            borderPaint.alpha = (glow * 255f).roundToInt().coerceIn(45, 255)
            if (sweep == null) {
                borderPaint.shader = null
                borderPaint.color = BannerKind.URGENT.neonColor
            } else {
                borderPaint.shader = sweep
            }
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

        private val innerPath = Path()
        private val innerRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = 0x22FFFFFF
            strokeWidth = (0.85f * density).coerceAtLeast(1f)
        }
        private val catchPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (1.1f * density).coerceAtLeast(1f)
        }
        private val rivetPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.argb(190, Color.red(neonColor), Color.green(neonColor), Color.blue(neonColor))
        }

        private fun buildChamfer(target: Path, w: Float, h: Float, ch: Float, ins: Float) {
            target.reset()
            target.moveTo(ch + ins * 0.4f, ins)
            target.lineTo(w - ins, ins)
            target.lineTo(w - ins, h - ch - ins * 0.4f)
            target.lineTo(w - ch - ins * 0.4f, h - ins)
            target.lineTo(ins, h - ins)
            target.lineTo(ins, ch + ins * 0.4f)
            target.close()
        }

        override fun draw(canvas: Canvas) {
            val b = bounds
            val w = b.width().toFloat()
            val h = b.height().toFloat()
            if (w <= 0f || h <= 0f) return

            val ch = (chamferDp * density).coerceAtMost(minOf(w, h) * 0.45f)
            buildChamfer(path, w, h, ch, 0f)

            fillPaint.shader = RadialGradient(
                w * 0.2f,
                h * 0.12f,
                maxOf(w, h) * 0.94f,
                COLOR_BG_RADIAL,
                0xFF04070E.toInt(),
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

            // 상단 사파이어 글래스 캐치라이트 헤어라인
            catchPaint.shader = LinearGradient(
                ch, 0f, w - 4f * density, 0f,
                intArrayOf(Color.TRANSPARENT, 0x60FFFFFF, 0xB8FFFFFF.toInt(), 0x55FFFFFF, Color.TRANSPARENT),
                floatArrayOf(0f, 0.24f, 0.5f, 0.78f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawLine(ch, 1.3f * density, w - 4f * density, 1.3f * density, catchPaint)
            catchPaint.shader = null

            // 이중 머시닝 베벨 테두리 + 마이크로 리벳 핀
            buildChamfer(innerPath, w, h, ch, 2.8f * density)
            canvas.drawPath(innerPath, innerRimPaint)

            borderPaint.shader = LinearGradient(
                0f, 0f, w, h,
                intArrayOf(neonColor, subColor, neonColor),
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawPath(path, borderPaint)

            val rr = 1.0f * density
            canvas.drawCircle(w - 5.2f * density, 5.2f * density, rr, rivetPaint)
            canvas.drawCircle(5.2f * density, h - 5.2f * density, rr, rivetPaint)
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
        path: Path = Path(),
        modIdx: Int = 0,
        cutoutColor: Int = 0xFF06090E.toInt(),
        triFlashPhase: Float = -1f
    ) {
        if (s <= 0.5f) return
        val u = (s * 2.0f) / 24f
        val origFillColor = fillPaint.color
        val origFillAlpha = fillPaint.alpha
        val origStrokeColor = strokePaint.color
        val origStrokeWidth = strokePaint.strokeWidth
        val origStrokeStyle = strokePaint.style
        val origStrokeCap = strokePaint.strokeCap
        val origStrokeJoin = strokePaint.strokeJoin

        val darkAlpha = (origFillAlpha * 0.94f).roundToInt().coerceIn(80, 255)
        val cutFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.style = Paint.Style.FILL
            color = cutoutColor
            alpha = darkAlpha
        }
        val cutStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.style = Paint.Style.STROKE
            color = cutoutColor
            alpha = (origFillAlpha * 0.58f).roundToInt().coerceIn(45, 220)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val outlineStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.style = Paint.Style.STROKE
            color = cutoutColor
            alpha = (origFillAlpha * 0.92f).roundToInt().coerceIn(60, 240)
            strokeWidth = 0.65f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        canvas.save()
        canvas.translate(cx, cy)
        canvas.scale(u, u)
        canvas.translate(-12f, -12f)

        when (style) {
            "beacon" -> {
                // 5 radial rays + dome + specular dark arc + rounded base
                val drawTri = { x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float ->
                    path.reset()
                    path.moveTo(x1, y1); path.lineTo(x2, y2); path.lineTo(x3, y3); path.close()
                    canvas.drawPath(path, fillPaint)
                    outlineStroke.strokeWidth = 0.48f
                    canvas.drawPath(path, outlineStroke)
                }
                drawTri(12f, 1.0f, 13.6f, 4.9f, 10.4f, 4.9f)
                drawTri(4.3f, 3.8f, 7.6f, 6.4f, 5.5f, 8.2f)
                drawTri(19.7f, 3.8f, 18.5f, 8.2f, 16.4f, 6.4f)
                drawTri(1.2f, 11.4f, 5.0f, 10.2f, 5.0f, 13.0f)
                drawTri(22.8f, 11.4f, 19.0f, 13.0f, 19.0f, 10.2f)

                path.reset()
                path.moveTo(6.3f, 17.0f)
                path.lineTo(6.3f, 12.0f)
                path.arcTo(RectF(6.3f, 6.3f, 17.7f, 17.7f), 180f, 180f, false)
                path.lineTo(17.7f, 17.0f)
                path.close()
                canvas.drawPath(path, fillPaint)
                outlineStroke.strokeWidth = 0.65f
                canvas.drawPath(path, outlineStroke)

                // Specular dark cutout arc inside dome
                cutStroke.alpha = (origFillAlpha * 0.90f).roundToInt().coerceIn(80, 255)
                cutStroke.strokeWidth = 1.25f
                path.reset()
                path.moveTo(9.0f, 15.2f)
                path.lineTo(9.0f, 12.1f)
                path.arcTo(RectF(9.0f, 9.0f, 15.0f, 15.0f), 180f, 65f, false)
                canvas.drawPath(path, cutStroke)

                canvas.drawRoundRect(3.8f, 17.2f, 20.2f, 21.4f, 1.15f, 1.15f, fillPaint)
                canvas.drawRoundRect(3.8f, 17.2f, 20.2f, 21.4f, 1.15f, 1.15f, outlineStroke)
            }
            "linear" -> {
                // 3 stacked Fresnel bars with vertical dark slit cutouts
                cutStroke.strokeWidth = 0.95f
                val bars = arrayOf(
                    floatArrayOf(2.0f, 3.8f, 22.0f, 8.0f),
                    floatArrayOf(1.0f, 9.9f, 23.0f, 14.1f),
                    floatArrayOf(2.0f, 16.0f, 22.0f, 20.2f)
                )
                for (b in bars) {
                    canvas.drawRoundRect(b[0], b[1], b[2], b[3], 1.1f, 1.1f, fillPaint)
                    outlineStroke.strokeWidth = 0.55f
                    canvas.drawRoundRect(b[0], b[1], b[2], b[3], 1.1f, 1.1f, outlineStroke)
                    canvas.drawLine(7.4f, b[1] + 0.6f, 7.4f, b[3] - 0.6f, cutStroke)
                    canvas.drawLine(12.0f, b[1] + 0.6f, 12.0f, b[3] - 0.6f, cutStroke)
                    canvas.drawLine(16.6f, b[1] + 0.6f, 16.6f, b[3] - 0.6f, cutStroke)
                }
            }
            "chevron" -> {
                // Double block chevrons, mirrored on M5~M8 (modIdx >= 4)
                canvas.save()
                if (modIdx >= 4) {
                    canvas.translate(24f, 0f)
                    canvas.scale(-1f, 1f)
                }
                outlineStroke.strokeWidth = 0.65f
                path.reset()
                path.moveTo(2.0f, 2.8f); path.lineTo(7.6f, 2.8f); path.lineTo(13.8f, 12.0f)
                path.lineTo(7.6f, 21.2f); path.lineTo(2.0f, 21.2f); path.lineTo(8.0f, 12.0f); path.close()
                canvas.drawPath(path, fillPaint)
                canvas.drawPath(path, outlineStroke)

                path.reset()
                path.moveTo(10.2f, 2.8f); path.lineTo(15.8f, 2.8f); path.lineTo(22.0f, 12.0f)
                path.lineTo(15.8f, 21.2f); path.lineTo(10.2f, 21.2f); path.lineTo(16.2f, 12.0f); path.close()
                canvas.drawPath(path, fillPaint)
                canvas.drawPath(path, outlineStroke)
                canvas.restore()
            }
            "octagon" -> {
                // Octagon stop badge + inner bevel + bold '!' cutout
                path.reset()
                path.moveTo(7.6f, 1.8f); path.lineTo(16.4f, 1.8f)
                path.lineTo(22.2f, 7.6f); path.lineTo(22.2f, 16.4f)
                path.lineTo(16.4f, 22.2f); path.lineTo(7.6f, 22.2f)
                path.lineTo(1.8f, 16.4f); path.lineTo(1.8f, 7.6f); path.close()
                canvas.drawPath(path, fillPaint)
                outlineStroke.strokeWidth = 0.7f
                canvas.drawPath(path, outlineStroke)

                path.reset()
                path.moveTo(8.6f, 3.9f); path.lineTo(15.4f, 3.9f)
                path.lineTo(20.1f, 8.6f); path.lineTo(20.1f, 15.4f)
                path.lineTo(15.4f, 20.1f); path.lineTo(8.6f, 20.1f)
                path.lineTo(3.9f, 15.4f); path.lineTo(3.9f, 8.6f); path.close()
                cutStroke.strokeWidth = 0.85f
                canvas.drawPath(path, cutStroke)

                canvas.drawRoundRect(10.45f, 6.2f, 13.55f, 13.8f, 1.2f, 1.2f, cutFill)
                canvas.drawCircle(12.0f, 16.8f, 1.75f, cutFill)
            }
            "diamond" -> {
                // Hazmat diamond + inner bevel + bold '!' cutout
                path.reset()
                path.moveTo(12f, 1.2f); path.lineTo(22.8f, 12f)
                path.lineTo(12f, 22.8f); path.lineTo(1.2f, 12f); path.close()
                canvas.drawPath(path, fillPaint)
                outlineStroke.strokeWidth = 0.7f
                canvas.drawPath(path, outlineStroke)

                path.reset()
                path.moveTo(12f, 4.1f); path.lineTo(19.9f, 12f)
                path.lineTo(12f, 19.9f); path.lineTo(4.1f, 12f); path.close()
                cutStroke.strokeWidth = 0.9f
                canvas.drawPath(path, cutStroke)

                canvas.drawRoundRect(10.55f, 6.8f, 13.45f, 13.6f, 1.15f, 1.15f, cutFill)
                canvas.drawCircle(12.0f, 16.2f, 1.6f, cutFill)
            }
            "biohazard" -> {
                // Hexagon badge + 3 overlapping biohazard ring cutouts + center core
                path.reset()
                path.moveTo(12f, 1.2f); path.lineTo(21.4f, 6.6f); path.lineTo(21.4f, 17.4f)
                path.lineTo(12f, 22.8f); path.lineTo(2.6f, 17.4f); path.lineTo(2.6f, 6.6f); path.close()
                canvas.drawPath(path, fillPaint)
                outlineStroke.strokeWidth = 0.7f
                canvas.drawPath(path, outlineStroke)

                cutStroke.alpha = (origFillAlpha * 0.95f).roundToInt().coerceIn(80, 255)
                cutStroke.strokeWidth = 1.9f
                canvas.drawCircle(12.0f, 8.2f, 2.75f, cutStroke)
                canvas.drawCircle(8.6f, 14.2f, 2.75f, cutStroke)
                canvas.drawCircle(15.4f, 14.2f, 2.75f, cutStroke)
                canvas.drawCircle(12.0f, 12.2f, 2.0f, cutFill)
                canvas.drawCircle(12.0f, 12.2f, 0.85f, fillPaint)
            }
            "radiation" -> {
                // Circular disc + 3 clean trefoil wedge cutouts + center dot
                canvas.drawCircle(12f, 12f, 10.4f, fillPaint)
                outlineStroke.strokeWidth = 0.7f
                canvas.drawCircle(12f, 12f, 10.4f, outlineStroke)

                val trefoil = RectF(3.0f, 3.0f, 21.0f, 21.0f)
                // Top wedge (-120° to -60° -> 240° sweep 60°)
                path.reset(); path.moveTo(12f, 12f); path.arcTo(trefoil, 240f, 60f, false); path.close()
                canvas.drawPath(path, cutFill)
                // Bottom-right wedge (0° sweep 60°)
                path.reset(); path.moveTo(12f, 12f); path.arcTo(trefoil, 0f, 60f, false); path.close()
                canvas.drawPath(path, cutFill)
                // Bottom-left wedge (120° sweep 60°)
                path.reset(); path.moveTo(12f, 12f); path.arcTo(trefoil, 120f, 60f, false); path.close()
                canvas.drawPath(path, cutFill)

                canvas.drawCircle(12f, 12f, 3.2f, fillPaint)
                canvas.drawCircle(12f, 12f, 1.8f, cutFill)
            }
            "double_strobe" -> {
                // Twin bars with 3 horizontal Fresnel ribs + center arc discharge + diamond spark
                outlineStroke.strokeWidth = 0.6f
                cutStroke.strokeWidth = 0.8f
                canvas.drawRoundRect(2.6f, 2.2f, 9.4f, 21.8f, 1.6f, 1.6f, fillPaint)
                canvas.drawRoundRect(2.6f, 2.2f, 9.4f, 21.8f, 1.6f, 1.6f, outlineStroke)
                canvas.drawRoundRect(14.6f, 2.2f, 21.4f, 21.8f, 1.6f, 1.6f, fillPaint)
                canvas.drawRoundRect(14.6f, 2.2f, 21.4f, 21.8f, 1.6f, 1.6f, outlineStroke)
                for (ry in floatArrayOf(7.0f, 12.0f, 17.0f)) {
                    canvas.drawLine(3.4f, ry, 8.6f, ry, cutStroke)
                    canvas.drawLine(15.4f, ry, 20.6f, ry, cutStroke)
                }
                // Center dashed arc dots
                val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.style = Paint.Style.STROKE
                    color = origFillColor
                    alpha = origFillAlpha
                    strokeWidth = 1.35f
                    strokeCap = Paint.Cap.ROUND
                }
                canvas.drawLine(12f, 2.0f, 12f, 4.6f, arcPaint)
                canvas.drawLine(12f, 6.2f, 12f, 8.4f, arcPaint)
                canvas.drawLine(12f, 15.6f, 12f, 17.8f, arcPaint)
                canvas.drawLine(12f, 19.4f, 12f, 22.0f, arcPaint)
                path.reset()
                path.moveTo(12f, 8.5f); path.lineTo(14.2f, 12f); path.lineTo(12f, 15.5f); path.lineTo(9.8f, 12f); path.close()
                canvas.drawPath(path, fillPaint)
            }
            "siren" -> {
                // Megaphone horn + handle + seam line + 2 curved sound-wave arcs
                outlineStroke.strokeWidth = 0.6f
                path.reset()
                path.moveTo(1.2f, 10.0f); path.lineTo(6.4f, 9.0f); path.lineTo(13.8f, 3.6f)
                path.lineTo(13.8f, 20.4f); path.lineTo(6.4f, 15.0f); path.lineTo(1.2f, 14.0f); path.close()
                canvas.drawPath(path, fillPaint)
                canvas.drawPath(path, outlineStroke)

                path.reset()
                path.moveTo(4.2f, 15.0f); path.lineTo(7.0f, 15.0f); path.lineTo(8.2f, 20.8f); path.lineTo(5.2f, 20.8f); path.close()
                canvas.drawPath(path, fillPaint)
                canvas.drawPath(path, outlineStroke)

                cutStroke.strokeWidth = 0.95f
                canvas.drawLine(6.4f, 9.4f, 6.4f, 14.6f, cutStroke)

                // Curved sound wave arcs
                val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.style = Paint.Style.STROKE
                    color = origFillColor
                    alpha = origFillAlpha
                    strokeWidth = 2.0f
                    strokeCap = Paint.Cap.ROUND
                }
                canvas.drawArc(RectF(11.6f, 7.6f, 17.6f, 16.4f), -52f, 104f, false, wavePaint)
                wavePaint.strokeWidth = 1.9f
                canvas.drawArc(RectF(12.6f, 4.2f, 21.4f, 19.8f), -52f, 104f, false, wavePaint)
            }
            "bell" -> {
                // Curved bell + vibration wave arcs + bottom band + clapper
                val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.style = Paint.Style.STROKE
                    color = origFillColor
                    alpha = origFillAlpha
                    strokeWidth = 1.75f
                    strokeCap = Paint.Cap.ROUND
                }
                canvas.drawArc(RectF(1.4f, 4.8f, 9.4f, 15.2f), 140f, 52f, false, wavePaint)
                canvas.drawArc(RectF(14.6f, 4.8f, 22.6f, 15.2f), -12f, 52f, false, wavePaint)

                outlineStroke.strokeWidth = 0.65f
                path.reset()
                path.moveTo(12f, 2.2f)
                path.cubicTo(13.2f, 2.2f, 13.7f, 3.2f, 13.7f, 4.5f)
                path.cubicTo(16.8f, 5.2f, 18.3f, 7.6f, 18.3f, 10.4f)
                path.lineTo(18.3f, 14.8f); path.lineTo(20.4f, 17.2f); path.lineTo(20.4f, 18.8f)
                path.lineTo(3.6f, 18.8f); path.lineTo(3.6f, 17.2f); path.lineTo(5.7f, 14.8f)
                path.lineTo(5.7f, 10.4f)
                path.cubicTo(5.7f, 7.6f, 7.2f, 5.2f, 10.3f, 4.5f)
                path.cubicTo(10.3f, 3.2f, 10.8f, 2.2f, 12f, 2.2f)
                path.close()
                canvas.drawPath(path, fillPaint)
                canvas.drawPath(path, outlineStroke)

                cutStroke.strokeWidth = 0.95f
                canvas.drawLine(6.4f, 15.0f, 17.6f, 15.0f, cutStroke)
                canvas.drawArc(RectF(9.2f, 16.4f, 14.8f, 22.0f), 0f, 180f, true, fillPaint)
                canvas.drawArc(RectF(9.2f, 16.4f, 14.8f, 22.0f), 0f, 180f, true, outlineStroke)
            }
            "protocol" -> {
                // Octagonal lockdown seal + inner bevel + keyhole cutout
                path.reset()
                path.moveTo(7.6f, 1.6f); path.lineTo(16.4f, 1.6f)
                path.lineTo(22.4f, 7.6f); path.lineTo(22.4f, 16.4f)
                path.lineTo(16.4f, 22.4f); path.lineTo(7.6f, 22.4f)
                path.lineTo(1.6f, 16.4f); path.lineTo(1.6f, 7.6f); path.close()
                canvas.drawPath(path, fillPaint)
                outlineStroke.strokeWidth = 0.7f
                canvas.drawPath(path, outlineStroke)

                path.reset()
                path.moveTo(8.9f, 4.2f); path.lineTo(15.1f, 4.2f)
                path.lineTo(19.8f, 8.9f); path.lineTo(19.8f, 15.1f)
                path.lineTo(15.1f, 19.8f); path.lineTo(8.9f, 19.8f)
                path.lineTo(4.2f, 15.1f); path.lineTo(4.2f, 8.9f); path.close()
                cutStroke.strokeWidth = 0.9f
                canvas.drawPath(path, cutStroke)

                canvas.drawCircle(12f, 10.2f, 2.9f, cutFill)
                path.reset()
                path.moveTo(10.4f, 11.4f); path.lineTo(13.6f, 11.4f)
                path.lineTo(14.7f, 17.0f); path.lineTo(9.3f, 17.0f); path.close()
                canvas.drawPath(path, cutFill)
            }
            "lockdown" -> {
                // No-entry ring + thick diagonal slash
                canvas.drawCircle(12f, 12f, 10.4f, fillPaint)
                outlineStroke.strokeWidth = 0.7f
                canvas.drawCircle(12f, 12f, 10.4f, outlineStroke)
                canvas.drawCircle(12f, 12f, 6.8f, cutFill)
                val slashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.style = Paint.Style.STROKE
                    color = origFillColor
                    alpha = origFillAlpha
                    strokeWidth = 3.2f
                    strokeCap = Paint.Cap.BUTT
                }
                canvas.drawLine(6.4f, 17.6f, 17.6f, 6.4f, slashPaint)
            }
            "dispatch" -> {
                // 3 tactical chevron arrow blocks, mirrored on M5~M8 (modIdx >= 4)
                canvas.save()
                if (modIdx >= 4) {
                    canvas.translate(24f, 0f)
                    canvas.scale(-1f, 1f)
                }
                outlineStroke.strokeWidth = 0.58f
                val offsets = floatArrayOf(1.2f, 8.0f, 14.8f)
                for (ox in offsets) {
                    path.reset()
                    path.moveTo(ox, 4.6f); path.lineTo(ox + 4.2f, 4.6f); path.lineTo(ox + 8.6f, 12.0f)
                    path.lineTo(ox + 4.2f, 19.4f); path.lineTo(ox, 19.4f); path.lineTo(ox + 4.2f, 12.0f); path.close()
                    canvas.drawPath(path, fillPaint)
                    canvas.drawPath(path, outlineStroke)
                }
                canvas.restore()
            }
            "voltage" -> {
                // Hexagonal badge + sharp lightning bolt cutout
                path.reset()
                path.moveTo(12f, 1.4f); path.lineTo(22.0f, 7.0f); path.lineTo(22.0f, 17.0f)
                path.lineTo(12f, 22.6f); path.lineTo(2.0f, 17.0f); path.lineTo(2.0f, 7.0f); path.close()
                canvas.drawPath(path, fillPaint)
                outlineStroke.strokeWidth = 0.7f
                canvas.drawPath(path, outlineStroke)

                path.reset()
                path.moveTo(13.8f, 4.2f); path.lineTo(6.8f, 13.0f); path.lineTo(11.4f, 13.0f)
                path.lineTo(10.0f, 19.8f); path.lineTo(17.6f, 10.6f); path.lineTo(13.0f, 10.6f); path.close()
                canvas.drawPath(path, cutFill)
            }
            "shield" -> {
                // Layered shield + inner bevel + medical cross cutout
                path.reset()
                path.moveTo(12f, 1.4f); path.lineTo(21.2f, 4.6f); path.lineTo(21.2f, 11.4f)
                path.cubicTo(21.2f, 17.0f, 17.3f, 20.8f, 12f, 22.6f)
                path.cubicTo(6.7f, 20.8f, 2.8f, 17.0f, 2.8f, 11.4f)
                path.lineTo(2.8f, 4.6f); path.close()
                canvas.drawPath(path, fillPaint)
                outlineStroke.strokeWidth = 0.7f
                canvas.drawPath(path, outlineStroke)

                path.reset()
                path.moveTo(12f, 3.8f); path.lineTo(19.0f, 6.2f); path.lineTo(19.0f, 11.3f)
                path.cubicTo(19.0f, 15.6f, 16.1f, 18.5f, 12f, 20.0f)
                path.cubicTo(7.9f, 18.5f, 5.0f, 15.6f, 5.0f, 11.3f)
                path.lineTo(5.0f, 6.2f); path.close()
                cutStroke.strokeWidth = 0.8f
                canvas.drawPath(path, cutStroke)

                canvas.drawRoundRect(10.2f, 6.8f, 13.8f, 16.2f, 0.6f, 0.6f, cutFill)
                canvas.drawRoundRect(7.3f, 9.7f, 16.7f, 13.3f, 0.6f, 0.6f, cutFill)
            }
            else -> { // triangle (stealth warning + inner bevel + bold '!' + optional 4-phase flash)
                val bodyColor: Int
                val borderColor: Int
                val bangColor: Int
                if (triFlashPhase >= 0f) {
                    val tp = triFlashPhase.mod(1.0f)
                    when {
                        tp < 0.25f -> {
                            bodyColor = 0xFFFF1428.toInt(); borderColor = Color.WHITE; bangColor = Color.WHITE
                        }
                        tp < 0.50f -> {
                            bodyColor = Color.WHITE; borderColor = 0xFFFF1428.toInt(); bangColor = 0xFF0B0F14.toInt()
                        }
                        tp < 0.75f -> {
                            bodyColor = 0xFFFFB800.toInt(); borderColor = 0xFF05070A.toInt(); bangColor = 0xFF05070A.toInt()
                        }
                        else -> {
                            bodyColor = 0xFF070A0F.toInt(); borderColor = 0xFFFFE600.toInt(); bangColor = 0xFFFFE600.toInt()
                        }
                    }
                } else {
                    bodyColor = origFillColor
                    borderColor = cutoutColor
                    bangColor = cutoutColor
                }

                path.reset()
                path.moveTo(12f, 2.2f); path.lineTo(22.0f, 20.6f); path.lineTo(2.0f, 20.6f); path.close()
                fillPaint.color = bodyColor
                fillPaint.alpha = origFillAlpha
                canvas.drawPath(path, fillPaint)

                val triBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.style = Paint.Style.STROKE
                    color = borderColor
                    alpha = origFillAlpha
                    strokeWidth = if (triFlashPhase >= 0f) 1.55f else 1.1f
                    strokeJoin = Paint.Join.ROUND
                }
                canvas.drawPath(path, triBorder)

                // Inner subtle translucent white bevel triangle
                path.reset()
                path.moveTo(12f, 5.5f); path.lineTo(19.0f, 18.6f); path.lineTo(5.0f, 18.6f); path.close()
                val innerBevel = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.style = Paint.Style.STROKE
                    color = Color.WHITE
                    alpha = (origFillAlpha * 0.48f).roundToInt().coerceIn(30, 140)
                    strokeWidth = 0.7f
                    strokeJoin = Paint.Join.ROUND
                }
                canvas.drawPath(path, innerBevel)

                // Bold exclamation mark
                val bangPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.style = Paint.Style.STROKE
                    color = bangColor
                    alpha = origFillAlpha
                    strokeWidth = 2.25f
                    strokeCap = Paint.Cap.ROUND
                }
                canvas.drawLine(12f, 8.6f, 12f, 13.9f, bangPaint)
                canvas.drawLine(12f, 16.5f, 12f, 17.4f, bangPaint)
            }
        }

        canvas.restore()

        fillPaint.color = origFillColor
        fillPaint.alpha = origFillAlpha
        strokePaint.color = origStrokeColor
        strokePaint.strokeWidth = origStrokeWidth
        strokePaint.style = origStrokeStyle
        strokePaint.strokeCap = origStrokeCap
        strokePaint.strokeJoin = origStrokeJoin
    }

    /**
     * 갤럭시 Z 폴드5 실기기 네이티브 8모듈 광학 LED 바 (v2.2.0 HDR 가산 블룸 엔진)
     * - PorterDuff.Mode.ADD 가산 혼합으로 웹 시뮬레이터(mix-blend-mode: screen) 동급 네온 발광 구현
     * - 다층 외곽 하우징 후광 + 두꺼운 유광 베젤(상단 42% 스페큘러) + 7개 발광 격벽
     * - 어두운 옵시디언 반사컵 소켓(HDR 명암비) + 고채도 4x3 원형 LED 알갱이 + 핀포인트 백색 코어
     * - 볼록 유리 렌즈 반사광(top gloss sweep) + 아나모픽 십자가 레이저 플레어 스파이크 + 스타버스트 글린트
     */
    internal class OpticalLightbarView(
        context: Context,
        private var config: UrgentVisualConfig,
        private var calm: Boolean
    ) : View(context) {
        private var phase = 0f
        private var settled = false
        private val addMode = PorterDuffXfermode(PorterDuff.Mode.ADD)
        private val housingPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val brushedPaint = Paint().apply {
            color = 0x0BFFFFFF
            strokeWidth = 1f
        }
        private val housingTopRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = 0x38FFFFFF.toInt()
        }
        private val chamferCatchPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val addBloomPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            xfermode = addMode
        }
        private val addStrokeGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            xfermode = addMode
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }
        private val addFlarePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            xfermode = addMode
        }
        private val bezelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
        }
        private val bezelTopSpecPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = 0x80FFFFFF.toInt()
            strokeCap = Paint.Cap.ROUND
        }
        private val bezelBotShadePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = 0x99000000.toInt()
            strokeCap = Paint.Cap.ROUND
        }
        private val septumPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.BUTT
        }
        private val bridgeFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val cellPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val cellStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val bafflePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = 0x99020408.toInt()
        }
        private val fresnelRibPaint = Paint().apply {
            color = 0x16FFFFFF
            strokeWidth = 1f
        }
        private val glossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val socketRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = 0x2E94A3B8.toInt()
        }
        private val socketPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = 0xFF020409.toInt()
        }
        private val dotCoronaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            xfermode = addMode
        }
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val dotInnerHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            xfermode = addMode
        }
        private val dotCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val stripePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val emblemGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            xfermode = addMode
        }
        private val emblemPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.WHITE
        }
        private val emblemStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = 0xE6030509.toInt()
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }
        private val boltWellPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = 0xFF070B12.toInt()
        }
        private val boltRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = 0xFF475569.toInt()
        }
        private val boltPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = 0xFFE2E8F0.toInt()
        }
        private val boltSlotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = 0xFF1E293B.toInt()
            strokeCap = Paint.Cap.ROUND
        }
        private val glintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            xfermode = addMode
            strokeCap = Paint.Cap.ROUND
        }
        private val bleedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            xfermode = addMode
        }
        private val rectF = RectF()
        private val modRect = RectF()
        private val stripePath = Path()
        private val shapePath = Path()
        private val flareRect = RectF()
        private val barClipPath = Path()
        private val modColorsCache = IntArray(8)
        private val modRawCache = FloatArray(8)
        private val modEnabledCache = BooleanArray(8)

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
            val factor = (satPct / 115f).coerceIn(1f, 1.7f)
            hsv[1] = (hsv[1] * factor).coerceIn(0f, 1f)
            hsv[2] = (hsv[2] * 1.06f).coerceIn(0f, 1f)
            return Color.HSVToColor(Color.alpha(colorInt), hsv)
        }

        private fun mixTowardWhite(colorInt: Int, frac: Float): Int {
            val t = frac.coerceIn(0f, 1f)
            val r = (Color.red(colorInt) + (255 - Color.red(colorInt)) * t).roundToInt()
            val g = (Color.green(colorInt) + (255 - Color.green(colorInt)) * t).roundToInt()
            val b = (Color.blue(colorInt) + (255 - Color.blue(colorInt)) * t).roundToInt()
            return Color.argb(Color.alpha(colorInt), r, g, b)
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
            else -> 0xFFFF1F35.toInt() to 0xFFFF1F35.toInt()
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
            if (calm || settled) return 0.82f
            val pat = config.opticalPattern.ifBlank { config.opticalPreset }
            val t = phase.mod(1.0f)
            val step = ((phase * 8f).toInt()).mod(8)
            val tick = (phase * 6f).toInt()
            val isLeft = idx < 4
            return when (pat) {
                "steady_all", "solid_hold" -> 0.98f
                "all_flash" -> {
                    val sub = (t * 8f).toInt()
                    if (sub == 0 || sub == 2 || sub == 4 || sub == 6) 1.0f else 0.08f
                }
                "odd_even" -> if ((idx % 2 == 0) == (tick % 2 == 0)) 1.0f else 0.09f
                "lr_split", "lr_full" -> {
                    val s8 = (t * 8f).toInt()
                    val leftOn = s8 == 0 || s8 == 2
                    val rightOn = s8 == 4 || s8 == 6
                    if (if (isLeft) leftOn else rightOn) 1.0f else 0.08f
                }
                "police_rb", "police" -> {
                    when {
                        t < 0.30f -> {
                            val sub = ((t / 0.30f) * 6f).toInt()
                            if (isLeft && sub % 2 == 0) 1.0f else 0.08f
                        }
                        t < 0.60f -> {
                            val sub = (((t - 0.30f) / 0.30f) * 6f).toInt()
                            if (!isLeft && sub % 2 == 0) 1.0f else 0.08f
                        }
                        t < 0.84f -> {
                            val sub = (((t - 0.60f) / 0.24f) * 6f).toInt()
                            val pairA = idx == 0 || idx == 1 || idx == 4 || idx == 5
                            if ((sub % 2 == 0) == pairA) 1.0f else 0.08f
                        }
                        else -> {
                            val sub = (((t - 0.84f) / 0.16f) * 4f).toInt()
                            if (sub % 2 == 0) 1.0f else 0.10f
                        }
                    }
                }
                "police_chase" -> {
                    val s8 = (t * 8f).toInt()
                    val redA = s8 % 8
                    val redB = (s8 + 1) % 8
                    val bluA = (s8 + 4) % 8
                    val bluB = (s8 + 5) % 8
                    if (idx == redA || idx == redB || idx == bluA || idx == bluB) 1.0f else 0.08f
                }
                "seq_run" -> if (idx == step) 1.0f else 0.09f
                "laser_scan", "bounce" -> {
                    val p2 = (phase * 1.4f).mod(2.0f)
                    val pos = if (p2 <= 1f) p2 * 7f else (2f - p2) * 7f
                    val dist = abs(idx - pos)
                    when {
                        dist < 0.70f -> 1.0f
                        dist < 1.65f -> (1f - (dist - 0.55f) / 1.15f).coerceIn(0.08f, 1f)
                        else -> 0.08f
                    }
                }
                "double_split" -> {
                    val d1 = abs(idx - 1.5f)
                    val d2 = abs(idx - 5.5f)
                    val w = (phase * 4f) % 2.2f
                    if (abs(d1 - w) < 0.85f || abs(d2 - w) < 0.85f) 1.0f else 0.10f
                }
                "edge_in" -> {
                    val dist = 3.5f - abs(idx - 3.5f)
                    val w = (phase * 4f) % 4f
                    if (abs(dist - w) < 1.15f) 1.0f else 0.09f
                }
                "localizer", "center_blast" -> {
                    val dist = abs(idx - 3.5f)
                    val w = (phase * 4f) % 4f
                    if (abs(dist - w) < 1.15f) 1.0f else 0.09f
                }
                "tactical_3" -> {
                    val burst = tick.mod(6)
                    if (burst < 3) if (isLeft && tick % 2 == 0 || !isLeft && tick % 2 == 1) 1.0f else 0.12f else 0.08f
                }
                "quad_slam" -> {
                    val seq = intArrayOf(0, 1, 2, 3, 2, 1)
                    val block = seq[(t * seq.size).toInt().mod(seq.size)]
                    if (idx / 2 == block) 1.0f else 0.09f
                }
                "alt_4color", "four_hazard" -> if ((idx % 4) == (step % 4)) 1.0f else 0.22f
                "searchlight" -> {
                    val sweep = step % 4
                    if ((idx % 4) == sweep || (7 - idx) % 4 == sweep) 1.0f else 0.22f
                }
                else -> {
                    val leftOn = (tick % 2) == 0
                    if (isLeft == leftOn) 1.0f else 0.09f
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
            else -> if (Color.luminance(baseColor) > 0.72f) 0xFF05070C.toInt() else Color.WHITE
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val d = resources.displayMetrics.density
            val insetY = (h * 0.155f).coerceIn(5.5f * d, 16f * d)
            val insetX = 6f * d
            val barLeft = insetX
            val barTop = insetY
            val barRight = w - insetX
            val barBottom = h - insetY
            val barW = (barRight - barLeft).coerceAtLeast(16f)
            val barH = (barBottom - barTop).coerceAtLeast(18f)
            val radius = (barH * 0.17f).coerceIn(6f * d, 10.5f * d)
            val modRadius = (barH * 0.085f).coerceIn(3f * d, 5.4f * d)
            val glowFactor = (config.opticalGlowPct / 135f).coerceIn(0.45f, 1.85f)
            val brightFactor = (config.opticalBrightnessPct.coerceIn(50, 200) / 120f)
            val isFrameOnly = config.opticalFrameMode == "frame_only"
            val isFrameOn = config.opticalFrameMode != "frame_off"
            val (fcL, fcR) = frameColorPair()

            val padX = (if (barH >= 50f * d) 8.5f else 6.2f) * d
            val padY = (if (barH >= 50f * d) 5.8f else 4.4f) * d
            val gap = (if (barH >= 50f * d) 3.8f else 2.8f) * d
            val centerExtraGap = (if (barH >= 50f * d) 4.0f else 2.8f) * d
            val availW = (barW - padX * 2f - gap * 7f - centerExtraGap).coerceAtLeast(16f)
            val modW = availW / 8f
            val modH = (barH - padY * 2f).coerceAtLeast(10f)

            fun modLeftAt(idx: Int): Float {
                val bridgeShift = if (idx >= 4) centerExtraGap else 0f
                return barLeft + padX + idx * (modW + gap) + bridgeShift
            }

            // 사전 캐시 (인접 모듈 물리적 빛 번짐 계산용)
            for (idx in 0 until 8) {
                val enabled = !isFrameOnly && ((config.opticalModuleMask shr idx) and 1) == 1
                modEnabledCache[idx] = enabled
                modColorsCache[idx] = when (config.opticalCellFillMode) {
                    "cycle" -> cycleColor(phase * 0.5f + idx * 0.12f)
                    else -> moduleBaseColor(idx)
                }
                modRawCache[idx] = if (enabled) (moduleIntensity(idx) * brightFactor).coerceIn(0.08f, 1.45f) else 0.04f
            }

            // 1) 다층 외곽 하우징 네온 후광 (.qac-lx.frame-on::after — ADD 가산 혼합)
            if (isFrameOn) {
                val auraAlpha1 = (54f * glowFactor).roundToInt().coerceIn(16, 118)
                val auraAlpha2 = (94f * glowFactor).roundToInt().coerceIn(28, 168)
                val auraL1 = Color.argb(auraAlpha1, Color.red(fcL), Color.green(fcL), Color.blue(fcL))
                val auraR1 = Color.argb(auraAlpha1, Color.red(fcR), Color.green(fcR), Color.blue(fcR))
                val auraL2 = Color.argb(auraAlpha2, Color.red(fcL), Color.green(fcL), Color.blue(fcL))
                val auraR2 = Color.argb(auraAlpha2, Color.red(fcR), Color.green(fcR), Color.blue(fcR))

                rectF.set(barLeft - 0.5f * d, barTop - 0.5f * d, barRight + 0.5f * d, barBottom + 0.5f * d)
                addStrokeGlowPaint.strokeWidth = (13.0f * d * glowFactor).coerceIn(7f * d, 19.5f * d)
                addStrokeGlowPaint.shader = LinearGradient(barLeft, 0f, barRight, 0f, auraL1, auraR1, Shader.TileMode.CLAMP)
                canvas.drawRoundRect(rectF, radius + 2f * d, radius + 2f * d, addStrokeGlowPaint)

                addStrokeGlowPaint.strokeWidth = (5.8f * d * glowFactor).coerceAtMost(9.5f * d)
                addStrokeGlowPaint.shader = LinearGradient(barLeft, 0f, barRight, 0f, auraL2, auraR2, Shader.TileMode.CLAMP)
                canvas.drawRoundRect(rectF, radius + 1f * d, radius + 1f * d, addStrokeGlowPaint)
                addStrokeGlowPaint.shader = null
            }

            // 2) 활성 모듈 외곽 방사형 대기 네온 블룸 (하우징 바깥 상하로 번짐 — ADD)
            for (idx in 0 until 8) {
                if (!modEnabledCache[idx]) continue
                val rawLevel = modRawCache[idx]
                if (rawLevel <= 0.24f) continue
                val left = modLeftAt(idx)
                val cx = left + modW * 0.5f
                val cy = barTop + padY + modH * 0.5f
                val baseColor = modColorsCache[idx]
                val haloR = max(modW, modH) * (1.06f * glowFactor).coerceIn(0.68f, 1.58f)
                val aCore = (rawLevel * 124f * glowFactor).roundToInt().coerceIn(22, 185)
                val aMid = (aCore * 0.42f).roundToInt().coerceIn(10, 96)
                val c0 = Color.argb(aCore, Color.red(baseColor), Color.green(baseColor), Color.blue(baseColor))
                val c1 = Color.argb(aMid, Color.red(baseColor), Color.green(baseColor), Color.blue(baseColor))
                addBloomPaint.shader = RadialGradient(
                    cx, cy, haloR,
                    intArrayOf(c0, c1, Color.TRANSPARENT),
                    floatArrayOf(0f, 0.52f, 1f),
                    Shader.TileMode.CLAMP
                )
                canvas.drawCircle(cx, cy, haloR, addBloomPaint)
            }
            addBloomPaint.shader = null

            // 3) CNC 아노다이즈드 티타늄 섀시 + 미세 수직 헤어라인 브러시드 질감
            rectF.set(barLeft, barTop, barRight, barBottom)
            barClipPath.reset()
            barClipPath.addRoundRect(rectF, radius, radius, Path.Direction.CW)

            housingPaint.shader = LinearGradient(
                0f, barTop, 0f, barBottom,
                intArrayOf(0xFF283449.toInt(), 0xFF101622.toInt(), 0xFF060910.toInt(), 0xFF020408.toInt()),
                floatArrayOf(0f, 0.22f, 0.62f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(rectF, radius, radius, housingPaint)
            housingPaint.shader = null

            canvas.save()
            canvas.clipPath(barClipPath)
            // 미세 수직 브러시드 메탈 스트라이에이션
            brushedPaint.strokeWidth = (0.7f * d).coerceAtLeast(1f)
            var bxLine = barLeft + 3f * d
            var stripeIdx = 0
            while (bxLine < barRight - 3f * d) {
                brushedPaint.color = if (stripeIdx % 2 == 0) 0x0CFFFFFF else 0x0A000000
                canvas.drawLine(bxLine, barTop, bxLine, barBottom, brushedPaint)
                bxLine += 2.6f * d
                stripeIdx++
            }
            // 상단 리세스 챔퍼 음영 트로프 (CNC 가공 깊이감)
            housingPaint.shader = LinearGradient(
                0f, barTop, 0f, barTop + 5f * d,
                intArrayOf(0x66000000, Color.TRANSPARENT),
                null,
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(barLeft, barTop + 1.2f * d, barRight, barTop + 5f * d, housingPaint)
            housingPaint.shader = null
            canvas.restore()

            // 4) 두꺼운 유광 하우징 프레임 + 듀얼 CNC 상단 스페큘러 + 7개 발광 격벽 + 중앙 티타늄 브릿지(M4|M5)
            if (isFrameOn) {
                val bezelW = (2.6f * d * glowFactor.coerceAtMost(1.22f)).coerceIn(2.0f * d, 3.6f * d)
                rectF.set(barLeft + bezelW * 0.5f, barTop + bezelW * 0.5f, barRight - bezelW * 0.5f, barBottom - bezelW * 0.5f)
                bezelPaint.strokeWidth = bezelW
                bezelPaint.shader = LinearGradient(barLeft, 0f, barRight, 0f, fcL, fcR, Shader.TileMode.CLAMP)
                canvas.drawRoundRect(rectF, radius, radius, bezelPaint)
                bezelPaint.shader = null

                // 중앙 수평 집중 사파이어 캐치라이트 (가장자리로 부드럽게 사라짐)
                chamferCatchPaint.strokeWidth = (1.05f * d).coerceAtLeast(1f)
                chamferCatchPaint.shader = LinearGradient(
                    barLeft + radius, 0f, barRight - radius, 0f,
                    intArrayOf(Color.TRANSPARENT, 0xCCFFFFFF.toInt(), 0xFFFFFFFF.toInt(), 0xCCFFFFFF.toInt(), Color.TRANSPARENT),
                    floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f),
                    Shader.TileMode.CLAMP
                )
                canvas.drawLine(barLeft + radius, barTop + 0.9f * d, barRight - radius, barTop + 0.9f * d, chamferCatchPaint)
                chamferCatchPaint.shader = null

                bezelBotShadePaint.strokeWidth = (1.1f * d).coerceAtLeast(1f)
                canvas.drawLine(barLeft + radius, barBottom - 0.9f * d, barRight - radius, barBottom - 0.9f * d, bezelBotShadePaint)

                // 모듈 격벽 7개 (중앙 sep==3은 가공 티타늄 센터 브릿지)
                for (sep in 0 until 7) {
                    val leftEnd = modLeftAt(sep) + modW
                    val rightStart = modLeftAt(sep + 1)
                    val sepX = (leftEnd + rightStart) * 0.5f
                    if (sep == 3) {
                        val bw = (rightStart - leftEnd).coerceAtLeast(4f * d) * 0.78f
                        bridgeFillPaint.shader = LinearGradient(
                            sepX - bw * 0.5f, 0f, sepX + bw * 0.5f, 0f,
                            intArrayOf(0xFF0A0F18.toInt(), 0xFF334155.toInt(), 0xFF0A0F18.toInt()),
                            floatArrayOf(0f, 0.5f, 1f),
                            Shader.TileMode.CLAMP
                        )
                        rectF.set(sepX - bw * 0.5f, barTop + 1.8f * d, sepX + bw * 0.5f, barBottom - 1.8f * d)
                        canvas.drawRoundRect(rectF, 1.5f * d, 1.5f * d, bridgeFillPaint)
                        bridgeFillPaint.shader = null

                        // 센터 브릿지 중앙 백색 마이크로 핀 2점
                        canvas.drawCircle(sepX, barTop + barH * 0.28f, 0.85f * d, boltPaint)
                        canvas.drawCircle(sepX, barTop + barH * 0.72f, 0.85f * d, boltPaint)
                    } else {
                        val sepBase = if (sep >= 4) fcR else fcL
                        val glowAlpha = (108f * glowFactor).roundToInt().coerceIn(36, 170)
                        addStrokeGlowPaint.strokeWidth = (3.4f * d).coerceAtLeast(2.2f)
                        addStrokeGlowPaint.color = Color.argb(glowAlpha, Color.red(sepBase), Color.green(sepBase), Color.blue(sepBase))
                        canvas.drawLine(sepX, barTop + 2.5f * d, sepX, barBottom - 2.5f * d, addStrokeGlowPaint)

                        septumPaint.strokeWidth = (1.5f * d).coerceAtLeast(1.2f)
                        septumPaint.color = Color.argb(230, Color.red(sepBase), Color.green(sepBase), Color.blue(sepBase))
                        canvas.drawLine(sepX, barTop + 2.2f * d, sepX, barBottom - 2.2f * d, septumPaint)
                    }
                }
            } else {
                housingTopRimPaint.strokeWidth = (0.95f * d).coerceAtLeast(1f)
                rectF.set(barLeft + 0.5f * d, barTop + 0.5f * d, barRight - 0.5f * d, barBottom - 0.5f * d)
                canvas.drawRoundRect(rectF, radius, radius, housingTopRimPaint)

                // 프레임 OFF 시에도 상단 사파이어 캐치라이트 유지
                chamferCatchPaint.strokeWidth = (0.9f * d).coerceAtLeast(1f)
                chamferCatchPaint.shader = LinearGradient(
                    barLeft + radius, 0f, barRight - radius, 0f,
                    intArrayOf(Color.TRANSPARENT, 0x66FFFFFF, Color.TRANSPARENT),
                    null,
                    Shader.TileMode.CLAMP
                )
                canvas.drawLine(barLeft + radius, barTop + 0.9f * d, barRight - radius, barTop + 0.9f * d, chamferCatchPaint)
                chamferCatchPaint.shader = null
            }

            // 모서리 카운터성크 톡스(Torx)/육각 패스너 4개 (홈 + 금속 플랜지 + 상단 반사)
            val bOffX = barLeft + 4.1f * d
            val bOffR = barRight - 4.1f * d
            val bOffT = barTop + 3.9f * d
            val bOffB = barBottom - 3.9f * d
            val bWell = 2.15f * d
            val bRad = 1.25f * d
            boltRimPaint.strokeWidth = (0.7f * d).coerceAtLeast(0.8f)
            boltSlotPaint.strokeWidth = (0.65f * d).coerceAtLeast(0.75f)
            for ((bx, by) in arrayOf(bOffX to bOffT, bOffR to bOffT, bOffX to bOffB, bOffR to bOffB)) {
                canvas.drawCircle(bx, by, bWell, boltWellPaint)
                canvas.drawCircle(bx, by, bWell, boltRimPaint)
                canvas.drawCircle(bx, by, bRad, boltPaint)
                canvas.drawLine(bx - bRad * 0.55f, by - bRad * 0.55f, bx + bRad * 0.55f, by + bRad * 0.55f, boltSlotPaint)
            }

            // 5) HDR 고대비 M1~M8 광학 모듈 8개 + 프레넬 마이크로 홈 + 인접 모듈 물리적 빛 번짐
            for (idx in 0 until 8) {
                val enabled = modEnabledCache[idx]
                val left = modLeftAt(idx)
                modRect.set(left, barTop + padY, left + modW, barTop + padY + modH)

                val baseColor = modColorsCache[idx]
                val rawLevel = modRawCache[idx]
                val levelClamped = rawLevel.coerceIn(0.04f, 1.0f)

                // 깊은 옵시디언 소켓 베이스 (OFF 시 HDR 완전 암전 대비)
                cellPaint.shader = null
                cellPaint.color = 0xFF030509.toInt()
                canvas.drawRoundRect(modRect, modRadius, modRadius, cellPaint)

                canvas.save()
                stripePath.reset()
                stripePath.addRoundRect(modRect, modRadius, modRadius, Path.Direction.CW)
                canvas.clipPath(stripePath)

                // 네모칸 내부 발광 모드 (색온도 전이 HDR 코어: 순백 → 고휘도 틴트 → 순수 고채도 원색 → 딥 옵시디언 림)
                if (enabled && config.opticalCellFillMode != "border_only" && config.opticalCellFillMode != "off") {
                    val hotCore = mixTowardWhite(baseColor, if (rawLevel > 0.65f) 0.42f else 0.14f)
                    val topA = (levelClamped * 230f * glowFactor.coerceAtMost(1.22f)).roundToInt().coerceIn(20, 248)
                    val botA = (topA * 0.66f).roundToInt().coerceIn(14, 200)
                    cellPaint.shader = LinearGradient(
                        modRect.left, modRect.top, modRect.left, modRect.bottom,
                        intArrayOf(
                            Color.argb(topA, Color.red(hotCore), Color.green(hotCore), Color.blue(hotCore)),
                            Color.argb(topA, Color.red(baseColor), Color.green(baseColor), Color.blue(baseColor)),
                            Color.argb(botA, (Color.red(baseColor) * 0.68f).roundToInt(), (Color.green(baseColor) * 0.68f).roundToInt(), (Color.blue(baseColor) * 0.68f).roundToInt())
                        ),
                        floatArrayOf(0f, 0.34f, 1f),
                        Shader.TileMode.CLAMP
                    )
                    canvas.drawRect(modRect, cellPaint)
                    cellPaint.shader = null

                    if (rawLevel > 0.28f) {
                        val spotR = max(modW, modH) * 0.72f
                        val spotA = (levelClamped * 120f * glowFactor.coerceAtMost(1.3f)).roundToInt().coerceIn(16, 175)
                        addBloomPaint.shader = RadialGradient(
                            modRect.centerX(), modRect.centerY(), spotR,
                            intArrayOf(
                                Color.argb(spotA, 255, 255, 255),
                                Color.argb((spotA * 0.9f).roundToInt(), Color.red(baseColor), Color.green(baseColor), Color.blue(baseColor)),
                                Color.TRANSPARENT
                            ),
                            floatArrayOf(0f, 0.34f, 1f),
                            Shader.TileMode.CLAMP
                        )
                        canvas.drawCircle(modRect.centerX(), modRect.centerY(), spotR, addBloomPaint)
                        addBloomPaint.shader = null
                    }
                }

                // 인접 모듈 물리적 빛 번짐 (좌/우 이웃 모듈이 강하게 발광하면 안쪽 베벨 벽면에 반사광 형성)
                if (idx > 0 && modEnabledCache[idx - 1] && modRawCache[idx - 1] > 0.45f) {
                    val nbCol = modColorsCache[idx - 1]
                    val bleedA = ((modRawCache[idx - 1] - 0.35f) * 95f * glowFactor.coerceAtMost(1.3f)).roundToInt().coerceIn(14, 115)
                    bleedPaint.shader = LinearGradient(
                        modRect.left, 0f, modRect.left + modW * 0.42f, 0f,
                        Color.argb(bleedA, Color.red(nbCol), Color.green(nbCol), Color.blue(nbCol)),
                        Color.TRANSPARENT,
                        Shader.TileMode.CLAMP
                    )
                    canvas.drawRect(modRect.left, modRect.top, modRect.left + modW * 0.42f, modRect.bottom, bleedPaint)
                    bleedPaint.shader = null
                }
                if (idx < 7 && modEnabledCache[idx + 1] && modRawCache[idx + 1] > 0.45f) {
                    val nbCol = modColorsCache[idx + 1]
                    val bleedA = ((modRawCache[idx + 1] - 0.35f) * 95f * glowFactor.coerceAtMost(1.3f)).roundToInt().coerceIn(14, 115)
                    bleedPaint.shader = LinearGradient(
                        modRect.right, 0f, modRect.right - modW * 0.42f, 0f,
                        Color.argb(bleedA, Color.red(nbCol), Color.green(nbCol), Color.blue(nbCol)),
                        Color.TRANSPARENT,
                        Shader.TileMode.CLAMP
                    )
                    canvas.drawRect(modRect.right - modW * 0.42f, modRect.top, modRect.right, modRect.bottom, bleedPaint)
                    bleedPaint.shader = null
                }

                // 황색 자동 빗금 또는 4색 빗금 경고무늬 (LED 알갱이 아래)
                val showStripe = enabled && rawLevel > 0.22f &&
                    (config.opticalPreset == "four_hazard" || (config.opticalHazardStripe && isYellowColor(baseColor)))
                if (showStripe) {
                    stripePaint.color = 0xB804060A.toInt()
                    stripePaint.strokeWidth = 2.0f * d
                    var sx = modRect.left - modH
                    while (sx < modRect.right + modH) {
                        canvas.drawLine(sx, modRect.bottom, sx + modH * 0.72f, modRect.top, stripePaint)
                        sx += 5.0f * d
                    }
                }

                // 수평 프레넬 광학 마이크로 리브 (실제 폴리카보네이트 렌즈 굴절 질감)
                fresnelRibPaint.strokeWidth = (0.65f * d).coerceAtLeast(0.75f)
                val ribCount = 5
                for (r in 1 until ribCount) {
                    val ry = modRect.top + (modH * r / ribCount)
                    fresnelRibPaint.color = if (r == 1) 0x22FFFFFF else 0x10FFFFFF
                    canvas.drawLine(modRect.left, ry, modRect.right, ry, fresnelRibPaint)
                }

                canvas.restore()

                // 4x3 원형 LED 알갱이 매트릭스 (깊은 반사컵 소켓 + 가산 코로나 + 고채도 돔 + 백색 필라멘트)
                val dotGain = when (config.opticalDotMatrix) {
                    "off" -> 0f
                    "subtle" -> 0.48f
                    "strobe" -> if (((phase * 12f).toInt() + idx) % 2 == 0) 1.0f else 0.14f
                    "pulse" -> 0.32f + 0.68f * abs(sin(phase * 3.14f + idx * 0.6f))
                    "beat" -> 0.24f + 0.76f * abs(sin(phase * 6.28f))
                    else -> 1.0f
                }
                val dotStepX = modW / 5f
                val dotStepY = modH / 4f
                val dotRadius = min(dotStepX, dotStepY) * 0.35f

                if (config.opticalDotMatrix != "off") {
                    socketRingPaint.strokeWidth = (0.6f * d).coerceAtLeast(0.75f)
                    for (row in 1..3) {
                        val cy = modRect.top + row * dotStepY
                        for (col in 1..4) {
                            val cx = modRect.left + col * dotStepX
                            canvas.drawCircle(cx, cy, dotRadius * 1.18f, socketPaint)
                            canvas.drawCircle(cx, cy, dotRadius * 1.18f, socketRingPaint)
                        }
                    }
                }

                if (enabled && dotGain > 0f) {
                    val coronaAlpha = (levelClamped * dotGain * 118f * glowFactor.coerceAtMost(1.35f)).roundToInt().coerceIn(12, 188)
                    dotCoronaPaint.color = Color.argb(
                        coronaAlpha,
                        Color.red(baseColor),
                        Color.green(baseColor),
                        Color.blue(baseColor)
                    )
                    val dotAlpha = (levelClamped * dotGain * 255f).roundToInt().coerceIn(28, 255)
                    dotPaint.color = Color.argb(
                        dotAlpha,
                        Color.red(baseColor),
                        Color.green(baseColor),
                        Color.blue(baseColor)
                    )
                    val innerAlpha = ((rawLevel * dotGain * 145f).roundToInt()).coerceIn(0, 200)
                    dotInnerHaloPaint.color = Color.argb(innerAlpha, 255, 244, 244)
                    val coreAlpha = ((rawLevel * dotGain * 255f).roundToInt()).coerceIn(0, 255)
                    dotCorePaint.color = Color.argb(coreAlpha, 255, 255, 255)

                    for (row in 1..3) {
                        val cy = modRect.top + row * dotStepY
                        for (col in 1..4) {
                            val cx = modRect.left + col * dotStepX
                            canvas.drawCircle(cx, cy, dotRadius * 1.80f, dotCoronaPaint)
                            canvas.drawCircle(cx, cy, dotRadius * 0.92f, dotPaint)
                            if (rawLevel > 0.30f && dotGain > 0.34f) {
                                canvas.drawCircle(cx, cy, dotRadius * 0.56f, dotInnerHaloPaint)
                                canvas.drawCircle(cx, cy, dotRadius * 0.36f, dotCorePaint)
                            }
                        }
                    }
                }

                // 상단 볼록 폴리카보네이트 유리 렌즈 반사광 (Gloss Sweep) + 안티글레어 내부 배플 림
                canvas.save()
                stripePath.reset()
                stripePath.addRoundRect(modRect, modRadius, modRadius, Path.Direction.CW)
                canvas.clipPath(stripePath)
                glossPaint.shader = LinearGradient(
                    0f, modRect.top, 0f, modRect.top + modH * 0.44f,
                    intArrayOf(
                        if (enabled && rawLevel > 0.3f) 0x52FFFFFF.toInt() else 0x22FFFFFF.toInt(),
                        0x10FFFFFF.toInt(),
                        Color.TRANSPARENT
                    ),
                    floatArrayOf(0f, 0.48f, 1f),
                    Shader.TileMode.CLAMP
                )
                canvas.drawRect(modRect.left, modRect.top, modRect.right, modRect.top + modH * 0.44f, glossPaint)
                canvas.restore()
                glossPaint.shader = null

                // 안티글레어 내부 딥 다크 배플 링 (모듈 우물 깊이감)
                bafflePaint.strokeWidth = (1.1f * d).coerceAtLeast(1f)
                rectF.set(modRect.left + 0.8f * d, modRect.top + 0.8f * d, modRect.right - 0.8f * d, modRect.bottom - 0.8f * d)
                canvas.drawRoundRect(rectF, modRadius * 0.85f, modRadius * 0.85f, bafflePaint)

                // 16종 광학 모듈 단색 경보 렌즈
                val lensPulse = when (config.opticalLensStrobe) {
                    "indep" -> if (((phase * 10f).toInt() + idx) % 2 == 0) 1f else 0.2f
                    "breath" -> 0.35f + 0.65f * abs(sin(phase * 2.5f))
                    "alt" -> if ((idx % 2 == 0) == ((phase * 6f).toInt() % 2 == 0)) 1f else 0.15f
                    "solid" -> 1f
                    else -> levelClamped
                }
                if (enabled && config.opticalLensEnabled && lensPulse >= 0.30f) {
                    val cx = modRect.centerX()
                    val cy = modRect.centerY()
                    val s = min(modW, modH) * 0.35f
                    val lensCol = resolveLensColor(baseColor)
                    emblemGlowPaint.shader = RadialGradient(
                        cx, cy, s * 1.48f,
                        intArrayOf(
                            Color.argb((lensPulse * 125f).roundToInt().coerceIn(25, 175), Color.red(lensCol), Color.green(lensCol), Color.blue(lensCol)),
                            Color.TRANSPARENT
                        ),
                        floatArrayOf(0f, 1f),
                        Shader.TileMode.CLAMP
                    )
                    canvas.drawCircle(cx, cy, s * 1.48f, emblemGlowPaint)
                    emblemGlowPaint.shader = null

                    emblemPaint.color = lensCol
                    emblemPaint.alpha = (lensPulse * 255f).roundToInt().coerceIn(135, 255)
                    emblemStrokePaint.strokeWidth = 1.25f * d
                    val triPhase = if (!calm && !settled && config.opticalLensStyle == "triangle" && config.opticalLensColor == "auto") {
                        (phase * 0.72f + idx * 0.06f).mod(1.0f)
                    } else {
                        -1f
                    }
                    drawOpticalLensGlyph(
                        canvas = canvas,
                        style = config.opticalLensStyle,
                        cx = cx,
                        cy = cy,
                        s = s,
                        fillPaint = emblemPaint,
                        strokePaint = emblemStrokePaint,
                        path = shapePath,
                        modIdx = idx,
                        cutoutColor = 0xFF06090E.toInt(),
                        triFlashPhase = triPhase
                    )
                }

                // 모듈 테두리 (border_only 시 이중 가산 발광)
                val borderAlpha = when {
                    config.opticalCellFillMode == "border_only" && enabled -> (levelClamped * 255f).roundToInt().coerceIn(145, 255)
                    enabled && rawLevel > 0.30f -> 240
                    else -> 64
                }
                if (enabled && (config.opticalCellFillMode == "border_only" || rawLevel > 0.55f)) {
                    addStrokeGlowPaint.strokeWidth = (if (config.opticalCellFillMode == "border_only") 3.2f else 2.2f) * d
                    addStrokeGlowPaint.color = Color.argb(
                        (levelClamped * 120f).roundToInt().coerceIn(24, 165),
                        Color.red(baseColor), Color.green(baseColor), Color.blue(baseColor)
                    )
                    canvas.drawRoundRect(modRect, modRadius, modRadius, addStrokeGlowPaint)
                }
                cellStrokePaint.strokeWidth = (if (config.opticalCellFillMode == "border_only") 1.7f else 1.0f) * d
                cellStrokePaint.color = Color.argb(
                    borderAlpha,
                    Color.red(if (enabled) baseColor else 0xFF334155.toInt()),
                    Color.green(if (enabled) baseColor else 0xFF334155.toInt()),
                    Color.blue(if (enabled) baseColor else 0xFF334155.toInt())
                )
                canvas.drawRoundRect(modRect, modRadius, modRadius, cellStrokePaint)
            }

            // 5-B) 전체 바 전면 사파이어 글래스 대각 반사 스윕 (실제 고급 광학 유리 질감)
            if (!calm && !settled) {
                canvas.save()
                canvas.clipPath(barClipPath)
                val sweepPos = (phase * 0.55f).mod(1.4f) - 0.2f
                val sx = barLeft + barW * sweepPos
                glossPaint.shader = LinearGradient(
                    sx - barW * 0.14f, barTop, sx + barW * 0.08f, barBottom,
                    intArrayOf(Color.TRANSPARENT, 0x16FFFFFF, 0x26FFFFFF, Color.TRANSPARENT),
                    floatArrayOf(0f, 0.42f, 0.55f, 1f),
                    Shader.TileMode.CLAMP
                )
                canvas.drawRect(barLeft, barTop, barRight, barBottom, glossPaint)
                canvas.restore()
                glossPaint.shader = null
            }

            // 6) 아나모픽 십자가 레이저 플레어 스파이크 (.qac-flare-h / .qac-flare-v — Unclipped ADD!)
            val flareGain = ((config.opticalGlowPct - 40) / 100f).coerceIn(0.35f, 1.45f) * (if (calm || settled) 0.40f else 1.0f)
            val isLocalizer = config.opticalPreset == "localizer" || config.opticalPattern == "localizer"
            for (idx in 0 until 8) {
                if (!modEnabledCache[idx]) continue
                val rawLevel = modRawCache[idx]
                if (rawLevel < 0.36f) continue
                val left = modLeftAt(idx)
                val cx = left + modW * 0.5f
                val cy = barTop + padY + modH * 0.5f
                val baseColor = modColorsCache[idx]

                val strength = ((rawLevel - 0.25f) * 1.15f * flareGain).coerceIn(0.18f, 1.25f)
                val rC = Color.red(baseColor)
                val gC = Color.green(baseColor)
                val bC = Color.blue(baseColor)
                val coreA = (strength * 238f).roundToInt().coerceIn(45, 255)
                val beamA = (strength * 142f).roundToInt().coerceIn(28, 192)
                val beamCol = Color.argb(beamA, rC, gC, bC)
                val whiteCol = Color.argb(coreA, 255, 255, 255)

                val hHalf = modW * (if (isLocalizer) 0.94f else 0.74f)
                val hGlowThick = (if (isLocalizer) 3.6f else 2.6f) * d * strength.coerceIn(0.7f, 1.35f)
                val hCoreThick = (if (isLocalizer) 1.45f else 1.1f) * d
                addFlarePaint.shader = LinearGradient(
                    cx - hHalf, cy, cx + hHalf, cy,
                    intArrayOf(Color.TRANSPARENT, beamCol, whiteCol, beamCol, Color.TRANSPARENT),
                    floatArrayOf(0f, 0.26f, 0.5f, 0.74f, 1f),
                    Shader.TileMode.CLAMP
                )
                flareRect.set(cx - hHalf, cy - hGlowThick, cx + hHalf, cy + hGlowThick)
                canvas.drawOval(flareRect, addFlarePaint)
                flareRect.set(cx - hHalf * 0.78f, cy - hCoreThick, cx + hHalf * 0.78f, cy + hCoreThick)
                canvas.drawOval(flareRect, addFlarePaint)

                val vHalf = modH * (if (isLocalizer) 0.90f else 0.70f)
                val vGlowThick = (if (isLocalizer) 3.0f else 2.1f) * d * strength.coerceIn(0.7f, 1.35f)
                val vCoreThick = (if (isLocalizer) 1.3f else 0.95f) * d
                addFlarePaint.shader = LinearGradient(
                    cx, cy - vHalf, cx, cy + vHalf,
                    intArrayOf(Color.TRANSPARENT, beamCol, whiteCol, beamCol, Color.TRANSPARENT),
                    floatArrayOf(0f, 0.28f, 0.5f, 0.72f, 1f),
                    Shader.TileMode.CLAMP
                )
                flareRect.set(cx - vGlowThick, cy - vHalf, cx + vGlowThick, cy + vHalf)
                canvas.drawOval(flareRect, addFlarePaint)
                flareRect.set(cx - vCoreThick, cy - vHalf * 0.80f, cx + vCoreThick, cy + vHalf * 0.80f)
                canvas.drawOval(flareRect, addFlarePaint)
                addFlarePaint.shader = null

                if (rawLevel > 0.62f) {
                    val burstR = min(modW, modH) * (0.32f * strength.coerceIn(0.7f, 1.25f))
                    addBloomPaint.shader = RadialGradient(
                        cx, cy, burstR,
                        intArrayOf(
                            Color.argb((strength * 215f).roundToInt().coerceIn(60, 245), 255, 255, 255),
                            Color.argb((strength * 118f).roundToInt().coerceIn(30, 175), rC, gC, bC),
                            Color.TRANSPARENT
                        ),
                        floatArrayOf(0f, 0.35f, 1f),
                        Shader.TileMode.CLAMP
                    )
                    canvas.drawCircle(cx, cy, burstR, addBloomPaint)
                    addBloomPaint.shader = null

                    val gx = cx + modW * 0.24f
                    val gy = cy - modH * 0.24f
                    val gs = (2.6f * d * strength).coerceIn(1.8f * d, 4.2f * d)
                    glintPaint.strokeWidth = (0.9f * d).coerceAtLeast(1f)
                    glintPaint.color = Color.argb((strength * 210f).roundToInt().coerceIn(60, 235), 255, 255, 255)
                    canvas.drawLine(gx - gs, gy, gx + gs, gy, glintPaint)
                    canvas.drawLine(gx, gy - gs, gx, gy + gs, glintPaint)
                }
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
        private val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x26CBD5E1
            strokeWidth = 1f
        }
        private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x45FF4A5C
            strokeWidth = 1.2f
        }
        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = 0x62FF2A3D
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = 0xB8FFFFFF.toInt()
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
            val amp = if (settled) h * 0.06f else h * 0.37f
            val midY = h / 2f
            val cyc = 5.5f
            val sp = phase * Math.PI.toFloat() * 4f

            // 미세 기준선(0dB) 점선 가이드
            axisPaint.strokeWidth = (0.7f * d).coerceAtLeast(1f)
            var gx = 0f
            while (gx < w) {
                canvas.drawLine(gx, midY, (gx + 3f * d).coerceAtMost(w), midY, axisPaint)
                gx += 6f * d
            }

            path.reset()
            val steps = 40
            tickPaint.strokeWidth = (0.9f * d).coerceAtLeast(1f)
            for (i in 0..steps) {
                val frac = i.toFloat() / steps.toFloat()
                val x = frac * w
                val wave = tanh(2.4f * sin(frac * cyc * 6.283f + sp))
                val y = midY - wave * amp
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                if (!settled && i % 4 == 0) {
                    canvas.drawLine(x, midY, x, midY - wave * amp * 0.55f, tickPaint)
                }
            }

            if (!settled) {
                glowPaint.strokeWidth = 3.8f * d
                canvas.drawPath(path, glowPaint)
            }
            strokePaint.color = if (settled) 0xFF552028.toInt() else 0xFFFF3B50.toInt()
            strokePaint.strokeWidth = 1.65f * d
            canvas.drawPath(path, strokePaint)

            if (!settled) {
                corePaint.strokeWidth = (0.65f * d).coerceAtLeast(0.8f)
                canvas.drawPath(path, corePaint)
            }
        }
    }

    /**
     * 잠금화면(ScreenOffAlertActivity) 전술 경보 카드용 플래그십 v2.4.0 드로어블
     * (브러시드 옵시디언 + 사파이어 상단 캐치라이트 + 크로노그래프 눈금 + 리벳 코너 브래킷 + 슬림 머시닝 해저드 띠)
     */
    internal class TacticalLockScreenCardDrawable(
        private val density: Float,
        private val accentColor: Int,
        private val radialTopColor: Int,
        private val chamferDp: Float = 16f,
        private val calm: Boolean = false
    ) : Drawable() {
        private var phase = 0f
        private val path = Path()
        private val innerPath = Path()
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val scanPaint = Paint().apply {
            color = 0x09FFFFFF
            strokeWidth = (0.8f * density).coerceAtLeast(1f)
        }
        private val tickPaint = Paint().apply {
            color = 0x2EFFFFFF
            strokeWidth = (0.8f * density).coerceAtLeast(1f)
        }
        private val catchPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (1.15f * density).coerceAtLeast(1f)
        }
        private val bracketPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (1.6f * density).coerceAtLeast(1.6f)
            strokeCap = Paint.Cap.SQUARE
        }
        private val rivetPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = 0xE6FFE59E.toInt()
        }
        private val innerRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = 0x26FFFFFF
            strokeWidth = (0.9f * density).coerceAtLeast(1f)
        }
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (2.4f * density).coerceAtLeast(2.8f)
        }
        private val hazardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val rotMatrix = Matrix()

        fun updatePhase(p: Float) {
            if (calm) return
            phase = p
            invalidateSelf()
        }

        private fun buildChamferPath(target: Path, w: Float, h: Float, ch: Float, ins: Float) {
            target.reset()
            target.moveTo(ch + ins * 0.4f, ins)
            target.lineTo(w - ins, ins)
            target.lineTo(w - ins, h - ch - ins * 0.4f)
            target.lineTo(w - ch - ins * 0.4f, h - ins)
            target.lineTo(ins, h - ins)
            target.lineTo(ins, ch + ins * 0.4f)
            target.close()
        }

        override fun draw(canvas: Canvas) {
            val w = bounds.width().toFloat()
            val h = bounds.height().toFloat()
            if (w <= 0f || h <= 0f) return
            val ch = (chamferDp * density).coerceAtMost(min(w, h) * 0.2f)

            buildChamferPath(path, w, h, ch, 0f)

            canvas.save()
            canvas.clipPath(path)

            // 1) 다층 옵시디언-크림슨 유리 섀시 그라데이션
            fillPaint.shader = RadialGradient(
                w * 0.5f, 0f, maxOf(w, h) * 0.94f,
                radialTopColor, 0xFF04060C.toInt(), Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, w, h, fillPaint)
            fillPaint.shader = null

            // 2) 초미세 브러시드 카본/스캔라인 텍스처
            val step = (3.5f * density).coerceAtLeast(3f)
            var sy = 0f
            while (sy < h) {
                canvas.drawLine(0f, sy, w, sy, scanPaint)
                sy += step
            }

            // 3) 상단 사파이어 글래스 수평 캐치라이트 (중앙 밝음 → 양 끝 페이드)
            catchPaint.shader = LinearGradient(
                ch, 0f, w - ch, 0f,
                intArrayOf(Color.TRANSPARENT, 0x66FFFFFF, 0xCCFFFFFF.toInt(), 0x66FFFFFF, Color.TRANSPARENT),
                floatArrayOf(0f, 0.22f, 0.5f, 0.78f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawLine(ch, 1.4f * density, w - 4f * density, 1.4f * density, catchPaint)
            catchPaint.shader = null

            // 4) 크로노그래프 마이크로 레인지파인더 눈금 (상단·하단 엣지)
            val tickStep = 9f * density
            var tx = ch + 12f * density
            var ti = 0
            while (tx < w - ch - 12f * density) {
                val th = if (ti % 5 == 0) 4.2f * density else 2.2f * density
                tickPaint.color = if (ti % 5 == 0) 0x45FFFFFF else 0x1EFFFFFF
                canvas.drawLine(tx, 3.2f * density, tx, 3.2f * density + th, tickPaint)
                canvas.drawLine(tx, h - 7.5f * density - th, tx, h - 7.5f * density, tickPaint)
                tx += tickStep
                ti++
            }

            // 5) 하단 슬림 머시닝 해저드 바 (4dp + 상단 글래스 림)
            val tapeH = 4f * density
            val stripeW = 11f * density
            val shift = if (calm) 0f else (phase * stripeW * 2f)
            hazardPaint.color = 0xFF0E0B07.toInt()
            canvas.drawRect(0f, h - tapeH, w, h, hazardPaint)
            hazardPaint.color = Color.argb(215, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
            var x = -stripeW * 2f + shift
            while (x < w + stripeW * 2f) {
                val sp = Path().apply {
                    moveTo(x, h)
                    lineTo(x + stripeW * 0.46f, h)
                    lineTo(x + stripeW * 0.46f + tapeH, h - tapeH)
                    lineTo(x + tapeH, h - tapeH)
                    close()
                }
                canvas.drawPath(sp, hazardPaint)
                x += stripeW
            }
            catchPaint.shader = null
            catchPaint.color = 0x44FFFFFF
            canvas.drawLine(0f, h - tapeH, w, h - tapeH, catchPaint)

            // 6) 4개 머시닝 메탈릭 L-브래킷 + 코너 마이크로 리벳
            bracketPaint.shader = LinearGradient(
                0f, 0f, w, h,
                intArrayOf(0xE6FFE59E.toInt(), 0xE6FFC22E.toInt(), 0xE6D99A14.toInt()),
                null,
                Shader.TileMode.CLAMP
            )
            val brLen = 13f * density
            val bx = 6.5f * density
            val bt = 6.5f * density
            val bb = h - 10.5f * density
            canvas.drawLine(bx, bt, bx + brLen, bt, bracketPaint)
            canvas.drawLine(bx, bt, bx, bt + brLen, bracketPaint)
            canvas.drawLine(w - bx, bt, w - bx - brLen, bt, bracketPaint)
            canvas.drawLine(w - bx, bt, w - bx, bt + brLen, bracketPaint)
            canvas.drawLine(bx, bb, bx + brLen, bb, bracketPaint)
            canvas.drawLine(bx, bb, bx, bb - brLen, bracketPaint)
            canvas.drawLine(w - bx, bb, w - bx - brLen, bb, bracketPaint)
            canvas.drawLine(w - bx, bb, w - bx, bb - brLen, bracketPaint)
            bracketPaint.shader = null

            val rRad = 1.15f * density
            canvas.drawCircle(bx + 2.5f * density, bt + 2.5f * density, rRad, rivetPaint)
            canvas.drawCircle(w - bx - 2.5f * density, bt + 2.5f * density, rRad, rivetPaint)
            canvas.drawCircle(bx + 2.5f * density, bb - 2.5f * density, rRad, rivetPaint)
            canvas.drawCircle(w - bx - 2.5f * density, bb - 2.5f * density, rRad, rivetPaint)

            canvas.restore()

            // 7) 이중 머시닝 베벨 테두리 (내부 얇은 글래스 림 + 외곽 회전 코닉 레이저 보더)
            buildChamferPath(innerPath, w, h, ch, 3.2f * density)
            canvas.drawPath(innerPath, innerRimPaint)

            if (calm) {
                borderPaint.shader = null
                borderPaint.color = accentColor
            } else {
                val darkEdge = Color.argb(
                    255,
                    (Color.red(accentColor) * 0.25f).roundToInt(),
                    (Color.green(accentColor) * 0.25f).roundToInt(),
                    (Color.blue(accentColor) * 0.25f).roundToInt()
                )
                val sweep = SweepGradient(
                    w / 2f, h / 2f,
                    intArrayOf(
                        darkEdge, accentColor, Color.WHITE, accentColor,
                        darkEdge, accentColor, Color.WHITE, accentColor, darkEdge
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

        override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {}

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }
}
