package com.quickcall.manager.ocr

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.RingtoneManager
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.quickcall.manager.MainActivity
import com.quickcall.manager.R
import com.quickcall.manager.accessibility.BannerSpecRenderer
import com.quickcall.manager.accessibility.QuickCallAccessibilityService
import com.quickcall.manager.alert.AlertFilterGate
import com.quickcall.manager.alert.AlertSampleLogger
import com.quickcall.manager.alert.OrderDeepLearningEngine
import com.quickcall.manager.model.AcceptButtonVerification
import com.quickcall.manager.model.AlarmCategory
import com.quickcall.manager.model.DetectionEvent
import com.quickcall.manager.model.OcrRunState
import com.quickcall.manager.model.QuickCallStateRepository
import com.quickcall.manager.model.QuickCallUiState
import com.quickcall.manager.sound.SoundPlayer
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.max

class ScreenCaptureOcrService : Service() {

    companion object {
        const val ACTION_START = "com.quickcall.manager.action.START_OCR"
        const val ACTION_PAUSE = "com.quickcall.manager.action.PAUSE_OCR"
        const val ACTION_RESUME = "com.quickcall.manager.action.RESUME_OCR"
        const val ACTION_STOP = "com.quickcall.manager.action.STOP_OCR"

        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"

        private const val CHANNEL_ID_SERVICE = "quickcall_ocr_service"
        private const val CHANNEL_ID_ALERT_V2 = QuickCallAccessibilityService.CHANNEL_ID_ALERT_V2
        private const val CHANNEL_ID_CHECK_ALERT_V2 = QuickCallAccessibilityService.CHANNEL_ID_CHECK_ALERT_V2
        private const val CHANNEL_ID_SMALL_PRICE_ALERT_V2 = QuickCallAccessibilityService.CHANNEL_ID_SMALL_PRICE_ALERT_V2
        private const val NOTIFICATION_ID_SERVICE = 1001
        private const val NOTIFICATION_ID_ALERT = 1002
        private const val NOTIFICATION_ID_CHECK_ALERT = 1003
        private const val NOTIFICATION_ID_SMALL_PRICE_ALERT = 1004

        private const val SCAN_INTERVAL_NORMAL_MS = 500L
        private const val SCAN_INTERVAL_AUTO_TOUCH_MS = 280L
    }

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var textRecognizer: TextRecognizer? = null

    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val isProcessingFrame = AtomicBoolean(false)

    private lateinit var foldDisplayMonitor: FoldDisplayMonitor
    private lateinit var powerManager: PowerManager
    private lateinit var displayManager: DisplayManager

    private var currentWidthPx = 0
    private var currentHeightPx = 0
    private var currentDensityDpi = 0

    private val displayChangeListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) {
            if (mediaProjection != null && QuickCallStateRepository.uiState.value.runState != OcrRunState.IDLE) {
                mainHandler.post { rebuildVirtualDisplayIfGeometryChanged() }
            }
        }
    }

    private val screenWakeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (mediaProjection != null && QuickCallStateRepository.uiState.value.runState == OcrRunState.RUNNING) {
                captureHandler?.post {
                    if (powerManager.isInteractive && isProcessingFrame.compareAndSet(false, true)) {
                        processLatestFrame()
                    }
                }
            }
        }
    }

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            QuickCallStateRepository.addLog("화면 캡처 권한이 시스템에 의해 종료되었습니다.", isError = true)
            stopSelfCleanly()
        }
    }

    private val scanRunnable = object : Runnable {
        override fun run() {
            val uiState = QuickCallStateRepository.uiState.value
            val state = uiState.runState
            if (state == OcrRunState.RUNNING) {
                if (powerManager.isInteractive && isProcessingFrame.compareAndSet(false, true)) {
                    processLatestFrame()
                }
            }
            if (state != OcrRunState.IDLE) {
                val interval = if (uiState.autoTouchEnabled) {
                    SCAN_INTERVAL_AUTO_TOUCH_MS
                } else {
                    SCAN_INTERVAL_NORMAL_MS
                }
                captureHandler?.postDelayed(this, interval)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()
        powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        displayManager = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        foldDisplayMonitor = FoldDisplayMonitor(this) { geometry ->
            QuickCallStateRepository.updateDisplayGeometry(geometry)
        }
        textRecognizer = TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
        SoundPlayer.initTts(this)
        displayManager.registerDisplayListener(displayChangeListener, mainHandler)
        val wakeFilter = IntentFilter(Intent.ACTION_SCREEN_ON).apply {
            addAction(Intent.ACTION_USER_PRESENT)
        }
        ContextCompat.registerReceiver(this, screenWakeReceiver, wakeFilter, ContextCompat.RECEIVER_EXPORTED)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val resultData = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }

                if (resultCode != Activity.RESULT_OK || resultData == null) {
                    QuickCallStateRepository.addLog("화면 캡처 권한이 허용되지 않아 OCR을 시작할 수 없습니다.", isError = true)
                    stopSelf()
                    return START_NOT_STICKY
                }

                startForegroundCompat()
                startProjection(resultCode, resultData)
            }

            ACTION_PAUSE -> {
                QuickCallStateRepository.setRunState(OcrRunState.PAUSED, "OCR 일시정지됨")
                QuickCallAccessibilityService.getInstance()?.hideOverlay()
                updateServiceNotification("일시정지됨 (화면 분석 중지)")
            }

            ACTION_RESUME -> {
                if (mediaProjection != null) {
                    QuickCallStateRepository.setRunState(OcrRunState.RUNNING, "OCR 재개됨")
                    updateServiceNotification("실시간 퀵 유형·크기·단가 감지 중")
                }
            }

            ACTION_STOP -> {
                stopSelfCleanly()
            }
        }
        return START_NOT_STICKY
    }

    private fun startForegroundCompat() {
        val notification = buildServiceNotification("실시간 퀵 유형·크기·단가 감지 준비 중")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID_SERVICE,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIFICATION_ID_SERVICE, notification)
        }
    }

    private fun startProjection(resultCode: Int, data: Intent) {
        val projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = projectionManager.getMediaProjection(resultCode, data)
        if (projection == null) {
            QuickCallStateRepository.addLog("MediaProjection 생성에 실패했습니다.", isError = true)
            stopSelfCleanly()
            return
        }

        mediaProjection = projection
        captureThread = HandlerThread("QuickCallOcrThread").apply { start() }
        captureHandler = Handler(captureThread!!.looper)

        projection.registerCallback(projectionCallback, captureHandler)
        createOrResizeVirtualDisplay()

        KeywordMatcher.resetDeduplication()
        QuickCallAccessibilityService.getInstance()?.clearAutoTouchSession()

        val uiState = QuickCallStateRepository.uiState.value
        val typeNames = uiState.enabledQuickTypes.joinToString("·") { it.shortLabel }.ifBlank { "없음" }
        val cargoNames = uiState.enabledCargoKeywords.joinToString("·").ifBlank { "없음" }
        val priceNote = if (uiState.priceFilterEnabled) {
            "${PriceParser.formatWon(uiState.minPriceWon)} 이상"
        } else {
            "금액 제한 없음"
        }
        QuickCallStateRepository.setRunState(
            OcrRunState.RUNNING,
            "실시간 OCR 시작됨 (유형: $typeNames / 크기: $cargoNames / 단가: $priceNote)"
        )
        updateServiceNotification("실시간 퀵 유형·크기·단가 감지 중")
        captureHandler?.postDelayed(scanRunnable, SCAN_INTERVAL_NORMAL_MS)
    }

    private fun rebuildVirtualDisplayIfGeometryChanged() {
        val geometry = foldDisplayMonitor.readCurrentDisplayGeometry(null)
        QuickCallStateRepository.updateDisplayGeometry(geometry)
        if (geometry.widthPx != currentWidthPx ||
            geometry.heightPx != currentHeightPx ||
            geometry.densityDpi != currentDensityDpi
        ) {
            AlertFilterGate.onTransitionEvent(System.currentTimeMillis())
            createOrResizeVirtualDisplay()
        }
    }

    private fun createOrResizeVirtualDisplay() {
        val geometry = foldDisplayMonitor.readCurrentDisplayGeometry(null)
        QuickCallStateRepository.updateDisplayGeometry(geometry)

        currentWidthPx = geometry.widthPx.coerceAtLeast(1)
        currentHeightPx = geometry.heightPx.coerceAtLeast(1)
        currentDensityDpi = geometry.densityDpi.coerceAtLeast(160)

        virtualDisplay?.release()
        imageReader?.close()

        val reader = ImageReader.newInstance(
            currentWidthPx,
            currentHeightPx,
            PixelFormat.RGBA_8888,
            2
        )
        imageReader = reader

        virtualDisplay = mediaProjection?.createVirtualDisplay(
            "QuickCallCapture",
            currentWidthPx,
            currentHeightPx,
            currentDensityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            captureHandler
        )
    }

    private fun processLatestFrame() {
        val reader = imageReader
        if (reader == null) {
            isProcessingFrame.set(false)
            return
        }

        val image = try {
            reader.acquireLatestImage()
        } catch (e: Exception) {
            QuickCallStateRepository.addLog("화면 프레임 획득 오류: ${e.message}", isError = true)
            isProcessingFrame.set(false)
            return
        }

        if (image == null) {
            isProcessingFrame.set(false)
            return
        }

        var bitmap: Bitmap? = null
        try {
            val plane = image.planes[0]
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * currentWidthPx

            val paddedBitmap = Bitmap.createBitmap(
                currentWidthPx + rowPadding / pixelStride,
                currentHeightPx,
                Bitmap.Config.ARGB_8888
            )
            paddedBitmap.copyPixelsFromBuffer(buffer)
            bitmap = Bitmap.createBitmap(paddedBitmap, 0, 0, currentWidthPx, currentHeightPx)
            if (paddedBitmap != bitmap) {
                paddedBitmap.recycle()
            }
        } catch (e: Exception) {
            QuickCallStateRepository.addLog("비트맵 변환 오류: ${e.message}", isError = true)
            bitmap?.recycle()
            isProcessingFrame.set(false)
            return
        } finally {
            image.close()
        }

        val capturedBitmap = bitmap ?: run {
            isProcessingFrame.set(false)
            return
        }

        val inputImage = InputImage.fromBitmap(capturedBitmap, 0)
        val widthSnapshot = currentWidthPx
        val heightSnapshot = currentHeightPx
        val dpiSnapshot = currentDensityDpi
        val frameCapturedAtEpochMs = System.currentTimeMillis()

        textRecognizer?.process(inputImage)
            ?.addOnSuccessListener { visionText ->
                handleVisionTextResult(
                    visionText = visionText,
                    widthSnapshot = widthSnapshot,
                    heightSnapshot = heightSnapshot,
                    dpiSnapshot = dpiSnapshot,
                    frameCapturedAtEpochMs = frameCapturedAtEpochMs,
                    capturedBitmap = capturedBitmap
                )
            }
            ?.addOnFailureListener { e ->
                QuickCallStateRepository.addLog("OCR 분석 실패: ${e.message}", isError = true)
            }
            ?.addOnCompleteListener {
                capturedBitmap.recycle()
                isProcessingFrame.set(false)
            } ?: run {
            capturedBitmap.recycle()
            isProcessingFrame.set(false)
        }
    }

    private fun handleVisionTextResult(
        visionText: Text,
        widthSnapshot: Int,
        heightSnapshot: Int,
        dpiSnapshot: Int,
        frameCapturedAtEpochMs: Long,
        capturedBitmap: Bitmap? = null
    ) {
        val now = System.currentTimeMillis()
        val uiSnapshot = QuickCallStateRepository.uiState.value

        val accessibility = QuickCallAccessibilityService.getInstance()
        if (accessibility?.isSelfAppBlockingCapture() == true) {
            return
        }

        val evaluated = AutoAcceptEvaluator.evaluateVisionText(
            visionText = visionText,
            widthSnapshot = widthSnapshot,
            heightSnapshot = heightSnapshot,
            dpiSnapshot = dpiSnapshot,
            minPriceWon = uiSnapshot.minPriceWon,
            priceFilterEnabled = uiSnapshot.priceFilterEnabled,
            enabledQuickTypes = uiSnapshot.enabledQuickTypes,
            enabledCargoKeywords = uiSnapshot.enabledCargoKeywords,
            excludedCardKeys = accessibility?.getExhaustedCardKeys().orEmpty(),
            now = now,
            excludedKeywords = uiSnapshot.excludedKeywords,
            blacklistEnabled = uiSnapshot.blacklistEnabled,
            blacklistExceptionPriceWon = uiSnapshot.blacklistExceptionPriceWon,
            smallPriceAlarmEnabled = uiSnapshot.smallPriceAlarmEnabled,
            smallPriceThresholdWon = uiSnapshot.smallPriceThresholdWon,
            excludeOverlayRects = accessibility?.getActiveOverlayExcludeRectsOnScreen().orEmpty()
        )

        val quickTypeInfo = evaluated.quickTypeInfo
        val priceEval = evaluated.priceEval
        val match = evaluated.match
        val chosenButton = evaluated.buttonStatus

        val latestUi = QuickCallStateRepository.uiState.value
        val blockedByPopupOrAssignment = evaluated.hasAssignmentTransition || chosenButton.popupBlocked

        if (latestUi.autoTouchEnabled) {
            if (accessibility != null) {
                // 긴급알림 중에도 자동터치 판단·제스처 실행이 무조건 최우선
                accessibility.handleEvaluatedFrameFromMediaProjection(evaluated, frameCapturedAtEpochMs)
                var alertFired = false
                if (!blockedByPopupOrAssignment && latestUi.ocrAlarmEnabled) {
                    alertFired = dispatchOrderedOcrAlerts(
                        evaluated = evaluated,
                        latestUi = latestUi,
                        now = now,
                        accessibility = accessibility,
                        isAutoTouch = true,
                        capturedBitmap = capturedBitmap
                    )
                }
                if (evaluated.hasQualifyingAcceptCard || blockedByPopupOrAssignment || alertFired) {
                    return
                }
            } else if (evaluated.hasQualifyingAcceptCard) {
                QuickCallStateRepository.addLog("수락 버튼이 확인되었으나 접근성 서비스가 꺼져 있어 자동 터치를 할 수 없습니다.", isError = true)
            }
        }

        // 자동 터치 꺼짐 상태이거나 단순 조건 감시 시 (배정 완료/'내 오더'·팝업 화면 제외) 알림 및 사용자 확인 클릭 흐름 유지
        if (blockedByPopupOrAssignment) {
            accessibility?.hideOverlay()
        } else {
            val alertFired = if (latestUi.ocrAlarmEnabled) {
                dispatchOrderedOcrAlerts(
                    evaluated = evaluated,
                    latestUi = latestUi,
                    now = now,
                    accessibility = accessibility,
                    isAutoTouch = latestUi.autoTouchEnabled,
                    capturedBitmap = capturedBitmap
                )
            } else {
                false
            }

            if (match.conditionMatched || match.shouldTriggerNewAlert) {
                val event = DetectionEvent(
                    tokenId = now,
                    quickTypeLabel = quickTypeInfo.displayLabel,
                    detectedQuickTypes = quickTypeInfo.detectedTypes,
                    matchedCargoKeywords = match.matchedCargoKeywords,
                    matchedKeywords = match.matchedKeywords,
                    detectedPricesWon = priceEval.detectedPricesWon,
                    primaryPriceWon = priceEval.primaryPriceWon,
                    priceSourceLabel = priceEval.primarySourceLabel,
                    priceConditionMet = priceEval.meetsCondition,
                    conditionMatched = match.conditionMatched,
                    priceSummaryKorean = priceEval.summaryKorean,
                    detectedAtEpochMs = now,
                    screenFingerprint = match.screenFingerprint,
                    acceptButton = chosenButton,
                    clickConsumed = false
                )

                val existing = QuickCallStateRepository.uiState.value.lastDetection
                val existingConsumed = existing?.clickConsumed == true
                if (!alertFired && !existingConsumed) {
                    QuickCallStateRepository.updateDetection(event, logMessage = null)
                }
                if (match.conditionMatched && priceEval.meetsCondition) {
                    accessibility?.showOverlayForDetection(event)
                } else {
                    accessibility?.hideOverlay()
                }
            }
        }
    }

    private fun dispatchOrderedOcrAlerts(
        evaluated: AutoAcceptEvaluator.CardEvaluationBundle,
        latestUi: QuickCallUiState,
        now: Long,
        accessibility: QuickCallAccessibilityService?,
        isAutoTouch: Boolean,
        capturedBitmap: Bitmap? = null
    ): Boolean {
        if (!latestUi.ocrAlarmEnabled) return false

        val urgentAllowed = latestUi.urgentAlarmEnabled &&
            (accessibility?.isAlarmTargetAppAllowedNow(AlarmCategory.URGENT, latestUi) ?: true)
        val checkAllowed = latestUi.checkAlarmEnabled &&
            (accessibility?.isAlarmTargetAppAllowedNow(AlarmCategory.CHECK, latestUi) ?: true)
        val smallAllowed = latestUi.smallPriceAlarmEnabled &&
            (accessibility?.isAlarmTargetAppAllowedNow(AlarmCategory.SMALL_PRICE, latestUi) ?: true)

        val rawOrders = if (evaluated.evaluatedOrders.isNotEmpty()) {
            evaluated.evaluatedOrders
        } else {
            listOf(
                AutoAcceptEvaluator.OrderAlertItem(
                    quickTypeInfo = evaluated.quickTypeInfo,
                    priceEval = evaluated.priceEval,
                    match = evaluated.match,
                    buttonStatus = evaluated.buttonStatus,
                    cardKey = evaluated.activeCardKey
                )
            )
        }
        val orders = AlertFilterGate.sortByPriceDescending(rawOrders) { it.priceEval.primaryPriceWon }
        val isSingleOrder = orders.size <= 1

        val activeFingerprints = orders.map { order ->
            AlertFilterGate.buildFingerprint(
                AlertFilterGate.OrderCandidate(
                    appPackage = "media_projection",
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

        var firedAny = false
        var urgentAudioTriggeredThisFrame = false
        var urgentBannerIndexInFrame = 0
        for (order in orders) {
            val isUrgentCand = urgentAllowed &&
                (order.match.isUrgentCandidate || order.match.shouldTriggerNewAlert)
            val isSmallCand = smallAllowed && !isUrgentCand &&
                (order.match.isSmallPriceCandidate || order.match.shouldTriggerSmallPriceAlert)
            val checkReason = order.match.checkAlertReason.ifBlank { order.match.visibleCheckKeywords.joinToString(" · ") }
            val isCheckCand = checkAllowed &&
                (order.match.isCheckCandidate || order.match.shouldTriggerCheckAlert) &&
                checkReason.isNotBlank()

            val cargoJoined = order.match.matchedCargoKeywords.joinToString("·")
            val routeBody = order.rawText.ifBlank { order.cardKey }

            if (isUrgentCand) {
                OrderDeepLearningEngine.ensureLoaded(applicationContext)
                val visualHint = if (capturedBitmap != null && !capturedBitmap.isRecycled) {
                    OrderDeepLearningEngine.extractVisualFeatures(capturedBitmap)
                } else {
                    OrderDeepLearningEngine.VisualFeatureSummary(capturedBitmapAvailable = false)
                }
                val dlInput = OrderDeepLearningEngine.OrderFeatureInput(
                    appPackage = "media_projection",
                    quickTypeLabel = order.quickTypeInfo.displayLabel,
                    cargoLabel = cargoJoined,
                    priceWon = order.priceEval.primaryPriceWon,
                    priceSourceLabel = order.priceEval.primarySourceLabel,
                    hasLiteralQuickBadge = order.quickTypeInfo.hasQuickBadge,
                    buttonVerified = order.buttonStatus.isVerified,
                    isSingleOrderScreen = isSingleOrder,
                    hasCrossContamination = order.hasCrossContamination,
                    consecutiveFrames = 2,
                    isOcrSource = true,
                    visual = visualHint
                )
                val dlPred = if (latestUi.urgentAutoCaptureLearningEnabled) {
                    OrderDeepLearningEngine.predictAndCalibrate(86, dlInput)
                } else null

                val decision = AlertFilterGate.evaluateCandidate(
                    candidate = AlertFilterGate.OrderCandidate(
                        appPackage = "media_projection",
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
                    isAutoTouchActive = isAutoTouch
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
                        source = "MEDIA_PROJECTION_OCR"
                    )
                )
                if (decision.reasonCode == AlertFilterGate.GateReasonCode.URGENT_FLOOD_GUARD) {
                    QuickCallStateRepository.recordUrgentFloodBlocked(AlertFilterGate.getUrgentFloodBlockedCount())
                } else if (decision.showBanner) {
                    val event = DetectionEvent(
                        tokenId = now,
                        quickTypeLabel = order.quickTypeInfo.displayLabel,
                        detectedQuickTypes = order.quickTypeInfo.detectedTypes,
                        matchedCargoKeywords = order.match.matchedCargoKeywords,
                        matchedKeywords = order.match.matchedKeywords,
                        detectedPricesWon = order.priceEval.detectedPricesWon,
                        primaryPriceWon = order.priceEval.primaryPriceWon,
                        priceSourceLabel = order.priceEval.primarySourceLabel,
                        priceConditionMet = order.priceEval.meetsCondition,
                        conditionMatched = order.match.conditionMatched,
                        priceSummaryKorean = order.priceEval.summaryKorean,
                        detectedAtEpochMs = now,
                        screenFingerprint = order.match.screenFingerprint,
                        acceptButton = order.buttonStatus,
                        clickConsumed = false
                    )
                    val btnSummary = if (order.buttonStatus.isVerified) {
                        "수락 버튼 확인됨"
                    } else {
                        order.buttonStatus.confidenceReason
                    }
                    QuickCallStateRepository.updateDetection(
                        event,
                        "[OCR 긴급알람(${decision.confidenceScore}%)] [${order.match.summaryLabel}] · ${order.priceEval.summaryKorean} · $btnSummary"
                    )
                    accessibility?.showSpecBanner(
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
                        triggerImmediateAlert(
                            summaryLabel = order.match.summaryLabel,
                            primaryPriceWon = order.priceEval.primaryPriceWon,
                            acceptVerified = order.buttonStatus.isVerified,
                            isAutoTouch = isAutoTouch
                        )
                        if (latestUi.urgentAutoCaptureLearningEnabled) {
                            val copyBmp = if (capturedBitmap != null && !capturedBitmap.isRecycled) {
                                try { capturedBitmap.copy(Bitmap.Config.ARGB_8888, false) } catch (_: Exception) { null }
                            } else null
                            captureHandler?.post {
                                try {
                                    val stats = OrderDeepLearningEngine.recordAndLearnUrgentCapture(
                                        context = applicationContext,
                                        fingerprint = decision.fingerprint,
                                        input = dlInput,
                                        capturedBitmap = copyBmp,
                                        isTruePositiveLabel = true,
                                        category = "URGENT",
                                        saveToGallery = latestUi.urgentAutoCaptureGalleryEnabled,
                                        outcomeReason = "OCR 긴급 조건 충족 · ${order.match.summaryLabel}"
                                    )
                                    val galNote = if (stats.lastGalleryPath != null && latestUi.urgentAutoCaptureGalleryEnabled) " · 갤러리 저장됨" else ""
                                    QuickCallStateRepository.updateDeepLearningStats(
                                        capturedCount = stats.capturedCount,
                                        trainedSteps = stats.trainedSteps,
                                        accuracyPct = stats.estimatedAccuracyPct,
                                        lastBoostPoints = stats.lastBoostPoints,
                                        lastCapturePath = stats.lastCapturePath,
                                        logMessage = "[DL 자동캡처] OCR 긴급 오더 1장 저장·학습 완료$galNote (누적 ${stats.totalLifetimeCaptured}장 · 정확도 ${stats.estimatedAccuracyPct}%)",
                                        totalLifetimeCaptured = stats.totalLifetimeCaptured,
                                        gallerySavedCount = stats.gallerySavedCount,
                                        negativeCount = stats.negativeCount,
                                        lastGalleryPath = stats.lastGalleryPath
                                    )
                                } finally {
                                    try { copyBmp?.recycle() } catch (_: Exception) {}
                                }
                            }
                        }
                    }
                    firedAny = true
                }
            } else if (isSmallCand) {
                val decision = AlertFilterGate.evaluateCandidate(
                    candidate = AlertFilterGate.OrderCandidate(
                        appPackage = "media_projection",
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
                AlertSampleLogger.record(
                    applicationContext,
                    AlertSampleLogger.SampleEntry(
                        timestampMs = now,
                        category = AlarmCategory.SMALL_PRICE.name,
                        fingerprint = decision.fingerprint,
                        priceWon = order.priceEval.primaryPriceWon,
                        confidenceScore = decision.confidenceScore,
                        confidenceGrade = decision.confidenceGrade.name,
                        outputMode = decision.outputMode.name,
                        reasonCode = decision.reasonCode.name,
                        source = "MEDIA_PROJECTION_OCR"
                    )
                )
                when (decision.reasonCode) {
                    AlertFilterGate.GateReasonCode.SMALL_PRICE_FLOOD_GUARD -> {
                        QuickCallStateRepository.recordSmallPriceFloodBlocked(AlertFilterGate.getSmallPriceFloodBlockedCount())
                    }
                    AlertFilterGate.GateReasonCode.UNVERIFIED_FLOOD_GUARD -> {
                        QuickCallStateRepository.recordUnverifiedFloodBlocked(AlertFilterGate.getUnverifiedFloodBlockedCount())
                    }
                    else -> if (decision.showBanner) {
                        QuickCallStateRepository.addLog(
                            "[OCR 소액 알람(${decision.confidenceScore}% · ${decision.reasonCode})] ${order.match.summaryLabel} (${order.priceEval.summaryKorean})"
                        )
                        accessibility?.showSpecBanner(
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
                        triggerSmallPriceAlert(
                            summaryLabel = order.match.summaryLabel,
                            primaryPriceWon = order.priceEval.primaryPriceWon,
                            vibrateOnly = !decision.allowSound && decision.allowVibrate,
                            silentBannerOnly = !decision.allowSound && !decision.allowVibrate
                        )
                        firedAny = true
                    }
                }
            }

            if (isCheckCand) {
                val decision = AlertFilterGate.evaluateCandidate(
                    candidate = AlertFilterGate.OrderCandidate(
                        appPackage = "media_projection",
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
                AlertSampleLogger.record(
                    applicationContext,
                    AlertSampleLogger.SampleEntry(
                        timestampMs = now,
                        category = AlarmCategory.CHECK.name,
                        fingerprint = decision.fingerprint,
                        priceWon = order.priceEval.primaryPriceWon,
                        confidenceScore = decision.confidenceScore,
                        confidenceGrade = decision.confidenceGrade.name,
                        outputMode = decision.outputMode.name,
                        reasonCode = decision.reasonCode.name,
                        source = "MEDIA_PROJECTION_OCR"
                    )
                )
                when (decision.reasonCode) {
                    AlertFilterGate.GateReasonCode.CHECK_FLOOD_GUARD -> {
                        QuickCallStateRepository.recordCheckFloodBlocked(AlertFilterGate.getCheckFloodBlockedCount())
                    }
                    AlertFilterGate.GateReasonCode.UNVERIFIED_FLOOD_GUARD -> {
                        QuickCallStateRepository.recordUnverifiedFloodBlocked(AlertFilterGate.getUnverifiedFloodBlockedCount())
                    }
                    else -> if (decision.showBanner) {
                        QuickCallStateRepository.addLog("[OCR 확인 알람(${decision.confidenceScore}% · ${decision.reasonCode})] $checkReason")
                        accessibility?.showSpecBanner(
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
                        triggerCheckAlert(
                            reasonText = checkReason,
                            vibrateOnly = !decision.allowSound && decision.allowVibrate,
                            silentBannerOnly = !decision.allowSound && !decision.allowVibrate
                        )
                        firedAny = true
                    }
                }
            }
        }
        return firedAny
    }

    private fun triggerImmediateAlert(
        summaryLabel: String,
        primaryPriceWon: Int?,
        acceptVerified: Boolean,
        isAutoTouch: Boolean
    ) {
        val uiState = QuickCallStateRepository.uiState.value
        if (!uiState.ocrAlarmEnabled || !uiState.urgentAlarmEnabled) return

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

        val priceLabel = primaryPriceWon?.let { PriceParser.formatWon(it) } ?: "단가 미인식"
        val titleText = if (isAutoTouch && acceptVerified) {
            "[긴급알람 · 자동터치] $summaryLabel ($priceLabel)"
        } else {
            "[긴급알람] $summaryLabel ($priceLabel)"
        }
        val bodyText = when {
            isAutoTouch && acceptVerified ->
                "긴급알람 — [$summaryLabel · $priceLabel] '수락'이 사라질 때까지(최대 15회) 자동 터치를 진행합니다."
            acceptVerified ->
                "긴급알람 — [$summaryLabel · $priceLabel] 수락 버튼 확인됨 — 앱에서 확인 후 클릭하세요."
            else ->
                "긴급알람 — [$summaryLabel · $priceLabel] 조건 충족 (수락 버튼 미확인 상태)"
        }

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
            .setContentTitle(titleText)
            .setContentText(bodyText)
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

    private fun triggerCheckAlert(
        reasonText: String,
        vibrateOnly: Boolean = false,
        silentBannerOnly: Boolean = false
    ) {
        val uiState = QuickCallStateRepository.uiState.value
        if (!uiState.ocrAlarmEnabled || !uiState.checkAlarmEnabled) return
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

    private fun triggerSmallPriceAlert(
        summaryLabel: String,
        primaryPriceWon: Int?,
        vibrateOnly: Boolean = false,
        silentBannerOnly: Boolean = false
    ) {
        val uiState = QuickCallStateRepository.uiState.value
        if (!uiState.ocrAlarmEnabled || !uiState.smallPriceAlarmEnabled) return

        if (!silentBannerOnly) {
            wakeScreenBrieflyIfNeeded()
            SoundPlayer.enqueueSmallPriceAlert(
                context = applicationContext,
                summaryLabel = summaryLabel,
                priceWon = primaryPriceWon,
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

        val priceLabel = primaryPriceWon?.let { PriceParser.formatWon(it) } ?: "소액 단가"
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
            .setColor(android.graphics.Color.parseColor("#00897B"))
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

    @Suppress("DEPRECATION")
    private fun wakeScreenBrieflyIfNeeded() {
        try {
            if (!powerManager.isInteractive) {
                val wakeLock = powerManager.newWakeLock(
                    PowerManager.SCREEN_BRIGHT_WAKE_LOCK or
                        PowerManager.ACQUIRE_CAUSES_WAKEUP or
                        PowerManager.ON_AFTER_RELEASE,
                    "QuickCallManager:OcrAlertWake"
                )
                wakeLock.acquire(3_500L)
            }
        } catch (_: Exception) {
        }
    }

    private fun stopSelfCleanly() {
        QuickCallStateRepository.setRunState(OcrRunState.IDLE, "OCR 중지됨")
        QuickCallStateRepository.updateDetection(null)
        KeywordMatcher.resetDeduplication()
        QuickCallAccessibilityService.getInstance()?.clearAutoTouchSession()
        QuickCallAccessibilityService.getInstance()?.hideOverlay()

        captureHandler?.removeCallbacksAndMessages(null)
        virtualDisplay?.release()
        virtualDisplay = null
        imageReader?.close()
        imageReader = null

        try {
            mediaProjection?.unregisterCallback(projectionCallback)
            mediaProjection?.stop()
        } catch (_: Exception) {
        }
        mediaProjection = null

        captureThread?.quitSafely()
        captureThread = null
        captureHandler = null

        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        try {
            unregisterReceiver(screenWakeReceiver)
        } catch (_: Exception) {
        }
        try {
            displayManager.unregisterDisplayListener(displayChangeListener)
        } catch (_: Exception) {
        }
        textRecognizer?.close()
        textRecognizer = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannels() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val serviceChannel = NotificationChannel(
            CHANNEL_ID_SERVICE,
            getString(R.string.notification_channel_service),
            NotificationManager.IMPORTANCE_LOW
        )
        val alertChannel = NotificationChannel(
            CHANNEL_ID_ALERT_V2,
            getString(R.string.notification_channel_alert),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        val checkAlertChannel = NotificationChannel(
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
        nm.createNotificationChannel(serviceChannel)
        nm.createNotificationChannel(alertChannel)
        nm.createNotificationChannel(checkAlertChannel)
        nm.createNotificationChannel(smallPriceChannel)
    }

    private fun buildServiceNotification(statusText: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID_SERVICE)
            .setSmallIcon(android.R.drawable.ic_menu_search)
            .setContentTitle("퀵콜 매니저 실행 중")
            .setContentText(statusText)
            .setOngoing(true)
            .setContentIntent(pendingIntent)
            .build()
    }

    private fun updateServiceNotification(statusText: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID_SERVICE, buildServiceNotification(statusText))
    }
}
