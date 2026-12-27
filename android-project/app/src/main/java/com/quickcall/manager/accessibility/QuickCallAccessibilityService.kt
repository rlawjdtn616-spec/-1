package com.quickcall.manager.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.quickcall.manager.MainActivity
import com.quickcall.manager.R
import com.quickcall.manager.alert.AlertFilterGate
import com.quickcall.manager.alert.AlertSampleLogger
import com.quickcall.manager.alert.OrderDeepLearningEngine
import com.quickcall.manager.alert.ScreenOffOrderBridge
import com.quickcall.manager.model.AlarmCategory
import com.quickcall.manager.model.AutoTouchBannerMode
import com.quickcall.manager.model.AutoTouchSpeedMode
import com.quickcall.manager.model.DetectionEvent
import com.quickcall.manager.model.OcrRunState
import com.quickcall.manager.model.QuickCallStateRepository
import com.quickcall.manager.model.QuickCallUiState
import com.quickcall.manager.model.UrgentAlertStyle
import com.quickcall.manager.ocr.AutoAcceptEvaluator
import com.quickcall.manager.ocr.ButtonDetector
import com.quickcall.manager.ocr.FoldDisplayMonitor
import com.quickcall.manager.ocr.KeywordMatcher
import com.quickcall.manager.ocr.PriceParser
import com.quickcall.manager.ocr.QuickType
import com.quickcall.manager.ocr.QuickTypeClassifier
import com.quickcall.manager.sound.SoundPlayer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.random.Random

/**
 * 화면 공유(MediaProjection) 없이도 접근성 윈도우 트리 + Accessibility takeScreenshot(Android 11+) OCR로
 * 오더카드의 청록색 '수락' / '수락하기' 버튼을 자동 인식·터치하는 서비스.
 *
 * - 한 건의 수락이 끝나거나 '수락'이 사라져도 자동 터치 옵션을 끄지 않고 계속 유지한다.
 * - 조건에 맞고 '수락' 버튼이 보이는 동안 사람처럼 자연스러운 간격/좌표로 계속 터치한다.
 * - '상세보기', '넘기기', 안내 팝업, 배정 완료 화면은 절대 터치하지 않는다.
 */
class QuickCallAccessibilityService : AccessibilityService() {

    enum class FrameSource {
        ACCESSIBILITY_NODES,
        A11Y_SCREENSHOT_OCR,
        MEDIA_PROJECTION_OCR
    }

    private data class AutoTouchSession(
        val source: FrameSource,
        val startedAtEpochMs: Long,
        val lastTapStartedEpochMs: Long,
        val nextTapDueEpochMs: Long,
        val tapCount: Int,
        val targetSummary: String,
        val cardKey: String = "",
        val burstRemaining: Int = 0
    )

    companion object {
        @Volatile
        private var activeInstance: QuickCallAccessibilityService? = null

        fun getInstance(): QuickCallAccessibilityService? = activeInstance

        private const val STANDALONE_SCAN_INTERVAL_MS = 220L
        private const val IDLE_POLL_INTERVAL_MS = 900L
        private const val SCREENSHOT_FALLBACK_INTERVAL_MS = 480L
        private const val SCREENSHOT_ACTIVE_TOUCH_INTERVAL_MS = 320L
        private const val CARD_EXHAUSTION_COOLDOWN_MS = 60_000L
        const val CHANNEL_ID_ALERT_V2 = "quickcall_urgent_alert_v2"
        const val CHANNEL_ID_CHECK_ALERT_V2 = "quickcall_check_alert_v2"
        const val CHANNEL_ID_SMALL_PRICE_ALERT_V2 = "quickcall_small_price_alert_v2"
        const val CHANNEL_ID_AUTO_TOUCH_HUD = "quickcall_auto_touch_hud_v1"
        const val ACTION_SWITCH_TO_MICRO_HUD = "com.quickcall.manager.ACTION_SWITCH_TO_MICRO_HUD"
        private const val NOTIFICATION_ID_ALERT = 1002
        private const val NOTIFICATION_ID_CHECK_ALERT = 1003
        private const val NOTIFICATION_ID_SMALL_PRICE_ALERT = 1004
        private const val NOTIFICATION_ID_AUTO_TOUCH_HUD = 1005
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var scanThread: HandlerThread? = null
    private var scanHandler: Handler? = null
    private var screenshotExecutor: ExecutorService? = null
    private var textRecognizer: TextRecognizer? = null
    private var foldDisplayMonitor: FoldDisplayMonitor? = null
    private var powerManager: PowerManager? = null

    private data class ActiveSpecBanner(
        val data: BannerSpecRenderer.SpecBannerData,
        val handle: BannerSpecRenderer.BannerViewHandle,
        val dismissRunnable: Runnable,
        val settleRunnable: Runnable? = null,
        val expiresAtMs: Long = 0L
    ) {
        val view: View get() = handle.view
    }

    private var overlayView: View? = null
    private var topHudAndAlertRoot: LinearLayout? = null
    private var topHudLayoutParams: WindowManager.LayoutParams? = null
    private var hudSlotContainer: LinearLayout? = null
    private var bannerStackContainer: LinearLayout? = null
    private var statusBarHudView: View? = null
    private var statusBarHudParams: WindowManager.LayoutParams? = null
    private val activeSpecBanners = mutableListOf<ActiveSpecBanner>()
    private var carouselPageIndex: Int = 0
    private var carouselExpiresAtMs: Long = 0L
    private var carouselBarCleanup: (() -> Unit)? = null
    private var carouselAutoAdvanceRunnable: Runnable? = null
    private var tapCircleView: View? = null
    private var tapCircleLayoutParams: WindowManager.LayoutParams? = null
    private var tapCircleRadiusPx: Int = 36
    private var screenEdgeBandHandle: BannerSpecRenderer.EdgeBandHandle? = null
    private var screenEdgeBandState: Pair<Float, Boolean>? = null
    private var windowManager: WindowManager? = null

    private val isStandalonePassRunning = AtomicBoolean(false)
    private val isScreenshotInFlight = AtomicBoolean(false)

    @Volatile
    private var lastScreenshotAttemptMs: Long = 0L

    @Volatile
    private var lastScreenshotErrorCode: Int? = null

    @Volatile
    private var lastEventTriggeredScanMs: Long = 0L

    @Volatile
    private var lastNonSystemAppPackage: String = ""

    @Volatile
    private var lastOutsideTargetAppState: Boolean = false

    @Volatile
    private var lastGeometryKey: String = ""

    @Volatile
    private var activeAutoTouchSession: AutoTouchSession? = null

    @Volatile
    private var isTapGestureInFlight: Boolean = false

    @Volatile
    private var lastTapGestureDispatchedMs: Long = 0L

    private val exhaustedCardKeys = ConcurrentHashMap<String, Long>()
    private val sessionLock = Any()

    private val hideTapCircleRunnable = Runnable {
        tapCircleView?.visibility = View.GONE
    }

    private val screenWakeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val uiState = QuickCallStateRepository.uiState.value
            val armed = ScreenOffOrderBridge.isUnlockAutoTouchArmed()
            if (armed && intent?.action == Intent.ACTION_USER_PRESENT) {
                QuickCallStateRepository.addLog("[잠금해제 연동] 오더 화면 스캔 및 자동터치 최우선 재개")
                scanHandler?.post { scheduleStandalonePassIfIdle() }
                scanHandler?.postDelayed({ scheduleStandalonePassIfIdle() }, 320L)
                scanHandler?.postDelayed({ scheduleStandalonePassIfIdle() }, 850L)
                return
            }
            if ((uiState.autoTouchEnabled || uiState.alarmEnabled || uiState.ocrAlarmEnabled || armed) &&
                uiState.runState != OcrRunState.RUNNING
            ) {
                scanHandler?.post { scheduleStandalonePassIfIdle() }
            }
        }
    }

    fun onUnlockedScreenWakeForOrder(targetPackage: String) {
        if (targetPackage.isNotBlank()) {
            lastNonSystemAppPackage = targetPackage
        }
        ScreenOffOrderBridge.armUnlockAutoTouch()
        QuickCallStateRepository.addLog("[잠금해제 깨움 스캔] 오더 화면 열림 감지 · 자동터치 연속 버스트 스캔 시작")
        listOf(0L, 140L, 340L, 680L, 1150L, 1750L).forEach { delayMs ->
            scanHandler?.postDelayed({ scheduleStandalonePassIfIdle() }, delayMs)
        }
    }

    private val hudActionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == ACTION_SWITCH_TO_MICRO_HUD) {
                QuickCallStateRepository.setAutoTouchBannerMode(AutoTouchBannerMode.MICRO_PILL)
                getSharedPreferences("quickcall_prefs", Context.MODE_PRIVATE)
                    .edit()
                    .putString("auto_touch_banner_mode", AutoTouchBannerMode.MICRO_PILL.prefValue)
                    .putBoolean("auto_touch_banner_minimized", true)
                    .apply()
                updateStatusHud(outsideTargetApp = lastOutsideTargetAppState)
            }
        }
    }

    private val standaloneScanRunnable = object : Runnable {
        override fun run() {
            val uiState = QuickCallStateRepository.uiState.value
            val shouldMonitor = uiState.autoTouchEnabled || uiState.alarmEnabled || uiState.ocrAlarmEnabled
            val nextDelay = if (shouldMonitor && uiState.runState != OcrRunState.RUNNING) {
                if (powerManager?.isInteractive != false) {
                    scheduleStandalonePassIfIdle()
                }
                STANDALONE_SCAN_INTERVAL_MS
            } else {
                IDLE_POLL_INTERVAL_MS
            }
            scanHandler?.postDelayed(this, nextDelay)
        }
    }

    fun getExhaustedCardKeys(): Set<String> {
        val now = System.currentTimeMillis()
        exhaustedCardKeys.entries.removeIf { now - it.value > CARD_EXHAUSTION_COOLDOWN_MS }
        return exhaustedCardKeys.keys.toSet()
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        activeInstance = this
        AlertFilterGate.onServiceStarted(System.currentTimeMillis())
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        powerManager = getSystemService(POWER_SERVICE) as PowerManager
        foldDisplayMonitor = FoldDisplayMonitor(this) { geometry ->
            val key = "${geometry.widthPx}x${geometry.heightPx}"
            if (lastGeometryKey.isNotEmpty() && lastGeometryKey != key) {
                AlertFilterGate.onTransitionEvent(System.currentTimeMillis())
            }
            lastGeometryKey = key
            QuickCallStateRepository.updateDisplayGeometry(geometry)
        }
        foldDisplayMonitor?.emitCurrentGeometry(null)
        ensureAlertChannel()
        SoundPlayer.initTts(this)

        if (textRecognizer == null) {
            textRecognizer = TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
        }
        if (screenshotExecutor == null) {
            screenshotExecutor = Executors.newSingleThreadExecutor()
        }
        if (scanThread == null) {
            scanThread = HandlerThread("QuickCallA11yScanner").apply { start() }
            scanHandler = Handler(scanThread!!.looper)
        }

        val wakeFilter = IntentFilter(Intent.ACTION_SCREEN_ON).apply {
            addAction(Intent.ACTION_USER_PRESENT)
        }
        ContextCompat.registerReceiver(this, screenWakeReceiver, wakeFilter, ContextCompat.RECEIVER_EXPORTED)
        ContextCompat.registerReceiver(
            this,
            hudActionReceiver,
            IntentFilter(ACTION_SWITCH_TO_MICRO_HUD),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )

        syncPreferencesIfNeeded()
        OrderDeepLearningEngine.ensureLoaded(applicationContext)
        val initialDl = OrderDeepLearningEngine.getStats()
        QuickCallStateRepository.updateDeepLearningStats(
            capturedCount = initialDl.capturedCount,
            trainedSteps = initialDl.trainedSteps,
            accuracyPct = initialDl.estimatedAccuracyPct,
            lastBoostPoints = initialDl.lastBoostPoints,
            lastCapturePath = initialDl.lastCapturePath,
            totalLifetimeCaptured = initialDl.totalLifetimeCaptured,
            gallerySavedCount = initialDl.gallerySavedCount,
            negativeCount = initialDl.negativeCount,
            lastGalleryPath = initialDl.lastGalleryPath
        )
        QuickCallStateRepository.setAccessibilityConnected(true)
        SoundPlayer.setAutoTouchActiveHint(QuickCallStateRepository.uiState.value.autoTouchEnabled)
        QuickCallStateRepository.addLog("접근성 서비스 연결됨 (v${QuickCallStateRepository.APP_VERSION} · 자동터치 최우선 · 8모듈 광학바 · 3단 배너/알림창 모드 · 딥러닝 ${initialDl.capturedCount}건)")
        updateStatusHud()

        scanHandler?.removeCallbacks(standaloneScanRunnable)
        scanHandler?.postDelayed(standaloneScanRunnable, STANDALONE_SCAN_INTERVAL_MS)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val eventType = event.eventType
        if (eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
            AlertFilterGate.onScrollEvent(System.currentTimeMillis())
            return
        }
        if (eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            eventType != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED &&
            eventType != AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED
        ) {
            return
        }

        val currentPackage = event.packageName?.toString().orEmpty()
        if (currentPackage == packageName) return
        if (currentPackage.isNotBlank() &&
            currentPackage != "com.android.systemui" &&
            eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        ) {
            if (lastNonSystemAppPackage.isNotBlank() && lastNonSystemAppPackage != currentPackage) {
                AlertFilterGate.onTransitionEvent(System.currentTimeMillis())
            }
            lastNonSystemAppPackage = currentPackage
        }

        val uiState = QuickCallStateRepository.uiState.value
        if (eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) {
            if (uiState.alarmEnabled) {
                handleNotificationEventForScreenOffReaction(event)
            }
        }

        if ((uiState.autoTouchEnabled || uiState.alarmEnabled || uiState.ocrAlarmEnabled) &&
            uiState.runState != OcrRunState.RUNNING
        ) {
            val now = System.currentTimeMillis()
            if (now - lastEventTriggeredScanMs >= 120L) {
                lastEventTriggeredScanMs = now
                scanHandler?.post { scheduleStandalonePassIfIdle() }
            }
        }
    }

    override fun onInterrupt() {
        QuickCallStateRepository.setAccessibilityConnected(false)
        clearAutoTouchSession()
        hideOverlay()
        removeVisualIndicators()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        try {
            unregisterReceiver(screenWakeReceiver)
        } catch (_: Exception) {
        }
        try {
            unregisterReceiver(hudActionReceiver)
        } catch (_: Exception) {
        }
        cancelStatusHudNotification()
        activeInstance = null
        QuickCallStateRepository.setAccessibilityConnected(false)
        exhaustedCardKeys.clear()
        clearAutoTouchSession()
        hideOverlay()
        removeVisualIndicators()
        scanHandler?.removeCallbacksAndMessages(null)
        scanThread?.quitSafely()
        scanThread = null
        scanHandler = null
        screenshotExecutor?.shutdownNow()
        screenshotExecutor = null
        textRecognizer?.close()
        textRecognizer = null
        return super.onUnbind(intent)
    }

    fun onAutoTouchPreferenceChanged(enabled: Boolean) {
        SoundPlayer.setAutoTouchActiveHint(enabled)
        if (!enabled) {
            exhaustedCardKeys.clear()
            clearAutoTouchSession()
            updateStatusHud()
        } else {
            SoundPlayer.resetUrgentCooldown()
            hideOverlay()
            updateStatusHud()
            val uiState = QuickCallStateRepository.uiState.value
            if (uiState.runState != OcrRunState.RUNNING) {
                scanHandler?.post { scheduleStandalonePassIfIdle() }
            }
        }
    }

    fun refreshHudFromPreferences() {
        updateStatusHud(outsideTargetApp = lastOutsideTargetAppState)
    }

    fun onTargetAppsChanged() {
        exhaustedCardKeys.clear()
        clearAutoTouchSession()
        updateStatusHud()
        val uiState = QuickCallStateRepository.uiState.value
        if ((uiState.autoTouchEnabled || uiState.alarmEnabled || uiState.ocrAlarmEnabled) &&
            uiState.runState != OcrRunState.RUNNING
        ) {
            scanHandler?.post { scheduleStandalonePassIfIdle() }
        }
    }

    fun clearAutoTouchSession() {
        synchronized(sessionLock) {
            activeAutoTouchSession = null
            isTapGestureInFlight = false
            lastTapGestureDispatchedMs = 0L
        }
        mainHandler.post {
            mainHandler.removeCallbacks(hideTapCircleRunnable)
            tapCircleView?.visibility = View.GONE
            updateStatusHud()
        }
    }

    /**
     * 화면 공유(MediaProjection) 서비스에서 분석된 OCR 프레임을 전달받아 통합 자동 터치 엔진으로 처리한다.
     */
    fun handleEvaluatedFrameFromMediaProjection(
        bundle: AutoAcceptEvaluator.CardEvaluationBundle,
        frameCapturedAtEpochMs: Long
    ) {
        val uiState = QuickCallStateRepository.uiState.value
        val visiblePkgs = resolveVisibleWindowPackages()
        // 앱 밖(타사 내비, 브라우저, 홈화면 등)에서 플로팅 오더카드 팝업이 뜬 경우 즉시 처리
        val hasVerifiedFloatingOrderCard = bundle.hasQualifyingAcceptCard ||
            bundle.buttonStatus.isVerified ||
            bundle.evaluatedOrders.any {
                it.match.shouldTriggerNewAlert ||
                    it.match.shouldTriggerCheckAlert ||
                    it.match.shouldTriggerSmallPriceAlert
            } ||
            bundle.match.shouldTriggerNewAlert ||
            bundle.match.shouldTriggerCheckAlert ||
            bundle.match.shouldTriggerSmallPriceAlert ||
            bundle.quickTypeInfo.hasQuickBadge
        if (!hasVerifiedFloatingOrderCard && !isTargetAppAllowedNow(uiState, visiblePkgs)) {
            if (activeAutoTouchSession != null) {
                QuickCallStateRepository.finishCurrentCardAutoTouch(
                    "대상 앱(${uiState.targetAppSummary}) 외 화면 전환 — 옵션 유지, 대기 중"
                )
                clearAutoTouchSession()
            } else {
                updateStatusHud(outsideTargetApp = true)
            }
            return
        }
        processEvaluatedBundle(
            bundle = bundle,
            source = FrameSource.MEDIA_PROJECTION_OCR,
            frameCapturedAtEpochMs = frameCapturedAtEpochMs
        )
    }

    private fun syncPreferencesIfNeeded() {
        val current = QuickCallStateRepository.uiState.value
        if (current.logs.isEmpty()) {
            val prefs = getSharedPreferences("quickcall_prefs", Context.MODE_PRIVATE)
            val savedTypes = prefs.getStringSet("enabled_quick_types", null)
                ?.mapNotNull { QuickType.fromShortLabel(it) }
                ?.toSet()
                ?: QuickType.ALL_TYPES.toSet()
            val savedCargo = prefs.getStringSet("enabled_cargo", null)
                ?: KeywordMatcher.CARGO_KEYWORDS.toSet()
            val savedMinPrice = prefs.getInt("min_price_won", PriceParser.DEFAULT_MIN_PRICE_WON)
            val savedPriceEnabled = prefs.getBoolean("price_filter_enabled", true)
            val savedAutoTouch = if (prefs.contains("auto_touch_enabled")) {
                prefs.getBoolean("auto_touch_enabled", true)
            } else {
                prefs.edit().putBoolean("auto_touch_enabled", true).apply()
                true
            }
            val savedTargetAllApps = prefs.getBoolean("target_touch_all_apps", true)
            val savedTargetPkgs = prefs.getStringSet("target_touch_packages", emptySet())?.toSet() ?: emptySet()
            val savedTargetSummary = prefs.getString("target_touch_summary", "모든 앱 (화면 전체)")
                ?: "모든 앱 (화면 전체)"

            val savedAlarmEnabled = prefs.getBoolean("alarm_enabled", true)
            val savedOcrAlarmEnabled = prefs.getBoolean("ocr_alarm_enabled", true)
            val savedBlacklistEnabled = prefs.getBoolean("blacklist_enabled", true)
            val savedExcludedKeywords = prefs.getStringSet("excluded_keywords", null) ?: setOf("생수", "케이크")
            val savedBlacklistExceptionPrice = prefs.getInt("blacklist_exception_price_won", 25000)
            val savedTtsEnabled = prefs.getBoolean("tts_enabled", true)
            val savedSmallPriceAlarm = prefs.getBoolean("small_price_alarm_enabled", true)
            val savedUrgentAlarm = prefs.getBoolean("urgent_alarm_enabled", true)
            val savedCheckAlarm = prefs.getBoolean("check_alarm_enabled", true)
            val savedUrgentSoundEnabled = prefs.getBoolean("urgent_sound_enabled", true)
            val savedCheckSoundEnabled = prefs.getBoolean("check_sound_enabled", true)
            val savedSmallPriceSoundEnabled = prefs.getBoolean("small_price_sound_enabled", true)
            val savedUrgentTargetAll = prefs.getBoolean("urgent_target_all_apps", true)
            val savedUrgentTargetPkgs = prefs.getStringSet("urgent_target_packages", emptySet())?.toSet() ?: emptySet()
            val savedUrgentTargetSummary = prefs.getString("urgent_target_summary", "모든 앱 (화면 전체)") ?: "모든 앱 (화면 전체)"
            val savedCheckTargetAll = prefs.getBoolean("check_target_all_apps", true)
            val savedCheckTargetPkgs = prefs.getStringSet("check_target_packages", emptySet())?.toSet() ?: emptySet()
            val savedCheckTargetSummary = prefs.getString("check_target_summary", "모든 앱 (화면 전체)") ?: "모든 앱 (화면 전체)"
            val savedSmallTargetAll = prefs.getBoolean("small_price_target_all_apps", true)
            val savedSmallTargetPkgs = prefs.getStringSet("small_price_target_packages", emptySet())?.toSet() ?: emptySet()
            val savedSmallTargetSummary = prefs.getString("small_price_target_summary", "모든 앱 (화면 전체)") ?: "모든 앱 (화면 전체)"
            val savedUrgentSoundUri = prefs.getString("urgent_sound_uri", null)
            val savedUrgentSoundTitle = prefs.getString("urgent_sound_title", "시스템 알림 설정 따름") ?: "시스템 알림 설정 따름"
            val savedCheckSoundUri = prefs.getString("check_sound_uri", null)
            val savedCheckSoundTitle = prefs.getString("check_sound_title", "시스템 알림 설정 따름") ?: "시스템 알림 설정 따름"
            val savedSmallSoundUri = prefs.getString("small_price_sound_uri", null)
            val savedSmallSoundTitle = prefs.getString("small_price_sound_title", "시스템 알림 설정 따름") ?: "시스템 알림 설정 따름"
            val savedUrgentStyle = UrgentAlertStyle.fromPref(prefs.getString("urgent_alert_style", UrgentAlertStyle.PREMIUM_HUD.prefValue))
            val savedUrgentIntro = prefs.getBoolean("urgent_intro_enabled", false)
            val savedUrgentBand = prefs.getBoolean("urgent_screen_band_enabled", true)
            val savedUrgentGlow = prefs.getFloat("urgent_band_glow", 1.0f).coerceIn(0.2f, 1.0f)
            val savedUrgentDurRaw = prefs.getInt("urgent_display_seconds", 60)
            val savedUrgentDur = savedUrgentDurRaw.coerceIn(5, 300)
            val savedUrgentKeepAfterAccept = prefs.getBoolean("urgent_keep_banner_after_accept", true)
            val savedConfirmDur = prefs.getInt("confirm_display_seconds", 30).coerceIn(5, 300)
            val savedSmallDur = prefs.getInt("small_price_display_seconds", 30).coerceIn(5, 300)
            val savedUnverifiedDur = prefs.getInt("unverified_display_seconds", 20).coerceIn(5, 300)
            val savedUrgentCalm = prefs.getBoolean("urgent_calm_mode", false)
            val savedUrgentAutoCapDl = prefs.getBoolean("urgent_auto_capture_dl_enabled", true)
            val savedUrgentAutoCapGallery = prefs.getBoolean("urgent_auto_capture_gallery_enabled", false)
            val savedHudMinimized = prefs.getBoolean("auto_touch_banner_minimized", true)
            val savedHudMode = AutoTouchBannerMode.fromPref(
                prefs.getString("auto_touch_banner_mode", null),
                savedHudMinimized
            )
            val savedSmallThreshold = prefs.getInt("small_price_threshold_won", PriceParser.DEFAULT_MIN_PRICE_WON).coerceAtLeast(100)
            val savedTouchSpeed = AutoTouchSpeedMode.fromPref(prefs.getString("auto_touch_speed_mode", AutoTouchSpeedMode.AVERAGE.prefValue))
            val savedBurstEnabled = prefs.getBoolean("auto_touch_burst_enabled", false)
            val savedBurstCount = prefs.getInt("auto_touch_burst_count", 2).coerceIn(1, 3)
            val savedFloodEnabled = prefs.getBoolean("urgent_flood_guard_enabled", true)
            val savedFloodCooldown = prefs.getLong("urgent_flood_cooldown_ms", 2_500L)
            val savedFloodMax = prefs.getInt("urgent_flood_max_in_window", 2)
            val savedCheckFloodEnabled = prefs.getBoolean("check_flood_guard_enabled", true)
            val savedCheckFloodCooldown = prefs.getLong("check_flood_cooldown_ms", 2_500L)
            val savedCheckFloodMax = prefs.getInt("check_flood_max_in_window", 2)
            val savedSmallFloodEnabled = prefs.getBoolean("small_price_flood_guard_enabled", true)
            val savedSmallFloodCooldown = prefs.getLong("small_price_flood_cooldown_ms", 2_500L)
            val savedSmallFloodMax = prefs.getInt("small_price_flood_max_in_window", 2)
            val savedUnverifiedFloodEnabled = prefs.getBoolean("unverified_flood_guard_enabled", true)
            val savedUnverifiedFloodCooldown = prefs.getLong("unverified_flood_cooldown_ms", 3_000L)
            val savedUnverifiedFloodMax = prefs.getInt("unverified_flood_max_in_window", 1)
            val savedOptEnabled = prefs.getBoolean("optical_bar_enabled", true)
            val savedOptPreset = prefs.getString("optical_preset", "police_rb") ?: "police_rb"
            val savedOptPattern = prefs.getString("optical_pattern", "police_rb") ?: "police_rb"
            val savedOptFrameMode = prefs.getString("optical_frame_mode", "frame_plus") ?: "frame_plus"
            val savedOptFrameColor = prefs.getString("optical_frame_color", "red") ?: "red"
            val savedOptLensEnabled = prefs.getBoolean("optical_lens_enabled", true)
            val savedOptLens = prefs.getString("optical_lens_style", "triangle") ?: "triangle"
            val savedOptLensStrobe = prefs.getString("optical_lens_strobe", "sync") ?: "sync"
            val savedOptLensColor = prefs.getString("optical_lens_color", "auto") ?: "auto"
            val savedOptCellFill = prefs.getString("optical_cell_fill_mode", "pattern") ?: "pattern"
            val savedOptDotMatrix = prefs.getString("optical_dot_matrix", "full") ?: "full"
            val savedOptStrobeSpeed = prefs.getString("optical_strobe_speed", "urgent") ?: "urgent"
            val savedOptHazard = prefs.getBoolean("optical_hazard_stripe", false)
            val savedOptBright = prefs.getInt("optical_brightness_pct", 130).coerceIn(50, 200)
            val savedOptGlow = prefs.getInt("optical_glow_pct", 140).coerceIn(60, 220)
            val savedOptSat = prefs.getInt("optical_saturation_pct", 150).coerceIn(100, 200)
            val savedOptMask = prefs.getInt("optical_module_mask", 0b11111111) and 0b11111111
            val savedUrgentSoundIdx = prefs.getInt("urgent_sound_index", 0)
            val savedUrgentSoundRep = prefs.getInt("urgent_sound_repeat", 1)
            val savedConfirmSoundIdx = prefs.getInt("confirm_sound_index", 21)
            val savedConfirmSoundRep = prefs.getInt("confirm_sound_repeat", 1)
            val savedSmallSoundIdx = prefs.getInt("small_sound_index", 20)
            val savedSmallSoundRep = prefs.getInt("small_sound_repeat", 1)
            val savedUrgentCooldownSec = prefs.getInt("urgent_cooldown_seconds", 30).coerceIn(0, 300)
            val savedCheckCooldownSec = prefs.getInt("check_cooldown_seconds", 30).coerceIn(0, 300)
            val savedSmallCooldownSec = prefs.getInt("small_price_cooldown_seconds", 30).coerceIn(0, 300)
            val savedScreenOffListener = prefs.getBoolean("screen_off_listener_enabled", true)
            val savedScreenOffWake = prefs.getBoolean("screen_off_wake_enabled", true)
            val savedScreenOffAutoAccept = prefs.getBoolean("screen_off_auto_accept_action", true)
            val savedScreenOffAutoOpen = prefs.getBoolean("screen_off_auto_open_on_wake", false)
            val savedScreenOffSmallPrice = prefs.getBoolean("screen_off_small_price_enabled", true)
            val savedScreenOffUnlockedDirect = prefs.getBoolean("screen_off_unlocked_direct_accept", true)

            QuickCallStateRepository.restoreFilterSelection(
                quickTypes = savedTypes,
                cargoKeywords = savedCargo,
                minPriceWon = savedMinPrice,
                priceFilterEnabled = savedPriceEnabled,
                alarmEnabled = savedAlarmEnabled,
                ocrAlarmEnabled = savedOcrAlarmEnabled,
                autoTouchEnabled = savedAutoTouch,
                targetAllApps = savedTargetAllApps,
                targetAppPackages = savedTargetPkgs,
                targetAppSummary = savedTargetSummary,
                blacklistEnabled = savedBlacklistEnabled,
                excludedKeywords = savedExcludedKeywords,
                blacklistExceptionPriceWon = savedBlacklistExceptionPrice,
                ttsEnabled = savedTtsEnabled,
                smallPriceAlarmEnabled = savedSmallPriceAlarm,
                urgentAlarmEnabled = savedUrgentAlarm,
                checkAlarmEnabled = savedCheckAlarm,
                urgentSoundEnabled = savedUrgentSoundEnabled,
                checkSoundEnabled = savedCheckSoundEnabled,
                smallPriceSoundEnabled = savedSmallPriceSoundEnabled,
                urgentTargetAllApps = savedUrgentTargetAll,
                urgentTargetAppPackages = savedUrgentTargetPkgs,
                urgentTargetAppSummary = savedUrgentTargetSummary,
                checkTargetAllApps = savedCheckTargetAll,
                checkTargetAppPackages = savedCheckTargetPkgs,
                checkTargetAppSummary = savedCheckTargetSummary,
                smallPriceTargetAllApps = savedSmallTargetAll,
                smallPriceTargetAppPackages = savedSmallTargetPkgs,
                smallPriceTargetAppSummary = savedSmallTargetSummary,
                urgentSoundUri = savedUrgentSoundUri,
                urgentSoundTitle = savedUrgentSoundTitle,
                checkSoundUri = savedCheckSoundUri,
                checkSoundTitle = savedCheckSoundTitle,
                smallPriceSoundUri = savedSmallSoundUri,
                smallPriceSoundTitle = savedSmallSoundTitle,
                urgentAlertStyle = savedUrgentStyle,
                urgentIntroEnabled = savedUrgentIntro,
                urgentScreenBandEnabled = savedUrgentBand,
                urgentBandGlow = savedUrgentGlow,
                urgentDisplaySeconds = savedUrgentDur,
                urgentKeepBannerAfterAccept = savedUrgentKeepAfterAccept,
                urgentCalmMode = savedUrgentCalm,
                urgentAutoCaptureLearningEnabled = savedUrgentAutoCapDl,
                urgentAutoCaptureGalleryEnabled = savedUrgentAutoCapGallery,
                autoTouchBannerMinimized = savedHudMode != AutoTouchBannerMode.EXPANDED,
                autoTouchBannerMode = savedHudMode,
                urgentFloodGuardEnabled = savedFloodEnabled,
                urgentFloodCooldownMs = savedFloodCooldown,
                urgentFloodMaxInWindow = savedFloodMax,
                opticalBarEnabled = savedOptEnabled,
                opticalPreset = savedOptPreset,
                opticalPattern = savedOptPattern,
                opticalFrameMode = savedOptFrameMode,
                opticalFrameColor = savedOptFrameColor,
                opticalLensEnabled = savedOptLensEnabled,
                opticalLensStyle = savedOptLens,
                opticalLensStrobe = savedOptLensStrobe,
                opticalLensColor = savedOptLensColor,
                opticalCellFillMode = savedOptCellFill,
                opticalDotMatrix = savedOptDotMatrix,
                opticalStrobeSpeed = savedOptStrobeSpeed,
                opticalHazardStripe = savedOptHazard,
                opticalBrightnessPct = savedOptBright,
                opticalGlowPct = savedOptGlow,
                opticalSaturationPct = savedOptSat,
                opticalModuleMask = savedOptMask,
                urgentSoundIndex = savedUrgentSoundIdx,
                urgentSoundRepeat = savedUrgentSoundRep,
                confirmSoundIndex = savedConfirmSoundIdx,
                confirmSoundRepeat = savedConfirmSoundRep,
                smallSoundIndex = savedSmallSoundIdx,
                smallSoundRepeat = savedSmallSoundRep,
                urgentCooldownSeconds = savedUrgentCooldownSec,
                checkCooldownSeconds = savedCheckCooldownSec,
                smallPriceCooldownSeconds = savedSmallCooldownSec,
                checkFloodGuardEnabled = savedCheckFloodEnabled,
                checkFloodCooldownMs = savedCheckFloodCooldown,
                checkFloodMaxInWindow = savedCheckFloodMax,
                screenOffListenerEnabled = savedScreenOffListener,
                screenOffWakeEnabled = savedScreenOffWake,
                screenOffAutoAcceptAction = savedScreenOffAutoAccept,
                screenOffAutoOpenOnWake = savedScreenOffAutoOpen,
                smallPriceThresholdWon = savedSmallThreshold,
                autoTouchSpeedMode = savedTouchSpeed,
                autoTouchBurstEnabled = savedBurstEnabled,
                autoTouchBurstCount = savedBurstCount,
                smallPriceFloodGuardEnabled = savedSmallFloodEnabled,
                smallPriceFloodCooldownMs = savedSmallFloodCooldown,
                smallPriceFloodMaxInWindow = savedSmallFloodMax,
                unverifiedFloodGuardEnabled = savedUnverifiedFloodEnabled,
                unverifiedFloodCooldownMs = savedUnverifiedFloodCooldown,
                unverifiedFloodMaxInWindow = savedUnverifiedFloodMax,
                confirmDisplaySeconds = savedConfirmDur,
                smallPriceDisplaySeconds = savedSmallDur,
                unverifiedDisplaySeconds = savedUnverifiedDur,
                screenOffSmallPriceEnabled = savedScreenOffSmallPrice,
                screenOffUnlockedDirectAccept = savedScreenOffUnlockedDirect
            )
        }
    }

    private fun handleNotificationEventForScreenOffReaction(event: AccessibilityEvent) {
        val uiState = QuickCallStateRepository.uiState.value
        if (!uiState.alarmEnabled) return
        val pkg = event.packageName?.toString().orEmpty()
        if (pkg == packageName) return
        val pkgSet = if (pkg.isNotBlank() && pkg != "com.android.systemui") setOf(pkg) else resolveVisibleWindowPackages()

        val collected = linkedSetOf<String>()
        event.text.forEach { cs ->
            val s = cs?.toString()?.trim().orEmpty()
            if (s.isNotEmpty() && !KeywordMatcher.isSelfAppOrNotificationLine(s)) {
                collected.add(s)
            }
        }

        val parcel = event.parcelableData
        if (parcel is Notification) {
            val extras = parcel.extras
            listOf(
                Notification.EXTRA_TITLE,
                Notification.EXTRA_TEXT,
                Notification.EXTRA_BIG_TEXT,
                Notification.EXTRA_SUB_TEXT
            ).forEach { key ->
                val value = extras?.getCharSequence(key)?.toString()?.trim().orEmpty()
                if (value.isNotEmpty() && !KeywordMatcher.isSelfAppOrNotificationLine(value)) {
                    collected.add(value)
                }
            }
        }

        if (collected.isEmpty()) return
        val joinedText = collected.joinToString("\n")
        val now = System.currentTimeMillis()
        if (!ScreenOffOrderBridge.shouldProcessNotificationKey(pkg, joinedText, now)) {
            return
        }
        val isScreenOff = powerManager?.isInteractive == false
        dispatchNotificationAlertImmediate(
            uiState = uiState,
            pkgSet = pkgSet,
            joinedText = joinedText,
            now = now,
            isScreenOff = isScreenOff
        )
    }

    private fun dispatchNotificationAlertImmediate(
        uiState: QuickCallUiState,
        pkgSet: Set<String>,
        joinedText: String,
        now: Long,
        isScreenOff: Boolean
    ) {
        val quickType = QuickTypeClassifier.classifyRawLines(joinedText.lines())
        val priceEval = PriceParser.evaluateRawText(
            rawText = joinedText,
            minPriceWon = uiState.minPriceWon,
            filterEnabled = uiState.priceFilterEnabled
        )
        val match = KeywordMatcher.evaluate(
            ocrFullText = joinedText,
            quickTypeClassification = quickType,
            enabledQuickTypes = uiState.enabledQuickTypes,
            enabledCargoKeywords = uiState.enabledCargoKeywords,
            priceSatisfied = priceEval.meetsCondition,
            primaryPriceWon = priceEval.primaryPriceWon,
            minPriceThresholdWon = uiState.minPriceWon,
            priceFilterEnabled = uiState.priceFilterEnabled,
            smallPriceThresholdWon = uiState.smallPriceThresholdWon,
            nowEpochMs = now,
            recordCooldown = true,
            excludedKeywords = uiState.excludedKeywords,
            blacklistEnabled = uiState.blacklistEnabled,
            blacklistExceptionPriceWon = uiState.blacklistExceptionPriceWon,
            smallPriceAlarmEnabled = uiState.smallPriceAlarmEnabled
        )
        if (quickType.isNonQuickService) return

        val tagPrefix = if (isScreenOff) "[화면 꺼짐 팝업]" else "[알림 감지]"
        val urgentAllowed = uiState.urgentAlarmEnabled && isAlarmTargetAppAllowed(AlarmCategory.URGENT, uiState, pkgSet)
        val smallAllowed = uiState.smallPriceAlarmEnabled &&
            (!isScreenOff || uiState.screenOffSmallPriceEnabled) &&
            isAlarmTargetAppAllowed(AlarmCategory.SMALL_PRICE, uiState, pkgSet)
        val checkAllowed = uiState.checkAlarmEnabled && isAlarmTargetAppAllowed(AlarmCategory.CHECK, uiState, pkgSet)

        val urgentCand = urgentAllowed && (match.isUrgentCandidate || match.shouldTriggerNewAlert)
        val smallCand = smallAllowed && !urgentCand && (match.isSmallPriceCandidate || match.shouldTriggerSmallPriceAlert)
        val checkReason = match.checkAlertReason.ifBlank { match.visibleCheckKeywords.joinToString(" · ") }
        val checkCand = checkAllowed && (match.isCheckCandidate || match.shouldTriggerCheckAlert) && checkReason.isNotBlank()

        val cargoJoined = match.matchedCargoKeywords.joinToString("·")
        val primaryApp = pkgSet.firstOrNull().orEmpty()

        if (urgentCand) {
            val dlInput = OrderDeepLearningEngine.OrderFeatureInput(
                appPackage = primaryApp,
                quickTypeLabel = quickType.displayLabel,
                cargoLabel = cargoJoined,
                priceWon = priceEval.primaryPriceWon,
                priceSourceLabel = priceEval.primarySourceLabel,
                hasLiteralQuickBadge = quickType.hasQuickBadge,
                buttonVerified = false,
                isSingleOrderScreen = true,
                hasCrossContamination = false,
                consecutiveFrames = 2,
                isOcrSource = false
            )
            val dlPred = if (uiState.urgentAutoCaptureLearningEnabled) {
                OrderDeepLearningEngine.predictAndCalibrate(84, dlInput)
            } else null

            val decision = AlertFilterGate.evaluateCandidate(
                candidate = AlertFilterGate.OrderCandidate(
                    appPackage = primaryApp,
                    category = AlarmCategory.URGENT,
                    quickTypeLabel = quickType.displayLabel,
                    cargoLabel = cargoJoined,
                    routeText = joinedText,
                    priceWon = priceEval.primaryPriceWon,
                    priceSourceLabel = priceEval.primarySourceLabel,
                    orderCode = match.detectedOrderCode,
                    buttonVerified = false,
                    isSingleOrderScreen = true,
                    dlCalibrationDelta = dlPred?.confidenceDeltaPoints ?: 0
                ),
                nowMs = now,
                isUrgentAudioPlaying = SoundPlayer.isUrgentAudioPlaying(now),
                requireTwoFrameStability = false,
                isAutoTouchActive = uiState.autoTouchEnabled
            )
            AlertSampleLogger.record(
                applicationContext,
                AlertSampleLogger.SampleEntry(
                    timestampMs = now,
                    category = AlarmCategory.URGENT.name,
                    fingerprint = decision.fingerprint,
                    priceWon = priceEval.primaryPriceWon,
                    confidenceScore = decision.confidenceScore,
                    confidenceGrade = decision.confidenceGrade.name,
                    outputMode = decision.outputMode.name,
                    reasonCode = decision.reasonCode.name,
                    source = "NOTIFICATION"
                )
            )
            if (decision.reasonCode == AlertFilterGate.GateReasonCode.URGENT_FLOOD_GUARD) {
                val blockedTotal = AlertFilterGate.getUrgentFloodBlockedCount()
                QuickCallStateRepository.recordUrgentFloodBlocked(blockedTotal)
                updateStatusHud()
            } else if (decision.showBanner) {
                wakeScreenBrieflyIfNeeded()
                QuickCallStateRepository.addLog("$tagPrefix 긴급알람(${decision.confidenceScore}%): ${match.summaryLabel} · ${priceEval.summaryKorean}")
                showSpecBanner(
                    BannerSpecRenderer.SpecBannerData(
                        id = "${decision.fingerprint}|URGENT|$now",
                        orderId = decision.fingerprint,
                        kind = BannerSpecRenderer.BannerKind.URGENT,
                        priceWon = priceEval.primaryPriceWon,
                        typeCargoLine = match.summaryLabel,
                        metaPrefix = "SRC",
                        metaText = priceEval.primarySourceLabel.ifBlank { "알림 감지" },
                        confidenceScore = decision.confidenceScore,
                        confidenceGrade = decision.confidenceGrade,
                        dlBoostPoints = dlPred?.confidenceDeltaPoints ?: 0
                    )
                )
                triggerStandaloneAlert(
                    summaryLabel = match.summaryLabel,
                    primaryPriceWon = priceEval.primaryPriceWon,
                    isOcrSource = false,
                    emitOverlayBanner = false
                )
                if (uiState.urgentAutoCaptureLearningEnabled && activeAutoTouchSession == null) {
                    captureUrgentOrderAndLearnAsync(
                        fingerprint = decision.fingerprint,
                        featureInput = dlInput,
                        existingBitmap = null
                    )
                }
            }
        } else if (smallCand) {
            val decision = AlertFilterGate.evaluateCandidate(
                candidate = AlertFilterGate.OrderCandidate(
                    appPackage = primaryApp,
                    category = AlarmCategory.SMALL_PRICE,
                    quickTypeLabel = quickType.displayLabel,
                    cargoLabel = cargoJoined,
                    routeText = joinedText,
                    priceWon = priceEval.primaryPriceWon,
                    priceSourceLabel = priceEval.primarySourceLabel,
                    orderCode = match.detectedOrderCode,
                    buttonVerified = false,
                    isSingleOrderScreen = true
                ),
                nowMs = now,
                isUrgentAudioPlaying = SoundPlayer.isUrgentAudioPlaying(now),
                requireTwoFrameStability = false
            )
            AlertSampleLogger.record(
                applicationContext,
                AlertSampleLogger.SampleEntry(
                    timestampMs = now,
                    category = AlarmCategory.SMALL_PRICE.name,
                    fingerprint = decision.fingerprint,
                    priceWon = priceEval.primaryPriceWon,
                    confidenceScore = decision.confidenceScore,
                    confidenceGrade = decision.confidenceGrade.name,
                    outputMode = decision.outputMode.name,
                    reasonCode = decision.reasonCode.name,
                    source = "NOTIFICATION"
                )
            )
            when (decision.reasonCode) {
                AlertFilterGate.GateReasonCode.SMALL_PRICE_FLOOD_GUARD -> {
                    QuickCallStateRepository.recordSmallPriceFloodBlocked(AlertFilterGate.getSmallPriceFloodBlockedCount())
                    updateStatusHud()
                }
                AlertFilterGate.GateReasonCode.UNVERIFIED_FLOOD_GUARD -> {
                    QuickCallStateRepository.recordUnverifiedFloodBlocked(AlertFilterGate.getUnverifiedFloodBlockedCount())
                    updateStatusHud()
                }
                else -> if (decision.showBanner) {
                    wakeScreenBrieflyIfNeeded()
                    QuickCallStateRepository.addLog("$tagPrefix 소액 퀵(${decision.confidenceScore}% · ${decision.reasonCode}): ${match.summaryLabel} · ${priceEval.summaryKorean}")
                    showSpecBanner(
                        BannerSpecRenderer.SpecBannerData(
                            id = "${decision.fingerprint}|MICRO|$now",
                            orderId = decision.fingerprint,
                            kind = if (decision.showUncertainBanner) BannerSpecRenderer.BannerKind.UNVERIFIED else BannerSpecRenderer.BannerKind.MICRO,
                            priceWon = priceEval.primaryPriceWon,
                            typeCargoLine = match.summaryLabel,
                            metaPrefix = "SRC",
                            metaText = priceEval.primarySourceLabel.ifBlank { "알림 감지" },
                            confidenceScore = decision.confidenceScore,
                            confidenceGrade = decision.confidenceGrade,
                            vibrateOnly = decision.outputMode == AlertFilterGate.OutputMode.BANNER_AND_VIBRATE_ONLY,
                            silentOnly = decision.outputMode == AlertFilterGate.OutputMode.SILENT_UNCERTAIN_BANNER,
                            prioritySoundSkipped = decision.reasonCode == AlertFilterGate.GateReasonCode.SOUND_SKIPPED_BY_PRIORITY
                        )
                    )
                    triggerStandaloneSmallPriceAlert(
                        summaryLabel = match.summaryLabel,
                        priceWon = priceEval.primaryPriceWon,
                        isOcrSource = false,
                        emitOverlayBanner = false,
                        vibrateOnly = !decision.allowSound && decision.allowVibrate,
                        silentBannerOnly = !decision.allowSound && !decision.allowVibrate
                    )
                }
            }
        }
        if (checkCand) {
            val decision = AlertFilterGate.evaluateCandidate(
                candidate = AlertFilterGate.OrderCandidate(
                    appPackage = primaryApp,
                    category = AlarmCategory.CHECK,
                    quickTypeLabel = quickType.displayLabel,
                    cargoLabel = cargoJoined,
                    routeText = joinedText,
                    priceWon = priceEval.primaryPriceWon,
                    priceSourceLabel = priceEval.primarySourceLabel,
                    orderCode = match.detectedOrderCode,
                    buttonVerified = false,
                    isSingleOrderScreen = true
                ),
                nowMs = now,
                isUrgentAudioPlaying = SoundPlayer.isUrgentAudioPlaying(now),
                requireTwoFrameStability = false
            )
            AlertSampleLogger.record(
                applicationContext,
                AlertSampleLogger.SampleEntry(
                    timestampMs = now,
                    category = AlarmCategory.CHECK.name,
                    fingerprint = decision.fingerprint,
                    priceWon = priceEval.primaryPriceWon,
                    confidenceScore = decision.confidenceScore,
                    confidenceGrade = decision.confidenceGrade.name,
                    outputMode = decision.outputMode.name,
                    reasonCode = decision.reasonCode.name,
                    source = "NOTIFICATION"
                )
            )
            if (decision.reasonCode == AlertFilterGate.GateReasonCode.CHECK_FLOOD_GUARD) {
                QuickCallStateRepository.recordCheckFloodBlocked(AlertFilterGate.getCheckFloodBlockedCount())
                updateStatusHud()
            } else if (decision.reasonCode == AlertFilterGate.GateReasonCode.UNVERIFIED_FLOOD_GUARD) {
                QuickCallStateRepository.recordUnverifiedFloodBlocked(AlertFilterGate.getUnverifiedFloodBlockedCount())
                updateStatusHud()
            } else if (decision.showBanner) {
                wakeScreenBrieflyIfNeeded()
                QuickCallStateRepository.addLog("$tagPrefix 확인알람(${decision.confidenceScore}% · ${decision.reasonCode}): $checkReason")
                showSpecBanner(
                    BannerSpecRenderer.SpecBannerData(
                        id = "${decision.fingerprint}|CONFIRM|$now",
                        orderId = decision.fingerprint,
                        kind = if (decision.showUncertainBanner) BannerSpecRenderer.BannerKind.UNVERIFIED else BannerSpecRenderer.BannerKind.CONFIRM,
                        priceWon = priceEval.primaryPriceWon,
                        typeCargoLine = match.summaryLabel,
                        metaPrefix = "MATCH",
                        metaText = checkReason,
                        confidenceScore = decision.confidenceScore,
                        confidenceGrade = decision.confidenceGrade,
                        vibrateOnly = decision.outputMode == AlertFilterGate.OutputMode.BANNER_AND_VIBRATE_ONLY,
                        silentOnly = decision.outputMode == AlertFilterGate.OutputMode.SILENT_UNCERTAIN_BANNER,
                        prioritySoundSkipped = decision.reasonCode == AlertFilterGate.GateReasonCode.SOUND_SKIPPED_BY_PRIORITY
                    )
                )
                triggerStandaloneCheckAlert(
                    reasonText = checkReason,
                    isOcrSource = false,
                    vibrateOnly = !decision.allowSound && decision.allowVibrate,
                    silentBannerOnly = !decision.allowSound && !decision.allowVibrate
                )
            }
        }
    }

    private fun scheduleStandalonePassIfIdle() {
        if (!isStandalonePassRunning.compareAndSet(false, true)) return
        try {
            runStandaloneAccessibilityPass()
        } catch (_: Exception) {
        } finally {
            isStandalonePassRunning.set(false)
        }
    }

    private fun runStandaloneAccessibilityPass() {
        val uiState = QuickCallStateRepository.uiState.value
        if ((!uiState.autoTouchEnabled && !uiState.alarmEnabled && !uiState.ocrAlarmEnabled) ||
            uiState.runState == OcrRunState.RUNNING
        ) return

        // 본인 앱(설정·로그 화면)이 포그라운드에 있고 외부 플로팅 오더 팝업이 없으면 자기 화면 OCR·자기 알림 차단
        if (isSelfAppBlockingCapture()) {
            if (activeAutoTouchSession != null) {
                clearAutoTouchSession()
            }
            return
        }

        val visiblePackages = resolveVisibleWindowPackages()
        val hasExternalOverlay = hasExternalFloatingOverlayWindow()
        val anyAlarmMatchesCurrentApp =
            (uiState.urgentAlarmEnabled && isAlarmTargetAppAllowed(AlarmCategory.URGENT, uiState, visiblePackages)) ||
                (uiState.checkAlarmEnabled && isAlarmTargetAppAllowed(AlarmCategory.CHECK, uiState, visiblePackages)) ||
                (uiState.smallPriceAlarmEnabled && isAlarmTargetAppAllowed(AlarmCategory.SMALL_PRICE, uiState, visiblePackages))

        if (!hasExternalOverlay && !isTargetAppAllowedNow(uiState, visiblePackages) && !anyAlarmMatchesCurrentApp) {
            if (activeAutoTouchSession != null) {
                QuickCallStateRepository.finishCurrentCardAutoTouch(
                    "대상 앱(${uiState.targetAppSummary}) 외 화면 전환 — 옵션 유지, 대기 중"
                )
                clearAutoTouchSession()
            } else if (!lastOutsideTargetAppState) {
                updateStatusHud(outsideTargetApp = true)
            }
            return
        }
        if (lastOutsideTargetAppState) {
            updateStatusHud(outsideTargetApp = false)
        }

        val geometry = foldDisplayMonitor?.readCurrentDisplayGeometry(null) ?: uiState.displayGeometry
        if (geometry.widthPx > 0 && geometry.heightPx > 0) {
            QuickCallStateRepository.updateDisplayGeometry(geometry)
        }
        val screenWidth = geometry.widthPx.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        val screenHeight = geometry.heightPx.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
        val densityDpi = geometry.densityDpi.takeIf { it > 0 } ?: resources.displayMetrics.densityDpi

        val captureTimeMs = System.currentTimeMillis()
        val canUseScreenshotFallback = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            (powerManager?.isInteractive != false) &&
            lastScreenshotErrorCode == null
        val snapshots = if (uiState.autoTouchEnabled || uiState.alarmEnabled) {
            collectAllWindowNodeSnapshots(uiState)
        } else {
            emptyList()
        }

        if (snapshots.isNotEmpty()) {
            val nodeBundle = AutoAcceptEvaluator.evaluateAccessibilityNodes(
                nodes = snapshots,
                screenWidthPx = screenWidth,
                screenHeightPx = screenHeight,
                densityDpi = densityDpi,
                minPriceWon = uiState.minPriceWon,
                priceFilterEnabled = uiState.priceFilterEnabled,
                enabledQuickTypes = uiState.enabledQuickTypes,
                enabledCargoKeywords = uiState.enabledCargoKeywords,
                excludedCardKeys = getExhaustedCardKeys(),
                now = captureTimeMs,
                excludedKeywords = uiState.excludedKeywords,
                blacklistEnabled = uiState.blacklistEnabled,
                blacklistExceptionPriceWon = uiState.blacklistExceptionPriceWon,
                smallPriceAlarmEnabled = uiState.smallPriceAlarmEnabled,
                smallPriceThresholdWon = uiState.smallPriceThresholdWon
            )

            // 접근성 노드에서 조건에 맞는 '수락' 카드가 잡히거나, 목록 화면 긴급알람/소액알람/확인알람/팝업/배정전환이 감지되면 즉시 반영
            val willReturnEarly = nodeBundle.hasQualifyingAcceptCard ||
                nodeBundle.hasAssignmentTransition ||
                nodeBundle.buttonStatus.popupBlocked
            val hasAnyOrderAlert = nodeBundle.evaluatedOrders.any {
                it.match.shouldTriggerNewAlert ||
                    (it.match.shouldTriggerSmallPriceAlert && it.buttonStatus.isVerified)
            } || nodeBundle.match.shouldTriggerNewAlert ||
                (nodeBundle.match.shouldTriggerSmallPriceAlert && nodeBundle.buttonStatus.isVerified)
            val hasAnyCheckAlert = nodeBundle.evaluatedOrders.any { it.match.shouldTriggerCheckAlert } ||
                nodeBundle.match.shouldTriggerCheckAlert

            if (nodeBundle.hasQualifyingAcceptCard ||
                nodeBundle.hasAssignmentTransition ||
                nodeBundle.buttonStatus.popupBlocked ||
                hasAnyOrderAlert ||
                (!canUseScreenshotFallback && hasAnyCheckAlert) ||
                activeAutoTouchSession?.source == FrameSource.ACCESSIBILITY_NODES
            ) {
                processEvaluatedBundle(
                    bundle = nodeBundle,
                    source = FrameSource.ACCESSIBILITY_NODES,
                    frameCapturedAtEpochMs = captureTimeMs,
                    suppressCheckAlert = canUseScreenshotFallback && !willReturnEarly && !hasAnyOrderAlert
                )
                if (willReturnEarly) {
                    return
                }
            }
        }

        // 접근성 노드로 텍스트/버튼이 읽히지 않는 카드(커스텀 Canvas/오버레이 등)는
        // Android 11+ AccessibilityService.takeScreenshot + ML Kit OCR로 화면 공유 없이 인식
        maybeRunAccessibilityScreenshotFallback(
            screenWidth = screenWidth,
            screenHeight = screenHeight,
            densityDpi = densityDpi
        )
    }

    private fun maybeRunAccessibilityScreenshotFallback(
        screenWidth: Int,
        screenHeight: Int,
        densityDpi: Int
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val uiState = QuickCallStateRepository.uiState.value
        if ((!uiState.autoTouchEnabled && !uiState.alarmEnabled && !uiState.ocrAlarmEnabled) ||
            uiState.runState == OcrRunState.RUNNING
        ) return
        if (powerManager?.isInteractive == false) return

        val now = System.currentTimeMillis()
        val intervalMs = if (activeAutoTouchSession != null) {
            SCREENSHOT_ACTIVE_TOUCH_INTERVAL_MS
        } else {
            SCREENSHOT_FALLBACK_INTERVAL_MS
        }
        if (now - lastScreenshotAttemptMs < intervalMs) return
        if (!isScreenshotInFlight.compareAndSet(false, true)) return

        lastScreenshotAttemptMs = now
        val executor = screenshotExecutor ?: run {
            isScreenshotInFlight.set(false)
            return
        }

        try {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                executor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        var softwareBitmap: Bitmap? = null
                        val hwBuffer = screenshot.hardwareBuffer
                        try {
                            val hwBitmap = Bitmap.wrapHardwareBuffer(hwBuffer, screenshot.colorSpace)
                            softwareBitmap = hwBitmap?.copy(Bitmap.Config.ARGB_8888, false)
                            hwBitmap?.recycle()
                        } catch (_: Exception) {
                        } finally {
                            try {
                                hwBuffer.close()
                            } catch (_: Exception) {
                            }
                        }

                        val bitmap = softwareBitmap
                        if (bitmap == null) {
                            isScreenshotInFlight.set(false)
                            return
                        }

                        val captureTimeMs = System.currentTimeMillis()
                        val widthSnapshot = bitmap.width
                        val heightSnapshot = bitmap.height
                        val inputImage = InputImage.fromBitmap(bitmap, 0)

                        val recognizer = textRecognizer
                        if (recognizer == null) {
                            bitmap.recycle()
                            isScreenshotInFlight.set(false)
                            return
                        }

                        recognizer.process(inputImage)
                            .addOnSuccessListener { visionText ->
                                val latestUi = QuickCallStateRepository.uiState.value
                                if (!isSelfAppBlockingCapture() &&
                                    (latestUi.autoTouchEnabled || latestUi.alarmEnabled || latestUi.ocrAlarmEnabled) &&
                                    latestUi.runState != OcrRunState.RUNNING
                                ) {
                                    val bundle = AutoAcceptEvaluator.evaluateVisionText(
                                        visionText = visionText,
                                        widthSnapshot = widthSnapshot.takeIf { it > 0 } ?: screenWidth,
                                        heightSnapshot = heightSnapshot.takeIf { it > 0 } ?: screenHeight,
                                        dpiSnapshot = densityDpi,
                                        minPriceWon = latestUi.minPriceWon,
                                        priceFilterEnabled = latestUi.priceFilterEnabled,
                                        enabledQuickTypes = latestUi.enabledQuickTypes,
                                        enabledCargoKeywords = latestUi.enabledCargoKeywords,
                                        excludedCardKeys = getExhaustedCardKeys(),
                                        now = System.currentTimeMillis(),
                                        excludedKeywords = latestUi.excludedKeywords,
                                        blacklistEnabled = latestUi.blacklistEnabled,
                                        blacklistExceptionPriceWon = latestUi.blacklistExceptionPriceWon,
                                        smallPriceAlarmEnabled = latestUi.smallPriceAlarmEnabled,
                                        smallPriceThresholdWon = latestUi.smallPriceThresholdWon,
                                        excludeOverlayRects = getActiveOverlayExcludeRectsOnScreen()
                                    )
                                    processEvaluatedBundle(
                                        bundle = bundle,
                                        source = FrameSource.A11Y_SCREENSHOT_OCR,
                                        frameCapturedAtEpochMs = captureTimeMs,
                                        capturedBitmap = bitmap
                                    )
                                }
                            }
                            .addOnCompleteListener {
                                bitmap.recycle()
                                isScreenshotInFlight.set(false)
                            }
                    }

                    override fun onFailure(errorCode: Int) {
                        if (lastScreenshotErrorCode != errorCode) {
                            lastScreenshotErrorCode = errorCode
                            QuickCallStateRepository.addLog(
                                "접근성 화면 인식 대기 중(코드 $errorCode) — 접근성 노드로 계속 감지",
                                isError = false
                            )
                        }
                        isScreenshotInFlight.set(false)
                    }
                }
            )
        } catch (_: Exception) {
            isScreenshotInFlight.set(false)
        }
    }

    /**
     * 통합 자동 터치 상태 머신:
     * 1) '수락'이 보이고 조건이 충족되면 사람 같은 간격(330~565ms)으로 '수락'이 없어질 때까지 계속 터치한다.
     * 2) '수락'이 없어지거나 배정 화면/팝업으로 바뀌면 현재 카드 터치만 멈추고,
     *    autoTouchEnabled 옵션은 끄지 않고 그대로 유지해 다음 오더카드도 계속 자동 터치한다.
     */
    private fun processEvaluatedBundle(
        bundle: AutoAcceptEvaluator.CardEvaluationBundle,
        source: FrameSource,
        frameCapturedAtEpochMs: Long,
        suppressCheckAlert: Boolean = false,
        capturedBitmap: Bitmap? = null
    ) {
        val now = System.currentTimeMillis()
        val uiState = QuickCallStateRepository.uiState.value

        val priceEval = bundle.priceEval
        val match = bundle.match
        val chosenButton = bundle.buttonStatus

        synchronized(sessionLock) {
            val activeSession = activeAutoTouchSession

            if (!uiState.autoTouchEnabled || !bundle.hasQualifyingAcceptCard) {
                if (activeSession != null) {
                    val isHardStopSignal = !uiState.autoTouchEnabled || bundle.hasAssignmentTransition || chosenButton.popupBlocked
                    val sameOrNewerSource = source == activeSession.source ||
                        source != FrameSource.ACCESSIBILITY_NODES
                    val capturedAfterTap = frameCapturedAtEpochMs >= activeSession.lastTapStartedEpochMs ||
                        (now - activeSession.lastTapStartedEpochMs) >= 320L

                    if ((isHardStopSignal || sameOrNewerSource) && capturedAfterTap) {
                        val tapCountDone = activeSession.tapCount
                        activeAutoTouchSession = null
                        isTapGestureInFlight = false
                        val acceptedTransition = uiState.autoTouchEnabled && !chosenButton.popupBlocked
                        val hasActiveUrgent = activeSpecBanners.any {
                            it.data.kind == BannerSpecRenderer.BannerKind.URGENT
                        }
                        if (acceptedTransition && !uiState.urgentKeepBannerAfterAccept && hasActiveUrgent) {
                            dismissUrgentBannersOnAutoAccept()
                        }
                        val keepNote = if (acceptedTransition && uiState.urgentKeepBannerAfterAccept && hasActiveUrgent) {
                            " · 긴급배너 ${uiState.urgentDisplaySeconds}초까지 유지 후 자동 종료"
                        } else if (acceptedTransition && !uiState.urgentKeepBannerAfterAccept && hasActiveUrgent) {
                            " · 수락 완료로 긴급배너 즉시 닫힘"
                        } else {
                            ""
                        }
                        val stopReason = when {
                            !uiState.autoTouchEnabled ->
                                "자동 터치 꺼짐(${tapCountDone}회 실행 후 중지)"
                            chosenButton.popupBlocked ->
                                "안내 팝업 감지(${tapCountDone}회 터치) — 현재 카드 중지 (옵션 유지, 다음 오더 대기)"
                            bundle.hasAssignmentTransition ->
                                "배정/화면 전환 감지(${tapCountDone}회 터치) — 옵션 유지 중, 다음 오더 대기$keepNote"
                            else ->
                                "오더카드 '수락' 사라짐(${tapCountDone}회 터치 완료) — 옵션 유지 중, 다음 오더 대기$keepNote"
                        }
                        QuickCallStateRepository.finishCurrentCardAutoTouch(stopReason)
                        mainHandler.post {
                            mainHandler.removeCallbacks(hideTapCircleRunnable)
                            tapCircleView?.visibility = View.GONE
                            updateStatusHud()
                        }
                    }
                } else if (bundle.hasAssignmentTransition && !uiState.urgentKeepBannerAfterAccept &&
                    (now - lastTapGestureDispatchedMs) in 0L..6_000L &&
                    activeSpecBanners.any { it.data.kind == BannerSpecRenderer.BannerKind.URGENT }
                ) {
                    dismissUrgentBannersOnAutoAccept()
                }

                val isOcrSource = source == FrameSource.A11Y_SCREENSHOT_OCR || source == FrameSource.MEDIA_PROJECTION_OCR
                // 아직 터치할 수락 카드가 없더라도(또는 자동 터치 꺼짐 상태에서도) 배정 완료('내 오더')·팝업이 아닌 경우에만 긴급알람/확인알람 처리
                if (!bundle.hasAssignmentTransition && !chosenButton.popupBlocked) {
                    val event = buildDetectionEvent(now, bundle)
                    if (source != FrameSource.MEDIA_PROJECTION_OCR) {
                        val dispatchedCount = dispatchAlertsForEvaluatedBundle(
                            bundle = bundle,
                            uiState = uiState,
                            now = now,
                            isOcrSource = isOcrSource,
                            suppressCheckAlert = suppressCheckAlert,
                            capturedBitmap = capturedBitmap
                        )
                        if (dispatchedCount == 0 && source != FrameSource.ACCESSIBILITY_NODES &&
                            (match.conditionMatched || match.shouldTriggerNewAlert)
                        ) {
                            QuickCallStateRepository.updateDetection(event, logMessage = null)
                        }
                        if (!uiState.autoTouchEnabled && match.conditionMatched && priceEval.meetsCondition) {
                            showOverlayForDetection(event)
                        }
                    } else if (match.conditionMatched || match.shouldTriggerNewAlert) {
                        QuickCallStateRepository.updateDetection(event, logMessage = null)
                    }
                }
                return
            }

            // 여기부터는 자동터치 ON + 조건 충족 + '수락' 버튼이 화면에 살아 있는 상태
            if (isTapGestureInFlight && (now - lastTapGestureDispatchedMs) > 850L) {
                isTapGestureInFlight = false
            }

            val candidateCardKey = bundle.activeCardKey.ifBlank { match.screenFingerprint }

            if (activeSession == null) {
                val exhaustedAt = exhaustedCardKeys[candidateCardKey]
                if (exhaustedAt != null && (now - exhaustedAt) < CARD_EXHAUSTION_COOLDOWN_MS) {
                    return
                }

                val event = buildDetectionEvent(now, bundle)
                val speedMode = uiState.autoTouchSpeedMode
                val initialBurstRemaining = if (uiState.autoTouchBurstEnabled) {
                    (uiState.autoTouchBurstCount.coerceIn(1, 3) - 1).coerceAtLeast(0)
                } else {
                    0
                }
                val firstInterval = computeHumanIntervalWithBreath(nextTapCount = 1, speedMode = speedMode)
                activeAutoTouchSession = AutoTouchSession(
                    source = source,
                    startedAtEpochMs = now,
                    lastTapStartedEpochMs = now,
                    nextTapDueEpochMs = now + firstInterval,
                    tapCount = 1,
                    targetSummary = match.summaryLabel,
                    cardKey = candidateCardKey,
                    burstRemaining = initialBurstRemaining
                )
                isTapGestureInFlight = true
                lastTapGestureDispatchedMs = now

                val sourceTag = if (source == FrameSource.MEDIA_PROJECTION_OCR) "OCR" else "접근성"
                val burstTag = if (uiState.autoTouchBurstEnabled) " · ${uiState.autoTouchBurstCount}연타" else ""
                val firstMsg = "[$sourceTag] 자동터치 최우선 즉시 실행 (1/15회 · ${speedMode.labelKo}$burstTag)"
                QuickCallStateRepository.updateDetection(
                    event,
                    "$firstMsg [${match.summaryLabel}] · ${priceEval.summaryKorean}"
                )
                QuickCallStateRepository.updateAutoTouchProgress(
                    statusMessage = firstMsg,
                    logMessage = null
                )

                // 1순위: 어떠한 알림 배너·사운드보다 수락 자동터치를 무조건 먼저 실행
                executeSafeAcceptClick(event = event, isAutoTouch = true, attemptNumber = 1) { dispatched ->
                    if (dispatched && initialBurstRemaining > 0) {
                        scheduleBurstFollowUpTap(candidateCardKey, event)
                    } else {
                        isTapGestureInFlight = false
                        syncTopHudTouchability()
                    }
                }

                if (source != FrameSource.MEDIA_PROJECTION_OCR) {
                    val isOcrSource = source == FrameSource.A11Y_SCREENSHOT_OCR
                    dispatchAlertsForEvaluatedBundle(
                        bundle = bundle,
                        uiState = uiState,
                        now = now,
                        isOcrSource = isOcrSource,
                        suppressCheckAlert = suppressCheckAlert,
                        capturedBitmap = capturedBitmap
                    )
                }

                updateStatusHud(
                    activeTapCount = 1,
                    activePriceWon = priceEval.primaryPriceWon
                )
                return
            }

            // '수락'이 계속 보이고 조건이 여전히 부합하면 선택 속도 간격이 되었을 때 다음 터치 실행 (건당 최대 15회 제한)
            if (!isTapGestureInFlight && now >= activeSession.nextTapDueEpochMs) {
                val nextTapCount = activeSession.tapCount + 1
                if (nextTapCount > 15) {
                    val lockedKey = activeSession.cardKey.ifBlank { candidateCardKey }
                    if (lockedKey.isNotBlank()) {
                        exhaustedCardKeys[lockedKey] = now
                    }
                    activeAutoTouchSession = null
                    isTapGestureInFlight = false
                    val stopReason = "한 건당 최대 15회 터치 완료 — 현재 카드 터치 중지 (옵션 유지 중, 다음 오더 대기)"
                    QuickCallStateRepository.finishCurrentCardAutoTouch(stopReason)
                    mainHandler.post {
                        mainHandler.removeCallbacks(hideTapCircleRunnable)
                        tapCircleView?.visibility = View.GONE
                        updateStatusHud()
                    }
                    return
                }

                val event = buildDetectionEvent(now, bundle)
                val speedMode = uiState.autoTouchSpeedMode
                val nextInterval = computeHumanIntervalWithBreath(nextTapCount, speedMode)

                activeAutoTouchSession = activeSession.copy(
                    source = if (source != FrameSource.ACCESSIBILITY_NODES) source else activeSession.source,
                    lastTapStartedEpochMs = now,
                    nextTapDueEpochMs = now + nextInterval,
                    tapCount = nextTapCount,
                    burstRemaining = 0
                )
                isTapGestureInFlight = true
                lastTapGestureDispatchedMs = now

                val retryMsg = "오더카드 자동 수락 터치 (${nextTapCount}/15회 · ${speedMode.labelKo})"
                QuickCallStateRepository.updateDetection(event, logMessage = null)
                QuickCallStateRepository.updateAutoTouchProgress(
                    statusMessage = retryMsg,
                    logMessage = if (nextTapCount <= 3 || nextTapCount % 5 == 0) {
                        "$retryMsg [${match.summaryLabel}] · ${priceEval.summaryKorean}"
                    } else {
                        null
                    }
                )
                updateStatusHud(
                    activeTapCount = nextTapCount,
                    activePriceWon = priceEval.primaryPriceWon
                )

                executeSafeAcceptClick(event = event, isAutoTouch = true, attemptNumber = nextTapCount) {
                    isTapGestureInFlight = false
                }
            }
        }
    }

    private fun scheduleBurstFollowUpTap(
        expectedCardKey: String,
        baseEvent: DetectionEvent
    ) {
        mainHandler.postDelayed({
            val latestUi = QuickCallStateRepository.uiState.value
            val nextAttemptInfo: Pair<Int, Int>? = synchronized(sessionLock) {
                val cur = activeAutoTouchSession ?: return@synchronized null
                if (!latestUi.autoTouchEnabled ||
                    cur.cardKey != expectedCardKey ||
                    cur.burstRemaining <= 0 ||
                    cur.tapCount >= 15
                ) {
                    isTapGestureInFlight = false
                    return@synchronized null
                }
                val nextTap = cur.tapCount + 1
                val remAfter = cur.burstRemaining - 1
                val burstNow = System.currentTimeMillis()
                val nextInterval = computeHumanIntervalWithBreath(nextTap, latestUi.autoTouchSpeedMode)
                activeAutoTouchSession = cur.copy(
                    lastTapStartedEpochMs = burstNow,
                    nextTapDueEpochMs = burstNow + nextInterval,
                    tapCount = nextTap,
                    burstRemaining = remAfter
                )
                lastTapGestureDispatchedMs = burstNow
                nextTap to remAfter
            }
            if (nextAttemptInfo == null) {
                syncTopHudTouchability()
                return@postDelayed
            }
            val (nextTapCount, remainingAfter) = nextAttemptInfo
            QuickCallStateRepository.updateAutoTouchProgress(
                statusMessage = "오더카드 연속터치 실행 ($nextTapCount/${latestUi.autoTouchBurstCount}연타)",
                logMessage = "[연속터치 ${nextTapCount}회] 수락 버튼 추가 즉시 탭 실행"
            )
            updateStatusHud(
                activeTapCount = nextTapCount,
                activePriceWon = baseEvent.primaryPriceWon
            )
            executeSafeAcceptClick(event = baseEvent, isAutoTouch = true, attemptNumber = nextTapCount) { dispatched ->
                if (dispatched && remainingAfter > 0) {
                    scheduleBurstFollowUpTap(expectedCardKey, baseEvent)
                } else {
                    isTapGestureInFlight = false
                    syncTopHudTouchability()
                }
            }
        }, 22L)
    }

    private fun computeHumanIntervalWithBreath(
        nextTapCount: Int,
        speedMode: AutoTouchSpeedMode = AutoTouchSpeedMode.AVERAGE
    ): Long {
        val base = AutoAcceptEvaluator.nextHumanTouchDelayMs(speedMode)
        return if (speedMode != AutoTouchSpeedMode.INSTANT && nextTapCount % 25 == 0) {
            base + Random.nextLong(220L, 380L)
        } else {
            base
        }
    }

    private fun buildDetectionEvent(
        now: Long,
        bundle: AutoAcceptEvaluator.CardEvaluationBundle
    ): DetectionEvent {
        return DetectionEvent(
            tokenId = now,
            quickTypeLabel = bundle.quickTypeInfo.displayLabel,
            detectedQuickTypes = bundle.quickTypeInfo.detectedTypes,
            matchedCargoKeywords = bundle.match.matchedCargoKeywords,
            matchedKeywords = bundle.match.matchedKeywords,
            detectedPricesWon = bundle.priceEval.detectedPricesWon,
            primaryPriceWon = bundle.priceEval.primaryPriceWon,
            priceSourceLabel = bundle.priceEval.primarySourceLabel,
            priceConditionMet = bundle.priceEval.meetsCondition,
            conditionMatched = bundle.match.conditionMatched,
            priceSummaryKorean = bundle.priceEval.summaryKorean,
            detectedAtEpochMs = now,
            screenFingerprint = bundle.match.screenFingerprint,
            acceptButton = bundle.buttonStatus,
            clickConsumed = false
        )
    }

    private fun resolveVisibleWindowPackages(): Set<String> {
        val pkgs = linkedSetOf<String>()
        try {
            windows?.forEach { w ->
                if (w.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD) return@forEach
                val pkg = w.root?.packageName?.toString().orEmpty()
                if (pkg.isNotBlank() && pkg != packageName && pkg != "com.android.systemui") {
                    pkgs.add(pkg)
                }
            }
        } catch (_: Exception) {
        }
        val activePkg = rootInActiveWindow?.packageName?.toString().orEmpty()
        if (activePkg.isNotBlank() && activePkg != packageName && activePkg != "com.android.systemui") {
            pkgs.add(activePkg)
        }
        if (pkgs.isEmpty() && lastNonSystemAppPackage.isNotBlank()) {
            pkgs.add(lastNonSystemAppPackage)
        }
        return pkgs
    }

    fun hasExternalFloatingOverlayWindow(): Boolean {
        return try {
            windows?.any { win ->
                val pkg = win.root?.packageName?.toString().orEmpty()
                val isExternalOverlay = win.type == AccessibilityWindowInfo.TYPE_SYSTEM &&
                    pkg.isNotBlank() &&
                    pkg != "com.android.systemui" &&
                    pkg != packageName
                val isDriverFloating = pkg == "com.kakao.taxi.driver" ||
                    pkg.contains("picker", ignoreCase = true) ||
                    pkg.contains("kakaomobility", ignoreCase = true)
                isExternalOverlay || (isDriverFloating && win.type != AccessibilityWindowInfo.TYPE_APPLICATION)
            } == true
        } catch (_: Exception) {
            false
        }
    }

    fun isSelfAppBlockingCapture(): Boolean {
        if (hasExternalFloatingOverlayWindow()) return false
        val activePkg = try {
            rootInActiveWindow?.packageName?.toString().orEmpty()
        } catch (_: Exception) {
            ""
        }
        if (activePkg == packageName) return true
        return try {
            val winList = windows.orEmpty()
            winList.isNotEmpty() && winList.any { w ->
                w.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
                    w.root?.packageName?.toString() == packageName
            } && winList.none { w ->
                val pkg = w.root?.packageName?.toString().orEmpty()
                pkg.isNotBlank() && pkg != packageName && pkg != "com.android.systemui" &&
                    w.type == AccessibilityWindowInfo.TYPE_SYSTEM
            }
        } catch (_: Exception) {
            false
        }
    }

    fun isAlarmTargetAppAllowedNow(category: AlarmCategory, uiState: QuickCallUiState): Boolean {
        return isAlarmTargetAppAllowed(category, uiState, resolveVisibleWindowPackages())
    }

    private fun isAlarmTargetAppAllowed(
        category: AlarmCategory,
        uiState: QuickCallUiState,
        visiblePackages: Set<String>
    ): Boolean {
        val (allApps, pkgs) = when (category) {
            AlarmCategory.URGENT -> uiState.urgentTargetAllApps to uiState.urgentTargetAppPackages
            AlarmCategory.CHECK -> uiState.checkTargetAllApps to uiState.checkTargetAppPackages
            AlarmCategory.SMALL_PRICE -> uiState.smallPriceTargetAllApps to uiState.smallPriceTargetAppPackages
        }
        if (allApps || pkgs.isEmpty()) return true
        if (visiblePackages.any { pkgs.contains(it) }) return true
        return visiblePackages.isEmpty() && lastNonSystemAppPackage.isNotBlank() && pkgs.contains(lastNonSystemAppPackage)
    }

    private fun isTargetAppAllowedNow(
        uiState: QuickCallUiState,
        visiblePackages: Set<String>
    ): Boolean {
        if (uiState.targetAllApps || uiState.targetAppPackages.isEmpty()) return true
        if (visiblePackages.any { uiState.targetAppPackages.contains(it) }) return true
        return visiblePackages.isEmpty() && lastNonSystemAppPackage.isNotBlank() && uiState.targetAppPackages.contains(lastNonSystemAppPackage)
    }

    private fun dispatchAlertsForEvaluatedBundle(
        bundle: AutoAcceptEvaluator.CardEvaluationBundle,
        uiState: QuickCallUiState,
        now: Long,
        isOcrSource: Boolean,
        suppressCheckAlert: Boolean,
        capturedBitmap: Bitmap? = null
    ): Int {
        val sourceAlarmAllowed = if (isOcrSource) uiState.ocrAlarmEnabled else uiState.alarmEnabled
        if (!sourceAlarmAllowed) return 0

        val visiblePkgs = resolveVisibleWindowPackages()
        val primaryApp = visiblePkgs.firstOrNull().orEmpty()
        val urgentAppAllowed = uiState.urgentAlarmEnabled && isAlarmTargetAppAllowed(AlarmCategory.URGENT, uiState, visiblePkgs)
        val smallAppAllowed = uiState.smallPriceAlarmEnabled && isAlarmTargetAppAllowed(AlarmCategory.SMALL_PRICE, uiState, visiblePkgs)
        val checkAppAllowed = !suppressCheckAlert && uiState.checkAlarmEnabled && isAlarmTargetAppAllowed(AlarmCategory.CHECK, uiState, visiblePkgs)

        val rawOrders = if (bundle.evaluatedOrders.isNotEmpty()) {
            bundle.evaluatedOrders
        } else {
            listOf(
                AutoAcceptEvaluator.OrderAlertItem(
                    quickTypeInfo = bundle.quickTypeInfo,
                    priceEval = bundle.priceEval,
                    match = bundle.match,
                    buttonStatus = bundle.buttonStatus,
                    cardKey = bundle.activeCardKey
                )
            )
        }
        val orders = AlertFilterGate.sortByPriceDescending(rawOrders) { it.priceEval.primaryPriceWon }
        val isSingleOrder = orders.size <= 1
        val sourceLabel = if (isOcrSource) "A11Y_OCR" else "A11Y_NODE"

        // F2: 현재 화면에 살아있는 모든 오더 지문을 등록하여 사라진 오더의 180초 억제 타이머를 갱신
        val activeFingerprints = orders.map { order ->
            AlertFilterGate.buildFingerprint(
                AlertFilterGate.OrderCandidate(
                    appPackage = primaryApp,
                    category = AlarmCategory.URGENT,
                    quickTypeLabel = order.quickTypeInfo.displayLabel,
                    cargoLabel = order.match.matchedCargoKeywords.joinToString("·"),
                    routeText = order.rawText.ifBlank { order.cardKey },
                    priceWon = order.priceEval.primaryPriceWon,
                    priceSourceLabel = order.priceEval.primarySourceLabel,
                    orderCode = order.match.detectedOrderCode,
                    buttonVerified = order.buttonStatus.isVerified,
                    isSingleOrderScreen = isSingleOrder,
                    hasCrossContamination = order.hasCrossContamination
                )
            )
        }.toSet()
        AlertFilterGate.beginFrame(activeFingerprints, now)

        var dispatchedCount = 0
        var urgentAudioTriggeredThisFrame = false
        var urgentBannerIndexInFrame = 0
        val autoTouchPriorityActive = uiState.autoTouchEnabled &&
            (activeAutoTouchSession != null || bundle.hasQualifyingAcceptCard)

        for (order in orders) {
            val isUrgentCand = urgentAppAllowed && (order.match.isUrgentCandidate || order.match.shouldTriggerNewAlert)
            val isSmallCand = smallAppAllowed && !isUrgentCand &&
                (order.match.isSmallPriceCandidate || order.match.shouldTriggerSmallPriceAlert)
            val checkReason = order.match.checkAlertReason.ifBlank { order.match.visibleCheckKeywords.joinToString(" · ") }
            val isCheckCand = checkAppAllowed &&
                (order.match.isCheckCandidate || order.match.shouldTriggerCheckAlert) &&
                checkReason.isNotBlank()

            val cargoJoined = order.match.matchedCargoKeywords.joinToString("·")
            val routeBody = order.rawText.ifBlank { order.cardKey }
            val visualHint = if (capturedBitmap != null && !capturedBitmap.isRecycled) {
                OrderDeepLearningEngine.extractVisualFeatures(capturedBitmap)
            } else {
                OrderDeepLearningEngine.VisualFeatureSummary(capturedBitmapAvailable = false)
            }
            val dlInput = OrderDeepLearningEngine.OrderFeatureInput(
                appPackage = primaryApp,
                quickTypeLabel = order.quickTypeInfo.displayLabel,
                cargoLabel = cargoJoined,
                priceWon = order.priceEval.primaryPriceWon,
                priceSourceLabel = order.priceEval.primarySourceLabel,
                hasLiteralQuickBadge = order.quickTypeInfo.hasQuickBadge,
                buttonVerified = order.buttonStatus.isVerified,
                isSingleOrderScreen = isSingleOrder,
                hasCrossContamination = order.hasCrossContamination,
                consecutiveFrames = 2,
                isOcrSource = isOcrSource,
                visual = visualHint
            )

            if (isUrgentCand) {
                val dlPred = if (uiState.urgentAutoCaptureLearningEnabled) {
                    OrderDeepLearningEngine.predictAndCalibrate(86, dlInput)
                } else null

                val decision = AlertFilterGate.evaluateCandidate(
                    candidate = AlertFilterGate.OrderCandidate(
                        appPackage = primaryApp,
                        category = AlarmCategory.URGENT,
                        quickTypeLabel = order.quickTypeInfo.displayLabel,
                        cargoLabel = cargoJoined,
                        routeText = routeBody,
                        priceWon = order.priceEval.primaryPriceWon,
                        priceSourceLabel = order.priceEval.primarySourceLabel,
                        orderCode = order.match.detectedOrderCode,
                        buttonVerified = order.buttonStatus.isVerified,
                        isSingleOrderScreen = isSingleOrder,
                        hasCrossContamination = order.hasCrossContamination,
                        dlCalibrationDelta = dlPred?.confidenceDeltaPoints ?: 0
                    ),
                    nowMs = now,
                    isUrgentAudioPlaying = SoundPlayer.isUrgentAudioPlaying(now),
                    requireTwoFrameStability = true,
                    isAutoTouchActive = autoTouchPriorityActive
                )
                AlertSampleLogger.record(
                    applicationContext,
                    AlertSampleLogger.SampleEntry(
                        timestampMs = now,
                        category = AlarmCategory.URGENT.name,
                        fingerprint = decision.fingerprint,
                        priceWon = order.priceEval.primaryPriceWon,
                        confidenceScore = decision.confidenceScore,
                        confidenceGrade = decision.confidenceGrade.name,
                        outputMode = decision.outputMode.name,
                        reasonCode = decision.reasonCode.name,
                        source = sourceLabel,
                        detail = order.match.summaryLabel
                    )
                )
                if (decision.reasonCode == AlertFilterGate.GateReasonCode.URGENT_FLOOD_GUARD) {
                    QuickCallStateRepository.recordUrgentFloodBlocked(AlertFilterGate.getUrgentFloodBlockedCount())
                    updateStatusHud()
                } else if (decision.showBanner) {
                    val event = buildDetectionEvent(now, bundle)
                    val prefixTag = if (isOcrSource) "[OCR 긴급알람]" else "[긴급알람]"
                    QuickCallStateRepository.updateDetection(
                        event,
                        "$prefixTag(${decision.confidenceScore}%) [${order.match.summaryLabel}] · ${order.priceEval.summaryKorean}"
                    )
                    showSpecBanner(
                        data = BannerSpecRenderer.SpecBannerData(
                            id = "${decision.fingerprint}|URGENT|${now + urgentBannerIndexInFrame}",
                            orderId = decision.fingerprint,
                            kind = BannerSpecRenderer.BannerKind.URGENT,
                            priceWon = order.priceEval.primaryPriceWon,
                            typeCargoLine = order.match.summaryLabel,
                            metaPrefix = "SRC",
                            metaText = order.priceEval.primarySourceLabel.ifBlank { "단가 확인" },
                            confidenceScore = decision.confidenceScore,
                            confidenceGrade = decision.confidenceGrade,
                            dlBoostPoints = dlPred?.confidenceDeltaPoints ?: 0
                        ),
                        expiryStaggerMs = urgentBannerIndexInFrame * 350L
                    )
                    urgentBannerIndexInFrame++
                    if (!urgentAudioTriggeredThisFrame) {
                        urgentAudioTriggeredThisFrame = true
                        triggerStandaloneAlert(
                            summaryLabel = order.match.summaryLabel,
                            primaryPriceWon = order.priceEval.primaryPriceWon,
                            isOcrSource = isOcrSource,
                            emitOverlayBanner = false
                        )
                        // v2.7.0: 자동터치 ON 중에도 차단하지 않고, 백그라운드 비동기로 캡처·갤러리(MediaStore) 저장·학습 실행
                        if (uiState.urgentAutoCaptureLearningEnabled) {
                            val copyBmp = if (capturedBitmap != null && !capturedBitmap.isRecycled) {
                                try { capturedBitmap.copy(Bitmap.Config.ARGB_8888, false) } catch (_: Exception) { null }
                            } else null
                            captureUrgentOrderAndLearnAsync(
                                fingerprint = decision.fingerprint,
                                featureInput = dlInput,
                                existingBitmap = copyBmp,
                                category = "URGENT",
                                saveToGallery = uiState.urgentAutoCaptureGalleryEnabled,
                                outcomeReason = "긴급 조건 충족 · ${order.match.summaryLabel}"
                            )
                        }
                    }
                    dispatchedCount++
                }
            } else if (isSmallCand) {
                val decision = AlertFilterGate.evaluateCandidate(
                    candidate = AlertFilterGate.OrderCandidate(
                        appPackage = primaryApp,
                        category = AlarmCategory.SMALL_PRICE,
                        quickTypeLabel = order.quickTypeInfo.displayLabel,
                        cargoLabel = cargoJoined,
                        routeText = routeBody,
                        priceWon = order.priceEval.primaryPriceWon,
                        priceSourceLabel = order.priceEval.primarySourceLabel,
                        orderCode = order.match.detectedOrderCode,
                        buttonVerified = order.buttonStatus.isVerified,
                        isSingleOrderScreen = isSingleOrder,
                        hasCrossContamination = order.hasCrossContamination
                    ),
                    nowMs = now,
                    isUrgentAudioPlaying = SoundPlayer.isUrgentAudioPlaying(now),
                    requireTwoFrameStability = true
                )
                val catName = if (decision.showUncertainBanner) "UNVERIFIED" else AlarmCategory.SMALL_PRICE.name
                AlertSampleLogger.record(
                    applicationContext,
                    AlertSampleLogger.SampleEntry(
                        timestampMs = now,
                        category = catName,
                        fingerprint = decision.fingerprint,
                        priceWon = order.priceEval.primaryPriceWon,
                        confidenceScore = decision.confidenceScore,
                        confidenceGrade = decision.confidenceGrade.name,
                        outputMode = decision.outputMode.name,
                        reasonCode = decision.reasonCode.name,
                        source = sourceLabel,
                        detail = order.match.summaryLabel
                    )
                )
                when (decision.reasonCode) {
                    AlertFilterGate.GateReasonCode.SMALL_PRICE_FLOOD_GUARD -> {
                        QuickCallStateRepository.recordSmallPriceFloodBlocked(AlertFilterGate.getSmallPriceFloodBlockedCount())
                        updateStatusHud()
                    }
                    AlertFilterGate.GateReasonCode.UNVERIFIED_FLOOD_GUARD -> {
                        QuickCallStateRepository.recordUnverifiedFloodBlocked(AlertFilterGate.getUnverifiedFloodBlockedCount())
                        updateStatusHud()
                    }
                    else -> if (decision.showBanner) {
                        val smallTag = if (isOcrSource) "[OCR 소액 알람]" else "[소액 알람]"
                        QuickCallStateRepository.addLog("$smallTag(${decision.confidenceScore}% · ${decision.reasonCode}) ${order.match.summaryLabel} (${order.priceEval.summaryKorean})")
                        showSpecBanner(
                            BannerSpecRenderer.SpecBannerData(
                                id = "${decision.fingerprint}|MICRO|$now",
                                orderId = decision.fingerprint,
                                kind = if (decision.showUncertainBanner) BannerSpecRenderer.BannerKind.UNVERIFIED else BannerSpecRenderer.BannerKind.MICRO,
                                priceWon = order.priceEval.primaryPriceWon,
                                typeCargoLine = order.match.summaryLabel,
                                metaPrefix = "SRC",
                                metaText = order.priceEval.primarySourceLabel.ifBlank { "소액 단가" },
                                confidenceScore = decision.confidenceScore,
                                confidenceGrade = decision.confidenceGrade,
                                vibrateOnly = decision.outputMode == AlertFilterGate.OutputMode.BANNER_AND_VIBRATE_ONLY,
                                silentOnly = decision.outputMode == AlertFilterGate.OutputMode.SILENT_UNCERTAIN_BANNER,
                                prioritySoundSkipped = decision.reasonCode == AlertFilterGate.GateReasonCode.SOUND_SKIPPED_BY_PRIORITY
                            )
                        )
                        triggerStandaloneSmallPriceAlert(
                            summaryLabel = order.match.summaryLabel,
                            priceWon = order.priceEval.primaryPriceWon,
                            isOcrSource = isOcrSource,
                            emitOverlayBanner = false,
                            vibrateOnly = !decision.allowSound && decision.allowVibrate,
                            silentBannerOnly = !decision.allowSound && !decision.allowVibrate
                        )
                        if (uiState.urgentAutoCaptureLearningEnabled && !decision.showUncertainBanner) {
                            val copyBmp = if (capturedBitmap != null && !capturedBitmap.isRecycled) {
                                try { capturedBitmap.copy(Bitmap.Config.ARGB_8888, false) } catch (_: Exception) { null }
                            } else null
                            captureUrgentOrderAndLearnAsync(
                                fingerprint = "${decision.fingerprint}|MICRO",
                                featureInput = dlInput,
                                existingBitmap = copyBmp,
                                category = "MICRO",
                                saveToGallery = uiState.urgentAutoCaptureGalleryEnabled,
                                outcomeReason = "소액 퀵 감지 · ${order.match.summaryLabel}"
                            )
                        }
                        dispatchedCount++
                    }
                }
            }

            if (isCheckCand) {
                val decision = AlertFilterGate.evaluateCandidate(
                    candidate = AlertFilterGate.OrderCandidate(
                        appPackage = primaryApp,
                        category = AlarmCategory.CHECK,
                        quickTypeLabel = order.quickTypeInfo.displayLabel,
                        cargoLabel = cargoJoined,
                        routeText = routeBody,
                        priceWon = order.priceEval.primaryPriceWon,
                        priceSourceLabel = order.priceEval.primarySourceLabel,
                        orderCode = order.match.detectedOrderCode,
                        buttonVerified = order.buttonStatus.isVerified,
                        isSingleOrderScreen = isSingleOrder,
                        hasCrossContamination = order.hasCrossContamination
                    ),
                    nowMs = now,
                    isUrgentAudioPlaying = SoundPlayer.isUrgentAudioPlaying(now),
                    requireTwoFrameStability = true
                )
                val chkCatName = if (decision.showUncertainBanner) "UNVERIFIED" else AlarmCategory.CHECK.name
                AlertSampleLogger.record(
                    applicationContext,
                    AlertSampleLogger.SampleEntry(
                        timestampMs = now,
                        category = chkCatName,
                        fingerprint = decision.fingerprint,
                        priceWon = order.priceEval.primaryPriceWon,
                        confidenceScore = decision.confidenceScore,
                        confidenceGrade = decision.confidenceGrade.name,
                        outputMode = decision.outputMode.name,
                        reasonCode = decision.reasonCode.name,
                        source = sourceLabel,
                        detail = checkReason
                    )
                )
                if (decision.reasonCode == AlertFilterGate.GateReasonCode.CHECK_FLOOD_GUARD) {
                    QuickCallStateRepository.recordCheckFloodBlocked(AlertFilterGate.getCheckFloodBlockedCount())
                    updateStatusHud()
                } else if (decision.reasonCode == AlertFilterGate.GateReasonCode.UNVERIFIED_FLOOD_GUARD) {
                    QuickCallStateRepository.recordUnverifiedFloodBlocked(AlertFilterGate.getUnverifiedFloodBlockedCount())
                    updateStatusHud()
                } else if (decision.showBanner) {
                    val checkTag = if (isOcrSource) "[OCR 확인 알람]" else "[확인 알람]"
                    QuickCallStateRepository.addLog("$checkTag(${decision.confidenceScore}% · ${decision.reasonCode}) $checkReason")
                    showSpecBanner(
                        BannerSpecRenderer.SpecBannerData(
                            id = "${decision.fingerprint}|CONFIRM|$now",
                            orderId = decision.fingerprint,
                            kind = if (decision.showUncertainBanner) BannerSpecRenderer.BannerKind.UNVERIFIED else BannerSpecRenderer.BannerKind.CONFIRM,
                            priceWon = order.priceEval.primaryPriceWon,
                            typeCargoLine = order.match.summaryLabel,
                            metaPrefix = "MATCH",
                            metaText = checkReason,
                            confidenceScore = decision.confidenceScore,
                            confidenceGrade = decision.confidenceGrade,
                            vibrateOnly = decision.outputMode == AlertFilterGate.OutputMode.BANNER_AND_VIBRATE_ONLY,
                            silentOnly = decision.outputMode == AlertFilterGate.OutputMode.SILENT_UNCERTAIN_BANNER,
                            prioritySoundSkipped = decision.reasonCode == AlertFilterGate.GateReasonCode.SOUND_SKIPPED_BY_PRIORITY
                        )
                    )
                    triggerStandaloneCheckAlert(
                        reasonText = checkReason,
                        isOcrSource = isOcrSource,
                        vibrateOnly = !decision.allowSound && decision.allowVibrate,
                        silentBannerOnly = !decision.allowSound && !decision.allowVibrate
                    )
                    if (uiState.urgentAutoCaptureLearningEnabled && !isUrgentCand && !decision.showUncertainBanner) {
                        val copyBmp = if (capturedBitmap != null && !capturedBitmap.isRecycled) {
                            try { capturedBitmap.copy(Bitmap.Config.ARGB_8888, false) } catch (_: Exception) { null }
                        } else null
                        captureUrgentOrderAndLearnAsync(
                            fingerprint = "${decision.fingerprint}|CONFIRM",
                            featureInput = dlInput,
                            existingBitmap = copyBmp,
                            category = "CONFIRM",
                            saveToGallery = uiState.urgentAutoCaptureGalleryEnabled,
                            outcomeReason = checkReason
                        )
                    }
                    dispatchedCount++
                }
            }

            if (!isUrgentCand && !isSmallCand && !isCheckCand) {
                val pWon = order.priceEval.primaryPriceWon
                val (fCode, fDetail) = when {
                    order.buttonStatus.popupBlocked ->
                        "POPUP_BLOCKED" to "안내 팝업 가림 감지"
                    order.match.isBlacklisted ->
                        "BLACKLIST_BLOCKED" to "제외어 '${order.match.blacklistedKeyword.orEmpty()}' 포함"
                    order.quickTypeInfo.isNonQuickService ->
                        "NON_QUICK_SERVICE" to order.quickTypeInfo.displayLabel
                    uiState.priceFilterEnabled && pWon != null && pWon in 1 until uiState.minPriceWon ->
                        "BELOW_MIN_PRICE" to "${PriceParser.formatWon(pWon)} < 기준 ${PriceParser.formatWon(uiState.minPriceWon)}"
                    !order.buttonStatus.isVerified ->
                        "NO_ACCEPT_BUTTON" to if (order.buttonStatus.rejectedDetailsButtonCount > 0) "상세보기 버튼만 존재" else "수락 버튼 미확인"
                    !uiState.urgentAlarmEnabled && !uiState.smallPriceAlarmEnabled && !uiState.checkAlarmEnabled ->
                        "CATEGORY_DISABLED" to "모든 알람 스위치 꺼짐"
                    !urgentAppAllowed && !smallAppAllowed && !checkAppAllowed ->
                        "APP_EXCLUDED" to primaryApp
                    else ->
                        "CONDITION_MISMATCH" to order.match.summaryLabel
                }
                AlertSampleLogger.recordFiltered(
                    context = applicationContext,
                    fingerprint = order.cardKey,
                    priceWon = pWon,
                    confidenceScore = if (order.buttonStatus.isVerified) 78 else 45,
                    reasonCode = fCode,
                    source = sourceLabel,
                    detail = fDetail
                )
            }
        }
        return dispatchedCount
    }

    private fun collectAllWindowNodeSnapshots(
        uiState: com.quickcall.manager.model.QuickCallUiState
    ): List<AutoAcceptEvaluator.NodeSnapshot> {
        val snapshots = mutableListOf<AutoAcceptEvaluator.NodeSnapshot>()
        val restrictApps = !uiState.targetAllApps && uiState.targetAppPackages.isNotEmpty()
        val windowList = try {
            windows.orEmpty()
        } catch (_: Exception) {
            emptyList()
        }

        if (windowList.isNotEmpty()) {
            for (window in windowList) {
                if (window.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD) continue
                val root = window.root ?: continue
                val rootPkg = root.packageName?.toString().orEmpty()
                if (rootPkg == packageName) continue
                val isNonSystemOverlay = window.type == AccessibilityWindowInfo.TYPE_SYSTEM &&
                    rootPkg.isNotBlank() &&
                    rootPkg != "com.android.systemui"
                val isKakaoOverlay = rootPkg == "com.kakao.taxi.driver" ||
                    rootPkg.contains("picker", ignoreCase = true) ||
                    rootPkg.contains("kakaomobility", ignoreCase = true) ||
                    isNonSystemOverlay
                if (restrictApps && !isKakaoOverlay && !uiState.targetAppPackages.contains(rootPkg)) continue
                traverseNodeTree(
                    node = root,
                    windowId = window.id,
                    depth = 0,
                    out = snapshots
                )
            }
        } else {
            val root = rootInActiveWindow
            val rootPkg = root?.packageName?.toString().orEmpty()
            if (root != null && rootPkg != packageName && (!restrictApps || uiState.targetAppPackages.contains(rootPkg))) {
                traverseNodeTree(
                    node = root,
                    windowId = root.windowId,
                    depth = 0,
                    out = snapshots
                )
            }
        }
        return snapshots
    }

    private fun traverseNodeTree(
        node: AccessibilityNodeInfo,
        windowId: Int,
        depth: Int,
        out: MutableList<AutoAcceptEvaluator.NodeSnapshot>
    ) {
        if (depth > 40 || out.size >= 600) return

        val text = node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        if (text.isNotEmpty() || desc.isNotEmpty()) {
            val bounds = Rect()
            node.getBoundsInScreen(bounds)
            if (bounds.width() > 0 && bounds.height() > 0) {
                val clickableBounds = findNearestClickableBounds(node, bounds)
                out.add(
                    AutoAcceptEvaluator.NodeSnapshot(
                        windowId = windowId,
                        text = text,
                        contentDescription = desc,
                        bounds = bounds,
                        isClickable = node.isClickable,
                        clickableContainerBounds = clickableBounds
                    )
                )
            }
        }

        val childCount = node.childCount
        for (i in 0 until childCount) {
            val child = node.getChild(i) ?: continue
            traverseNodeTree(child, windowId, depth + 1, out)
        }
    }

    private fun findNearestClickableBounds(node: AccessibilityNodeInfo, selfBounds: Rect): Rect? {
        if (node.isClickable) return Rect(selfBounds)
        var cursor: AccessibilityNodeInfo? = node.parent
        var hops = 0
        while (cursor != null && hops < 4) {
            if (cursor.isClickable) {
                val parentRect = Rect()
                cursor.getBoundsInScreen(parentRect)
                if (parentRect.width() > 0 && parentRect.height() > 0) {
                    return parentRect
                }
            }
            cursor = cursor.parent
            hops++
        }
        return null
    }

    fun showOverlayForDetection(detection: DetectionEvent) {
        // 사이버펑크 HUD 배너 지침: 상단 단일 스택 외 별도 플로팅 창 금지 (오더카드/수락 버튼 가림 원천 차단)
        hideOverlay()
    }

    fun hideOverlay() {
        mainHandler.post {
            val view = overlayView ?: return@post
            try {
                windowManager?.removeView(view)
            } catch (_: Exception) {
            }
            overlayView = null
        }
    }

    private fun dpToPx(dp: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            dp.toFloat(),
            resources.displayMetrics
        ).toInt()
    }

    fun getActiveOverlayExcludeRectsOnScreen(): List<Rect> {
        val rects = mutableListOf<Rect>()
        val pad = dpToPx(8)
        listOfNotNull(topHudAndAlertRoot, overlayView).forEach { view ->
            if (view.visibility == View.VISIBLE && view.isAttachedToWindow && view.width > 0 && view.height > 0) {
                val loc = IntArray(2)
                view.getLocationOnScreen(loc)
                rects.add(
                    Rect(
                        (loc[0] - pad).coerceAtLeast(0),
                        (loc[1] - pad).coerceAtLeast(0),
                        loc[0] + view.width + pad,
                        loc[1] + view.height + pad
                    )
                )
            }
        }
        return rects
    }

    private fun cancelStatusHudNotification() {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(NOTIFICATION_ID_AUTO_TOUCH_HUD)
        } catch (_: Exception) {
        }
    }

    private fun postStatusHudNotification(
        chipText: String,
        isActiveTap: Boolean,
        floodBlockedCount: Int
    ) {
        ensureAlertChannel()
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPi = PendingIntent.getActivity(
            this,
            50,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val switchIntent = Intent(ACTION_SWITCH_TO_MICRO_HUD).apply {
            setPackage(packageName)
        }
        val switchPi = PendingIntent.getBroadcast(
            this,
            51,
            switchIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val floodText = if (floodBlockedCount > 0) " · 폭주차단 $floodBlockedCount" else ""
        val title = if (isActiveTap) {
            "퀵콜 자동터치 최우선 실행 ($chipText)$floodText"
        } else {
            "퀵콜 $chipText$floodText"
        }
        val notif = NotificationCompat.Builder(this, CHANNEL_ID_AUTO_TOUCH_HUD)
            .setSmallIcon(android.R.drawable.presence_online)
            .setContentTitle(title)
            .setContentText("화면 가림 없이 상단 상태바에만 표시 중 · 탭하여 설정 열기")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(openPi)
            .addAction(0, "미니 점 전환", switchPi)
            .build()
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIFICATION_ID_AUTO_TOUCH_HUD, notif)
        } catch (_: Exception) {
        }
    }

    private fun getStatusBarTopPx(): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val top = windowManager?.currentWindowMetrics?.windowInsets
                    ?.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars())?.top ?: 0
                if (top > 0) return top
            } catch (_: Exception) {
            }
        }
        val resId = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (resId > 0) resources.getDimensionPixelSize(resId) else dpToPx(28)
    }

    private fun statusBarSafeLeftOffsetPx(): Int {
        // 삼성 One UI 좌측 시계(약 56dp) + 알림 아이콘 2~3개 구간을 여유 있게 회피하여 배치
        val widthDp = resources.displayMetrics.widthPixels / resources.displayMetrics.density.coerceAtLeast(1f)
        return if (widthDp < 385f) dpToPx(98) else dpToPx(112)
    }

    private fun statusBarCapsuleMaxWidthPx(): Int {
        val screenW = resources.displayMetrics.widthPixels
        val leftOffset = statusBarSafeLeftOffsetPx()
        var maxRight = screenW - dpToPx(124)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val cutoutRects = windowManager?.currentWindowMetrics?.windowInsets?.displayCutout?.boundingRects.orEmpty()
                for (rect in cutoutRects) {
                    if (rect.left > leftOffset + dpToPx(24) && rect.left < maxRight) {
                        maxRight = rect.left - dpToPx(4)
                    }
                }
            } catch (_: Exception) {
            }
        }
        return (maxRight - leftOffset).coerceIn(dpToPx(56), dpToPx(150))
    }

    @Suppress("DEPRECATION")
    private fun showOrUpdateStatusBarHudOverlay(
        chipText: String,
        isActiveTap: Boolean,
        isUrgentOn: Boolean,
        floodBlockedCount: Int
    ) {
        val statusBarH = getStatusBarTopPx().coerceAtLeast(dpToPx(20))
        val pillH = (statusBarH - dpToPx(6)).coerceIn(dpToPx(15), dpToPx(21))
        val yOffset = ((statusBarH - pillH) / 2).coerceAtLeast(dpToPx(2))
        val xOffset = statusBarSafeLeftOffsetPx()
        val maxW = statusBarCapsuleMaxWidthPx()
        val dm = resources.displayMetrics
        val fontClamp = resources.configuration.fontScale.coerceIn(0.9f, 1.05f)
        val floodSuffix = if (floodBlockedCount > 0) " · 폭주$floodBlockedCount" else ""
        val dotColor = when {
            isUrgentOn -> "#FF3B4E"
            isActiveTap -> "#34F5C5"
            else -> "#22D3EE"
        }
        val textColor = when {
            isUrgentOn -> "#FF9AA3"
            isActiveTap -> "#34F5C5"
            else -> "#E2F4FF"
        }
        val borderColor = when {
            isUrgentOn -> "#CCFF3B4E"
            isActiveTap -> "#CC34F5C5"
            else -> "#B322D3EE"
        }

        val view = statusBarHudView
        if (view == null) {
            val pill = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dpToPx(6), 0, dpToPx(6), 0)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = pillH / 2f
                    setColor(Color.parseColor("#E6040912"))
                    setStroke(dpToPx(1).coerceAtLeast(1), Color.parseColor(borderColor))
                }
                val dot = TextView(context).apply {
                    tag = "sb_dot"
                    text = "●"
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, 7.5f * dm.density * fontClamp)
                    setTextColor(Color.parseColor(dotColor))
                    setPadding(0, 0, dpToPx(3), 0)
                    includeFontPadding = false
                }
                val label = TextView(context).apply {
                    tag = "sb_label"
                    text = "$chipText$floodSuffix"
                    typeface = android.graphics.Typeface.MONOSPACE
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, 8.6f * dm.density * fontClamp)
                    setTextColor(Color.parseColor(textColor))
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    includeFontPadding = false
                }
                addView(dot)
                addView(label)
            }
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                pillH,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = xOffset
                y = yOffset
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
            pill.findViewWithTag<TextView>("sb_label")?.maxWidth = maxW - dpToPx(18)
            try {
                windowManager?.addView(pill, params)
                statusBarHudView = pill
                statusBarHudParams = params
            } catch (_: Exception) {
            }
        } else {
            val bg = view.background as? GradientDrawable
            bg?.setStroke(dpToPx(1).coerceAtLeast(1), Color.parseColor(borderColor))
            view.findViewWithTag<TextView>("sb_dot")?.setTextColor(Color.parseColor(dotColor))
            view.findViewWithTag<TextView>("sb_label")?.apply {
                text = "$chipText$floodSuffix"
                setTextColor(Color.parseColor(textColor))
                maxWidth = maxW - dpToPx(18)
            }
            view.visibility = View.VISIBLE
            statusBarHudParams?.let { params ->
                params.x = xOffset
                params.y = yOffset
                params.height = pillH
                try {
                    windowManager?.updateViewLayout(view, params)
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun hideStatusBarHudOverlay() {
        statusBarHudView?.visibility = View.GONE
    }

    private fun removeStatusBarHudOverlay() {
        statusBarHudView?.let { v ->
            try {
                windowManager?.removeView(v)
            } catch (_: Exception) {
            }
        }
        statusBarHudView = null
        statusBarHudParams = null
    }

    private fun updateStatusHud(
        activeTapCount: Int? = null,
        activePriceWon: Int? = null,
        outsideTargetApp: Boolean = false
    ) {
        lastOutsideTargetAppState = outsideTargetApp
        mainHandler.post {
            val uiState = QuickCallStateRepository.uiState.value
            val session = activeAutoTouchSession
            val shouldShowHud = uiState.autoTouchEnabled || uiState.alarmEnabled || uiState.ocrAlarmEnabled
            val hasActiveAlerts = activeSpecBanners.isNotEmpty()
            if (!shouldShowHud) {
                cancelStatusHudNotification()
                hideStatusBarHudOverlay()
                hudSlotContainer?.removeAllViews()
                hudSlotContainer?.visibility = View.GONE
                syncTopContainerLayout()
                return@post
            }

            val tapCount = activeTapCount ?: session?.tapCount
            val isActiveTap = uiState.autoTouchEnabled && tapCount != null && tapCount > 0
            val microText = when {
                !uiState.autoTouchEnabled -> "감시"
                isActiveTap -> {
                    val priceTag = activePriceWon?.let { " ${PriceParser.formatWon(it)}" }.orEmpty()
                    "${tapCount}/15$priceTag"
                }
                outsideTargetApp && !uiState.targetAllApps -> "대기"
                else -> "터치"
            }
            val fullChipText = when {
                !uiState.autoTouchEnabled -> "AUTO-TOUCH OFF"
                isActiveTap -> {
                    val priceTag = activePriceWon?.let { " · ${PriceParser.formatWon(it)}" }.orEmpty()
                    "AUTO-TOUCH ${tapCount}/15$priceTag"
                }
                outsideTargetApp && !uiState.targetAllApps -> "AUTO-TOUCH STANDBY"
                else -> {
                    val scopeLabel = if (uiState.targetAllApps) "ALL" else uiState.targetAppSummary
                    "AUTO-TOUCH ON · $scopeLabel"
                }
            }

            if (uiState.autoTouchBannerMode == AutoTouchBannerMode.NOTIFICATION_ONLY) {
                hideStatusBarHudOverlay()
                hudSlotContainer?.removeAllViews()
                hudSlotContainer?.visibility = View.GONE
                postStatusHudNotification(
                    chipText = fullChipText,
                    isActiveTap = isActiveTap,
                    floodBlockedCount = uiState.urgentFloodBlockedCount
                )
                syncTopContainerLayout()
                return@post
            }

            cancelStatusHudNotification()

            // 경보 배너 또는 전체화면 인트로 표시 중에는 자동터치 HUD를 자동 숨김하여 배너 중복/겹침 원천 차단
            if (hasActiveAlerts) {
                hideStatusBarHudOverlay()
                hudSlotContainer?.removeAllViews()
                hudSlotContainer?.visibility = View.GONE
                syncTopContainerLayout()
                return@post
            }

            val hasUrgent = activeSpecBanners.any { it.data.kind == BannerSpecRenderer.BannerKind.URGENT }
            if (uiState.autoTouchBannerMode == AutoTouchBannerMode.STATUS_BAR) {
                hudSlotContainer?.removeAllViews()
                hudSlotContainer?.visibility = View.GONE
                showOrUpdateStatusBarHudOverlay(
                    chipText = microText,
                    isActiveTap = isActiveTap,
                    isUrgentOn = hasUrgent,
                    floodBlockedCount = uiState.urgentFloodBlockedCount
                )
                syncTopContainerLayout()
                return@post
            }

            hideStatusBarHudOverlay()
            if (!ensureTopHudAndAlertContainer()) return@post

            val chipTextForMode = if (uiState.autoTouchBannerMode == AutoTouchBannerMode.MICRO_PILL) {
                microText
            } else {
                fullChipText
            }

            hudSlotContainer?.let { slot ->
                slot.removeAllViews()
                slot.addView(
                    BannerSpecRenderer.buildTopHudBar(
                        context = this,
                        statusChipText = chipTextForMode,
                        isActive = isActiveTap,
                        isUrgentOn = hasUrgent,
                        minimized = uiState.autoTouchBannerMode != AutoTouchBannerMode.EXPANDED,
                        bannerMode = uiState.autoTouchBannerMode,
                        floodBlockedCount = uiState.urgentFloodBlockedCount,
                        onToggleMinimize = {
                            val currentMode = QuickCallStateRepository.uiState.value.autoTouchBannerMode
                            val nextMode = if (currentMode == AutoTouchBannerMode.EXPANDED) {
                                AutoTouchBannerMode.STATUS_BAR
                            } else {
                                AutoTouchBannerMode.EXPANDED
                            }
                            QuickCallStateRepository.setAutoTouchBannerMode(nextMode)
                            getSharedPreferences("quickcall_prefs", Context.MODE_PRIVATE)
                                .edit()
                                .putString("auto_touch_banner_mode", nextMode.prefValue)
                                .putBoolean("auto_touch_banner_minimized", nextMode != AutoTouchBannerMode.EXPANDED)
                                .apply()
                            updateStatusHud(activeTapCount, activePriceWon, outsideTargetApp)
                        },
                        onMoveToNotification = {
                            QuickCallStateRepository.setAutoTouchBannerMode(AutoTouchBannerMode.NOTIFICATION_ONLY)
                            getSharedPreferences("quickcall_prefs", Context.MODE_PRIVATE)
                                .edit()
                                .putString("auto_touch_banner_mode", AutoTouchBannerMode.NOTIFICATION_ONLY.prefValue)
                                .putBoolean("auto_touch_banner_minimized", true)
                                .apply()
                            updateStatusHud(activeTapCount, activePriceWon, outsideTargetApp)
                        }
                    )
                )
                slot.visibility = View.VISIBLE
            }
            syncTopContainerLayout()
        }
    }

    private fun showTapIndicatorCircle(tapX: Float, tapY: Float) {
        mainHandler.post {
            mainHandler.removeCallbacks(hideTapCircleRunnable)
            val radius = dpToPx(14).coerceAtLeast(18)
            tapCircleRadiusPx = radius
            val diameter = radius * 2

            if (tapCircleView == null) {
                val circle = View(this).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(Color.parseColor("#D9000000"))
                        setStroke(dpToPx(2), Color.parseColor("#EEFFFFFF"))
                    }
                }
                val params = WindowManager.LayoutParams(
                    diameter,
                    diameter,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.TOP or Gravity.START
                    x = (tapX.toInt() - radius)
                    y = (tapY.toInt() - radius)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        layoutInDisplayCutoutMode =
                            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    }
                }
                try {
                    windowManager?.addView(circle, params)
                    tapCircleView = circle
                    tapCircleLayoutParams = params
                } catch (_: Exception) {
                    return@post
                }
            } else {
                val circle = tapCircleView ?: return@post
                val params = tapCircleLayoutParams ?: return@post
                params.x = (tapX.toInt() - tapCircleRadiusPx)
                params.y = (tapY.toInt() - tapCircleRadiusPx)
                circle.visibility = View.VISIBLE
                try {
                    windowManager?.updateViewLayout(circle, params)
                } catch (_: Exception) {
                }
            }

            tapCircleView?.apply {
                scaleX = 0.72f
                scaleY = 0.72f
                alpha = 1f
                animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(110L)
                    .start()
            }
            mainHandler.postDelayed(hideTapCircleRunnable, 320L)
        }
    }

    @Suppress("DEPRECATION")
    private fun ensureTopHudAndAlertContainer(): Boolean {
        if (topHudAndAlertRoot != null) return true
        val stack = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            clipChildren = false
            clipToPadding = false
            setPadding(dpToPx(8), 0, dpToPx(8), 0)
            visibility = View.GONE
        }

        val hudSlot = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            clipChildren = false
            clipToPadding = false
            visibility = View.GONE
        }
        val bannerSlot = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }

        stack.addView(
            hudSlot,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )
        stack.addView(
            bannerSlot,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = getStatusBarTopPx() + dpToPx(2)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        return try {
            windowManager?.addView(stack, params)
            topHudAndAlertRoot = stack
            topHudLayoutParams = params
            hudSlotContainer = hudSlot
            bannerStackContainer = bannerSlot
            true
        } catch (_: Exception) {
            false
        }
    }

    /**
     * 자동터치(및 실제 터치) 최우선 보장:
     * - 소액(MICRO)·확인(CONFIRM)·불확실(UNVERIFIED) 단일 배너만 표시 중일 때는 FLAG_NOT_TOUCHABLE 유지로 화면 터치 완전 통과
     * - 자동터치 세션 중이거나 제스처 실행 직전(forcePassThrough)에는 긴급/캐러셀 포함 전체 오버레이를 즉시 터치 통과로 전환
     */
    private fun syncTopHudTouchability(forcePassThrough: Boolean = false) {
        val applyBlock = {
            topHudAndAlertRoot?.let { root ->
                topHudLayoutParams?.let { params ->
                    val uiState = QuickCallStateRepository.uiState.value
                    val hasExpandedHud = activeSpecBanners.isEmpty() &&
                        hudSlotContainer?.visibility == View.VISIBLE &&
                        uiState.autoTouchBannerMode == AutoTouchBannerMode.EXPANDED
                    val hasUrgentBanner = activeSpecBanners.any { it.data.kind == BannerSpecRenderer.BannerKind.URGENT }
                    val distinctOrders = activeSpecBanners.map { it.data.orderId.ifBlank { it.data.id } }.distinct().size
                    val hasTouchableBanner = hasUrgentBanner || distinctOrders >= 2
                    val autoTouchActive = activeAutoTouchSession != null || isTapGestureInFlight
                    val shouldPassThrough = forcePassThrough ||
                        autoTouchActive ||
                        (!hasTouchableBanner && !hasExpandedHud)

                    val desiredFlags = if (shouldPassThrough) {
                        params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    } else {
                        params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                    }
                    if (desiredFlags != params.flags) {
                        params.flags = desiredFlags
                        try {
                            windowManager?.updateViewLayout(root, params)
                        } catch (_: Exception) {
                        }
                    }
                }
            }
        }
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            applyBlock()
        } else {
            mainHandler.post { applyBlock() }
        }
    }

    private fun priorityOrder(kind: BannerSpecRenderer.BannerKind): Int = when (kind) {
        BannerSpecRenderer.BannerKind.URGENT -> 0
        BannerSpecRenderer.BannerKind.CONFIRM -> 1
        BannerSpecRenderer.BannerKind.MICRO -> 2
        BannerSpecRenderer.BannerKind.UNVERIFIED -> 3
    }

    private fun stopMultiOrderCarouselTimer() {
        carouselAutoAdvanceRunnable?.let { mainHandler.removeCallbacks(it) }
        carouselAutoAdvanceRunnable = null
        carouselBarCleanup?.invoke()
        carouselBarCleanup = null
    }

    private fun dismissAllActiveBanners(markDismissed: Boolean = true) {
        stopMultiOrderCarouselTimer()
        val now = System.currentTimeMillis()
        activeSpecBanners.forEach { entry ->
            mainHandler.removeCallbacks(entry.dismissRunnable)
            entry.settleRunnable?.let { mainHandler.removeCallbacks(it) }
            entry.handle.cleanup()
            if (markDismissed && entry.data.orderId.isNotBlank()) {
                AlertFilterGate.markOrderDismissedByUser(entry.data.orderId, now)
            }
        }
        activeSpecBanners.clear()
        carouselPageIndex = 0
        carouselExpiresAtMs = 0L
        syncTopContainerLayout()
        updateStatusHud()
    }

    private fun dismissUrgentBannersOnAutoAccept() {
        mainHandler.post {
            stopMultiOrderCarouselTimer()
            val urgentEntries = activeSpecBanners.filter {
                it.data.kind == BannerSpecRenderer.BannerKind.URGENT
            }
            if (urgentEntries.isEmpty()) return@post
            urgentEntries.forEach { entry ->
                mainHandler.removeCallbacks(entry.dismissRunnable)
                entry.settleRunnable?.let { mainHandler.removeCallbacks(it) }
                entry.handle.cleanup()
                activeSpecBanners.remove(entry)
            }
            carouselPageIndex = 0
            carouselExpiresAtMs = activeSpecBanners.maxOfOrNull { it.expiresAtMs } ?: 0L
            syncTopContainerLayout()
            updateStatusHud()
        }
    }

    private fun syncTopContainerLayout(slideDirection: Int = 0) {
        val hudVisible = hudSlotContainer?.visibility == View.VISIBLE
        val container = bannerStackContainer
        stopMultiOrderCarouselTimer()

        val groupedByOrder = activeSpecBanners
            .groupBy { it.data.orderId.ifBlank { it.data.id } }
            .values
            .map { group ->
                group.sortedWith(
                    compareBy<ActiveSpecBanner> { priorityOrder(it.data.kind) }
                        .thenByDescending { it.data.priceWon ?: 0 }
                )
            }
            .sortedByDescending { group -> group.maxOfOrNull { it.data.priceWon ?: 0 } ?: 0 }

        val uiState = QuickCallStateRepository.uiState.value
        val calm = uiState.urgentCalmMode || BannerSpecRenderer.isReducedMotionEnabled(this)
        val now = System.currentTimeMillis()
        carouselExpiresAtMs = activeSpecBanners.maxOfOrNull { it.expiresAtMs } ?: 0L

        if (container != null) {
            container.removeAllViews()
            val pairGap = dpToPx(4)

            if (groupedByOrder.size >= 2) {
                val totalPages = groupedByOrder.size
                if (carouselPageIndex >= totalPages || carouselPageIndex < 0) {
                    carouselPageIndex = 0
                }
                val fallbackRemainMs = uiState.urgentDisplaySeconds.coerceIn(5, 300) * 1000L
                val remainMs = if (carouselExpiresAtMs > now) (carouselExpiresAtMs - now) else fallbackRemainMs
                val remainSec = ((remainMs + 999L) / 1000L).toInt().coerceAtLeast(1)

                val (pagerBar, barCleanup) = BannerSpecRenderer.buildMultiOrderCarouselBar(
                    context = this,
                    currentPageIndex = carouselPageIndex,
                    totalPages = totalPages,
                    remainingSeconds = remainSec,
                    calm = calm,
                    onPrev = {
                        carouselPageIndex = (carouselPageIndex - 1 + totalPages) % totalPages
                        syncTopContainerLayout(slideDirection = -1)
                    },
                    onNext = {
                        carouselPageIndex = (carouselPageIndex + 1) % totalPages
                        syncTopContainerLayout(slideDirection = 1)
                    },
                    onDismissAll = { dismissAllActiveBanners(markDismissed = true) }
                )
                carouselBarCleanup = barCleanup
                container.addView(
                    pagerBar,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        bottomMargin = dpToPx(3)
                    }
                )

                val pageSlot = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    clipChildren = false
                    clipToPadding = false
                }
                val pageEntries = groupedByOrder[carouselPageIndex].take(2)
                pageEntries.forEachIndexed { idx, entry ->
                    (entry.view.parent as? android.view.ViewGroup)?.removeView(entry.view)
                    val lp = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        topMargin = if (idx == 0) 0 else pairGap
                    }
                    pageSlot.addView(entry.view, lp)
                }
                container.addView(
                    pageSlot,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                )

                if (!calm && slideDirection != 0) {
                    val shiftPx = resources.displayMetrics.widthPixels * 0.34f * slideDirection
                    pageSlot.translationX = shiftPx
                    pageSlot.alpha = 0.25f
                    pageSlot.animate()
                        .translationX(0f)
                        .alpha(1f)
                        .setDuration(320L)
                        .setInterpolator(android.view.animation.DecelerateInterpolator(2.0f))
                        .start()
                }

                val advanceRun = Runnable {
                    if (activeSpecBanners.isEmpty()) return@Runnable
                    val groupsCount = activeSpecBanners
                        .groupBy { it.data.orderId.ifBlank { it.data.id } }
                        .size
                    if (groupsCount >= 2) {
                        carouselPageIndex = (carouselPageIndex + 1) % groupsCount
                        syncTopContainerLayout(slideDirection = 1)
                    }
                }
                carouselAutoAdvanceRunnable = advanceRun
                mainHandler.postDelayed(advanceRun, 7_000L)
            } else {
                carouselPageIndex = 0
                val singleEntries = groupedByOrder.firstOrNull().orEmpty().take(2)
                singleEntries.forEachIndexed { idx, entry ->
                    (entry.view.parent as? android.view.ViewGroup)?.removeView(entry.view)
                    val lp = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        topMargin = if (idx == 0) 0 else pairGap
                    }
                    container.addView(entry.view, lp)
                }
            }
        }

        val hasUrgent = activeSpecBanners.any { it.data.kind == BannerSpecRenderer.BannerKind.URGENT }
        syncScreenEdgeBandOverlay(
            showRim = hasUrgent && uiState.urgentScreenBandEnabled,
            glow = uiState.urgentBandGlow,
            calm = calm
        )

        topHudAndAlertRoot?.visibility =
            if (hudVisible || activeSpecBanners.isNotEmpty()) View.VISIBLE else View.GONE
        syncTopHudTouchability()
    }

    @Suppress("DEPRECATION")
    private fun syncScreenEdgeBandOverlay(showRim: Boolean, glow: Float, calm: Boolean) {
        if (!showRim) {
            screenEdgeBandHandle?.let { handle ->
                handle.cleanup()
                try {
                    windowManager?.removeView(handle.view)
                } catch (_: Exception) {
                }
            }
            screenEdgeBandHandle = null
            screenEdgeBandState = null
            return
        }
        val nextState = glow to calm
        if (screenEdgeBandHandle != null && screenEdgeBandState == nextState) return

        screenEdgeBandHandle?.let { old ->
            old.cleanup()
            try {
                windowManager?.removeView(old.view)
            } catch (_: Exception) {
            }
        }
        val handle = BannerSpecRenderer.buildScreenEdgeBandView(this, glow, calm)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        try {
            windowManager?.addView(handle.view, params)
            screenEdgeBandHandle = handle
            screenEdgeBandState = nextState
        } catch (_: Exception) {
            handle.cleanup()
            screenEdgeBandHandle = null
            screenEdgeBandState = null
        }
    }

    fun showSpecBanner(
        data: BannerSpecRenderer.SpecBannerData,
        durationMs: Long = 60_000L,
        styleOverride: UrgentAlertStyle? = null,
        expiryStaggerMs: Long = 0L
    ) {
        mainHandler.post {
            if (!ensureTopHudAndAlertContainer()) return@post
            val uiState = QuickCallStateRepository.uiState.value
            // 카테고리별 사용자 설정 배너 표출 시간 엄수 (긴급·확인·소액·불확실 각 5초 ~ 5분)
            val baseDurationMs = when (data.kind) {
                BannerSpecRenderer.BannerKind.URGENT -> uiState.urgentDisplaySeconds.coerceIn(5, 300) * 1000L
                BannerSpecRenderer.BannerKind.CONFIRM -> uiState.confirmDisplaySeconds.coerceIn(5, 300) * 1000L
                BannerSpecRenderer.BannerKind.MICRO -> uiState.smallPriceDisplaySeconds.coerceIn(5, 300) * 1000L
                BannerSpecRenderer.BannerKind.UNVERIFIED -> uiState.unverifiedDisplaySeconds.coerceIn(5, 300) * 1000L
            }
            val effectiveDurationMs = baseDurationMs + expiryStaggerMs.coerceAtLeast(0L)
            val nowMs = System.currentTimeMillis()
            val expiresAtMs = nowMs + effectiveDurationMs

            val urgentCfg = BannerSpecRenderer.UrgentVisualConfig(
                style = styleOverride ?: uiState.urgentAlertStyle,
                introEnabled = uiState.urgentIntroEnabled,
                screenBandEnabled = uiState.urgentScreenBandEnabled,
                bandGlow = uiState.urgentBandGlow,
                displaySeconds = (baseDurationMs / 1000L).toInt().coerceIn(5, 300),
                calmMode = uiState.urgentCalmMode,
                opticalBarEnabled = uiState.opticalBarEnabled,
                opticalPreset = uiState.opticalPreset,
                opticalPattern = uiState.opticalPattern,
                opticalFrameMode = uiState.opticalFrameMode,
                opticalFrameColor = uiState.opticalFrameColor,
                opticalLensEnabled = uiState.opticalLensEnabled,
                opticalLensStyle = uiState.opticalLensStyle,
                opticalLensStrobe = uiState.opticalLensStrobe,
                opticalLensColor = uiState.opticalLensColor,
                opticalCellFillMode = uiState.opticalCellFillMode,
                opticalDotMatrix = uiState.opticalDotMatrix,
                opticalStrobeSpeed = uiState.opticalStrobeSpeed,
                opticalHazardStripe = uiState.opticalHazardStripe,
                opticalBrightnessPct = uiState.opticalBrightnessPct,
                opticalGlowPct = uiState.opticalGlowPct,
                opticalSaturationPct = uiState.opticalSaturationPct,
                opticalModuleMask = uiState.opticalModuleMask,
                soundTitle = uiState.urgentSoundTitle.ifBlank { "시스템 알림 설정 따름" },
                cooldownSeconds = uiState.urgentCooldownSeconds.coerceIn(0, 300)
            )

            // 동일 오더+동일 배너 종류는 갱신, 서로 다른 오더는 고액순 캐러셀로 누적 후 순차 만료 닫기
            val existingIdx = activeSpecBanners.indexOfFirst {
                it.data.orderId == data.orderId && it.data.kind == data.kind
            }
            if (existingIdx >= 0) {
                val old = activeSpecBanners.removeAt(existingIdx)
                mainHandler.removeCallbacks(old.dismissRunnable)
                old.settleRunnable?.let { mainHandler.removeCallbacks(it) }
                old.handle.cleanup()
            }

            lateinit var entry: ActiveSpecBanner
            val dismissRunnable = Runnable {
                mainHandler.removeCallbacks(entry.dismissRunnable)
                entry.settleRunnable?.let { mainHandler.removeCallbacks(it) }
                entry.handle.cleanup()
                activeSpecBanners.remove(entry)
                syncTopContainerLayout()
                updateStatusHud()
            }

            val isUrgent = data.kind == BannerSpecRenderer.BannerKind.URGENT
            val dismissAction = {
                dismissAllActiveBanners(markDismissed = true)
            }

            val handle = BannerSpecRenderer.buildBannerHandle(
                context = this,
                data = data,
                urgentConfig = urgentCfg,
                onTapDismiss = if (isUrgent) dismissAction else null
            )

            val settleRunnable = if (isUrgent) {
                Runnable {
                    handle.enterSettlePhase()
                    screenEdgeBandHandle?.fadeOutForSettle()
                }
            } else null

            entry = ActiveSpecBanner(
                data = data,
                handle = handle,
                dismissRunnable = dismissRunnable,
                settleRunnable = settleRunnable,
                expiresAtMs = expiresAtMs
            )
            activeSpecBanners.add(entry)

            if (isUrgent && settleRunnable != null) {
                val settleAtMs = (effectiveDurationMs - 2_000L).coerceAtLeast(1_500L)
                mainHandler.postDelayed(settleRunnable, settleAtMs)
            }

            syncTopContainerLayout()
            updateStatusHud()

            mainHandler.postDelayed(dismissRunnable, effectiveDurationMs)
        }
    }

    /**
     * 설정 화면에서 현재 설정된 긴급 경보 디자인·옵션을 즉시 시험 발령한다.
     */
    fun triggerTestUrgentAlert() {
        val now = System.currentTimeMillis()
        val testPrice = 36_800
        val stats = OrderDeepLearningEngine.getStats()
        showSpecBanner(
            BannerSpecRenderer.SpecBannerData(
                id = "test_urgent_$now",
                orderId = "test_urgent_$now",
                kind = BannerSpecRenderer.BannerKind.URGENT,
                priceWon = testPrice,
                typeCargoLine = "급송 · 소형",
                metaPrefix = "SRC",
                metaText = "수락버튼 단가 · 테스트 발령",
                confidenceScore = (92 + stats.lastBoostPoints).coerceIn(85, 99),
                confidenceGrade = AlertFilterGate.ConfidenceGrade.HIGH,
                dlBoostPoints = stats.lastBoostPoints
            )
        )
        triggerStandaloneAlert(
            summaryLabel = "급송 · 소형 (테스트)",
            primaryPriceWon = testPrice,
            isOcrSource = false,
            emitOverlayBanner = false
        )
    }

    /**
     * 다중 긴급 3건 연속 시험 발령: 고액순(42,500원 → 36,800원 → 24,000원) 정렬, 7초 자동 전환, 설정된 표출 시간 후 차례대로 닫기 검증
     */
    fun triggerMultiUrgentTestSequence() {
        val now = System.currentTimeMillis()
        val stats = OrderDeepLearningEngine.getStats()
        val samples = listOf(
            Triple(24_000, "일반 · 중형 (다중3)", "테스트 #3 · 24,000원"),
            Triple(42_500, "특송 · 대형 (다중1)", "테스트 #1 · 최고액 42,500원"),
            Triple(36_800, "급송 · 소형 (다중2)", "테스트 #2 · 36,800원")
        ).sortedByDescending { it.first }

        samples.forEachIndexed { idx, (price, typeCargo, meta) ->
            showSpecBanner(
                data = BannerSpecRenderer.SpecBannerData(
                    id = "multi_test_${now}_$idx",
                    orderId = "multi_test_${now}_$idx",
                    kind = BannerSpecRenderer.BannerKind.URGENT,
                    priceWon = price,
                    typeCargoLine = typeCargo,
                    metaPrefix = "MULTI",
                    metaText = meta,
                    confidenceScore = (94 - idx * 2 + stats.lastBoostPoints).coerceIn(85, 99),
                    confidenceGrade = AlertFilterGate.ConfidenceGrade.HIGH,
                    dlBoostPoints = stats.lastBoostPoints
                ),
                expiryStaggerMs = idx * 350L
            )
        }
        triggerStandaloneAlert(
            summaryLabel = "다중 긴급 3건 (${samples.first().first}원 외)",
            primaryPriceWon = samples.first().first,
            isOcrSource = false,
            emitOverlayBanner = false
        )
    }

    /**
     * 설정 화면에서 각 배너 디자인(적색경보 카드/확인/소액/신뢰도 낮음)을 개별 시험 발령한다.
     */
    fun triggerTestBanner(kind: BannerSpecRenderer.BannerKind, styleOverride: UrgentAlertStyle? = null) {
        val now = System.currentTimeMillis()
        val uiState = QuickCallStateRepository.uiState.value
        val stats = OrderDeepLearningEngine.getStats()
        when (kind) {
            BannerSpecRenderer.BannerKind.URGENT -> {
                val testPrice = 36_800
                showSpecBanner(
                    BannerSpecRenderer.SpecBannerData(
                        id = "test_urgent_$now",
                        orderId = "test_urgent_$now",
                        kind = BannerSpecRenderer.BannerKind.URGENT,
                        priceWon = testPrice,
                        typeCargoLine = "급송 · 소형",
                        metaPrefix = "SRC",
                        metaText = if (styleOverride == UrgentAlertStyle.RED_ALERT_CARD) "적색경보 카드 · 테스트 발령" else "수락버튼 단가 · 테스트 발령",
                        confidenceScore = (92 + stats.lastBoostPoints).coerceIn(85, 99),
                        confidenceGrade = AlertFilterGate.ConfidenceGrade.HIGH,
                        dlBoostPoints = stats.lastBoostPoints
                    ),
                    styleOverride = styleOverride
                )
                triggerStandaloneAlert(
                    summaryLabel = "급송 · 소형 (테스트)",
                    primaryPriceWon = testPrice,
                    isOcrSource = false,
                    emitOverlayBanner = false
                )
            }
            BannerSpecRenderer.BannerKind.CONFIRM -> {
                showSpecBanner(
                    BannerSpecRenderer.SpecBannerData(
                        id = "test_confirm_$now",
                        orderId = "test_confirm_$now",
                        kind = BannerSpecRenderer.BannerKind.CONFIRM,
                        priceWon = 18_500,
                        typeCargoLine = "일반 · 소형 (테스트)",
                        metaPrefix = "MATCH",
                        metaText = "검색어 조건 일치 · 확인 알림 테스트",
                        confidenceScore = 88,
                        confidenceGrade = AlertFilterGate.ConfidenceGrade.HIGH
                    )
                )
                SoundPlayer.enqueueCheckAlert(
                    context = applicationContext,
                    reasonText = "확인 알림 테스트",
                    ttsEnabled = uiState.ttsEnabled,
                    soundEnabled = uiState.checkSoundEnabled,
                    customSoundUri = uiState.checkSoundUri,
                    channelId = CHANNEL_ID_CHECK_ALERT_V2,
                    soundIndex = uiState.confirmSoundIndex,
                    repeatCount = uiState.confirmSoundRepeat
                )
            }
            BannerSpecRenderer.BannerKind.MICRO -> {
                showSpecBanner(
                    BannerSpecRenderer.SpecBannerData(
                        id = "test_micro_$now",
                        orderId = "test_micro_$now",
                        kind = BannerSpecRenderer.BannerKind.MICRO,
                        priceWon = 4_800,
                        typeCargoLine = "초소형 · 소액 퀵 (테스트)",
                        metaPrefix = "SRC",
                        metaText = "직접 확인 수락 권장 · 테스트",
                        confidenceScore = 86,
                        confidenceGrade = AlertFilterGate.ConfidenceGrade.HIGH
                    )
                )
                SoundPlayer.enqueueSmallPriceAlert(
                    context = applicationContext,
                    summaryLabel = "초소형 소액 퀵",
                    priceWon = 4_800,
                    ttsEnabled = uiState.ttsEnabled,
                    soundEnabled = uiState.smallPriceSoundEnabled,
                    customSoundUri = uiState.smallPriceSoundUri,
                    channelId = CHANNEL_ID_SMALL_PRICE_ALERT_V2,
                    soundIndex = uiState.smallSoundIndex,
                    repeatCount = uiState.smallSoundRepeat
                )
            }
            BannerSpecRenderer.BannerKind.UNVERIFIED -> {
                showSpecBanner(
                    BannerSpecRenderer.SpecBannerData(
                        id = "test_low_$now",
                        orderId = "test_low_$now",
                        kind = BannerSpecRenderer.BannerKind.UNVERIFIED,
                        priceWon = 14_000,
                        typeCargoLine = "미확정 · 행 혼입 의심 (테스트)",
                        metaPrefix = "F1",
                        metaText = "신뢰도 낮음(52점) · 무음 배너만 표시",
                        confidenceScore = 52,
                        confidenceGrade = AlertFilterGate.ConfidenceGrade.LOW,
                        silentOnly = true,
                        dlBoostPoints = stats.lastBoostPoints
                    )
                )
            }
        }
    }

    /**
     * 설정 화면에서 현재 화면을 수동으로 1장 캡처해 휴대폰 갤러리(Pictures/QuickCall_Orders)에 저장하고
     * 온디바이스 딥러닝(MLP) 학습을 즉시 수행한다.
     */
    fun triggerManualCaptureAndLearn() {
        val uiState = QuickCallStateRepository.uiState.value
        val det = uiState.lastDetection
        val fp = "manual_${System.currentTimeMillis()}"
        val input = OrderDeepLearningEngine.OrderFeatureInput(
            appPackage = packageName,
            quickTypeLabel = det?.quickTypeLabel ?: "퀵 급송",
            cargoLabel = det?.matchedCargoKeywords?.joinToString("·").orEmpty().ifBlank { "소형" },
            priceWon = det?.primaryPriceWon ?: uiState.minPriceWon,
            priceSourceLabel = det?.priceSourceLabel ?: "수락버튼 단가",
            hasLiteralQuickBadge = true,
            buttonVerified = det?.acceptButton?.isVerified ?: true,
            isSingleOrderScreen = true,
            hasCrossContamination = false,
            consecutiveFrames = 2,
            isOcrSource = false
        )
        captureUrgentOrderAndLearnAsync(
            fingerprint = fp,
            featureInput = input,
            existingBitmap = null,
            category = "URGENT",
            saveToGallery = uiState.urgentAutoCaptureGalleryEnabled,
            outcomeReason = "사용자 수동 캡처·갤러리 저장"
        )
    }

    /**
     * 퀵 오더 표출 시 화면 1장을 비동기로 캡처·휴대폰 갤러리 저장(MediaStore)하고 온디바이스 딥러닝(MLP) 학습을 수행한다.
     * (자동터치 최우선 로직 실행을 지연시키지 않도록 항상 별도 executor에서 수행된다.)
     */
    private fun captureUrgentOrderAndLearnAsync(
        fingerprint: String,
        featureInput: OrderDeepLearningEngine.OrderFeatureInput,
        existingBitmap: Bitmap?,
        category: String = "URGENT",
        saveToGallery: Boolean = true,
        outcomeReason: String = ""
    ) {
        val executor = screenshotExecutor ?: return
        fun pushStats(stats: OrderDeepLearningEngine.EngineStats, withLog: Boolean) {
            val galleryNote = if (stats.lastGalleryPath != null && saveToGallery) " · 갤러리 저장됨" else ""
            val catKo = AlertSampleLogger.categoryLabelKo(category)
            QuickCallStateRepository.updateDeepLearningStats(
                capturedCount = stats.capturedCount,
                trainedSteps = stats.trainedSteps,
                accuracyPct = stats.estimatedAccuracyPct,
                lastBoostPoints = stats.lastBoostPoints,
                lastCapturePath = stats.lastCapturePath,
                logMessage = if (withLog) {
                    "[DL 자동캡처·학습] $catKo 1장 저장 완료$galleryNote (누적 ${stats.totalLifetimeCaptured}장 · 정확도 ${stats.estimatedAccuracyPct}%)"
                } else null,
                totalLifetimeCaptured = stats.totalLifetimeCaptured,
                gallerySavedCount = stats.gallerySavedCount,
                negativeCount = stats.negativeCount,
                lastGalleryPath = stats.lastGalleryPath
            )
        }
        if (existingBitmap != null && !existingBitmap.isRecycled) {
            executor.execute {
                try {
                    val stats = OrderDeepLearningEngine.recordAndLearnUrgentCapture(
                        context = applicationContext,
                        fingerprint = fingerprint,
                        input = featureInput,
                        capturedBitmap = existingBitmap,
                        isTruePositiveLabel = category != "UNVERIFIED",
                        category = category,
                        saveToGallery = saveToGallery,
                        outcomeReason = outcomeReason
                    )
                    pushStats(stats, true)
                } finally {
                    try { existingBitmap.recycle() } catch (_: Exception) {}
                }
            }
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                takeScreenshot(
                    Display.DEFAULT_DISPLAY,
                    executor,
                    object : TakeScreenshotCallback {
                        override fun onSuccess(screenshot: ScreenshotResult) {
                            var bmp: Bitmap? = null
                            val hw = screenshot.hardwareBuffer
                            try {
                                val hwBmp = Bitmap.wrapHardwareBuffer(hw, screenshot.colorSpace)
                                bmp = hwBmp?.copy(Bitmap.Config.ARGB_8888, false)
                                hwBmp?.recycle()
                            } catch (_: Exception) {
                            } finally {
                                try { hw.close() } catch (_: Exception) {}
                            }
                            try {
                                val stats = OrderDeepLearningEngine.recordAndLearnUrgentCapture(
                                    context = applicationContext,
                                    fingerprint = fingerprint,
                                    input = featureInput,
                                    capturedBitmap = bmp,
                                    isTruePositiveLabel = category != "UNVERIFIED",
                                    category = category,
                                    saveToGallery = saveToGallery,
                                    outcomeReason = outcomeReason
                                )
                                pushStats(stats, true)
                            } finally {
                                try { bmp?.recycle() } catch (_: Exception) {}
                            }
                        }

                        override fun onFailure(errorCode: Int) {
                            val stats = OrderDeepLearningEngine.recordAndLearnUrgentCapture(
                                context = applicationContext,
                                fingerprint = fingerprint,
                                input = featureInput,
                                capturedBitmap = null,
                                isTruePositiveLabel = category != "UNVERIFIED",
                                category = category,
                                saveToGallery = false,
                                outcomeReason = outcomeReason
                            )
                            pushStats(stats, false)
                        }
                    }
                )
            } catch (_: Exception) {
            }
        } else {
            executor.execute {
                val stats = OrderDeepLearningEngine.recordAndLearnUrgentCapture(
                    context = applicationContext,
                    fingerprint = fingerprint,
                    input = featureInput,
                    capturedBitmap = null,
                    isTruePositiveLabel = category != "UNVERIFIED",
                    category = category,
                    saveToGallery = false,
                    outcomeReason = outcomeReason
                )
                pushStats(stats, false)
            }
        }
    }

    fun showUrgentAlertOverlayBanner(
        summaryLabel: String,
        primaryPriceWon: Int?,
        forOcr: Boolean = false,
        confidenceScore: Int = 94,
        priceSourceLabel: String = "최종 수익"
    ) {
        val uiState = QuickCallStateRepository.uiState.value
        val allowed = if (forOcr) uiState.ocrAlarmEnabled else uiState.alarmEnabled
        if (!allowed || !uiState.urgentAlarmEnabled) return
        val grade = AlertFilterGate.gradeForScore(confidenceScore)
        showSpecBanner(
            BannerSpecRenderer.SpecBannerData(
                id = "urgent_${summaryLabel}_${primaryPriceWon ?: 0}",
                orderId = "legacy_${summaryLabel}_${primaryPriceWon ?: 0}",
                kind = BannerSpecRenderer.BannerKind.URGENT,
                priceWon = primaryPriceWon,
                typeCargoLine = summaryLabel,
                metaPrefix = "SRC",
                metaText = priceSourceLabel.ifBlank { "단가 확인" },
                confidenceScore = confidenceScore,
                confidenceGrade = grade
            )
        )
    }

    fun showCheckAlertOverlayBanner(
        reasonText: String,
        forOcr: Boolean = false,
        confidenceScore: Int = 88,
        priceWon: Int? = null
    ) {
        val uiState = QuickCallStateRepository.uiState.value
        val allowed = if (forOcr) uiState.ocrAlarmEnabled else uiState.alarmEnabled
        if (!allowed || !uiState.checkAlarmEnabled || reasonText.isBlank()) return
        val grade = AlertFilterGate.gradeForScore(confidenceScore)
        showSpecBanner(
            BannerSpecRenderer.SpecBannerData(
                id = "confirm_${reasonText.hashCode()}",
                orderId = "legacy_confirm_${reasonText.hashCode()}",
                kind = if (grade == AlertFilterGate.ConfidenceGrade.LOW) {
                    BannerSpecRenderer.BannerKind.UNVERIFIED
                } else {
                    BannerSpecRenderer.BannerKind.CONFIRM
                },
                priceWon = priceWon,
                typeCargoLine = "검색어 확인",
                metaPrefix = "MATCH",
                metaText = reasonText,
                confidenceScore = confidenceScore,
                confidenceGrade = grade
            )
        )
    }

    fun showSmallPriceAlertOverlayBanner(
        summaryLabel: String,
        priceWon: Int?,
        forOcr: Boolean = false,
        confidenceScore: Int = 86
    ) {
        val uiState = QuickCallStateRepository.uiState.value
        val allowed = if (forOcr) uiState.ocrAlarmEnabled else uiState.alarmEnabled
        if (!allowed || !uiState.smallPriceAlarmEnabled) return
        val grade = AlertFilterGate.gradeForScore(confidenceScore)
        showSpecBanner(
            BannerSpecRenderer.SpecBannerData(
                id = "micro_${summaryLabel}_${priceWon ?: 0}",
                orderId = "legacy_micro_${summaryLabel}_${priceWon ?: 0}",
                kind = if (grade == AlertFilterGate.ConfidenceGrade.LOW) {
                    BannerSpecRenderer.BannerKind.UNVERIFIED
                } else {
                    BannerSpecRenderer.BannerKind.MICRO
                },
                priceWon = priceWon,
                typeCargoLine = summaryLabel,
                metaPrefix = "SRC",
                metaText = "소액 퀵 · 직접 확인 권장",
                confidenceScore = confidenceScore,
                confidenceGrade = grade
            )
        )
    }

    private fun removeVisualIndicators() {
        mainHandler.post {
            mainHandler.removeCallbacks(hideTapCircleRunnable)
            stopMultiOrderCarouselTimer()
            syncScreenEdgeBandOverlay(showRim = false, glow = 1f, calm = true)
            removeStatusBarHudOverlay()
            activeSpecBanners.forEach {
                mainHandler.removeCallbacks(it.dismissRunnable)
                it.settleRunnable?.let { sr -> mainHandler.removeCallbacks(sr) }
                it.handle.cleanup()
            }
            activeSpecBanners.clear()
            carouselPageIndex = 0
            carouselExpiresAtMs = 0L
            topHudAndAlertRoot?.let { v ->
                try {
                    windowManager?.removeView(v)
                } catch (_: Exception) {
                }
            }
            tapCircleView?.let { v ->
                try {
                    windowManager?.removeView(v)
                } catch (_: Exception) {
                }
            }
            topHudAndAlertRoot = null
            topHudLayoutParams = null
            hudSlotContainer = null
            bannerStackContainer = null
            tapCircleView = null
            tapCircleLayoutParams = null
        }
    }

    fun performUserConfirmedAcceptClick(detection: DetectionEvent) {
        executeSafeAcceptClick(
            event = detection,
            isAutoTouch = false,
            attemptNumber = 1,
            onResult = null
        )
    }

    private fun executeSafeAcceptClick(
        event: DetectionEvent,
        isAutoTouch: Boolean,
        attemptNumber: Int = 1,
        onResult: ((Boolean) -> Unit)?
    ) {
        val currentState = QuickCallStateRepository.uiState.value
        if (!isAutoTouch && currentState.runState != OcrRunState.RUNNING) {
            QuickCallStateRepository.markClickConsumed(
                event.tokenId,
                "OCR이 실행 중이 아니어서 클릭을 중단했습니다.",
                isError = true
            )
            onResult?.invoke(false)
            return
        }

        if (isAutoTouch && !currentState.autoTouchEnabled) {
            onResult?.invoke(false)
            return
        }

        val livePriceBlocked = currentState.priceFilterEnabled &&
            (event.primaryPriceWon == null || event.primaryPriceWon < currentState.minPriceWon)
        if (!event.conditionMatched) {
            QuickCallStateRepository.markClickConsumed(
                event.tokenId,
                "터치 조건(퀵 유형·물품 크기·기피단어)과 맞지 않아 수락/수락하기 터치를 차단했습니다.",
                isError = true
            )
            onResult?.invoke(false)
            return
        }
        if (!event.priceConditionMet || livePriceBlocked) {
            QuickCallStateRepository.markClickConsumed(
                event.tokenId,
                "기준 단가 조건(${PriceParser.formatWon(currentState.minPriceWon)} 이상)을 충족하지 않아 수락/수락하기 터치를 차단했습니다.",
                isError = true
            )
            onResult?.invoke(false)
            return
        }

        if (!isAutoTouch && event.clickConsumed) {
            QuickCallStateRepository.addLog("중복 클릭 방지: 이미 처리된 감지 건입니다.")
            onResult?.invoke(false)
            return
        }

        val buttonInfo = event.acceptButton
        val targetRect = buttonInfo.boundsInScreen
        if (!buttonInfo.isVerified || buttonInfo.popupBlocked || targetRect == null) {
            if (!isAutoTouch) {
                QuickCallStateRepository.markClickConsumed(
                    event.tokenId,
                    "수락 버튼이 확실히 확인되지 않아 클릭하지 않았습니다.",
                    isError = true
                )
            }
            onResult?.invoke(false)
            return
        }

        val liveGeometry = currentState.displayGeometry
        if (liveGeometry.widthPx > 0 && liveGeometry.heightPx > 0) {
            if (!isAutoTouch &&
                (liveGeometry.widthPx != buttonInfo.screenWidthPx ||
                    liveGeometry.heightPx != buttonInfo.screenHeightPx)
            ) {
                QuickCallStateRepository.markClickConsumed(
                    event.tokenId,
                    "화면 크기 또는 폴드 상태가 변경되어 오클릭 방지를 위해 클릭을 취소했습니다.",
                    isError = true
                )
                onResult?.invoke(false)
                return
            }

            if (targetRect.centerX() !in 0..liveGeometry.widthPx ||
                targetRect.centerY() !in 0..liveGeometry.heightPx
            ) {
                onResult?.invoke(false)
                return
            }
        }

        val restrictApps = !currentState.targetAllApps && currentState.targetAppPackages.isNotEmpty()
        val roots = collectAccessibleWindowRoots()
        for (root in roots) {
            val rootPkg = root.packageName?.toString().orEmpty()
            if (rootPkg == packageName) continue
            if (restrictApps && !currentState.targetAppPackages.contains(rootPkg)) continue
            if (hasBlockingPopupNode(root)) {
                if (!isAutoTouch) {
                    QuickCallStateRepository.markClickConsumed(
                        event.tokenId,
                        "안내 팝업(오더 유형·오더번호 안내)이 감지되어 클릭을 중단했습니다.",
                        isError = true
                    )
                }
                onResult?.invoke(false)
                return
            }

            if (hasDetailsNodeAtTarget(root, targetRect)) {
                if (!isAutoTouch) {
                    QuickCallStateRepository.markClickConsumed(
                        event.tokenId,
                        "'상세보기' 버튼이 감지되어 클릭을 차단했습니다.",
                        isError = true
                    )
                }
                onResult?.invoke(false)
                return
            }
        }

        val allowedRoots = if (restrictApps) {
            roots.filter { currentState.targetAppPackages.contains(it.packageName?.toString().orEmpty()) }
        } else {
            roots
        }
        val clickableTargetNode = findBestClickableAcceptNodeAt(allowedRoots, targetRect)
        if (!isAutoTouch && clickableTargetNode != null) {
            showTapIndicatorCircle(targetRect.centerX().toFloat(), targetRect.centerY().toFloat())
            val dispatched = clickableTargetNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            finalizeClickFeedback(event, dispatched, "노드 클릭 시도", isAutoTouch = false)
            onResult?.invoke(dispatched)
            return
        }

        val tapPoint: PointF = if (isAutoTouch) {
            AutoAcceptEvaluator.pickHumanTapPoint(targetRect)
        } else {
            PointF(targetRect.centerX().toFloat(), targetRect.centerY().toFloat())
        }
        val durationMs = if (isAutoTouch) {
            AutoAcceptEvaluator.nextHumanStrokeDurationMs(currentState.autoTouchSpeedMode)
        } else {
            70L
        }

        showTapIndicatorCircle(tapPoint.x, tapPoint.y)

        if (isAutoTouch && attemptNumber % 3 == 0 && clickableTargetNode != null) {
            val nodeClicked = clickableTargetNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            if (nodeClicked) {
                finalizeClickFeedback(
                    detection = event,
                    dispatched = true,
                    methodLabel = "오더카드 자동 노드 클릭(${attemptNumber}회)",
                    isAutoTouch = true
                )
                onResult?.invoke(true)
                return
            }
        }

        val path = Path().apply { moveTo(tapPoint.x, tapPoint.y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()

        // 최우선 원칙: 자동터치 제스처 발사 직전 모든 오버레이 배너를 즉시 터치 통과로 전환
        if (isAutoTouch) {
            syncTopHudTouchability(forcePassThrough = true)
        }

        val actionPrefix = if (isAutoTouch) "오더카드 자동 터치" else "좌표"
        val acceptedBySystem = dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    finalizeClickFeedback(
                        detection = event,
                        dispatched = true,
                        methodLabel = "$actionPrefix(${tapPoint.x.toInt()}, ${tapPoint.y.toInt()}) 탭 실행",
                        isAutoTouch = isAutoTouch
                    )
                    onResult?.invoke(true)
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    val fallbackClicked = clickableTargetNode?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
                    if (fallbackClicked) {
                        finalizeClickFeedback(
                            detection = event,
                            dispatched = true,
                            methodLabel = "$actionPrefix 노드 보조 클릭 실행",
                            isAutoTouch = isAutoTouch
                        )
                        onResult?.invoke(true)
                    } else {
                        if (isAutoTouch) {
                            QuickCallStateRepository.addLog("시스템 제스처가 취소되어 다음 간격에 재터치합니다.", isError = true)
                        } else {
                            QuickCallStateRepository.markClickConsumed(
                                event.tokenId,
                                "시스템에 의해 클릭 제스처가 취소되었습니다.",
                                isError = true
                            )
                        }
                        onResult?.invoke(false)
                    }
                }
            },
            mainHandler
        )

        if (!acceptedBySystem) {
            val fallbackClicked = clickableTargetNode?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
            if (fallbackClicked) {
                finalizeClickFeedback(
                    detection = event,
                    dispatched = true,
                    methodLabel = "$actionPrefix 노드 클릭 실행",
                    isAutoTouch = isAutoTouch
                )
                onResult?.invoke(true)
            } else {
                if (isAutoTouch) {
                    QuickCallStateRepository.addLog("접근성 제스처 요청이 거절되어 접근성 권한 상태를 확인해 주세요.", isError = true)
                } else {
                    QuickCallStateRepository.markClickConsumed(
                        event.tokenId,
                        "접근성 제스처 실행 요청에 실패했습니다.",
                        isError = true
                    )
                }
                onResult?.invoke(false)
            }
        }
    }

    private fun finalizeClickFeedback(
        detection: DetectionEvent,
        dispatched: Boolean,
        methodLabel: String,
        isAutoTouch: Boolean
    ) {
        if (!dispatched) {
            if (!isAutoTouch) {
                QuickCallStateRepository.markClickConsumed(
                    detection.tokenId,
                    "$methodLabel 실패 — 카카오 T 픽커 화면에서 직접 확인해 주세요.",
                    isError = true
                )
            }
            return
        }

        if (isAutoTouch) {
            QuickCallStateRepository.updateAutoTouchProgress(
                statusMessage = "$methodLabel 완료 ('수락' 유지 시 계속 터치)",
                logMessage = null
            )
            return
        }

        QuickCallStateRepository.markClickConsumed(
            detection.tokenId,
            "$methodLabel 완료 — 배정 및 화면 전환 확인 중...",
            isError = false
        )

        mainHandler.postDelayed({
            val afterDetection = QuickCallStateRepository.uiState.value.lastDetection
            val screenChanged = afterDetection == null ||
                afterDetection.screenFingerprint != detection.screenFingerprint
            if (screenChanged) {
                QuickCallStateRepository.addLog(
                    "클릭 후 화면 전환 감지됨 (최종 배정 성공 여부는 카카오 T 픽커 화면에서 확인 필요)"
                )
            } else {
                QuickCallStateRepository.addLog(
                    "클릭 후 동일 화면 유지됨 — 중복 터치를 차단합니다.",
                    isError = false
                )
            }
        }, 650L)
    }

    private fun findBestClickableAcceptNodeAt(
        roots: List<AccessibilityNodeInfo>,
        targetRect: Rect
    ): AccessibilityNodeInfo? {
        for (root in roots) {
            if (root.packageName?.toString() == packageName) continue
            val node = findExactAcceptNode(root, targetRect)
            if (node != null) return node
        }
        return null
    }

    private fun collectAccessibleWindowRoots(): List<AccessibilityNodeInfo> {
        val list = mutableListOf<AccessibilityNodeInfo>()
        try {
            windows?.forEach { w ->
                w.root?.let { list.add(it) }
            }
        } catch (_: Exception) {
        }
        if (list.isEmpty()) {
            rootInActiveWindow?.let { list.add(it) }
        }
        return list
    }

    private fun hasDetailsNodeAtTarget(node: AccessibilityNodeInfo, targetRect: Rect): Boolean {
        val text = node.text?.toString()?.replace(" ", "").orEmpty()
        val desc = node.contentDescription?.toString()?.replace(" ", "").orEmpty()
        if (text.contains("상세보기") || desc.contains("상세보기")) {
            val bounds = Rect()
            node.getBoundsInScreen(bounds)
            val expanded = Rect(
                targetRect.left - 30,
                targetRect.top - 30,
                targetRect.right + 30,
                targetRect.bottom + 30
            )
            if (Rect.intersects(expanded, bounds)) {
                return true
            }
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            if (hasDetailsNodeAtTarget(child, targetRect)) return true
        }
        return false
    }

    private fun hasBlockingPopupNode(node: AccessibilityNodeInfo): Boolean {
        val text = node.text?.toString()?.replace(" ", "").orEmpty()
        if (text.contains("확인했어요") ||
            text.contains("오더번호안내") ||
            text.contains("오더유형안내")
        ) {
            return true
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            if (hasBlockingPopupNode(child)) return true
        }
        return false
    }

    private fun findExactAcceptNode(
        node: AccessibilityNodeInfo,
        targetRect: Rect
    ): AccessibilityNodeInfo? {
        val raw = node.text?.toString()?.trim().orEmpty().ifEmpty {
            node.contentDescription?.toString()?.trim().orEmpty()
        }
        if (raw.isNotEmpty() && ButtonDetector.isAcceptButtonText(raw)) {
            val nodeRect = Rect()
            node.getBoundsInScreen(nodeRect)
            if (Rect.intersects(nodeRect, targetRect)) {
                if (node.isClickable) return node
                var parent = node.parent
                var hops = 0
                while (parent != null && hops < 4) {
                    if (parent.isClickable) return parent
                    parent = parent.parent
                    hops++
                }
            }
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findExactAcceptNode(child, targetRect)
            if (found != null) return found
        }
        return null
    }

    @Suppress("DEPRECATION")
    private fun wakeScreenBrieflyIfNeeded() {
        try {
            if (powerManager?.isInteractive == false) {
                val wakeLock = powerManager?.newWakeLock(
                    PowerManager.SCREEN_BRIGHT_WAKE_LOCK or
                        PowerManager.ACQUIRE_CAUSES_WAKEUP or
                        PowerManager.ON_AFTER_RELEASE,
                    "QuickCallManager:A11yAlertWake"
                )
                wakeLock?.acquire(3_500L)
            }
        } catch (_: Exception) {
        }
    }

    private fun triggerStandaloneAlert(
        summaryLabel: String,
        primaryPriceWon: Int?,
        isOcrSource: Boolean = false,
        emitOverlayBanner: Boolean = true
    ) {
        val uiState = QuickCallStateRepository.uiState.value
        val allowed = if (isOcrSource) uiState.ocrAlarmEnabled else uiState.alarmEnabled
        if (!allowed || !uiState.urgentAlarmEnabled) return

        wakeScreenBrieflyIfNeeded()
        SoundPlayer.enqueueUrgentAlert(
            context = applicationContext,
            summaryLabel = summaryLabel,
            priceWon = primaryPriceWon,
            ttsEnabled = uiState.ttsEnabled,
            soundEnabled = uiState.urgentSoundEnabled,
            customSoundUri = uiState.urgentSoundUri,
            channelId = CHANNEL_ID_ALERT_V2,
            soundIndex = uiState.urgentSoundIndex,
            repeatCount = uiState.urgentSoundRepeat
        )
        if (emitOverlayBanner) {
            showUrgentAlertOverlayBanner(summaryLabel, primaryPriceWon, forOcr = isOcrSource)
        }

        val priceLabel = primaryPriceWon?.let { PriceParser.formatWon(it) } ?: "단가 확인"
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val alertNotification = NotificationCompat.Builder(this, CHANNEL_ID_ALERT_V2)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("[긴급알람 · 자동터치] $summaryLabel ($priceLabel)")
            .setContentText("긴급알람 — '수락'이 사라질 때까지(최대 15회) 자동 터치를 진행합니다.")
            .setColor(getColor(R.color.qc_urgent_red))
            .setColorized(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setSilent(true)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID_ALERT, alertNotification)
    }

    private fun triggerStandaloneCheckAlert(
        reasonText: String,
        isOcrSource: Boolean = false,
        vibrateOnly: Boolean = false,
        silentBannerOnly: Boolean = false
    ) {
        val uiState = QuickCallStateRepository.uiState.value
        val allowed = if (isOcrSource) uiState.ocrAlarmEnabled else uiState.alarmEnabled
        if (!allowed || !uiState.checkAlarmEnabled) return
        if (reasonText.isBlank()) return

        if (!silentBannerOnly) {
            wakeScreenBrieflyIfNeeded()
            SoundPlayer.enqueueCheckAlert(
                context = applicationContext,
                reasonText = reasonText,
                ttsEnabled = uiState.ttsEnabled && !vibrateOnly,
                soundEnabled = uiState.checkSoundEnabled && !vibrateOnly,
                customSoundUri = uiState.checkSoundUri,
                channelId = CHANNEL_ID_CHECK_ALERT_V2,
                vibrateOnly = vibrateOnly,
                silentBannerOnly = false,
                soundIndex = uiState.confirmSoundIndex,
                repeatCount = uiState.confirmSoundRepeat
            )
        }

        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            1,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val checkNotification = NotificationCompat.Builder(this, CHANNEL_ID_CHECK_ALERT_V2)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("[확인 알람] $reasonText")
            .setContentText("확인 알람 — 화면에서 대상 조건($reasonText)이 감지되었습니다. 화면을 확인해 주세요.")
            .setColor(getColor(R.color.qc_blue_primary))
            .setColorized(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setSilent(true)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID_CHECK_ALERT, checkNotification)
    }

    private fun triggerStandaloneSmallPriceAlert(
        summaryLabel: String,
        priceWon: Int?,
        isOcrSource: Boolean = false,
        emitOverlayBanner: Boolean = true,
        vibrateOnly: Boolean = false,
        silentBannerOnly: Boolean = false
    ) {
        val uiState = QuickCallStateRepository.uiState.value
        val allowed = if (isOcrSource) uiState.ocrAlarmEnabled else uiState.alarmEnabled
        if (!allowed || !uiState.smallPriceAlarmEnabled) return

        if (!silentBannerOnly) {
            wakeScreenBrieflyIfNeeded()
            SoundPlayer.enqueueSmallPriceAlert(
                context = applicationContext,
                summaryLabel = summaryLabel,
                priceWon = priceWon,
                ttsEnabled = uiState.ttsEnabled && !vibrateOnly,
                soundEnabled = uiState.smallPriceSoundEnabled && !vibrateOnly,
                customSoundUri = uiState.smallPriceSoundUri,
                channelId = CHANNEL_ID_SMALL_PRICE_ALERT_V2,
                vibrateOnly = vibrateOnly,
                silentBannerOnly = false,
                soundIndex = uiState.smallSoundIndex,
                repeatCount = uiState.smallSoundRepeat
            )
        }
        if (emitOverlayBanner) {
            showSmallPriceAlertOverlayBanner(summaryLabel, priceWon, forOcr = isOcrSource)
        }

        val priceLabel = priceWon?.let { PriceParser.formatWon(it) } ?: "소액 단가"
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            2,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val smallPriceNotification = NotificationCompat.Builder(this, CHANNEL_ID_SMALL_PRICE_ALERT_V2)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("[소액 퀵 수락 알람] $summaryLabel ($priceLabel)")
            .setContentText("소액 퀵 — 수락 버튼 확인됨. (단가 기준 미달로 자동터치 대신 기사 직접 확인 수락 권장)")
            .setColor(Color.parseColor("#00897B"))
            .setColorized(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setSilent(true)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID_SMALL_PRICE_ALERT, smallPriceNotification)
    }

    private fun ensureAlertChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID_ALERT_V2,
            getString(R.string.notification_channel_alert),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        val checkChannel = NotificationChannel(
            CHANNEL_ID_CHECK_ALERT_V2,
            getString(R.string.notification_channel_check_alert),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        val smallPriceChannel = NotificationChannel(
            CHANNEL_ID_SMALL_PRICE_ALERT_V2,
            getString(R.string.notification_channel_small_price_alert),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        val hudChannel = NotificationChannel(
            CHANNEL_ID_AUTO_TOUCH_HUD,
            "자동터치 상단 상태바 표시",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        nm.createNotificationChannel(channel)
        nm.createNotificationChannel(checkChannel)
        nm.createNotificationChannel(smallPriceChannel)
        nm.createNotificationChannel(hudChannel)
        ScreenOffOrderBridge.ensureWakeChannel(applicationContext)
    }
}
