package com.quickcall.manager

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.CountDownTimer
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.quickcall.manager.accessibility.BannerSpecRenderer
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
        binding.tvPriceWon.text = payload.priceWon?.let { PriceParser.formatWon(it) } ?: "단가 확인"
        binding.tvPriceWon.setTextColor(
            if (payload.category == AlarmCategory.URGENT) Color.parseColor("#FFFFFF") else accentColor
        )

        binding.cardScreenOffHud.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 42f
            setColor(Color.parseColor("#0A101E"))
            setStroke(3, accentColor)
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
        autoCloseTimer = object : CountDownTimer(safeSec * 1000L, 1000L) {
            override fun onTick(millisUntilFinished: Long) {
                val remain = (millisUntilFinished / 1000L).toInt() + 1
                binding.tvCountdownTimer.text = "${remain}초 후 자동 닫힘"
            }

            override fun onFinish() {
                closeAndCleanup()
            }
        }.start()
    }

    private fun closeAndCleanup() {
        autoCloseTimer?.cancel()
        autoCloseTimer = null
        activePayload?.id?.let { ScreenOffOrderBridge.removePayload(it) }
        ScreenOffOrderBridge.cancelWakeNotification(this)
        finish()
    }

    override fun onDestroy() {
        autoCloseTimer?.cancel()
        autoCloseTimer = null
        super.onDestroy()
    }
}
