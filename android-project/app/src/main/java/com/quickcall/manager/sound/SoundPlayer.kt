package com.quickcall.manager.sound

import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.tts.TextToSpeech
import com.quickcall.manager.model.AlarmCategory
import com.quickcall.manager.ocr.PriceParser
import java.util.ArrayDeque
import java.util.EnumMap
import java.util.Locale

/**
 * 긴급알람 · 확인알람 · 소액 퀵 알람의 알림음/진동/음성(TTS)을 설정 기반으로 순차 재생하는 오디오 엔진.
 *
 * 기능명세 v1.0 F4(긴급 오디오 우선권 및 카테고리별 플레이어 분리):
 * - 긴급·확인·소액 카테고리의 Ringtone 인스턴스를 분리 관리하여 상호 간섭을 방지한다.
 * - 긴급알람 오디오가 재생 중일 때 확인·소액 알람이나 TTS는 AudioFocus를 요청하지 않고
 *   배너+진동만 수행해 긴급 경고음이 끊기지 않도록 보호한다.
 * - vibrateOnly / silentBannerOnly 플래그를 통해 F1(중간/낮음 신뢰도), F3(폭주 요약), F4(우선권 생략)을 지원한다.
 */
object SoundPlayer {

    const val SILENT_URI_SENTINEL = "SILENT"

    private const val MAX_QUEUE_SIZE = 12
    private const val URGENT_AUDIO_MIN_INTERVAL_MS = 2_800L
    private val mainHandler = Handler(Looper.getMainLooper())

    private data class SoundTask(
        val context: Context,
        val category: AlarmCategory,
        val soundEnabled: Boolean,
        val soundUriString: String?,
        val channelId: String,
        val spokenText: String?,
        val durationMs: Long,
        val vibrateOnly: Boolean = false,
        val silentBannerOnly: Boolean = false,
        val soundIndex: Int = AlertSoundCatalog.SYSTEM_DEFAULT_ID,
        val repeatCount: Int = 1
    )

    private val queueLock = Any()
    private val taskQueue = ArrayDeque<SoundTask>()
    private var isQueueRunning: Boolean = false
    private val activeRingtones = EnumMap<AlarmCategory, Ringtone>(AlarmCategory::class.java)
    private val activeMediaPlayers = EnumMap<AlarmCategory, MediaPlayer>(AlarmCategory::class.java)
    private var activePreviewPlayer: MediaPlayer? = null
    private var previewRemainingRepeats: Int = 0
    private var activeUrgentRemainingRepeats: Int = 0
    @Volatile
    private var lastUrgentRepeatEndMs: Long = 0L

    @Volatile
    private var urgentAudioActiveUntilMs: Long = 0L

    @Volatile
    private var lastUrgentSoundEnqueuedMs: Long = 0L

    @Volatile
    private var autoTouchActiveHint: Boolean = false

    private var textToSpeech: TextToSpeech? = null
    private var isTtsInitialized: Boolean = false
    private val pendingTtsTexts = ArrayDeque<String>()

    private var activeFocusRequest: Any? = null

    fun setAutoTouchActiveHint(active: Boolean) {
        autoTouchActiveHint = active
    }

    fun resetUrgentCooldown() {
        lastUrgentSoundEnqueuedMs = 0L
    }

    fun isUrgentAudioPlaying(nowMs: Long = System.currentTimeMillis()): Boolean {
        val ringPlaying = try {
            activeRingtones[AlarmCategory.URGENT]?.isPlaying == true
        } catch (_: Exception) {
            false
        }
        return ringPlaying || nowMs < urgentAudioActiveUntilMs
    }

    fun initTts(context: Context) {
        if (textToSpeech != null) return
        textToSpeech = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                textToSpeech?.language = Locale.KOREAN
                textToSpeech?.setSpeechRate(1.15f)
                isTtsInitialized = true
                while (pendingTtsTexts.isNotEmpty()) {
                    val queued = pendingTtsTexts.poll() ?: break
                    textToSpeech?.speak(
                        queued,
                        TextToSpeech.QUEUE_ADD,
                        null,
                        "qc_tts_${System.nanoTime()}"
                    )
                }
            }
        }
    }

    fun enqueueUrgentAlert(
        context: Context,
        summaryLabel: String? = null,
        priceWon: Int? = null,
        ttsEnabled: Boolean = false,
        soundEnabled: Boolean = true,
        customSoundUri: String? = null,
        channelId: String = "quickcall_urgent_alert_v2",
        soundIndex: Int = 0,
        repeatCount: Int = 1
    ) {
        val now = System.currentTimeMillis()
        if ((soundEnabled || ttsEnabled) &&
            lastUrgentSoundEnqueuedMs > 0L &&
            (now - lastUrgentSoundEnqueuedMs) in 0L until URGENT_AUDIO_MIN_INTERVAL_MS
        ) {
            return
        }
        lastUrgentSoundEnqueuedMs = now

        val spoken = if (ttsEnabled && !summaryLabel.isNullOrBlank()) {
            val cleanSummary = summaryLabel.replace("·", " ").replace("+", " ").replace("  ", " ").trim()
            val priceText = if (priceWon != null && priceWon > 0) PriceParser.formatWon(priceWon) else ""
            "$cleanSummary $priceText".trim()
        } else {
            null
        }
        val spec = if (soundIndex >= 0) AlertSoundCatalog.findById(soundIndex) else null
        val duration = when {
            spec != null && repeatCount == -1 -> maxOf(spec.durationMs.toLong(), 1500L)
            spec != null -> (spec.durationMs.toLong() * repeatCount.coerceIn(1, 3)).coerceIn(900L, 4500L)
            spoken != null -> 1450L
            else -> 1050L
        }
        if (soundEnabled || spoken != null) {
            urgentAudioActiveUntilMs = maxOf(urgentAudioActiveUntilMs, now + duration)
        }
        enqueueTask(
            SoundTask(
                context = context.applicationContext,
                category = AlarmCategory.URGENT,
                soundEnabled = soundEnabled,
                soundUriString = customSoundUri,
                channelId = channelId,
                spokenText = spoken,
                durationMs = duration,
                vibrateOnly = false,
                silentBannerOnly = false,
                soundIndex = soundIndex,
                repeatCount = repeatCount
            )
        )
    }

    fun enqueueSmallPriceAlert(
        context: Context,
        summaryLabel: String? = null,
        priceWon: Int? = null,
        ttsEnabled: Boolean = false,
        soundEnabled: Boolean = true,
        customSoundUri: String? = null,
        channelId: String = "quickcall_small_price_alert_v2",
        vibrateOnly: Boolean = false,
        silentBannerOnly: Boolean = false,
        soundIndex: Int = 20,
        repeatCount: Int = 1
    ) {
        if (silentBannerOnly) return
        val effectiveVibrateOnly = vibrateOnly || isUrgentAudioPlaying()
        val spoken = if (!effectiveVibrateOnly && ttsEnabled) {
            val cleanSummary = summaryLabel?.replace("·", " ")?.replace("+", " ")?.trim() ?: "퀵"
            val priceText = priceWon?.let { PriceParser.formatWon(it) } ?: "소액 단가"
            "소액 퀵 $cleanSummary $priceText 수락 가능"
        } else {
            null
        }
        enqueueTask(
            SoundTask(
                context = context.applicationContext,
                category = AlarmCategory.SMALL_PRICE,
                soundEnabled = soundEnabled && !effectiveVibrateOnly,
                soundUriString = customSoundUri,
                channelId = channelId,
                spokenText = spoken,
                durationMs = if (effectiveVibrateOnly) 220L else if (spoken != null) 1400L else 950L,
                vibrateOnly = effectiveVibrateOnly,
                silentBannerOnly = false,
                soundIndex = soundIndex,
                repeatCount = repeatCount
            )
        )
    }

    fun enqueueCheckAlert(
        context: Context,
        reasonText: String? = null,
        ttsEnabled: Boolean = false,
        soundEnabled: Boolean = true,
        customSoundUri: String? = null,
        channelId: String = "quickcall_check_alert_v2",
        vibrateOnly: Boolean = false,
        silentBannerOnly: Boolean = false,
        soundIndex: Int = 21,
        repeatCount: Int = 1
    ) {
        if (silentBannerOnly) return
        val effectiveVibrateOnly = vibrateOnly || isUrgentAudioPlaying()
        val spoken = if (!effectiveVibrateOnly && ttsEnabled && !reasonText.isNullOrBlank()) {
            val cleanReason = reasonText.replace("·", " ").replace("+", " ").trim()
            "확인 $cleanReason"
        } else {
            null
        }
        enqueueTask(
            SoundTask(
                context = context.applicationContext,
                category = AlarmCategory.CHECK,
                soundEnabled = soundEnabled && !effectiveVibrateOnly,
                soundUriString = customSoundUri,
                channelId = channelId,
                spokenText = spoken,
                durationMs = if (effectiveVibrateOnly) 180L else if (spoken != null) 1250L else 900L,
                vibrateOnly = effectiveVibrateOnly,
                silentBannerOnly = false,
                soundIndex = soundIndex,
                repeatCount = repeatCount
            )
        )
    }

    /**
     * 알림음 40종 설정 화면에서 즉시 미리듣기(반복 횟수 반영).
     */
    fun previewAlertSound(context: Context, soundIndex: Int, repeatCount: Int = 1) {
        val appCtx = context.applicationContext
        val spec = AlertSoundCatalog.findById(soundIndex) ?: return
        stopPreviewSound()
        mainHandler.post {
            try {
                acquireAudioFocus(appCtx)
                val afd = appCtx.assets.openFd(spec.assetPath)
                val player = MediaPlayer()
                player.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                player.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                afd.close()
                previewRemainingRepeats = if (repeatCount == -1) 999 else (repeatCount.coerceIn(1, 10) - 1)
                player.setOnCompletionListener { mp ->
                    if (activePreviewPlayer === mp && previewRemainingRepeats > 0) {
                        previewRemainingRepeats -= 1
                        try {
                            mp.seekTo(0)
                            mp.start()
                        } catch (_: Exception) {
                            stopPreviewSound()
                        }
                    } else {
                        stopPreviewSound()
                    }
                }
                player.setOnErrorListener { _, _, _ ->
                    stopPreviewSound()
                    true
                }
                player.prepare()
                player.start()
                activePreviewPlayer = player
            } catch (_: Exception) {
                stopPreviewSound()
            }
        }
    }

    fun stopPreviewSound() {
        previewRemainingRepeats = 0
        mainHandler.post {
            try {
                activePreviewPlayer?.stop()
            } catch (_: Exception) {
            }
            try {
                activePreviewPlayer?.release()
            } catch (_: Exception) {
            }
            activePreviewPlayer = null
        }
    }

    // 기존 호출부 호환용 래퍼
    fun playUrgentAlert(
        context: Context,
        summaryLabel: String? = null,
        priceWon: Int? = null,
        ttsEnabled: Boolean = false,
        soundEnabled: Boolean = true,
        customSoundUri: String? = null,
        channelId: String = "quickcall_urgent_alert_v2"
    ) = enqueueUrgentAlert(context, summaryLabel, priceWon, ttsEnabled, soundEnabled, customSoundUri, channelId)

    fun playSmallPriceAlert(
        context: Context,
        summaryLabel: String? = null,
        priceWon: Int? = null,
        ttsEnabled: Boolean = false,
        soundEnabled: Boolean = true,
        customSoundUri: String? = null,
        channelId: String = "quickcall_small_price_alert_v2"
    ) = enqueueSmallPriceAlert(context, summaryLabel, priceWon, ttsEnabled, soundEnabled, customSoundUri, channelId)

    fun playCheckAlert(
        context: Context,
        reasonText: String? = null,
        ttsEnabled: Boolean = false,
        soundEnabled: Boolean = true,
        customSoundUri: String? = null,
        channelId: String = "quickcall_check_alert_v2"
    ) = enqueueCheckAlert(context, reasonText, ttsEnabled, soundEnabled, customSoundUri, channelId)

    fun clearQueue() {
        synchronized(queueLock) {
            taskQueue.clear()
            isQueueRunning = false
        }
        urgentAudioActiveUntilMs = 0L
        lastUrgentSoundEnqueuedMs = 0L
        activeUrgentRemainingRepeats = 0
        stopPreviewSound()
        mainHandler.post {
            for (cat in AlarmCategory.values()) {
                try {
                    activeRingtones[cat]?.stop()
                } catch (_: Exception) {
                }
                try {
                    activeMediaPlayers[cat]?.stop()
                } catch (_: Exception) {
                }
                try {
                    activeMediaPlayers[cat]?.release()
                } catch (_: Exception) {
                }
            }
            activeRingtones.clear()
            activeMediaPlayers.clear()
        }
    }

    private fun enqueueTask(task: SoundTask) {
        if (task.silentBannerOnly) return
        if (!task.vibrateOnly && !task.soundEnabled && task.spokenText.isNullOrBlank()) return

        // F4: 진동 전용(확인/소액)은 긴급 오디오 큐를 기다리거나 AudioFocus를 건드리지 않고 즉시 진동만 수행
        if (task.vibrateOnly && task.category != AlarmCategory.URGENT) {
            mainHandler.post {
                val am = task.context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                val ringerMode = am?.ringerMode ?: AudioManager.RINGER_MODE_NORMAL
                if (ringerMode != AudioManager.RINGER_MODE_SILENT &&
                    isChannelVibrationAllowed(task.context, task.channelId)
                ) {
                    vibratePattern(task.context, task.category)
                }
            }
            return
        }

        synchronized(queueLock) {
            if (task.category == AlarmCategory.URGENT) {
                // 긴급 경보가 큐에 누적되어 폭주하지 않도록 대기 중인 이전 긴급 태스크는 최신 1건으로 병합한다.
                taskQueue.removeAll { it.category == AlarmCategory.URGENT }
                taskQueue.addFirst(task)
            } else {
                while (taskQueue.size >= MAX_QUEUE_SIZE) {
                    taskQueue.pollLast()
                }
                taskQueue.addLast(task)
            }
            if (!isQueueRunning) {
                isQueueRunning = true
                mainHandler.post { processNextTask() }
            }
        }
    }

    private fun processNextTask() {
        val nextTask = synchronized(queueLock) {
            if (taskQueue.isEmpty()) {
                isQueueRunning = false
                null
            } else {
                taskQueue.removeFirst()
            }
        }
        if (nextTask == null) {
            releaseAudioFocus(null)
            return
        }

        executeTask(nextTask) {
            mainHandler.postDelayed({ processNextTask() }, 180L)
        }
    }

    private fun executeTask(task: SoundTask, onFinished: () -> Unit) {
        val ctx = task.context
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val ringerMode = am?.ringerMode ?: AudioManager.RINGER_MODE_NORMAL

        // F4 재검사: 긴급음이 재생 중이면 비긴급 태스크는 AudioFocus 요청 없이 진동만 수행
        if (task.category != AlarmCategory.URGENT && isUrgentAudioPlaying()) {
            if (ringerMode != AudioManager.RINGER_MODE_SILENT &&
                isChannelVibrationAllowed(ctx, task.channelId)
            ) {
                vibratePattern(ctx, task.category)
            }
            mainHandler.postDelayed({ onFinished() }, 120L)
            return
        }

        val assetSpec = if (!task.vibrateOnly && task.soundEnabled && task.soundIndex >= 0 && task.soundUriString != SILENT_URI_SENTINEL) {
            AlertSoundCatalog.findById(task.soundIndex)
        } else {
            null
        }
        val shouldPlayAsset = assetSpec != null && ringerMode != AudioManager.RINGER_MODE_SILENT
        val resolvedUri = if (!shouldPlayAsset) {
            resolveConfiguredToneUri(ctx, task.soundEnabled, task.soundUriString, task.channelId)
        } else null
        val shouldPlayTone = !task.vibrateOnly && !shouldPlayAsset && resolvedUri != null && ringerMode == AudioManager.RINGER_MODE_NORMAL
        val shouldVibrate = (task.soundEnabled || task.vibrateOnly) &&
            ringerMode != AudioManager.RINGER_MODE_SILENT &&
            isChannelVibrationAllowed(ctx, task.channelId)

        if (shouldPlayAsset || shouldPlayTone || !task.spokenText.isNullOrBlank()) {
            acquireAudioFocus(ctx)
        }

        if (shouldVibrate) {
            vibratePattern(ctx, task.category)
        }

        if (shouldPlayAsset && assetSpec != null) {
            playAssetWavForCategory(ctx, task.category, assetSpec, task.repeatCount)
        } else if (shouldPlayTone && resolvedUri != null) {
            try {
                activeRingtones[task.category]?.stop()
            } catch (_: Exception) {
            }
            try {
                val ringtone = RingtoneManager.getRingtone(ctx, resolvedUri)
                if (ringtone != null) {
                    ringtone.audioAttributes = AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                    ringtone.play()
                    activeRingtones[task.category] = ringtone
                    if (task.category == AlarmCategory.URGENT) {
                        urgentAudioActiveUntilMs = maxOf(
                            urgentAudioActiveUntilMs,
                            System.currentTimeMillis() + task.durationMs
                        )
                    }
                    mainHandler.postDelayed({
                        try {
                            if (ringtone.isPlaying) ringtone.stop()
                        } catch (_: Exception) {
                        }
                        if (activeRingtones[task.category] === ringtone) {
                            activeRingtones.remove(task.category)
                        }
                    }, 950L)
                }
            } catch (_: Exception) {
            }
        }

        if (!task.spokenText.isNullOrBlank()) {
            val ttsDelay = if (shouldPlayTone) 420L else 60L
            val flushPrevious = task.category == AlarmCategory.URGENT
            mainHandler.postDelayed({
                if (task.category == AlarmCategory.URGENT || !isUrgentAudioPlaying()) {
                    speakTextQueued(ctx, task.spokenText, flush = flushPrevious)
                }
            }, ttsDelay)
        }

        mainHandler.postDelayed({
            if (activeMediaPlayers[task.category] == null) {
                releaseAudioFocus(ctx)
            }
            onFinished()
        }, task.durationMs)
    }

    private fun playAssetWavForCategory(
        context: Context,
        category: AlarmCategory,
        spec: AlertSoundSpec,
        repeatCount: Int
    ) {
        try {
            activeMediaPlayers[category]?.let { old ->
                try { old.stop() } catch (_: Exception) {}
                try { old.release() } catch (_: Exception) {}
            }
            activeMediaPlayers.remove(category)

            val afd = context.assets.openFd(spec.assetPath)
            val player = MediaPlayer()
            val usage = if (category == AlarmCategory.URGENT) {
                AudioAttributes.USAGE_ALARM
            } else {
                AudioAttributes.USAGE_NOTIFICATION
            }
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(usage)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            player.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
            afd.close()

            var remaining = if (repeatCount == -1) 30 else (repeatCount.coerceIn(1, 10) - 1)
            if (category == AlarmCategory.URGENT) {
                activeUrgentRemainingRepeats = remaining
                lastUrgentRepeatEndMs = System.currentTimeMillis() + spec.durationMs.toLong()
                urgentAudioActiveUntilMs = maxOf(
                    urgentAudioActiveUntilMs,
                    System.currentTimeMillis() + spec.durationMs.toLong()
                )
            }
            player.setOnCompletionListener { mp ->
                if (activeMediaPlayers[category] === mp && remaining > 0) {
                    remaining -= 1
                    if (category == AlarmCategory.URGENT) {
                        activeUrgentRemainingRepeats = remaining
                        urgentAudioActiveUntilMs = maxOf(
                            urgentAudioActiveUntilMs,
                            System.currentTimeMillis() + spec.durationMs.toLong()
                        )
                    }
                    try {
                        mp.seekTo(0)
                        mp.start()
                    } catch (_: Exception) {
                        releaseCategoryPlayer(category, mp)
                    }
                } else {
                    releaseCategoryPlayer(category, mp)
                }
            }
            player.setOnErrorListener { mp, _, _ ->
                releaseCategoryPlayer(category, mp)
                true
            }
            player.prepare()
            player.start()
            activeMediaPlayers[category] = player
        } catch (_: Exception) {
            activeMediaPlayers.remove(category)
        }
    }

    private fun releaseCategoryPlayer(category: AlarmCategory, mp: MediaPlayer) {
        try { mp.release() } catch (_: Exception) {}
        if (activeMediaPlayers[category] === mp) {
            activeMediaPlayers.remove(category)
        }
    }

    private fun resolveConfiguredToneUri(
        context: Context,
        soundEnabled: Boolean,
        soundUriString: String?,
        channelId: String
    ): Uri? {
        if (!soundEnabled) return null
        if (soundUriString == SILENT_URI_SENTINEL) return null

        if (!soundUriString.isNullOrBlank()) {
            return try {
                Uri.parse(soundUriString)
            } catch (_: Exception) {
                null
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            return try {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                val channel = nm?.getNotificationChannel(channelId)
                if (channel != null) {
                    if (channel.importance == NotificationManager.IMPORTANCE_NONE) {
                        null
                    } else {
                        channel.sound
                    }
                } else {
                    RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                }
            } catch (_: Exception) {
                null
            }
        }
        return RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
    }

    private fun isChannelVibrationAllowed(context: Context, channelId: String): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            return try {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                val channel = nm?.getNotificationChannel(channelId)
                if (channel != null) {
                    channel.importance != NotificationManager.IMPORTANCE_NONE && channel.shouldVibrate()
                } else {
                    true
                }
            } catch (_: Exception) {
                true
            }
        }
        return true
    }

    private fun vibratePattern(context: Context, category: AlarmCategory) {
        try {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
                vm.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            }
            val effect = when (category) {
                AlarmCategory.URGENT -> VibrationEffect.createWaveform(longArrayOf(0, 180, 80, 180), -1)
                AlarmCategory.SMALL_PRICE -> VibrationEffect.createWaveform(longArrayOf(0, 80, 60, 80), -1)
                AlarmCategory.CHECK -> VibrationEffect.createOneShot(110L, VibrationEffect.DEFAULT_AMPLITUDE)
            }
            vibrator.vibrate(effect)
        } catch (_: Exception) {
        }
    }

    private fun acquireAudioFocus(context: Context) {
        try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val attributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()

                val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(attributes)
                    .setAcceptsDelayedFocusGain(false)
                    .setOnAudioFocusChangeListener { /* no-op */ }
                    .build()
                activeFocusRequest = focusRequest
                am.requestAudioFocus(focusRequest)
            } else {
                @Suppress("DEPRECATION")
                am.requestAudioFocus(null, AudioManager.STREAM_NOTIFICATION, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            }
        } catch (_: Exception) {
        }
    }

    private fun releaseAudioFocus(context: Context?) {
        val ctx = context ?: return
        try {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val req = activeFocusRequest as? AudioFocusRequest
                if (req != null) {
                    am.abandonAudioFocusRequest(req)
                    activeFocusRequest = null
                }
            } else {
                @Suppress("DEPRECATION")
                am.abandonAudioFocus(null)
            }
        } catch (_: Exception) {
        }
    }

    private fun speakTextQueued(context: Context, text: String, flush: Boolean = false) {
        try {
            if (!isTtsInitialized) {
                if (flush) pendingTtsTexts.clear()
                pendingTtsTexts.addLast(text)
                initTts(context)
                return
            }
            val queueMode = if (flush) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            textToSpeech?.speak(text, queueMode, null, "qc_tts_${System.nanoTime()}")
        } catch (_: Exception) {
        }
    }
}
