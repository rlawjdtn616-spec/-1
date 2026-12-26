package com.quickcall.manager.alert

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationCompat
import com.quickcall.manager.R
import com.quickcall.manager.ScreenOffAlertActivity
import com.quickcall.manager.model.AlarmCategory
import com.quickcall.manager.model.QuickCallStateRepository
import com.quickcall.manager.ocr.PriceParser
import com.quickcall.manager.sound.SoundPlayer
import java.util.concurrent.ConcurrentHashMap

/**
 * 화면 꺼짐(AOD/잠금화면) 상태에서 수신된 퀵 오더 알림을
 * NotificationListenerService, AccessibilityService, ScreenOffAlertActivity 사이에서
 * 안전하게 공유·중복 제거·화면 깨우기·잠금해제 자동터치 연동하는 브리지.
 *
 * 보안 원칙:
 * - 잠금화면 PIN/생체인식을 우회하지 않는다.
 * - 알림에 직접 [수락]/[받기] Action이 포함된 경우에만 PendingIntent를 즉시 실행한다.
 * - 전체 앱 열기(contentIntent)는 KeyguardManager.requestDismissKeyguard()를 통해
 *   스와이프/없음/Smart Lock에서는 즉시 이동하고, 보안 잠금에서는 인증 창을 표시한다.
 */
object ScreenOffOrderBridge {

    const val CHANNEL_ID_SCREEN_OFF_WAKE = "quickcall_screen_off_wake_v1"
    const val NOTIFICATION_ID_SCREEN_OFF_WAKE = 4100
    const val EXTRA_PAYLOAD_ID = "extra_screen_off_payload_id"
    const val EXTRA_DIRECT_OPEN_AND_FINISH = "extra_screen_off_direct_open_and_finish"

    fun isUnlockedOrSwipeOnly(context: Context): Boolean {
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager ?: return true
        return !km.isDeviceLocked
    }

    fun isAlreadyUnlocked(context: Context): Boolean {
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager ?: return true
        return !km.isKeyguardLocked && !km.isDeviceLocked
    }

    private const val DEDUP_WINDOW_MS = 8_000L
    private const val PAYLOAD_TTL_MS = 180_000L
    private const val UNLOCK_AUTOTOUCH_WINDOW_MS = 60_000L

    private val recentNotificationKeys = ConcurrentHashMap<String, Long>()
    private val payloadStore = ConcurrentHashMap<String, ScreenOffPayload>()

    @Volatile
    private var latestPayloadId: String? = null

    @Volatile
    private var pendingUnlockAutoTouchUntilMs: Long = 0L

    data class ScreenOffPayload(
        val id: String,
        val packageName: String,
        val appLabel: String,
        val rawText: String,
        val titleText: String,
        val priceWon: Int?,
        val category: AlarmCategory,
        val categoryLabel: String,
        val contentIntent: PendingIntent?,
        val acceptActionIntent: PendingIntent?,
        val acceptActionTitle: String?,
        val createdAtMs: Long,
        val confidenceScore: Int = 88,
        val autoAccepted: Boolean = false,
        val isTest: Boolean = false,
        val displaySeconds: Int = 30
    )

    data class AcceptActionInfo(
        val pendingIntent: PendingIntent,
        val title: String
    )

    fun isNotificationListenerEnabled(context: Context): Boolean {
        val flat = Settings.Secure.getString(
            context.contentResolver,
            "enabled_notification_listeners"
        ).orEmpty()
        if (flat.isBlank()) return false
        val target = ComponentName(context, QuickCallNotificationListenerService::class.java)
            .flattenToString()
        val shortTarget = ComponentName(context, QuickCallNotificationListenerService::class.java)
            .flattenToShortString()
        return flat.split(':').any { entry ->
            entry.equals(target, ignoreCase = true) ||
                entry.equals(shortTarget, ignoreCase = true) ||
                entry.contains(QuickCallNotificationListenerService::class.java.simpleName)
        }
    }

    fun isCandidateOrderNotification(
        packageName: String,
        title: String,
        body: String,
        targetAllApps: Boolean,
        targetPackages: Set<String>
    ): Boolean {
        val pkgLower = packageName.lowercase()
        val combined = "$title $body".trim()
        if (combined.isBlank()) return false

        val isKnownPickerPkg = pkgLower.contains("kakao") &&
            (pkgLower.contains("picker") || pkgLower.contains("taxi") || pkgLower.contains("t.")) ||
            pkgLower.contains("quick") ||
            pkgLower.contains("insung") ||
            pkgLower.contains("logi") ||
            pkgLower.contains("barogo") ||
            pkgLower.contains("vroong") ||
            pkgLower.contains("moa")

        val matchesTargetPkg = targetPackages.any { it.equals(packageName, ignoreCase = true) }
        val looksLikeOrderText = combined.contains("오더") ||
            combined.contains("수락") ||
            combined.contains("배정") ||
            combined.contains("콜") ||
            combined.contains("퀵") ||
            combined.contains("픽커") ||
            combined.contains("배송") ||
            combined.contains("급송") ||
            combined.contains("예약")

        val hasPrice = PriceParser.evaluateRawText(
            rawText = combined,
            minPriceWon = 0,
            filterEnabled = false
        ).primaryPriceWon != null

        if (!targetAllApps && targetPackages.isNotEmpty() && !matchesTargetPkg && !isKnownPickerPkg) {
            return false
        }
        return (isKnownPickerPkg && (looksLikeOrderText || hasPrice)) ||
            (matchesTargetPkg && (looksLikeOrderText || hasPrice)) ||
            (targetAllApps && looksLikeOrderText && hasPrice)
    }

    fun findAcceptAction(notification: Notification?): AcceptActionInfo? {
        val actions = notification?.actions ?: return null
        for (action in actions) {
            val intent = action?.actionIntent ?: continue
            val label = action.title?.toString()?.trim().orEmpty()
            if (label.isBlank()) continue
            val isRejected = label.contains("상세") ||
                label.contains("거절") ||
                label.contains("넘기기") ||
                label.contains("닫기") ||
                label.contains("무시") ||
                label.contains("취소")
            if (isRejected) continue
            val isAccept = label.contains("수락") ||
                label.contains("받기") ||
                label.equals("accept", ignoreCase = true)
            if (isAccept) {
                return AcceptActionInfo(pendingIntent = intent, title = label)
            }
        }
        return null
    }

    fun resolveAppLabel(context: Context, packageName: String): String {
        val lower = packageName.lowercase()
        if (lower.contains("kakao") && lower.contains("picker")) return "카카오 T 픽커"
        return try {
            val pm = context.packageManager
            val appInfo = pm.getApplicationInfo(packageName, 0)
            pm.getApplicationLabel(appInfo).toString().ifBlank { "오더 앱" }
        } catch (_: Exception) {
            if (lower.contains("kakao")) "카카오 T 픽커" else "오더 앱"
        }
    }

    /**
     * NotificationListenerService와 AccessibilityService가 동일 알림을 이중 처리하지 않도록
     * 8초 윈도우로 중복 서명을 차단한다.
     */
    fun shouldProcessNotificationKey(
        packageName: String,
        rawText: String,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        val normalized = rawText
            .lowercase()
            .replace(Regex("""\s+"""), " ")
            .trim()
            .take(180)
        if (normalized.isBlank()) return false
        val key = "${packageName.lowercase()}|$normalized"
        val prev = recentNotificationKeys[key]
        if (prev != null && (nowMs - prev) in 0L until DEDUP_WINDOW_MS) {
            return false
        }
        recentNotificationKeys[key] = nowMs
        if (recentNotificationKeys.size > 64) {
            recentNotificationKeys.entries.removeIf { (_, ts) -> nowMs - ts > DEDUP_WINDOW_MS * 3 }
        }
        return true
    }

    fun storePayload(payload: ScreenOffPayload) {
        val now = System.currentTimeMillis()
        payloadStore.entries.removeIf { (_, entry) -> now - entry.createdAtMs > PAYLOAD_TTL_MS }
        payloadStore[payload.id] = payload
        latestPayloadId = payload.id
    }

    fun getPayload(id: String?): ScreenOffPayload? {
        if (!id.isNullOrBlank()) {
            payloadStore[id]?.let { return it }
        }
        val latest = latestPayloadId ?: return null
        return payloadStore[latest]
    }

    fun removePayload(id: String?) {
        if (id.isNullOrBlank()) return
        payloadStore.remove(id)
        if (latestPayloadId == id) {
            latestPayloadId = null
        }
    }

    fun armUnlockAutoTouch(windowMs: Long = UNLOCK_AUTOTOUCH_WINDOW_MS) {
        pendingUnlockAutoTouchUntilMs = System.currentTimeMillis() + windowMs.coerceIn(5_000L, 120_000L)
    }

    fun isUnlockAutoTouchArmed(nowMs: Long = System.currentTimeMillis()): Boolean {
        return nowMs < pendingUnlockAutoTouchUntilMs
    }

    fun clearUnlockAutoTouch() {
        pendingUnlockAutoTouchUntilMs = 0L
    }

    fun ensureWakeChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID_SCREEN_OFF_WAKE,
            context.getString(R.string.notification_channel_screen_off_wake),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "화면이 꺼진 상태에서 퀵 오더 알림 감지 시 화면을 깨우고 수락 화면을 띄웁니다."
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            setSound(null, null) // SoundPlayer가 중복 없이 사운드/TTS 전담
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 180, 90, 220)
            setShowBadge(true)
        }
        nm.createNotificationChannel(channel)
    }

    @Suppress("DEPRECATION")
    fun acquireWakeLockForAlert(context: Context, durationMs: Long = 10_000L) {
        try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            if (!pm.isInteractive) {
                val wl = pm.newWakeLock(
                    PowerManager.SCREEN_BRIGHT_WAKE_LOCK or
                        PowerManager.ACQUIRE_CAUSES_WAKEUP or
                        PowerManager.ON_AFTER_RELEASE,
                    "QuickCallManager:ScreenOffOrderWake"
                )
                wl.acquire(durationMs.coerceIn(3_000L, 20_000L))
            }
        } catch (_: Exception) {
        }
    }

    fun wakeScreenAndPostFullScreenAlert(
        context: Context,
        payload: ScreenOffPayload,
        autoWake: Boolean = true,
        playSound: Boolean = true,
        directOpenAndFinish: Boolean = false
    ) {
        val appCtx = context.applicationContext
        storePayload(payload)
        ensureWakeChannel(appCtx)

        if (autoWake) {
            acquireWakeLockForAlert(appCtx, 12_000L)
        }

        val uiState = QuickCallStateRepository.uiState.value
        if (playSound) {
            when (payload.category) {
                AlarmCategory.URGENT -> {
                    SoundPlayer.enqueueUrgentAlert(
                        context = appCtx,
                        summaryLabel = "${payload.appLabel} 화면꺼짐 오더",
                        priceWon = payload.priceWon,
                        ttsEnabled = uiState.ttsEnabled,
                        soundEnabled = uiState.urgentSoundEnabled,
                        customSoundUri = uiState.urgentSoundUri,
                        soundIndex = uiState.urgentSoundIndex,
                        repeatCount = uiState.urgentSoundRepeat
                    )
                }
                AlarmCategory.SMALL_PRICE -> {
                    SoundPlayer.enqueueSmallPriceAlert(
                        context = appCtx,
                        summaryLabel = "${payload.appLabel} 소액 오더",
                        priceWon = payload.priceWon,
                        ttsEnabled = uiState.ttsEnabled,
                        soundEnabled = uiState.smallPriceSoundEnabled,
                        customSoundUri = uiState.smallPriceSoundUri,
                        soundIndex = uiState.smallSoundIndex,
                        repeatCount = uiState.smallSoundRepeat
                    )
                }
                AlarmCategory.CHECK -> {
                    SoundPlayer.enqueueCheckAlert(
                        context = appCtx,
                        reasonText = payload.rawText.take(40),
                        ttsEnabled = uiState.ttsEnabled,
                        soundEnabled = uiState.checkSoundEnabled,
                        customSoundUri = uiState.checkSoundUri,
                        soundIndex = uiState.confirmSoundIndex,
                        repeatCount = uiState.confirmSoundRepeat
                    )
                }
            }
        }

        val fullScreenIntent = Intent(appCtx, ScreenOffAlertActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_NO_USER_ACTION
            putExtra(EXTRA_PAYLOAD_ID, payload.id)
            putExtra(EXTRA_DIRECT_OPEN_AND_FINISH, directOpenAndFinish)
        }

        val pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val fullScreenPendingIntent = PendingIntent.getActivity(
            appCtx,
            payload.id.hashCode(),
            fullScreenIntent,
            pendingFlags
        )

        val priceLabel = payload.priceWon?.let { PriceParser.formatWon(it) } ?: "단가 확인"
        val title = "${payload.categoryLabel} · $priceLabel"
        val body = buildString {
            append(payload.rawText.ifBlank { "${payload.appLabel} 오더 알림 감지" })
            if (payload.autoAccepted) {
                append("\n(알림 [${payload.acceptActionTitle ?: "수락"}] 자동 실행 완료)")
            }
        }

        val builder = NotificationCompat.Builder(appCtx, CHANNEL_ID_SCREEN_OFF_WAKE)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setAutoCancel(true)
            .setSilent(true)
            .setContentIntent(fullScreenPendingIntent)

        if (autoWake) {
            builder.setFullScreenIntent(fullScreenPendingIntent, true)
        }

        try {
            val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIFICATION_ID_SCREEN_OFF_WAKE, builder.build())
        } catch (_: Exception) {
        }

        if (autoWake) {
            try {
                appCtx.startActivity(fullScreenIntent)
            } catch (_: Exception) {
                // 백그라운드 액티비티 실행 제한 시 fullScreenIntent 알림이 담당한다.
            }
        }
    }

    fun launchSampleTest(context: Context) {
        val uiState = QuickCallStateRepository.uiState.value
        val now = System.currentTimeMillis()
        val payload = ScreenOffPayload(
            id = "test_$now",
            packageName = "com.kakao.taxi.picker",
            appLabel = "카카오 T 픽커",
            rawText = "카카오 T 픽커 - 8,700원 오더 수락",
            titleText = "카카오 T 픽커",
            priceWon = 8_700,
            category = AlarmCategory.URGENT,
            categoryLabel = "긴급 오더",
            contentIntent = null,
            acceptActionIntent = null,
            acceptActionTitle = "수락",
            createdAtMs = now,
            confidenceScore = 96,
            autoAccepted = false,
            isTest = true,
            displaySeconds = uiState.urgentDisplaySeconds.coerceIn(5, 300)
        )
        QuickCallStateRepository.addLog("[화면 꺼짐 테스트] 샘플 오더(8,700원) 잠금화면 HUD 테스트 발령")
        wakeScreenAndPostFullScreenAlert(
            context = context,
            payload = payload,
            autoWake = true,
            playSound = true
        )
    }

    fun cancelWakeNotification(context: Context) {
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(NOTIFICATION_ID_SCREEN_OFF_WAKE)
        } catch (_: Exception) {
        }
    }
}
