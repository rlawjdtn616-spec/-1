package com.quickcall.manager.alert

import android.app.Notification
import android.content.Context
import android.os.PowerManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.quickcall.manager.accessibility.QuickCallAccessibilityService
import com.quickcall.manager.model.AlarmCategory
import com.quickcall.manager.model.QuickCallStateRepository
import com.quickcall.manager.ocr.KeywordMatcher
import com.quickcall.manager.ocr.PriceParser
import com.quickcall.manager.ocr.QuickTypeClassifier
import com.quickcall.manager.sound.SoundPlayer

/**
 * 화면이 꺼져 있거나(AOD/Doze/잠금화면) 다른 앱이 화면을 가리고 있을 때도
 * 카카오 T 픽커 등의 시스템 푸시 알림을 직접 수신해 화면을 깨우고,
 * 알림 자체의 [수락] Action 즉시 실행 또는 잠금화면 전술 HUD 표시를 수행한다.
 */
class QuickCallNotificationListenerService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        ScreenOffOrderBridge.ensureWakeChannel(applicationContext)
        QuickCallStateRepository.addLog("알림 접근 서비스 연결됨 (화면 꺼짐/AOD 퀵 오더 즉시 감지 활성)")
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val pkg = sbn.packageName?.toString().orEmpty()
        if (pkg.isBlank() || pkg == packageName || pkg == "com.android.systemui") return

        val notification = sbn.notification ?: return
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return

        val uiState = QuickCallStateRepository.uiState.value
        if (!uiState.screenOffListenerEnabled || !uiState.alarmEnabled) return

        val extras = notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim().orEmpty()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.trim().orEmpty()

        val bodyBest = listOf(bigText, text, subText)
            .filter { it.isNotBlank() && !KeywordMatcher.isSelfAppOrNotificationLine(it) }
            .distinct()
            .joinToString(" · ")

        val rawParts = listOf(title, bodyBest)
            .filter { it.isNotBlank() && !KeywordMatcher.isSelfAppOrNotificationLine(it) }
        if (rawParts.isEmpty()) return

        val joinedText = rawParts.joinToString(" - ")
        if (KeywordMatcher.isSelfAppOrNotificationLine(joinedText)) return

        if (!ScreenOffOrderBridge.isCandidateOrderNotification(
                packageName = pkg,
                title = title,
                body = bodyBest,
                targetAllApps = uiState.targetAllApps,
                targetPackages = uiState.targetAppPackages
            )
        ) {
            return
        }

        val now = System.currentTimeMillis()
        if (!ScreenOffOrderBridge.shouldProcessNotificationKey(pkg, joinedText, now)) {
            return
        }

        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        val isScreenOff = pm?.isInteractive == false

        // 화면이 켜져 있을 때는 접근성 OCR/알림 감지 엔진이 메인으로 동작하므로
        // 여기서는 화면 꺼짐 상태(AOD/잠금화면)일 때만 화면 깨우기·잠금화면 HUD를 발령한다.
        if (!isScreenOff) return

        val quickType = QuickTypeClassifier.classifyRawLines(joinedText.lines())
        if (quickType.isNonQuickService) return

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
            recordCooldown = false,
            excludedKeywords = uiState.excludedKeywords,
            blacklistEnabled = uiState.blacklistEnabled,
            blacklistExceptionPriceWon = uiState.blacklistExceptionPriceWon,
            smallPriceAlarmEnabled = uiState.smallPriceAlarmEnabled
        )

        // 짧은 푸시 문구("카카오 T 픽커 - 8,700원 오더 수락")는 [퀵] 배지나 화물 크기 단어가
        // 생략되어 오므로 기준단가 및 소액 기준에 맞춰 긴급/소액/확인 카테고리를 분류한다.
        val isShortOrderPush = joinedText.contains("오더") ||
            joinedText.contains("수락") ||
            joinedText.contains("배정") ||
            joinedText.contains("콜")
        val primaryPrice = priceEval.primaryPriceWon
        val effectiveUrgentFloor = if (uiState.minPriceWon > 0) uiState.minPriceWon else PriceParser.DEFAULT_MIN_PRICE_WON
        val meetsPriceThreshold = !uiState.priceFilterEnabled ||
            (primaryPrice != null && primaryPrice >= uiState.minPriceWon)
        val smallThreshold = uiState.smallPriceThresholdWon.coerceAtLeast(100)
        val matchesSmallPriceRange = primaryPrice != null &&
            primaryPrice in 100 until smallThreshold &&
            (!uiState.priceFilterEnabled || primaryPrice < uiState.minPriceWon)

        val category = when {
            match.isBlacklisted && !match.isBlacklistExceptionHighProfit -> return
            match.isBlacklisted && match.isBlacklistExceptionHighProfit && uiState.checkAlarmEnabled -> AlarmCategory.CHECK
            uiState.urgentAlarmEnabled && (
                match.isUrgentCandidate ||
                    match.shouldTriggerNewAlert ||
                    (isShortOrderPush && meetsPriceThreshold && primaryPrice != null && primaryPrice >= effectiveUrgentFloor)
                ) -> AlarmCategory.URGENT
            uiState.smallPriceAlarmEnabled && (
                match.isSmallPriceCandidate ||
                    match.shouldTriggerSmallPriceAlert ||
                    (isShortOrderPush && matchesSmallPriceRange)
                ) -> AlarmCategory.SMALL_PRICE
            uiState.checkAlarmEnabled -> AlarmCategory.CHECK
            else -> return
        }

        // 화면 꺼짐 상태에서 긴급알림은 유지하고 소액 퀵 알림만 선택적으로 차단
        if (category == AlarmCategory.SMALL_PRICE && !uiState.screenOffSmallPriceEnabled) {
            QuickCallStateRepository.addLog(
                "[화면 꺼짐 소액 제외] 설정에 따라 소액 퀵 푸시(${primaryPrice?.let { PriceParser.formatWon(it) } ?: "단가 미확인"}) 화면 깨우기·알림 생략"
            )
            return
        }

        val cargoJoined = match.matchedCargoKeywords.joinToString("·")
        val decision = AlertFilterGate.evaluateCandidate(
            candidate = AlertFilterGate.OrderCandidate(
                appPackage = pkg,
                category = category,
                quickTypeLabel = quickType.displayLabel.ifBlank { "푸시 오더" },
                cargoLabel = cargoJoined,
                routeText = joinedText,
                priceWon = primaryPrice,
                priceSourceLabel = priceEval.primarySourceLabel.ifBlank { "알림 감지" },
                orderCode = match.detectedOrderCode,
                buttonVerified = false,
                isSingleOrderScreen = true
            ),
            nowMs = now,
            isUrgentAudioPlaying = SoundPlayer.isUrgentAudioPlaying(now),
            requireTwoFrameStability = false,
            isAutoTouchActive = uiState.autoTouchEnabled
        )

        when (decision.reasonCode) {
            AlertFilterGate.GateReasonCode.URGENT_FLOOD_GUARD -> {
                QuickCallStateRepository.recordUrgentFloodBlocked(AlertFilterGate.getUrgentFloodBlockedCount())
                return
            }
            AlertFilterGate.GateReasonCode.CHECK_FLOOD_GUARD -> {
                QuickCallStateRepository.recordCheckFloodBlocked(AlertFilterGate.getCheckFloodBlockedCount())
                return
            }
            AlertFilterGate.GateReasonCode.SMALL_PRICE_FLOOD_GUARD -> {
                QuickCallStateRepository.recordSmallPriceFloodBlocked(AlertFilterGate.getSmallPriceFloodBlockedCount())
                return
            }
            AlertFilterGate.GateReasonCode.UNVERIFIED_FLOOD_GUARD -> {
                QuickCallStateRepository.recordUnverifiedFloodBlocked(AlertFilterGate.getUnverifiedFloodBlockedCount())
                return
            }
            else -> {}
        }
        if (!decision.showBanner && category != AlarmCategory.URGENT) return

        val appLabel = ScreenOffOrderBridge.resolveAppLabel(applicationContext, pkg)
        val acceptAction = ScreenOffOrderBridge.findAcceptAction(notification)
        var autoAccepted = false

        val canAutoAcceptPush = uiState.screenOffAutoAcceptAction &&
            category == AlarmCategory.URGENT &&
            acceptAction != null &&
            priceEval.meetsCondition &&
            (match.conditionMatched || isShortOrderPush) &&
            (!uiState.priceFilterEnabled || (primaryPrice != null && primaryPrice >= uiState.minPriceWon))

        if (canAutoAcceptPush) {
            try {
                acceptAction!!.pendingIntent.send()
                autoAccepted = true
                QuickCallStateRepository.addLog(
                    "[화면 꺼짐 자동수락] $appLabel 알림 [${acceptAction.title}] 버튼 즉시 실행 성공 (${primaryPrice?.let { PriceParser.formatWon(it) } ?: "단가 미확인"})"
                )
            } catch (e: Exception) {
                QuickCallStateRepository.addLog(
                    "[화면 꺼짐 자동수락] 실행 실패: ${e.message ?: "PendingIntent 오류"}"
                )
            }
        }

        val categoryLabel = when (category) {
            AlarmCategory.URGENT -> "긴급 오더"
            AlarmCategory.SMALL_PRICE -> "소액 오더"
            AlarmCategory.CHECK -> "확인 오더"
        }

        val categoryDisplaySeconds = when {
            decision.showUncertainBanner -> uiState.unverifiedDisplaySeconds
            category == AlarmCategory.URGENT -> uiState.urgentDisplaySeconds
            category == AlarmCategory.SMALL_PRICE -> uiState.smallPriceDisplaySeconds
            else -> uiState.confirmDisplaySeconds
        }.coerceIn(5, 300)

        val payload = ScreenOffOrderBridge.ScreenOffPayload(
            id = "sbn_${sbn.key?.hashCode() ?: 0}_$now",
            packageName = pkg,
            appLabel = appLabel,
            rawText = joinedText,
            titleText = title.ifBlank { appLabel },
            priceWon = primaryPrice,
            category = category,
            categoryLabel = categoryLabel,
            contentIntent = notification.contentIntent,
            acceptActionIntent = acceptAction?.pendingIntent,
            acceptActionTitle = acceptAction?.title,
            createdAtMs = now,
            confidenceScore = decision.confidenceScore.coerceAtLeast(if (isShortOrderPush) 85 else 60),
            autoAccepted = autoAccepted,
            isTest = false,
            displaySeconds = categoryDisplaySeconds
        )

        QuickCallStateRepository.addLog(
            "[화면 꺼짐 알림 감지] $appLabel · $categoryLabel · ${primaryPrice?.let { PriceParser.formatWon(it) } ?: "단가 확인"} · \"$joinedText\""
        )

        val isUnlockedOrSwipe = ScreenOffOrderBridge.isUnlockedOrSwipeOnly(applicationContext)
        val shouldDirectWakeAndAutoAccept = uiState.screenOffUnlockedDirectAccept &&
            uiState.autoTouchEnabled &&
            !autoAccepted &&
            isUnlockedOrSwipe &&
            (category == AlarmCategory.URGENT || (category == AlarmCategory.CHECK && priceEval.meetsCondition))

        // 잠금해제 시 자동터치가 바로 이어지도록 60초 윈도우 준비
        if (uiState.screenOffAutoOpenOnWake || uiState.autoTouchEnabled || shouldDirectWakeAndAutoAccept) {
            ScreenOffOrderBridge.armUnlockAutoTouch()
        }

        if (shouldDirectWakeAndAutoAccept) {
            QuickCallAccessibilityService.getInstance()?.onUnlockedScreenWakeForOrder(pkg)
            QuickCallStateRepository.addLog(
                "[잠금해제 즉시 자동수락] 잠금 없음·해제 상태 확인 -> 화면 깨움 + $appLabel 즉시 열기 + 자동터치 최우선 실행"
            )
            ScreenOffOrderBridge.wakeScreenAndPostFullScreenAlert(
                context = applicationContext,
                payload = payload,
                autoWake = uiState.screenOffWakeEnabled,
                playSound = true,
                directOpenAndFinish = true
            )
            if (!uiState.screenOffWakeEnabled) {
                notification.contentIntent?.let { ci ->
                    try {
                        ci.send()
                    } catch (_: Exception) {
                    }
                }
            }
            return
        }

        ScreenOffOrderBridge.wakeScreenAndPostFullScreenAlert(
            context = applicationContext,
            payload = payload,
            autoWake = uiState.screenOffWakeEnabled,
            playSound = true,
            directOpenAndFinish = false
        )

        // 옵션: 화면 깨움과 동시에 알림 열기 시도 (보안 잠금 시 시스템이 잠금해제를 요청)
        if (uiState.screenOffAutoOpenOnWake && !autoAccepted) {
            notification.contentIntent?.let { ci ->
                try {
                    ci.send()
                } catch (_: Exception) {
                }
            }
        }
    }
}
