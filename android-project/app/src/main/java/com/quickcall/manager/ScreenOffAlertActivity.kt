package com.quickcall.manager

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.CountDownTimer
import android.view.View
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.quickcall.manager.accessibility.BannerSpecRenderer
import com.quickcall.manager.accessibility.QuickCallAccessibilityService
import com.quickcall.manager.alert.ScreenOffOrderBridge
import com.quickcall.manager.databinding.ActivityScreenOffAlertBinding
import com.quickcall.manager.model.AlarmCategory
import com.quickcall.manager.model.QuickCallStateRepository
import com.quickcall.manager.ocr.PriceParser
import com.quickcall.manager.sound.SoundPlayer

/**
 * 화면이 꺼진 상태(AOD/잠금화면)에서 퀵 오더 알림을 감지했을 때
 * 화면을 깨워 즉시 표시되는 전술 잠금화면 알림 HUD.
 */
class ScreenOffAlertActivity : AppCompatActivity() {

    private lateinit var binding: ActivityScreenOffAlertBinding
    private var activePayload: ScreenOffOrderBridge.ScreenOffPayload? = null
    private var autoCloseTimer: CountDownTimer? = null
    private var hudAnimator: ValueAnimator? = null
    private var pulseDotAnimator: ObjectAnimator? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureLockScreenFlags()
        binding = ActivityScreenOffAlertBinding.inflate(layoutInflater)
        setContentView(binding.root)

        bindPayloadFromIntent(intent)
        setupActions()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        configureLockScreenFlags()
        bindPayloadFromIntent(intent)
    }

    @Suppress("DEPRECATION")
    private fun configureLockScreenFlags() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        ScreenOffOrderBridge.acquireWakeLockForAlert(this, 10_000L)
    }

    private fun bindPayloadFromIntent(intent: Intent?) {
        val payloadId = intent?.getStringExtra(ScreenOffOrderBridge.EXTRA_PAYLOAD_ID)
        val payload = ScreenOffOrderBridge.getPayload(payloadId)
        if (payload == null) {
            finish()
            return
        }
        val directOpenAndFinish = intent?.getBooleanExtra(ScreenOffOrderBridge.EXTRA_DIRECT_OPEN_AND_FINISH, false) == true
        if (directOpenAndFinish) {
            handleDirectUnlockedOpenAndFinish(payload)
            return
        }
        activePayload = payload

        val uiState = QuickCallStateRepository.uiState.value
        val accentColor = when (payload.category) {
            AlarmCategory.URGENT -> Color.parseColor("#FF3B4E")
            AlarmCategory.CHECK -> Color.parseColor("#22D3EE")
            AlarmCategory.SMALL_PRICE -> Color.parseColor("#34F5C5")
        }
        val accentBg = when (payload.category) {
            AlarmCategory.URGENT -> Color.parseColor("#2B1117")
            AlarmCategory.CHECK -> Color.parseColor("#0D2630")
            AlarmCategory.SMALL_PRICE -> Color.parseColor("#0D2B24")
        }

        // 광학 8모듈 LED 바 실시간 설정 반영
        binding.liveOpticalBarScreenOff.updateConfig(
            BannerSpecRenderer.UrgentVisualConfig(
                style = uiState.urgentAlertStyle,
                introEnabled = false,
                screenBandEnabled = true,
                bandGlow = uiState.urgentBandGlow,
                displaySeconds = payload.displaySeconds,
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
                soundTitle = uiState.urgentSoundTitle,
                cooldownSeconds = uiState.urgentCooldownSeconds
            ),
            calm = uiState.urgentCalmMode
        )

        binding.tvCategoryBadge.text = if (payload.isTest) {
            "${payload.categoryLabel} · 테스트"
        } else {
            payload.categoryLabel
        }
        binding.tvCategoryBadge.setTextColor(accentColor)
        binding.tvCategoryBadge.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 18f
            setColor(accentBg)
            setStroke(2, accentColor)
        }

        binding.tvConfidenceBadge.text = "신뢰도 ${payload.confidenceScore}%"
        binding.tvSourceAppPill.text = payload.appLabel
        binding.tvRawPushPill.text = payload.rawText.ifBlank { "${payload.appLabel} 오더 알림" }
        val radialTop = Color.parseColor("#111827")
        val d = resources.displayMetrics.density

        // 전체 화면 배경은 순수 OLED 블랙 고정 (화면 경고색 워시 없음)
        binding.rootScreenOffAmbient.setBackgroundColor(Color.BLACK)

        // 가격 상하 미세 페이딩 헤어라인 구분선
        val hairlineBg = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(
                Color.TRANSPARENT,
                Color.argb(46, 255, 255, 255),
                Color.argb(96, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)),
                Color.argb(46, 255, 255, 255),
                Color.TRANSPARENT
            )
        )
        binding.dividerPriceTop.background = hairlineBg
        binding.dividerPriceBottom.background = hairlineBg.constantState?.newDrawable()?.mutate() ?: hairlineBg

        // 상단 캡슐 실시간 점멸 도트 + 프로스티드 옵시디언 글래스 테두리
        binding.capsuleSourcePreview.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.parseColor("#E6101622"), Color.parseColor("#E6070A12"))
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 14f * d
            setStroke((0.9f * d).toInt().coerceAtLeast(1), Color.argb(72, 255, 255, 255))
        }
        binding.viewLivePulseDot.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(accentColor)
        }
        pulseDotAnimator?.cancel()
        if (!uiState.urgentCalmMode) {
            pulseDotAnimator = ObjectAnimator.ofFloat(binding.viewLivePulseDot, View.ALPHA, 1f, 0.25f).apply {
                duration = 650L
                repeatMode = ValueAnimator.REVERSE
                repeatCount = ValueAnimator.INFINITE
            }.also { it.start() }
        } else {
            binding.viewLivePulseDot.alpha = 1f
        }

        // 상단 카운트다운 진행 바 색상
        binding.viewCountdownProgress.pivotX = 0f
        binding.viewCountdownProgress.scaleX = 1f
        binding.viewCountdownProgress.background = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(accentColor, Color.WHITE)
        )

        binding.tvPriceWon.text = payload.priceWon?.let { PriceParser.formatWon(it) } ?: "단가 확인"
        binding.tvPriceWon.setTextColor(Color.WHITE)
        binding.tvPriceWon.setShadowLayer(16f, 0f, 0f, Color.argb(205, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)))
        val bottomTint = if (payload.category == AlarmCategory.URGENT) Color.parseColor("#FFBAC2") else accentColor
        binding.tvPriceWon.addOnLayoutChangeListener { v, _, top, _, bottom, _, _, _, _ ->
            val h = (bottom - top).toFloat()
            if (h > 4f && v is android.widget.TextView) {
                v.paint.shader = LinearGradient(
                    0f, 0f, 0f, h,
                    intArrayOf(Color.WHITE, Color.parseColor("#F8FAFC"), bottomTint),
                    floatArrayOf(0f, 0.56f, 1f),
                    Shader.TileMode.CLAMP
                )
                v.invalidate()
            }
        }

        val tacticalBg = BannerSpecRenderer.TacticalLockScreenCardDrawable(
            density = d,
            accentColor = accentColor,
            radialTopColor = radialTop,
            chamferDp = 16f,
            calm = uiState.urgentCalmMode
        )
        binding.cardScreenOffHud.background = tacticalBg
        hudAnimator?.cancel()
        if (!uiState.urgentCalmMode) {
            hudAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 1600L
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                addUpdateListener { va ->
                    val f = va.animatedValue as Float
                    tacticalBg.updatePhase(f)
                    val glowR = 12f + 8f * kotlin.math.abs(kotlin.math.sin(f * Math.PI)).toFloat()
                    binding.tvPriceWon.setShadowLayer(
                        glowR, 0f, 0f,
                        Color.argb(205, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
                    )
                }
            }.also { it.start() }
        }

        if (payload.autoAccepted) {
            binding.tvAutoAcceptBanner.visibility = View.VISIBLE
            binding.tvAutoAcceptBanner.text =
                "알림 [${payload.acceptActionTitle ?: "수락"}] 자동 실행 완료 · 앱에서 배정 결과를 확인하세요."
        } else {
            binding.tvAutoAcceptBanner.visibility = View.GONE
        }

        val hasAcceptAction = payload.acceptActionIntent != null || payload.isTest
        binding.btnAcceptActionNow.visibility = if (hasAcceptAction) View.VISIBLE else View.GONE
        binding.btnAcceptActionNow.text = if (payload.isTest) {
            "알림 [수락] 즉시 실행 (테스트)"
        } else {
            "알림 [${payload.acceptActionTitle ?: "수락"}] 버튼 즉시 실행"
        }
        binding.btnAcceptActionNow.backgroundTintList = ColorStateList.valueOf(accentColor)

        startAutoCloseCountdown(payload.displaySeconds)
    }

    private fun setupActions() {
        binding.btnAcceptActionNow.setOnClickListener {
            val payload = activePayload ?: return@setOnClickListener
            SoundPlayer.stopPreviewSound()
            if (payload.isTest) {
                QuickCallStateRepository.addLog("[화면 꺼짐 테스트] 잠금화면 [수락] 즉시 실행 시뮬레이션 완료")
                Toast.makeText(this, "테스트: 알림 [수락] 버튼 실행 완료", Toast.LENGTH_SHORT).show()
                closeAndCleanup()
                return@setOnClickListener
            }
            val actionIntent = payload.acceptActionIntent
            if (actionIntent != null) {
                try {
                    actionIntent.send()
                    QuickCallStateRepository.addLog(
                        "[화면 꺼짐 수락] ${payload.appLabel} 알림 [${payload.acceptActionTitle ?: "수락"}] 실행 성공"
                    )
                    Toast.makeText(this, "알림 [수락] 실행됨", Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    QuickCallStateRepository.addLog("[화면 꺼짐 수락] 실행 실패: ${e.message}")
                    Toast.makeText(this, "알림 버튼 실행 실패: 앱 열기로 이동하세요.", Toast.LENGTH_SHORT).show()
                }
            }
            closeAndCleanup()
        }

        binding.btnOpenAndAccept.setOnClickListener {
            val payload = activePayload ?: return@setOnClickListener
            SoundPlayer.stopPreviewSound()
            ScreenOffOrderBridge.armUnlockAutoTouch()
            QuickCallStateRepository.addLog(
                "[화면 꺼짐 열기] ${payload.appLabel} 열기 및 60초 잠금해제 자동터치 연동 대기"
            )

            val openAction = {
                try {
                    when {
                        payload.contentIntent != null -> payload.contentIntent.send()
                        !payload.isTest -> {
                            packageManager.getLaunchIntentForPackage(payload.packageName)?.let { launch ->
                                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                startActivity(launch)
                            }
                        }
                        else -> {
                            Toast.makeText(
                                this,
                                "테스트: 잠금해제 후 ${payload.appLabel} 열기 · 자동터치 60초 대기",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                } catch (_: Exception) {
                }
                closeAndCleanup()
            }

            val km = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && km != null && km.isKeyguardLocked) {
                km.requestDismissKeyguard(
                    this,
                    object : KeyguardManager.KeyguardDismissCallback() {
                        override fun onDismissSucceeded() {
                            openAction()
                        }

                        override fun onDismissCancelled() {
                            QuickCallStateRepository.addLog("[화면 꺼짐 열기] 사용자가 잠금해제를 취소함")
                        }

                        override fun onDismissError() {
                            openAction()
                        }
                    }
                )
            } else {
                openAction()
            }
        }

        binding.btnDismissAlert.setOnClickListener {
            SoundPlayer.stopPreviewSound()
            closeAndCleanup()
        }
    }

    private fun startAutoCloseCountdown(seconds: Int) {
        autoCloseTimer?.cancel()
        val safeSec = seconds.coerceIn(5, 300)
        val totalMs = safeSec * 1000L
        binding.viewCountdownProgress.scaleX = 1f
        autoCloseTimer = object : CountDownTimer(totalMs, 100L) {
            override fun onTick(millisUntilFinished: Long) {
                val remain = (millisUntilFinished / 1000L).toInt() + 1
                binding.tvCountdownTimer.text = "${remain}초 후 자동 닫힘"
                binding.viewCountdownProgress.scaleX =
                    (millisUntilFinished.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)
            }

            override fun onFinish() {
                binding.viewCountdownProgress.scaleX = 0f
                closeAndCleanup()
            }
        }.start()
    }

    private fun closeAndCleanup() {
        autoCloseTimer?.cancel()
        autoCloseTimer = null
        hudAnimator?.cancel()
        hudAnimator = null
        pulseDotAnimator?.cancel()
        pulseDotAnimator = null
        activePayload?.id?.let { ScreenOffOrderBridge.removePayload(it) }
        ScreenOffOrderBridge.cancelWakeNotification(this)
        finish()
    }

    private fun handleDirectUnlockedOpenAndFinish(payload: ScreenOffOrderBridge.ScreenOffPayload) {
        ScreenOffOrderBridge.armUnlockAutoTouch()
        QuickCallAccessibilityService.getInstance()?.onUnlockedScreenWakeForOrder(payload.packageName)

        val openTargetAndExit = {
            try {
                when {
                    payload.contentIntent != null -> payload.contentIntent.send()
                    !payload.isTest -> {
                        packageManager.getLaunchIntentForPackage(payload.packageName)?.let { launch ->
                            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            startActivity(launch)
                        }
                    }
                }
            } catch (_: Exception) {
            }
            ScreenOffOrderBridge.removePayload(payload.id)
            ScreenOffOrderBridge.cancelWakeNotification(this)
            finish()
        }

        val km = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && km != null && km.isKeyguardLocked && !km.isDeviceLocked) {
            km.requestDismissKeyguard(
                this,
                object : KeyguardManager.KeyguardDismissCallback() {
                    override fun onDismissSucceeded() {
                        openTargetAndExit()
                    }

                    override fun onDismissCancelled() {
                        finish()
                    }

                    override fun onDismissError() {
                        openTargetAndExit()
                    }
                }
            )
        } else {
            openTargetAndExit()
        }
    }

    override fun onDestroy() {
        autoCloseTimer?.cancel()
        autoCloseTimer = null
        hudAnimator?.cancel()
        hudAnimator = null
        pulseDotAnimator?.cancel()
        pulseDotAnimator = null
        super.onDestroy()
    }
}
