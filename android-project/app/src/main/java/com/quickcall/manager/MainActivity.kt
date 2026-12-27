package com.quickcall.manager

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.RingtoneManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.quickcall.manager.accessibility.BannerSpecRenderer
import com.quickcall.manager.accessibility.OpticalLensIconView
import com.quickcall.manager.accessibility.QuickCallAccessibilityService
import com.quickcall.manager.alert.AlertSampleLogger
import com.quickcall.manager.alert.OrderDeepLearningEngine
import com.quickcall.manager.alert.ScreenOffOrderBridge
import com.quickcall.manager.databinding.ActivityMainBinding
import com.quickcall.manager.model.AlarmCategory
import com.quickcall.manager.model.AutoTouchBannerMode
import com.quickcall.manager.model.AutoTouchSpeedMode
import com.quickcall.manager.model.OcrRunState
import com.quickcall.manager.model.QuickCallStateRepository
import com.quickcall.manager.model.QuickCallUiState
import com.quickcall.manager.model.UrgentAlertStyle
import com.quickcall.manager.ocr.FoldDisplayMonitor
import com.quickcall.manager.ocr.KeywordMatcher
import com.quickcall.manager.ocr.PriceParser
import com.quickcall.manager.ocr.QuickType
import com.quickcall.manager.ocr.ScreenCaptureOcrService
import com.quickcall.manager.sound.AlertSoundCatalog
import com.quickcall.manager.sound.SoundPlayer
import com.quickcall.manager.updater.ApkUpdater
import com.quickcall.manager.updater.RemoteApkInfo
import com.quickcall.manager.updater.UpdateCheckResult
import com.quickcall.manager.updater.UpdateDownloadResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private enum class TargetAppScope {
        AUTO_TOUCH,
        URGENT,
        CHECK,
        SMALL_PRICE
    }

    private lateinit var binding: ActivityMainBinding
    private lateinit var foldDisplayMonitor: FoldDisplayMonitor
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.KOREA)
    private var restoringPrefs = false
    private var pendingSoundAlarmCategory: AlarmCategory? = null
    private var pendingRemoteApk: RemoteApkInfo? = null
    private var pendingInstallApkFile: File? = null
    private var isCheckingUpdate = false
    private var isDownloadingUpdate = false
    private var activeBannerSubTab = "banner"
    private var activeSoundTarget = AlarmCategory.URGENT
    private var activeSoundCat = 0
    private var lastBannerRepeatSig: String? = null
    private var lastSpeedGridSig: String? = null
    private var lastModuleGridSig: String? = null
    private var lastPatternGridSig: String? = null
    private var lastFrameModeGridSig: String? = null
    private var lastFrameColorGridSig: String? = null
    private var lastLensStyleGridSig: String? = null
    private var lastLensStrobeGridSig: String? = null
    private var lastLensColorGridSig: String? = null
    private var lastCellFillGridSig: String? = null
    private var lastDotMatrixGridSig: String? = null
    private var lastSoundGridSig: String? = null
    private var lastUrgentDurationGridSig: String? = null

    private val urgentDurationOptions = listOf(5, 8, 10, 15, 20, 30, 45, 60, 90, 120, 180, 300)
    private val categoryCooldownOptions = listOf(0, 5, 8, 10, 15, 20, 30, 45, 60, 90, 120, 180, 300)

    private val prefs by lazy {
        getSharedPreferences("quickcall_prefs", Context.MODE_PRIVATE)
    }

    private val installPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        val apkFile = pendingInstallApkFile ?: return@registerForActivityResult
        if (ApkUpdater.canInstallPackages(this)) {
            if (!ApkUpdater.launchApkInstaller(this, apkFile)) {
                binding.tvUpdaterStatus.text = "설치 화면을 열지 못했습니다. 다시 [다운로드·설치]를 눌러 주세요."
            }
        } else {
            binding.tvUpdaterStatus.text = "알 수 없는 앱 설치 권한이 허용되지 않았습니다. 설정에서 허용 후 다시 눌러 주세요."
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) {
            QuickCallStateRepository.addLog("알림 권한이 거부되어 상단 감지 알림이 표시되지 않을 수 있습니다.", isError = true)
        }
        requestMediaProjectionPermission()
    }

    private val mediaProjectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK && result.data != null) {
            val serviceIntent = Intent(this, ScreenCaptureOcrService::class.java).apply {
                action = ScreenCaptureOcrService.ACTION_START
                putExtra(ScreenCaptureOcrService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(ScreenCaptureOcrService.EXTRA_RESULT_DATA, result.data)
            }
            ContextCompat.startForegroundService(this, serviceIntent)
        } else {
            QuickCallStateRepository.addLog("화면 캡처 권한이 취소되었습니다.", isError = true)
        }
    }

    private val ringtonePickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val category = pendingSoundAlarmCategory ?: return@registerForActivityResult
        pendingSoundAlarmCategory = null
        if (result.resultCode != RESULT_OK) return@registerForActivityResult

        val pickedUri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            result.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            result.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
        }

        if (pickedUri == null) {
            QuickCallStateRepository.setAlarmCategorySoundRule(
                category = category,
                soundUri = SoundPlayer.SILENT_URI_SENTINEL,
                soundTitle = "무음"
            )
        } else {
            val title = try {
                RingtoneManager.getRingtone(this, pickedUri)?.getTitle(this).orEmpty()
            } catch (_: Exception) {
                ""
            }.ifBlank { "사용자 지정 알림음" }
            QuickCallStateRepository.setAlarmCategorySoundRule(
                category = category,
                soundUri = pickedUri.toString(),
                soundTitle = title
            )
        }
        saveFilterPreferences()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ensureNotificationChannelsRegistered()
        foldDisplayMonitor = FoldDisplayMonitor(this) { geometry ->
            QuickCallStateRepository.updateDisplayGeometry(geometry)
        }
        foldDisplayMonitor.startInActivity(this, lifecycleScope)
        SoundPlayer.initTts(this)
        OrderDeepLearningEngine.ensureLoaded(applicationContext)
        val dlInit = OrderDeepLearningEngine.getStats()
        QuickCallStateRepository.updateDeepLearningStats(
            capturedCount = dlInit.capturedCount,
            trainedSteps = dlInit.trainedSteps,
            accuracyPct = dlInit.estimatedAccuracyPct,
            lastBoostPoints = dlInit.lastBoostPoints,
            lastCapturePath = dlInit.lastCapturePath,
            totalLifetimeCaptured = dlInit.totalLifetimeCaptured,
            gallerySavedCount = dlInit.gallerySavedCount,
            negativeCount = dlInit.negativeCount,
            lastGalleryPath = dlInit.lastGalleryPath
        )

        restoreFilterPreferences()
        initApkUpdaterUi()
        setupControllerTabs()
        setupClickListeners()
        observeUiState()
    }

    private fun setupControllerTabs() {
        binding.btnTabOcrFilter.setOnClickListener { selectControllerPage("ocr") }
        binding.btnTabAlarms.setOnClickListener { selectControllerPage("alarms") }
        binding.btnTabBannerLed.setOnClickListener { selectControllerPage("banner") }
        binding.btnTabAutoTouch.setOnClickListener { selectControllerPage("autotouch") }
        binding.btnTabSystemLogs.setOnClickListener { selectControllerPage("system") }

        binding.btnAlarmSubAll.setOnClickListener { selectAlarmSubTab("all") }
        binding.btnAlarmSubUrgent.setOnClickListener { selectAlarmSubTab("urgent") }
        binding.btnAlarmSubCheck.setOnClickListener { selectAlarmSubTab("check") }
        binding.btnAlarmSubSmall.setOnClickListener { selectAlarmSubTab("small") }

        binding.btnSubBanner.setOnClickListener { selectBannerSubTab("banner") }
        binding.btnSubLedFrame.setOnClickListener { selectBannerSubTab("led") }
        binding.btnSubLensLight.setOnClickListener { selectBannerSubTab("lens") }
        binding.btnSubSound40.setOnClickListener { selectBannerSubTab("sound") }

        selectControllerPage("ocr")
        selectAlarmSubTab("all")
        selectBannerSubTab("banner")
    }

    private fun selectControllerPage(page: String) {
        binding.pageOcrFilter.visibility = if (page == "ocr") View.VISIBLE else View.GONE
        binding.pageAlarms.visibility = if (page == "alarms") View.VISIBLE else View.GONE
        binding.pageBannerLed.visibility = if (page == "banner") View.VISIBLE else View.GONE
        binding.pageAutoTouch.visibility = if (page == "autotouch") View.VISIBLE else View.GONE
        binding.pageSystemLogs.visibility = if (page == "system") View.VISIBLE else View.GONE

        val cyan = ContextCompat.getColor(this, R.color.qc_primary)
        val crimson = ContextCompat.getColor(this, R.color.qc_urgent_red)
        val activeCyanBg = ContextCompat.getColor(this, R.color.qc_primary_soft)
        val activeRedBg = ContextCompat.getColor(this, R.color.qc_danger_soft)

        styleTabButton(binding.btnTabOcrFilter, page == "ocr", activeCyanBg, cyan)
        styleTabButton(binding.btnTabAlarms, page == "alarms", activeCyanBg, cyan)
        styleTabButton(binding.btnTabBannerLed, page == "banner", activeRedBg, crimson)
        styleTabButton(binding.btnTabAutoTouch, page == "autotouch", activeCyanBg, cyan)
        styleTabButton(binding.btnTabSystemLogs, page == "system", activeCyanBg, cyan)
        binding.mainScrollView.post { binding.mainScrollView.scrollTo(0, 0) }
    }

    private fun selectAlarmSubTab(sub: String) {
        binding.cardUrgentAlarm.visibility = if (sub == "all" || sub == "urgent") View.VISIBLE else View.GONE
        binding.cardCheckAlarm.visibility = if (sub == "all" || sub == "check") View.VISIBLE else View.GONE
        binding.cardSmallAlarm.visibility = if (sub == "all" || sub == "small") View.VISIBLE else View.GONE
        binding.cardUnverifiedAlarm.visibility = if (sub == "all") View.VISIBLE else View.GONE

        styleTabButton(
            binding.btnAlarmSubAll,
            sub == "all",
            ContextCompat.getColor(this, R.color.qc_primary_soft),
            ContextCompat.getColor(this, R.color.qc_primary)
        )
        styleTabButton(
            binding.btnAlarmSubUrgent,
            sub == "urgent",
            ContextCompat.getColor(this, R.color.qc_danger_soft),
            ContextCompat.getColor(this, R.color.qc_urgent_red)
        )
        styleTabButton(
            binding.btnAlarmSubCheck,
            sub == "check",
            ContextCompat.getColor(this, R.color.qc_primary_soft),
            ContextCompat.getColor(this, R.color.qc_blue_primary)
        )
        styleTabButton(
            binding.btnAlarmSubSmall,
            sub == "small",
            ContextCompat.getColor(this, R.color.qc_teal_soft),
            ContextCompat.getColor(this, R.color.qc_teal)
        )
    }

    private fun selectBannerSubTab(sub: String) {
        activeBannerSubTab = sub
        binding.subPageBannerControl.visibility = if (sub == "banner") View.VISIBLE else View.GONE
        binding.subPageLedFrame.visibility = if (sub == "led") View.VISIBLE else View.GONE
        binding.subPageLensLight.visibility = if (sub == "lens") View.VISIBLE else View.GONE
        binding.subPageSound40.visibility = if (sub == "sound") View.VISIBLE else View.GONE

        val activeRedBg = ContextCompat.getColor(this, R.color.qc_danger_soft)
        val crimson = ContextCompat.getColor(this, R.color.qc_urgent_red)
        val activeCyanBg = ContextCompat.getColor(this, R.color.qc_primary_soft)
        val cyan = ContextCompat.getColor(this, R.color.qc_primary)

        styleTabButton(binding.btnSubBanner, sub == "banner", activeRedBg, crimson)
        styleTabButton(binding.btnSubLedFrame, sub == "led", activeCyanBg, cyan)
        styleTabButton(binding.btnSubLensLight, sub == "lens", activeRedBg, crimson)
        styleTabButton(binding.btnSubSound40, sub == "sound", activeCyanBg, cyan)
    }

    private fun styleTabButton(
        button: MaterialButton,
        active: Boolean,
        activeBgColor: Int,
        activeStrokeColor: Int = activeBgColor
    ) {
        val density = resources.displayMetrics.density
        if (active) {
            button.backgroundTintList = ColorStateList.valueOf(activeBgColor)
            button.setTextColor(Color.WHITE)
            button.strokeColor = ColorStateList.valueOf(activeStrokeColor)
            button.strokeWidth = (density * 1.5f).toInt().coerceAtLeast(2)
        } else {
            val bg = Color.parseColor("#080E1B")
            val border = Color.parseColor("#1D2C44")
            val text = ContextCompat.getColor(this, R.color.qc_text_secondary)
            button.backgroundTintList = ColorStateList.valueOf(bg)
            button.setTextColor(text)
            button.strokeColor = ColorStateList.valueOf(border)
            button.strokeWidth = (density * 1f).toInt().coerceAtLeast(1)
        }
        button.alpha = 1.0f
    }

    override fun onResume() {
        super.onResume()
        foldDisplayMonitor.emitCurrentGeometry(this)
        val accessEnabled = isAccessibilityEnabled()
        QuickCallStateRepository.setAccessibilityConnected(accessEnabled)
        if (accessEnabled && !prefs.contains("auto_touch_enabled") && !QuickCallStateRepository.uiState.value.autoTouchEnabled) {
            QuickCallStateRepository.setAutoTouchEnabled(true, "접근성 연결 확인 — 자동 수락 터치 기본 활성화됨")
            QuickCallAccessibilityService.getInstance()?.onAutoTouchPreferenceChanged(true)
            saveFilterPreferences()
        }
        renderPermissionSummary()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        foldDisplayMonitor.emitCurrentGeometry(this)
    }

    override fun onDestroy() {
        SoundPlayer.stopPreviewSound()
        foldDisplayMonitor.stop()
        super.onDestroy()
    }

    private fun restoreFilterPreferences() {
        restoringPrefs = true
        val savedTypes = prefs.getStringSet("enabled_quick_types", null)
        val restoredQuickTypes = if (savedTypes != null) {
            savedTypes.mapNotNull { QuickType.fromShortLabel(it) }.toSet()
        } else {
            QuickType.ALL_TYPES.toSet()
        }

        val savedCargo = prefs.getStringSet("enabled_cargo", null)
        val restoredCargo = savedCargo ?: KeywordMatcher.CARGO_KEYWORDS.toSet()

        val savedMinPrice = prefs.getInt("min_price_won", PriceParser.DEFAULT_MIN_PRICE_WON)
        val savedPriceEnabled = prefs.getBoolean("price_filter_enabled", true)
        val savedAlarmEnabled = prefs.getBoolean("alarm_enabled", true)
        val savedOcrAlarmEnabled = prefs.getBoolean("ocr_alarm_enabled", true)
        val savedAutoTouch = if (prefs.contains("auto_touch_enabled")) {
            prefs.getBoolean("auto_touch_enabled", false)
        } else {
            isAccessibilityEnabled()
        }
        val savedTargetAllApps = prefs.getBoolean("target_touch_all_apps", true)
        val savedTargetPackages = prefs.getStringSet("target_touch_packages", emptySet())?.toSet() ?: emptySet()
        val savedTargetSummary = prefs.getString("target_touch_summary", "모든 앱 (화면 전체)")
            ?: "모든 앱 (화면 전체)"

        val savedBlacklistEnabled = prefs.getBoolean("blacklist_enabled", true)
        val savedExcludedKeywords = prefs.getStringSet("excluded_keywords", null)
            ?: setOf("생수", "케이크")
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
        val savedUrgentCalm = prefs.getBoolean("urgent_calm_mode", false)
        val savedUrgentAutoCapDl = prefs.getBoolean("urgent_auto_capture_dl_enabled", true)
        val savedUrgentAutoCapGallery = prefs.getBoolean("urgent_auto_capture_gallery_enabled", false)
        val savedHudMinimized = prefs.getBoolean("auto_touch_banner_minimized", true)
        val savedHudMode = AutoTouchBannerMode.fromPref(
            prefs.getString("auto_touch_banner_mode", null),
            savedHudMinimized
        )
        val savedFloodEnabled = prefs.getBoolean("urgent_flood_guard_enabled", true)
        val savedFloodCooldownMs = prefs.getLong("urgent_flood_cooldown_ms", 2_500L).coerceIn(500L, 15_000L)
        val savedFloodMaxInWin = prefs.getInt("urgent_flood_max_in_window", 2).coerceIn(1, 10)
        val savedCheckFloodEnabled = prefs.getBoolean("check_flood_guard_enabled", true)
        val savedCheckFloodCooldownMs = prefs.getLong("check_flood_cooldown_ms", 2_500L).coerceIn(500L, 15_000L)
        val savedCheckFloodMaxInWin = prefs.getInt("check_flood_max_in_window", 2).coerceIn(1, 10)
        val savedOptEnabled = prefs.getBoolean("optical_bar_enabled", true)
        val savedOptPreset = prefs.getString("optical_preset", "police_rb") ?: "police_rb"
        val savedOptPattern = prefs.getString("optical_pattern", "police_rb") ?: "police_rb"
        val savedOptFrameMode = prefs.getString("optical_frame_mode", "frame_plus") ?: "frame_plus"
        val savedOptFrameColor = prefs.getString("optical_frame_color", "red") ?: "red"
        val savedOptLensEnabled = prefs.getBoolean("optical_lens_enabled", true)
        val savedOptLensStyle = prefs.getString("optical_lens_style", "triangle") ?: "triangle"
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
        val savedSmallThreshold = prefs.getInt("small_price_threshold_won", PriceParser.DEFAULT_MIN_PRICE_WON).coerceIn(100, 1_000_000)
        val savedConfirmDur = prefs.getInt("confirm_display_seconds", 30).coerceIn(5, 300)
        val savedSmallDur = prefs.getInt("small_price_display_seconds", 30).coerceIn(5, 300)
        val savedUnverifiedDur = prefs.getInt("unverified_display_seconds", 20).coerceIn(5, 300)
        val savedSmallFloodEnabled = prefs.getBoolean("small_price_flood_guard_enabled", true)
        val savedSmallFloodCooldownMs = prefs.getLong("small_price_flood_cooldown_ms", 2_500L).coerceIn(500L, 15_000L)
        val savedSmallFloodMaxInWin = prefs.getInt("small_price_flood_max_in_window", 2).coerceIn(1, 10)
        val savedUnverifiedFloodEnabled = prefs.getBoolean("unverified_flood_guard_enabled", true)
        val savedUnverifiedFloodCooldownMs = prefs.getLong("unverified_flood_cooldown_ms", 3_000L).coerceIn(500L, 15_000L)
        val savedUnverifiedFloodMaxInWin = prefs.getInt("unverified_flood_max_in_window", 1).coerceIn(1, 10)
        val savedScreenOffListener = prefs.getBoolean("screen_off_listener_enabled", true)
        val savedScreenOffWake = prefs.getBoolean("screen_off_wake_enabled", true)
        val savedScreenOffSmallPrice = prefs.getBoolean("screen_off_small_price_enabled", true)
        val savedScreenOffAutoAccept = prefs.getBoolean("screen_off_auto_accept_action", true)
        val savedScreenOffAutoOpen = prefs.getBoolean("screen_off_auto_open_on_wake", false)
        val savedScreenOffUnlockedDirect = prefs.getBoolean("screen_off_unlocked_direct_accept", true)
        val savedSpeedMode = AutoTouchSpeedMode.fromPref(prefs.getString("auto_touch_speed_mode", AutoTouchSpeedMode.AVERAGE.prefValue))
        val savedBurstEnabled = prefs.getBoolean("auto_touch_burst_enabled", false)
        val savedBurstCount = prefs.getInt("auto_touch_burst_count", 2).coerceIn(1, 3)

        QuickCallStateRepository.restoreFilterSelection(
            quickTypes = restoredQuickTypes,
            cargoKeywords = restoredCargo,
            minPriceWon = savedMinPrice,
            priceFilterEnabled = savedPriceEnabled,
            alarmEnabled = savedAlarmEnabled,
            ocrAlarmEnabled = savedOcrAlarmEnabled,
            autoTouchEnabled = savedAutoTouch,
            targetAllApps = savedTargetAllApps,
            targetAppPackages = savedTargetPackages,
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
            urgentFloodCooldownMs = savedFloodCooldownMs,
            urgentFloodMaxInWindow = savedFloodMaxInWin,
            opticalBarEnabled = savedOptEnabled,
            opticalPreset = savedOptPreset,
            opticalPattern = savedOptPattern,
            opticalFrameMode = savedOptFrameMode,
            opticalFrameColor = savedOptFrameColor,
            opticalLensEnabled = savedOptLensEnabled,
            opticalLensStyle = savedOptLensStyle,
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
            checkFloodCooldownMs = savedCheckFloodCooldownMs,
            checkFloodMaxInWindow = savedCheckFloodMaxInWin,
            smallPriceThresholdWon = savedSmallThreshold,
            confirmDisplaySeconds = savedConfirmDur,
            smallPriceDisplaySeconds = savedSmallDur,
            unverifiedDisplaySeconds = savedUnverifiedDur,
            smallPriceFloodGuardEnabled = savedSmallFloodEnabled,
            smallPriceFloodCooldownMs = savedSmallFloodCooldownMs,
            smallPriceFloodMaxInWindow = savedSmallFloodMaxInWin,
            unverifiedFloodGuardEnabled = savedUnverifiedFloodEnabled,
            unverifiedFloodCooldownMs = savedUnverifiedFloodCooldownMs,
            unverifiedFloodMaxInWindow = savedUnverifiedFloodMaxInWin,
            screenOffListenerEnabled = savedScreenOffListener,
            screenOffWakeEnabled = savedScreenOffWake,
            screenOffSmallPriceEnabled = savedScreenOffSmallPrice,
            screenOffAutoAcceptAction = savedScreenOffAutoAccept,
            screenOffAutoOpenOnWake = savedScreenOffAutoOpen,
            screenOffUnlockedDirectAccept = savedScreenOffUnlockedDirect,
            autoTouchSpeedMode = savedSpeedMode,
            autoTouchBurstEnabled = savedBurstEnabled,
            autoTouchBurstCount = savedBurstCount
        )

        binding.chipTypeGeneral.isChecked = restoredQuickTypes.contains(QuickType.GENERAL)
        binding.chipTypeReservation.isChecked = restoredQuickTypes.contains(QuickType.RESERVATION)
        binding.chipTypeExpress.isChecked = restoredQuickTypes.contains(QuickType.EXPRESS)
        binding.chipTypeHalfDay.isChecked = restoredQuickTypes.contains(QuickType.HALF_DAY)
        binding.chipTypeAffiliate.isChecked = restoredQuickTypes.contains(QuickType.AFFILIATE)
        binding.chipTypeBiz.isChecked = restoredQuickTypes.contains(QuickType.BIZ)

        binding.chipCargoMicro.isChecked = restoredCargo.contains("초소형")
        binding.chipCargoSmall.isChecked = restoredCargo.contains("소형")
        binding.chipCargoMedium.isChecked = restoredCargo.contains("중형")

        binding.etMinPriceWon.setText(savedMinPrice.toString())
        binding.etSmallPriceThresholdWon.setText(savedSmallThreshold.toString())
        binding.switchPriceFilter.isChecked = savedPriceEnabled
        binding.switchAlarmEnabled.isChecked = savedAlarmEnabled
        binding.switchOcrAlarm.isChecked = savedOcrAlarmEnabled
        binding.switchAutoTouch.isChecked = savedAutoTouch
        binding.switchAutoTouchBurst.isChecked = savedBurstEnabled
        binding.switchTtsEnabled.isChecked = savedTtsEnabled
        binding.switchUrgentAlarmEnabled.isChecked = savedUrgentAlarm
        binding.switchUrgentSoundEnabled.isChecked = savedUrgentSoundEnabled
        binding.switchUrgentIntroEnabled.isChecked = savedUrgentIntro
        binding.switchUrgentScreenBandEnabled.isChecked = savedUrgentBand
        binding.seekUrgentBandGlow.progress = ((savedUrgentGlow - 0.2f) * 100f).toInt().coerceIn(0, 80)
        binding.switchUrgentCalmMode.isChecked = savedUrgentCalm
        binding.switchUrgentFloodGuard.isChecked = savedFloodEnabled
        binding.switchCheckFloodGuard.isChecked = savedCheckFloodEnabled
        binding.switchSmallPriceFloodGuard.isChecked = savedSmallFloodEnabled
        binding.switchUnverifiedFloodGuard.isChecked = savedUnverifiedFloodEnabled
        binding.switchOpticalBarEnabled.isChecked = savedOptEnabled
        binding.switchOpticalLensEnabled.isChecked = savedOptLensEnabled
        binding.switchOpticalHazardStripe.isChecked = savedOptHazard
        binding.seekOptBrightness.progress = (savedOptBright - 50).coerceIn(0, 150)
        binding.seekOptGlow.progress = (savedOptGlow - 60).coerceIn(0, 160)
        binding.seekOptSaturation.progress = (savedOptSat - 100).coerceIn(0, 100)
        binding.switchUrgentAutoCaptureDl.isChecked = savedUrgentAutoCapDl
        binding.switchUrgentAutoCaptureGallery.isChecked = savedUrgentAutoCapGallery
        binding.switchCheckAlarmEnabled.isChecked = savedCheckAlarm
        binding.switchCheckSoundEnabled.isChecked = savedCheckSoundEnabled
        binding.switchSmallPriceAlarm.isChecked = savedSmallPriceAlarm
        binding.switchSmallPriceSoundEnabled.isChecked = savedSmallPriceSoundEnabled
        binding.switchBlacklistEnabled.isChecked = savedBlacklistEnabled
        binding.etExcludedKeywords.setText(savedExcludedKeywords.joinToString(", "))
        binding.etBlacklistExceptionPrice.setText(savedBlacklistExceptionPrice.toString())
        binding.switchScreenOffListener.isChecked = savedScreenOffListener
        binding.switchScreenOffWake.isChecked = savedScreenOffWake
        binding.switchScreenOffSmallPrice.isChecked = savedScreenOffSmallPrice
        binding.switchScreenOffAutoAcceptAction.isChecked = savedScreenOffAutoAccept
        binding.switchScreenOffAutoOpenOnWake.isChecked = savedScreenOffAutoOpen
        binding.switchScreenOffUnlockedDirectAccept.isChecked = savedScreenOffUnlockedDirect
        restoringPrefs = false
    }

    private fun saveFilterPreferences() {
        val state = QuickCallStateRepository.uiState.value
        prefs.edit()
            .putStringSet("enabled_quick_types", state.enabledQuickTypes.map { it.shortLabel }.toSet())
            .putStringSet("enabled_cargo", state.enabledCargoKeywords)
            .putInt("min_price_won", state.minPriceWon)
            .putBoolean("price_filter_enabled", state.priceFilterEnabled)
            .putBoolean("alarm_enabled", state.alarmEnabled)
            .putBoolean("ocr_alarm_enabled", state.ocrAlarmEnabled)
            .putBoolean("auto_touch_enabled", state.autoTouchEnabled)
            .putBoolean("target_touch_all_apps", state.targetAllApps)
            .putStringSet("target_touch_packages", state.targetAppPackages)
            .putString("target_touch_summary", state.targetAppSummary)
            .putBoolean("blacklist_enabled", state.blacklistEnabled)
            .putStringSet("excluded_keywords", state.excludedKeywords)
            .putInt("blacklist_exception_price_won", state.blacklistExceptionPriceWon)
            .putBoolean("tts_enabled", state.ttsEnabled)
            .putBoolean("small_price_alarm_enabled", state.smallPriceAlarmEnabled)
            .putBoolean("urgent_alarm_enabled", state.urgentAlarmEnabled)
            .putBoolean("check_alarm_enabled", state.checkAlarmEnabled)
            .putBoolean("urgent_sound_enabled", state.urgentSoundEnabled)
            .putBoolean("check_sound_enabled", state.checkSoundEnabled)
            .putBoolean("small_price_sound_enabled", state.smallPriceSoundEnabled)
            .putBoolean("urgent_target_all_apps", state.urgentTargetAllApps)
            .putStringSet("urgent_target_packages", state.urgentTargetAppPackages)
            .putString("urgent_target_summary", state.urgentTargetAppSummary)
            .putBoolean("check_target_all_apps", state.checkTargetAllApps)
            .putStringSet("check_target_packages", state.checkTargetAppPackages)
            .putString("check_target_summary", state.checkTargetAppSummary)
            .putBoolean("small_price_target_all_apps", state.smallPriceTargetAllApps)
            .putStringSet("small_price_target_packages", state.smallPriceTargetAppPackages)
            .putString("small_price_target_summary", state.smallPriceTargetAppSummary)
            .putString("urgent_sound_uri", state.urgentSoundUri)
            .putString("urgent_sound_title", state.urgentSoundTitle)
            .putString("check_sound_uri", state.checkSoundUri)
            .putString("check_sound_title", state.checkSoundTitle)
            .putString("small_price_sound_uri", state.smallPriceSoundUri)
            .putString("small_price_sound_title", state.smallPriceSoundTitle)
            .putString("urgent_alert_style", state.urgentAlertStyle.prefValue)
            .putBoolean("urgent_intro_enabled", state.urgentIntroEnabled)
            .putBoolean("urgent_screen_band_enabled", state.urgentScreenBandEnabled)
            .putFloat("urgent_band_glow", state.urgentBandGlow)
            .putInt("urgent_display_seconds", state.urgentDisplaySeconds)
            .putBoolean("urgent_keep_banner_after_accept", state.urgentKeepBannerAfterAccept)
            .putBoolean("urgent_calm_mode", state.urgentCalmMode)
            .putBoolean("urgent_auto_capture_dl_enabled", state.urgentAutoCaptureLearningEnabled)
            .putBoolean("urgent_auto_capture_gallery_enabled", state.urgentAutoCaptureGalleryEnabled)
            .putString("auto_touch_banner_mode", state.autoTouchBannerMode.prefValue)
            .putBoolean("auto_touch_banner_minimized", state.autoTouchBannerMode != AutoTouchBannerMode.EXPANDED)
            .putBoolean("urgent_flood_guard_enabled", state.urgentFloodGuardEnabled)
            .putLong("urgent_flood_cooldown_ms", state.urgentFloodCooldownMs)
            .putInt("urgent_flood_max_in_window", state.urgentFloodMaxInWindow)
            .putBoolean("optical_bar_enabled", state.opticalBarEnabled)
            .putString("optical_preset", state.opticalPreset)
            .putString("optical_pattern", state.opticalPattern)
            .putString("optical_frame_mode", state.opticalFrameMode)
            .putString("optical_frame_color", state.opticalFrameColor)
            .putBoolean("optical_lens_enabled", state.opticalLensEnabled)
            .putString("optical_lens_style", state.opticalLensStyle)
            .putString("optical_lens_strobe", state.opticalLensStrobe)
            .putString("optical_lens_color", state.opticalLensColor)
            .putString("optical_cell_fill_mode", state.opticalCellFillMode)
            .putString("optical_dot_matrix", state.opticalDotMatrix)
            .putString("optical_strobe_speed", state.opticalStrobeSpeed)
            .putBoolean("optical_hazard_stripe", state.opticalHazardStripe)
            .putInt("optical_brightness_pct", state.opticalBrightnessPct)
            .putInt("optical_glow_pct", state.opticalGlowPct)
            .putInt("optical_saturation_pct", state.opticalSaturationPct)
            .putInt("optical_module_mask", state.opticalModuleMask)
            .putInt("urgent_sound_index", state.urgentSoundIndex)
            .putInt("urgent_sound_repeat", state.urgentSoundRepeat)
            .putInt("confirm_sound_index", state.confirmSoundIndex)
            .putInt("confirm_sound_repeat", state.confirmSoundRepeat)
            .putInt("small_sound_index", state.smallSoundIndex)
            .putInt("small_sound_repeat", state.smallSoundRepeat)
            .putInt("urgent_cooldown_seconds", state.urgentCooldownSeconds)
            .putInt("check_cooldown_seconds", state.checkCooldownSeconds)
            .putInt("small_price_cooldown_seconds", state.smallPriceCooldownSeconds)
            .putInt("small_price_threshold_won", state.smallPriceThresholdWon)
            .putInt("confirm_display_seconds", state.confirmDisplaySeconds)
            .putInt("small_price_display_seconds", state.smallPriceDisplaySeconds)
            .putInt("unverified_display_seconds", state.unverifiedDisplaySeconds)
            .putBoolean("small_price_flood_guard_enabled", state.smallPriceFloodGuardEnabled)
            .putLong("small_price_flood_cooldown_ms", state.smallPriceFloodCooldownMs)
            .putInt("small_price_flood_max_in_window", state.smallPriceFloodMaxInWindow)
            .putBoolean("unverified_flood_guard_enabled", state.unverifiedFloodGuardEnabled)
            .putLong("unverified_flood_cooldown_ms", state.unverifiedFloodCooldownMs)
            .putInt("unverified_flood_max_in_window", state.unverifiedFloodMaxInWindow)
            .putBoolean("check_flood_guard_enabled", state.checkFloodGuardEnabled)
            .putLong("check_flood_cooldown_ms", state.checkFloodCooldownMs)
            .putInt("check_flood_max_in_window", state.checkFloodMaxInWindow)
            .putBoolean("screen_off_listener_enabled", state.screenOffListenerEnabled)
            .putBoolean("screen_off_wake_enabled", state.screenOffWakeEnabled)
            .putBoolean("screen_off_small_price_enabled", state.screenOffSmallPriceEnabled)
            .putBoolean("screen_off_auto_accept_action", state.screenOffAutoAcceptAction)
            .putBoolean("screen_off_auto_open_on_wake", state.screenOffAutoOpenOnWake)
            .putBoolean("screen_off_unlocked_direct_accept", state.screenOffUnlockedDirectAccept)
            .putString("auto_touch_speed_mode", state.autoTouchSpeedMode.prefValue)
            .putBoolean("auto_touch_burst_enabled", state.autoTouchBurstEnabled)
            .putInt("auto_touch_burst_count", state.autoTouchBurstCount)
            .apply()
    }

    private fun setupClickListeners() {
        binding.btnStartOcr.setOnClickListener {
            val currentState = QuickCallStateRepository.uiState.value.runState
            if (currentState == OcrRunState.PAUSED) {
                startService(Intent(this, ScreenCaptureOcrService::class.java).apply {
                    action = ScreenCaptureOcrService.ACTION_RESUME
                })
                return@setOnClickListener
            }
            explainAndStartOcrFlow()
        }

        binding.btnPauseOcr.setOnClickListener {
            startService(Intent(this, ScreenCaptureOcrService::class.java).apply {
                action = ScreenCaptureOcrService.ACTION_PAUSE
            })
        }

        binding.btnStopOcr.setOnClickListener {
            startService(Intent(this, ScreenCaptureOcrService::class.java).apply {
                action = ScreenCaptureOcrService.ACTION_STOP
            })
        }

        binding.switchAlarmEnabled.setOnCheckedChangeListener { _, isChecked ->
            if (restoringPrefs) return@setOnCheckedChangeListener
            QuickCallStateRepository.setAlarmEnabled(isChecked)
            saveFilterPreferences()
        }

        binding.switchOcrAlarm.setOnCheckedChangeListener { _, isChecked ->
            if (restoringPrefs) return@setOnCheckedChangeListener
            QuickCallStateRepository.setOcrAlarmEnabled(isChecked)
            saveFilterPreferences()
        }

        binding.switchTtsEnabled.setOnCheckedChangeListener { _, isChecked ->
            if (restoringPrefs) return@setOnCheckedChangeListener
            QuickCallStateRepository.setTtsEnabled(isChecked)
            saveFilterPreferences()
        }

        // 1. 긴급알람 독립 설정
        binding.switchUrgentAlarmEnabled.setOnCheckedChangeListener { _, isChecked ->
            if (restoringPrefs) return@setOnCheckedChangeListener
            QuickCallStateRepository.setAlarmCategoryEnabled(AlarmCategory.URGENT, isChecked)
            saveFilterPreferences()
        }
        binding.switchUrgentSoundEnabled.setOnCheckedChangeListener { _, isChecked ->
            if (restoringPrefs) return@setOnCheckedChangeListener
            QuickCallStateRepository.setAlarmCategorySoundEnabled(AlarmCategory.URGENT, isChecked)
            saveFilterPreferences()
        }
        binding.btnUrgentSoundPick.setOnClickListener {
            openSoundPickerDialog(AlarmCategory.URGENT)
        }
        binding.btnUrgentSoundChannel.setOnClickListener {
            openNotificationChannelSettings(QuickCallAccessibilityService.CHANNEL_ID_ALERT_V2)
        }
        binding.btnUrgentSelectApps.setOnClickListener {
            showTargetAppPickerDialog(TargetAppScope.URGENT)
        }
        binding.btnUrgentResetApps.setOnClickListener {
            QuickCallStateRepository.setAlarmCategoryTargetAppRule(
                category = AlarmCategory.URGENT,
                targetAllApps = true,
                packages = emptySet(),
                summaryLabel = "모든 앱 (화면 전체)"
            )
            saveFilterPreferences()
            QuickCallAccessibilityService.getInstance()?.onTargetAppsChanged()
        }
        binding.btnUrgentCooldownSelect.setOnClickListener {
            showCooldownPickerDialog(AlarmCategory.URGENT)
        }

        // 1-B. 긴급 경보 디자인·연출·표시 시간·딥러닝 캡처 옵션
        binding.btnUrgentStylePremium.setOnClickListener {
            QuickCallStateRepository.setUrgentAlertStyle(UrgentAlertStyle.PREMIUM_HUD)
            saveFilterPreferences()
        }
        binding.btnUrgentStyleRedAlert.setOnClickListener {
            QuickCallStateRepository.setUrgentAlertStyle(UrgentAlertStyle.RED_ALERT_CARD)
            saveFilterPreferences()
        }
        binding.switchUrgentIntroEnabled.setOnCheckedChangeListener { _, isChecked ->
            if (restoringPrefs) return@setOnCheckedChangeListener
            QuickCallStateRepository.setUrgentIntroEnabled(isChecked)
            saveFilterPreferences()
        }
        binding.switchUrgentScreenBandEnabled.setOnCheckedChangeListener { _, isChecked ->
            if (restoringPrefs) return@setOnCheckedChangeListener
            QuickCallStateRepository.setUrgentScreenBandEnabled(isChecked)
            saveFilterPreferences()
        }
        binding.seekUrgentBandGlow.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser || restoringPrefs) return
                val glow = (0.20f + progress / 100f).coerceIn(0.2f, 1.0f)
                QuickCallStateRepository.setUrgentBandGlow(glow)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                saveFilterPreferences()
            }
        })
        binding.switchUrgentCalmMode.setOnCheckedChangeListener { _, isChecked ->
            if (restoringPrefs) return@setOnCheckedChangeListener
            QuickCallStateRepository.setUrgentCalmMode(isChecked)
            saveFilterPreferences()
        }
        binding.switchUrgentKeepAfterAccept.setOnCheckedChangeListener { _, isChecked ->
            if (restoringPrefs) return@setOnCheckedChangeListener
            QuickCallStateRepository.setUrgentKeepBannerAfterAccept(isChecked)
            saveFilterPreferences()
        }
        binding.switchOpticalBarEnabled.setOnCheckedChangeListener { _, isChecked ->
            if (restoringPrefs) return@setOnCheckedChangeListener
            QuickCallStateRepository.setOpticalBarEnabled(isChecked)
            saveFilterPreferences()
        }
        binding.btnOptPoliceRb.setOnClickListener {
            QuickCallStateRepository.setOpticalPreset("police_rb")
            saveFilterPreferences()
        }
        binding.btnOptLocalizer.setOnClickListener {
            QuickCallStateRepository.setOpticalPreset("localizer")
            saveFilterPreferences()
        }
        binding.btnOptSearchlight.setOnClickListener {
            QuickCallStateRepository.setOpticalPreset("searchlight")
            saveFilterPreferences()
        }
        binding.btnOptFourHazard.setOnClickListener {
            QuickCallStateRepository.setOpticalPreset("four_hazard")
            saveFilterPreferences()
        }
        binding.btnOptSteadyAll.setOnClickListener {
            QuickCallStateRepository.setOpticalPreset("steady_all")
            saveFilterPreferences()
        }
        binding.btnOptLaserScan.setOnClickListener {
            QuickCallStateRepository.setOpticalPreset("laser_scan")
            saveFilterPreferences()
        }
        binding.switchOpticalLensEnabled.setOnCheckedChangeListener { _, isChecked ->
            if (restoringPrefs) return@setOnCheckedChangeListener
            QuickCallStateRepository.setOpticalLensEnabled(isChecked)
            saveFilterPreferences()
        }
        binding.btnUrgentCooldownCycle.setOnClickListener {
            showCooldownPickerDialog(AlarmCategory.URGENT)
        }
        binding.seekOptBrightness.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser || restoringPrefs) return
                QuickCallStateRepository.setOpticalBrightnessPct((50 + progress).coerceIn(50, 200))
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                saveFilterPreferences()
            }
        })
        binding.seekOptGlow.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser || restoringPrefs) return
                QuickCallStateRepository.setOpticalGlowPct((60 + progress).coerceIn(60, 220))
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                saveFilterPreferences()
            }
        })
        binding.seekOptSaturation.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser || restoringPrefs) return
                QuickCallStateRepository.setOpticalSaturationPct((100 + progress).coerceIn(100, 200))
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                saveFilterPreferences()
            }
        })
        binding.switchOpticalHazardStripe.setOnCheckedChangeListener { _, isChecked ->
            if (restoringPrefs) return@setOnCheckedChangeListener
            QuickCallStateRepository.setOpticalHazardStripe(isChecked)
            saveFilterPreferences()
        }
        fun selectSoundTarget(target: AlarmCategory) {
            activeSoundTarget = target
            val st = QuickCallStateRepository.uiState.value
            val curIdx = when (target) {
                AlarmCategory.URGENT -> st.urgentSoundIndex
                AlarmCategory.CHECK -> st.confirmSoundIndex
                AlarmCategory.SMALL_PRICE -> st.smallSoundIndex
            }
            activeSoundCat = AlertSoundCatalog.findById(curIdx)?.categoryIndex ?: -1
            lastSoundGridSig = null
            renderSound40Center(st)
        }
        binding.btnSoundTargetUrgent.setOnClickListener { selectSoundTarget(AlarmCategory.URGENT) }
        binding.btnSoundTargetConfirm.setOnClickListener { selectSoundTarget(AlarmCategory.CHECK) }
        binding.btnSoundTargetSmall.setOnClickListener { selectSoundTarget(AlarmCategory.SMALL_PRICE) }
        binding.btnTestAlertSound.setOnClickListener {
            val st = QuickCallStateRepository.uiState.value
            val (idx, rep) = when (activeSoundTarget) {
                AlarmCategory.URGENT -> st.urgentSoundIndex to st.urgentSoundRepeat
                AlarmCategory.CHECK -> st.confirmSoundIndex to st.confirmSoundRepeat
                AlarmCategory.SMALL_PRICE -> st.smallSoundIndex to st.smallSoundRepeat
            }
            SoundPlayer.previewAlertSound(applicationContext, idx, rep)
        }
        binding.btnStopAlertSound.setOnClickListener {
            SoundPlayer.stopPreviewSound()
        }
        binding.btnTestUrgentAlert.setOnClickListener {
            val svc = QuickCallAccessibilityService.getInstance()
            if (svc == null) {
                QuickCallStateRepository.addLog("테스트 경보를 띄우려면 접근성 서비스에서 '퀵콜 매니저'를 켜주세요.", isError = true)
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            } else {
                svc.triggerTestBanner(BannerSpecRenderer.BannerKind.URGENT, UrgentAlertStyle.PREMIUM_HUD)
            }
        }
        binding.btnTestMultiUrgent.setOnClickListener {
            val svc = QuickCallAccessibilityService.getInstance()
            if (svc == null) {
                QuickCallStateRepository.addLog("다중 긴급 3건 테스트를 띄우려면 접근성 서비스에서 '퀵콜 매니저'를 켜주세요.", isError = true)
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            } else {
                svc.triggerMultiUrgentTestSequence()
            }
        }
        binding.btnTestRedAlertCard.setOnClickListener {
            val svc = QuickCallAccessibilityService.getInstance()
            if (svc == null) {
                QuickCallStateRepository.addLog("적색경보 카드를 띄우려면 접근성 서비스에서 '퀵콜 매니저'를 켜주세요.", isError = true)
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            } else {
                svc.triggerTestBanner(BannerSpecRenderer.BannerKind.URGENT, UrgentAlertStyle.RED_ALERT_CARD)
            }
        }
        binding.btnTestConfirmBanner.setOnClickListener {
            val svc = QuickCallAccessibilityService.getInstance()
            if (svc == null) {
                QuickCallStateRepository.addLog("확인 배너를 띄우려면 접근성 서비스에서 '퀵콜 매니저'를 켜주세요.", isError = true)
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            } else {
                svc.triggerTestBanner(BannerSpecRenderer.BannerKind.CONFIRM)
            }
        }
        binding.btnTestMicroBanner.setOnClickListener {
            val svc = QuickCallAccessibilityService.getInstance()
            if (svc == null) {
                QuickCallStateRepository.addLog("소액 배너를 띄우려면 접근성 서비스에서 '퀵콜 매니저'를 켜주세요.", isError = true)
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            } else {
                svc.triggerTestBanner(BannerSpecRenderer.BannerKind.MICRO)
            }
        }
        binding.btnTestLowConfidence.setOnClickListener {
            val svc = QuickCallAccessibilityService.getInstance()
            if (svc == null) {
                QuickCallStateRepository.addLog("불확실 배너를 띄우려면 접근성 서비스에서 '퀵콜 매니저'를 켜주세요.", isError = true)
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            } else {
                svc.triggerTestBanner(BannerSpecRenderer.BannerKind.UNVERIFIED)
            }
        }
        binding.switchUrgentAutoCaptureDl.setOnCheckedChangeListener { _, isChecked ->
            if (restoringPrefs) return@setOnCheckedChangeListener
            QuickCallStateRepository.setUrgentAutoCaptureLearningEnabled(isChecked)
            saveFilterPreferences()
        }
        binding.switchUrgentAutoCaptureGallery.setOnCheckedChangeListener { _, isChecked ->
            if (restoringPrefs) return@setOnCheckedChangeListener
            QuickCallStateRepository.setUrgentAutoCaptureGalleryEnabled(isChecked)
            saveFilterPreferences()
        }
        binding.btnManualCaptureDl.setOnClickListener {
            val svc = QuickCallAccessibilityService.getInstance()
            if (svc == null) {
                Toast.makeText(this, "접근성 서비스를 먼저 켜면 화면 캡처·갤러리 저장이 즉시 실행됩니다.", Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            svc.triggerManualCaptureAndLearn()
            Toast.makeText(
                this,
                if (QuickCallStateRepository.uiState.value.urgentAutoCaptureGalleryEnabled) {
                    "화면 캡처 요청됨 · Pictures/QuickCall_Orders 갤러리에 자동 저장됩니다."
                } else {
                    "화면 캡처 요청됨 · 앱 내부 학습 저장소에만 저장됩니다."
                },
                Toast.LENGTH_SHORT
            ).show()
        }
        binding.btnDownloadDlReport.setOnClickListener {
            val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date())
            val fileName = "quickcall_analytics_v${QuickCallStateRepository.APP_VERSION}_$stamp.json"
            val json = OrderDeepLearningEngine.buildProfessionalAnalyticsReportJson(
                applicationContext,
                QuickCallStateRepository.APP_VERSION
            )
            val (_, savedPath) = OrderDeepLearningEngine.saveTextToDownloads(
                applicationContext,
                fileName,
                "application/json",
                json
            )
            if (savedPath != null) {
                Toast.makeText(this, "분석 JSON 저장 완료: $savedPath", Toast.LENGTH_LONG).show()
                QuickCallStateRepository.addLog("📥 분석 JSON 다운로드 완료: $savedPath", isError = false)
            } else {
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "application/json"
                    putExtra(Intent.EXTRA_SUBJECT, fileName)
                    putExtra(Intent.EXTRA_TEXT, json)
                }
                startActivity(Intent.createChooser(shareIntent, "분석 JSON 내보내기"))
            }
        }
        binding.btnDownloadDlCsv.setOnClickListener {
            val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date())
            val fileName = "quickcall_analytics_v${QuickCallStateRepository.APP_VERSION}_$stamp.csv"
            val csv = OrderDeepLearningEngine.buildProfessionalAnalyticsCsv(applicationContext)
            val (_, savedPath) = OrderDeepLearningEngine.saveTextToDownloads(
                applicationContext,
                fileName,
                "text/csv",
                csv
            )
            if (savedPath != null) {
                Toast.makeText(this, "엑셀 CSV 저장 완료: $savedPath", Toast.LENGTH_LONG).show()
                QuickCallStateRepository.addLog("📊 엑셀 CSV 다운로드 완료: $savedPath", isError = false)
            } else {
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/csv"
                    putExtra(Intent.EXTRA_SUBJECT, fileName)
                    putExtra(Intent.EXTRA_TEXT, csv)
                }
                startActivity(Intent.createChooser(shareIntent, "엑셀 CSV 내보내기"))
            }
        }
        binding.btnResetDlModel.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("딥러닝 · 누적 분석 통합 초기화")
                .setMessage(
                    "다음 항목이 초기화됩니다:\n" +
                        "• 온디바이스 신경망 가중치 & 학습 횟수\n" +
                        "• 앱 내부 캡처 데이터 & 누적 분석량\n" +
                        "• 5대 분류·걸러진 알림 판정 로그\n\n" +
                        "※ 실제 휴대폰 갤러리(Pictures/QuickCall_Orders)에 저장된 원본 사진은 삭제되지 않고 안전하게 보존됩니다."
                )
                .setPositiveButton("초기화") { _, _ ->
                    OrderDeepLearningEngine.resetAll(applicationContext)
                    AlertSampleLogger.clearAll(applicationContext)
                    val s = OrderDeepLearningEngine.getStats()
                    QuickCallStateRepository.updateDeepLearningStats(
                        capturedCount = s.capturedCount,
                        trainedSteps = s.trainedSteps,
                        accuracyPct = s.estimatedAccuracyPct,
                        lastBoostPoints = s.lastBoostPoints,
                        lastCapturePath = s.lastCapturePath,
                        logMessage = "딥러닝 가중치·앱 내부 캡처·누적 판정/걸러짐 분석 로그 초기화 완료 (갤러리 원본 보존)",
                        totalLifetimeCaptured = s.totalLifetimeCaptured,
                        gallerySavedCount = s.gallerySavedCount,
                        negativeCount = s.negativeCount,
                        lastGalleryPath = s.lastGalleryPath
                    )
                }
                .setNegativeButton("취소", null)
                .show()
        }
        binding.btnExportSampleLog.setOnClickListener {
            val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date())
            val json = OrderDeepLearningEngine.buildProfessionalAnalyticsReportJson(
                applicationContext,
                QuickCallStateRepository.APP_VERSION
            )
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "application/json"
                putExtra(Intent.EXTRA_SUBJECT, "quickcall_analytics_v${QuickCallStateRepository.APP_VERSION}_$stamp.json")
                putExtra(Intent.EXTRA_TEXT, json)
            }
            startActivity(Intent.createChooser(shareIntent, "통합 분석 리포트 JSON 공유"))
            QuickCallStateRepository.addLog("통합 분석 리포트 JSON 공유 실행", isError = false)
        }
        binding.btnResetSampleLog.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("표본 로그 초기화")
                .setMessage("기기에 저장된 온디바이스 판정/걸러짐 표본 로그를 모두 삭제할까요? (갤러리 원본 사진은 보존됩니다)")
                .setPositiveButton("초기화") { _, _ ->
                    AlertSampleLogger.clearAll(applicationContext)
                    val prop = AlertSampleLogger.computeThresholdProposal(applicationContext)
                    binding.tvFilterGateSummary.text = prop.summaryKo
                    QuickCallStateRepository.addLog("온디바이스 표본 로그 초기화 완료", isError = false)
                }
                .setNegativeButton("취소", null)
                .show()
        }

        // 2. 확인알람 독립 설정
        binding.switchCheckAlarmEnabled.setOnCheckedChangeListener { _, isChecked ->
            if (restoringPrefs) return@setOnCheckedChangeListener
            QuickCallStateRepository.setAlarmCategoryEnabled(AlarmCategory.CHECK, isChecked)
            saveFilterPreferences()
        }
        binding.switchCheckSoundEnabled.setOnCheckedChangeListener { _, isChecked ->
            if (restoringPrefs) return@setOnCheckedChangeListener
            QuickCallStateRepository.setAlarmCategorySoundEnabled(AlarmCategory.CHECK, isChecked)
            saveFilterPreferences()
        }
        binding.btnCheckSoundPick.setOnClickListener {
            openSoundPickerDialog(AlarmCategory.CHECK)
        }
        binding.btnCheckSoundChannel.setOnClickListener {
            openNotificationChannelSettings(QuickCallAccessibilityService.CHANNEL_ID_CHECK_ALERT_V2)
        }
        binding.btnCheckSelectApps.setOnClickListener {
            showTargetAppPickerDialog(TargetAppScope.CHECK)
        }
        binding.btnCheckResetApps.setOnClickListener {
            QuickCallStateRepository.setAlarmCategoryTargetAppRule(
                category = AlarmCategory.CHECK,
                targetAllApps = true,
                packages = emptySet(),
                summaryLabel = "모든 앱 (화면 전체)"
            )
            saveFilterPreferences()
            QuickCallAccessibilityService.getInstance()?.onTargetAppsChanged()
        }
        binding.switchCheckFloodGuard.setOnCheckedChangeListener { _, isChecked ->
            if (restoringPrefs) return@setOnCheckedChangeListener
            val cur = QuickCallStateRepository.uiState.value
            QuickCallStateRepository.setCheckFloodLimit(
                enabled = isChecked,
                cooldownMs = cur.checkFloodCooldownMs,
                maxInWindow = cur.checkFloodMaxInWindow
            )
            saveFilterPreferences()
        }
        fun applyCheckFloodPreset(cooldownMs: Long, maxInWin: Int) {
            QuickCallStateRepository.setCheckFloodLimit(
                enabled = true,
                cooldownMs = cooldownMs,
                maxInWindow = maxInWin
            )
            saveFilterPreferences()
        }
        binding.btnCheckFloodStrict.setOnClickListener { applyCheckFloodPreset(4_000L, 1) }
        binding.btnCheckFloodStandard.setOnClickListener { applyCheckFloodPreset(2_500L, 2) }
        binding.btnCheckFloodRelaxed.setOnClickListener { applyCheckFloodPreset(1_200L, 4) }
        binding.btnCheckFloodResetCount.setOnClickListener {
            QuickCallStateRepository.resetCheckFloodBlockedCount()
        }
        binding.btnCheckCooldownSelect.setOnClickListener {
            showCooldownPickerDialog(AlarmCategory.CHECK)
        }
        binding.btnCheckDisplayDurationSelect.setOnClickListener {
            showDisplayDurationPickerDialog("CONFIRM")
        }

        // 3. 소액 퀵 수락 알람 독립 설정
        binding.switchSmallPriceAlarm.setOnCheckedChangeListener { _, isChecked ->
            if (restoringPrefs) return@setOnCheckedChangeListener
            QuickCallStateRepository.setAlarmCategoryEnabled(AlarmCategory.SMALL_PRICE, isChecked)
            saveFilterPreferences()
        }
        binding.btnApplySmallPriceThreshold.setOnClickListener {
            val entered = binding.etSmallPriceThresholdWon.text?.toString()?.toIntOrNull()
            if (entered == null || entered < 100) {
                QuickCallStateRepository.addLog("올바른 소액 기준 금액(100원 이상 숫자)을 입력해 주세요.", isError = true)
                return@setOnClickListener
            }
            QuickCallStateRepository.setSmallPriceThresholdWon(entered)
            KeywordMatcher.resetDeduplication()
            saveFilterPreferences()
        }
        binding.switchSmallPriceSoundEnabled.setOnCheckedChangeListener { _, isChecked ->
            if (restoringPrefs) return@setOnCheckedChangeListener
            QuickCallStateRepository.setAlarmCategorySoundEnabled(AlarmCategory.SMALL_PRICE, isChecked)
            saveFilterPreferences()
        }
        binding.btnSmallPriceSoundPick.setOnClickListener {
            openSoundPickerDialog(AlarmCategory.SMALL_PRICE)
        }
        binding.btnSmallPriceSoundChannel.setOnClickListener {
            openNotificationChannelSettings(QuickCallAccessibilityService.CHANNEL_ID_SMALL_PRICE_ALERT_V2)
        }
        binding.btnSmallPriceSelectApps.setOnClickListener {
            showTargetAppPickerDialog(TargetAppScope.SMALL_PRICE)
        }
        binding.btnSmallPriceResetApps.setOnClickListener {
            QuickCallStateRepository.setAlarmCategoryTargetAppRule(
                category = AlarmCategory.SMALL_PRICE,
                targetAllApps = true,
                packages = emptySet(),
                summaryLabel = "모든 앱 (화면 전체)"
            )
            saveFilterPreferences()
            QuickCallAccessibilityService.getInstance()?.onTargetAppsChanged()
        }
        binding.switchSmallPriceFloodGuard.setOnCheckedChangeListener { _, isChecked ->
            if (restoringPrefs) return@setOnCheckedChangeListener
            val cur = QuickCallStateRepository.uiState.value
            QuickCallStateRepository.setSmallPriceFloodLimit(
                enabled = isChecked,
                cooldownMs = cur.smallPriceFloodCooldownMs,
                maxInWindow = cur.smallPriceFloodMaxInWindow
            )
            saveFilterPreferences()
        }
        fun applySmallFloodPreset(cooldownMs: Long, maxInWin: Int) {
            QuickCallStateRepository.setSmallPriceFloodLimit(
                enabled = true,
                cooldownMs = cooldownMs,
                maxInWindow = maxInWin
            )
            saveFilterPreferences()
        }
        binding.btnSmallFloodStrict.setOnClickListener { applySmallFloodPreset(4_000L, 1) }
        binding.btnSmallFloodStandard.setOnClickListener { applySmallFloodPreset(2_500L, 2) }
        binding.btnSmallFloodRelaxed.setOnClickListener { applySmallFloodPreset(1_200L, 4) }
        binding.btnSmallFloodResetCount.setOnClickListener {
            QuickCallStateRepository.resetSmallPriceFloodBlockedCount()
        }
        binding.btnSmallCooldownSelect.setOnClickListener {
            showCooldownPickerDialog(AlarmCategory.SMALL_PRICE)
        }
        binding.btnSmallDisplayDurationSelect.setOnClickListener {
            showDisplayDurationPickerDialog("SMALL_PRICE")
        }

        // 4. 불확실(저신뢰) 배너 · 표출시간 · 폭주방지
        binding.btnUnverifiedDisplayDurationSelect.setOnClickListener {
            showDisplayDurationPickerDialog("UNVERIFIED")
        }
        binding.switchUnverifiedFloodGuard.setOnCheckedChangeListener { _, isChecked ->
            if (restoringPrefs) return@setOnCheckedChangeListener
            val cur = QuickCallStateRepository.uiState.value
            QuickCallStateRepository.setUnverifiedFloodLimit(
                enabled = isChecked,
                cooldownMs = cur.unverifiedFloodCooldownMs,
                maxInWindow = cur.unverifiedFloodMaxInWindow
            )
            saveFilterPreferences()
        }
        fun applyUnverifiedFloodPreset(cooldownMs: Long, maxInWin: Int) {
            QuickCallStateRepository.setUnverifiedFloodLimit(
                enabled = true,
                cooldownMs = cooldownMs,
                maxInWindow = maxInWin
            )
            saveFilterPreferences()
        }
        binding.btnUnverifiedFloodStrict.setOnClickListener { applyUnverifiedFloodPreset(4_000L, 1) }
        binding.btnUnverifiedFloodStandard.setOnClickListener { applyUnverifiedFloodPreset(3_000L, 1) }
        binding.btnUnverifiedFloodRelaxed.setOnClickListener { applyUnverifiedFloodPreset(1_500L, 3) }
        binding.btnUnverifiedFloodResetCount.setOnClickListener {
            QuickCallStateRepository.resetUnverifiedFloodBlockedCount()
        }

        binding.switchBlacklistEnabled.setOnCheckedChangeListener { _, isChecked ->
            if (restoringPrefs) return@setOnCheckedChangeListener
            val currentKeywords = QuickCallStateRepository.uiState.value.excludedKeywords
            val currentPrice = QuickCallStateRepository.uiState.value.blacklistExceptionPriceWon
            QuickCallStateRepository.setBlacklistRule(
                enabled = isChecked,
                keywords = currentKeywords,
                exceptionPriceWon = currentPrice
            )
            KeywordMatcher.resetDeduplication()
            saveFilterPreferences()
        }

        binding.btnApplyBlacklist.setOnClickListener {
            val text = binding.etExcludedKeywords.text.toString().trim()
            val parsedKeywords = text.split(",", " ", "\n")
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .toSet()
            val price = binding.etBlacklistExceptionPrice.text.toString().toIntOrNull() ?: 25000
            QuickCallStateRepository.setBlacklistRule(
                enabled = binding.switchBlacklistEnabled.isChecked,
                keywords = parsedKeywords,
                exceptionPriceWon = price
            )
            KeywordMatcher.resetDeduplication()
            saveFilterPreferences()
            QuickCallStateRepository.addLog("기피 단어 필터 적용됨: [${parsedKeywords.joinToString(", ")}] (예외 기준: ${PriceParser.formatWon(price)})")
        }

        val presetChips = listOf(
            binding.chipPresetWater to "생수",
            binding.chipPresetCake to "케이크",
            binding.chipPresetFlower to "꽃",
            binding.chipPresetRoom to "원룸",
            binding.chipPresetMart to "마트"
        )
        for ((chip, word) in presetChips) {
            chip.setOnClickListener {
                val currentText = binding.etExcludedKeywords.text.toString().trim()
                val currentSet = currentText.split(",", " ", "\n")
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .toMutableSet()
                currentSet.add(word)
                binding.etExcludedKeywords.setText(currentSet.joinToString(", "))
                binding.btnApplyBlacklist.performClick()
            }
        }

        binding.switchAutoTouch.setOnCheckedChangeListener { _, isChecked ->
            if (restoringPrefs) return@setOnCheckedChangeListener
            if (isChecked && !isAccessibilityEnabled()) {
                restoringPrefs = true
                binding.switchAutoTouch.isChecked = false
                restoringPrefs = false
                QuickCallStateRepository.addLog("자동 수락 터치를 사용하려면 먼저 접근성 설정에서 '퀵콜 매니저'를 켜주세요.", isError = true)
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                return@setOnCheckedChangeListener
            }
            QuickCallStateRepository.setAutoTouchEnabled(isChecked)
            QuickCallAccessibilityService.getInstance()?.onAutoTouchPreferenceChanged(isChecked)
            saveFilterPreferences()
        }

        fun applyBannerMode(mode: AutoTouchBannerMode) {
            QuickCallStateRepository.setAutoTouchBannerMode(mode)
            saveFilterPreferences()
            QuickCallAccessibilityService.getInstance()?.refreshHudFromPreferences()
        }

        binding.btnHudModeStatusBar.setOnClickListener {
            applyBannerMode(AutoTouchBannerMode.STATUS_BAR)
        }
        binding.btnHudModeNotification.setOnClickListener {
            applyBannerMode(AutoTouchBannerMode.NOTIFICATION_ONLY)
        }
        binding.btnHudModeMicro.setOnClickListener {
            applyBannerMode(AutoTouchBannerMode.MICRO_PILL)
        }
        binding.btnHudModeExpanded.setOnClickListener {
            applyBannerMode(AutoTouchBannerMode.EXPANDED)
        }

        binding.switchUrgentFloodGuard.setOnCheckedChangeListener { _, isChecked ->
            if (restoringPrefs) return@setOnCheckedChangeListener
            val cur = QuickCallStateRepository.uiState.value
            QuickCallStateRepository.setUrgentFloodLimit(
                enabled = isChecked,
                cooldownMs = cur.urgentFloodCooldownMs,
                maxInWindow = cur.urgentFloodMaxInWindow
            )
            saveFilterPreferences()
        }

        fun applyFloodPreset(cooldownMs: Long, maxInWin: Int) {
            QuickCallStateRepository.setUrgentFloodLimit(
                enabled = true,
                cooldownMs = cooldownMs,
                maxInWindow = maxInWin
            )
            saveFilterPreferences()
        }

        binding.btnFloodStrict.setOnClickListener { applyFloodPreset(4_000L, 1) }
        binding.btnFloodStandard.setOnClickListener { applyFloodPreset(2_500L, 2) }
        binding.btnFloodRelaxed.setOnClickListener { applyFloodPreset(1_200L, 4) }
        binding.btnFloodResetCount.setOnClickListener {
            QuickCallStateRepository.resetUrgentFloodBlockedCount()
        }

        binding.btnAutoTouchSpeedInstant.setOnClickListener {
            QuickCallStateRepository.setAutoTouchSpeedMode(AutoTouchSpeedMode.INSTANT)
            saveFilterPreferences()
        }
        binding.btnAutoTouchSpeedFast.setOnClickListener {
            QuickCallStateRepository.setAutoTouchSpeedMode(AutoTouchSpeedMode.FAST)
            saveFilterPreferences()
        }
        binding.btnAutoTouchSpeedAverage.setOnClickListener {
            QuickCallStateRepository.setAutoTouchSpeedMode(AutoTouchSpeedMode.AVERAGE)
            saveFilterPreferences()
        }
        binding.btnAutoTouchSpeedSafe.setOnClickListener {
            QuickCallStateRepository.setAutoTouchSpeedMode(AutoTouchSpeedMode.SAFE)
            saveFilterPreferences()
        }
        binding.switchAutoTouchBurst.setOnCheckedChangeListener { _, isChecked ->
            if (restoringPrefs) return@setOnCheckedChangeListener
            val curCount = QuickCallStateRepository.uiState.value.autoTouchBurstCount
            QuickCallStateRepository.setAutoTouchBurst(isChecked, curCount)
            saveFilterPreferences()
        }
        binding.btnBurstCount1.setOnClickListener {
            QuickCallStateRepository.setAutoTouchBurst(QuickCallStateRepository.uiState.value.autoTouchBurstEnabled, 1)
            saveFilterPreferences()
        }
        binding.btnBurstCount2.setOnClickListener {
            QuickCallStateRepository.setAutoTouchBurst(QuickCallStateRepository.uiState.value.autoTouchBurstEnabled, 2)
            saveFilterPreferences()
        }
        binding.btnBurstCount3.setOnClickListener {
            QuickCallStateRepository.setAutoTouchBurst(QuickCallStateRepository.uiState.value.autoTouchBurstEnabled, 3)
            saveFilterPreferences()
        }

        binding.btnOpenNotifListenerSettings.setOnClickListener {
            try {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            } catch (_: Exception) {
                Toast.makeText(this, "설정 > 알림 접근 권한에서 퀵콜 매니저를 허용해 주세요.", Toast.LENGTH_LONG).show()
            }
        }
        binding.btnTestScreenOffAlert.setOnClickListener {
            ScreenOffOrderBridge.launchSampleTest(this)
        }
        binding.switchScreenOffListener.setOnCheckedChangeListener { _, isChecked ->
            if (restoringPrefs) return@setOnCheckedChangeListener
            QuickCallStateRepository.setScreenOffListenerEnabled(isChecked)
            saveFilterPreferences()
        }
        binding.switchScreenOffWake.setOnCheckedChangeListener { _, isChecked ->
            if (restoringPrefs) return@setOnCheckedChangeListener
            QuickCallStateRepository.setScreenOffWakeEnabled(isChecked)
            saveFilterPreferences()
        }
        binding.switchScreenOffSmallPrice.setOnCheckedChangeListener { _, isChecked ->
            if (restoringPrefs) return@setOnCheckedChangeListener
            QuickCallStateRepository.setScreenOffSmallPriceEnabled(isChecked)
            saveFilterPreferences()
        }
        binding.switchScreenOffAutoAcceptAction.setOnCheckedChangeListener { _, isChecked ->
            if (restoringPrefs) return@setOnCheckedChangeListener
            QuickCallStateRepository.setScreenOffAutoAcceptAction(isChecked)
            saveFilterPreferences()
        }
        binding.switchScreenOffAutoOpenOnWake.setOnCheckedChangeListener { _, isChecked ->
            if (restoringPrefs) return@setOnCheckedChangeListener
            QuickCallStateRepository.setScreenOffAutoOpenOnWake(isChecked)
            saveFilterPreferences()
        }
        binding.switchScreenOffUnlockedDirectAccept.setOnCheckedChangeListener { _, isChecked ->
            if (restoringPrefs) return@setOnCheckedChangeListener
            QuickCallStateRepository.setScreenOffUnlockedDirectAccept(isChecked)
            saveFilterPreferences()
        }

        binding.btnSelectTargetApps.setOnClickListener {
            showTargetAppPickerDialog(TargetAppScope.AUTO_TOUCH)
        }

        binding.btnResetAllApps.setOnClickListener {
            QuickCallStateRepository.setTargetAppRule(
                targetAllApps = true,
                packages = emptySet(),
                summaryLabel = "모든 앱 (화면 전체)"
            )
            KeywordMatcher.resetDeduplication()
            saveFilterPreferences()
            QuickCallAccessibilityService.getInstance()?.onTargetAppsChanged()
        }

        val quickTypeChips = listOf(
            binding.chipTypeGeneral to QuickType.GENERAL,
            binding.chipTypeReservation to QuickType.RESERVATION,
            binding.chipTypeExpress to QuickType.EXPRESS,
            binding.chipTypeHalfDay to QuickType.HALF_DAY,
            binding.chipTypeAffiliate to QuickType.AFFILIATE,
            binding.chipTypeBiz to QuickType.BIZ
        )
        for ((chip, type) in quickTypeChips) {
            chip.setOnCheckedChangeListener { _, isChecked ->
                if (restoringPrefs) return@setOnCheckedChangeListener
                QuickCallStateRepository.setQuickTypeEnabled(type, isChecked)
                KeywordMatcher.resetDeduplication()
                saveFilterPreferences()
            }
        }

        binding.chipCargoMicro.setOnCheckedChangeListener { _, isChecked ->
            if (restoringPrefs) return@setOnCheckedChangeListener
            QuickCallStateRepository.setCargoKeywordEnabled("초소형", isChecked)
            KeywordMatcher.resetDeduplication()
            saveFilterPreferences()
        }

        binding.chipCargoSmall.setOnCheckedChangeListener { _, isChecked ->
            if (restoringPrefs) return@setOnCheckedChangeListener
            QuickCallStateRepository.setCargoKeywordEnabled("소형", isChecked)
            KeywordMatcher.resetDeduplication()
            saveFilterPreferences()
        }

        binding.chipCargoMedium.setOnCheckedChangeListener { _, isChecked ->
            if (restoringPrefs) return@setOnCheckedChangeListener
            QuickCallStateRepository.setCargoKeywordEnabled("중형", isChecked)
            KeywordMatcher.resetDeduplication()
            saveFilterPreferences()
        }

        binding.switchPriceFilter.setOnCheckedChangeListener { _, isChecked ->
            if (restoringPrefs) return@setOnCheckedChangeListener
            val entered = binding.etMinPriceWon.text.toString().toIntOrNull()
                ?: QuickCallStateRepository.uiState.value.minPriceWon
            QuickCallStateRepository.setPriceRule(entered, isChecked)
            KeywordMatcher.resetDeduplication()
            saveFilterPreferences()
        }

        binding.btnApplyMinPrice.setOnClickListener {
            val entered = binding.etMinPriceWon.text.toString().toIntOrNull()
            if (entered == null || entered < 0) {
                QuickCallStateRepository.addLog("올바른 최소 금액(숫자)을 입력해 주세요.", isError = true)
                return@setOnClickListener
            }
            QuickCallStateRepository.setPriceRule(entered, binding.switchPriceFilter.isChecked)
            KeywordMatcher.resetDeduplication()
            saveFilterPreferences()
        }

        binding.btnConfirmAndClick.setOnClickListener {
            val detection = QuickCallStateRepository.uiState.value.lastDetection
            val accessibility = QuickCallAccessibilityService.getInstance()
            if (detection == null || !detection.acceptButton.isVerified) {
                QuickCallStateRepository.addLog("수락 버튼이 확인되지 않아 클릭할 수 없습니다.", isError = true)
                return@setOnClickListener
            }
            if (!detection.conditionMatched) {
                QuickCallStateRepository.addLog("선택한 퀵 유형/물품 크기/기피 조건에 맞지 않아 클릭을 차단했습니다.", isError = true)
                return@setOnClickListener
            }
            if (!detection.priceConditionMet) {
                QuickCallStateRepository.addLog("최소 단가 기준에 미달하여 클릭을 차단했습니다.", isError = true)
                return@setOnClickListener
            }
            if (accessibility == null) {
                QuickCallStateRepository.addLog("접근성 서비스가 켜져 있지 않습니다. 접근성 설정에서 활성화해 주세요.", isError = true)
                return@setOnClickListener
            }
            accessibility.performUserConfirmedAcceptClick(detection)
        }

        binding.btnOpenAccessibility.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        binding.btnOpenOverlay.setOnClickListener {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        }

        binding.btnOpenBattery.setOnClickListener {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
        }

        binding.btnClearLogs.setOnClickListener {
            QuickCallStateRepository.clearLogs()
        }

        binding.btnCheckLatestApk.setOnClickListener {
            checkLatestApkUpdate()
        }

        binding.btnDownloadInstallApk.setOnClickListener {
            downloadAndInstallLatestApk()
        }
    }

    private fun initApkUpdaterUi() {
        val (verName, verCode) = ApkUpdater.getInstalledVersionInfo(this)
        binding.tvUpdaterCurrentVersion.text = "현재 설치 버전: v$verName (빌드 코드 $verCode)"
        val savedSource = prefs.getString(ApkUpdater.PREF_KEY_SOURCE_URL, ApkUpdater.DEFAULT_SERVER_URL)
            ?.takeIf { it.isNotBlank() }
            ?: ApkUpdater.DEFAULT_SERVER_URL
        binding.etUpdaterSource.setText(savedSource)
    }

    private fun checkLatestApkUpdate() {
        if (isCheckingUpdate || isDownloadingUpdate) return
        val sourceInput = binding.etUpdaterSource.text?.toString()?.trim().orEmpty()
            .ifBlank { ApkUpdater.DEFAULT_SERVER_URL }
        prefs.edit().putString(ApkUpdater.PREF_KEY_SOURCE_URL, sourceInput).apply()

        val (installedVer, installedCode) = ApkUpdater.getInstalledVersionInfo(this)
        isCheckingUpdate = true
        binding.btnCheckLatestApk.isEnabled = false
        binding.btnDownloadInstallApk.isEnabled = false
        binding.progressApkUpdate.visibility = View.GONE
        binding.tvUpdaterStatus.text = "최신 APK 빌드 정보를 확인하는 중..."

        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                ApkUpdater.checkLatest(sourceInput, installedVer, installedCode)
            }
            isCheckingUpdate = false
            binding.btnCheckLatestApk.isEnabled = true

            when (result) {
                is UpdateCheckResult.Error -> {
                    pendingRemoteApk = null
                    binding.tvUpdaterStatus.text = result.message
                    QuickCallStateRepository.addLog("APK 업데이트 확인 오류: ${result.message}", isError = true)
                }

                is UpdateCheckResult.Success -> {
                    val info = result.info
                    pendingRemoteApk = info
                    val sizeMb = if (info.sizeBytes > 0) {
                        String.format(Locale.US, "%.1f MB", info.sizeBytes / (1024.0 * 1024.0))
                    } else {
                        "크기 미확인"
                    }
                    binding.btnDownloadInstallApk.isEnabled = true
                    binding.btnDownloadInstallApk.text = if (info.isUpdateAvailable) {
                        "v${info.versionName} 설치"
                    } else {
                        "APK 다시 받기"
                    }
                    val statusMsg = buildString {
                        if (info.isUpdateAvailable) {
                            append("신규 빌드 발견: v${info.versionName} (${info.filename} · $sizeMb)")
                        } else {
                            append("원격 APK: v${info.versionName} ($sizeMb) — 현재 v$installedVer 이 최신이거나 같음")
                        }
                        if (info.isPrebuiltOutdated) {
                            append("\n※ 서버 프리빌드 APK는 구버전입니다. GitHub 저장소(owner/repo)를 입력하면 GitHub Actions 최신 APK를 바로 받을 수 있습니다.")
                        }
                        if (info.changelogSummary.isNotBlank()) {
                            append("\n변경 사항: ${info.changelogSummary}")
                        }
                    }
                    binding.tvUpdaterStatus.text = statusMsg
                    QuickCallStateRepository.addLog("원격 APK 확인 완료: v${info.versionName} (${info.filename})")
                }
            }
        }
    }

    private fun downloadAndInstallLatestApk() {
        val info = pendingRemoteApk
        if (info == null) {
            checkLatestApkUpdate()
            return
        }
        if (isDownloadingUpdate) return

        val readyFile = pendingInstallApkFile
        if (readyFile != null && readyFile.exists() && readyFile.name == ApkUpdater.sanitizeFilename(info.filename)) {
            proceedToApkInstall(readyFile, info)
            return
        }

        isDownloadingUpdate = true
        binding.btnCheckLatestApk.isEnabled = false
        binding.btnDownloadInstallApk.isEnabled = false
        binding.progressApkUpdate.visibility = View.VISIBLE
        binding.progressApkUpdate.progress = 0
        binding.tvUpdaterStatus.text = "${info.filename} 다운로드 시작..."

        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                ApkUpdater.downloadApk(applicationContext, info) { pct, loaded, total ->
                    runOnUiThread {
                        binding.progressApkUpdate.progress = pct
                        val loadedMb = String.format(Locale.US, "%.1f", loaded / (1024.0 * 1024.0))
                        val totalMb = if (total > 0) {
                            String.format(Locale.US, "%.1f", total / (1024.0 * 1024.0))
                        } else {
                            "?"
                        }
                        binding.tvUpdaterStatus.text = "다운로드 중 $pct% ($loadedMb / $totalMb MB)"
                    }
                }
            }
            isDownloadingUpdate = false
            binding.btnCheckLatestApk.isEnabled = true
            binding.btnDownloadInstallApk.isEnabled = true

            when (result) {
                is UpdateDownloadResult.Error -> {
                    binding.tvUpdaterStatus.text = result.message
                    QuickCallStateRepository.addLog("APK 다운로드 오류: ${result.message}", isError = true)
                }

                is UpdateDownloadResult.ReadyToInstall -> {
                    pendingInstallApkFile = result.apkFile
                    binding.tvUpdaterStatus.text = "다운로드 및 무결성 확인 완료 — 설치 화면을 엽니다."
                    QuickCallStateRepository.addLog("APK 다운로드 완료: ${result.info.filename}")
                    proceedToApkInstall(result.apkFile, result.info)
                }
            }
        }
    }

    private fun proceedToApkInstall(apkFile: File, info: RemoteApkInfo) {
        if (!ApkUpdater.canInstallPackages(this)) {
            binding.tvUpdaterStatus.text = "APK 직접 설치를 위해 '알 수 없는 앱 설치 허용'을 켜 주세요."
            AlertDialog.Builder(this)
                .setTitle("앱 설치 권한 필요")
                .setMessage("퀵콜 매니저 안에서 최신 APK(${info.filename})를 바로 설치하려면 '이 출처 허용'을 켜야 합니다.")
                .setPositiveButton("설정 열기") { _, _ ->
                    installPermissionLauncher.launch(ApkUpdater.createInstallPermissionIntent(this))
                }
                .setNegativeButton("취소", null)
                .show()
            return
        }
        if (!ApkUpdater.launchApkInstaller(this, apkFile)) {
            binding.tvUpdaterStatus.text = "설치 화면을 열지 못했습니다."
            QuickCallStateRepository.addLog("APK 설치 인텐트 실행 실패", isError = true)
        }
    }

    private fun explainAndStartOcrFlow() {
        val state = QuickCallStateRepository.uiState.value
        val priceNotice = if (state.priceFilterEnabled) {
            "최종 수익/단가 ${PriceParser.formatWon(state.minPriceWon)} 이상 조건"
        } else {
            "단가 제한 없음"
        }
        AlertDialog.Builder(this)
            .setTitle("화면 공유(OCR) 기능 안내 및 시작")
            .setMessage(
                "• 화면 공유(MediaProjection OCR)는 어떤 기능인가요?\n" +
                    "  접근성만으로 글자가 읽히지 않는 이미지형·커스텀 캔버스 오더카드나 지도 위 플로팅 창까지 화면 픽셀을 기기 내 ML Kit OCR로 직접 판독합니다.\n\n" +
                    "• 주요 장점\n" +
                    "  1) 일반 퀵·예약·급송·반나절·제휴·비즈 배지와 크기, $priceNotice 정확 판별\n" +
                    "  2) Y축 행 분리로 퀵/도보/대리 혼입 차단 및 청록색 '수락' 좌표 정밀 탐색\n" +
                    "  3) Z 폴드5 접힘↔펼침·회전 시 화면 해상도 자동 재조정\n\n" +
                    "※ 화면 영상은 외부 서버로 전송되지 않으며, 기기 메모리 내에서만 실시간 분석 후 즉시 폐기됩니다."
            )
            .setPositiveButton("화면 공유 시작") { _, _ ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    requestMediaProjectionPermission()
                }
            }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun requestMediaProjectionPermission() {
        val projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        mediaProjectionLauncher.launch(projectionManager.createScreenCaptureIntent())
    }

    private fun ensureNotificationChannelsRegistered() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        listOf(
            Triple(QuickCallAccessibilityService.CHANNEL_ID_ALERT_V2, getString(R.string.notification_channel_alert), NotificationManager.IMPORTANCE_DEFAULT),
            Triple(QuickCallAccessibilityService.CHANNEL_ID_CHECK_ALERT_V2, getString(R.string.notification_channel_check_alert), NotificationManager.IMPORTANCE_DEFAULT),
            Triple(QuickCallAccessibilityService.CHANNEL_ID_SMALL_PRICE_ALERT_V2, getString(R.string.notification_channel_small_price_alert), NotificationManager.IMPORTANCE_DEFAULT),
            Triple(QuickCallAccessibilityService.CHANNEL_ID_AUTO_TOUCH_HUD, "자동터치 상단 상태바 표시", NotificationManager.IMPORTANCE_LOW)
        ).forEach { (id, name, importance) ->
            val channel = NotificationChannel(id, name, importance).apply {
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                if (id == QuickCallAccessibilityService.CHANNEL_ID_AUTO_TOUCH_HUD) {
                    setSound(null, null)
                    enableVibration(false)
                    setShowBadge(false)
                }
            }
            nm.createNotificationChannel(channel)
        }
        ScreenOffOrderBridge.ensureWakeChannel(this)
    }

    private fun openSoundPickerDialog(category: AlarmCategory) {
        val label = when (category) {
            AlarmCategory.URGENT -> "긴급알람"
            AlarmCategory.CHECK -> "확인알람"
            AlarmCategory.SMALL_PRICE -> "소액 퀵 알람"
        }
        val state = QuickCallStateRepository.uiState.value
        val existingUriStr = when (category) {
            AlarmCategory.URGENT -> state.urgentSoundUri
            AlarmCategory.CHECK -> state.checkSoundUri
            AlarmCategory.SMALL_PRICE -> state.smallPriceSoundUri
        }
        val options = arrayOf(
            "시스템 벨소리·알림음 목록에서 고르기",
            "안드로이드 알림 채널 설정 따르기",
            "무음으로 설정"
        )
        AlertDialog.Builder(this)
            .setTitle("$label 알림음 설정")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> {
                        pendingSoundAlarmCategory = category
                        val pickerIntent = Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
                            putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_NOTIFICATION)
                            putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, "$label 알림음 선택")
                            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, true)
                            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
                            if (!existingUriStr.isNullOrBlank() && existingUriStr != SoundPlayer.SILENT_URI_SENTINEL) {
                                putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, Uri.parse(existingUriStr))
                            }
                        }
                        ringtonePickerLauncher.launch(pickerIntent)
                    }
                    1 -> {
                        QuickCallStateRepository.setAlarmCategorySoundRule(category, null, "시스템 알림 설정 따름")
                        saveFilterPreferences()
                    }
                    2 -> {
                        QuickCallStateRepository.setAlarmCategorySoundRule(category, SoundPlayer.SILENT_URI_SENTINEL, "무음")
                        saveFilterPreferences()
                    }
                }
            }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun dp(v: Float): Int = (resources.displayMetrics.density * v).toInt()

    private fun makePillBg(
        fillColor: Int,
        strokeColor: Int,
        radiusDp: Float = 8f,
        strokeWidthDp: Float = 1f
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = resources.displayMetrics.density * radiusDp
        setColor(fillColor)
        setStroke((resources.displayMetrics.density * strokeWidthDp).toInt().coerceAtLeast(1), strokeColor)
    }

    private fun swatchColorForKey(key: String): Int? = when (key) {
        "red" -> Color.parseColor("#EF4444")
        "amber" -> Color.parseColor("#F59E0B")
        "cyan" -> Color.parseColor("#22D3EE")
        "blue" -> Color.parseColor("#3B82F6")
        "emerald", "green" -> Color.parseColor("#10B981")
        "purple" -> Color.parseColor("#A855F7")
        "white" -> Color.parseColor("#F8FAFC")
        "rb_split" -> Color.parseColor("#EC4899")
        "cycle" -> Color.parseColor("#38BDF8")
        else -> null
    }

    private fun moduleStripColor(pattern: String, index: Int): Int {
        val red = Color.parseColor("#EF4444")
        val blue = Color.parseColor("#3B82F6")
        val amber = Color.parseColor("#F59E0B")
        val cyan = Color.parseColor("#22D3EE")
        val emerald = Color.parseColor("#10B981")
        val white = Color.parseColor("#F8FAFC")
        val purple = Color.parseColor("#A855F7")
        return when (pattern) {
            "police_rb", "police_chase", "lr_split", "lr_full", "double_split" ->
                if (index < 4) red else blue
            "alt_4color" -> when (index % 4) {
                0 -> red
                1 -> amber
                2 -> cyan
                else -> blue
            }
            "localizer" -> if (index == 3 || index == 4) emerald else cyan
            "searchlight", "solid_hold" -> white
            "laser_scan", "tactical_3" -> cyan
            "quad_slam" -> if (index < 2 || index > 5) amber else red
            "center_blast", "edge_in" -> if (index in 2..5) red else amber
            "odd_even" -> if (index % 2 == 0) red else cyan
            "bounce" -> purple
            else -> if (index % 2 == 0) red else amber
        }
    }

    private fun renderOptionGrid(
        container: LinearLayout,
        cols: Int,
        options: List<Pair<String, String>>,
        selectedKey: String,
        activeFillColor: Int,
        activeStrokeColor: Int,
        activeTextColor: Int,
        dotColorFn: ((String) -> Int?)? = null,
        onSelect: (String) -> Unit
    ) {
        container.removeAllViews()
        val inactiveFill = Color.parseColor("#070D19")
        val inactiveStroke = Color.parseColor("#1D2C44")
        val inactiveText = ContextCompat.getColor(this, R.color.qc_text_secondary)
        val gap = dp(4f)
        val rows = options.chunked(cols)
        rows.forEachIndexed { rowIdx, rowItems ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (rowIdx > 0) topMargin = gap
                }
            }
            for (c in 0 until cols) {
                if (c < rowItems.size) {
                    val (key, label) = rowItems[c]
                    val isSelected = key == selectedKey
                    val pill = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER
                        minimumHeight = dp(33f)
                        setPadding(dp(4f), dp(4f), dp(4f), dp(4f))
                        background = makePillBg(
                            fillColor = if (isSelected) activeFillColor else inactiveFill,
                            strokeColor = if (isSelected) activeStrokeColor else inactiveStroke,
                            radiusDp = 7.5f,
                            strokeWidthDp = if (isSelected) 1.5f else 1f
                        )
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                            if (c > 0) marginStart = gap
                        }
                        setOnClickListener { onSelect(key) }
                    }
                    val dotColor = dotColorFn?.invoke(key)
                    if (dotColor != null) {
                        val dot = View(this).apply {
                            background = GradientDrawable().apply {
                                shape = GradientDrawable.OVAL
                                setColor(dotColor)
                                setStroke(dp(0.8f).coerceAtLeast(1), 0x80FFFFFF.toInt())
                            }
                            layoutParams = LinearLayout.LayoutParams(dp(7.5f), dp(7.5f)).apply {
                                marginEnd = dp(4f)
                            }
                        }
                        pill.addView(dot)
                    }
                    val tv = TextView(this).apply {
                        text = label
                        textSize = 10f
                        maxLines = 1
                        includeFontPadding = false
                        letterSpacing = -0.02f
                        ellipsize = TextUtils.TruncateAt.END
                        gravity = Gravity.CENTER
                        setTextColor(if (isSelected) activeTextColor else inactiveText)
                        if (isSelected) setTypeface(typeface, android.graphics.Typeface.BOLD)
                        setAutoSizeTextTypeUniformWithConfiguration(
                            8,
                            11,
                            1,
                            android.util.TypedValue.COMPLEX_UNIT_SP
                        )
                        layoutParams = if (dotColor != null) {
                            LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.WRAP_CONTENT,
                                dp(18f)
                            )
                        } else {
                            LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT,
                                dp(18f)
                            )
                        }
                    }
                    pill.addView(tv)
                    row.addView(pill)
                } else {
                    val spacer = View(this).apply {
                        layoutParams = LinearLayout.LayoutParams(0, 1, 1f).apply {
                            if (c > 0) marginStart = gap
                        }
                    }
                    row.addView(spacer)
                }
            }
            container.addView(row)
        }
    }

    private fun renderBannerRepeatRow(state: QuickCallUiState) {
        val sig = "${state.urgentSoundRepeat}"
        if (lastBannerRepeatSig == sig) return
        lastBannerRepeatSig = sig

        val container = binding.layoutBannerRepeatRow
        container.removeAllViews()
        val activeFill = ContextCompat.getColor(this, R.color.qc_danger_soft)
        val activeStroke = ContextCompat.getColor(this, R.color.qc_urgent_red)
        val inactiveFill = ContextCompat.getColor(this, R.color.qc_surface_muted)
        val inactiveStroke = ContextCompat.getColor(this, R.color.qc_border)
        val inactiveText = ContextCompat.getColor(this, R.color.qc_text_secondary)
        val gap = dp(4f)
        AlertSoundCatalog.REPEAT_OPTIONS.forEachIndexed { idx, (repVal, repLabel) ->
            val selected = state.urgentSoundRepeat == repVal
            val tv = TextView(this).apply {
                text = repLabel
                textSize = 11f
                gravity = Gravity.CENTER
                minimumHeight = dp(32f)
                setPadding(dp(2f), dp(4f), dp(2f), dp(4f))
                setTextColor(if (selected) Color.WHITE else inactiveText)
                if (selected) setTypeface(typeface, android.graphics.Typeface.BOLD)
                background = makePillBg(
                    fillColor = if (selected) activeFill else inactiveFill,
                    strokeColor = if (selected) activeStroke else inactiveStroke,
                    radiusDp = 7f,
                    strokeWidthDp = if (selected) 1.4f else 1f
                )
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx > 0) marginStart = gap
                }
                setOnClickListener {
                    QuickCallStateRepository.setCategorySoundRepeat(AlarmCategory.URGENT, repVal)
                    saveFilterPreferences()
                }
            }
            container.addView(tv)
        }
    }

    private fun formatDurationLabelKo(sec: Int): String = when {
        sec <= 0 -> "0초(끔)"
        sec >= 60 && sec % 60 == 0 -> "${sec / 60}분"
        else -> "${sec}초"
    }

    private fun showCooldownPickerDialog(category: AlarmCategory) {
        val catLabel = when (category) {
            AlarmCategory.URGENT -> "긴급알람"
            AlarmCategory.CHECK -> "확인알람"
            AlarmCategory.SMALL_PRICE -> "소액 퀵 알람"
        }
        val state = QuickCallStateRepository.uiState.value
        val curSec = when (category) {
            AlarmCategory.URGENT -> state.urgentCooldownSeconds
            AlarmCategory.CHECK -> state.checkCooldownSeconds
            AlarmCategory.SMALL_PRICE -> state.smallPriceCooldownSeconds
        }
        val labels = categoryCooldownOptions.map { sec ->
            if (sec == 0) "쿨타임 끔 (0초 · 울림 후 대기 없음)"
            else "${formatDurationLabelKo(sec)} (${sec}초 동안 재알림 억제)"
        }.toTypedArray()
        val checkedIndex = categoryCooldownOptions.indexOf(curSec).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle("$catLabel 쿨타임 설정")
            .setSingleChoiceItems(labels, checkedIndex) { dialog, which ->
                val chosenSec = categoryCooldownOptions[which]
                QuickCallStateRepository.setCategoryCooldownSeconds(category, chosenSec)
                saveFilterPreferences()
                dialog.dismiss()
            }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun showDisplayDurationPickerDialog(targetKind: String) {
        val state = QuickCallStateRepository.uiState.value
        val (title, curSec) = when (targetKind) {
            "CONFIRM" -> "확인 배너 표출 시간" to state.confirmDisplaySeconds
            "SMALL_PRICE" -> "소액 배너 표출 시간" to state.smallPriceDisplaySeconds
            else -> "불확실 배너 표출 시간" to state.unverifiedDisplaySeconds
        }
        val labels = urgentDurationOptions.map { sec ->
            "${formatDurationLabelKo(sec)} (${sec}초 동안 배너 표시)"
        }.toTypedArray()
        val checkedIndex = urgentDurationOptions.indexOf(curSec).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle(title)
            .setSingleChoiceItems(labels, checkedIndex) { dialog, which ->
                val chosenSec = urgentDurationOptions[which]
                when (targetKind) {
                    "CONFIRM" -> QuickCallStateRepository.setConfirmDisplaySeconds(chosenSec)
                    "SMALL_PRICE" -> QuickCallStateRepository.setSmallPriceDisplaySeconds(chosenSec)
                    else -> QuickCallStateRepository.setUnverifiedDisplaySeconds(chosenSec)
                }
                saveFilterPreferences()
                dialog.dismiss()
            }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun renderUrgentDurationGrid(state: QuickCallUiState) {
        val sig = "${state.urgentDisplaySeconds}"
        if (lastUrgentDurationGridSig == sig) return
        lastUrgentDurationGridSig = sig

        val redSoft = ContextCompat.getColor(this, R.color.qc_danger_soft)
        val redStroke = ContextCompat.getColor(this, R.color.qc_urgent_red)
        val options = urgentDurationOptions.map { sec ->
            sec.toString() to formatDurationLabelKo(sec)
        }
        renderOptionGrid(
            container = binding.layoutUrgentDurationGrid,
            cols = 4,
            options = options,
            selectedKey = state.urgentDisplaySeconds.toString(),
            activeFillColor = redSoft,
            activeStrokeColor = redStroke,
            activeTextColor = Color.WHITE
        ) { pickedKey ->
            val pickedSec = pickedKey.toIntOrNull() ?: return@renderOptionGrid
            QuickCallStateRepository.setUrgentDisplaySeconds(pickedSec)
            saveFilterPreferences()
        }
    }

    private fun renderModuleQuickAndTiles(state: QuickCallUiState) {
        val sig = "${state.opticalModuleMask}|${state.opticalPattern}"
        if (lastModuleGridSig == sig) return
        lastModuleGridSig = sig

        val quickMasks = listOf(
            0b11111111 to "전체",
            0b00001111 to "좌4",
            0b11110000 to "우4",
            0b01010101 to "홀수",
            0b10101010 to "짝수"
        )
        val quickRow = binding.layoutModuleQuickRow
        quickRow.removeAllViews()
        val cyanSoft = ContextCompat.getColor(this, R.color.qc_primary_soft)
        val cyan = ContextCompat.getColor(this, R.color.qc_primary)
        val inactiveFill = ContextCompat.getColor(this, R.color.qc_surface_muted)
        val inactiveStroke = ContextCompat.getColor(this, R.color.qc_border)
        val inactiveText = ContextCompat.getColor(this, R.color.qc_text_secondary)
        val gap = dp(4f)
        quickMasks.forEachIndexed { idx, (maskVal, label) ->
            val selected = (state.opticalModuleMask and 0b11111111) == maskVal
            val tv = TextView(this).apply {
                text = label
                textSize = 10.5f
                gravity = Gravity.CENTER
                minimumHeight = dp(30f)
                setTextColor(if (selected) Color.WHITE else inactiveText)
                if (selected) setTypeface(typeface, android.graphics.Typeface.BOLD)
                background = makePillBg(
                    fillColor = if (selected) cyanSoft else inactiveFill,
                    strokeColor = if (selected) cyan else inactiveStroke,
                    radiusDp = 6f,
                    strokeWidthDp = if (selected) 1.3f else 1f
                )
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx > 0) marginStart = gap
                }
                setOnClickListener {
                    QuickCallStateRepository.setOpticalModuleMask(maskVal)
                    saveFilterPreferences()
                }
            }
            quickRow.addView(tv)
        }

        val grid = binding.layoutModuleTilesGrid
        grid.removeAllViews()
        val dimStrip = Color.parseColor("#1E293B")
        for (rowIdx in 0 until 2) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (rowIdx > 0) topMargin = dp(5f)
                }
            }
            for (colIdx in 0 until 4) {
                val modIdx = rowIdx * 4 + colIdx
                val on = ((state.opticalModuleMask shr modIdx) and 1) == 1
                val stripColor = if (on) moduleStripColor(state.opticalPattern, modIdx) else dimStrip
                val tile = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setPadding(dp(4f), dp(6f), dp(4f), dp(5f))
                    background = makePillBg(
                        fillColor = if (on) ContextCompat.getColor(this@MainActivity, R.color.qc_surface_elevated) else inactiveFill,
                        strokeColor = if (on) stripColor else inactiveStroke,
                        radiusDp = 8f,
                        strokeWidthDp = if (on) 1.4f else 1f
                    )
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (colIdx > 0) marginStart = dp(5f)
                    }
                    setOnClickListener {
                        QuickCallStateRepository.toggleOpticalModuleBit(modIdx)
                        saveFilterPreferences()
                    }
                }
                val tvMod = TextView(this).apply {
                    text = "M${modIdx + 1}"
                    textSize = 11.5f
                    gravity = Gravity.CENTER
                    setTextColor(if (on) Color.WHITE else inactiveText)
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                }
                val tvStatus = TextView(this).apply {
                    text = if (on) "ON" else "OFF"
                    textSize = 9.5f
                    gravity = Gravity.CENTER
                    setTextColor(if (on) stripColor else ContextCompat.getColor(this@MainActivity, R.color.qc_text_muted))
                }
                val bar = View(this).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = dp(2f).toFloat()
                        setColor(stripColor)
                    }
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(4f)).apply {
                        topMargin = dp(4f)
                    }
                }
                tile.addView(tvMod)
                tile.addView(tvStatus)
                tile.addView(bar)
                row.addView(tile)
            }
            grid.addView(row)
        }
    }

    private fun renderLensStyleGrid(state: QuickCallUiState) {
        val sig = "${state.opticalLensStyle}|${state.opticalLensColor}"
        if (lastLensStyleGridSig == sig) return
        lastLensStyleGridSig = sig

        val grid = binding.layoutLensStyleGrid
        grid.removeAllViews()
        val activeFill = Color.parseColor("#310B16")
        val activeStroke = Color.parseColor("#FF3B4E")
        val inactiveFill = Color.parseColor("#070D19")
        val inactiveStroke = Color.parseColor("#1D2C44")
        val inactiveText = ContextCompat.getColor(this, R.color.qc_text_secondary)
        val tint = swatchColorForKey(state.opticalLensColor) ?: Color.parseColor("#FB7185")
        val gap = dp(4f)

        BannerSpecRenderer.OpticalCatalog.LENS_STYLES.chunked(4).forEachIndexed { rowIdx, rowItems ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (rowIdx > 0) topMargin = gap
                }
            }
            rowItems.forEachIndexed { colIdx, (key, label) ->
                val selected = key == state.opticalLensStyle
                val tile = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setPadding(dp(2f), dp(6f), dp(2f), dp(5f))
                    background = makePillBg(
                        fillColor = if (selected) activeFill else inactiveFill,
                        strokeColor = if (selected) activeStroke else inactiveStroke,
                        radiusDp = 8f,
                        strokeWidthDp = if (selected) 1.55f else 1f
                    )
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (colIdx > 0) marginStart = gap
                    }
                    setOnClickListener {
                        QuickCallStateRepository.setOpticalLensStyle(key)
                        saveFilterPreferences()
                    }
                }
                val icon = OpticalLensIconView(this).apply {
                    setLens(key, if (selected) Color.WHITE else tint)
                    layoutParams = LinearLayout.LayoutParams(dp(22f), dp(22f))
                }
                val tv = TextView(this).apply {
                    text = label
                    textSize = 9.2f
                    maxLines = 1
                    includeFontPadding = false
                    letterSpacing = -0.02f
                    ellipsize = TextUtils.TruncateAt.END
                    gravity = Gravity.CENTER
                    setTextColor(if (selected) Color.WHITE else inactiveText)
                    if (selected) setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setAutoSizeTextTypeUniformWithConfiguration(
                        7,
                        10,
                        1,
                        android.util.TypedValue.COMPLEX_UNIT_SP
                    )
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        dp(15f)
                    ).apply {
                        topMargin = dp(3f)
                    }
                }
                tile.addView(icon)
                tile.addView(tv)
                row.addView(tile)
            }
            grid.addView(row)
        }
    }

    private fun renderSound40Center(state: QuickCallUiState) {
        fun shortSoundLabel(idx: Int): String =
            AlertSoundCatalog.findById(idx)?.name ?: "시스템 기본"

        binding.btnSoundTargetUrgent.text = "긴급 알림음\n${shortSoundLabel(state.urgentSoundIndex)}"
        binding.btnSoundTargetConfirm.text = "확인 알림음\n${shortSoundLabel(state.confirmSoundIndex)}"
        binding.btnSoundTargetSmall.text = "소액 알림음\n${shortSoundLabel(state.smallSoundIndex)}"

        styleTabButton(
            binding.btnSoundTargetUrgent,
            activeSoundTarget == AlarmCategory.URGENT,
            ContextCompat.getColor(this, R.color.qc_danger_soft),
            ContextCompat.getColor(this, R.color.qc_urgent_red)
        )
        styleTabButton(
            binding.btnSoundTargetConfirm,
            activeSoundTarget == AlarmCategory.CHECK,
            ContextCompat.getColor(this, R.color.qc_primary_soft),
            ContextCompat.getColor(this, R.color.qc_primary)
        )
        styleTabButton(
            binding.btnSoundTargetSmall,
            activeSoundTarget == AlarmCategory.SMALL_PRICE,
            ContextCompat.getColor(this, R.color.qc_teal_soft),
            ContextCompat.getColor(this, R.color.qc_teal)
        )

        val (currentSoundId, currentRepeat) = when (activeSoundTarget) {
            AlarmCategory.URGENT -> state.urgentSoundIndex to state.urgentSoundRepeat
            AlarmCategory.CHECK -> state.confirmSoundIndex to state.confirmSoundRepeat
            AlarmCategory.SMALL_PRICE -> state.smallSoundIndex to state.smallSoundRepeat
        }
        val targetLabel = when (activeSoundTarget) {
            AlarmCategory.URGENT -> "긴급 알림음"
            AlarmCategory.CHECK -> "확인 알림음"
            AlarmCategory.SMALL_PRICE -> "소액 알림음"
        }
        binding.tvSoundRepeatLabel.text = "반복 횟수 ($targetLabel · 현재 ${AlertSoundCatalog.repeatLabel(currentRepeat)})"

        val sig = "$activeSoundTarget|$activeSoundCat|$currentSoundId|$currentRepeat"
        if (lastSoundGridSig == sig) return
        lastSoundGridSig = sig

        val accentFill = when (activeSoundTarget) {
            AlarmCategory.URGENT -> ContextCompat.getColor(this, R.color.qc_danger_soft)
            AlarmCategory.CHECK -> ContextCompat.getColor(this, R.color.qc_primary_soft)
            AlarmCategory.SMALL_PRICE -> ContextCompat.getColor(this, R.color.qc_teal_soft)
        }
        val accentStroke = when (activeSoundTarget) {
            AlarmCategory.URGENT -> ContextCompat.getColor(this, R.color.qc_urgent_red)
            AlarmCategory.CHECK -> ContextCompat.getColor(this, R.color.qc_primary)
            AlarmCategory.SMALL_PRICE -> ContextCompat.getColor(this, R.color.qc_teal)
        }
        val inactiveFill = ContextCompat.getColor(this, R.color.qc_surface_muted)
        val inactiveStroke = ContextCompat.getColor(this, R.color.qc_border)
        val inactiveText = ContextCompat.getColor(this, R.color.qc_text_secondary)
        val mutedText = ContextCompat.getColor(this, R.color.qc_text_muted)

        // Category tabs (-1: 시스템, 0: 전자10, 1: 더블10, 2: 단타10, 3: 프리10)
        val catTabs = listOf(
            -1 to "기본",
            0 to "전자10",
            1 to "더블10",
            2 to "단타10",
            3 to "프리10"
        )
        val catContainer = binding.layoutSoundCatTabs
        catContainer.removeAllViews()
        val catRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        catTabs.forEachIndexed { idx, (catId, label) ->
            val selected = activeSoundCat == catId
            val tv = TextView(this).apply {
                text = label
                textSize = 10.5f
                gravity = Gravity.CENTER
                minimumHeight = dp(32f)
                setTextColor(if (selected) Color.WHITE else inactiveText)
                if (selected) setTypeface(typeface, android.graphics.Typeface.BOLD)
                background = makePillBg(
                    fillColor = if (selected) accentFill else inactiveFill,
                    strokeColor = if (selected) accentStroke else inactiveStroke,
                    radiusDp = 7f,
                    strokeWidthDp = if (selected) 1.4f else 1f
                )
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx > 0) marginStart = dp(4f)
                }
                setOnClickListener {
                    activeSoundCat = catId
                    lastSoundGridSig = null
                    renderSound40Center(QuickCallStateRepository.uiState.value)
                }
            }
            catRow.addView(tv)
        }
        catContainer.addView(catRow)

        // 2-column sound cards grid
        val cardsGrid = binding.layoutSoundCardsGrid
        cardsGrid.removeAllViews()
        if (activeSoundCat == -1) {
            val selected = currentSoundId == AlertSoundCatalog.SYSTEM_DEFAULT_ID
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
                background = makePillBg(
                    fillColor = if (selected) accentFill else inactiveFill,
                    strokeColor = if (selected) accentStroke else inactiveStroke,
                    radiusDp = 8f,
                    strokeWidthDp = if (selected) 1.5f else 1f
                )
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                setOnClickListener {
                    SoundPlayer.stopPreviewSound()
                    QuickCallStateRepository.setCategorySoundIndex(activeSoundTarget, AlertSoundCatalog.SYSTEM_DEFAULT_ID, currentRepeat)
                    saveFilterPreferences()
                }
            }
            card.addView(TextView(this).apply {
                text = "시스템 기본 알림음 (안드로이드 기본 채널)"
                textSize = 12f
                setTextColor(if (selected) Color.WHITE else inactiveText)
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            })
            card.addView(TextView(this).apply {
                text = "기기 설정의 기본 알림 사운드 사용"
                textSize = 10.5f
                setTextColor(mutedText)
            })
            cardsGrid.addView(card)
        } else {
            val catSounds = AlertSoundCatalog.SOUNDS.filter { it.categoryIndex == activeSoundCat }
            catSounds.chunked(2).forEachIndexed { rowIdx, pair ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        if (rowIdx > 0) topMargin = dp(5f)
                    }
                }
                pair.forEachIndexed { colIdx, spec ->
                    val selected = spec.id == currentSoundId
                    val card = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(9f), dp(7f), dp(9f), dp(7f))
                        background = makePillBg(
                            fillColor = if (selected) accentFill else inactiveFill,
                            strokeColor = if (selected) accentStroke else inactiveStroke,
                            radiusDp = 8f,
                            strokeWidthDp = if (selected) 1.5f else 1f
                        )
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                            if (colIdx > 0) marginStart = dp(5f)
                        }
                        setOnClickListener {
                            QuickCallStateRepository.setCategorySoundIndex(activeSoundTarget, spec.id, currentRepeat)
                            saveFilterPreferences()
                            SoundPlayer.previewAlertSound(applicationContext, spec.id, 1)
                        }
                    }
                    card.addView(TextView(this).apply {
                        text = "#${String.format(Locale.US, "%02d", spec.number)} · ${spec.name}"
                        textSize = 11f
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        setTextColor(if (selected) Color.WHITE else ContextCompat.getColor(this@MainActivity, R.color.qc_text_primary))
                        if (selected) setTypeface(typeface, android.graphics.Typeface.BOLD)
                    })
                    card.addView(TextView(this).apply {
                        val secStr = String.format(Locale.US, "%.2fs", spec.durationMs / 1000.0)
                        text = "$secStr · ${spec.peakFreqHz}Hz"
                        textSize = 9.5f
                        setTextColor(if (selected) accentStroke else mutedText)
                    })
                    row.addView(card)
                }
                cardsGrid.addView(row)
            }
        }

        // Repeat buttons grid (6 options)
        val repGrid = binding.layoutSoundRepeatGrid
        repGrid.removeAllViews()
        AlertSoundCatalog.REPEAT_OPTIONS.forEachIndexed { idx, (repVal, repLabel) ->
            val selected = currentRepeat == repVal
            val tv = TextView(this).apply {
                text = repLabel
                textSize = 11f
                gravity = Gravity.CENTER
                minimumHeight = dp(32f)
                setTextColor(if (selected) Color.WHITE else inactiveText)
                if (selected) setTypeface(typeface, android.graphics.Typeface.BOLD)
                background = makePillBg(
                    fillColor = if (selected) accentFill else inactiveFill,
                    strokeColor = if (selected) accentStroke else inactiveStroke,
                    radiusDp = 7f,
                    strokeWidthDp = if (selected) 1.4f else 1f
                )
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx > 0) marginStart = dp(4f)
                }
                setOnClickListener {
                    QuickCallStateRepository.setCategorySoundRepeat(activeSoundTarget, repVal)
                    saveFilterPreferences()
                }
            }
            repGrid.addView(tv)
        }
    }

    private fun openNotificationChannelSettings(channelId: String) {
        ensureNotificationChannelsRegistered()
        try {
            val intent = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                putExtra(Settings.EXTRA_CHANNEL_ID, channelId)
            }
            startActivity(intent)
        } catch (_: Exception) {
            try {
                val fallback = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                    putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                }
                startActivity(fallback)
            } catch (_: Exception) {
            }
        }
    }

    private fun showTargetAppPickerDialog(scope: TargetAppScope) {
        val pm = packageManager
        val launchIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(launchIntent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(launchIntent, 0)
        }

        val priorityKeywords = listOf("카카오", "픽커", "배민", "쿠팡", "퀵", "부릉", "바로고", "로지", "kakao", "picker", "baemin", "coupang")
        val appEntries = resolved
            .mapNotNull { info ->
                val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                if (pkg == packageName) return@mapNotNull null
                val label = info.loadLabel(pm).toString().trim().ifEmpty { pkg }
                pkg to label
            }
            .distinctBy { it.first }
            .sortedWith(
                compareByDescending<Pair<String, String>> { (pkg, label) ->
                    val hay = "$label $pkg".lowercase(Locale.KOREA)
                    priorityKeywords.any { hay.contains(it) }
                }.thenBy { it.second.lowercase(Locale.KOREA) }
            )

        if (appEntries.isEmpty()) {
            QuickCallStateRepository.addLog("설치된 앱 목록을 불러올 수 없어 전체 앱 모드를 유지합니다.", isError = true)
            return
        }

        val currentState = QuickCallStateRepository.uiState.value
        val (dialogTitle, currentlyAll, currentPkgs) = when (scope) {
            TargetAppScope.AUTO_TOUCH -> Triple("접근성 자동 터치 적용 앱 선택", currentState.targetAllApps, currentState.targetAppPackages)
            TargetAppScope.URGENT -> Triple("긴급알람 적용 앱 선택", currentState.urgentTargetAllApps, currentState.urgentTargetAppPackages)
            TargetAppScope.CHECK -> Triple("확인알람 적용 앱 선택", currentState.checkTargetAllApps, currentState.checkTargetAppPackages)
            TargetAppScope.SMALL_PRICE -> Triple("소액 퀵 알람 적용 앱 선택", currentState.smallPriceTargetAllApps, currentState.smallPriceTargetAppPackages)
        }

        val displayItems = appEntries.map { (pkg, label) -> "$label\n($pkg)" }.toTypedArray()
        val checkedItems = BooleanArray(appEntries.size) { index ->
            !currentlyAll && currentPkgs.contains(appEntries[index].first)
        }

        fun applyScopeRule(allApps: Boolean, pkgs: Set<String>, summary: String) {
            when (scope) {
                TargetAppScope.AUTO_TOUCH -> QuickCallStateRepository.setTargetAppRule(allApps, pkgs, summary)
                TargetAppScope.URGENT -> QuickCallStateRepository.setAlarmCategoryTargetAppRule(AlarmCategory.URGENT, allApps, pkgs, summary)
                TargetAppScope.CHECK -> QuickCallStateRepository.setAlarmCategoryTargetAppRule(AlarmCategory.CHECK, allApps, pkgs, summary)
                TargetAppScope.SMALL_PRICE -> QuickCallStateRepository.setAlarmCategoryTargetAppRule(AlarmCategory.SMALL_PRICE, allApps, pkgs, summary)
            }
            KeywordMatcher.resetDeduplication()
            saveFilterPreferences()
            QuickCallAccessibilityService.getInstance()?.onTargetAppsChanged()
        }

        AlertDialog.Builder(this)
            .setTitle(dialogTitle)
            .setMultiChoiceItems(displayItems, checkedItems) { _, which, isChecked ->
                checkedItems[which] = isChecked
            }
            .setPositiveButton("선택 앱에만 적용") { _, _ ->
                val chosenPairs = appEntries.filterIndexed { idx, _ -> checkedItems[idx] }
                if (chosenPairs.isEmpty()) {
                    applyScopeRule(true, emptySet(), "모든 앱 (화면 전체)")
                } else {
                    val chosenPkgs = chosenPairs.map { it.first }.toSet()
                    val firstLabel = chosenPairs.first().second
                    val summary = if (chosenPairs.size == 1) {
                        firstLabel
                    } else {
                        "$firstLabel 외 ${chosenPairs.size - 1}개"
                    }
                    applyScopeRule(false, chosenPkgs, summary)
                }
            }
            .setNeutralButton("전체 앱 허용") { _, _ ->
                applyScopeRule(true, emptySet(), "모든 앱 (화면 전체)")
            }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun observeUiState() {
        lifecycleScope.launch {
            QuickCallStateRepository.uiState.collectLatest { state ->
                renderUiState(state)
            }
        }
    }

    private fun renderUiState(state: QuickCallUiState) {
        binding.tvAppVersionBadge.text = "v${QuickCallStateRepository.APP_VERSION}"
        binding.tvVersionChangelog.text =
            "v${QuickCallStateRepository.APP_VERSION} 기록: ${QuickCallStateRepository.VERSION_CHANGELOG_INLINE}"
        binding.tvDeviceScreenInfo.text = "현재 폴드5 화면: ${state.displayGeometry.summaryKorean()}"

        val runLabel = when {
            state.runState == OcrRunState.RUNNING -> "화면 공유 OCR 실행 중"
            state.runState == OcrRunState.PAUSED -> "OCR 일시정지됨"
            state.autoTouchEnabled && state.accessibilityConnected -> "접근성 단독 자동 인식 작동 중 (화면 공유 불필요)"
            state.autoTouchEnabled -> "접근성 연결 대기 중"
            else -> "정지됨"
        }
        binding.tvKeywordStatus.text = "인식 상태: $runLabel"

        binding.btnStartOcr.isEnabled = state.runState != OcrRunState.RUNNING
        binding.btnPauseOcr.isEnabled = state.runState == OcrRunState.RUNNING
        binding.btnStopOcr.isEnabled = state.runState != OcrRunState.IDLE

        if (binding.switchAlarmEnabled.isChecked != state.alarmEnabled) {
            restoringPrefs = true
            binding.switchAlarmEnabled.isChecked = state.alarmEnabled
            restoringPrefs = false
        }
        binding.tvAlarmStatus.text = if (state.alarmEnabled) {
            "접근성·팝업 알람 켜짐"
        } else {
            "접근성·팝업 알람 꺼짐"
        }

        if (binding.switchOcrAlarm.isChecked != state.ocrAlarmEnabled) {
            restoringPrefs = true
            binding.switchOcrAlarm.isChecked = state.ocrAlarmEnabled
            restoringPrefs = false
        }
        binding.tvOcrAlarmStatus.text = if (state.ocrAlarmEnabled) {
            "OCR 화면 인식 알람 켜짐"
        } else {
            "OCR 화면 인식 알람 꺼짐"
        }

        // 1. 긴급알람
        if (binding.switchUrgentAlarmEnabled.isChecked != state.urgentAlarmEnabled) {
            restoringPrefs = true
            binding.switchUrgentAlarmEnabled.isChecked = state.urgentAlarmEnabled
            restoringPrefs = false
        }
        val urgentMinText = if (state.priceFilterEnabled) {
            "${PriceParser.formatWon(state.minPriceWon)}+"
        } else {
            "단가제한 끔"
        }
        binding.tvUrgentAlarmTitle.text = "1. 긴급알람 ($urgentMinText / 3조건)"
        binding.tvUrgentAlarmStatus.text = if (state.urgentAlarmEnabled) {
            "긴급알람 켜짐 ($urgentMinText 또는 단가포함 3조건 충족 시 오더별 1회)"
        } else {
            "긴급알람 꺼짐 (확인알람·소액알람과 별개로 중단됨)"
        }
        if (binding.switchUrgentSoundEnabled.isChecked != state.urgentSoundEnabled) {
            restoringPrefs = true
            binding.switchUrgentSoundEnabled.isChecked = state.urgentSoundEnabled
            restoringPrefs = false
        }
        binding.tvUrgentSoundSummary.text = if (state.urgentSoundEnabled) {
            "긴급 알림음: ${state.urgentSoundTitle}"
        } else {
            "긴급 알림음: 꺼짐 (무음 · 배너만 표시)"
        }
        binding.tvUrgentTargetApps.text = "긴급알람 적용 앱: ${state.urgentTargetAppSummary}"
        binding.btnUrgentResetApps.isEnabled = !state.urgentTargetAllApps

        val urgentCdShort = if (state.urgentCooldownSeconds <= 0) "끔" else formatDurationLabelKo(state.urgentCooldownSeconds)
        binding.tvUrgentCooldownValue.text = if (state.urgentCooldownSeconds <= 0) {
            "현재: 쿨타임 끔 (울린 후 즉시 재알림 허용)"
        } else {
            "현재: ${formatDurationLabelKo(state.urgentCooldownSeconds)} (${state.urgentCooldownSeconds}초간 긴급알림 억제)"
        }
        binding.btnUrgentCooldownSelect.text = "$urgentCdShort 변경"

        // 1-B. 긴급 경보 스타일·연출·표시 시간·광학 LED 바·알림음40·딥러닝 상태 렌더
        val redSoft = ContextCompat.getColor(this, R.color.qc_danger_soft)
        val redStroke = ContextCompat.getColor(this, R.color.qc_urgent_red)
        val cyanSoft = ContextCompat.getColor(this, R.color.qc_primary_soft)
        val cyanStroke = ContextCompat.getColor(this, R.color.qc_primary)

        binding.tvUrgentCenterStatus.text =
            "경보 대기 중 · 쿨타임 $urgentCdShort · 반복 ${AlertSoundCatalog.repeatLabel(state.urgentSoundRepeat)} · 시뮬레이터 1:1"
        binding.tvUrgentStyleSummary.text = "긴급 경보 디자인: ${state.urgentAlertStyle.labelKo}"
        styleTabButton(binding.btnUrgentStylePremium, state.urgentAlertStyle == UrgentAlertStyle.PREMIUM_HUD, redSoft, redStroke)
        styleTabButton(binding.btnUrgentStyleRedAlert, state.urgentAlertStyle == UrgentAlertStyle.RED_ALERT_CARD, redSoft, redStroke)

        binding.tvBannerRepeatSoundName.text =
            "${AlertSoundCatalog.displayName(state.urgentSoundIndex)} (${AlertSoundCatalog.repeatLabel(state.urgentSoundRepeat)})"
        renderBannerRepeatRow(state)

        if (binding.switchUrgentIntroEnabled.isChecked != state.urgentIntroEnabled) {
            restoringPrefs = true
            binding.switchUrgentIntroEnabled.isChecked = state.urgentIntroEnabled
            restoringPrefs = false
        }
        if (binding.switchUrgentScreenBandEnabled.isChecked != state.urgentScreenBandEnabled) {
            restoringPrefs = true
            binding.switchUrgentScreenBandEnabled.isChecked = state.urgentScreenBandEnabled
            restoringPrefs = false
        }
        val glowPct = (state.urgentBandGlow * 100f).toInt().coerceIn(20, 100)
        binding.tvUrgentGlowLabel.text = "경보 띠 밝기: ${glowPct}%"
        val targetProg = (glowPct - 20).coerceIn(0, 80)
        if (binding.seekUrgentBandGlow.progress != targetProg) {
            restoringPrefs = true
            binding.seekUrgentBandGlow.progress = targetProg
            restoringPrefs = false
        }
        val durLabel = if (state.urgentDisplaySeconds >= 60 && state.urgentDisplaySeconds % 60 == 0) {
            "${state.urgentDisplaySeconds / 60}분(${state.urgentDisplaySeconds}초)"
        } else {
            "${state.urgentDisplaySeconds}초"
        }
        binding.tvUrgentDurationLabel.text = "긴급 배너 표출 시간: $durLabel · 다중 배너도 준수 · 순차 종료"
        renderUrgentDurationGrid(state)
        if (binding.switchUrgentKeepAfterAccept.isChecked != state.urgentKeepBannerAfterAccept) {
            restoringPrefs = true
            binding.switchUrgentKeepAfterAccept.isChecked = state.urgentKeepBannerAfterAccept
            restoringPrefs = false
        }
        binding.tvUrgentKeepAfterAcceptHint.text = if (state.urgentKeepBannerAfterAccept) {
            "유지 ON · 수락 완료 후에도 ${durLabel}까지 배너 노출 후 자동 종료 (탭 시 즉시 닫힘)"
        } else {
            "즉시 닫힘 OFF · 자동수락·배정 완료 시 긴급 배너 즉시 닫힘"
        }
        binding.btnUrgentCooldownCycle.text = "긴급 쿨타임: $urgentCdShort (울린 후 재울림 억제 · 탭하여 변경)"
        styleTabButton(binding.btnUrgentCooldownCycle, state.urgentCooldownSeconds > 0, cyanSoft, cyanStroke)

        if (binding.switchUrgentCalmMode.isChecked != state.urgentCalmMode) {
            restoringPrefs = true
            binding.switchUrgentCalmMode.isChecked = state.urgentCalmMode
            restoringPrefs = false
        }
        if (binding.switchOpticalBarEnabled.isChecked != state.opticalBarEnabled) {
            restoringPrefs = true
            binding.switchOpticalBarEnabled.isChecked = state.opticalBarEnabled
            restoringPrefs = false
        }
        if (binding.switchOpticalHazardStripe.isChecked != state.opticalHazardStripe) {
            restoringPrefs = true
            binding.switchOpticalHazardStripe.isChecked = state.opticalHazardStripe
            restoringPrefs = false
        }
        styleTabButton(binding.btnOptSteadyAll, state.opticalPreset == "steady_all", cyanSoft, cyanStroke)
        styleTabButton(binding.btnOptPoliceRb, state.opticalPreset == "police_rb", redSoft, redStroke)
        styleTabButton(binding.btnOptLocalizer, state.opticalPreset == "localizer", cyanSoft, cyanStroke)
        styleTabButton(binding.btnOptSearchlight, state.opticalPreset == "searchlight", cyanSoft, cyanStroke)
        styleTabButton(binding.btnOptFourHazard, state.opticalPreset == "four_hazard", redSoft, redStroke)
        styleTabButton(binding.btnOptLaserScan, state.opticalPreset == "laser_scan", cyanSoft, cyanStroke)

        var activeModCount = 0
        for (idx in 0 until 8) {
            if (((state.opticalModuleMask shr idx) and 1) == 1) activeModCount++
        }
        binding.tvOpticalMaskLabel.text = "8모듈 개별 빛 ON/OFF (${activeModCount}/8 활성)"
        renderModuleQuickAndTiles(state)

        val patternLabel = BannerSpecRenderer.OpticalCatalog.labelOf(BannerSpecRenderer.OpticalCatalog.PATTERNS, state.opticalPattern)
        val lensStyleLabel = BannerSpecRenderer.OpticalCatalog.labelOf(BannerSpecRenderer.OpticalCatalog.LENS_STYLES, state.opticalLensStyle)

        if (lastSpeedGridSig != state.opticalStrobeSpeed) {
            lastSpeedGridSig = state.opticalStrobeSpeed
            renderOptionGrid(
                container = binding.layoutSpeedGrid,
                cols = 4,
                options = BannerSpecRenderer.OpticalCatalog.SPEEDS,
                selectedKey = state.opticalStrobeSpeed,
                activeFillColor = cyanSoft,
                activeStrokeColor = cyanStroke,
                activeTextColor = Color.WHITE
            ) {
                QuickCallStateRepository.setOpticalStrobeSpeed(it)
                saveFilterPreferences()
            }
        }
        if (lastPatternGridSig != state.opticalPattern) {
            lastPatternGridSig = state.opticalPattern
            renderOptionGrid(
                container = binding.layoutPatternGrid,
                cols = 3,
                options = BannerSpecRenderer.OpticalCatalog.PATTERNS,
                selectedKey = state.opticalPattern,
                activeFillColor = cyanSoft,
                activeStrokeColor = cyanStroke,
                activeTextColor = Color.WHITE
            ) {
                QuickCallStateRepository.setOpticalPattern(it)
                saveFilterPreferences()
            }
        }
        if (lastFrameModeGridSig != state.opticalFrameMode) {
            lastFrameModeGridSig = state.opticalFrameMode
            renderOptionGrid(
                container = binding.layoutFrameModeGrid,
                cols = 2,
                options = BannerSpecRenderer.OpticalCatalog.FRAME_MODES,
                selectedKey = state.opticalFrameMode,
                activeFillColor = redSoft,
                activeStrokeColor = redStroke,
                activeTextColor = Color.WHITE
            ) {
                QuickCallStateRepository.setOpticalFrameMode(it)
                saveFilterPreferences()
            }
        }
        if (lastFrameColorGridSig != state.opticalFrameColor) {
            lastFrameColorGridSig = state.opticalFrameColor
            renderOptionGrid(
                container = binding.layoutFrameColorGrid,
                cols = 3,
                options = BannerSpecRenderer.OpticalCatalog.FRAME_COLORS,
                selectedKey = state.opticalFrameColor,
                activeFillColor = redSoft,
                activeStrokeColor = redStroke,
                activeTextColor = Color.WHITE,
                dotColorFn = ::swatchColorForKey
            ) {
                QuickCallStateRepository.setOpticalFrameColor(it)
                saveFilterPreferences()
            }
        }

        if (binding.switchOpticalLensEnabled.isChecked != state.opticalLensEnabled) {
            restoringPrefs = true
            binding.switchOpticalLensEnabled.isChecked = state.opticalLensEnabled
            restoringPrefs = false
        }
        renderLensStyleGrid(state)

        if (lastLensStrobeGridSig != state.opticalLensStrobe) {
            lastLensStrobeGridSig = state.opticalLensStrobe
            renderOptionGrid(
                container = binding.layoutLensStrobeGrid,
                cols = 3,
                options = BannerSpecRenderer.OpticalCatalog.LENS_STROBES,
                selectedKey = state.opticalLensStrobe,
                activeFillColor = cyanSoft,
                activeStrokeColor = cyanStroke,
                activeTextColor = Color.WHITE
            ) {
                QuickCallStateRepository.setOpticalLensStrobe(it)
                saveFilterPreferences()
            }
        }
        if (lastLensColorGridSig != state.opticalLensColor) {
            lastLensColorGridSig = state.opticalLensColor
            renderOptionGrid(
                container = binding.layoutLensColorGrid,
                cols = 4,
                options = BannerSpecRenderer.OpticalCatalog.LENS_COLORS,
                selectedKey = state.opticalLensColor,
                activeFillColor = cyanSoft,
                activeStrokeColor = cyanStroke,
                activeTextColor = Color.WHITE,
                dotColorFn = ::swatchColorForKey
            ) {
                QuickCallStateRepository.setOpticalLensColor(it)
                saveFilterPreferences()
            }
        }
        if (lastCellFillGridSig != state.opticalCellFillMode) {
            lastCellFillGridSig = state.opticalCellFillMode
            renderOptionGrid(
                container = binding.layoutCellFillGrid,
                cols = 3,
                options = BannerSpecRenderer.OpticalCatalog.CELL_FILLS,
                selectedKey = state.opticalCellFillMode,
                activeFillColor = redSoft,
                activeStrokeColor = redStroke,
                activeTextColor = Color.WHITE
            ) {
                QuickCallStateRepository.setOpticalCellFillMode(it)
                saveFilterPreferences()
            }
        }
        if (lastDotMatrixGridSig != state.opticalDotMatrix) {
            lastDotMatrixGridSig = state.opticalDotMatrix
            renderOptionGrid(
                container = binding.layoutDotMatrixGrid,
                cols = 3,
                options = BannerSpecRenderer.OpticalCatalog.DOT_MODES,
                selectedKey = state.opticalDotMatrix,
                activeFillColor = redSoft,
                activeStrokeColor = redStroke,
                activeTextColor = Color.WHITE
            ) {
                QuickCallStateRepository.setOpticalDotMatrix(it)
                saveFilterPreferences()
            }
        }

        binding.tvOptBrightLabel.text = "알갱이 레이저 광도 (주 발광 강도): ${state.opticalBrightnessPct}%"
        val brightProg = (state.opticalBrightnessPct - 50).coerceIn(0, 150)
        if (binding.seekOptBrightness.progress != brightProg) {
            restoringPrefs = true
            binding.seekOptBrightness.progress = brightProg
            restoringPrefs = false
        }
        binding.tvOptGlowLabel.text = "빛 번짐 (주변 코로나): ${state.opticalGlowPct}%"
        val optGlowProg = (state.opticalGlowPct - 60).coerceIn(0, 160)
        if (binding.seekOptGlow.progress != optGlowProg) {
            restoringPrefs = true
            binding.seekOptGlow.progress = optGlowProg
            restoringPrefs = false
        }
        binding.tvOptSatLabel.text = "색 채도 보정 (원색 선명도): ${state.opticalSaturationPct}%"
        val satProg = (state.opticalSaturationPct - 100).coerceIn(0, 100)
        if (binding.seekOptSaturation.progress != satProg) {
            restoringPrefs = true
            binding.seekOptSaturation.progress = satProg
            restoringPrefs = false
        }

        binding.tvOpticalPreviewCaption.text = "LIVE LED · $patternLabel · $lensStyleLabel · ${activeModCount}/8"
        binding.tvOpticalSpecBadge.text = "${state.opticalBrightnessPct}% · ${state.opticalGlowPct}%"
        binding.liveOpticalPreview.updateConfig(
            BannerSpecRenderer.UrgentVisualConfig(
                style = state.urgentAlertStyle,
                introEnabled = state.urgentIntroEnabled,
                screenBandEnabled = state.urgentScreenBandEnabled,
                bandGlow = state.urgentBandGlow,
                displaySeconds = state.urgentDisplaySeconds,
                calmMode = state.urgentCalmMode,
                opticalBarEnabled = state.opticalBarEnabled,
                opticalPreset = state.opticalPreset,
                opticalPattern = state.opticalPattern,
                opticalFrameMode = state.opticalFrameMode,
                opticalFrameColor = state.opticalFrameColor,
                opticalLensEnabled = state.opticalLensEnabled,
                opticalLensStyle = state.opticalLensStyle,
                opticalLensStrobe = state.opticalLensStrobe,
                opticalLensColor = state.opticalLensColor,
                opticalCellFillMode = state.opticalCellFillMode,
                opticalDotMatrix = state.opticalDotMatrix,
                opticalStrobeSpeed = state.opticalStrobeSpeed,
                opticalHazardStripe = state.opticalHazardStripe,
                opticalBrightnessPct = state.opticalBrightnessPct,
                opticalGlowPct = state.opticalGlowPct,
                opticalSaturationPct = state.opticalSaturationPct,
                opticalModuleMask = state.opticalModuleMask,
                soundTitle = state.urgentSoundTitle,
                cooldownSeconds = state.urgentCooldownSeconds
            ),
            calm = state.urgentCalmMode
        )

        renderSound40Center(state)

        if (binding.switchUrgentAutoCaptureDl.isChecked != state.urgentAutoCaptureLearningEnabled) {
            restoringPrefs = true
            binding.switchUrgentAutoCaptureDl.isChecked = state.urgentAutoCaptureLearningEnabled
            restoringPrefs = false
        }
        if (binding.switchUrgentAutoCaptureGallery.isChecked != state.urgentAutoCaptureGalleryEnabled) {
            restoringPrefs = true
            binding.switchUrgentAutoCaptureGallery.isChecked = state.urgentAutoCaptureGalleryEnabled
            restoringPrefs = false
        }
        val boostSign = if (state.dlLastBoostPoints >= 0) "+" else ""
        val totalCap = maxOf(state.dlTotalLifetimeCaptured, state.dlCapturedCount)
        binding.tvDlKpiCaptured.text = "${totalCap}장"
        binding.tvDlKpiGallery.text = "${state.dlGallerySavedCount}장"
        binding.tvDlKpiAccuracy.text = "${state.dlAccuracyPct}%"
        binding.tvDlKpiBoost.text = "${boostSign}${state.dlLastBoostPoints}p"
        binding.tvDlKpiTrained.text = "${state.dlTrainedSteps}회"
        val lastGalLine = state.dlLastGalleryPath?.let { " · 최근 갤러리: $it" } ?: ""
        binding.tvDlStatsSummary.text =
            "온디바이스 신경망(16→12→8→1): 누적 ${totalCap}장(갤러리 ${state.dlGallerySavedCount}장) · 학습 ${state.dlTrainedSteps}회 · 오탐보정 ${state.dlNegativeCount}건 · 정확도 ${state.dlAccuracyPct}% · 보정 ${boostSign}${state.dlLastBoostPoints}p$lastGalLine"
        val clsStats = AlertSampleLogger.computeClassificationStats(applicationContext)
        binding.tvDlClassificationSummary.text =
            "5대 분류 누적(총 ${clsStats.totalEvaluated}건) · 긴급 ${clsStats.urgentCount} · 확인 ${clsStats.confirmCount} · 소액 ${clsStats.microCount} · 불확실 ${clsStats.unverifiedCount} · 걸러짐 ${clsStats.filteredCount}"
        binding.tvDlFilteredSummary.text = AlertSampleLogger.buildFilteredReasonsSummaryKo(applicationContext)
        val sampleProposal = AlertSampleLogger.computeThresholdProposal(applicationContext)
        binding.tvFilterGateSummary.text = sampleProposal.summaryKo

        // 2. 확인알람
        if (binding.switchCheckAlarmEnabled.isChecked != state.checkAlarmEnabled) {
            restoringPrefs = true
            binding.switchCheckAlarmEnabled.isChecked = state.checkAlarmEnabled
            restoringPrefs = false
        }
        binding.tvCheckAlarmStatus.text = if (state.checkAlarmEnabled) {
            "확인알람 켜짐 (검색어 조건 일치 시 파란 배너 1회 안내)"
        } else {
            "확인알람 꺼짐 (긴급알람·소액알람과 별개로 중단됨)"
        }
        if (binding.switchCheckSoundEnabled.isChecked != state.checkSoundEnabled) {
            restoringPrefs = true
            binding.switchCheckSoundEnabled.isChecked = state.checkSoundEnabled
            restoringPrefs = false
        }
        binding.tvCheckSoundSummary.text = if (state.checkSoundEnabled) {
            "확인 알림음: ${state.checkSoundTitle}"
        } else {
            "확인 알림음: 꺼짐 (무음 · 배너만 표시)"
        }
        binding.tvCheckTargetApps.text = "확인알람 적용 앱: ${state.checkTargetAppSummary}"
        binding.btnCheckResetApps.isEnabled = !state.checkTargetAllApps

        if (binding.switchCheckFloodGuard.isChecked != state.checkFloodGuardEnabled) {
            restoringPrefs = true
            binding.switchCheckFloodGuard.isChecked = state.checkFloodGuardEnabled
            restoringPrefs = false
        }
        styleTabButton(binding.btnCheckFloodStrict, state.checkFloodGuardEnabled && state.checkFloodCooldownMs >= 3_500L && state.checkFloodMaxInWindow == 1, redSoft, redStroke)
        styleTabButton(binding.btnCheckFloodStandard, state.checkFloodGuardEnabled && state.checkFloodCooldownMs in 2_000L..3_000L && state.checkFloodMaxInWindow == 2, cyanSoft, cyanStroke)
        styleTabButton(binding.btnCheckFloodRelaxed, state.checkFloodGuardEnabled && state.checkFloodCooldownMs <= 1_500L && state.checkFloodMaxInWindow >= 4, cyanSoft, cyanStroke)
        binding.tvCheckFloodSummary.text = if (state.checkFloodGuardEnabled) {
            val secStr = String.format(java.util.Locale.US, "%.1f초", state.checkFloodCooldownMs / 1000.0)
            "확인 폭주 제한: 켜짐 (최소 간격 $secStr · 20초 최대 ${state.checkFloodMaxInWindow}건 · 차단 ${state.checkFloodBlockedCount}건)"
        } else {
            "확인 폭주 제한: 꺼짐 (연속 확인알람 허용 · 차단 ${state.checkFloodBlockedCount}건)"
        }
        val checkCdShort = if (state.checkCooldownSeconds <= 0) "끔" else formatDurationLabelKo(state.checkCooldownSeconds)
        binding.tvCheckCooldownValue.text = if (state.checkCooldownSeconds <= 0) {
            "현재: 쿨타임 끔 (울린 후 즉시 재알림 허용)"
        } else {
            "현재: ${formatDurationLabelKo(state.checkCooldownSeconds)} (${state.checkCooldownSeconds}초간 확인알림 억제)"
        }
        binding.btnCheckCooldownSelect.text = "$checkCdShort 변경"

        val checkDurShort = formatDurationLabelKo(state.confirmDisplaySeconds)
        binding.tvCheckDisplayDurationValue.text = "현재: $checkDurShort (${state.confirmDisplaySeconds}초간 확인 배너 유지)"
        binding.btnCheckDisplayDurationSelect.text = "$checkDurShort 변경"

        // 3. 소액 퀵 알람
        if (binding.switchSmallPriceAlarm.isChecked != state.smallPriceAlarmEnabled) {
            restoringPrefs = true
            binding.switchSmallPriceAlarm.isChecked = state.smallPriceAlarmEnabled
            restoringPrefs = false
        }
        val smallThresholdLabel = PriceParser.formatWon(state.smallPriceThresholdWon)
        binding.tvSmallAlarmTitle.text = "3. 소액 퀵 알람 ($smallThresholdLabel 미만)"
        binding.tvSmallPriceThresholdSummary.text = "소액 기준: $smallThresholdLabel 미만 (기본 6,000원)"
        binding.tvSmallPriceAlarmStatus.text = if (state.smallPriceAlarmEnabled) {
            "소액 퀵 알림 켜짐 ($smallThresholdLabel 미만 전체)"
        } else {
            "소액 퀵 알림 꺼짐"
        }
        if (binding.switchSmallPriceSoundEnabled.isChecked != state.smallPriceSoundEnabled) {
            restoringPrefs = true
            binding.switchSmallPriceSoundEnabled.isChecked = state.smallPriceSoundEnabled
            restoringPrefs = false
        }
        binding.tvSmallPriceSoundSummary.text = if (state.smallPriceSoundEnabled) {
            "소액 퀵 알림음: ${state.smallPriceSoundTitle}"
        } else {
            "소액 퀵 알림음: 꺼짐 (무음 · 배너만 표시)"
        }
        binding.tvSmallPriceTargetApps.text = "소액 퀵 적용 앱: ${state.smallPriceTargetAppSummary}"
        binding.btnSmallPriceResetApps.isEnabled = !state.smallPriceTargetAllApps

        if (binding.switchSmallPriceFloodGuard.isChecked != state.smallPriceFloodGuardEnabled) {
            restoringPrefs = true
            binding.switchSmallPriceFloodGuard.isChecked = state.smallPriceFloodGuardEnabled
            restoringPrefs = false
        }
        styleTabButton(binding.btnSmallFloodStrict, state.smallPriceFloodGuardEnabled && state.smallPriceFloodCooldownMs >= 3_500L && state.smallPriceFloodMaxInWindow == 1, redSoft, redStroke)
        styleTabButton(binding.btnSmallFloodStandard, state.smallPriceFloodGuardEnabled && state.smallPriceFloodCooldownMs in 2_000L..3_000L && state.smallPriceFloodMaxInWindow == 2, cyanSoft, cyanStroke)
        styleTabButton(binding.btnSmallFloodRelaxed, state.smallPriceFloodGuardEnabled && state.smallPriceFloodCooldownMs <= 1_500L && state.smallPriceFloodMaxInWindow >= 4, cyanSoft, cyanStroke)
        binding.tvSmallFloodSummary.text = if (state.smallPriceFloodGuardEnabled) {
            val secStr = String.format(java.util.Locale.US, "%.1f초", state.smallPriceFloodCooldownMs / 1000.0)
            "소액 폭주 제한: 켜짐 (최소 간격 $secStr · 20초 최대 ${state.smallPriceFloodMaxInWindow}건 · 차단 ${state.smallPriceFloodBlockedCount}건)"
        } else {
            "소액 폭주 제한: 꺼짐 (연속 소액알람 허용 · 차단 ${state.smallPriceFloodBlockedCount}건)"
        }

        val smallCdShort = if (state.smallPriceCooldownSeconds <= 0) "끔" else formatDurationLabelKo(state.smallPriceCooldownSeconds)
        binding.tvSmallCooldownValue.text = if (state.smallPriceCooldownSeconds <= 0) {
            "현재: 쿨타임 끔 (울린 후 즉시 재알림 허용)"
        } else {
            "현재: ${formatDurationLabelKo(state.smallPriceCooldownSeconds)} (${state.smallPriceCooldownSeconds}초간 소액알림 억제)"
        }
        binding.btnSmallCooldownSelect.text = "$smallCdShort 변경"

        val smallDurShort = formatDurationLabelKo(state.smallPriceDisplaySeconds)
        binding.tvSmallDisplayDurationValue.text = "현재: $smallDurShort (${state.smallPriceDisplaySeconds}초간 소액 배너 유지)"
        binding.btnSmallDisplayDurationSelect.text = "$smallDurShort 변경"

        // 4. 불확실(저신뢰) 배너
        val unvDurShort = formatDurationLabelKo(state.unverifiedDisplaySeconds)
        binding.tvUnverifiedDisplayDurationValue.text = "현재: $unvDurShort (${state.unverifiedDisplaySeconds}초간 불확실 배너 유지)"
        binding.btnUnverifiedDisplayDurationSelect.text = "$unvDurShort 변경"
        if (binding.switchUnverifiedFloodGuard.isChecked != state.unverifiedFloodGuardEnabled) {
            restoringPrefs = true
            binding.switchUnverifiedFloodGuard.isChecked = state.unverifiedFloodGuardEnabled
            restoringPrefs = false
        }
        styleTabButton(binding.btnUnverifiedFloodStrict, state.unverifiedFloodGuardEnabled && state.unverifiedFloodCooldownMs >= 3_500L && state.unverifiedFloodMaxInWindow == 1, redSoft, redStroke)
        styleTabButton(binding.btnUnverifiedFloodStandard, state.unverifiedFloodGuardEnabled && state.unverifiedFloodCooldownMs in 2_500L..3_499L && state.unverifiedFloodMaxInWindow == 1, cyanSoft, cyanStroke)
        styleTabButton(binding.btnUnverifiedFloodRelaxed, state.unverifiedFloodGuardEnabled && state.unverifiedFloodCooldownMs <= 1_800L && state.unverifiedFloodMaxInWindow >= 3, cyanSoft, cyanStroke)
        binding.tvUnverifiedFloodSummary.text = if (state.unverifiedFloodGuardEnabled) {
            val secStr = String.format(java.util.Locale.US, "%.1f초", state.unverifiedFloodCooldownMs / 1000.0)
            "불확실 폭주 제한: 켜짐 (최소 간격 $secStr · 20초 최대 ${state.unverifiedFloodMaxInWindow}건 · 차단 ${state.unverifiedFloodBlockedCount}건)"
        } else {
            "불확실 폭주 제한: 꺼짐 (차단 ${state.unverifiedFloodBlockedCount}건)"
        }

        // 화면 꺼짐 스위치 동기화
        if (binding.switchScreenOffSmallPrice.isChecked != state.screenOffSmallPriceEnabled) {
            restoringPrefs = true
            binding.switchScreenOffSmallPrice.isChecked = state.screenOffSmallPriceEnabled
            restoringPrefs = false
        }

        if (binding.switchAutoTouch.isChecked != state.autoTouchEnabled) {
            restoringPrefs = true
            binding.switchAutoTouch.isChecked = state.autoTouchEnabled
            restoringPrefs = false
        }
        binding.tvAutoTouchStatus.text = state.autoTouchStatusMessage
        styleTabButton(binding.btnHudModeStatusBar, state.autoTouchBannerMode == AutoTouchBannerMode.STATUS_BAR, cyanSoft, cyanStroke)
        styleTabButton(binding.btnHudModeNotification, state.autoTouchBannerMode == AutoTouchBannerMode.NOTIFICATION_ONLY, cyanSoft, cyanStroke)
        styleTabButton(binding.btnHudModeMicro, state.autoTouchBannerMode == AutoTouchBannerMode.MICRO_PILL, cyanSoft, cyanStroke)
        styleTabButton(binding.btnHudModeExpanded, state.autoTouchBannerMode == AutoTouchBannerMode.EXPANDED, cyanSoft, cyanStroke)
        val floodInfo = if (state.urgentFloodBlockedCount > 0) {
            " · 폭주 차단 ${state.urgentFloodBlockedCount}건"
        } else {
            ""
        }
        binding.tvAutoTouchBannerModeStatus.text =
            "배너 위치: ${state.autoTouchBannerMode.labelKo}${floodInfo}"

        styleTabButton(binding.btnAutoTouchSpeedInstant, state.autoTouchSpeedMode == AutoTouchSpeedMode.INSTANT, redSoft, redStroke)
        styleTabButton(binding.btnAutoTouchSpeedFast, state.autoTouchSpeedMode == AutoTouchSpeedMode.FAST, cyanSoft, cyanStroke)
        styleTabButton(binding.btnAutoTouchSpeedAverage, state.autoTouchSpeedMode == AutoTouchSpeedMode.AVERAGE, cyanSoft, cyanStroke)
        styleTabButton(binding.btnAutoTouchSpeedSafe, state.autoTouchSpeedMode == AutoTouchSpeedMode.SAFE, cyanSoft, cyanStroke)
        binding.tvAutoTouchSpeedSummary.text = "터치 속도: ${state.autoTouchSpeedMode.labelKo} (수락/수락하기 · 기준단가 충족 시)"

        if (binding.switchAutoTouchBurst.isChecked != state.autoTouchBurstEnabled) {
            restoringPrefs = true
            binding.switchAutoTouchBurst.isChecked = state.autoTouchBurstEnabled
            restoringPrefs = false
        }
        styleTabButton(binding.btnBurstCount1, state.autoTouchBurstCount == 1, cyanSoft, cyanStroke)
        styleTabButton(binding.btnBurstCount2, state.autoTouchBurstCount == 2, cyanSoft, cyanStroke)
        styleTabButton(binding.btnBurstCount3, state.autoTouchBurstCount == 3, cyanSoft, cyanStroke)
        binding.tvAutoTouchBurstSummary.text = if (state.autoTouchBurstEnabled) {
            "연속터치 켜짐 · 수락 버튼 감지 시 ${state.autoTouchBurstCount}회 즉시 연속 실행"
        } else {
            "연속터치 꺼짐 (설정된 속도 간격 유지 · ${state.autoTouchBurstCount}회 대기)"
        }

        if (binding.switchUrgentFloodGuard.isChecked != state.urgentFloodGuardEnabled) {
            restoringPrefs = true
            binding.switchUrgentFloodGuard.isChecked = state.urgentFloodGuardEnabled
            restoringPrefs = false
        }
        styleTabButton(binding.btnFloodStrict, state.urgentFloodGuardEnabled && state.urgentFloodCooldownMs >= 3_500L && state.urgentFloodMaxInWindow == 1, redSoft, redStroke)
        styleTabButton(binding.btnFloodStandard, state.urgentFloodGuardEnabled && state.urgentFloodCooldownMs in 2_000L..3_000L && state.urgentFloodMaxInWindow == 2, cyanSoft, cyanStroke)
        styleTabButton(binding.btnFloodRelaxed, state.urgentFloodGuardEnabled && state.urgentFloodCooldownMs <= 1_500L && state.urgentFloodMaxInWindow >= 4, cyanSoft, cyanStroke)
        binding.tvFloodLimitSummary.text = if (state.urgentFloodGuardEnabled) {
            val secStr = String.format(java.util.Locale.US, "%.1f초", state.urgentFloodCooldownMs / 1000.0)
            "폭주 제한: 켜짐 (최소 간격 $secStr · 20초 최대 ${state.urgentFloodMaxInWindow}건 · 차단 ${state.urgentFloodBlockedCount}건)"
        } else {
            "폭주 제한: 꺼짐 (연속 긴급알람 허용 · 차단 ${state.urgentFloodBlockedCount}건)"
        }
        binding.tvTargetAppsSummary.text = if (state.targetAllApps) {
            "접근성 터치 적용 앱: 모든 앱 (화면 전체)"
        } else {
            "접근성 터치 적용 앱: ${state.targetAppSummary} (선택한 앱에서만 터치)"
        }
        binding.btnResetAllApps.isEnabled = !state.targetAllApps

        binding.tvPriceFilterSummary.text = if (state.priceFilterEnabled) {
            "알림·수락 조건: 최종 수익 ${PriceParser.formatWon(state.minPriceWon)} 이상일 때만 긴급알림 및 수락/수락하기 자동터치 실행"
        } else {
            "알림 조건: 금액 제한 꺼짐 (유형·검색어 일치 시 알림)"
        }

        if (binding.switchTtsEnabled.isChecked != state.ttsEnabled) {
            restoringPrefs = true
            binding.switchTtsEnabled.isChecked = state.ttsEnabled
            restoringPrefs = false
        }
        binding.tvTtsStatus.text = if (state.ttsEnabled) {
            "TTS 음성 켜짐 (내비 음악 자동 덕킹 + 오더 요약 한국어 발화)"
        } else {
            "TTS 음성 꺼짐 (설정된 알림음만 출력)"
        }

        if (binding.switchBlacklistEnabled.isChecked != state.blacklistEnabled) {
            restoringPrefs = true
            binding.switchBlacklistEnabled.isChecked = state.blacklistEnabled
            restoringPrefs = false
        }
        binding.tvBlacklistSummary.text = if (state.blacklistEnabled) {
            "• 1단계(일반단가): 기피 단어[${state.excludedKeywords.joinToString(", ")}] 포함 시 자동터치 및 모든 경보 완전 차단\n• 2단계(${PriceParser.formatWon(state.blacklistExceptionPriceWon)} 이상 고단가): 자동터치 오작동 방지 차단 유지 + 기사가 직접 확인할 수 있도록 [확인 알람(파란 배너)] 안내"
        } else {
            "기피 단어 필터 꺼짐 (모든 키워드 허용)"
        }

        val detection = state.lastDetection
        if (detection == null) {
            binding.tvDetectedQuickType.text = "인식된 퀵 유형: 미확인"
            binding.tvLastDetectedKeyword.text = "최근 감지된 검색어: 없음"
            binding.tvDetectedPriceStatus.text = "인식된 단가: 미확인 (${PriceParser.formatWon(state.minPriceWon)} 이상 기준)"
            binding.tvAcceptButtonStatus.text = "수락 버튼 인식: 미확인 ('상세보기'·'넘기기' 제외)"
            binding.btnConfirmAndClick.isEnabled = false
        } else {
            val timeText = timeFormat.format(Date(detection.detectedAtEpochMs))
            val cargoText = if (detection.matchedCargoKeywords.isNotEmpty()) {
                detection.matchedCargoKeywords.joinToString(", ")
            } else {
                "크기 미표시"
            }
            binding.tvDetectedQuickType.text = "인식된 퀵 유형: ${detection.quickTypeLabel}"
            binding.tvLastDetectedKeyword.text = "최근 감지된 항목: ${detection.quickTypeLabel} · $cargoText ($timeText)"
            binding.tvDetectedPriceStatus.text = "인식된 단가: ${detection.priceSummaryKorean}"

            val btn = detection.acceptButton
            val box = btn.boundsInScreen
            binding.tvAcceptButtonStatus.text = if (btn.isVerified && box != null) {
                "수락 버튼 확인됨 · 위치(${box.left},${box.top}) 크기(${box.width()}x${box.height()}px)"
            } else {
                "수락 버튼 미확인 · ${btn.confidenceReason}"
            }

            binding.btnConfirmAndClick.isEnabled =
                state.runState == OcrRunState.RUNNING &&
                    detection.conditionMatched &&
                    detection.priceConditionMet &&
                    btn.isVerified &&
                    !btn.popupBlocked &&
                    !detection.clickConsumed &&
                    state.accessibilityConnected
        }

        binding.tvClickResultStatus.text = "클릭 상태: ${state.clickStatusMessage}"
        renderPermissionSummary()

        binding.tvDetectionLogs.text = if (state.logs.isEmpty()) {
            "감지 기록이 없습니다."
        } else {
            state.logs.joinToString("\n") { entry ->
                val prefix = if (entry.isError) "[오류]" else "[기록]"
                "${entry.timestampText} $prefix ${entry.message}"
            }
        }
    }

    private fun renderPermissionSummary() {
        val notifOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        val accessOk = isAccessibilityEnabled()
        val listenerOk = ScreenOffOrderBridge.isNotificationListenerEnabled(this)
        val overlayOk = Settings.canDrawOverlays(this)
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val batteryOk = pm.isIgnoringBatteryOptimizations(packageName)

        binding.tvNotifListenerStatus.text = if (listenerOk) "알림 접근 허용됨" else "알림 접근 필요"
        binding.tvNotifListenerStatus.setTextColor(
            if (listenerOk) android.graphics.Color.parseColor("#34F5C5")
            else android.graphics.Color.parseColor("#FF9AA3")
        )
        binding.tvNotifListenerStatus.setBackgroundResource(
            if (listenerOk) R.drawable.bg_cyan_box else R.drawable.bg_crimson_box
        )

        binding.tvPermissionStatus.text =
            "알림: ${if (notifOk) "허용" else "필요"} · " +
                "알림 접근: ${if (listenerOk) "허용" else "필요"} · " +
                "접근성: ${if (accessOk) "활성화" else "필요"} · " +
                "다른 앱 위 표시: ${if (overlayOk) "허용" else "선택"} · " +
                "배터리 최적화 제외: ${if (batteryOk) "설정됨" else "권장"}"
    }

    private fun isAccessibilityEnabled(): Boolean {
        val am = getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        val enabledServices = am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
        return enabledServices.any {
            it.resolveInfo.serviceInfo.packageName == packageName
        }
    }
}
