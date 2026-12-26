import { useEffect, useMemo, useRef, useState } from 'react';
import {
  AlertTriangle,
  BellRing,
  CheckCircle2,
  Lock,
  Moon,
  Pause,
  Play,
  RotateCw,
  ShieldAlert,
  Smartphone,
  Square,
  Tablet,
  Trash2,
  Volume2,
  VolumeX,
} from 'lucide-react';
import {
  CARGO_KEYWORD_OPTIONS,
  CargoKeywordId,
  classifyQuickTypeFromOcrLines,
  computeFold5Geometry,
  evaluatePricesFromOcrLines,
  FoldMode,
  formatWon,
  matchCargoSizesFromText,
  Orientation,
  QUICK_TYPE_OPTIONS,
  QuickTypeId,
  SIMULATOR_SCENARIOS,
} from '../data/simulatorScenarios';
import {
  AutoTouchHudMode,
  ConfidenceGradeKo,
  CyberpunkBannerStack,
  CyberSpecBanner,
} from './CyberpunkBannerStack';
import {
  buildAlertCenterCssVars,
  formatUrgentDurationLabel,
  OpticalLedLightBar,
  UrgentAlertOptions,
  UrgentFullscreenOverlays,
  UrgentOptionsAndLearningPanel,
} from './UrgentAlertExperience';
import {
  AnalyticsSampleRecord,
  DeepLearningSnapshot,
  getReasonLabelKo,
  OrderClassCategory,
  triggerTextDownload,
  webDeepLearningEngine,
} from '../utils/orderDeepLearningEngine';
import { playAlertSound, stopAlertSound } from '../utils/alertCenterAudio';
import {
  ALERT_CENTER_SOUNDS,
  ALERT_COOLDOWN_OPTIONS,
  ALERT_DISPLAY_DURATION_OPTIONS,
} from '../data/alertCenterSounds';
import { APP_VERSION, VERSION_CHANGELOG_INLINE } from '../data/appVersion';

type OcrRunState = 'idle' | 'running' | 'paused';

interface LogEntry {
  id: number;
  time: string;
  message: string;
  kind: 'info' | 'detect' | 'error' | 'click';
}

function nowTimeString(): string {
  return new Date().toLocaleTimeString('ko-KR', {
    hour12: false,
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
  });
}

type SoundProfileId = 'system' | 'chime' | 'bell' | 'siren' | 'silent';

const SOUND_PROFILE_OPTIONS: Array<{ id: SoundProfileId; label: string }> = [
  { id: 'system', label: '시스템 기본음' },
  { id: 'chime', label: '맑은 차임' },
  { id: 'bell', label: '짧은 벨' },
  { id: 'siren', label: '강한 경보' },
  { id: 'silent', label: '무음' },
];

const APP_FILTER_CHOICES = ['카카오 T 픽커', '배민커넥트', '쿠팡이츠 배달파트너', '부릉·바로고'] as const;

function playConfiguredTone(profile: SoundProfileId): void {
  if (profile === 'silent') return;
  try {
    const AudioCtx =
      window.AudioContext ||
      (window as unknown as { webkitAudioContext: typeof AudioContext }).webkitAudioContext;
    if (!AudioCtx) return;
    const ctx = new AudioCtx();
    const osc = ctx.createOscillator();
    const gain = ctx.createGain();

    if (profile === 'siren') {
      osc.type = 'sawtooth';
      osc.frequency.setValueAtTime(880, ctx.currentTime);
      osc.frequency.linearRampToValueAtTime(1240, ctx.currentTime + 0.12);
      osc.frequency.linearRampToValueAtTime(880, ctx.currentTime + 0.24);
      gain.gain.setValueAtTime(0.1, ctx.currentTime);
      gain.gain.exponentialRampToValueAtTime(0.001, ctx.currentTime + 0.28);
      osc.connect(gain);
      gain.connect(ctx.destination);
      osc.start();
      osc.stop(ctx.currentTime + 0.28);
    } else if (profile === 'chime') {
      osc.type = 'sine';
      osc.frequency.setValueAtTime(659.25, ctx.currentTime);
      osc.frequency.setValueAtTime(880, ctx.currentTime + 0.08);
      gain.gain.setValueAtTime(0.09, ctx.currentTime);
      gain.gain.exponentialRampToValueAtTime(0.001, ctx.currentTime + 0.24);
      osc.connect(gain);
      gain.connect(ctx.destination);
      osc.start();
      osc.stop(ctx.currentTime + 0.24);
    } else if (profile === 'bell') {
      osc.type = 'triangle';
      osc.frequency.setValueAtTime(523.25, ctx.currentTime);
      osc.frequency.setValueAtTime(783.99, ctx.currentTime + 0.09);
      gain.gain.setValueAtTime(0.1, ctx.currentTime);
      gain.gain.exponentialRampToValueAtTime(0.001, ctx.currentTime + 0.26);
      osc.connect(gain);
      gain.connect(ctx.destination);
      osc.start();
      osc.stop(ctx.currentTime + 0.26);
    } else {
      osc.type = 'sine';
      osc.frequency.setValueAtTime(587.33, ctx.currentTime);
      osc.frequency.setValueAtTime(783.99, ctx.currentTime + 0.07);
      gain.gain.setValueAtTime(0.07, ctx.currentTime);
      gain.gain.exponentialRampToValueAtTime(0.001, ctx.currentTime + 0.2);
      osc.connect(gain);
      gain.connect(ctx.destination);
      osc.start();
      osc.stop(ctx.currentTime + 0.2);
    }
  } catch {
    // 오디오 컨텍스트 제한 환경에서는 무시
  }
}

function speakKorean(text: string, interrupt = true): void {
  try {
    if (typeof window === 'undefined' || !('speechSynthesis' in window)) return;
    if (interrupt) {
      window.speechSynthesis.cancel();
    }
    const utterance = new SpeechSynthesisUtterance(text);
    utterance.lang = 'ko-KR';
    utterance.rate = 1.15;
    window.speechSynthesis.speak(utterance);
  } catch {
    // 음성 합성 지원 안 됨
  }
}

export function Fold5Simulator() {
  const [foldMode, setFoldMode] = useState<FoldMode>('cover');
  const [orientation, setOrientation] = useState<Orientation>('portrait');
  const [scenarioId, setScenarioId] = useState<string>(SIMULATOR_SCENARIOS[0].id);

  const [runState, setRunState] = useState<OcrRunState>('running');
  const [controllerPage, setControllerPage] = useState<'filter' | 'alarms' | 'banner' | 'dl' | 'logs'>('filter');
  const [alarmCardFilter, setAlarmCardFilter] = useState<'all' | 'urgent' | 'check' | 'small'>('all');
  const [alarmEnabled, setAlarmEnabled] = useState<boolean>(true);
  const [ocrAlarmEnabled, setOcrAlarmEnabled] = useState<boolean>(true);

  // 긴급알람 / 확인알람 / 소액 퀵 알람 완전 독립 설정
  const [urgentAlarmEnabled, setUrgentAlarmEnabled] = useState<boolean>(true);
  const [checkAlarmEnabled, setCheckAlarmEnabled] = useState<boolean>(true);
  const [smallPriceAlarmEnabled, setSmallPriceAlarmEnabled] = useState<boolean>(true);

  const [urgentSoundEnabled, setUrgentSoundEnabled] = useState<boolean>(true);
  const [checkSoundEnabled, setCheckSoundEnabled] = useState<boolean>(true);
  const [smallPriceSoundEnabled, setSmallPriceSoundEnabled] = useState<boolean>(true);

  const [urgentSoundProfile, setUrgentSoundProfile] = useState<SoundProfileId>('system');
  const [checkSoundProfile, setCheckSoundProfile] = useState<SoundProfileId>('chime');
  const [smallPriceSoundProfile, setSmallPriceSoundProfile] = useState<SoundProfileId>('bell');

  const [urgentTargetAllApps, setUrgentTargetAllApps] = useState<boolean>(true);
  const [urgentTargetApps, setUrgentTargetApps] = useState<string[]>(['카카오 T 픽커']);
  const [checkTargetAllApps, setCheckTargetAllApps] = useState<boolean>(true);
  const [checkTargetApps, setCheckTargetApps] = useState<string[]>(['카카오 T 픽커']);
  const [smallPriceTargetAllApps, setSmallPriceTargetAllApps] = useState<boolean>(true);
  const [smallPriceTargetApps, setSmallPriceTargetApps] = useState<string[]>(['카카오 T 픽커']);

  const [showOverlayBoxes, setShowOverlayBoxes] = useState<boolean>(true);
  const [accessibilityConnected, setAccessibilityConnected] = useState<boolean>(true);
  const [autoTouchEnabled, setAutoTouchEnabled] = useState<boolean>(true);
  // 화면 꺼짐(AOD/잠금화면) 알림 감지·깨우기·수락 시뮬레이션 (v2.1.0)
  const [screenOffListenerEnabled, setScreenOffListenerEnabled] = useState<boolean>(true);
  const [screenOffWakeEnabled, setScreenOffWakeEnabled] = useState<boolean>(true);
  const [screenOffAutoAcceptAction, setScreenOffAutoAcceptAction] = useState<boolean>(true);
  const [screenOffAutoOpenOnWake, setScreenOffAutoOpenOnWake] = useState<boolean>(false);
  const [screenOffUnlockedDirectAccept, setScreenOffUnlockedDirectAccept] = useState<boolean>(true);
  const [screenOffSimLockMode, setScreenOffSimLockMode] = useState<'unlocked' | 'secure'>('unlocked');
  const [screenOffSmallPriceEnabled, setScreenOffSmallPriceEnabled] = useState<boolean>(true);
  const [screenOffPhase, setScreenOffPhase] = useState<null | 'pill' | 'woken'>(null);
  const [screenOffAutoAccepted, setScreenOffAutoAccepted] = useState<boolean>(false);
  const [screenOffCountdown, setScreenOffCountdown] = useState<number>(30);
  const screenOffWakeTimerRef = useRef<number | null>(null);

  const runScreenOffSimulation = () => {
    if (screenOffWakeTimerRef.current) {
      window.clearTimeout(screenOffWakeTimerRef.current);
      screenOffWakeTimerRef.current = null;
    }
    if (screenOffPhase !== null) {
      setScreenOffPhase(null);
      setScreenOffAutoAccepted(false);
      return;
    }
    setScreenOffPhase('pill');
    setScreenOffAutoAccepted(false);
    setScreenOffCountdown(Math.max(5, Math.min(300, urgentOptions.displaySeconds)));
    appendLog('[화면 꺼짐 AOD] 검은 화면 상단 알림 캡슐 수신: "카카오 T 픽커 - 8,700원 오더 수락"', 'detect');
    if (!screenOffListenerEnabled) {
      appendLog('[화면 꺼짐 감지 OFF] 알림 접근 감지가 꺼져 있어 화면을 깨우지 않습니다.', 'info');
      return;
    }
    screenOffWakeTimerRef.current = window.setTimeout(() => {
      if (screenOffSimLockMode === 'unlocked' && screenOffUnlockedDirectAccept && autoTouchEnabled) {
        if (screenOffWakeEnabled) {
          setScreenOffPhase(null);
          setSimulatedActiveApp('카카오 T 픽커');
          setFloatingCardAssigned(false);
          exhaustedCardKeyRef.current = '';
          setScenarioId(SIMULATOR_SCENARIOS[0].id);
          if (runState !== 'running') setRunState('running');
          if (urgentSoundEnabled) {
            playAlertSound({
              soundIndex: urgentOptions.soundIndex,
              repeat: urgentOptions.soundRepeat,
              onCycleStart: (ts) => setAudioCycleStartPerfMs(ts),
            });
          }
          appendLog(
            '[잠금해제 즉시 자동수락] 잠금 없음·해제 상태 확인 -> 화면 깨움 + 카카오 T 픽커 즉시 열기 + 자동터치 최우선 실행',
            'click'
          );
        } else {
          appendLog('[화면 깨우기 OFF] 자동 화면 깨우기가 꺼져 있어 AOD 상태를 유지합니다.', 'info');
        }
        return;
      }
      if (screenOffAutoAcceptAction) {
        setScreenOffAutoAccepted(true);
        appendLog('[화면 꺼짐 자동수락] 알림 자체 [수락] 버튼 PendingIntent 즉시 실행 완료 (8,700원)', 'click');
      }
      if (screenOffWakeEnabled) {
        setScreenOffPhase('woken');
        if (urgentSoundEnabled) {
          playAlertSound({
            soundIndex: urgentOptions.soundIndex,
            repeat: urgentOptions.soundRepeat,
            onCycleStart: (ts) => setAudioCycleStartPerfMs(ts),
          });
        }
        appendLog('[화면 깨우기] WakeLock + fullScreenIntent 발령 → 잠금화면 전술 HUD 표시됨', 'detect');
      } else {
        appendLog('[화면 깨우기 OFF] 자동 화면 깨우기가 꺼져 있어 검은 AOD 상태를 유지합니다.', 'info');
      }
    }, 950);
  };
  useEffect(() => {
    return () => {
      if (screenOffWakeTimerRef.current) window.clearTimeout(screenOffWakeTimerRef.current);
    };
  }, []);
  useEffect(() => {
    if (screenOffPhase !== 'woken') return;
    const id = window.setInterval(() => {
      setScreenOffCountdown((prev) => {
        if (prev <= 1) {
          setScreenOffPhase(null);
          return 0;
        }
        return prev - 1;
      });
    }, 1000);
    return () => window.clearInterval(id);
  }, [screenOffPhase]);
  const [autoTouchStatusMessage, setAutoTouchStatusMessage] = useState<string>(
    "자동 인식·터치 작동 중 (화면 공유 없이 감지 · 최대 15회 터치 · 옵션 유지)"
  );
  const [targetAllApps, setTargetAllApps] = useState<boolean>(true);
  const [selectedTargetApps, setSelectedTargetApps] = useState<string[]>(['카카오 T 픽커']);
  const [simulatedActiveApp, setSimulatedActiveApp] = useState<string>('카카오 T 픽커');
  const [floatingTopPct, setFloatingTopPct] = useState<number>(38);
  const [floatingCardAssigned, setFloatingCardAssigned] = useState<boolean>(false);
  const [floatingCardDetailsOnly, setFloatingCardDetailsOnly] = useState<boolean>(false);
  const [floatingDelayedAcceptMode, setFloatingDelayedAcceptMode] = useState<boolean>(false);
  const [autoTouchAttemptCount, setAutoTouchAttemptCount] = useState<number>(0);
  const [tapCirclePos, setTapCirclePos] = useState<{ xPct: number; yPct: number } | null>(null);
  const [autoTouchHudMode, setAutoTouchHudMode] = useState<AutoTouchHudMode>('statusbar');
  const [urgentFloodGuardEnabled, setUrgentFloodGuardEnabled] = useState<boolean>(true);
  const [urgentFloodCooldownMs, setUrgentFloodCooldownMs] = useState<number>(2500);
  const [urgentFloodMaxInWindow, setUrgentFloodMaxInWindow] = useState<number>(2);
  const [urgentFloodBlockedCount, setUrgentFloodBlockedCount] = useState<number>(0);

  const [checkFloodGuardEnabled, setCheckFloodGuardEnabled] = useState<boolean>(true);
  const [checkFloodCooldownMs, setCheckFloodCooldownMs] = useState<number>(2500);
  const [checkFloodMaxInWindow, setCheckFloodMaxInWindow] = useState<number>(2);
  const [checkFloodBlockedCount, setCheckFloodBlockedCount] = useState<number>(0);

  const [smallPriceFloodGuardEnabled, setSmallPriceFloodGuardEnabled] = useState<boolean>(true);
  const [smallPriceFloodCooldownMs, setSmallPriceFloodCooldownMs] = useState<number>(2500);
  const [smallPriceFloodMaxInWindow, setSmallPriceFloodMaxInWindow] = useState<number>(2);
  const [smallPriceFloodBlockedCount, setSmallPriceFloodBlockedCount] = useState<number>(0);

  const [unverifiedFloodGuardEnabled, setUnverifiedFloodGuardEnabled] = useState<boolean>(true);
  const [unverifiedFloodCooldownMs, setUnverifiedFloodCooldownMs] = useState<number>(3000);
  const [unverifiedFloodMaxInWindow, setUnverifiedFloodMaxInWindow] = useState<number>(1);
  const [unverifiedFloodBlockedCount, setUnverifiedFloodBlockedCount] = useState<number>(0);

  const [confirmDisplaySeconds, setConfirmDisplaySeconds] = useState<number>(30);
  const [smallPriceDisplaySeconds, setSmallPriceDisplaySeconds] = useState<number>(30);
  const [unverifiedDisplaySeconds, setUnverifiedDisplaySeconds] = useState<number>(20);

  const [autoTouchSpeedMode, setAutoTouchSpeedMode] = useState<'INSTANT' | 'FAST' | 'AVERAGE' | 'SAFE'>('AVERAGE');
  const [autoTouchBurstEnabled, setAutoTouchBurstEnabled] = useState<boolean>(false);
  const [autoTouchBurstCount, setAutoTouchBurstCount] = useState<number>(2);

  const [checkCooldownSeconds, setCheckCooldownSeconds] = useState<number>(30);
  const [smallPriceCooldownSeconds, setSmallPriceCooldownSeconds] = useState<number>(30);
  const [categoryCooldownRemain, setCategoryCooldownRemain] = useState<{
    URGENT: number;
    CHECK: number;
    SMALL_PRICE: number;
  }>({ URGENT: 0, CHECK: 0, SMALL_PRICE: 0 });

  const [enabledQuickTypes, setEnabledQuickTypes] = useState<QuickTypeId[]>([
    '일반',
    '예약',
    '급송',
    '반나절',
    '제휴',
    '비즈',
  ]);
  const [enabledCargoKeywords, setEnabledCargoKeywords] = useState<CargoKeywordId[]>(['초소형', '소형', '중형']);

  const [priceFilterEnabled, setPriceFilterEnabled] = useState<boolean>(true);
  const [minPriceWon, setMinPriceWon] = useState<number>(6000);
  const [minPriceInput, setMinPriceInput] = useState<string>('6000');
  const [smallPriceThresholdWon, setSmallPriceThresholdWon] = useState<number>(6000);
  const [smallPriceThresholdInput, setSmallPriceThresholdInput] = useState<string>('6000');

  const [blacklistEnabled, setBlacklistEnabled] = useState<boolean>(true);
  const [excludedKeywordsInput, setExcludedKeywordsInput] = useState<string>('생수, 케이크');
  const [excludedKeywords, setExcludedKeywords] = useState<string[]>(['생수', '케이크']);
  const [blacklistExceptionPriceWon, setBlacklistExceptionPriceWon] = useState<number>(25000);
  const [blacklistExceptionInput, setBlacklistExceptionInput] = useState<string>('25000');
  const [ttsEnabled, setTtsEnabled] = useState<boolean>(true);

  const [lastDetectedSummary, setLastDetectedSummary] = useState<string>('없음');
  const [lastDetectedTime, setLastDetectedTime] = useState<string>('');
  const [clickConsumedForFrame, setClickConsumedForFrame] = useState<boolean>(false);
  const [clickStatusMessage, setClickStatusMessage] = useState<string>('사용자 확인 대기 중');
  const [bannerAlerts, setBannerAlerts] = useState<{
    urgent: { title: string; body: string } | null;
    check: { title: string; body: string } | null;
    smallPrice: { title: string; body: string } | null;
  }>({ urgent: null, check: null, smallPrice: null });
  const [specBanners, setSpecBanners] = useState<CyberSpecBanner[]>([]);
  const [confidenceSimMode, setConfidenceSimMode] = useState<'auto' | 'high' | 'mid' | 'low'>('auto');
  const [burstModeSim, setBurstModeSim] = useState<boolean>(false);
  const [reducedMotionSim, setReducedMotionSim] = useState<boolean>(false);
  const [urgentOptions, setUrgentOptions] = useState<UrgentAlertOptions>({
    style: 'PREMIUM_HUD',
    introEnabled: false,
    screenBandEnabled: true,
    bandGlow: 1.0,
    displaySeconds: 15,
    keepBannerAfterAccept: true,
    calmMode: false,
    autoCaptureLearningEnabled: true,
    autoCaptureGalleryEnabled: true,
    ledPattern: 'x',
    ledColor: 'q',
    ledCustomColor: '#ff1428',
    ledEmission: 'localizer',
    ledLensEnabled: true,
    ledLensStyle: 'triangle',
    ledHazardStripe: false,
    ledTriangleMode: 'flash',
    ledLensStrobe: 'sync',
    ledLensColor: 'auto',
    ledLensCustomColor: '#ffffff',
    ledDotMatrix: 'full',
    ledCellFillMode: 'pattern',
    ledModuleMask: [true, true, true, true, true, true, true, true],
    ledModuleColors: [null, null, null, null, null, null, null, null],
    ledModuleColorFlow: 'fixed',
    ledFrameMode: 'frame_plus',
    ledFramePattern: 'solid',
    ledFrameColor: 'red',
    ledFrameCustomColor: '#ff1428',
    ledFrameIntensityPercent: 140,
    ledDotColor: 'auto',
    ledDotCustomColor: '#ffffff',
    ledDotIntensityPercent: 130,
    ledDotPulseSpeedMs: 450,
    ledDotPulseDepthPercent: 85,
    ledAudioSync: 'pulse',
    ledBrightnessNit: 2600,
    ledGlowPercent: 140,
    ledCrossFlarePercent: 100,
    ledSaturationPercent: 160,
    ledStrobeSpeed: 'urgent',
    flashLevel: 'high',
    soundIndex: 0,
    soundRepeat: 1,
    confirmSoundIndex: 21,
    confirmSoundRepeat: 1,
    cooldownSeconds: 30,
  });
  const [urgentShowIntro, setUrgentShowIntro] = useState<boolean>(false);
  const [urgentSettling, setUrgentSettling] = useState<boolean>(false);
  const [urgentLeaving, setUrgentLeaving] = useState<boolean>(false);
  const [urgentStartedAtMs, setUrgentStartedAtMs] = useState<number>(() => Date.now());
  const [urgentTriggerKey, setUrgentTriggerKey] = useState<number>(1);
  const [audioCycleStartPerfMs, setAudioCycleStartPerfMs] = useState<number>(0);
  const [reAlertBlockedMsg, setReAlertBlockedMsg] = useState<string | null>(null);
  const [idleSuppressRemainingSec, setIdleSuppressRemainingSec] = useState<number>(0);
  const [dlSnapshot, setDlSnapshot] = useState<DeepLearningSnapshot>(() =>
    webDeepLearningEngine.getSnapshot()
  );
  const [sampleRecords, setSampleRecords] = useState<AnalyticsSampleRecord[]>(() => {
    try {
      if (typeof window === 'undefined') return [];
      const raw = window.localStorage.getItem('quickcall_analytics_samples_v2');
      if (!raw) return [];
      const parsed = JSON.parse(raw);
      return Array.isArray(parsed) ? (parsed as AnalyticsSampleRecord[]).slice(0, 500) : [];
    } catch {
      return [];
    }
  });
  const [logs, setLogs] = useState<LogEntry[]>([
    {
      id: 1,
      time: nowTimeString(),
      message: `시뮬레이터 준비됨 (v${APP_VERSION} · 5대 정교 분류·걸러짐 사유 분석 · 갤러리 자동저장 · JSON/CSV 내보내기)`,
      kind: 'info',
    },
  ]);

  const lastFingerprintRef = useRef<string>('');
  const lastAlertedOrderKeyRef = useRef<string>('');
  const alertedSessionKeysRef = useRef<Set<string>>(new Set());
  const activeScenarioSessionRef = useRef<string>('');
  const exhaustedCardKeyRef = useRef<string>('');
  const awaitingAutoTransitionRef = useRef<boolean>(false);
  const autoTouchCountRef = useRef<number>(0);
  const logCounterRef = useRef<number>(2);
  const audioTimersRef = useRef<number[]>([]);
  const urgentLifecycleTimersRef = useRef<number[]>([]);
  const reAlertTimerRef = useRef<number | null>(null);
  const idleCountdownTimerRef = useRef<number | null>(null);
  const dlCapturedFingerprintsRef = useRef<Set<string>>(new Set());
  const dismissedOrderIdsRef = useRef<Set<string>>(new Set());
  const reAlertedOrderIdsRef = useRef<Set<string>>(new Set());
  const lastUrgentSoundAtRef = useRef<number>(0);
  const urgentSoundTimestampsRef = useRef<number[]>([]);
  const lastCheckSoundAtRef = useRef<number>(0);
  const checkSoundTimestampsRef = useRef<number[]>([]);
  const lastSmallPriceSoundAtRef = useRef<number>(0);
  const smallPriceSoundTimestampsRef = useRef<number[]>([]);
  const lastUnverifiedSoundAtRef = useRef<number>(0);
  const unverifiedSoundTimestampsRef = useRef<number[]>([]);
  const lastCategoryRingAtRef = useRef<{ URGENT: number; CHECK: number; SMALL_PRICE: number }>({
    URGENT: 0,
    CHECK: 0,
    SMALL_PRICE: 0,
  });

  const scenario = useMemo(
    () => SIMULATOR_SCENARIOS.find((s) => s.id === scenarioId) ?? SIMULATOR_SCENARIOS[0],
    [scenarioId]
  );

  const geometry = useMemo(() => computeFold5Geometry(foldMode, orientation), [foldMode, orientation]);

  const appendLog = (message: string, kind: LogEntry['kind']) => {
    const id = logCounterRef.current++;
    setLogs((prev) => [{ id, time: nowTimeString(), message, kind }, ...prev].slice(0, 40));
  };

  useEffect(() => {
    try {
      if (typeof window === 'undefined') return;
      window.localStorage.setItem(
        'quickcall_analytics_samples_v2',
        JSON.stringify(sampleRecords.slice(0, 500))
      );
    } catch {
      // ignore quota errors
    }
  }, [sampleRecords]);

  const recordFilteredReason = (params: {
    sessionKey: string;
    reason: string;
    priceWon: number | null;
    summary: string;
    detail?: string;
    score?: number;
    mode?: string;
  }) => {
    const dedupeKey = `FILTERED|${params.sessionKey}|${params.reason}`;
    if (alertedSessionKeysRef.current.has(dedupeKey)) return;
    alertedSessionKeysRef.current.add(dedupeKey);
    const entry: AnalyticsSampleRecord = {
      id: logCounterRef.current++,
      time: nowTimeString(),
      timestampMs: Date.now(),
      category: 'FILTERED',
      priceWon: params.priceWon,
      score: params.score ?? 0,
      grade: (params.score ?? 0) >= 85 ? '인식' : (params.score ?? 0) >= 60 ? '중간' : '낮음',
      mode: params.mode ?? 'FILTERED_OUT',
      reason: params.reason,
      reasonKo: getReasonLabelKo(params.reason, params.detail),
      detail: params.detail,
      summary: params.summary,
      source: 'SIMULATOR',
    };
    setSampleRecords((prev) => [entry, ...prev].slice(0, 500));
  };

  const getCategoryCooldownSec = (category: 'URGENT' | 'CHECK' | 'SMALL_PRICE'): number => {
    if (category === 'URGENT') return urgentOptions.cooldownSeconds;
    if (category === 'CHECK') return checkCooldownSeconds;
    return smallPriceCooldownSeconds;
  };

  const recordCategoryRing = (category: 'URGENT' | 'CHECK' | 'SMALL_PRICE') => {
    lastCategoryRingAtRef.current[category] = Date.now();
  };

  const canEmitWithCategoryCooldown = (
    category: 'URGENT' | 'CHECK' | 'SMALL_PRICE',
    sourceLabel: string
  ): boolean => {
    const cdSec = getCategoryCooldownSec(category);
    if (cdSec <= 0) return true;
    const lastAt = lastCategoryRingAtRef.current[category];
    if (lastAt <= 0) return true;
    const elapsedMs = Date.now() - lastAt;
    if (elapsedMs < cdSec * 1000) {
      const remain = Math.max(1, Math.ceil((cdSec * 1000 - elapsedMs) / 1000));
      const catKo = category === 'URGENT' ? '긴급' : category === 'CHECK' ? '확인' : '소액';
      appendLog(`⏳ [${catKo} 쿨타임 차단] ${sourceLabel} (설정 ${cdSec}초 · 남은 ${remain}초)`, 'info');
      return false;
    }
    return true;
  };

  const canEmitUrgentWithFloodGuard = (sourceLabel: string): boolean => {
    if (!urgentFloodGuardEnabled) {
      return true;
    }
    const now = Date.now();
    const recent = urgentSoundTimestampsRef.current.filter((ts) => now - ts <= 20_000);
    urgentSoundTimestampsRef.current = recent;
    const withinCooldown =
      lastUrgentSoundAtRef.current > 0 && now - lastUrgentSoundAtRef.current < urgentFloodCooldownMs;
    const exceedsWindowCap = recent.length >= urgentFloodMaxInWindow;
    if (withinCooldown || exceedsWindowCap) {
      const cdLabel = `${(urgentFloodCooldownMs / 1000).toFixed(1).replace(/\.0$/, '')}초 쿨다운`;
      setUrgentFloodBlockedCount((prev) => {
        const next = prev + 1;
        appendLog(
          `🛡️ [긴급 폭주 차단 #${next}] ${sourceLabel} (${withinCooldown ? cdLabel : `20초 ${urgentFloodMaxInWindow}건 상한`})`,
          'info'
        );
        return next;
      });
      return false;
    }
    lastUrgentSoundAtRef.current = now;
    urgentSoundTimestampsRef.current = [...recent, now];
    return true;
  };

  const canEmitCheckWithFloodGuard = (sourceLabel: string): boolean => {
    if (!checkFloodGuardEnabled) {
      return true;
    }
    const now = Date.now();
    const recent = checkSoundTimestampsRef.current.filter((ts) => now - ts <= 20_000);
    checkSoundTimestampsRef.current = recent;
    const withinCooldown =
      lastCheckSoundAtRef.current > 0 && now - lastCheckSoundAtRef.current < checkFloodCooldownMs;
    const exceedsWindowCap = recent.length >= checkFloodMaxInWindow;
    if (withinCooldown || exceedsWindowCap) {
      const cdLabel = `${(checkFloodCooldownMs / 1000).toFixed(1).replace(/\.0$/, '')}초 쿨다운`;
      setCheckFloodBlockedCount((prev) => {
        const next = prev + 1;
        appendLog(
          `🛡️ [확인 폭주 차단 #${next}] ${sourceLabel} (${withinCooldown ? cdLabel : `20초 ${checkFloodMaxInWindow}건 상한`})`,
          'info'
        );
        return next;
      });
      return false;
    }
    lastCheckSoundAtRef.current = now;
    checkSoundTimestampsRef.current = [...recent, now];
    return true;
  };

  const canEmitSmallPriceWithFloodGuard = (sourceLabel: string): boolean => {
    if (!smallPriceFloodGuardEnabled) {
      return true;
    }
    const now = Date.now();
    const recent = smallPriceSoundTimestampsRef.current.filter((ts) => now - ts <= 20_000);
    smallPriceSoundTimestampsRef.current = recent;
    const withinCooldown =
      lastSmallPriceSoundAtRef.current > 0 && now - lastSmallPriceSoundAtRef.current < smallPriceFloodCooldownMs;
    const exceedsWindowCap = recent.length >= smallPriceFloodMaxInWindow;
    if (withinCooldown || exceedsWindowCap) {
      const cdLabel = `${(smallPriceFloodCooldownMs / 1000).toFixed(1).replace(/\.0$/, '')}초 쿨다운`;
      setSmallPriceFloodBlockedCount((prev) => {
        const next = prev + 1;
        appendLog(
          `🛡️ [소액 폭주 차단 #${next}] ${sourceLabel} (${withinCooldown ? cdLabel : `20초 ${smallPriceFloodMaxInWindow}건 상한`})`,
          'info'
        );
        return next;
      });
      return false;
    }
    lastSmallPriceSoundAtRef.current = now;
    smallPriceSoundTimestampsRef.current = [...recent, now];
    return true;
  };

  const canEmitUnverifiedWithFloodGuard = (sourceLabel: string): boolean => {
    if (!unverifiedFloodGuardEnabled) {
      return true;
    }
    const now = Date.now();
    const recent = unverifiedSoundTimestampsRef.current.filter((ts) => now - ts <= 20_000);
    unverifiedSoundTimestampsRef.current = recent;
    const withinCooldown =
      lastUnverifiedSoundAtRef.current > 0 && now - lastUnverifiedSoundAtRef.current < unverifiedFloodCooldownMs;
    const exceedsWindowCap = recent.length >= unverifiedFloodMaxInWindow;
    if (withinCooldown || exceedsWindowCap) {
      const cdLabel = `${(unverifiedFloodCooldownMs / 1000).toFixed(1).replace(/\.0$/, '')}초 쿨다운`;
      setUnverifiedFloodBlockedCount((prev) => {
        const next = prev + 1;
        appendLog(
          `🛡️ [불확실 폭주 차단 #${next}] ${sourceLabel} (${withinCooldown ? cdLabel : `20초 ${unverifiedFloodMaxInWindow}건 상한`})`,
          'info'
        );
        return next;
      });
      return false;
    }
    lastUnverifiedSoundAtRef.current = now;
    unverifiedSoundTimestampsRef.current = [...recent, now];
    return true;
  };

  const clearUrgentLifecycleTimers = () => {
    urgentLifecycleTimersRef.current.forEach((id) => window.clearTimeout(id));
    urgentLifecycleTimersRef.current = [];
    if (reAlertTimerRef.current !== null) {
      window.clearTimeout(reAlertTimerRef.current);
      reAlertTimerRef.current = null;
    }
  };

  const startIdleSuppressionCountdown = (overrideCooldownSec?: number) => {
    if (idleCountdownTimerRef.current !== null) {
      window.clearInterval(idleCountdownTimerRef.current);
    }
    const cdSec = overrideCooldownSec ?? urgentOptions.cooldownSeconds;
    const endAt = Date.now() + cdSec * 1000;
    setIdleSuppressRemainingSec(cdSec);
    idleCountdownTimerRef.current = window.setInterval(() => {
      const remain = Math.max(0, Math.ceil((endAt - Date.now()) / 1000));
      setIdleSuppressRemainingSec(remain);
      if (remain <= 0) {
        setReAlertBlockedMsg(null);
        if (idleCountdownTimerRef.current !== null) {
          window.clearInterval(idleCountdownTimerRef.current);
          idleCountdownTimerRef.current = null;
        }
      }
    }, 1000);
  };

  const dismissUrgentBannersNow = (markDismissed = false) => {
    clearUrgentLifecycleTimers();
    stopAlertSound();
    setAudioCycleStartPerfMs(0);
    const calm = reducedMotionSim || urgentOptions.calmMode;
    setUrgentShowIntro(false);
    setUrgentSettling(false);
    if (markDismissed) {
      setSpecBanners((prev) => {
        prev.forEach((b) => {
          if (b.orderId) dismissedOrderIdsRef.current.add(b.orderId);
        });
        return [];
      });
      appendLog('배너 탭 닫기 완료 — 동일 오더 재알림 차단됨', 'info');
      startIdleSuppressionCountdown();
      return;
    }
    if (calm) {
      setSpecBanners((prev) => prev.filter((b) => b.kind !== 'URGENT'));
      startIdleSuppressionCountdown();
      return;
    }
    setUrgentLeaving(true);
    const tid = window.setTimeout(() => {
      setUrgentLeaving(false);
      setSpecBanners((prev) => prev.filter((b) => b.kind !== 'URGENT'));
      startIdleSuppressionCountdown();
    }, 420);
    urgentLifecycleTimersRef.current.push(tid);
  };

  const launchUrgentVisualLifecycle = (
    displaySec: number,
    introOn: boolean,
    calm: boolean,
    opts?: { isMultiOrder?: boolean; targetOrderId?: string; acceptVisible?: boolean }
  ) => {
    clearUrgentLifecycleTimers();
    if (idleCountdownTimerRef.current !== null) {
      window.clearInterval(idleCountdownTimerRef.current);
      idleCountdownTimerRef.current = null;
    }
    setIdleSuppressRemainingSec(0);
    setReAlertBlockedMsg(null);
    setUrgentLeaving(false);
    setUrgentSettling(false);
    setUrgentStartedAtMs(Date.now());
    setUrgentTriggerKey((k) => k + 1);

    const introDurMs = !calm && introOn ? (urgentOptions.style === 'RED_ALERT_CARD' ? 1250 : 1900) : 0;
    if (introDurMs > 0) {
      setUrgentShowIntro(true);
      urgentLifecycleTimersRef.current.push(
        window.setTimeout(() => setUrgentShowIntro(false), introDurMs)
      );
    } else {
      setUrgentShowIntro(false);
    }

    const soundObj = ALERT_CENTER_SOUNDS[urgentOptions.soundIndex] ?? ALERT_CENTER_SOUNDS[0];
    const soundTotMs =
      urgentSoundEnabled && urgentOptions.soundRepeat > 0
        ? urgentOptions.soundRepeat * soundObj.durationMs
        : 0;
    const effectiveSec = displaySec;
    const baseMs = Math.max(effectiveSec * 1000, Math.min(60_000, soundTotMs + 800));
    const totalMs = Math.max(3000, baseMs) + introDurMs;
    const settleAtMs = Math.max(introDurMs + 1000, totalMs - 2000);
    urgentLifecycleTimersRef.current.push(
      window.setTimeout(() => setUrgentSettling(true), settleAtMs)
    );

    // 자동터치 작동 중에는 15초 재알림을 억제하고, 수동 대기 중일 때만 동일 오더 딱 1회 재알림
    const autoTouchPriorityActiveNow =
      autoTouchEnabled && accessibilityConnected && isTargetAppAllowedNow;
    const orderId = opts?.targetOrderId;
    if (
      !autoTouchPriorityActiveNow &&
      orderId &&
      opts?.acceptVisible &&
      !dismissedOrderIdsRef.current.has(orderId) &&
      !reAlertedOrderIdsRef.current.has(orderId)
    ) {
      reAlertTimerRef.current = window.setTimeout(() => {
        if (dismissedOrderIdsRef.current.has(orderId) || reAlertedOrderIdsRef.current.has(orderId)) {
          return;
        }
        reAlertedOrderIdsRef.current.add(orderId);
        setSpecBanners((prev) =>
          prev.map((b) => (b.orderId === orderId && b.kind === 'URGENT' ? { ...b, isReAlert: true } : b))
        );
        if (
          urgentSoundEnabled &&
          canEmitUrgentWithFloodGuard('15초 재알림') &&
          canEmitWithCategoryCooldown('URGENT', '15초 재알림')
        ) {
          recordCategoryRing('URGENT');
          playAlertSound({
            soundIndex: urgentOptions.soundIndex,
            repeat: urgentOptions.soundRepeat,
            onCycleStart: (ts) => setAudioCycleStartPerfMs(ts),
          });
        }
        appendLog('🔁 수락 버튼 유지 확인 — 동일 긴급 오더 1회 재알림 실행 (이후 중복 억제)', 'detect');
      }, 15_000 + introDurMs);
    }
  };

  useEffect(() => {
    const id = window.setInterval(() => {
      const now = Date.now();
      // 카테고리별 쿨타임 남은 초 실시간 갱신
      const calcRemain = (lastAt: number, sec: number) =>
        sec > 0 && lastAt > 0 ? Math.max(0, Math.ceil((lastAt + sec * 1000 - now) / 1000)) : 0;
      setCategoryCooldownRemain({
        URGENT: calcRemain(lastCategoryRingAtRef.current.URGENT, urgentOptions.cooldownSeconds),
        CHECK: calcRemain(lastCategoryRingAtRef.current.CHECK, checkCooldownSeconds),
        SMALL_PRICE: calcRemain(lastCategoryRingAtRef.current.SMALL_PRICE, smallPriceCooldownSeconds),
      });

      // 다중 배너 개별 표출시간 만료 시 고액·선착순으로 차례대로 닫기 (설정된 배너 표출 시간 엄격 준수)
      setSpecBanners((prev) => {
        if (prev.length === 0) return prev;
        const expired = prev.filter((b) => b.expiresAtMs && now >= b.expiresAtMs);
        if (expired.length === 0) return prev;
        const remaining = prev.filter((b) => !b.expiresAtMs || now < b.expiresAtMs);
        expired.forEach((b) => {
          appendLog(
            `⏱️ [표출시간 만료 · 순차 닫기] ${b.kind} ${b.priceWon ? `${b.priceWon.toLocaleString('ko-KR')}원` : b.typeCargoLine}`,
            'info'
          );
        });
        if (!remaining.some((b) => b.kind === 'URGENT') && prev.some((b) => b.kind === 'URGENT')) {
          stopAlertSound();
          setAudioCycleStartPerfMs(0);
          setUrgentShowIntro(false);
          setUrgentSettling(false);
          window.setTimeout(() => {
            setBannerAlerts((ba) => (ba.urgent ? { ...ba, urgent: null } : ba));
          }, 0);
        }
        return remaining;
      });
    }, 250);
    return () => window.clearInterval(id);
  }, [urgentOptions.cooldownSeconds, checkCooldownSeconds, smallPriceCooldownSeconds]);

  useEffect(() => {
    return () => {
      clearUrgentLifecycleTimers();
      stopAlertSound();
      if (idleCountdownTimerRef.current !== null) {
        window.clearInterval(idleCountdownTimerRef.current);
      }
    };
  }, []);

  const evaluatedScreen = useMemo(() => {
    if (scenario.hasBlockingPopup) {
      return {
        quickTypeInfo: classifyQuickTypeFromOcrLines(scenario.ocrLines.slice(0, 1)),
        matchedCargo: [] as CargoKeywordId[],
        conditionMatched: false,
        priceEval: evaluatePricesFromOcrLines([], minPriceWon, priceFilterEnabled),
      };
    }

    const rowGroups = scenario.orderRows && scenario.orderRows.length > 0 ? scenario.orderRows : [scenario.ocrLines];
    const rowResults = rowGroups.map((lines) => {
      const qt = classifyQuickTypeFromOcrLines(lines);
      const pe = evaluatePricesFromOcrLines(lines, minPriceWon, priceFilterEnabled);
      const joinedRow = lines.join(' ');
      const blacklistedWord = blacklistEnabled
        ? excludedKeywords.find((kw) => kw.trim().length > 0 && joinedRow.includes(kw.trim()))
        : undefined;
      const isBlacklisted = !!blacklistedWord;
      const allCargoRow = matchCargoSizesFromText(joinedRow);
      const matchedCargoRow = allCargoRow.filter((kw) => enabledCargoKeywords.includes(kw));
      const qtMatched = qt.types.some((t) => enabledQuickTypes.includes(t));
      const condMatched =
        qt.isNonQuickService || !qt.hasQuickBadge || isBlacklisted
          ? false
          : qtMatched && (allCargoRow.length > 0 && enabledCargoKeywords.length > 0 ? matchedCargoRow.length > 0 : true);
      return {
        quickTypeInfo: qt,
        priceEval: pe,
        matchedCargo: matchedCargoRow,
        conditionMatched: condMatched,
        isBlacklisted,
        blacklistedWord,
      };
    });

    const chosen =
      rowResults.find((r) => r.conditionMatched && r.priceEval.meetsCondition) ??
      rowResults.find((r) => !r.quickTypeInfo.isNonQuickService && r.quickTypeInfo.hasQuickBadge && !r.isBlacklisted) ??
      rowResults[0];

    return {
      quickTypeInfo: chosen.quickTypeInfo,
      matchedCargo: chosen.matchedCargo,
      conditionMatched: chosen.conditionMatched,
      priceEval: chosen.priceEval,
    };
  }, [scenario, enabledCargoKeywords, enabledQuickTypes, minPriceWon, priceFilterEnabled, blacklistEnabled, excludedKeywords]);

  const quickTypeInfo = evaluatedScreen.quickTypeInfo;
  const matchedCargo = evaluatedScreen.matchedCargo;
  const conditionMatched = evaluatedScreen.conditionMatched;
  const priceEval = evaluatedScreen.priceEval;

  const summaryLabel = useMemo(() => {
    if (quickTypeInfo.isNonQuickService) return quickTypeInfo.displayLabel;
    const parts: string[] = [];
    if (quickTypeInfo.hasQuickBadge) parts.push(quickTypeInfo.displayLabel);
    if (matchedCargo.length > 0) parts.push(matchedCargo.join('·'));
    return parts.length > 0 ? parts.join(' · ') : '미감지';
  }, [quickTypeInfo, matchedCargo]);

  const isAssignedScreen = useMemo(() => {
    if (scenario.hasAcceptButton && scenario.isFloatingCardInteractive) return false;
    const compact = scenario.ocrLines.join('').replace(/\s+/g, '');
    if (/(?:배송|픽업)\d+분남음/.test(compact)) return true;
    const markers = [
      '배정취소',
      '물품준비요청',
      '픽업완료하기',
      '배송완료하기',
      '픽업을완료해',
      '배송을완료해',
      '최대합짐개수',
      '한차배송신청내역',
      '예약오더입니다',
      '출발시간까지기다려주세요',
      '도착예상',
      '고객에게안내중',
      '접수자연락하기',
      '전체핀보기',
    ];
    return markers.some((m) => compact.includes(m));
  }, [scenario]);

  const alertEvaluations = useMemo(() => {
    type RowAlertEval = {
      rowIndex: number;
      bestPrice: number;
      priceLabel: string;
      rowSummary: string;
      urgentEligible: boolean;
      urgentReason: string | null;
      checkEligible: boolean;
      checkReason: string | null;
      smallPriceEligible: boolean;
      smallPriceReason: string | null;
      visibleKeywords: string[];
    };

    const empty = {
      rows: [] as RowAlertEval[],
      urgent: { eligible: false, reason: null as string | null },
      smallPrice: { eligible: false, reason: null as string | null },
      check: { eligible: false, reason: null as string | null, visibleKeywords: [] as string[] },
    };
    if (scenario.hasBlockingPopup || isAssignedScreen) {
      return empty;
    }

    const nonQuickTokens = ['도보', '대리', '화물', '택배', '용달', '배달', '한차'];
    const rowGroups =
      scenario.orderRows && scenario.orderRows.length > 0 ? scenario.orderRows : [scenario.ocrLines];
    const isDetailSheet =
      scenario.hasAcceptButton &&
      !!scenario.hasSkipButton &&
      (!scenario.orderRows || scenario.orderRows.length <= 1);

    const evaluateRow = (rawLines: string[], rowIndex: number): RowAlertEval => {
      const cleanedLines = rawLines
        .filter((l) => {
          const clean = l.replace(/\s+/g, '');
          if (
            clean.includes('확인알람') ||
            clean.includes('긴급알람') ||
            clean.includes('소액알람') ||
            clean.includes('소액퀵') ||
            clean.includes('퀵콜매니저') ||
            clean.includes('자동터치') ||
            clean.includes('유의사항')
          ) {
            return false;
          }
          return true;
        })
        .map((l) => l.replace(/단거리/g, ' '));

      const qt = classifyQuickTypeFromOcrLines(cleanedLines);
      if (qt.isNonQuickService) {
        return {
          rowIndex,
          bestPrice: 0,
          priceLabel: '단가 미인식',
          rowSummary: qt.displayLabel,
          urgentEligible: false,
          urgentReason: null,
          checkEligible: false,
          checkReason: null,
          smallPriceEligible: false,
          smallPriceReason: null,
          visibleKeywords: [],
        };
      }

      const rowCheckLines = cleanedLines.filter((l) => {
        const tokens = l.trim().split(/\s+/);
        const hasNonQuick = tokens.some((t) => nonQuickTokens.includes(t.replace(/[^가-힣]/g, '')));
        const hasQ = tokens.some((t) => {
          const k = t.replace(/[^가-힣]/g, '');
          return (k === '퀵' || (k.startsWith('퀵') && k.length <= 6)) && !k.includes('단거리');
        });
        return !(hasNonQuick && !hasQ);
      });

      const joined = rowCheckLines.join(' ');
      const hasLiteralQuick = rowCheckLines.some((l) =>
        l
          .trim()
          .split(/\s+/)
          .some((t) => {
            const k = t.replace(/[^가-힣]/g, '');
            return (
              (k === '퀵' || (k.startsWith('퀵') && k.length <= 6)) &&
              !k.includes('단거리') &&
              !k.includes('퀵서비스') &&
              !k.includes('퀵비')
            );
          })
      );
      const hasAnyQuick = hasLiteralQuick || qt.hasQuickBadge;

      const pe = evaluatePricesFromOcrLines(rowCheckLines, minPriceWon, priceFilterEnabled);
      const bestPrice = pe.primaryPrice ?? (pe.prices.length > 0 ? pe.prices[0] : null);
      const urgentPriceMet =
        priceFilterEnabled &&
        ((bestPrice !== null && bestPrice >= minPriceWon) || pe.prices.some((p) => p >= minPriceWon));
      const belowMinPriceWhenFilterOn = priceFilterEnabled && bestPrice !== null && !urgentPriceMet;
      const priceLabel = bestPrice !== null ? `${pe.primarySourceLabel} ${formatWon(bestPrice)}` : '단가 미인식';

      const allCargoRow = matchCargoSizesFromText(joined);
      const matchedCargoRow = allCargoRow.filter((kw) => enabledCargoKeywords.includes(kw));
      const qtMatched = qt.types.some((t) => enabledQuickTypes.includes(t));
      const detailFilterMatched =
        qtMatched &&
        (allCargoRow.length > 0 && enabledCargoKeywords.length > 0 ? matchedCargoRow.length > 0 : true);

      const rowSummaryParts: string[] = [];
      if (hasAnyQuick) rowSummaryParts.push(qt.displayLabel);
      if (matchedCargoRow.length > 0) rowSummaryParts.push(matchedCargoRow.join('·'));
      else if (allCargoRow.length > 0) rowSummaryParts.push(allCargoRow.join('·'));
      const rowSummary = rowSummaryParts.length > 0 ? rowSummaryParts.join(' · ') : '퀵';

      // 2단계 가중치 기피 단어 필터 (블랙리스트)
      const blacklistedWord = blacklistEnabled
        ? excludedKeywords.find((kw) => kw.trim().length > 0 && joined.includes(kw.trim()))
        : undefined;
      const isBlacklisted = !!blacklistedWord;
      const isBlacklistExceptionHighProfit =
        isBlacklisted && (urgentPriceMet || !priceFilterEnabled) && bestPrice !== null && bestPrice >= blacklistExceptionPriceWon;

      if (isBlacklisted && !isBlacklistExceptionHighProfit) {
        return {
          rowIndex,
          bestPrice: bestPrice ?? 0,
          priceLabel,
          rowSummary,
          urgentEligible: false,
          urgentReason: null,
          checkEligible: false,
          checkReason: null,
          smallPriceEligible: false,
          smallPriceReason: null,
          visibleKeywords: [],
        };
      }

      if (isBlacklistExceptionHighProfit) {
        return {
          rowIndex,
          bestPrice: bestPrice ?? 0,
          priceLabel,
          rowSummary,
          urgentEligible: false,
          urgentReason: null,
          checkEligible: true,
          checkReason: `기피단어 [${blacklistedWord}] 포함 고단가(${bestPrice ? formatWon(bestPrice) : '25,000원 이상'}) — 직접 확인 필요`,
          smallPriceEligible: false,
          smallPriceReason: null,
          visibleKeywords: ['기피단어예외', blacklistedWord!],
        };
      }

      const hasAcceptWord = joined.includes('수락') && !joined.includes('상세보기');
      const isSmallPrice = bestPrice !== null && bestPrice >= 100 && bestPrice < smallPriceThresholdWon;
      const smallPriceEligible = hasAnyQuick && hasAcceptWord && isSmallPrice && !isBlacklisted;
      const smallPriceReason = smallPriceEligible
        ? `소액 퀵 수락 · ${formatWon(bestPrice!)} (< ${formatWon(smallPriceThresholdWon)})`
        : null;

      // 1. 긴급알람: 기준단가(minPriceWon) 연동 + 3조건/단가포함 3조건 유지
      const urgentPool = ['퀵', '반나절', '급송', '예약', '착불', '비즈', '제휴', '초소형', '소형', '중형'] as const;
      const matchedUrgentPool = urgentPool.filter((term) => {
        if (term === '퀵') return hasAnyQuick;
        if (term === '초소형' || term === '소형' || term === '중형') {
          if (isDetailSheet && !urgentPriceMet) return matchedCargoRow.includes(term);
          return term === '소형' ? /(?<!초)소형/.test(joined) : joined.includes(term);
        }
        if (term === '착불') return joined.includes('착불');
        const typeMatch = qt.types.includes(term as QuickTypeId) || joined.includes(term);
        if (isDetailSheet && !urgentPriceMet) {
          return typeMatch && enabledQuickTypes.includes(term as QuickTypeId);
        }
        return typeMatch;
      });
      const totalUrgentItems = matchedUrgentPool.length + (urgentPriceMet ? 1 : 0);
      const detailUrgentAllowed = !isDetailSheet || urgentPriceMet || detailFilterMatched;
      const urgentEligible =
        hasAnyQuick &&
        !smallPriceEligible &&
        !belowMinPriceWhenFilterOn &&
        (urgentPriceMet || (detailUrgentAllowed && totalUrgentItems >= 3));
      const urgentReason = urgentEligible
        ? `${matchedUrgentPool.join('·')}${urgentPriceMet ? ` + ${bestPrice ? formatWon(bestPrice) : `${formatWon(minPriceWon)}+`}` : ''}`
        : null;

      // 2. 확인알람: '퀵' 글자 + ('수락'/'수락하기' OR 기준단가 이상)
      const subKeywords = ['제휴', '비즈', '예약', '착불', '급송', '반나절', '초소형', '소형', '중형', '수락'] as const;
      const matchedSubs = subKeywords.filter((term) => {
        if (term === '소형') return /(?<!초)소형/.test(joined);
        if (term === '수락') return hasAcceptWord;
        return joined.includes(term);
      });
      const detailCheckAllowed =
        !isDetailSheet ||
        urgentPriceMet ||
        qtMatched ||
        matchedCargoRow.length > 0 ||
        (allCargoRow.length === 0 && enabledQuickTypes.includes('일반'));
      const checkEligible = hasLiteralQuick && detailCheckAllowed && (hasAcceptWord || urgentPriceMet);
      let checkReason: string | null = null;
      if (checkEligible) {
        const parts: string[] = ['퀵', ...matchedSubs];
        if (urgentPriceMet) {
          parts.push(bestPrice ? formatWon(bestPrice) : `${formatWon(minPriceWon)}+`);
        }
        checkReason = Array.from(new Set(parts)).join(' + ');
      }

      return {
        rowIndex,
        bestPrice: bestPrice ?? 0,
        priceLabel,
        rowSummary,
        urgentEligible,
        urgentReason,
        checkEligible,
        checkReason,
        smallPriceEligible,
        smallPriceReason,
        visibleKeywords: Array.from(new Set([...(hasLiteralQuick ? ['퀵'] : []), ...matchedSubs])),
      };
    };

    const sortedRowEvaluations = rowGroups
      .map((lines, idx) => evaluateRow(lines, idx))
      .sort((a, b) => b.bestPrice - a.bestPrice || a.rowIndex - b.rowIndex);

    const urgentWinner = sortedRowEvaluations.find((r) => r.urgentEligible);
    const smallPriceWinner = sortedRowEvaluations.find((r) => r.smallPriceEligible);
    const checkWinner = sortedRowEvaluations.find((r) => r.checkEligible);

    return {
      rows: sortedRowEvaluations,
      urgent: urgentWinner
        ? { eligible: true, reason: urgentWinner.urgentReason }
        : { eligible: false, reason: null as string | null },
      smallPrice: smallPriceWinner
        ? { eligible: true, reason: smallPriceWinner.smallPriceReason }
        : { eligible: false, reason: null as string | null },
      check: checkWinner
        ? { eligible: true, reason: checkWinner.checkReason, visibleKeywords: checkWinner.visibleKeywords }
        : { eligible: false, reason: null as string | null, visibleKeywords: [] as string[] },
    };
  }, [
    scenario,
    isAssignedScreen,
    blacklistEnabled,
    excludedKeywords,
    blacklistExceptionPriceWon,
    enabledQuickTypes,
    enabledCargoKeywords,
    priceFilterEnabled,
    minPriceWon,
    smallPriceThresholdWon,
  ]);

  const urgentAlertEval = alertEvaluations.urgent;
  const checkAlertEval = alertEvaluations.check;
  const visibleCheckKeywords = checkAlertEval.visibleKeywords;

  const effectiveHasAcceptButton = useMemo(() => {
    if (scenario.isFloatingCardInteractive) {
      return !floatingCardAssigned && !floatingCardDetailsOnly;
    }
    return scenario.hasAcceptButton;
  }, [scenario, floatingCardAssigned, floatingCardDetailsOnly]);

  const effectiveHasDetailsButton = useMemo(() => {
    if (scenario.isFloatingCardInteractive) {
      return !floatingCardAssigned && floatingCardDetailsOnly;
    }
    return scenario.hasDetailsButton;
  }, [scenario, floatingCardAssigned, floatingCardDetailsOnly]);

  const acceptBoxPx = useMemo(() => {
    if (!effectiveHasAcceptButton || scenario.hasBlockingPopup) return null;
    if (scenario.isFloatingCardInteractive) {
      const x = Math.round(0.67 * geometry.widthPx);
      const y = Math.round(((floatingTopPct + 2) / 100) * geometry.heightPx);
      const w = Math.round(0.27 * geometry.widthPx);
      const h = Math.round(0.15 * geometry.heightPx);
      return { x, y, w, h, centerX: Math.round(x + w / 2), centerY: Math.round(y + h / 2) };
    }
    const box = scenario.boxes.find((b) => b.kind === 'accept');
    if (!box) return null;
    const x = Math.round((box.xPct / 100) * geometry.widthPx);
    const y = Math.round((box.yPct / 100) * geometry.heightPx);
    const w = Math.round((box.wPct / 100) * geometry.widthPx);
    const h = Math.round((box.hPct / 100) * geometry.heightPx);
    return { x, y, w, h, centerX: Math.round(x + w / 2), centerY: Math.round(y + h / 2) };
  }, [scenario, geometry, effectiveHasAcceptButton, floatingTopPct]);

  const isTargetAppAllowedNow = useMemo(() => {
    if (targetAllApps || selectedTargetApps.length === 0) return true;
    return selectedTargetApps.includes(simulatedActiveApp);
  }, [targetAllApps, selectedTargetApps, simulatedActiveApp]);

  const isUrgentAppAllowed = useMemo(() => {
    if (urgentTargetAllApps || urgentTargetApps.length === 0) return true;
    return urgentTargetApps.includes(simulatedActiveApp);
  }, [urgentTargetAllApps, urgentTargetApps, simulatedActiveApp]);

  const isCheckAppAllowed = useMemo(() => {
    if (checkTargetAllApps || checkTargetApps.length === 0) return true;
    return checkTargetApps.includes(simulatedActiveApp);
  }, [checkTargetAllApps, checkTargetApps, simulatedActiveApp]);

  const isSmallPriceAppAllowed = useMemo(() => {
    if (smallPriceTargetAllApps || smallPriceTargetApps.length === 0) return true;
    return smallPriceTargetApps.includes(simulatedActiveApp);
  }, [smallPriceTargetAllApps, smallPriceTargetApps, simulatedActiveApp]);

  const targetAppScopeSummary = useMemo(() => {
    if (targetAllApps || selectedTargetApps.length === 0) return '전체 앱';
    if (selectedTargetApps.length === 1) return selectedTargetApps[0];
    return `${selectedTargetApps[0]} 외 ${selectedTargetApps.length - 1}개`;
  }, [targetAllApps, selectedTargetApps]);

  const isOcrModeActive = runState === 'running';
  const isStandaloneA11yActive = runState !== 'running' && autoTouchEnabled && accessibilityConnected;
  const isRecognitionActive = runState === 'running' || isStandaloneA11yActive;
  const isAutoTouchAllowedActive = isRecognitionActive && isTargetAppAllowedNow;
  const isCurrentAlertChannelEnabled = isOcrModeActive ? ocrAlarmEnabled : alarmEnabled;

  useEffect(() => {
    return () => {
      audioTimersRef.current.forEach((id) => window.clearTimeout(id));
      audioTimersRef.current = [];
    };
  }, []);

  useEffect(() => {
    if (!isRecognitionActive) return;

    // 수락 터치 후 "수락" 글자가 사라지거나 배정 화면으로 바뀌면 현재 카드 터치만 멈추고 자동 터치 옵션은 계속 유지
    if (
      autoTouchEnabled &&
      awaitingAutoTransitionRef.current &&
      (!effectiveHasAcceptButton || floatingCardAssigned)
    ) {
      awaitingAutoTransitionRef.current = false;
      const doneTaps = autoTouchCountRef.current;
      autoTouchCountRef.current = 0;
      setAutoTouchAttemptCount(0);
      const reason = `"수락" 사라짐/배정 전환(${doneTaps}회 터치 완료) — 옵션 유지 중, 다음 오더 대기`;
      setAutoTouchStatusMessage(reason);
      setClickStatusMessage(reason);
      appendLog(reason, 'info');
    }

    if (activeScenarioSessionRef.current !== scenario.id) {
      activeScenarioSessionRef.current = scenario.id;
      alertedSessionKeysRef.current.clear();
      dismissedOrderIdsRef.current.clear();
      reAlertedOrderIdsRef.current.clear();
      const preserveUrgentAfterAccept = isAssignedScreen && urgentOptions.keepBannerAfterAccept;
      if (preserveUrgentAfterAccept) {
        setBannerAlerts((prev) => ({ urgent: prev.urgent, check: null, smallPrice: null }));
        setSpecBanners((prev) => {
          const nowTs = Date.now();
          return prev.filter((b) => b.kind === 'URGENT' && (!b.expiresAtMs || nowTs < b.expiresAtMs));
        });
      } else {
        setBannerAlerts({ urgent: null, check: null, smallPrice: null });
        setSpecBanners([]);
      }
    }

    const fingerprint = [
      scenario.id,
      runState,
      isCurrentAlertChannelEnabled,
      urgentAlarmEnabled,
      checkAlarmEnabled,
      smallPriceAlarmEnabled,
      urgentSoundEnabled,
      checkSoundEnabled,
      smallPriceSoundEnabled,
      urgentSoundProfile,
      checkSoundProfile,
      smallPriceSoundProfile,
      isUrgentAppAllowed,
      isCheckAppAllowed,
      isSmallPriceAppAllowed,
      summaryLabel,
      conditionMatched,
      priceFilterEnabled ? minPriceWon : 0,
      smallPriceThresholdWon,
      confirmDisplaySeconds,
      smallPriceDisplaySeconds,
      unverifiedDisplaySeconds,
      urgentOptions.keepBannerAfterAccept,
      screenOffSmallPriceEnabled,
      blacklistEnabled,
      excludedKeywords.join(','),
      blacklistExceptionPriceWon,
      ttsEnabled,
      floatingCardAssigned,
      floatingCardDetailsOnly,
      floatingDelayedAcceptMode,
      confidenceSimMode,
      burstModeSim,
    ].join('|');

    if (lastFingerprintRef.current === fingerprint) return;
    lastFingerprintRef.current = fingerprint;
    autoTouchCountRef.current = 0;
    setAutoTouchAttemptCount(0);
    setClickConsumedForFrame(false);

    if (scenario.isFloatingCardInteractive && floatingCardAssigned) {
      if (urgentOptions.keepBannerAfterAccept) {
        const nowTs = Date.now();
        setBannerAlerts((prev) => ({ urgent: prev.urgent, check: null, smallPrice: null }));
        setSpecBanners((prev) =>
          prev
            .filter((b) => b.kind === 'URGENT' && (!b.expiresAtMs || nowTs < b.expiresAtMs))
            .map((b) =>
              b.acceptedHold
                ? b
                : {
                    ...b,
                    acceptedHold: true,
                    metaText: b.metaText.includes('자동수락 완료')
                      ? b.metaText
                      : `${b.metaText} · 자동수락 완료(표출시간까지 유지)`,
                  }
            )
        );
        setClickStatusMessage(
          `배정 화면 전환 완료 · 수락 후에도 설정 시간(${urgentOptions.displaySeconds}초)까지 긴급 배너 유지`
        );
        appendLog(
          `⏱️ [수락 후 배너 유지] 수락 완료 후에도 설정 표출시간(${urgentOptions.displaySeconds}초)까지 긴급 배너 유지 후 자동 종료`,
          'info'
        );
      } else {
        clearUrgentLifecycleTimers();
        stopAlertSound();
        setAudioCycleStartPerfMs(0);
        setUrgentShowIntro(false);
        setUrgentSettling(false);
        setBannerAlerts({ urgent: null, check: null, smallPrice: null });
        setSpecBanners([]);
        setClickStatusMessage('배정 화면("픽업지로 출발해 주세요")으로 전환 완료');
      }
      return;
    }

    if (isAssignedScreen) {
      if (urgentOptions.keepBannerAfterAccept) {
        const nowTs = Date.now();
        setBannerAlerts((prev) => ({ urgent: prev.urgent, check: null, smallPrice: null }));
        setSpecBanners((prev) =>
          prev
            .filter((b) => b.kind === 'URGENT' && (!b.expiresAtMs || nowTs < b.expiresAtMs))
            .map((b) =>
              b.acceptedHold
                ? b
                : {
                    ...b,
                    acceptedHold: true,
                    metaText: b.metaText.includes('배정 완료')
                      ? b.metaText
                      : `${b.metaText} · 배정 완료(표출시간까지 유지)`,
                  }
            )
        );
        setClickStatusMessage(
          `내 오더 / 배정 완료 화면 — 추가 알람·터치 차단됨 (긴급 배너는 설정 시간까지 유지)`
        );
      } else {
        clearUrgentLifecycleTimers();
        stopAlertSound();
        setAudioCycleStartPerfMs(0);
        setUrgentShowIntro(false);
        setUrgentSettling(false);
        setBannerAlerts({ urgent: null, check: null, smallPrice: null });
        setSpecBanners([]);
        setClickStatusMessage('내 오더 / 배정 완료 화면 — 알람·자동터치 차단됨');
      }
      recordFilteredReason({
        sessionKey: `${scenario.id}|assigned`,
        reason: 'ASSIGNED_SCREEN',
        priceWon: priceEval.primaryPrice,
        summary: quickTypeInfo.displayLabel,
        detail: '이미 수락된 내 오더/배정 화면',
      });
      appendLog(`[${quickTypeInfo.displayLabel}] 이미 배정된 '내 오더' 화면으로 알람·터치를 차단했습니다.`, 'info');
      return;
    }

    if (scenario.hasBlockingPopup) {
      setBannerAlerts({ urgent: null, check: null, smallPrice: null });
      setSpecBanners([]);
      setClickStatusMessage(scenario.popupReason ?? '안내 팝업이 가려 차단됨');
      recordFilteredReason({
        sessionKey: `${scenario.id}|popup`,
        reason: 'POPUP_BLOCKED',
        priceWon: priceEval.primaryPrice,
        summary: quickTypeInfo.displayLabel,
        detail: scenario.popupReason ?? '안내 팝업 가림',
      });
      appendLog(`[${quickTypeInfo.displayLabel}] ${scenario.popupReason ?? '안내 팝업 가림으로 차단됨'}`, 'error');
      return;
    }

    const priceLabel =
      priceEval.primaryPrice !== null
        ? `${priceEval.primarySourceLabel} ${formatWon(priceEval.primaryPrice)}`
        : '단가 미인식';

    if (!isCurrentAlertChannelEnabled) {
      setBannerAlerts({ urgent: null, check: null, smallPrice: null });
      setSpecBanners([]);
      setClickStatusMessage(
        isOcrModeActive
          ? 'OCR 알림이 꺼져 있습니다 (자동 터치·화면 감지는 계속 작동)'
          : '일반 알람이 꺼져 있습니다'
      );
      return;
    }

    const modeTag = isOcrModeActive ? ' (OCR)' : '';
    const orderedRows = alertEvaluations.rows;

    const urgentRows = urgentAlarmEnabled && isUrgentAppAllowed
      ? orderedRows.filter((r) => r.urgentEligible)
      : [];
    const screenOffSmallPriceBlocked = scenario.isScreenOffPopup && !screenOffSmallPriceEnabled;
    const smallPriceRows =
      smallPriceAlarmEnabled && isSmallPriceAppAllowed && !screenOffSmallPriceBlocked
        ? orderedRows.filter((r) => r.smallPriceEligible && !r.urgentEligible)
        : [];
    const checkRows = checkAlarmEnabled && isCheckAppAllowed
      ? orderedRows.filter((r) => r.checkEligible)
      : [];

    const urgentTop = urgentRows[0] ?? null;
    const smallPriceTop = smallPriceRows[0] ?? null;
    const checkTop = checkRows[0] ?? null;

    if (urgentTop || smallPriceTop) {
      setLastDetectedSummary(summaryLabel);
      setLastDetectedTime(nowTimeString());
    }

    const nextUrgentBanner = urgentTop
      ? {
          title: `${
            scenario.isScreenOffPopup ? `[화면 꺼짐 팝업 · 긴급알람${modeTag}]` : `🔴 긴급알람${modeTag}`
          } · ${urgentTop.urgentReason}${urgentRows.length > 1 ? ` (단가순 ${urgentRows.length}건)` : ''}`,
          body: scenario.isScreenOffPopup
            ? '화면 꺼짐 상태에서 퀵 팝업 감지 — 화면 깨우기 + 설정 알림음'
            : urgentRows.length > 1
              ? `단가순(1회씩): ${urgentRows.map((r) => formatWon(r.bestPrice)).join(' → ')}`
              : effectiveHasAcceptButton && conditionMatched && priceEval.meetsCondition
                ? autoTouchEnabled && isTargetAppAllowedNow
                  ? "긴급알람 1회 완료 — '수락' 사라질 때까지 자동 터치 진행"
                  : '긴급알람 1회 완료 — 수락 버튼 확인됨'
                : '긴급알람 1회 완료 (무한 반복 차단)',
        }
      : null;

    const nextSmallPriceBanner = smallPriceTop
      ? {
          title: `🟢 소액 퀵 수락 알람${modeTag}${smallPriceRows.length > 1 ? ` (${smallPriceRows.length}건)` : ''}`,
          body: `소액 퀵 [${smallPriceTop.rowSummary} · ${smallPriceTop.priceLabel}] 1회 알림 완료`,
        }
      : null;

    const nextCheckBanner = checkTop
      ? {
          title: `🔵 확인알람${modeTag}${checkRows.length > 1 ? ` (단가순 ${checkRows.length}건)` : ''}`,
          body: `인식된 검색어: ${checkTop.checkReason}`,
        }
      : null;

    setBannerAlerts({
      urgent: nextUrgentBanner,
      check: nextCheckBanner,
      smallPrice: nextSmallPriceBanner,
    });

    // v1.0 필터 게이트(F1 신뢰도 · F3 폭주 · F4 긴급 오디오 우선권) + 사이버펑크 HUD 배너 전량 생성
    const computeSimConfidence = (hasPrice: boolean, hasAccept: boolean): { score: number; grade: ConfidenceGradeKo } => {
      if (confidenceSimMode === 'high') return { score: 92, grade: '인식' };
      if (confidenceSimMode === 'mid') return { score: 72, grade: '중간' };
      if (confidenceSimMode === 'low') return { score: 52, grade: '낮음' };
      const autoScore = Math.min(98, 45 + (hasPrice ? 28 : 0) + (hasAccept ? 17 : 8) + (orderedRows.length <= 1 ? 6 : 0));
      const grade: ConfidenceGradeKo = autoScore >= 85 ? '인식' : autoScore >= 60 ? '중간' : '낮음';
      return { score: autoScore, grade };
    };

    const nextSpecList: CyberSpecBanner[] = [];
    const newSamples: AnalyticsSampleRecord[] = [];
    const hasAnyUrgentThisCycle = urgentRows.length > 0;

    // 이전 예약 사운드 타이머 정리 후 단가 높은 순서대로 건별 1회씩 순차 출력
    audioTimersRef.current.forEach((id) => window.clearTimeout(id));
    audioTimersRef.current = [];

    const cues: Array<{
      kind: 'URGENT' | 'CONFIRM' | 'SMALL_PRICE';
      profile: SoundProfileId;
      soundOn: boolean;
      speech: string;
    }> = [];

    const autoTouchPriorityNow =
      autoTouchEnabled && accessibilityConnected && isTargetAppAllowedNow && effectiveHasAcceptButton;
    let urgentSoundDispatchedThisFrame = false;
    let urgentBannerIndex = 0;
    const batchNowMs = Date.now();
    const urgentDisplayMs = urgentOptions.displaySeconds * 1000;
    const introDurForBannerMs =
      !autoTouchPriorityNow && urgentOptions.introEnabled && !(reducedMotionSim || urgentOptions.calmMode)
        ? urgentOptions.style === 'RED_ALERT_CARD'
          ? 1250
          : 1900
        : 0;

    orderedRows.forEach((row) => {
      const rowKeyBase = `${scenario.id}|r${row.rowIndex}|${row.bestPrice}`;
      const conf = computeSimConfidence(row.bestPrice > 0, effectiveHasAcceptButton);
      const dlFeatureInput = {
        appPackage: simulatedActiveApp,
        quickTypeLabel: row.rowSummary,
        cargoLabel:
          row.visibleKeywords.filter((k) => k === '초소형' || k === '소형' || k === '중형').join('·') || '소형',
        priceWon: row.bestPrice > 0 ? row.bestPrice : null,
        priceSourceLabel: row.priceLabel,
        hasLiteralQuickBadge: row.visibleKeywords.includes('퀵') || row.rowSummary.includes('퀵'),
        buttonVerified: effectiveHasAcceptButton,
        isSingleOrderScreen: orderedRows.length <= 1,
        hasCrossContamination: false,
        consecutiveFrames: 2,
        isOcrSource: true,
      };

      if (urgentAlarmEnabled && isUrgentAppAllowed && row.urgentEligible) {
        const isPrimaryUrgent = !urgentSoundDispatchedThisFrame;
        urgentSoundDispatchedThisFrame = true;
        const itemStartedAt = batchNowMs + introDurForBannerMs + urgentBannerIndex * 1500;
        const itemExpiresAt = itemStartedAt + urgentDisplayMs;
        urgentBannerIndex += 1;

        // v2.7.0: 자동터치 ON 상태에서도 터치는 최우선 즉시 발사하고, DL 보정·캡처·갤러리 저장은 비동기 병행
        const dlPred =
          isPrimaryUrgent && urgentOptions.autoCaptureLearningEnabled
            ? webDeepLearningEngine.predictAndCalibrate(conf.score, dlFeatureInput)
            : null;
        const calibratedScore = dlPred ? dlPred.calibratedScore : conf.score;
        const calibratedGrade: ConfidenceGradeKo =
          calibratedScore >= 85 ? '인식' : calibratedScore >= 60 ? '중간' : '낮음';

        // 긴급알람: 다중 오더는 고액순 캐러셀로 모두 표출하되, 소리·폭주·쿨타임은 1건 대표 적용
        const urgentSoundAllowed =
          isPrimaryUrgent &&
          canEmitUrgentWithFloodGuard('실시간 스캔 긴급') &&
          canEmitWithCategoryCooldown('URGENT', '실시간 스캔 긴급');

        nextSpecList.push({
          id: `${rowKeyBase}|URGENT`,
          orderId: rowKeyBase,
          kind: 'URGENT',
          priceWon: row.bestPrice > 0 ? row.bestPrice : null,
          typeCargoLine: row.rowSummary,
          metaPrefix: 'SRC',
          metaText: row.priceLabel,
          confidenceScore: calibratedScore,
          confidenceGrade: calibratedGrade,
          silentOnly: isPrimaryUrgent && !urgentSoundAllowed,
          dlBoostPoints: dlPred?.confidenceDeltaPoints ?? 0,
          startedAtMs: itemStartedAt,
          expiresAtMs: itemExpiresAt,
        });
        const uKey = `${rowKeyBase}|urgent|${row.urgentReason}|${confidenceSimMode}|${burstModeSim}`;
        if (!alertedSessionKeysRef.current.has(uKey)) {
          alertedSessionKeysRef.current.add(uKey);
          const uReason = isPrimaryUrgent && !urgentSoundAllowed ? 'URGENT_FLOOD_GUARD' : 'PASS';
          newSamples.push({
            id: logCounterRef.current++,
            time: nowTimeString(),
            timestampMs: Date.now(),
            category: 'URGENT',
            priceWon: row.bestPrice > 0 ? row.bestPrice : null,
            score: calibratedScore,
            grade: calibratedGrade,
            mode: isPrimaryUrgent && !urgentSoundAllowed ? 'COOLDOWN_OR_FLOOD_SILENT' : 'NORMAL',
            reason: uReason,
            reasonKo: getReasonLabelKo(uReason, row.urgentReason ?? undefined),
            summary: row.rowSummary,
            source: 'SIMULATOR',
          });
          appendLog(
            `🔴 긴급알람${urgentBannerIndex > 1 ? ` #${urgentBannerIndex}` : ' 1회'}${modeTag} [${row.urgentReason}] (${calibratedScore}% · ${calibratedGrade}${
              autoTouchPriorityNow ? ' · 자동터치 최우선+병행캡처' : ''
            }${
              dlPred && dlPred.confidenceDeltaPoints !== 0
                ? ` · DL ${dlPred.confidenceDeltaPoints > 0 ? '+' : ''}${dlPred.confidenceDeltaPoints}p`
                : ''
            })`,
            'detect'
          );
          if (urgentSoundAllowed) {
            cues.push({
              kind: 'URGENT',
              profile: urgentSoundProfile,
              soundOn: urgentSoundEnabled,
              speech: `긴급 ${row.rowSummary} ${row.bestPrice > 0 ? `${row.bestPrice.toLocaleString()}원` : ''}`,
            });
          }

          if (
            isPrimaryUrgent &&
            urgentOptions.autoCaptureLearningEnabled &&
            !dlCapturedFingerprintsRef.current.has(`${rowKeyBase}|URGENT`)
          ) {
            dlCapturedFingerprintsRef.current.add(`${rowKeyBase}|URGENT`);
            const saveToGallery = urgentOptions.autoCaptureGalleryEnabled;
            const learned = webDeepLearningEngine.captureAndLearnUrgentOrder({
              fingerprint: `${rowKeyBase}|URGENT`,
              category: 'URGENT',
              input: dlFeatureInput,
              routeHint: scenario.ocrLines.slice(0, 2).join(' → '),
              timestamp: nowTimeString(),
              saveToGallery,
              outcomeReason: row.urgentReason || '긴급 조건 충족',
            });
            setDlSnapshot(learned.snapshot);
            appendLog(
              `📸 [DL 자동캡처·학습] 긴급 1장 ${saveToGallery ? '갤러리 저장' : '내부 저장'} 완료 (누적 ${learned.snapshot.totalLifetimeCaptured}장 · 정확도 ${learned.snapshot.estimatedAccuracyPct}%)`,
              'info'
            );
          }
        }
      } else if (smallPriceAlarmEnabled && isSmallPriceAppAllowed && !screenOffSmallPriceBlocked && row.smallPriceEligible) {
        const isLow = conf.grade === '낮음';
        const isMid = conf.grade === '중간';
        const f4Skipped = !isLow && !isMid && hasAnyUrgentThisCycle;
        const f3Burst = !isLow && !isMid && !f4Skipped && burstModeSim;
        const vibrateOnly = isMid || f4Skipped || f3Burst;
        const reasonCode = isLow
          ? 'LOW_CONF'
          : isMid
            ? 'MID_CONF'
            : f4Skipped
              ? 'SOUND_SKIPPED_BY_PRIORITY'
              : f3Burst
                ? 'BURST_MODE'
                : 'PASS';

        if (isLow && !canEmitUnverifiedWithFloodGuard(row.rowSummary)) {
          recordFilteredReason({
            sessionKey: `${rowKeyBase}|unv_flood`,
            reason: 'UNVERIFIED_FLOOD_GUARD',
            priceWon: row.bestPrice > 0 ? row.bestPrice : null,
            summary: row.rowSummary,
            score: conf.score,
          });
          return;
        }
        const smallPriceAudioAllowed =
          !isLow &&
          !vibrateOnly &&
          canEmitSmallPriceWithFloodGuard(row.rowSummary) &&
          canEmitWithCategoryCooldown('SMALL_PRICE', row.rowSummary);

        const smallClass: OrderClassCategory = isLow ? 'UNVERIFIED' : 'MICRO';
        nextSpecList.push({
          id: `${rowKeyBase}|MICRO`,
          orderId: rowKeyBase,
          kind: smallClass,
          priceWon: row.bestPrice > 0 ? row.bestPrice : null,
          typeCargoLine: row.rowSummary,
          metaPrefix: 'SRC',
          metaText: row.priceLabel,
          confidenceScore: conf.score,
          confidenceGrade: conf.grade,
          vibrateOnly,
          silentOnly: isLow || (!vibrateOnly && !smallPriceAudioAllowed),
          prioritySoundSkipped: f4Skipped,
          startedAtMs: batchNowMs,
          expiresAtMs: batchNowMs + (isLow ? unverifiedDisplaySeconds : smallPriceDisplaySeconds) * 1000,
        });
        const sKey = `${rowKeyBase}|small|${row.smallPriceReason}|${confidenceSimMode}|${burstModeSim}`;
        if (!alertedSessionKeysRef.current.has(sKey)) {
          alertedSessionKeysRef.current.add(sKey);
          newSamples.push({
            id: logCounterRef.current++,
            time: nowTimeString(),
            timestampMs: Date.now(),
            category: isLow ? 'UNVERIFIED' : 'SMALL_PRICE',
            priceWon: row.bestPrice > 0 ? row.bestPrice : null,
            score: conf.score,
            grade: conf.grade,
            mode: isLow ? 'SILENT_UNCERTAIN' : vibrateOnly ? 'BANNER_VIBRATE' : 'NORMAL',
            reason: reasonCode,
            reasonKo: getReasonLabelKo(reasonCode, row.smallPriceReason ?? undefined),
            summary: row.rowSummary,
            source: 'SIMULATOR',
          });
          appendLog(
            `🟢 소액 퀵 알람${modeTag} [${row.rowSummary} · ${row.priceLabel}] (${conf.score}% · ${getReasonLabelKo(reasonCode)})`,
            'detect'
          );
          if (smallPriceAudioAllowed) {
            cues.push({
              kind: 'SMALL_PRICE',
              profile: smallPriceSoundProfile,
              soundOn: smallPriceSoundEnabled,
              speech: `소액 퀵 ${row.rowSummary} ${row.bestPrice > 0 ? `${row.bestPrice.toLocaleString()}원` : ''} 수락 가능`,
            });
          }
          if (
            urgentOptions.autoCaptureLearningEnabled &&
            !dlCapturedFingerprintsRef.current.has(`${rowKeyBase}|${smallClass}`)
          ) {
            dlCapturedFingerprintsRef.current.add(`${rowKeyBase}|${smallClass}`);
            const learned = webDeepLearningEngine.captureAndLearnUrgentOrder({
              fingerprint: `${rowKeyBase}|${smallClass}`,
              category: smallClass,
              input: dlFeatureInput,
              routeHint: scenario.ocrLines.slice(0, 2).join(' → '),
              timestamp: nowTimeString(),
              saveToGallery: urgentOptions.autoCaptureGalleryEnabled,
              outcomeReason: row.smallPriceReason || (isLow ? '낮은 신뢰도 무음 보류' : '소액 퀵 감지'),
            });
            setDlSnapshot(learned.snapshot);
          }
        }
      } else if (row.smallPriceEligible && screenOffSmallPriceBlocked) {
        recordFilteredReason({
          sessionKey: `${rowKeyBase}|screen_off_small`,
          reason: 'SCREEN_OFF_SMALL_DISABLED',
          priceWon: row.bestPrice > 0 ? row.bestPrice : null,
          summary: row.rowSummary,
          detail: '화면 꺼짐 소액 알림 꺼짐',
          score: conf.score,
        });
      }

      if (checkAlarmEnabled && isCheckAppAllowed && row.checkEligible) {
        const isLow = conf.grade === '낮음';
        const isMid = conf.grade === '중간';
        const f4Skipped = !isLow && !isMid && hasAnyUrgentThisCycle;
        const f3Burst = !isLow && !isMid && !f4Skipped && burstModeSim;
        const vibrateOnly = isMid || f4Skipped || f3Burst;
        const reasonCode = isLow
          ? 'LOW_CONF'
          : isMid
            ? 'MID_CONF'
            : f4Skipped
              ? 'SOUND_SKIPPED_BY_PRIORITY'
              : f3Burst
                ? 'BURST_MODE'
                : 'PASS';

        if (isLow && !canEmitUnverifiedWithFloodGuard(row.checkReason ?? '불확실알림')) {
          recordFilteredReason({
            sessionKey: `${rowKeyBase}|chk_unv_flood`,
            reason: 'UNVERIFIED_FLOOD_GUARD',
            priceWon: row.bestPrice > 0 ? row.bestPrice : null,
            summary: row.rowSummary,
            score: conf.score,
          });
          return;
        }
        const checkAudioAllowed =
          !isLow &&
          !vibrateOnly &&
          canEmitCheckWithFloodGuard(row.checkReason ?? '확인알람') &&
          canEmitWithCategoryCooldown('CHECK', row.checkReason ?? '확인알람');

        nextSpecList.push({
          id: `${rowKeyBase}|CONFIRM`,
          orderId: rowKeyBase,
          kind: isLow ? 'UNVERIFIED' : 'CONFIRM',
          priceWon: row.bestPrice > 0 ? row.bestPrice : null,
          typeCargoLine: row.rowSummary,
          metaPrefix: 'MATCH',
          metaText: row.checkReason ?? '',
          confidenceScore: conf.score,
          confidenceGrade: conf.grade,
          vibrateOnly,
          silentOnly: isLow || (!vibrateOnly && !checkAudioAllowed),
          prioritySoundSkipped: f4Skipped,
          startedAtMs: batchNowMs,
          expiresAtMs: batchNowMs + (isLow ? unverifiedDisplaySeconds : confirmDisplaySeconds) * 1000,
        });
        const cKey = `${rowKeyBase}|check|${row.checkReason}|${confidenceSimMode}|${burstModeSim}`;
        if (!alertedSessionKeysRef.current.has(cKey)) {
          alertedSessionKeysRef.current.add(cKey);
          newSamples.push({
            id: logCounterRef.current++,
            time: nowTimeString(),
            timestampMs: Date.now(),
            category: isLow ? 'UNVERIFIED' : 'CHECK',
            priceWon: row.bestPrice > 0 ? row.bestPrice : null,
            score: conf.score,
            grade: conf.grade,
            mode: isLow ? 'SILENT_UNCERTAIN' : vibrateOnly ? 'BANNER_VIBRATE' : 'NORMAL',
            reason: reasonCode,
            reasonKo: getReasonLabelKo(reasonCode, row.checkReason ?? undefined),
            summary: row.rowSummary,
            source: 'SIMULATOR',
          });
          appendLog(`🔵 확인알람${modeTag} [${row.checkReason}] (${conf.score}% · ${getReasonLabelKo(reasonCode)})`, 'detect');
          if (checkAudioAllowed) {
            cues.push({
              kind: 'CONFIRM',
              profile: checkSoundProfile,
              soundOn: checkSoundEnabled,
              speech: `확인 ${row.checkReason}`,
            });
          }
          if (
            !row.urgentEligible &&
            urgentOptions.autoCaptureLearningEnabled &&
            !dlCapturedFingerprintsRef.current.has(`${rowKeyBase}|CONFIRM`)
          ) {
            dlCapturedFingerprintsRef.current.add(`${rowKeyBase}|CONFIRM`);
            const learned = webDeepLearningEngine.captureAndLearnUrgentOrder({
              fingerprint: `${rowKeyBase}|CONFIRM`,
              category: isLow ? 'UNVERIFIED' : 'CONFIRM',
              input: dlFeatureInput,
              routeHint: scenario.ocrLines.slice(0, 2).join(' → '),
              timestamp: nowTimeString(),
              saveToGallery: urgentOptions.autoCaptureGalleryEnabled,
              outcomeReason: row.checkReason || '확인 키워드 일치',
            });
            setDlSnapshot(learned.snapshot);
          }
        }
      }

      // 걸러진 알림(미발령) 사유 직관적 분석 기록
      if (!row.urgentEligible && !row.smallPriceEligible && !row.checkEligible) {
        const joinedRow = (scenario.orderRows?.[row.rowIndex] ?? scenario.ocrLines).join(' ');
        const matchedBlacklist = blacklistEnabled
          ? excludedKeywords.find((kw) => kw.trim().length > 0 && joinedRow.includes(kw.trim()))
          : undefined;
        let filteredCode = 'CONDITION_MISMATCH';
        let detail = `유형·크기 필터 미일치 (${row.rowSummary})`;
        if (matchedBlacklist) {
          filteredCode = 'BLACKLIST_BLOCKED';
          detail = `제외어 '${matchedBlacklist}' 포함`;
        } else if (quickTypeInfo.isNonQuickService) {
          filteredCode = 'NON_QUICK_SERVICE';
          detail = row.rowSummary;
        } else if (priceFilterEnabled && row.bestPrice > 0 && row.bestPrice < minPriceWon) {
          filteredCode = 'BELOW_MIN_PRICE';
          detail = `${formatWon(row.bestPrice)} < 기준 ${formatWon(minPriceWon)}`;
        } else if (!effectiveHasAcceptButton) {
          filteredCode = 'NO_ACCEPT_BUTTON';
          detail = effectiveHasDetailsButton ? '상세보기 버튼만 존재' : '수락 버튼 없음';
        } else if (!urgentAlarmEnabled && !smallPriceAlarmEnabled && !checkAlarmEnabled) {
          filteredCode = 'CATEGORY_DISABLED';
          detail = '모든 알람 스위치 꺼짐';
        } else if (!isUrgentAppAllowed && !isSmallPriceAppAllowed && !isCheckAppAllowed) {
          filteredCode = 'APP_EXCLUDED';
          detail = simulatedActiveApp;
        }
        recordFilteredReason({
          sessionKey: `${rowKeyBase}|filtered`,
          reason: filteredCode,
          priceWon: row.bestPrice > 0 ? row.bestPrice : null,
          summary: row.rowSummary,
          detail,
          score: conf.score,
        });
      }
    });

    const distinctOrderIds = Array.from(new Set(nextSpecList.map((b) => b.orderId).filter(Boolean)));
    const isMultiOrderScreen = distinctOrderIds.length >= 2;
    const topUrgent = nextSpecList.find((b) => b.kind === 'URGENT');

    setSpecBanners(nextSpecList);
    if (topUrgent) {
      launchUrgentVisualLifecycle(
        urgentOptions.displaySeconds,
        false,
        reducedMotionSim || urgentOptions.calmMode,
        {
          isMultiOrder: isMultiOrderScreen,
          targetOrderId: topUrgent.orderId,
          acceptVisible: effectiveHasAcceptButton,
        }
      );
    }
    if (newSamples.length > 0) {
      setSampleRecords((prev) => [...newSamples, ...prev].slice(0, 500));
    }

    cues.forEach((cue, idx) => {
      const delayMs = idx * 420;
      const tid = window.setTimeout(() => {
        if (cue.soundOn) {
          recordCategoryRing(cue.kind === 'CONFIRM' ? 'CHECK' : cue.kind);
          if (cue.kind === 'URGENT') {
            playAlertSound({
              soundIndex: urgentOptions.soundIndex,
              repeat: urgentOptions.soundRepeat,
              onCycleStart: (ts) => setAudioCycleStartPerfMs(ts),
            });
          } else if (cue.kind === 'CONFIRM') {
            playAlertSound({
              soundIndex: urgentOptions.confirmSoundIndex,
              repeat: urgentOptions.confirmSoundRepeat,
            });
          } else {
            playConfiguredTone(cue.profile);
          }
        }
        if (ttsEnabled) {
          speakKorean(cue.speech, idx === 0);
        }
      }, delayMs);
      audioTimersRef.current.push(tid);
    });

    if (urgentTop && checkTop) {
      setClickStatusMessage(
        `[긴급 1회 + 확인 1회 완료] ${
          orderedRows.length > 1
            ? `단가순 ${orderedRows.filter((r) => r.urgentEligible || r.checkEligible).length}건 순차 알림`
            : urgentTop.urgentReason
        }`
      );
    } else if (urgentTop) {
      setClickStatusMessage(
        effectiveHasAcceptButton
          ? autoTouchEnabled && conditionMatched && priceEval.meetsCondition
            ? `[긴급알람 1회] ${urgentTop.urgentReason} · 수락 확인 — 자동 터치 진행`
            : `[긴급알람 1회] ${urgentTop.urgentReason} · 수락 버튼 확인됨`
          : effectiveHasDetailsButton
            ? "'상세보기' 박스 감지됨 — 수락 대상 제외 (터치 차단)"
            : `[긴급알람 1회] ${urgentTop.urgentReason}`
      );
    } else if (smallPriceTop && checkTop) {
      setClickStatusMessage(
        `[소액 퀵 1회 + 확인 1회 완료] ${smallPriceTop.rowSummary} (${smallPriceTop.priceLabel})`
      );
    } else if (smallPriceTop) {
      setClickStatusMessage(
        `[소액 퀵 알람 1회] ${smallPriceTop.rowSummary} (${smallPriceTop.priceLabel}) — 기사 직접 확인 권장`
      );
    } else if (checkTop) {
      setClickStatusMessage(`[확인알람 1회] ${checkTop.checkReason} — 화면 확인 필요`);
    } else if (!urgentAlarmEnabled && !checkAlarmEnabled && !smallPriceAlarmEnabled) {
      setClickStatusMessage('긴급·확인·소액 알람 스위치가 모두 꺼져 있습니다.');
    } else if (conditionMatched) {
      setClickStatusMessage(
        `단가 미달 또는 선택 알람 꺼짐/앱 제외 (${priceLabel})`
      );
    } else {
      setClickStatusMessage('선택한 퀵 유형 또는 물품 크기 조건과 일치하지 않습니다.');
    }
  }, [
    isRecognitionActive,
    isOcrModeActive,
    isCurrentAlertChannelEnabled,
    runState,
    scenario,
    quickTypeInfo,
    conditionMatched,
    summaryLabel,
    alertEvaluations,
    priceEval,
    priceFilterEnabled,
    minPriceWon,
    smallPriceThresholdWon,
    confirmDisplaySeconds,
    smallPriceDisplaySeconds,
    unverifiedDisplaySeconds,
    urgentOptions.keepBannerAfterAccept,
    urgentOptions.displaySeconds,
    urgentOptions.autoCaptureLearningEnabled,
    urgentOptions.autoCaptureGalleryEnabled,
    screenOffSmallPriceEnabled,
    alarmEnabled,
    ocrAlarmEnabled,
    urgentAlarmEnabled,
    checkAlarmEnabled,
    smallPriceAlarmEnabled,
    urgentSoundEnabled,
    checkSoundEnabled,
    smallPriceSoundEnabled,
    urgentSoundProfile,
    checkSoundProfile,
    smallPriceSoundProfile,
    isUrgentAppAllowed,
    isCheckAppAllowed,
    isSmallPriceAppAllowed,
    isTargetAppAllowedNow,
    autoTouchEnabled,
    effectiveHasAcceptButton,
    blacklistEnabled,
    excludedKeywords,
    blacklistExceptionPriceWon,
    ttsEnabled,
    effectiveHasDetailsButton,
    isAssignedScreen,
    floatingCardAssigned,
    floatingCardDetailsOnly,
    floatingDelayedAcceptMode,
    confidenceSimMode,
    burstModeSim,
  ]);

  // 오더카드 자동 수락 터치 시뮬레이션 (건당 최대 15회 엄격 제한 · 검정 원 & 상단 미니 작동창 표시)
  useEffect(() => {
    if (!isAutoTouchAllowedActive || !autoTouchEnabled) {
      setTapCirclePos(null);
      return;
    }
    if (!accessibilityConnected || !conditionMatched || !priceEval.meetsCondition || isAssignedScreen) return;
    if (!acceptBoxPx || scenario.hasBlockingPopup || floatingCardAssigned) return;

    const currentCardKey = `${scenario.id}|${summaryLabel}|${priceEval.primaryPrice ?? 0}`;
    if (exhaustedCardKeyRef.current === currentCardKey) {
      setTapCirclePos(null);
      return;
    }

    let cancelled = false;
    let nextTimerId: number | undefined;
    let circleHideTimerId: number | undefined;
    let transitionTimeoutId: number | undefined;

    const scheduleHumanTap = (delayMs: number) => {
      nextTimerId = window.setTimeout(() => {
        if (cancelled) return;
        if (autoTouchCountRef.current >= 15) {
          exhaustedCardKeyRef.current = currentCardKey;
          const limitReason = '한 건당 최대 15회 터치 완료 — 현재 카드 터치 중지 (옵션 유지 중, 다음 오더 대기)';
          setAutoTouchStatusMessage(limitReason);
          setClickStatusMessage(limitReason);
          appendLog(limitReason, 'info');
          setTapCirclePos(null);
          return;
        }

        const nextCount = autoTouchCountRef.current + 1;
        autoTouchCountRef.current = nextCount;
        setAutoTouchAttemptCount(nextCount);
        awaitingAutoTransitionRef.current = true;
        setClickConsumedForFrame(true);

        const jitterX = Math.round((Math.random() - 0.5) * 10);
        const jitterY = Math.round((Math.random() - 0.5) * 8);
        const tapXPx = acceptBoxPx.centerX + jitterX;
        const tapYPx = acceptBoxPx.centerY + jitterY;
        const xPct = Math.min(95, Math.max(5, (tapXPx / geometry.widthPx) * 100));
        const yPct = Math.min(95, Math.max(5, (tapYPx / geometry.heightPx) * 100));
        setTapCirclePos({ xPct, yPct });
        if (circleHideTimerId !== undefined) window.clearTimeout(circleHideTimerId);
        circleHideTimerId = window.setTimeout(() => {
          if (!cancelled) setTapCirclePos(null);
        }, 300);

        const modePrefix = isStandaloneA11yActive ? '접근성 단독' : 'OCR+접근성';
        const speedLabel =
          autoTouchSpeedMode === 'INSTANT'
            ? '초고속'
            : autoTouchSpeedMode === 'FAST'
              ? '빠름'
              : autoTouchSpeedMode === 'AVERAGE'
                ? '평균'
                : '안전';
        const tapMsg = `[${modePrefix} ${speedLabel}${autoTouchBurstEnabled && nextCount <= autoTouchBurstCount ? `·연속${nextCount}/${autoTouchBurstCount}` : ''} 터치 ${nextCount}/15회] (${tapXPx}, ${tapYPx}) 검정 원 위치 터치`;
        setClickStatusMessage(tapMsg);
        setAutoTouchStatusMessage(`자동 터치 작동 중 (${speedLabel}) · ${nextCount}/15회 ('수락' 사라질 때까지 유지)`);
        appendLog(tapMsg, 'click');

        if (scenario.isFloatingCardInteractive) {
          const targetTapToAccept = floatingDelayedAcceptMode ? 3 : 1;
          if (nextCount >= targetTapToAccept) {
            transitionTimeoutId = window.setTimeout(() => {
              if (!cancelled) {
                setTapCirclePos(null);
                setFloatingCardAssigned(true);
              }
            }, 420);
            return;
          }
        }

        const isBurstStep = autoTouchBurstEnabled && nextCount < autoTouchBurstCount;
        const humanInterval = isBurstStep
          ? 35
          : autoTouchSpeedMode === 'INSTANT'
            ? Math.round(45 + Math.random() * 40)
            : autoTouchSpeedMode === 'FAST'
              ? Math.round(120 + Math.random() * 60)
              : autoTouchSpeedMode === 'AVERAGE'
                ? Math.round(320 + Math.random() * 160)
                : Math.round(500 + Math.random() * 200);
        scheduleHumanTap(humanInterval);
      }, delayMs);
    };

    const initialDelayMs =
      autoTouchSpeedMode === 'INSTANT'
        ? Math.round(Math.random() * 25)
        : autoTouchSpeedMode === 'FAST'
          ? Math.round(90 + Math.random() * 70)
          : autoTouchSpeedMode === 'AVERAGE'
            ? Math.round(280 + Math.random() * 160)
            : Math.round(460 + Math.random() * 220);
    scheduleHumanTap(initialDelayMs);

    return () => {
      cancelled = true;
      if (nextTimerId !== undefined) window.clearTimeout(nextTimerId);
      if (circleHideTimerId !== undefined) window.clearTimeout(circleHideTimerId);
      if (transitionTimeoutId !== undefined) window.clearTimeout(transitionTimeoutId);
    };
  }, [
    isRecognitionActive,
    isAutoTouchAllowedActive,
    isStandaloneA11yActive,
    autoTouchEnabled,
    accessibilityConnected,
    conditionMatched,
    priceEval.meetsCondition,
    priceEval.primaryPrice,
    summaryLabel,
    acceptBoxPx,
    geometry.widthPx,
    geometry.heightPx,
    scenario.id,
    scenario.hasBlockingPopup,
    scenario.isFloatingCardInteractive,
    floatingCardAssigned,
    floatingDelayedAcceptMode,
    autoTouchSpeedMode,
    autoTouchBurstEnabled,
    autoTouchBurstCount,
  ]);

  const toggleQuickType = (id: QuickTypeId) => {
    lastAlertedOrderKeyRef.current = '';
    setEnabledQuickTypes((prev) =>
      prev.includes(id) ? prev.filter((item) => item !== id) : [...prev, id]
    );
  };

  const toggleCargoKeyword = (id: CargoKeywordId) => {
    lastAlertedOrderKeyRef.current = '';
    setEnabledCargoKeywords((prev) =>
      prev.includes(id) ? prev.filter((item) => item !== id) : [...prev, id]
    );
  };

  const toggleTargetAppItem = (appName: string) => {
    setTargetAllApps(false);
    setSelectedTargetApps((prev) => {
      const next = prev.includes(appName)
        ? prev.filter((item) => item !== appName)
        : [...prev, appName];
      if (next.length === 0) {
        setTargetAllApps(true);
        appendLog('접근성 터치 적용 앱 변경: 전체 앱 (화면 전체)', 'info');
        return ['카카오 T 픽커'];
      }
      appendLog(`접근성 터치 적용 앱 변경: ${next.join(', ')}`, 'info');
      return next;
    });
  };

  const handleFoldChange = (nextFold: FoldMode) => {
    if (nextFold === foldMode) return;
    setFoldMode(nextFold);
    setClickConsumedForFrame(false);
    const nextGeo = computeFold5Geometry(nextFold, orientation);
    setClickStatusMessage('폴드 상태 변경으로 버튼 좌표를 재계산했습니다.');
    appendLog(`폴드 상태 전환: ${nextGeo.label} (버튼 좌표 재계산)`, 'info');
  };

  const handleOrientationToggle = () => {
    const nextOrient: Orientation = orientation === 'portrait' ? 'landscape' : 'portrait';
    setOrientation(nextOrient);
    setClickConsumedForFrame(false);
    const nextGeo = computeFold5Geometry(foldMode, nextOrient);
    setClickStatusMessage('화면 회전으로 버튼 좌표를 재계산했습니다.');
    appendLog(`화면 방향 전환: ${nextGeo.label} (버튼 좌표 재계산)`, 'info');
  };

  const handleScenarioSelect = (id: string) => {
    const target = SIMULATOR_SCENARIOS.find((s) => s.id === id);
    setScenarioId(id);
    setFloatingCardAssigned(false);
    exhaustedCardKeyRef.current = '';
    autoTouchCountRef.current = 0;
    setAutoTouchAttemptCount(0);
    setTapCirclePos(null);
    if (target?.recommendedFold && target.recommendedFold !== foldMode) {
      setFoldMode(target.recommendedFold);
    }
  };

  const handleToggleAutoTouch = () => {
    if (!accessibilityConnected && !autoTouchEnabled) {
      const msg = '접근성 서비스 연결 시에만 오더카드 자동 수락 터치를 켤 수 있습니다.';
      setAutoTouchStatusMessage(msg);
      appendLog(msg, 'error');
      return;
    }
    const next = !autoTouchEnabled;
    awaitingAutoTransitionRef.current = false;
    exhaustedCardKeyRef.current = '';
    autoTouchCountRef.current = 0;
    setAutoTouchAttemptCount(0);
    setTapCirclePos(null);
    setAutoTouchEnabled(next);
    const status = next
      ? "자동 터치 켜짐 (화면 공유 없이 감지 · '수락' 사라질 때까지 터치 · 옵션 유지)"
      : '자동 터치 꺼짐 (기존 알림 + 수동 확인 클릭 유지)';
    setAutoTouchStatusMessage(status);
    appendLog(status, 'info');
  };

  const handleApplyMinPrice = () => {
    const parsed = Number.parseInt(minPriceInput.replace(/,/g, ''), 10);
    if (!Number.isFinite(parsed) || parsed < 0) return;
    lastAlertedOrderKeyRef.current = '';
    setMinPriceWon(parsed);
    appendLog(`알림·자동터치 최소 단가 기준 변경: ${formatWon(parsed)} 이상`, 'info');
  };

  const handleApplySmallPriceThreshold = () => {
    const parsed = Number.parseInt(smallPriceThresholdInput.replace(/,/g, ''), 10);
    if (!Number.isFinite(parsed) || parsed < 1000) return;
    lastAlertedOrderKeyRef.current = '';
    setSmallPriceThresholdWon(parsed);
    appendLog(`소액 퀵 기준 금액 변경: ${formatWon(parsed)} 미만`, 'info');
  };

  const handleStartOcr = () => {
    if (runState === 'paused') {
      setRunState('running');
      appendLog('OCR 재개됨', 'info');
      return;
    }
    lastFingerprintRef.current = '';
    setClickConsumedForFrame(false);
    setRunState('running');
    appendLog('실시간 OCR 시뮬레이션 시작 (퀵 유형·크기·단가 판별)', 'info');
  };

  const handlePauseOcr = () => {
    setRunState('paused');
    appendLog('OCR 일시정지됨', 'info');
  };

  const handleStopOcr = () => {
    setRunState('idle');
    lastFingerprintRef.current = '';
    setLastDetectedSummary('없음');
    setLastDetectedTime('');
    setClickConsumedForFrame(false);
    setClickStatusMessage('OCR 정지됨');
    appendLog('OCR 정지됨', 'info');
  };

  const handleUserConfirmedClick = () => {
    if (!isRecognitionActive) {
      appendLog('인식이 실행 중이 아니어서 클릭을 실행하지 않았습니다.', 'error');
      return;
    }
    if (!accessibilityConnected) {
      appendLog('접근성 서비스가 비활성화되어 클릭을 실행할 수 없습니다.', 'error');
      return;
    }
    if (!priceEval.meetsCondition) {
      appendLog(`단가 기준(${formatWon(minPriceWon)} 이상)을 충족하지 않아 클릭을 차단했습니다.`, 'error');
      return;
    }
    if (scenario.hasBlockingPopup || !acceptBoxPx) {
      appendLog('수락 버튼이 확실히 확인되지 않아 클릭을 차단했습니다.', 'error');
      return;
    }
    if (clickConsumedForFrame) {
      appendLog('중복 클릭 방지: 이미 1회 클릭이 실행된 화면입니다.', 'error');
      return;
    }

    setClickConsumedForFrame(true);
    const status = `좌표 (${acceptBoxPx.centerX}, ${acceptBoxPx.centerY}) 1회 클릭 시뮬레이션 완료 (실제 배정 여부는 카카오 T 픽커 화면 확인 필요)`;
    setClickStatusMessage(status);
    appendLog(status, 'click');
  };

  const canConfirmClick =
    isRecognitionActive &&
    accessibilityConnected &&
    conditionMatched &&
    priceEval.meetsCondition &&
    acceptBoxPx !== null &&
    !scenario.hasBlockingPopup &&
    !clickConsumedForFrame;

  const frameAspectStyle = useMemo(() => {
    if (foldMode === 'cover') {
      return orientation === 'portrait' ? 'w-[280px] h-[540px]' : 'w-full max-w-[540px] h-[250px]';
    }
    return orientation === 'portrait' ? 'w-full max-w-[440px] h-[500px]' : 'w-full max-w-[520px] h-[420px]';
  }, [foldMode, orientation]);

  return (
    <div className="space-y-6">
      <div className="rounded-xl border border-amber-300 bg-amber-50/70 px-4 py-3 text-sm text-amber-950 flex flex-col sm:flex-row sm:items-center sm:justify-between gap-2">
        <div className="flex items-start sm:items-center gap-2.5">
          <AlertTriangle className="w-4 h-4 text-amber-700 shrink-0 mt-0.5 sm:mt-0" />
          <span>
            <strong>폴드5 실기기 v{APP_VERSION} 업데이트</strong> — 확인·소액·불확실 <strong>배너 표출 시간(5초~5분)</strong> 및 <strong>소액·불확실 폭주 방지</strong>, <strong>소액 기준 금액(기본 6,000원) 자유 설정</strong>, <strong>기준단가(긴급알림+자동터치) 동적 연동</strong>, <strong>화면 꺼짐 시 소액 알림 퀵 ON/OFF</strong>, <strong>자동터치 속도(초고속·빠름·평균·안전)·1~3회 연속터치</strong>를 실기기 Android 앱과 1:1 통일 반영했습니다.
          </span>
        </div>
      </div>

      <div className="grid grid-cols-1 lg:grid-cols-12 gap-6 items-start">
        {/* 좌측: 갤럭시 Z 폴드5 화면 시뮬레이터 */}
        <section className="lg:col-span-7 bg-white border border-slate-200 rounded-xl p-5 space-y-4">
          <div className="flex flex-wrap items-center justify-between gap-3 pb-3 border-b border-slate-100">
            <div>
              <div className="flex flex-wrap items-center gap-2">
                <h2 className="text-base font-bold text-slate-900">갤럭시 Z 폴드5 화면 시뮬레이터</h2>
                <span className="px-1.5 py-0.5 rounded bg-blue-100 text-blue-800 text-[11px] font-mono font-bold">
                  v{APP_VERSION}
                </span>
                <span className="text-[11px] font-medium text-emerald-800 bg-emerald-50 border border-emerald-200 rounded px-2 py-0.5">
                  {VERSION_CHANGELOG_INLINE}
                </span>
              </div>
              <p className="text-xs text-slate-500 font-mono tabular-nums mt-0.5">{geometry.label}</p>
            </div>

            <div className="flex flex-wrap items-center gap-2">
              <div className="flex items-center p-1 bg-slate-100 rounded-lg">
                <button
                  type="button"
                  onClick={() => handleFoldChange('cover')}
                  className={`flex items-center gap-1.5 px-3 py-1.5 text-xs font-medium rounded-md transition-colors whitespace-nowrap shrink-0 min-h-[36px] ${
                    foldMode === 'cover' ? 'bg-white text-slate-900 shadow-sm' : 'text-slate-600 hover:text-slate-900'
                  }`}
                >
                  <Smartphone className="w-3.5 h-3.5" />
                  접은 화면
                </button>
                <button
                  type="button"
                  onClick={() => handleFoldChange('unfolded')}
                  className={`flex items-center gap-1.5 px-3 py-1.5 text-xs font-medium rounded-md transition-colors whitespace-nowrap shrink-0 min-h-[36px] ${
                    foldMode === 'unfolded' ? 'bg-white text-slate-900 shadow-sm' : 'text-slate-600 hover:text-slate-900'
                  }`}
                >
                  <Tablet className="w-3.5 h-3.5" />
                  펼친 화면
                </button>
              </div>

              <button
                type="button"
                onClick={handleOrientationToggle}
                className="flex items-center gap-1.5 px-3 py-1.5 text-xs font-medium border border-slate-200 rounded-lg text-slate-700 hover:bg-slate-50 transition-colors whitespace-nowrap shrink-0 min-h-[40px]"
              >
                <RotateCw className="w-3.5 h-3.5" />
                {orientation === 'portrait' ? '세로 모드' : '가로 모드'}
              </button>

              <button
                type="button"
                onClick={runScreenOffSimulation}
                className={`flex items-center gap-1.5 px-3 py-1.5 text-xs font-bold rounded-lg transition-colors whitespace-nowrap shrink-0 min-h-[40px] border ${
                  screenOffPhase !== null
                    ? 'bg-rose-600 text-white border-rose-600 hover:bg-rose-700'
                    : 'bg-slate-900 text-cyan-300 border-slate-800 hover:bg-slate-800'
                }`}
              >
                <Moon className="w-3.5 h-3.5" />
                {screenOffPhase !== null ? '화면 꺼짐 시뮬 종료' : '화면 꺼짐 오더 테스트'}
              </button>
            </div>
          </div>

          <div className="space-y-1.5">
            <div className="flex items-center justify-between">
              <span className="text-xs font-semibold text-slate-700">테스트 화면 선택 (실제 첨부 퀵 유형별 화면)</span>
              <button
                type="button"
                onClick={() => setShowOverlayBoxes((v) => !v)}
                className="text-xs font-medium text-blue-700 hover:underline whitespace-nowrap shrink-0"
              >
                {showOverlayBoxes ? '인식 영역 박스 숨기기' : '인식 영역 박스 보기'}
              </button>
            </div>
            <div className="grid grid-cols-1 sm:grid-cols-2 gap-1.5">
              {SIMULATOR_SCENARIOS.map((item) => {
                const active = item.id === scenario.id;
                return (
                  <button
                    key={item.id}
                    type="button"
                    onClick={() => handleScenarioSelect(item.id)}
                    className={`text-left px-3 py-2 rounded-lg border text-xs transition-colors min-h-[44px] ${
                      active
                        ? 'border-blue-600 bg-blue-50/70 text-slate-900 font-semibold'
                        : 'border-slate-200 bg-white text-slate-700 hover:bg-slate-50'
                    }`}
                  >
                    <div className="truncate">{item.title}</div>
                    <div className="text-[11px] text-slate-500 font-normal truncate mt-0.5">{item.subtitle}</div>
                  </button>
                );
              })}
            </div>
          </div>

          {scenario.isFloatingCardInteractive && (
            <div className="rounded-lg border border-slate-200 bg-slate-50 px-3 py-2.5 flex flex-wrap items-center justify-between gap-3">
              <div className="flex items-center gap-2.5 flex-1 min-w-[200px]">
                <label htmlFor="floating-y-slider" className="text-xs font-semibold text-slate-700 whitespace-nowrap">
                  카드 위아래 위치 ({floatingTopPct}%)
                </label>
                <input
                  id="floating-y-slider"
                  type="range"
                  min={8}
                  max={72}
                  value={floatingTopPct}
                  onChange={(e) => setFloatingTopPct(Number(e.target.value))}
                  className="flex-1 accent-blue-700"
                />
              </div>
              <div className="flex flex-wrap items-center gap-2">
                <button
                  type="button"
                  onClick={() => {
                    setFloatingCardAssigned(false);
                    setFloatingCardDetailsOnly((v) => !v);
                    autoTouchCountRef.current = 0;
                    setAutoTouchAttemptCount(0);
                    lastFingerprintRef.current = '';
                  }}
                  className={`px-2.5 py-1.5 text-xs font-semibold rounded-md border transition-colors whitespace-nowrap ${
                    floatingCardDetailsOnly
                      ? 'bg-rose-50 border-rose-300 text-rose-800'
                      : 'bg-teal-50 border-teal-300 text-teal-800'
                  }`}
                >
                  {floatingCardDetailsOnly ? '표시 중: 상세보기 (차단 테스트)' : '표시 중: 36,800P 수락'}
                </button>
                {!floatingCardDetailsOnly && (
                  <button
                    type="button"
                    onClick={() => {
                      setFloatingCardAssigned(false);
                      setFloatingDelayedAcceptMode((v) => !v);
                      autoTouchCountRef.current = 0;
                      setAutoTouchAttemptCount(0);
                      lastFingerprintRef.current = '';
                    }}
                    className={`px-2.5 py-1.5 text-xs font-semibold rounded-md border transition-colors whitespace-nowrap ${
                      floatingDelayedAcceptMode
                        ? 'bg-blue-50 border-blue-300 text-blue-800'
                        : 'bg-white border-slate-300 text-slate-700 hover:bg-slate-50'
                    }`}
                  >
                    {floatingDelayedAcceptMode ? '지연 수락 테스트 (3회째 사라짐)' : '즉시 수락 (1회)'}
                  </button>
                )}
                {floatingCardAssigned && (
                  <button
                    type="button"
                    onClick={() => {
                      setFloatingCardAssigned(false);
                      setClickConsumedForFrame(false);
                      exhaustedCardKeyRef.current = '';
                      autoTouchCountRef.current = 0;
                      setAutoTouchAttemptCount(0);
                      lastFingerprintRef.current = '';
                    }}
                    className="px-2.5 py-1.5 text-xs font-semibold rounded-md bg-blue-700 text-white hover:bg-blue-800 whitespace-nowrap"
                  >
                    새 오더카드 띄우기
                  </button>
                )}
              </div>
            </div>
          )}

          <div className="bg-slate-100 rounded-xl p-4 flex items-center justify-center min-h-[560px]">
            <div
              className={`relative bg-white rounded-2xl border-4 border-slate-900 overflow-hidden shadow-sm transition-all duration-200 flex flex-col ${frameAspectStyle}`}
            >
              {/* 갤럭시 Z 폴드5 최상단 시스템 상태바 (시계·펀치홀·배터리 줄 — 'statusbar' 모드 시 HUD가 이 줄에만 표시되어 앱 영역 침범 0%) */}
              <div className="bg-slate-950 text-white px-2.5 h-[22px] flex items-center justify-between gap-1.5 text-[9px] font-mono shrink-0 z-40 border-b border-slate-800/80 select-none">
                <div className="flex items-center gap-1.5 min-w-0">
                  <span className="font-bold tracking-tight text-slate-100 shrink-0">10:06</span>
                  {autoTouchHudMode === 'statusbar' &&
                    (isRecognitionActive || (autoTouchEnabled && accessibilityConnected)) &&
                    specBanners.length === 0 &&
                    !urgentShowIntro && (
                      <button
                        type="button"
                        onClick={() => setAutoTouchHudMode('expanded')}
                        title="시간·배터리 줄 HUD (앱 침범 0%) — 누르면 전체 바"
                        className={`inline-flex items-center gap-1 rounded-full px-1.5 py-[1px] border leading-none whitespace-nowrap ${
                          autoTouchEnabled && accessibilityConnected
                            ? autoTouchAttemptCount > 0 && isAutoTouchAllowedActive
                              ? 'bg-emerald-950/95 border-emerald-400/80 text-emerald-300'
                              : 'bg-cyan-950/95 border-cyan-400/75 text-cyan-200'
                            : 'bg-slate-900 border-slate-600 text-slate-300'
                        }`}
                      >
                        <span
                          className={`w-1.5 h-1.5 rounded-full shrink-0 ${
                            autoTouchEnabled && accessibilityConnected
                              ? autoTouchAttemptCount > 0 && isAutoTouchAllowedActive
                                ? 'bg-emerald-400 animate-pulse'
                                : 'bg-cyan-400'
                              : 'bg-slate-400'
                          }`}
                        />
                        <span className="font-bold text-[8px]">
                          {!autoTouchEnabled || !accessibilityConnected
                            ? '감시'
                            : !isTargetAppAllowedNow
                              ? '대기'
                              : autoTouchAttemptCount > 0 && isAutoTouchAllowedActive && acceptBoxPx && !floatingCardAssigned
                                ? `터치 ${autoTouchAttemptCount}/15`
                                : '터치'}
                        </span>
                        {urgentFloodBlockedCount > 0 && (
                          <span className="text-[7.5px] text-amber-300">·폭주{urgentFloodBlockedCount}</span>
                        )}
                      </button>
                    )}
                </div>

                {/* 폴드5 커버 세로 카메라 펀치홀 영역 */}
                {foldMode === 'cover' && orientation === 'portrait' && (
                  <span className="w-2.5 h-2.5 rounded-full bg-black border border-slate-700 shrink-0" aria-hidden="true" />
                )}

                <div className="flex items-center gap-1 text-[8.5px] text-slate-200 shrink-0">
                  <span>5G</span>
                  <span className="px-1 py-[0.5px] rounded-[2px] border border-slate-500 text-[8px] leading-none">
                    72%
                  </span>
                </div>
              </div>

              {/* 위 알림창만 표시 모드: 플로팅 배너 0% 제거 후 휴대폰 최상단 알림 영역에 작게 표시 */}
              {autoTouchHudMode === 'notification' &&
                (isRecognitionActive || (autoTouchEnabled && accessibilityConnected)) && (
                  <div className="bg-slate-900 text-white px-2.5 py-[2.5px] flex items-center justify-between gap-1.5 text-[9px] border-b border-slate-800 shrink-0 z-40">
                    <div className="flex items-center gap-1.5 min-w-0">
                      <span
                        className={`w-1.5 h-1.5 rounded-full shrink-0 ${
                          autoTouchEnabled && accessibilityConnected
                            ? autoTouchAttemptCount > 0 && isAutoTouchAllowedActive
                              ? 'bg-emerald-400 animate-pulse'
                              : 'bg-cyan-400'
                            : 'bg-slate-400'
                        }`}
                      />
                      <span className="font-semibold truncate">
                        {autoTouchEnabled && accessibilityConnected
                          ? `퀵콜 위 알림창 · ${
                              autoTouchAttemptCount > 0 && isAutoTouchAllowedActive
                                ? `터치 ${autoTouchAttemptCount}/15`
                                : '자동터치 우선 대기'
                            }`
                          : '퀵콜 · 대기'}
                      </span>
                      {urgentFloodBlockedCount > 0 && (
                        <span className="text-[8px] text-amber-300 font-mono shrink-0">
                          폭주{urgentFloodBlockedCount}
                        </span>
                      )}
                    </div>
                    <button
                      type="button"
                      onClick={() => {
                        setAutoTouchHudMode('statusbar');
                        appendLog('상단 배너 모드: 시간·배터리 줄(침범 0%)로 전환', 'info');
                      }}
                      className="px-1.5 py-[1px] rounded bg-slate-800 hover:bg-slate-700 text-[8px] text-cyan-200 border border-slate-600 shrink-0"
                    >
                      시간줄
                    </button>
                  </div>
                )}

              <div className="relative flex-1 min-h-0 w-full overflow-hidden">
              {scenario.isFloatingCardInteractive ? (
                <div className="relative h-full w-full bg-gradient-to-b from-slate-800 via-slate-700 to-slate-900 text-white overflow-hidden">
                  {/* One UI 홈 화면 배경 아이콘 시뮬레이션 */}
                  <div className="grid grid-cols-4 gap-3 px-4 pt-6 opacity-45">
                    {['전화', '메시지', '캘린더', '카카오 T', '지도', '메모', '설정', '퀵콜'].map((appName) => (
                      <div key={appName} className="flex flex-col items-center gap-1">
                        <div className="w-10 h-10 rounded-xl bg-white/25" />
                        <span className="text-[9px] truncate">{appName}</span>
                      </div>
                    ))}
                  </div>

                  {floatingCardAssigned ? (
                    <div className="absolute inset-0 bg-white text-slate-900 p-4 flex flex-col justify-between">
                      <div className="space-y-3">
                        <div className="flex items-center justify-between text-xs text-slate-500">
                          <span className="font-mono">KJ09AUTO</span>
                          <span className="font-semibold text-teal-700">배정 완료 · 자동 터치 중지됨</span>
                        </div>
                        <h3 className="text-lg font-bold text-slate-900">픽업지로 출발해 주세요</h3>
                        <p className="text-xs text-slate-600">
                          오더가 배정되어 화면이 전환되었으므로 자동 터치 스위치가 자동으로 꺼졌습니다.
                        </p>
                      </div>
                      <div className="w-full py-3 rounded-lg bg-slate-800 text-white text-center text-xs font-bold">
                        픽업 출발 (자동 터치 비활성)
                      </div>
                    </div>
                  ) : (
                    <div
                      style={{ top: `${floatingTopPct}%` }}
                      className="absolute inset-x-2 bg-white text-slate-900 rounded-xl shadow-lg border border-slate-200 overflow-hidden transition-[top] duration-150"
                    >
                      <div className="flex items-stretch">
                        <div className="w-7 flex items-center justify-center text-slate-400 border-r border-slate-100 text-xs">
                          ×
                        </div>
                        <div className="flex-1 px-2.5 py-2 space-y-1 min-w-0">
                          <div className="text-[11px] font-bold text-slate-900 truncate">
                            강남 신사 <span className="font-normal text-slate-500">2.5km</span>
                          </div>
                          <div className="text-[11px] font-bold text-slate-900 truncate">
                            화성 동탄 <span className="font-normal text-slate-500">36km</span>
                          </div>
                          <div className="flex items-center gap-1 text-[10px] font-bold">
                            <span className="px-1.5 py-0.5 rounded bg-teal-50 text-teal-800">퀵</span>
                            <span className="text-slate-700">소형</span>
                          </div>
                        </div>
                        <div
                          className={`w-[86px] flex flex-col items-center justify-center px-2 py-2 text-white font-bold ${
                            floatingCardDetailsOnly ? 'bg-teal-700' : 'bg-teal-600'
                          }`}
                        >
                          <span className="text-xs font-mono tabular-nums">
                            {floatingCardDetailsOnly ? '4,400 P' : '36,800 P'}
                          </span>
                          <span className="text-xs mt-0.5">
                            {floatingCardDetailsOnly ? '상세보기' : '수락'}
                          </span>
                        </div>
                      </div>
                    </div>
                  )}
                </div>
              ) : scenario.sourceType === 'attached-screenshot' && scenario.imageSrc ? (
                <img
                  src={scenario.imageSrc}
                  alt={scenario.title}
                  referrerPolicy="no-referrer"
                  className="w-full h-full object-contain bg-white select-none"
                />
              ) : scenario.id === 'mixed_service_y_axis_rows_21480' ? (
                <div className="flex flex-col h-full bg-white text-slate-900 p-3 pt-16 space-y-2.5">
                  <div className="flex items-center justify-between text-[11px] text-slate-500 pb-1 border-b border-slate-200">
                    <span>리스트 설정 · 추천순 · 10km</span>
                    <span className="font-semibold text-teal-700">Y축 3건 분리</span>
                  </div>
                  <div className="border-b border-slate-200 pb-2.5 flex items-center justify-between gap-2">
                    <div className="space-y-1 min-w-0">
                      <div className="flex items-center gap-1 text-[11px] font-bold">
                        <span className="px-1.5 py-0.5 rounded bg-teal-50 text-teal-700">퀵</span>
                        <span className="px-1.5 py-0.5 rounded bg-orange-50 text-orange-700">급송</span>
                        <span className="text-slate-700">소형</span>
                        <span className="text-slate-500 font-normal ml-1">강남</span>
                      </div>
                      <div className="text-xs font-bold text-slate-900 truncate">3.7km 영등포 여의 → 학동</div>
                    </div>
                    <div className="text-base font-extrabold font-mono text-orange-600 shrink-0">21,480</div>
                  </div>
                  <div className="border-b border-slate-200 pb-2.5 flex items-center justify-between gap-2">
                    <div className="space-y-1 min-w-0">
                      <div className="flex items-center gap-1 text-[11px] font-bold">
                        <span className="px-1.5 py-0.5 rounded bg-purple-50 text-purple-700">도보</span>
                        <span className="text-slate-500 font-normal">준비 10분 · 150m 60분 내</span>
                      </div>
                      <div className="text-xs font-bold text-slate-900 truncate">234m 파리바게트 → 도곡캐슬</div>
                    </div>
                    <div className="text-base font-extrabold font-mono text-slate-900 shrink-0">2,500</div>
                  </div>
                  <div className="border-b border-slate-200 pb-2.5 flex items-center justify-between gap-2">
                    <div className="space-y-1 min-w-0">
                      <div className="flex items-center gap-1 text-[11px] font-bold">
                        <span className="px-1.5 py-0.5 rounded bg-sky-50 text-sky-700">대리</span>
                        <span className="text-slate-500 font-normal">성동구 25분</span>
                      </div>
                      <div className="text-xs font-bold text-slate-900 truncate">150m 수서동 → 금호동 금호역</div>
                    </div>
                    <div className="text-right shrink-0">
                      <div className="text-[10px] font-bold text-orange-600">추천가</div>
                      <div className="text-base font-extrabold font-mono text-orange-600">27,000</div>
                    </div>
                  </div>
                  <p className="text-[11px] text-slate-500 leading-relaxed pt-1">
                    같은 Y축 행만 한 배정건으로 묶어 <strong>대리 27,000원</strong>이 <strong>1행 퀵 단가</strong>로 섞이지 않습니다.
                  </p>
                </div>
              ) : scenario.isScreenOffPopup && scenario.mockOrder ? (
                <div className="relative flex flex-col h-full bg-slate-950 text-white p-3.5 justify-between overflow-hidden">
                  <div className="pt-10 text-center space-y-1">
                    <div className="text-[11px] font-medium text-sky-300">화면 꺼짐 → 퀵 팝업 자동 깨우기 반응</div>
                    <div className="text-3xl font-extralight tracking-tight font-mono">03:45</div>
                    <div className="text-[11px] text-slate-400">12월 14일 월요일 · 잠금화면</div>
                  </div>
                  <div className="rounded-xl bg-white text-slate-900 p-3 shadow-xl border border-slate-200 flex items-center justify-between gap-2.5">
                    <div className="min-w-0 space-y-1">
                      <div className="text-[10px] font-semibold text-slate-500">카카오 T 픽커 · 실시간 팝업</div>
                      <div className="flex items-center gap-1 text-[11px] font-bold">
                        <span className="px-1.5 py-0.5 rounded bg-teal-50 text-teal-700">퀵</span>
                        <span className="px-1.5 py-0.5 rounded bg-orange-50 text-orange-700">급송</span>
                        <span className="text-slate-800">소형</span>
                      </div>
                      <div className="text-[11px] font-bold text-slate-900 truncate">{scenario.mockOrder.title}</div>
                      <div className="text-xs font-extrabold font-mono text-emerald-700">{scenario.mockOrder.priceText}</div>
                    </div>
                    <div className="px-3.5 py-4 rounded-lg bg-teal-600 text-white text-xs font-bold shrink-0">
                      수락
                    </div>
                  </div>
                  <div className="pb-6 text-center text-[10.5px] text-slate-400">
                    화면 꺼짐 상태에서도 퀵 팝업 조건 충족 시 화면 깨우기 + 알림음 + 배너 동시 작동
                  </div>
                </div>
              ) : (
                scenario.mockOrder && (
                  <div className="flex flex-col h-full bg-white text-slate-900 p-3.5 justify-between">
                    <div className="space-y-3">
                      <div className="flex items-center justify-between text-xs text-slate-400 font-mono">
                        <span>{scenario.mockOrder.orderCode}</span>
                        <div className="flex items-center gap-1 text-[11px] font-sans font-semibold">
                          {scenario.mockOrder.badges.map((badge) => (
                            <span key={badge} className="px-1.5 py-0.5 bg-blue-50 text-blue-700 rounded">
                              {badge}
                            </span>
                          ))}
                        </div>
                      </div>

                      <h3 className="text-lg font-bold text-blue-700 leading-snug">{scenario.mockOrder.title}</h3>

                      <div className="text-base font-bold font-mono tabular-nums text-emerald-700 bg-emerald-50 border border-emerald-200 rounded-lg px-3 py-2">
                        {scenario.mockOrder.priceLabel ?? '최종 수익'} {scenario.mockOrder.priceText}
                      </div>

                      <div className="bg-slate-50 border border-slate-200 rounded-lg p-2.5 text-xs text-slate-700">
                        {scenario.mockOrder.cargoInfo}
                      </div>

                      <div className="space-y-1.5 text-xs">
                        <div>
                          <span className="text-slate-400 mr-2">출발</span>
                          <span className="font-semibold text-slate-900">{scenario.mockOrder.pickup}</span>
                        </div>
                        <div>
                          <span className="text-slate-400 mr-2">도착</span>
                          <span className="font-semibold text-slate-900">{scenario.mockOrder.dropoff}</span>
                        </div>
                      </div>
                    </div>

                    <div className="flex items-center gap-2 pt-2">
                      {scenario.mockOrder.buttons.map((btn) => (
                        <div
                          key={btn.label}
                          className={`flex-1 py-3 text-center text-sm font-bold rounded-lg ${
                            btn.variant === 'accept' ? 'bg-teal-600 text-white' : 'bg-slate-600 text-white'
                          }`}
                        >
                          {btn.label}
                        </div>
                      ))}
                    </div>
                  </div>
                )
              )}

              {isRecognitionActive && showOverlayBoxes && !floatingCardAssigned && (
                <div className="absolute inset-0 pointer-events-none">
                  {scenario.isFloatingCardInteractive ? (
                    <div
                      style={{
                        left: '66%',
                        top: `${floatingTopPct}%`,
                        width: '31%',
                        height: '14%',
                      }}
                      className={`absolute rounded border-2 ${
                        floatingCardDetailsOnly
                          ? 'border-dashed border-rose-500 bg-rose-500/15'
                          : 'border-emerald-400 bg-emerald-500/15'
                      }`}
                    >
                      <span
                        className={`absolute -top-5 right-0 px-1.5 py-0.5 text-[10px] font-semibold rounded whitespace-nowrap text-white ${
                          floatingCardDetailsOnly ? 'bg-rose-700' : 'bg-emerald-700'
                        }`}
                      >
                        {floatingCardDetailsOnly ? '상세보기 (터치 차단)' : '36,800P / 수락 (터치 가능)'}
                      </span>
                    </div>
                  ) : (
                    scenario.boxes.map((box, idx) => {
                      const colorClass =
                        box.kind === 'accept'
                          ? 'border-2 border-emerald-600 bg-emerald-500/15 text-emerald-950'
                          : box.kind === 'price'
                            ? 'border-2 border-amber-600 bg-amber-500/15 text-amber-950'
                            : box.kind === 'quicktype'
                              ? 'border-2 border-teal-600 bg-teal-500/15 text-teal-950'
                              : box.kind === 'keyword'
                                ? 'border-2 border-blue-600 bg-blue-500/15 text-blue-950'
                                : box.kind === 'popup'
                                  ? 'border-2 border-red-600 bg-red-500/15 text-red-950'
                                  : 'border-2 border-dashed border-rose-500 bg-rose-500/10 text-rose-900';

                      const tagBg =
                        box.kind === 'accept'
                          ? 'bg-emerald-700 text-white'
                          : box.kind === 'price'
                            ? 'bg-amber-700 text-white'
                            : box.kind === 'quicktype'
                              ? 'bg-teal-700 text-white'
                              : box.kind === 'keyword'
                                ? 'bg-blue-700 text-white'
                                : box.kind === 'popup'
                                  ? 'bg-red-700 text-white'
                                  : 'bg-rose-700 text-white';

                      return (
                        <div
                          key={`${box.label}-${idx}`}
                          style={{
                            left: `${box.xPct}%`,
                            top: `${box.yPct}%`,
                            width: `${box.wPct}%`,
                            height: `${box.hPct}%`,
                          }}
                          className={`absolute rounded ${colorClass}`}
                        >
                          <span
                            className={`absolute -top-5 left-0 px-1.5 py-0.5 text-[10px] font-semibold rounded whitespace-nowrap ${tagBg}`}
                          >
                            {box.label}
                          </span>
                        </div>
                      );
                    })
                  )}
                </div>
              )}

              {/* 전체화면 인트로 컷인 + 화면 전체 적색 경보 띠 (자동터치 우선 활성 중에는 인트로 컷인 생략, 인트로 표시 중 배너 겹침 차단) */}
              {(() => {
                const introShowingNow =
                  urgentShowIntro &&
                  urgentOptions.introEnabled &&
                  !(reducedMotionSim || urgentOptions.calmMode) &&
                  !(
                    autoTouchEnabled &&
                    accessibilityConnected &&
                    isTargetAppAllowedNow &&
                    !!acceptBoxPx &&
                    !floatingCardAssigned
                  );
                return (
                  <>
                    <UrgentFullscreenOverlays
                      active={
                        isRecognitionActive &&
                        isCurrentAlertChannelEnabled &&
                        specBanners.some((b) => b.kind === 'URGENT')
                      }
                      settling={urgentSettling}
                      showIntro={introShowingNow}
                      priceWon={specBanners.find((b) => b.kind === 'URGENT')?.priceWon ?? null}
                      options={{
                        ...urgentOptions,
                        calmMode: reducedMotionSim || urgentOptions.calmMode,
                      }}
                      triggerKey={urgentTriggerKey}
                    />

                    {/* 사이버펑크 디스토피아 밀리터리 HUD 상단 단일 세로 스택 (배너·인트로·HUD 상호 배타 겹침 0%) */}
                    <CyberpunkBannerStack
                      showHud={isRecognitionActive || (autoTouchEnabled && accessibilityConnected)}
                      hudMode={autoTouchHudMode}
                      hudMinimized={autoTouchHudMode === 'statusbar' || autoTouchHudMode === 'micro'}
                      onChangeHudMode={(mode) => {
                        setAutoTouchHudMode(mode);
                        appendLog(
                          `상단 배너 모드 변경: ${
                            mode === 'statusbar'
                              ? '시간·배터리 줄 (화면 침범 0%)'
                              : mode === 'notification'
                                ? '위 알림창만 (오버레이 0%)'
                                : mode === 'micro'
                                  ? '초소형 미니 점'
                                  : '전체 바 확장'
                          }`,
                          'info'
                        );
                      }}
                      onToggleHudMinimize={() =>
                        setAutoTouchHudMode((prev) => (prev === 'expanded' ? 'statusbar' : 'expanded'))
                      }
                      floodBlockedCount={urgentFloodBlockedCount}
                      autoTouchPriorityActive={autoTouchEnabled && accessibilityConnected && isTargetAppAllowedNow}
                      hudChipText={
                        !autoTouchEnabled || !accessibilityConnected
                          ? '터치 OFF'
                          : !isTargetAppAllowedNow
                            ? `대기(${targetAppScopeSummary})`
                            : autoTouchAttemptCount > 0 && isAutoTouchAllowedActive && acceptBoxPx && !floatingCardAssigned
                              ? `터치 ${autoTouchAttemptCount}/15`
                              : specBanners.some((b) => b.kind === 'URGENT')
                                ? '터치 우선'
                                : '터치 대기'
                      }
                      hudActive={
                        autoTouchEnabled &&
                        accessibilityConnected &&
                        autoTouchAttemptCount > 0 &&
                        isAutoTouchAllowedActive &&
                        !!acceptBoxPx &&
                        !floatingCardAssigned
                      }
                      banners={
                        isRecognitionActive && isCurrentAlertChannelEnabled && !introShowingNow ? specBanners : []
                      }
                      reducedMotion={reducedMotionSim}
                      isNarrow={foldMode === 'cover' && orientation === 'portrait'}
                      isWide={foldMode === 'unfolded'}
                      carouselDurationSec={urgentOptions.displaySeconds}
                      urgentOptions={urgentOptions}
                      urgentSettling={urgentSettling}
                      urgentLeaving={urgentLeaving}
                      urgentStartedAtMs={urgentStartedAtMs}
                      urgentTriggerKey={urgentTriggerKey}
                      audioCycleStartPerfMs={audioCycleStartPerfMs}
                      onDismissAll={() => dismissUrgentBannersNow(true)}
                      onDismissBanner={(id) => {
                        const target = specBanners.find((b) => b.id === id);
                        if (target?.orderId) dismissedOrderIdsRef.current.add(target.orderId);
                        const remaining = specBanners.filter((b) => b.id !== id);
                        if (target?.kind === 'URGENT' && !remaining.some((b) => b.kind === 'URGENT')) {
                          dismissUrgentBannersNow(true);
                        } else {
                          setSpecBanners(remaining);
                        }
                      }}
                    />
                  </>
                );
              })()}

              {/* 검정색 원 터치 위치 표시 (실제 터치가 들어가는 좌표 위에 작게 표시) */}
              {tapCirclePos && (
                <div
                  style={{
                    left: `${tapCirclePos.xPct}%`,
                    top: `${tapCirclePos.yPct}%`,
                  }}
                  className="absolute z-30 -translate-x-1/2 -translate-y-1/2 w-6 h-6 rounded-full bg-black/85 border-2 border-white/90 shadow-md pointer-events-none"
                  aria-label="실제 터치 위치 표시"
                />
              )}

              {!isRecognitionActive && (
                <div className="absolute inset-x-0 bottom-0 bg-slate-900/85 text-white text-xs text-center py-1.5">
                  {runState === 'paused' ? 'OCR 일시정지 중' : '대기 중 — 자동 터치 켜기 또는 화면공유 OCR 시작'}
                </div>
              )}
              {isStandaloneA11yActive && isTargetAppAllowedNow && (
                <div className="absolute inset-x-0 bottom-0 bg-teal-900/90 text-white text-xs text-center py-1.5">
                  화면 공유 없이 접근성 단독 자동 인식·터치 작동 중
                </div>
              )}

              {/* 화면 꺼짐(AOD / 잠금화면) 오더 알림 감지·깨우기·수락 시뮬레이션 레이어 */}
              {screenOffPhase !== null && (
                <div
                  className={`absolute inset-0 z-50 flex flex-col ${
                    screenOffPhase === 'pill' ? 'bg-black justify-between' : 'bg-[#050811] justify-center'
                  } p-3.5 transition-colors duration-300`}
                  role="dialog"
                  aria-label="화면 꺼짐 오더 알림 시뮬레이션"
                >
                  {/* 삼성 One UI 화면 꺼짐 상단 알림 캡슐 (첨부 스크린샷 1:1 재현) */}
                  <div className={screenOffPhase === 'pill' ? 'mt-8 flex justify-center' : 'mb-3 flex justify-center'}>
                    <div className="flex items-center gap-2 rounded-full bg-[#24262b]/95 border border-white/10 px-3 py-1.5 shadow-xl max-w-full">
                      <span className="w-5 h-5 rounded-full bg-white flex items-center justify-center shrink-0">
                        <span className="w-3 h-3 rounded-full bg-[#2563EB] flex items-center justify-center text-[7px] font-black text-white">
                          T
                        </span>
                      </span>
                      <span className="text-[11.5px] font-bold text-white truncate">
                        카카오 T 픽커 - 8,700원 오더 수락
                      </span>
                    </div>
                  </div>

                  {screenOffPhase === 'pill' ? (
                    <div className="mb-8 flex flex-col items-center gap-2.5">
                      <div className="text-[10.5px] text-slate-400 text-center leading-relaxed">
                        {screenOffListenerEnabled
                          ? screenOffWakeEnabled
                            ? screenOffSimLockMode === 'unlocked' && screenOffUnlockedDirectAccept
                              ? '잠금해제 상태 감지 · 화면을 깨우고 바로 오더 화면 열어 자동수락 진행 중…'
                              : '알림 접근 감지 중… 곧 화면을 깨우고 잠금화면 HUD를 표시합니다'
                            : '알림 감지됨 (자동 화면 깨우기 OFF — AOD 유지)'
                          : '알림 접근 감지가 꺼져 있습니다'}
                      </div>
                      <div className="flex items-center gap-2">
                        <button
                          type="button"
                          onClick={() => {
                            if (screenOffSimLockMode === 'unlocked' && screenOffUnlockedDirectAccept && autoTouchEnabled) {
                              if (screenOffWakeTimerRef.current) window.clearTimeout(screenOffWakeTimerRef.current);
                              setScreenOffPhase(null);
                              setSimulatedActiveApp('카카오 T 픽커');
                              setFloatingCardAssigned(false);
                              exhaustedCardKeyRef.current = '';
                              setScenarioId(SIMULATOR_SCENARIOS[0].id);
                              if (runState !== 'running') setRunState('running');
                              appendLog('[잠금해제 즉시 자동수락] 지금 화면 깨우기 -> 오더 화면 즉시 열기 & 자동터치 실행', 'click');
                              return;
                            }
                            setScreenOffPhase('woken');
                            if (urgentSoundEnabled) {
                              playAlertSound({
                                soundIndex: urgentOptions.soundIndex,
                                repeat: urgentOptions.soundRepeat,
                                onCycleStart: (ts) => setAudioCycleStartPerfMs(ts),
                              });
                            }
                          }}
                          className="px-3 py-1.5 rounded-lg bg-cyan-500/20 border border-cyan-400/50 text-cyan-200 text-[11px] font-bold hover:bg-cyan-500/30"
                        >
                          지금 화면 깨우기
                        </button>
                        <button
                          type="button"
                          onClick={() => {
                            if (screenOffWakeTimerRef.current) window.clearTimeout(screenOffWakeTimerRef.current);
                            setScreenOffPhase(null);
                          }}
                          className="px-3 py-1.5 rounded-lg bg-white/10 border border-white/15 text-slate-300 text-[11px] font-medium hover:bg-white/15"
                        >
                          닫기
                        </button>
                      </div>
                    </div>
                  ) : (
                    <div
                      className="rounded-2xl bg-[#0A101E] border-2 border-[#FF3B4E] p-3.5 shadow-[0_0_32px_rgba(255,59,78,0.35)] space-y-3"
                      style={buildAlertCenterCssVars(urgentOptions)}
                    >
                      {/* 라이브 8모듈 광학 LED 바 */}
                      <div className="rounded-xl overflow-hidden border border-white/10 bg-[#04070C] p-1">
                        <OpticalLedLightBar
                          pattern={urgentOptions.ledPattern}
                          colorId={urgentOptions.ledColor}
                          customColor={urgentOptions.ledCustomColor}
                          emission={urgentOptions.ledEmission}
                          lensEnabled={urgentOptions.ledLensEnabled}
                          lensStyle={urgentOptions.ledLensStyle}
                          hazardStripe={urgentOptions.ledHazardStripe}
                          triangleMode={urgentOptions.ledTriangleMode}
                          lensStrobe={urgentOptions.ledLensStrobe}
                          lensColor={urgentOptions.ledLensColor}
                          dotMatrix={urgentOptions.ledDotMatrix}
                          cellFillMode={urgentOptions.ledCellFillMode}
                          moduleMask={urgentOptions.ledModuleMask}
                          moduleColors={urgentOptions.ledModuleColors}
                          moduleColorFlow={urgentOptions.ledModuleColorFlow}
                          frameMode={urgentOptions.ledFrameMode}
                          framePattern={urgentOptions.ledFramePattern}
                          frameColor={urgentOptions.ledFrameColor}
                          dotColor={urgentOptions.ledDotColor}
                          dotCustomColor={urgentOptions.ledDotCustomColor}
                          dotIntensityPercent={urgentOptions.ledDotIntensityPercent}
                          crossFlarePercent={urgentOptions.ledCrossFlarePercent}
                          audioSync={urgentOptions.ledAudioSync}
                          soundIndex={urgentOptions.soundIndex}
                          audioCycleStartPerfMs={audioCycleStartPerfMs}
                          strobeSpeed={urgentOptions.ledStrobeSpeed}
                          isNarrow={foldMode === 'cover' && orientation === 'portrait'}
                        />
                      </div>

                      <div className="flex items-center justify-between gap-1">
                        <div className="flex items-center gap-1.5">
                          <span className="px-2 py-0.5 rounded bg-[#2B1117] border border-[#FF3B4E] text-[#FF9AA3] text-[10px] font-black">
                            긴급 오더 · AOD
                          </span>
                          <span className="text-[10px] font-bold text-slate-400">신뢰도 96%</span>
                        </div>
                        <span className="text-[10px] font-bold text-amber-300">
                          {screenOffCountdown}초
                        </span>
                      </div>

                      <div className="text-center py-1">
                        <div className="text-3xl font-black tracking-tight text-white">8,700원</div>
                        <div className="text-[10.5px] text-slate-400 mt-0.5">
                          화면 꺼짐(AOD) 알림 감지 · 화면 즉시 점등됨
                        </div>
                      </div>

                      {screenOffAutoAccepted && (
                        <div className="rounded-lg bg-[#0D2B24] border border-[#34F5C5]/50 px-2.5 py-1.5 text-center text-[10.5px] font-bold text-[#34F5C5]">
                          알림 [수락] 버튼 자동 실행 완료 · 앱에서 배정 결과를 확인하세요
                        </div>
                      )}

                      <div className="space-y-1.5">
                        <button
                          type="button"
                          onClick={() => {
                            stopAlertSound();
                            appendLog('[잠금화면 수락] 알림 자체 [수락] 버튼 즉시 실행 성공 (8,700원 · 잠금해제 불필요)', 'click');
                            setScreenOffPhase(null);
                          }}
                          className="w-full py-2.5 rounded-xl bg-[#FF3B4E] hover:bg-[#e12d3f] text-white text-xs font-black transition-colors"
                        >
                          알림 [수락] 버튼 즉시 실행
                        </button>
                        <button
                          type="button"
                          onClick={() => {
                            stopAlertSound();
                            setSimulatedActiveApp('카카오 T 픽커');
                            setFloatingCardAssigned(false);
                            exhaustedCardKeyRef.current = '';
                            setScenarioId(SIMULATOR_SCENARIOS[0].id);
                            if (runState !== 'running') setRunState('running');
                            appendLog(
                              '[확인 후 수락으로 이동] 잠금해제 → 카카오 T 픽커 화면 열기 + 60초 접근성 자동터치 최우선 실행',
                              'click'
                            );
                            setScreenOffPhase(null);
                          }}
                          className="w-full py-2 rounded-xl bg-[#22D3EE] hover:bg-[#06b6d4] text-[#050811] text-[11.5px] font-black transition-colors"
                        >
                          확인 후 수락으로 이동 (앱 열기·자동터치)
                        </button>
                        <button
                          type="button"
                          onClick={() => {
                            stopAlertSound();
                            setScreenOffPhase(null);
                          }}
                          className="w-full py-1.5 rounded-xl border border-slate-700 text-slate-300 text-[11px] font-semibold hover:bg-white/5 transition-colors"
                        >
                          닫기 / 무시
                        </button>
                      </div>

                      <p className="text-[9.5px] text-slate-500 text-center leading-snug">
                        ① 알림 [수락] 즉시 실행: 푸시에 [수락] 버튼이 있을 때 잠금해제 없이 즉시 수락 ·{' '}
                        ② 확인 후 수락 이동: 잠금해제 후 앱을 열어 60초 자동터치 실행
                      </p>
                    </div>
                  )}
                </div>
              )}
              </div>
            </div>
          </div>
        </section>

        {/* 우측: 퀵콜 매니저 앱 메인 화면 */}
        <section className="lg:col-span-5 bg-white border border-slate-200 rounded-xl p-5 space-y-5">
          <div className="flex items-center justify-between pb-3 border-b border-slate-100">
            <div>
              <h2 className="text-base font-bold text-slate-900">퀵콜 매니저 앱 메인 화면</h2>
              <p className="text-xs text-slate-500 mt-0.5">퀵 배지 유형(일반·예약·급송·반나절·제휴·비즈) + 크기 + 단가</p>
            </div>
            <div className="flex items-center gap-2">
              <button
                type="button"
                onClick={() => setTtsEnabled((v) => !v)}
                className={`flex items-center gap-1.5 px-2.5 py-1.5 rounded-lg border text-xs font-semibold min-h-[36px] transition-colors ${
                  ttsEnabled
                    ? 'border-indigo-300 bg-indigo-50 text-indigo-700'
                    : 'border-slate-200 bg-white text-slate-400'
                }`}
                aria-label="TTS 음성 안내 켜기/끄기"
              >
                {ttsEnabled ? 'TTS 음성 켜짐' : 'TTS 꺼짐'}
              </button>
            </div>
          </div>

          {/* 컨트롤러 페이지 전환 바 (한 화면 스크롤 대신 페이지·배너별 전환) */}
          <div
            className="grid grid-cols-3 sm:grid-cols-5 gap-1.5 rounded-xl bg-slate-100 border border-slate-200 p-1.5"
            role="tablist"
            aria-label="컨트롤러 페이지 전환"
          >
            {(
              [
                { id: 'filter', label: '감지·필터' },
                { id: 'alarms', label: '알람·터치' },
                { id: 'banner', label: '배너·광학바' },
                { id: 'dl', label: '딥러닝·검증' },
                { id: 'logs', label: `로그 (${logs.length})` },
              ] as const
            ).map((tab) => {
              const active = controllerPage === tab.id;
              return (
                <button
                  key={tab.id}
                  type="button"
                  role="tab"
                  aria-selected={active}
                  onClick={() => setControllerPage(tab.id)}
                  className={`min-h-[38px] px-2 rounded-lg text-xs font-bold transition-colors whitespace-nowrap ${
                    active
                      ? 'bg-slate-900 text-white shadow-sm'
                      : 'bg-white/70 text-slate-600 hover:bg-white hover:text-slate-900 border border-transparent hover:border-slate-200'
                  }`}
                >
                  {tab.label}
                </button>
              );
            })}
          </div>

          {/* 페이지 1: 감지·필터 (OCR 제어, 퀵 유형/크기, 단가 기준, 기피 단어, 인식 상태) */}
          <div className={controllerPage === 'filter' ? 'space-y-5' : 'hidden'}>
          {/* 1. OCR 제어 (좁은 모바일 화면에서도 글자 잘림 없는 1 + 2 / 데스크톱 3열) */}
          <div className="space-y-2">
            <span className="text-xs font-semibold text-slate-700">화면 공유 OCR 제어 (선택 · 끄고도 자동 터치 작동)</span>
            <div className="grid grid-cols-2 sm:grid-cols-3 gap-2">
              <button
                type="button"
                onClick={handleStartOcr}
                disabled={runState === 'running'}
                className="col-span-2 sm:col-span-1 flex items-center justify-center gap-1.5 min-h-[46px] px-3 rounded-lg text-sm font-semibold bg-blue-700 text-white hover:bg-blue-800 disabled:bg-slate-200 disabled:text-slate-500 transition-colors whitespace-nowrap"
              >
                <Play className="w-4 h-4 shrink-0" />
                {runState === 'paused' ? '재개' : '화면공유 OCR'}
              </button>
              <button
                type="button"
                onClick={handlePauseOcr}
                disabled={runState !== 'running'}
                className="flex items-center justify-center gap-1.5 min-h-[44px] px-3 rounded-lg text-sm font-semibold border border-slate-300 text-slate-800 hover:bg-slate-50 disabled:opacity-40 transition-colors whitespace-nowrap"
              >
                <Pause className="w-4 h-4 shrink-0" />
                일시정지
              </button>
              <button
                type="button"
                onClick={handleStopOcr}
                disabled={runState === 'idle'}
                className="flex items-center justify-center gap-1.5 min-h-[44px] px-3 rounded-lg text-sm font-semibold border border-slate-300 text-slate-800 hover:bg-slate-50 disabled:opacity-40 transition-colors whitespace-nowrap"
              >
                <Square className="w-4 h-4 shrink-0" />
                OCR 정지
              </button>
            </div>
            <div className="rounded-lg border border-blue-200 bg-blue-50/70 p-2.5 text-[11px] text-slate-700 leading-relaxed space-y-1">
              <div className="font-bold text-blue-900">화면 공유(OCR) 기능 안내</div>
              <p>
                접근성만으로 글자가 읽히지 않는 <strong>이미지형·커스텀 오더카드</strong>나 <strong>지도 위 플로팅 창</strong>까지 화면 픽셀을 기기 내 OCR로 직접 판독(0.28~0.5초 간격)하며, 폴드5 접힘↔펼침 전환 시에도 해상도를 자동 재조정해 긴급·확인 알람과 청록색 &apos;수락&apos; 좌표를 정밀 탐색합니다.
              </p>
            </div>
          </div>

          {/* 2. 퀵 유형 및 물품 크기 필터 */}
          <div className="space-y-3 pt-3 border-t border-slate-100">
            <div className="space-y-1.5">
              <div className="flex items-center justify-between text-xs">
                <span className="font-semibold text-slate-700">퀵 유형 선택 ([퀵] 배지 + 옆 배지 기준)</span>
                <span className="text-slate-500">
                  {isStandaloneA11yActive
                    ? '접근성 단독 인식 중'
                    : runState === 'running'
                      ? '실시간 감시 중'
                      : runState === 'paused'
                        ? '일시정지'
                        : '대기'}
                </span>
              </div>
              <div className="grid grid-cols-3 sm:grid-cols-6 gap-1.5">
                {QUICK_TYPE_OPTIONS.map((opt) => {
                  const enabled = enabledQuickTypes.includes(opt.id);
                  const hit = isRecognitionActive && !scenario.hasBlockingPopup && quickTypeInfo.types.includes(opt.id);
                  return (
                    <button
                      key={opt.id}
                      type="button"
                      onClick={() => toggleQuickType(opt.id)}
                      className={`py-2 px-1 text-center text-xs font-bold rounded-md border transition-colors ${
                        hit && enabled
                          ? 'bg-teal-700 border-teal-700 text-white'
                          : enabled
                            ? 'bg-blue-50 border-blue-200 text-blue-900'
                            : 'bg-slate-50 border-slate-200 text-slate-400 line-through'
                      }`}
                    >
                      {opt.label}
                    </button>
                  );
                })}
              </div>
            </div>

            <div className="space-y-1.5">
              <span className="text-xs font-semibold text-slate-700">물품 크기 검색어 (초소형·소형·중형)</span>
              <div className="grid grid-cols-3 gap-1.5">
                {CARGO_KEYWORD_OPTIONS.map((cargo) => {
                  const enabled = enabledCargoKeywords.includes(cargo);
                  const hit = isRecognitionActive && matchedCargo.includes(cargo);
                  return (
                    <button
                      key={cargo}
                      type="button"
                      onClick={() => toggleCargoKeyword(cargo)}
                      className={`py-2 text-center text-xs font-bold rounded-md border transition-colors ${
                        hit && enabled
                          ? 'bg-blue-700 border-blue-700 text-white'
                          : enabled
                            ? 'bg-blue-50 border-blue-200 text-blue-900'
                            : 'bg-slate-50 border-slate-200 text-slate-400 line-through'
                      }`}
                    >
                      {cargo}
                    </button>
                  );
                })}
              </div>
            </div>
          </div>

          {/* 3. 단가 알림 기준 (기본 6,000원 이상) */}
          <div className="space-y-2 pt-3 border-t border-slate-100">
            <div className="flex items-center justify-between">
              <span className="text-xs font-semibold text-slate-700">단가 알림 조건 (최종 수익 우선 · 기본 6,000원)</span>
              <button
                type="button"
                onClick={() => setPriceFilterEnabled((v) => !v)}
                className={`px-2.5 py-1 rounded-md text-xs font-semibold border transition-colors ${
                  priceFilterEnabled
                    ? 'bg-blue-50 border-blue-200 text-blue-800'
                    : 'bg-slate-100 border-slate-200 text-slate-600'
                }`}
              >
                {priceFilterEnabled ? '금액 조건 켜짐' : '금액 조건 꺼짐'}
              </button>
            </div>

            <div className="flex items-center gap-2">
              <input
                type="number"
                min={0}
                step={500}
                value={minPriceInput}
                onChange={(e) => setMinPriceInput(e.target.value)}
                disabled={!priceFilterEnabled}
                aria-label="최소 단가(원)"
                className="flex-1 h-10 px-3 rounded-lg border border-slate-200 text-sm font-mono tabular-nums text-slate-900 disabled:bg-slate-50 disabled:text-slate-400"
              />
              <button
                type="button"
                onClick={handleApplyMinPrice}
                disabled={!priceFilterEnabled}
                className="h-10 px-3.5 rounded-lg border border-slate-300 text-xs font-semibold text-slate-800 hover:bg-slate-50 disabled:opacity-40 whitespace-nowrap"
              >
                적용
              </button>
            </div>
            <div className="flex items-center gap-1.5">
              {[6000, 8000, 10000, 15000].map((preset) => (
                <button
                  key={preset}
                  type="button"
                  disabled={!priceFilterEnabled}
                  onClick={() => {
                    setMinPriceWon(preset);
                    setMinPriceInput(String(preset));
                  }}
                  className={`px-2.5 py-1 rounded text-[11px] font-mono tabular-nums border transition-colors disabled:opacity-40 ${
                    minPriceWon === preset
                      ? 'bg-slate-900 text-white border-slate-900'
                      : 'bg-white text-slate-600 border-slate-200 hover:bg-slate-50'
                  }`}
                >
                  {formatWon(preset)}
                </button>
              ))}
            </div>
          </div>

          {/* 3-1. 2단계 가중치 기피 단어·지역 필터 (블랙리스트) */}
          <div className="space-y-2.5 pt-3 border-t border-slate-100">
            <div className="flex items-center justify-between">
              <div>
                <span className="text-xs font-semibold text-slate-700">2단계 기피 단어 필터 (블랙리스트)</span>
                <p className="text-[11px] text-slate-500">생수·케이크 등 기피 단어 2단계 스마트 차단</p>
              </div>
              <button
                type="button"
                onClick={() => setBlacklistEnabled((v) => !v)}
                className={`px-2.5 py-1 rounded-md text-xs font-semibold border transition-colors ${
                  blacklistEnabled
                    ? 'bg-red-50 border-red-200 text-red-800'
                    : 'bg-slate-100 border-slate-200 text-slate-600'
                }`}
              >
                {blacklistEnabled ? '필터 켜짐' : '필터 꺼짐'}
              </button>
            </div>

            <div className="flex items-center gap-2">
              <input
                type="text"
                value={excludedKeywordsInput}
                onChange={(e) => setExcludedKeywordsInput(e.target.value)}
                disabled={!blacklistEnabled}
                placeholder="예: 생수, 케이크, 꽃, 원룸"
                className="flex-1 h-9 px-3 rounded-lg border border-slate-200 text-xs text-slate-900 disabled:bg-slate-50 disabled:text-slate-400"
              />
              <button
                type="button"
                onClick={() => {
                  const parsed = excludedKeywordsInput
                    .split(/[, \n]+/)
                    .map((s) => s.trim())
                    .filter((s) => s.length > 0);
                  const price = Number.parseInt(blacklistExceptionInput, 10) || 25000;
                  setExcludedKeywords(parsed);
                  setBlacklistExceptionPriceWon(price);
                  appendLog(`기피 단어 필터 적용: [${parsed.join(', ')}] (예외 기준: ${formatWon(price)})`, 'info');
                }}
                disabled={!blacklistEnabled}
                className="h-9 px-3 rounded-lg border border-slate-300 text-xs font-semibold text-slate-800 hover:bg-slate-50 disabled:opacity-40 whitespace-nowrap"
              >
                적용
              </button>
            </div>

            {/* 빠른 프리셋 칩 */}
            <div className="flex flex-wrap gap-1 items-center">
              {['생수', '케이크', '꽃', '원룸', '마트'].map((word) => (
                <button
                  key={word}
                  type="button"
                  disabled={!blacklistEnabled}
                  onClick={() => {
                    const current = new Set(
                      excludedKeywordsInput
                        .split(/[, \n]+/)
                        .map((s) => s.trim())
                        .filter((s) => s.length > 0)
                    );
                    current.add(word);
                    const updated = Array.from(current);
                    setExcludedKeywordsInput(updated.join(', '));
                    setExcludedKeywords(updated);
                    appendLog(`기피 단어 추가: +${word}`, 'info');
                  }}
                  className="px-2 py-0.5 rounded text-[11px] font-medium bg-slate-50 text-slate-700 border border-slate-200 hover:bg-slate-100 disabled:opacity-40"
                >
                  +{word}
                </button>
              ))}
            </div>

            <div className="flex items-center gap-2 pt-1">
              <span className="text-[11px] text-slate-600 whitespace-nowrap">고단가 예외 기준:</span>
              <input
                type="number"
                step={1000}
                value={blacklistExceptionInput}
                onChange={(e) => setBlacklistExceptionInput(e.target.value)}
                disabled={!blacklistEnabled}
                aria-label="고단가 예외 기준(원)"
                className="w-24 h-8 px-2 rounded border border-slate-200 text-xs font-mono tabular-nums text-slate-900"
              />
              <span className="text-[11px] text-slate-500 font-mono">이상 확인알람</span>
            </div>

            <div className="p-2 rounded bg-amber-50/70 border border-amber-200 text-[11px] text-amber-900 leading-relaxed">
              <strong>2단계 작동 방식:</strong> 일반 단가({formatWon(blacklistExceptionPriceWon)} 미만)는 긴급/확인 경보 및 자동터치 완전 차단. 단, {formatWon(blacklistExceptionPriceWon)} 이상 고단가는 자동터치는 차단하되 기사가 확인할 수 있도록 <strong>[확인 알람(파란 배너)]</strong>으로 안내합니다.
            </div>
          </div>

          {/* 4. 인식 상태 요약 */}
          <div className="space-y-3 pt-3 border-t border-slate-100 text-sm">
            <div className="flex items-center justify-between gap-2">
              <span className="text-slate-600">인식된 퀵 유형</span>
              <span className="font-bold text-teal-800">
                {!isRecognitionActive
                  ? '대기 중'
                  : scenario.hasBlockingPopup
                    ? `${quickTypeInfo.displayLabel} (팝업 차단)`
                    : quickTypeInfo.displayLabel}
              </span>
            </div>

            <div className="flex items-center justify-between gap-2">
              <span className="text-slate-600">크기 · 조건 상태</span>
              <span className="font-semibold text-slate-900">
                {!isRecognitionActive
                  ? runState === 'paused'
                    ? '일시정지됨'
                    : '정지됨'
                  : scenario.hasBlockingPopup
                    ? '안내 팝업 가림 (차단)'
                    : conditionMatched
                      ? `일치 (${summaryLabel})`
                      : '선택 조건 미일치'}
              </span>
            </div>

            <div className="flex items-center justify-between gap-2">
              <span className="text-slate-600">인식된 단가</span>
              <span
                className={`font-mono tabular-nums text-xs font-bold ${
                  priceEval.primaryPrice === null
                    ? 'text-slate-500'
                    : priceEval.meetsCondition
                      ? 'text-emerald-700'
                      : 'text-red-700'
                }`}
              >
                {priceEval.primaryPrice !== null
                  ? `${priceEval.primarySourceLabel} ${formatWon(priceEval.primaryPrice)} (${
                      !priceFilterEnabled
                        ? '제한 꺼짐'
                        : priceEval.meetsCondition
                          ? `${formatWon(minPriceWon)} 이상 충족`
                          : `${formatWon(minPriceWon)} 미만 제외`
                    })`
                  : '미인식'}
              </span>
            </div>

            <div className="flex items-center justify-between gap-2">
              <span className="text-slate-600">최근 알림 감지</span>
              <span className="font-mono tabular-nums text-xs font-semibold text-slate-900">
                {lastDetectedSummary !== '없음' && lastDetectedTime
                  ? `${lastDetectedSummary} · ${lastDetectedTime}`
                  : '없음'}
              </span>
            </div>

            <div className="flex items-start justify-between gap-2">
              <span className="text-slate-600 shrink-0">수락 버튼 인식</span>
              <div className="text-right">
                {!isRecognitionActive ? (
                  <span className="text-xs text-slate-500">자동 터치 또는 화면공유 OCR 시 판별</span>
                ) : scenario.hasBlockingPopup ? (
                  <span className="inline-flex items-center gap-1 text-xs font-semibold text-red-700">
                    <ShieldAlert className="w-3.5 h-3.5 shrink-0" />
                    차단됨 (안내 팝업)
                  </span>
                ) : acceptBoxPx ? (
                  <div className="space-y-0.5">
                    <span className="inline-flex items-center gap-1 text-xs font-semibold text-emerald-700">
                      <CheckCircle2 className="w-3.5 h-3.5 shrink-0" />
                      확인됨 ({scenario.hasSkipButton ? '넘기기' : '상세보기'} 제외)
                    </span>
                    <div className="text-[11px] font-mono tabular-nums text-slate-500">
                      좌표({acceptBoxPx.x},{acceptBoxPx.y}) · 크기({acceptBoxPx.w}×{acceptBoxPx.h}px)
                    </div>
                  </div>
                ) : (
                  <span className="text-xs font-medium text-amber-700">
                    미확인 {effectiveHasDetailsButton ? "('상세보기' 제외됨)" : '(수락 버튼 없음)'}
                  </span>
                )}
              </div>
            </div>

            <div className="flex items-center justify-between gap-2 pt-1">
              <span className="text-slate-600">접근성 클릭 보조 상태</span>
              <button
                type="button"
                onClick={() => setAccessibilityConnected((v) => !v)}
                className="text-xs font-semibold text-blue-700 hover:underline"
              >
                {accessibilityConnected ? '연결됨 (테스트 해제)' : '미연결 (테스트 연결)'}
              </button>
            </div>
          </div>
          </div>

          {/* 페이지 2: 알람·자동터치 (알람 1·2·3 배너별 전환 + 자동 수락 터치) */}
          <div className={controllerPage === 'alarms' ? 'space-y-4' : 'hidden'}>
          {/* 화면 꺼짐(AOD / 잠금화면) 오더 알림 감지 · 깨우기 */}
          <div className="rounded-xl border border-slate-800 bg-[#0A101E] text-slate-100 p-3.5 space-y-2.5">
            <div className="flex items-center justify-between gap-2">
              <div className="flex items-center gap-1.5 text-xs font-black text-white">
                <BellRing className="w-3.5 h-3.5 text-cyan-400" />
                화면 꺼짐(AOD) 오더 감지 · 깨우기
              </div>
              <span className="px-2 py-0.5 rounded bg-emerald-500/15 border border-emerald-400/40 text-emerald-300 text-[10px] font-bold">
                실기기 v{APP_VERSION} 연동
              </span>
            </div>
            <p className="text-[11px] text-slate-400 leading-snug">
              화면이 꺼져 있을 때 검은 화면 상단에 뜨는 &ldquo;카카오 T 픽커 - 8,700원 오더 수락&rdquo; 푸시 알림을 감지해 화면을 깨우고 수락을 돕습니다.
            </p>
            <div className="grid grid-cols-1 sm:grid-cols-2 gap-1.5 text-[11px]">
              <label className="flex items-center gap-2 rounded-lg border border-slate-800 bg-[#0E1629] px-2.5 py-2 cursor-pointer">
                <input
                  type="checkbox"
                  checked={screenOffListenerEnabled}
                  onChange={(e) => setScreenOffListenerEnabled(e.target.checked)}
                  className="accent-cyan-400"
                />
                <span>화면 꺼짐 푸시 감지</span>
              </label>
              <label className="flex items-center gap-2 rounded-lg border border-slate-800 bg-[#0E1629] px-2.5 py-2 cursor-pointer">
                <input
                  type="checkbox"
                  checked={screenOffWakeEnabled}
                  onChange={(e) => setScreenOffWakeEnabled(e.target.checked)}
                  className="accent-cyan-400"
                />
                <span>자동 화면 깨우기(HUD)</span>
              </label>
              <label className="flex items-center gap-2 rounded-lg border border-slate-800 bg-[#0E1629] px-2.5 py-2 cursor-pointer">
                <input
                  type="checkbox"
                  checked={screenOffAutoAcceptAction}
                  onChange={(e) => setScreenOffAutoAcceptAction(e.target.checked)}
                  className="accent-rose-400"
                />
                <span>알림 [수락] 즉시 자동실행</span>
              </label>
              <label className="flex items-center gap-2 rounded-lg border border-slate-800 bg-[#0E1629] px-2.5 py-2 cursor-pointer">
                <input
                  type="checkbox"
                  checked={screenOffAutoOpenOnWake}
                  onChange={(e) => setScreenOffAutoOpenOnWake(e.target.checked)}
                  className="accent-cyan-400"
                />
                <span>깨움 시 자동 열기(60초 터치)</span>
              </label>
              <label className="sm:col-span-2 flex items-center gap-2 rounded-lg border border-cyan-700/70 bg-[#0B1C2E] px-2.5 py-2 cursor-pointer">
                <input
                  type="checkbox"
                  checked={screenOffUnlockedDirectAccept}
                  onChange={(e) => {
                    const checked = e.target.checked;
                    setScreenOffUnlockedDirectAccept(checked);
                    appendLog(
                      checked
                        ? '잠금해제(잠금없음·Extend Unlock) 화면꺼짐 시 즉시 깨워 자동수락 켜짐'
                        : '잠금해제 화면꺼짐 즉시 자동수락 꺼짐',
                      'info'
                    );
                  }}
                  className="accent-cyan-400"
                />
                <span className="text-cyan-200 font-semibold">
                  잠금해제(잠금없음·Extend Unlock) 시 깨우자마자 바로 자동수락
                </span>
              </label>
              <label className="sm:col-span-2 flex items-center gap-2 rounded-lg border border-teal-800/70 bg-[#0E1A2A] px-2.5 py-2 cursor-pointer">
                <input
                  type="checkbox"
                  checked={screenOffSmallPriceEnabled}
                  onChange={(e) => {
                    const checked = e.target.checked;
                    setScreenOffSmallPriceEnabled(checked);
                    appendLog(
                      checked
                        ? '화면 꺼짐 시 소액 알림 퀵 허용됨'
                        : '화면 꺼짐 시 소액 알림 퀵 차단됨 (긴급알림만 깨움)',
                      'info'
                    );
                  }}
                  className="accent-teal-400"
                />
                <span className="text-teal-200 font-semibold">
                  화면 꺼짐 시 소액 알림 퀵 ON/OFF (긴급알림 제외 · {formatWon(smallPriceThresholdWon)} 미만)
                </span>
              </label>
            </div>
            <div className="grid grid-cols-2 gap-1.5 text-[11px]">
              <button
                type="button"
                onClick={() => setScreenOffSimLockMode('unlocked')}
                className={`py-1.5 px-2 rounded-lg border font-bold transition-colors ${
                  screenOffSimLockMode === 'unlocked'
                    ? 'bg-emerald-500/20 border-emerald-400 text-emerald-200'
                    : 'bg-[#0E1629] border-slate-800 text-slate-400 hover:text-white'
                }`}
              >
                잠금없음·해제됨 (바로 자동수락)
              </button>
              <button
                type="button"
                onClick={() => setScreenOffSimLockMode('secure')}
                className={`py-1.5 px-2 rounded-lg border font-bold transition-colors ${
                  screenOffSimLockMode === 'secure'
                    ? 'bg-amber-500/20 border-amber-400 text-amber-200'
                    : 'bg-[#0E1629] border-slate-800 text-slate-400 hover:text-white'
                }`}
              >
                PIN·패턴 보안잠금 (HUD 표시)
              </button>
            </div>
            <div className="flex items-center gap-2">
              <button
                type="button"
                onClick={runScreenOffSimulation}
                className="flex-1 flex items-center justify-center gap-1.5 py-2 rounded-lg bg-cyan-500 hover:bg-cyan-400 text-[#050811] text-xs font-black transition-colors"
              >
                <Moon className="w-3.5 h-3.5" />
                {screenOffSimLockMode === 'unlocked'
                  ? '화면 꺼짐→깨움·즉시 자동수락 시뮬'
                  : '화면 꺼짐→잠금화면 HUD 시뮬'}
              </button>
            </div>
            <div className="flex items-start gap-1.5 text-[10px] text-slate-400">
              <Lock className="w-3 h-3 shrink-0 mt-0.5 text-amber-400" />
              <span>
                잠금 없음/스와이프/Extend Unlock 상태에서는 알림 수신 즉시 화면을 깨우고 오더 화면을 열어 바로 자동수락합니다. 패턴·PIN 보안 잠금 상태에서는 알림 자체 [수락] 버튼만 잠금해제 없이 즉시 실행됩니다.
              </span>
            </div>
          </div>

          {/* 4-1. 감지 방식 및 알람별 독립 제어 (긴급알람 · 확인알람 · 소액 퀵 알람 완전 분리) */}
          <div className="rounded-lg border border-slate-200 bg-slate-50/70 p-3 space-y-3">
            <div className="grid grid-cols-2 gap-2">
              <button
                type="button"
                onClick={() => {
                  const next = !alarmEnabled;
                  setAlarmEnabled(next);
                  if (!next && !isOcrModeActive) setBannerAlerts({ urgent: null, check: null, smallPrice: null });
                  appendLog(next ? '일반 감시(접근성·팝업) 알람 켜짐' : '일반 감시 알람 꺼짐', 'info');
                }}
                className={`px-2.5 py-2 rounded-lg text-xs font-bold border transition-colors ${
                  alarmEnabled
                    ? 'bg-slate-900 text-white border-slate-900'
                    : 'bg-white border-slate-300 text-slate-600'
                }`}
              >
                {alarmEnabled ? '일반(접근성) 감시 켜짐' : '일반(접근성) 감시 꺼짐'}
              </button>
              <button
                type="button"
                onClick={() => {
                  const next = !ocrAlarmEnabled;
                  setOcrAlarmEnabled(next);
                  if (!next && isOcrModeActive) setBannerAlerts({ urgent: null, check: null, smallPrice: null });
                  appendLog(next ? '화면공유 OCR 알람 켜짐' : '화면공유 OCR 알람 꺼짐', 'info');
                }}
                className={`px-2.5 py-2 rounded-lg text-xs font-bold border transition-colors ${
                  ocrAlarmEnabled
                    ? 'bg-slate-900 text-white border-slate-900'
                    : 'bg-white border-slate-300 text-slate-600'
                }`}
              >
                {ocrAlarmEnabled ? 'OCR 화면 감시 켜짐' : 'OCR 화면 감시 꺼짐'}
              </button>
            </div>

            {/* 배너별 알람 카드 전환 탭 */}
            <div className="grid grid-cols-4 gap-1 rounded-lg bg-white border border-slate-200 p-1" role="tablist" aria-label="알람 배너별 설정">
              {(
                [
                  { id: 'all', label: '전체' },
                  { id: 'urgent', label: '1.긴급' },
                  { id: 'check', label: '2.확인' },
                  { id: 'small', label: '3.소액' },
                ] as const
              ).map((tab) => {
                const active = alarmCardFilter === tab.id;
                const activeStyle =
                  tab.id === 'urgent'
                    ? 'bg-red-600 text-white'
                    : tab.id === 'check'
                      ? 'bg-blue-700 text-white'
                      : tab.id === 'small'
                        ? 'bg-teal-700 text-white'
                        : 'bg-slate-900 text-white';
                return (
                  <button
                    key={tab.id}
                    type="button"
                    role="tab"
                    aria-selected={active}
                    onClick={() => setAlarmCardFilter(tab.id)}
                    className={`min-h-[34px] px-1.5 rounded text-xs font-bold transition-colors whitespace-nowrap ${
                      active ? activeStyle : 'text-slate-600 hover:bg-slate-100'
                    }`}
                  >
                    {tab.label}
                  </button>
                );
              })}
            </div>

            {/* 1. 긴급알람 (독립 스위치 · 알림음 · 적용 앱) */}
            <div className={alarmCardFilter === 'all' || alarmCardFilter === 'urgent' ? 'rounded-lg border border-red-200 bg-red-50/70 p-2.5 space-y-2' : 'hidden'}>
              <div className="flex items-center justify-between gap-2">
                <div>
                  <div className="text-xs font-bold text-red-900">
                    1. 긴급알람 ({priceFilterEnabled ? `${formatWon(minPriceWon)}+` : '기준단가 끔'} · 3조건+)
                  </div>
                  <div className="text-[11px] text-slate-600">다중 오더 시 단가 높은 순서대로 건당 1회씩만 알림</div>
                </div>
                <button
                  type="button"
                  onClick={() => {
                    const next = !urgentAlarmEnabled;
                    setUrgentAlarmEnabled(next);
                    if (!next) setBannerAlerts((prev) => ({ ...prev, urgent: null }));
                    appendLog(next ? '긴급알람 켜짐' : '긴급알람 꺼짐', 'info');
                  }}
                  className={`px-2.5 py-1.5 rounded-lg text-xs font-bold whitespace-nowrap shrink-0 ${
                    urgentAlarmEnabled
                      ? 'bg-red-600 text-white hover:bg-red-700'
                      : 'bg-white border border-slate-300 text-slate-600'
                  }`}
                >
                  {urgentAlarmEnabled ? '긴급알람 켜짐' : '긴급알람 꺼짐'}
                </button>
              </div>
              <div className="flex flex-wrap items-center gap-1.5">
                <button
                  type="button"
                  onClick={() => setUrgentSoundEnabled((v) => !v)}
                  className={`inline-flex items-center gap-1 px-2 py-1 rounded text-[11px] font-semibold border ${
                    urgentSoundEnabled
                      ? 'bg-white border-red-300 text-red-800'
                      : 'bg-slate-100 border-slate-300 text-slate-500'
                  }`}
                >
                  {urgentSoundEnabled ? <Volume2 className="w-3 h-3" /> : <VolumeX className="w-3 h-3" />}
                  {urgentSoundEnabled ? '알림음 켜짐' : '무음'}
                </button>
                <select
                  aria-label="긴급알람 알림음 선택"
                  value={urgentSoundProfile}
                  onChange={(e) => {
                    const p = e.target.value as SoundProfileId;
                    setUrgentSoundProfile(p);
                    if (urgentSoundEnabled) playConfiguredTone(p);
                  }}
                  className="h-7 px-2 rounded border border-red-200 bg-white text-[11px] font-medium text-slate-800"
                >
                  {SOUND_PROFILE_OPTIONS.map((opt) => (
                    <option key={opt.id} value={opt.id}>
                      {opt.label}
                    </option>
                  ))}
                </select>
                <button
                  type="button"
                  onClick={() => setUrgentTargetAllApps((v) => !v)}
                  className="px-2 py-1 rounded border border-red-200 bg-white text-[11px] font-medium text-slate-700"
                >
                  앱: {urgentTargetAllApps ? '전체 앱' : urgentTargetApps.join(', ')}
                </button>
              </div>
              {!urgentTargetAllApps && (
                <div className="flex flex-wrap gap-1 pt-0.5">
                  {APP_FILTER_CHOICES.map((app) => {
                    const active = urgentTargetApps.includes(app);
                    return (
                      <button
                        key={app}
                        type="button"
                        onClick={() =>
                          setUrgentTargetApps((prev) => {
                            const next = prev.includes(app) ? prev.filter((a) => a !== app) : [...prev, app];
                            return next.length === 0 ? [app] : next;
                          })
                        }
                        className={`px-1.5 py-0.5 rounded text-[10px] font-semibold border ${
                          active ? 'bg-red-700 text-white border-red-700' : 'bg-white text-slate-600 border-slate-300'
                        }`}
                      >
                        {app}
                      </button>
                    );
                  })}
                </div>
              )}
              <div className="pt-1 border-t border-red-200/80 flex flex-wrap items-center justify-between gap-1.5">
                <span className="text-[10.5px] font-bold text-red-900">
                  긴급 쿨타임 (울린 후 재알림 억제):{' '}
                  {urgentOptions.cooldownSeconds === 0 ? '끔' : formatUrgentDurationLabel(urgentOptions.cooldownSeconds)}
                  {categoryCooldownRemain.URGENT > 0 && ` (남음 ${categoryCooldownRemain.URGENT}초)`}
                </span>
                <select
                  aria-label="긴급알람 쿨타임 선택"
                  value={urgentOptions.cooldownSeconds}
                  onChange={(e) => {
                    const sec = Number(e.target.value) as (typeof ALERT_COOLDOWN_OPTIONS)[number];
                    setUrgentOptions((prev) => ({ ...prev, cooldownSeconds: sec }));
                    appendLog(`긴급알람 쿨타임 변경: ${sec === 0 ? '끔' : `${sec}초`}`, 'info');
                  }}
                  className="h-7 px-2 rounded border border-red-300 bg-white text-[11px] font-semibold text-slate-800"
                >
                  {ALERT_COOLDOWN_OPTIONS.map((sec) => (
                    <option key={`ucd-${sec}`} value={sec}>
                      {sec === 0 ? '쿨타임 끔 (0초)' : `${formatUrgentDurationLabel(sec)}`}
                    </option>
                  ))}
                </select>
              </div>
            </div>

            {/* 2. 확인알람 (독립 스위치 · 알림음 · 폭주 제한 · 쿨타임 · 적용 앱) */}
            <div className={alarmCardFilter === 'all' || alarmCardFilter === 'check' ? 'rounded-lg border border-blue-200 bg-blue-50/70 p-2.5 space-y-2' : 'hidden'}>
              <div className="flex items-center justify-between gap-2">
                <div>
                  <div className="text-xs font-bold text-blue-900">2. 확인알람 (검색어 · 수락하기 기준)</div>
                  <div className="text-[11px] text-slate-600">긴급/소액과 별개로 켜고 끄기 · 확인 폭주 차단 &amp; 독립 쿨타임 지원</div>
                </div>
                <button
                  type="button"
                  onClick={() => {
                    const next = !checkAlarmEnabled;
                    setCheckAlarmEnabled(next);
                    if (!next) setBannerAlerts((prev) => ({ ...prev, check: null }));
                    appendLog(next ? '확인알람 켜짐' : '확인알람 꺼짐', 'info');
                  }}
                  className={`px-2.5 py-1.5 rounded-lg text-xs font-bold whitespace-nowrap shrink-0 ${
                    checkAlarmEnabled
                      ? 'bg-blue-700 text-white hover:bg-blue-800'
                      : 'bg-white border border-slate-300 text-slate-600'
                  }`}
                >
                  {checkAlarmEnabled ? '확인알람 켜짐' : '확인알람 꺼짐'}
                </button>
              </div>
              <div className="flex flex-wrap items-center gap-1.5">
                <button
                  type="button"
                  onClick={() => setCheckSoundEnabled((v) => !v)}
                  className={`inline-flex items-center gap-1 px-2 py-1 rounded text-[11px] font-semibold border ${
                    checkSoundEnabled
                      ? 'bg-white border-blue-300 text-blue-800'
                      : 'bg-slate-100 border-slate-300 text-slate-500'
                  }`}
                >
                  {checkSoundEnabled ? <Volume2 className="w-3 h-3" /> : <VolumeX className="w-3 h-3" />}
                  {checkSoundEnabled ? '알림음 켜짐' : '무음'}
                </button>
                <select
                  aria-label="확인알람 알림음 선택"
                  value={checkSoundProfile}
                  onChange={(e) => {
                    const p = e.target.value as SoundProfileId;
                    setCheckSoundProfile(p);
                    if (checkSoundEnabled) playConfiguredTone(p);
                  }}
                  className="h-7 px-2 rounded border border-blue-200 bg-white text-[11px] font-medium text-slate-800"
                >
                  {SOUND_PROFILE_OPTIONS.map((opt) => (
                    <option key={opt.id} value={opt.id}>
                      {opt.label}
                    </option>
                  ))}
                </select>
                <button
                  type="button"
                  onClick={() => setCheckTargetAllApps((v) => !v)}
                  className="px-2 py-1 rounded border border-blue-200 bg-white text-[11px] font-medium text-slate-700"
                >
                  앱: {checkTargetAllApps ? '전체 앱' : checkTargetApps.join(', ')}
                </button>
              </div>
              {!checkTargetAllApps && (
                <div className="flex flex-wrap gap-1 pt-0.5">
                  {APP_FILTER_CHOICES.map((app) => {
                    const active = checkTargetApps.includes(app);
                    return (
                      <button
                        key={app}
                        type="button"
                        onClick={() =>
                          setCheckTargetApps((prev) => {
                            const next = prev.includes(app) ? prev.filter((a) => a !== app) : [...prev, app];
                            return next.length === 0 ? [app] : next;
                          })
                        }
                        className={`px-1.5 py-0.5 rounded text-[10px] font-semibold border ${
                          active ? 'bg-blue-700 text-white border-blue-700' : 'bg-white text-slate-600 border-slate-300'
                        }`}
                      >
                        {app}
                      </button>
                    );
                  })}
                </div>
              )}
              <div className="rounded border border-blue-200 bg-white/80 p-2 space-y-1.5">
                <div className="flex flex-wrap items-center justify-between gap-1.5 text-[10.5px]">
                  <span className="font-bold text-blue-900">
                    확인알람 폭주 제한 · 차단 {checkFloodBlockedCount}건
                  </span>
                  <span className="font-mono text-blue-700">
                    {checkFloodGuardEnabled
                      ? `${(checkFloodCooldownMs / 1000).toFixed(1).replace(/\.0$/, '')}초 · 20초 ${checkFloodMaxInWindow}건`
                      : '해제됨'}
                  </span>
                </div>
                <div className="grid grid-cols-2 sm:grid-cols-5 gap-1">
                  <button
                    type="button"
                    onClick={() => setCheckFloodGuardEnabled((v) => !v)}
                    className={`px-1.5 py-1 rounded text-[10px] font-bold border ${
                      checkFloodGuardEnabled
                        ? 'bg-blue-700 text-white border-blue-700'
                        : 'bg-white text-slate-600 border-slate-300'
                    }`}
                  >
                    {checkFloodGuardEnabled ? '폭주 제한 ON' : '폭주 제한 OFF'}
                  </button>
                  <button
                    type="button"
                    onClick={() => {
                      setCheckFloodGuardEnabled(true);
                      setCheckFloodCooldownMs(4000);
                      setCheckFloodMaxInWindow(1);
                    }}
                    className={`px-1.5 py-1 rounded text-[10px] font-semibold border ${
                      checkFloodGuardEnabled && checkFloodCooldownMs >= 3500
                        ? 'bg-slate-900 text-white border-slate-900'
                        : 'bg-white text-slate-700 border-slate-300'
                    }`}
                  >
                    엄격 4초·1건
                  </button>
                  <button
                    type="button"
                    onClick={() => {
                      setCheckFloodGuardEnabled(true);
                      setCheckFloodCooldownMs(2500);
                      setCheckFloodMaxInWindow(2);
                    }}
                    className={`px-1.5 py-1 rounded text-[10px] font-semibold border ${
                      checkFloodGuardEnabled && checkFloodCooldownMs === 2500 && checkFloodMaxInWindow === 2
                        ? 'bg-blue-600 text-white border-blue-600'
                        : 'bg-white text-slate-700 border-slate-300'
                    }`}
                  >
                    표준 2.5초·2건
                  </button>
                  <button
                    type="button"
                    onClick={() => {
                      setCheckFloodGuardEnabled(true);
                      setCheckFloodCooldownMs(1200);
                      setCheckFloodMaxInWindow(4);
                    }}
                    className={`px-1.5 py-1 rounded text-[10px] font-semibold border ${
                      checkFloodGuardEnabled && checkFloodCooldownMs <= 1500
                        ? 'bg-cyan-700 text-white border-cyan-700'
                        : 'bg-white text-slate-700 border-slate-300'
                    }`}
                  >
                    여유 1.2초·4건
                  </button>
                  <button
                    type="button"
                    onClick={() => {
                      setCheckFloodBlockedCount(0);
                      checkSoundTimestampsRef.current = [];
                      lastCheckSoundAtRef.current = 0;
                    }}
                    className="px-1.5 py-1 rounded text-[10px] font-semibold border border-slate-300 bg-white text-slate-700"
                  >
                    차단 초기화
                  </button>
                </div>
                <div className="pt-1 border-t border-blue-100 flex flex-wrap items-center justify-between gap-1.5">
                  <span className="text-[10.5px] font-bold text-blue-900">
                    확인 쿨타임 (울린 후 억제):{' '}
                    {checkCooldownSeconds === 0 ? '끔' : formatUrgentDurationLabel(checkCooldownSeconds)}
                    {categoryCooldownRemain.CHECK > 0 && ` (남음 ${categoryCooldownRemain.CHECK}초)`}
                  </span>
                  <select
                    aria-label="확인알람 쿨타임 선택"
                    value={checkCooldownSeconds}
                    onChange={(e) => {
                      const sec = Number(e.target.value);
                      setCheckCooldownSeconds(sec);
                      appendLog(`확인알람 쿨타임 변경: ${sec === 0 ? '끔' : `${sec}초`}`, 'info');
                    }}
                    className="h-7 px-2 rounded border border-blue-300 bg-white text-[11px] font-semibold text-slate-800"
                  >
                    {ALERT_COOLDOWN_OPTIONS.map((sec) => (
                      <option key={`ccd-${sec}`} value={sec}>
                        {sec === 0 ? '쿨타임 끔 (0초)' : `${formatUrgentDurationLabel(sec)}`}
                      </option>
                    ))}
                  </select>
                </div>
                <div className="pt-1 border-t border-blue-100 flex flex-wrap items-center justify-between gap-1.5">
                  <span className="text-[10.5px] font-bold text-blue-900">
                    확인 배너 표출 시간: {formatUrgentDurationLabel(confirmDisplaySeconds)}
                  </span>
                  <select
                    aria-label="확인 배너 표출 시간 선택"
                    value={confirmDisplaySeconds}
                    onChange={(e) => {
                      const sec = Number(e.target.value);
                      setConfirmDisplaySeconds(sec);
                      appendLog(`확인 배너 표출 시간 변경: ${sec}초`, 'info');
                    }}
                    className="h-7 px-2 rounded border border-blue-300 bg-white text-[11px] font-semibold text-slate-800"
                  >
                    {ALERT_DISPLAY_DURATION_OPTIONS.map((sec) => (
                      <option key={`cdur-${sec}`} value={sec}>
                        {formatUrgentDurationLabel(sec)}
                      </option>
                    ))}
                  </select>
                </div>
              </div>
            </div>

            {/* 3. 소액 퀵 수락 알람 (기준 금액 변경 · 폭주 제한 · 표출 시간 · 쿨타임 · 적용 앱) */}
            <div className={alarmCardFilter === 'all' || alarmCardFilter === 'small' ? 'rounded-lg border border-teal-200 bg-teal-50/70 p-2.5 space-y-2' : 'hidden'}>
              <div className="flex items-center justify-between gap-2">
                <div>
                  <div className="text-xs font-bold text-teal-900">
                    3. 소액 퀵 알람 ({formatWon(smallPriceThresholdWon)} 미만 전체)
                  </div>
                  <div className="text-[11px] text-slate-600">
                    기본 6,000원 (자유 변경) 미만 + 검색어 시 확인알람 동시 표출
                  </div>
                </div>
                <button
                  type="button"
                  onClick={() => {
                    const next = !smallPriceAlarmEnabled;
                    setSmallPriceAlarmEnabled(next);
                    if (!next) setBannerAlerts((prev) => ({ ...prev, smallPrice: null }));
                    appendLog(next ? '소액 퀵 알람 켜짐' : '소액 퀵 알람 꺼짐', 'info');
                  }}
                  className={`px-2.5 py-1.5 rounded-lg text-xs font-bold whitespace-nowrap shrink-0 ${
                    smallPriceAlarmEnabled
                      ? 'bg-teal-700 text-white hover:bg-teal-800'
                      : 'bg-white border border-slate-300 text-slate-600'
                  }`}
                >
                  {smallPriceAlarmEnabled ? '소액알람 켜짐' : '소액알람 꺼짐'}
                </button>
              </div>
              <div className="flex flex-wrap items-center gap-1.5">
                <button
                  type="button"
                  onClick={() => setSmallPriceSoundEnabled((v) => !v)}
                  className={`inline-flex items-center gap-1 px-2 py-1 rounded text-[11px] font-semibold border ${
                    smallPriceSoundEnabled
                      ? 'bg-white border-teal-300 text-teal-800'
                      : 'bg-slate-100 border-slate-300 text-slate-500'
                  }`}
                >
                  {smallPriceSoundEnabled ? <Volume2 className="w-3 h-3" /> : <VolumeX className="w-3 h-3" />}
                  {smallPriceSoundEnabled ? '알림음 켜짐' : '무음'}
                </button>
                <select
                  aria-label="소액 퀵 알람 알림음 선택"
                  value={smallPriceSoundProfile}
                  onChange={(e) => {
                    const p = e.target.value as SoundProfileId;
                    setSmallPriceSoundProfile(p);
                    if (smallPriceSoundEnabled) playConfiguredTone(p);
                  }}
                  className="h-7 px-2 rounded border border-teal-200 bg-white text-[11px] font-medium text-slate-800"
                >
                  {SOUND_PROFILE_OPTIONS.map((opt) => (
                    <option key={opt.id} value={opt.id}>
                      {opt.label}
                    </option>
                  ))}
                </select>
                <button
                  type="button"
                  onClick={() => setSmallPriceTargetAllApps((v) => !v)}
                  className="px-2 py-1 rounded border border-teal-200 bg-white text-[11px] font-medium text-slate-700"
                >
                  앱: {smallPriceTargetAllApps ? '전체 앱' : smallPriceTargetApps.join(', ')}
                </button>
              </div>
              {!smallPriceTargetAllApps && (
                <div className="flex flex-wrap gap-1 pt-0.5">
                  {APP_FILTER_CHOICES.map((app) => {
                    const active = smallPriceTargetApps.includes(app);
                    return (
                      <button
                        key={app}
                        type="button"
                        onClick={() =>
                          setSmallPriceTargetApps((prev) => {
                            const next = prev.includes(app) ? prev.filter((a) => a !== app) : [...prev, app];
                            return next.length === 0 ? [app] : next;
                          })
                        }
                        className={`px-1.5 py-0.5 rounded text-[10px] font-semibold border ${
                          active ? 'bg-teal-700 text-white border-teal-700' : 'bg-white text-slate-600 border-slate-300'
                        }`}
                      >
                        {app}
                      </button>
                    );
                  })}
                </div>
              )}
              {/* 소액 퀵 기준 금액 자유 설정 */}
              <div className="rounded border border-teal-200 bg-white/80 p-2 space-y-1.5">
                <div className="flex items-center justify-between text-[10.5px]">
                  <span className="font-bold text-teal-900">소액 퀵 기준 금액 (기본 6,000원)</span>
                  <span className="font-mono font-bold text-teal-700">{formatWon(smallPriceThresholdWon)} 미만</span>
                </div>
                <div className="flex items-center gap-1.5">
                  <input
                    type="number"
                    min={1000}
                    step={500}
                    value={smallPriceThresholdInput}
                    onChange={(e) => setSmallPriceThresholdInput(e.target.value)}
                    aria-label="소액 퀵 기준 금액(원)"
                    className="flex-1 h-8 px-2.5 rounded border border-teal-200 bg-white text-xs font-mono tabular-nums text-slate-900"
                  />
                  <button
                    type="button"
                    onClick={handleApplySmallPriceThreshold}
                    className="h-8 px-3 rounded border border-teal-600 bg-teal-700 text-white text-[11px] font-bold hover:bg-teal-800 whitespace-nowrap"
                  >
                    금액 적용
                  </button>
                </div>
              </div>

              {/* 소액 폭주 제한 설정 */}
              <div className="rounded border border-teal-200 bg-white/80 p-2 space-y-1.5">
                <div className="flex flex-wrap items-center justify-between gap-1.5 text-[10.5px]">
                  <span className="font-bold text-teal-900">
                    소액알람 폭주 제한 · 차단 {smallPriceFloodBlockedCount}건
                  </span>
                  <span className="font-mono text-teal-700">
                    {smallPriceFloodGuardEnabled
                      ? `${(smallPriceFloodCooldownMs / 1000).toFixed(1).replace(/\.0$/, '')}초 · 20초 ${smallPriceFloodMaxInWindow}건`
                      : '해제됨'}
                  </span>
                </div>
                <div className="grid grid-cols-2 sm:grid-cols-5 gap-1">
                  <button
                    type="button"
                    onClick={() => setSmallPriceFloodGuardEnabled((v) => !v)}
                    className={`px-1.5 py-1 rounded text-[10px] font-bold border ${
                      smallPriceFloodGuardEnabled
                        ? 'bg-teal-700 text-white border-teal-700'
                        : 'bg-white text-slate-600 border-slate-300'
                    }`}
                  >
                    {smallPriceFloodGuardEnabled ? '폭주 제한 ON' : '폭주 제한 OFF'}
                  </button>
                  <button
                    type="button"
                    onClick={() => {
                      setSmallPriceFloodGuardEnabled(true);
                      setSmallPriceFloodCooldownMs(4000);
                      setSmallPriceFloodMaxInWindow(1);
                    }}
                    className={`px-1.5 py-1 rounded text-[10px] font-semibold border ${
                      smallPriceFloodGuardEnabled && smallPriceFloodCooldownMs >= 3500
                        ? 'bg-slate-900 text-white border-slate-900'
                        : 'bg-white text-slate-700 border-slate-300'
                    }`}
                  >
                    엄격 4초·1건
                  </button>
                  <button
                    type="button"
                    onClick={() => {
                      setSmallPriceFloodGuardEnabled(true);
                      setSmallPriceFloodCooldownMs(2500);
                      setSmallPriceFloodMaxInWindow(2);
                    }}
                    className={`px-1.5 py-1 rounded text-[10px] font-semibold border ${
                      smallPriceFloodGuardEnabled && smallPriceFloodCooldownMs === 2500 && smallPriceFloodMaxInWindow === 2
                        ? 'bg-teal-600 text-white border-teal-600'
                        : 'bg-white text-slate-700 border-slate-300'
                    }`}
                  >
                    표준 2.5초·2건
                  </button>
                  <button
                    type="button"
                    onClick={() => {
                      setSmallPriceFloodGuardEnabled(true);
                      setSmallPriceFloodCooldownMs(1200);
                      setSmallPriceFloodMaxInWindow(4);
                    }}
                    className={`px-1.5 py-1 rounded text-[10px] font-semibold border ${
                      smallPriceFloodGuardEnabled && smallPriceFloodCooldownMs <= 1500
                        ? 'bg-cyan-700 text-white border-cyan-700'
                        : 'bg-white text-slate-700 border-slate-300'
                    }`}
                  >
                    여유 1.2초·4건
                  </button>
                  <button
                    type="button"
                    onClick={() => {
                      setSmallPriceFloodBlockedCount(0);
                      smallPriceSoundTimestampsRef.current = [];
                      lastSmallPriceSoundAtRef.current = 0;
                    }}
                    className="px-1.5 py-1 rounded text-[10px] font-semibold border border-slate-300 bg-white text-slate-700"
                  >
                    차단 초기화
                  </button>
                </div>
              </div>

              <div className="pt-1 border-t border-teal-200/80 space-y-1.5">
                <div className="flex flex-wrap items-center justify-between gap-1.5">
                  <span className="text-[10.5px] font-bold text-teal-900">
                    소액 쿨타임 (울린 후 억제):{' '}
                    {smallPriceCooldownSeconds === 0 ? '끔' : formatUrgentDurationLabel(smallPriceCooldownSeconds)}
                    {categoryCooldownRemain.SMALL_PRICE > 0 && ` (남음 ${categoryCooldownRemain.SMALL_PRICE}초)`}
                  </span>
                  <select
                    aria-label="소액 퀵 알람 쿨타임 선택"
                    value={smallPriceCooldownSeconds}
                    onChange={(e) => {
                      const sec = Number(e.target.value);
                      setSmallPriceCooldownSeconds(sec);
                      appendLog(`소액 퀵 쿨타임 변경: ${sec === 0 ? '끔' : `${sec}초`}`, 'info');
                    }}
                    className="h-7 px-2 rounded border border-teal-300 bg-white text-[11px] font-semibold text-slate-800"
                  >
                    {ALERT_COOLDOWN_OPTIONS.map((sec) => (
                      <option key={`scd-${sec}`} value={sec}>
                        {sec === 0 ? '쿨타임 끔 (0초)' : `${formatUrgentDurationLabel(sec)}`}
                      </option>
                    ))}
                  </select>
                </div>
                <div className="flex flex-wrap items-center justify-between gap-1.5">
                  <span className="text-[10.5px] font-bold text-teal-900">
                    소액 배너 표출 시간: {formatUrgentDurationLabel(smallPriceDisplaySeconds)}
                  </span>
                  <select
                    aria-label="소액 배너 표출 시간 선택"
                    value={smallPriceDisplaySeconds}
                    onChange={(e) => {
                      const sec = Number(e.target.value);
                      setSmallPriceDisplaySeconds(sec);
                      appendLog(`소액 배너 표출 시간 변경: ${sec}초`, 'info');
                    }}
                    className="h-7 px-2 rounded border border-teal-300 bg-white text-[11px] font-semibold text-slate-800"
                  >
                    {ALERT_DISPLAY_DURATION_OPTIONS.map((sec) => (
                      <option key={`sdur-${sec}`} value={sec}>
                        {formatUrgentDurationLabel(sec)}
                      </option>
                    ))}
                  </select>
                </div>
              </div>
            </div>

            {/* 4. 불확실(저신뢰) 배너 · 표출 시간 · 폭주 방지 */}
            <div className={alarmCardFilter === 'all' ? 'rounded-lg border border-amber-200 bg-amber-50/70 p-2.5 space-y-2' : 'hidden'}>
              <div className="flex items-center justify-between gap-2">
                <div>
                  <div className="text-xs font-bold text-amber-950">4. 불확실(저신뢰) 배너 · 표출 시간 · 폭주 방지</div>
                  <div className="text-[11px] text-slate-600">신뢰도 낮음(UNVERIFIED) 무음 배너의 표출 시간 및 폭주 억제</div>
                </div>
              </div>
              <div className="rounded border border-amber-200 bg-white/80 p-2 space-y-1.5">
                <div className="flex flex-wrap items-center justify-between gap-1.5 text-[10.5px]">
                  <span className="font-bold text-amber-950">
                    불확실 배너 폭주 제한 · 차단 {unverifiedFloodBlockedCount}건
                  </span>
                  <span className="font-mono text-amber-800">
                    {unverifiedFloodGuardEnabled
                      ? `${(unverifiedFloodCooldownMs / 1000).toFixed(1).replace(/\.0$/, '')}초 · 20초 ${unverifiedFloodMaxInWindow}건`
                      : '해제됨'}
                  </span>
                </div>
                <div className="grid grid-cols-2 sm:grid-cols-5 gap-1">
                  <button
                    type="button"
                    onClick={() => setUnverifiedFloodGuardEnabled((v) => !v)}
                    className={`px-1.5 py-1 rounded text-[10px] font-bold border ${
                      unverifiedFloodGuardEnabled
                        ? 'bg-amber-600 text-white border-amber-600'
                        : 'bg-white text-slate-600 border-slate-300'
                    }`}
                  >
                    {unverifiedFloodGuardEnabled ? '폭주 제한 ON' : '폭주 제한 OFF'}
                  </button>
                  <button
                    type="button"
                    onClick={() => {
                      setUnverifiedFloodGuardEnabled(true);
                      setUnverifiedFloodCooldownMs(4000);
                      setUnverifiedFloodMaxInWindow(1);
                    }}
                    className={`px-1.5 py-1 rounded text-[10px] font-semibold border ${
                      unverifiedFloodGuardEnabled && unverifiedFloodCooldownMs >= 3500
                        ? 'bg-slate-900 text-white border-slate-900'
                        : 'bg-white text-slate-700 border-slate-300'
                    }`}
                  >
                    엄격 4초·1건
                  </button>
                  <button
                    type="button"
                    onClick={() => {
                      setUnverifiedFloodGuardEnabled(true);
                      setUnverifiedFloodCooldownMs(3000);
                      setUnverifiedFloodMaxInWindow(1);
                    }}
                    className={`px-1.5 py-1 rounded text-[10px] font-semibold border ${
                      unverifiedFloodGuardEnabled && unverifiedFloodCooldownMs === 3000 && unverifiedFloodMaxInWindow === 1
                        ? 'bg-amber-700 text-white border-amber-700'
                        : 'bg-white text-slate-700 border-slate-300'
                    }`}
                  >
                    표준 3초·1건
                  </button>
                  <button
                    type="button"
                    onClick={() => {
                      setUnverifiedFloodGuardEnabled(true);
                      setUnverifiedFloodCooldownMs(1500);
                      setUnverifiedFloodMaxInWindow(3);
                    }}
                    className={`px-1.5 py-1 rounded text-[10px] font-semibold border ${
                      unverifiedFloodGuardEnabled && unverifiedFloodCooldownMs <= 1600
                        ? 'bg-blue-700 text-white border-blue-700'
                        : 'bg-white text-slate-700 border-slate-300'
                    }`}
                  >
                    여유 1.5초·3건
                  </button>
                  <button
                    type="button"
                    onClick={() => {
                      setUnverifiedFloodBlockedCount(0);
                      unverifiedSoundTimestampsRef.current = [];
                      lastUnverifiedSoundAtRef.current = 0;
                    }}
                    className="px-1.5 py-1 rounded text-[10px] font-semibold border border-slate-300 bg-white text-slate-700"
                  >
                    차단 초기화
                  </button>
                </div>
              </div>
              <div className="flex flex-wrap items-center justify-between gap-1.5 pt-1 border-t border-amber-200/80">
                <span className="text-[10.5px] font-bold text-amber-950">
                  불확실 배너 표출 시간: {formatUrgentDurationLabel(unverifiedDisplaySeconds)}
                </span>
                <select
                  aria-label="불확실 배너 표출 시간 선택"
                  value={unverifiedDisplaySeconds}
                  onChange={(e) => {
                    const sec = Number(e.target.value);
                    setUnverifiedDisplaySeconds(sec);
                    appendLog(`불확실 배너 표출 시간 변경: ${sec}초`, 'info');
                  }}
                  className="h-7 px-2 rounded border border-amber-300 bg-white text-[11px] font-semibold text-slate-800"
                >
                  {ALERT_DISPLAY_DURATION_OPTIONS.map((sec) => (
                    <option key={`udur-${sec}`} value={sec}>
                      {formatUrgentDurationLabel(sec)}
                    </option>
                  ))}
                </select>
              </div>
            </div>
          </div>

          {/* 5. 오더카드 자동 수락 터치 + 앱별 대상 선택 */}
          <div className="rounded-lg border border-teal-200 bg-teal-50/60 p-3 space-y-2.5">
            <div className="flex items-center justify-between gap-2">
              <div>
                <div className="text-xs font-bold text-slate-900">
                  오더카드 자동 수락 터치 (화면 공유 없이 작동)
                  {autoTouchEnabled && autoTouchAttemptCount > 0 && (
                    <span className="ml-2 font-mono tabular-nums text-teal-700">
                      {autoTouchAttemptCount}/15회
                    </span>
                  )}
                </div>
                <div className="text-[11px] text-slate-600">
                  한 건당 최대 15회 터치 후 현재 카드 중지 · 옵션은 유지되어 다음 오더 즉시 터치
                </div>
              </div>
              <button
                type="button"
                onClick={handleToggleAutoTouch}
                className={`px-3 py-1.5 rounded-lg text-xs font-bold transition-colors whitespace-nowrap shrink-0 min-h-[36px] ${
                  autoTouchEnabled
                    ? 'bg-teal-700 text-white hover:bg-teal-800'
                    : 'bg-white border border-slate-300 text-slate-700 hover:bg-slate-50'
                }`}
              >
                {autoTouchEnabled ? '자동 터치 켜짐 (유지)' : '자동 터치 켜기'}
              </button>
            </div>
            <p className="text-[11px] font-medium text-teal-900">{autoTouchStatusMessage}</p>
            <div className="space-y-2 pt-1.5 border-t border-teal-200/70">
              <div className="flex flex-wrap items-center justify-between gap-1.5 text-[11px]">
                <div className="flex flex-wrap items-center gap-1.5">
                  <span className="px-2 py-0.5 rounded bg-emerald-100 text-emerald-900 font-semibold">
                    긴급 중 자동터치 무조건 최우선
                  </span>
                  <span className="px-2 py-0.5 rounded bg-amber-100 text-amber-900 font-mono font-semibold">
                    긴급 폭주 차단 {urgentFloodBlockedCount}건
                  </span>
                </div>
                <span className="font-semibold text-slate-700">자동터치 배너 위치:</span>
              </div>
              <div className="grid grid-cols-2 sm:grid-cols-4 gap-1.5">
                <button
                  type="button"
                  onClick={() => {
                    setAutoTouchHudMode('statusbar');
                    appendLog('자동터치 배너: 맨 위 시간·배터리 줄 (앱 화면 침범 0%)', 'info');
                  }}
                  className={`px-2 py-1.5 rounded text-[11px] font-bold border transition-colors ${
                    autoTouchHudMode === 'statusbar'
                      ? 'bg-emerald-700 text-white border-emerald-700 shadow-sm'
                      : 'bg-white text-slate-700 border-slate-300 hover:bg-slate-50'
                  }`}
                >
                  시간·배터리줄 (침범 0%)
                </button>
                <button
                  type="button"
                  onClick={() => {
                    setAutoTouchHudMode('notification');
                    appendLog('자동터치 배너: 휴대폰 위 알림창만 표시 (오버레이 0%)', 'info');
                  }}
                  className={`px-2 py-1.5 rounded text-[11px] font-bold border transition-colors ${
                    autoTouchHudMode === 'notification'
                      ? 'bg-teal-700 text-white border-teal-700 shadow-sm'
                      : 'bg-white text-slate-700 border-slate-300 hover:bg-slate-50'
                  }`}
                >
                  위 알림창만
                </button>
                <button
                  type="button"
                  onClick={() => {
                    setAutoTouchHudMode('micro');
                    appendLog('자동터치 배너: 초소형 미니 점 모드', 'info');
                  }}
                  className={`px-2 py-1.5 rounded text-[11px] font-bold border transition-colors ${
                    autoTouchHudMode === 'micro'
                      ? 'bg-slate-900 text-white border-slate-900 shadow-sm'
                      : 'bg-white text-slate-700 border-slate-300 hover:bg-slate-50'
                  }`}
                >
                  초소형 미니 점
                </button>
                <button
                  type="button"
                  onClick={() => {
                    setAutoTouchHudMode('expanded');
                    appendLog('자동터치 배너: 전체 바 확장 모드', 'info');
                  }}
                  className={`px-2 py-1.5 rounded text-[11px] font-bold border transition-colors ${
                    autoTouchHudMode === 'expanded'
                      ? 'bg-cyan-700 text-white border-cyan-700 shadow-sm'
                      : 'bg-white text-slate-700 border-slate-300 hover:bg-slate-50'
                  }`}
                >
                  전체 바 확장
                </button>
              </div>

              {/* 긴급알림 폭주 제한 설정 */}
              <div className="rounded-md border border-amber-200 bg-amber-50/70 p-2 space-y-1.5">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <span className="text-[11px] font-bold text-slate-800">
                    긴급알림 폭주 제한 설정
                  </span>
                  <span className="text-[10.5px] font-mono text-amber-900">
                    {urgentFloodGuardEnabled
                      ? `활성 · ${(urgentFloodCooldownMs / 1000).toFixed(1).replace(/\.0$/, '')}초 쿨다운 · 20초 최대 ${urgentFloodMaxInWindow}건`
                      : '해제됨 (모든 긴급알림 즉시 울림)'}
                  </span>
                </div>
                <div className="grid grid-cols-2 sm:grid-cols-5 gap-1">
                  <button
                    type="button"
                    onClick={() => {
                      const next = !urgentFloodGuardEnabled;
                      setUrgentFloodGuardEnabled(next);
                      appendLog(
                        `긴급 폭주 제한: ${next ? '켜짐' : '꺼짐'}`,
                        'info'
                      );
                    }}
                    className={`px-2 py-1 rounded text-[10.5px] font-bold border transition-colors ${
                      urgentFloodGuardEnabled
                        ? 'bg-amber-600 text-white border-amber-600'
                        : 'bg-white text-slate-600 border-slate-300'
                    }`}
                  >
                    {urgentFloodGuardEnabled ? '폭주 제한 ON' : '폭주 제한 OFF'}
                  </button>
                  <button
                    type="button"
                    onClick={() => {
                      setUrgentFloodGuardEnabled(true);
                      setUrgentFloodCooldownMs(4000);
                      setUrgentFloodMaxInWindow(1);
                      appendLog('긴급 폭주 제한: 엄격 (4초 쿨다운 · 20초 1건)', 'info');
                    }}
                    className={`px-2 py-1 rounded text-[10.5px] font-semibold border transition-colors ${
                      urgentFloodGuardEnabled && urgentFloodCooldownMs >= 3500
                        ? 'bg-rose-700 text-white border-rose-700'
                        : 'bg-white text-slate-700 border-slate-300 hover:bg-slate-50'
                    }`}
                  >
                    엄격 4초·1건
                  </button>
                  <button
                    type="button"
                    onClick={() => {
                      setUrgentFloodGuardEnabled(true);
                      setUrgentFloodCooldownMs(2500);
                      setUrgentFloodMaxInWindow(2);
                      appendLog('긴급 폭주 제한: 표준 (2.5초 쿨다운 · 20초 2건)', 'info');
                    }}
                    className={`px-2 py-1 rounded text-[10.5px] font-semibold border transition-colors ${
                      urgentFloodGuardEnabled && urgentFloodCooldownMs === 2500 && urgentFloodMaxInWindow === 2
                        ? 'bg-slate-900 text-white border-slate-900'
                        : 'bg-white text-slate-700 border-slate-300 hover:bg-slate-50'
                    }`}
                  >
                    표준 2.5초·2건
                  </button>
                  <button
                    type="button"
                    onClick={() => {
                      setUrgentFloodGuardEnabled(true);
                      setUrgentFloodCooldownMs(1200);
                      setUrgentFloodMaxInWindow(4);
                      appendLog('긴급 폭주 제한: 여유 (1.2초 쿨다운 · 20초 4건)', 'info');
                    }}
                    className={`px-2 py-1 rounded text-[10.5px] font-semibold border transition-colors ${
                      urgentFloodGuardEnabled && urgentFloodCooldownMs <= 1500
                        ? 'bg-blue-700 text-white border-blue-700'
                        : 'bg-white text-slate-700 border-slate-300 hover:bg-slate-50'
                    }`}
                  >
                    여유 1.2초·4건
                  </button>
                  <button
                    type="button"
                    onClick={() => {
                      setUrgentFloodBlockedCount(0);
                      urgentSoundTimestampsRef.current = [];
                      lastUrgentSoundAtRef.current = 0;
                      appendLog('긴급 폭주 차단 누적 카운터 초기화됨', 'info');
                    }}
                    className="px-2 py-1 rounded text-[10.5px] font-semibold border border-slate-300 bg-white text-slate-700 hover:bg-slate-50"
                  >
                    차단 초기화
                  </button>
                </div>
              </div>

              {/* 자동터치 속도 & 1~3회 연속터치 옵션 */}
              <div className="rounded-md border border-teal-300 bg-white/85 p-2.5 space-y-2">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <span className="text-[11px] font-bold text-slate-900">
                    수락 자동터치 속도 &amp; 연속터치 (기존 조건 + 기준단가 {priceFilterEnabled ? `${formatWon(minPriceWon)}+` : '제한끔'} 일치 시만)
                  </span>
                </div>
                <div className="grid grid-cols-2 sm:grid-cols-4 gap-1">
                  {(
                    [
                      { id: 'INSTANT', label: '초고속 (즉시)' },
                      { id: 'FAST', label: '빠름 (0.1초)' },
                      { id: 'AVERAGE', label: '평균 (0.35초)' },
                      { id: 'SAFE', label: '안전 (0.55초)' },
                    ] as const
                  ).map((opt) => (
                    <button
                      key={opt.id}
                      type="button"
                      onClick={() => {
                        setAutoTouchSpeedMode(opt.id);
                        appendLog(`자동터치 속도 변경: ${opt.label}`, 'info');
                      }}
                      className={`px-2 py-1.5 rounded text-[10.5px] font-bold border transition-colors ${
                        autoTouchSpeedMode === opt.id
                          ? 'bg-teal-700 text-white border-teal-700 shadow-sm'
                          : 'bg-white text-slate-700 border-slate-300 hover:bg-slate-50'
                      }`}
                    >
                      {opt.label}
                    </button>
                  ))}
                </div>
                <div className="flex flex-wrap items-center justify-between gap-2 pt-1 border-t border-teal-100">
                  <label className="inline-flex items-center gap-1.5 text-[11px] font-bold text-slate-800 cursor-pointer">
                    <input
                      type="checkbox"
                      checked={autoTouchBurstEnabled}
                      onChange={(e) => {
                        const on = e.target.checked;
                        setAutoTouchBurstEnabled(on);
                        appendLog(on ? `초기 연속터치 ON (${autoTouchBurstCount}회)` : '초기 연속터치 OFF', 'info');
                      }}
                      className="accent-teal-600"
                    />
                    <span>수락 버튼 감지 시 1~3회 연속터치</span>
                  </label>
                  <div className="flex items-center gap-1">
                    {[1, 2, 3].map((cnt) => (
                      <button
                        key={cnt}
                        type="button"
                        disabled={!autoTouchBurstEnabled}
                        onClick={() => {
                          setAutoTouchBurstCount(cnt);
                          appendLog(`초기 연속터치 횟수: ${cnt}회`, 'info');
                        }}
                        className={`px-2 py-1 rounded text-[10.5px] font-bold border transition-colors disabled:opacity-40 ${
                          autoTouchBurstCount === cnt && autoTouchBurstEnabled
                            ? 'bg-slate-900 text-white border-slate-900'
                            : 'bg-white text-slate-700 border-slate-300'
                        }`}
                      >
                        {cnt}회
                      </button>
                    ))}
                  </div>
                </div>
              </div>
            </div>

            {/* 접근성 터치 적용 앱 고르기 (화면공유처럼 앱별 선택 가능) */}
            <div className="pt-2 border-t border-teal-200/80 space-y-1.5">
              <div className="flex items-center justify-between text-[11px]">
                <span className="font-bold text-slate-800">접근성 터치 적용 앱 고르기</span>
                <span className="font-semibold text-teal-800">{targetAppScopeSummary}</span>
              </div>
              <div className="flex flex-wrap gap-1.5">
                <button
                  type="button"
                  onClick={() => {
                    setTargetAllApps(true);
                    appendLog('접근성 터치 적용 앱: 전체 앱 허용', 'info');
                  }}
                  className={`px-2 py-1 rounded text-[11px] font-semibold border transition-colors ${
                    targetAllApps
                      ? 'bg-slate-900 text-white border-slate-900'
                      : 'bg-white text-slate-700 border-slate-300 hover:bg-slate-50'
                  }`}
                >
                  전체 앱
                </button>
                {APP_FILTER_CHOICES.map((appName) => {
                  const selected = !targetAllApps && selectedTargetApps.includes(appName);
                  return (
                    <button
                      key={appName}
                      type="button"
                      onClick={() => toggleTargetAppItem(appName)}
                      className={`px-2 py-1 rounded text-[11px] font-semibold border transition-colors ${
                        selected
                          ? 'bg-teal-700 text-white border-teal-700'
                          : 'bg-white text-slate-700 border-slate-300 hover:bg-slate-50'
                      }`}
                    >
                      {appName}
                    </button>
                  );
                })}
              </div>
              {(!targetAllApps || !urgentTargetAllApps || !checkTargetAllApps || !smallPriceTargetAllApps) && (
                <div className="flex items-center justify-between gap-2 pt-1 text-[11px]">
                  <span className="text-slate-600">현재 시뮬레이터 화면 앱:</span>
                  <div className="flex items-center gap-1">
                    {['카카오 T 픽커', '크롬·유튜브'].map((fgApp) => (
                      <button
                        key={fgApp}
                        type="button"
                        onClick={() => setSimulatedActiveApp(fgApp)}
                        className={`px-2 py-0.5 rounded border font-medium ${
                          simulatedActiveApp === fgApp
                            ? 'bg-blue-700 text-white border-blue-700'
                            : 'bg-white text-slate-600 border-slate-300'
                        }`}
                      >
                        {fgApp}
                      </button>
                    ))}
                  </div>
                </div>
              )}
            </div>
          </div>

          {/* 6. 사용자 확인 및 클릭 버튼 (기존 기능 유지) */}
          <div className="space-y-2 pt-3 border-t border-slate-100">
            <button
              type="button"
              onClick={handleUserConfirmedClick}
              disabled={!canConfirmClick}
              className="w-full h-14 rounded-xl text-sm font-bold bg-emerald-700 text-white hover:bg-emerald-800 disabled:bg-slate-200 disabled:text-slate-500 transition-colors"
            >
              {clickConsumedForFrame ? '1회 클릭 실행 완료 (중복 클릭 잠금)' : '수락 버튼 확인 후 1회 클릭'}
            </button>
            <p className="text-xs text-slate-600 leading-relaxed">{clickStatusMessage}</p>
          </div>
          </div>

          {/* 페이지 3(배너·광학바) & 페이지 4(딥러닝·검증) */}
          <div className={controllerPage === 'banner' || controllerPage === 'dl' ? 'block' : 'hidden'}>
          {/* 6-0. 퀵콜 긴급 경보 센터 v2 디자인 옵션 + 1장 자동 캡처 온디바이스 딥러닝 패널 */}
          <UrgentOptionsAndLearningPanel
            sectionMode={controllerPage === 'dl' ? 'deep_learning' : 'alert_center'}
            options={{
              ...urgentOptions,
              calmMode: reducedMotionSim || urgentOptions.calmMode,
            }}
            onChangeOptions={(patch) => {
              setUrgentOptions((prev) => {
                const next = { ...prev, ...patch };
                if (typeof patch.calmMode === 'boolean') {
                  setReducedMotionSim(patch.calmMode);
                }
                return next;
              });
            }}
            soundEnabled={urgentSoundEnabled}
            audioCycleStartPerfMs={audioCycleStartPerfMs}
            onToggleSound={() => {
              const next = !urgentSoundEnabled;
              setUrgentSoundEnabled(next);
              if (!next) {
                stopAlertSound();
                setAudioCycleStartPerfMs(0);
              } else {
                playAlertSound({
                  soundIndex: urgentOptions.soundIndex,
                  repeat: urgentOptions.soundRepeat,
                  onCycleStart: (ts) => setAudioCycleStartPerfMs(ts),
                });
              }
            }}
            onPreviewSound={(target, soundIndex, repeat) => {
              if (target === 'urgent') {
                setUrgentSoundEnabled(true);
                const fallbackPrice = evaluatedScreen.priceEval.primaryPrice ?? 36800;
                const fallbackType =
                  evaluatedScreen.quickTypeInfo.displayLabel &&
                  evaluatedScreen.quickTypeInfo.displayLabel !== '퀵 유형 미감지'
                    ? evaluatedScreen.quickTypeInfo.displayLabel
                    : '퀵 · 급송 · 소형';
                const freshBanner: CyberSpecBanner = {
                  id: `urgent_snd_${Date.now()}`,
                  orderId: `Q-${Math.random().toString(16).slice(2, 6).toUpperCase()}`,
                  kind: 'URGENT',
                  priceWon: fallbackPrice,
                  typeCargoLine: fallbackType,
                  metaPrefix: 'SRC',
                  metaText: '수락버튼 단가 · 퀵+급송+소형+수락',
                  confidenceScore: 96,
                  confidenceGrade: '인식',
                  dlBoostPoints: dlSnapshot.lastBoostPoints,
                };
                setSpecBanners((prev) => [freshBanner, ...prev.filter((b) => b.kind !== 'URGENT')]);
                launchUrgentVisualLifecycle(
                  urgentOptions.displaySeconds,
                  false,
                  reducedMotionSim || urgentOptions.calmMode,
                  {
                    isMultiOrder: false,
                    targetOrderId: freshBanner.orderId,
                    acceptVisible: true,
                  }
                );
                playAlertSound({
                  soundIndex,
                  repeat,
                  onCycleStart: (ts) => setAudioCycleStartPerfMs(ts),
                });
              } else {
                setCheckSoundEnabled(true);
                const confirmPrice = evaluatedScreen.priceEval.primaryPrice ?? 36800;
                const confirmBanner: CyberSpecBanner = {
                  id: `confirm_snd_${Date.now()}`,
                  orderId: `C-${Math.random().toString(16).slice(2, 6).toUpperCase()}`,
                  kind: 'CONFIRM',
                  priceWon: confirmPrice,
                  typeCargoLine: '급송 · 소형',
                  metaPrefix: 'MATCH',
                  metaText: '검색어 4개 일치 · 수락 버튼 확인',
                  confidenceScore: 96,
                  confidenceGrade: '인식',
                };
                setSpecBanners((prev) => [...prev.filter((b) => b.kind !== 'CONFIRM'), confirmBanner]);
                playAlertSound({
                  soundIndex,
                  repeat,
                });
              }
            }}
            urgentActive={specBanners.some((b) => b.kind === 'URGENT')}
            idleSuppressRemainingSec={idleSuppressRemainingSec}
            reAlertBlockedMsg={reAlertBlockedMsg}
            onTestReAlertSameOrder={() => {
              const isActive = specBanners.some((b) => b.kind === 'URGENT');
              if (!isActive && idleSuppressRemainingSec > 0) {
                const msg = `차단됨 · 같은 오더 재알림까지 ${idleSuppressRemainingSec}초`;
                setReAlertBlockedMsg(msg);
                appendLog(msg, 'info');
                return;
              }
              setReAlertBlockedMsg(null);
              const fallbackPrice = evaluatedScreen.priceEval.primaryPrice ?? 36800;
              const freshBanner: CyberSpecBanner = {
                id: `urgent_re_${Date.now()}`,
                orderId: `Q-${Math.random().toString(16).slice(2, 6).toUpperCase()}`,
                kind: 'URGENT',
                priceWon: fallbackPrice,
                typeCargoLine: '퀵 · 급송 · 소형',
                metaPrefix: 'SRC',
                metaText: '수락버튼 단가 · 퀵+급송+소형+수락',
                confidenceScore: 96,
                confidenceGrade: '인식',
                dlBoostPoints: dlSnapshot.lastBoostPoints,
              };
              setSpecBanners((prev) => [freshBanner, ...prev.filter((b) => b.kind !== 'URGENT')]);
              launchUrgentVisualLifecycle(
                urgentOptions.displaySeconds,
                urgentOptions.introEnabled,
                reducedMotionSim || urgentOptions.calmMode,
                {
                  isMultiOrder: false,
                  targetOrderId: freshBanner.orderId,
                  acceptVisible: true,
                }
              );
              if (urgentSoundEnabled && canEmitUrgentWithFloodGuard('수동 재알림 테스트')) {
                const delay =
                  !(autoTouchEnabled && accessibilityConnected && isTargetAppAllowedNow) &&
                  urgentOptions.introEnabled &&
                  !(reducedMotionSim || urgentOptions.calmMode)
                    ? 1700
                    : 0;
                const tid = window.setTimeout(() => {
                  playAlertSound({
                    soundIndex: urgentOptions.soundIndex,
                    repeat: urgentOptions.soundRepeat,
                    onCycleStart: (ts) => setAudioCycleStartPerfMs(ts),
                  });
                }, delay);
                urgentLifecycleTimersRef.current.push(tid);
              }
            }}
            onTestMultiUrgent={() => {
              setReAlertBlockedMsg(null);
              const now = Date.now();
              const durMs = urgentOptions.displaySeconds * 1000;
              const multiSamples: Array<{ price: number; cargo: string; meta: string; delayMs: number }> = [
                { price: 42500, cargo: '급송 · 소형', meta: '수락버튼 단가 · 고액 1순위', delayMs: 0 },
                { price: 36800, cargo: '일반 퀵 · 소형', meta: '수락버튼 단가 · 고액 2순위', delayMs: 2200 },
                { price: 24000, cargo: '예약 · 초소형', meta: '수락버튼 단가 · 고액 3순위', delayMs: 4400 },
              ];
              const banners: CyberSpecBanner[] = multiSamples.map((s, idx) => {
                const startAt = now + s.delayMs;
                return {
                  id: `urgent_multi_${now}_${idx}`,
                  orderId: `QM-${idx + 1}-${s.price}`,
                  kind: 'URGENT',
                  priceWon: s.price,
                  typeCargoLine: s.cargo,
                  metaPrefix: 'SRC',
                  metaText: s.meta,
                  confidenceScore: 96,
                  confidenceGrade: '인식',
                  dlBoostPoints: dlSnapshot.lastBoostPoints,
                  startedAtMs: startAt,
                  expiresAtMs: startAt + durMs,
                };
              });
              setSpecBanners((prev) => [...banners, ...prev.filter((b) => b.kind !== 'URGENT')]);
              launchUrgentVisualLifecycle(
                urgentOptions.displaySeconds,
                false,
                reducedMotionSim || urgentOptions.calmMode,
                {
                  isMultiOrder: true,
                  targetOrderId: banners[0].orderId,
                  acceptVisible: true,
                }
              );
              appendLog(
                `🚨 [다중 긴급 3건 테스트] 42,500원 → 36,800원 → 24,000원 고액순 · 7초 순환 · ${urgentOptions.displaySeconds}초 후 순차 종료`,
                'detect'
              );
              if (
                urgentSoundEnabled &&
                canEmitUrgentWithFloodGuard('다중 긴급 3건 테스트') &&
                canEmitWithCategoryCooldown('URGENT', '다중 긴급 3건 테스트')
              ) {
                recordCategoryRing('URGENT');
                playAlertSound({
                  soundIndex: urgentOptions.soundIndex,
                  repeat: urgentOptions.soundRepeat,
                  onCycleStart: (ts) => setAudioCycleStartPerfMs(ts),
                });
              }
            }}
            onRefireUrgent={() => {
              setReAlertBlockedMsg(null);
              const activeUrgent = specBanners.find((b) => b.kind === 'URGENT');
              const fallbackPrice = evaluatedScreen.priceEval.primaryPrice ?? 36800;
              const fallbackType =
                evaluatedScreen.quickTypeInfo.displayLabel &&
                evaluatedScreen.quickTypeInfo.displayLabel !== '퀵 유형 미감지'
                  ? evaluatedScreen.quickTypeInfo.displayLabel
                  : '급송 · 소형';
              const targetPrice = activeUrgent?.priceWon ?? fallbackPrice;
              const dlInput = {
                appPackage: simulatedActiveApp,
                quickTypeLabel: fallbackType,
                cargoLabel: evaluatedScreen.matchedCargo.join('·') || '소형',
                priceWon: targetPrice,
                priceSourceLabel: evaluatedScreen.priceEval.primarySourceLabel || '수락버튼 단가',
                hasLiteralQuickBadge: true,
                buttonVerified: true,
                isSingleOrderScreen: true,
                hasCrossContamination: false,
                consecutiveFrames: 2,
                isOcrSource: true,
              };
              let dlBoost = 0;
              let dlScore = 96;
              if (urgentOptions.autoCaptureLearningEnabled) {
                const learned = webDeepLearningEngine.captureAndLearnUrgentOrder({
                  fingerprint: `manual_${scenario.id}_${targetPrice}_${Date.now()}`,
                  category: 'URGENT',
                  input: dlInput,
                  routeHint: scenario.ocrLines.slice(0, 2).join(' → '),
                  timestamp: nowTimeString(),
                  saveToGallery: urgentOptions.autoCaptureGalleryEnabled,
                  outcomeReason: '수동 긴급 경보 발령',
                });
                setDlSnapshot(learned.snapshot);
                dlBoost = learned.prediction.confidenceDeltaPoints;
                dlScore = learned.prediction.calibratedScore;
                appendLog(
                  `📸 [DL 자동캡처·학습] 긴급 경보 발령 + 1장 ${urgentOptions.autoCaptureGalleryEnabled ? '갤러리 저장' : '내부 저장'} 완료 (누적 ${learned.snapshot.totalLifetimeCaptured}장 · 정확도 ${learned.snapshot.estimatedAccuracyPct}%)`,
                  'detect'
                );
              }
              const now = Date.now();
              const freshBanner: CyberSpecBanner = {
                id: `urgent_manual_${now}`,
                orderId: `Q-${Math.random().toString(16).slice(2, 6).toUpperCase()}`,
                kind: 'URGENT',
                priceWon: targetPrice,
                typeCargoLine: activeUrgent?.typeCargoLine ?? fallbackType,
                metaPrefix: 'SRC',
                metaText: activeUrgent?.metaText ?? '수락버튼 단가 · 퀵+급송+소형+수락',
                confidenceScore: dlScore,
                confidenceGrade: dlScore >= 85 ? '인식' : dlScore >= 60 ? '중간' : '낮음',
                dlBoostPoints: dlBoost,
                startedAtMs: now,
                expiresAtMs: now + urgentOptions.displaySeconds * 1000,
              };
              setSpecBanners((prev) => [freshBanner, ...prev.filter((b) => b.kind !== 'URGENT')]);
              launchUrgentVisualLifecycle(
                urgentOptions.displaySeconds,
                urgentOptions.introEnabled,
                reducedMotionSim || urgentOptions.calmMode,
                {
                  isMultiOrder: false,
                  targetOrderId: freshBanner.orderId,
                  acceptVisible: true,
                }
              );
              if (
                urgentSoundEnabled &&
                canEmitUrgentWithFloodGuard('수동 긴급 경보 발령') &&
                canEmitWithCategoryCooldown('URGENT', '수동 긴급 경보 발령')
              ) {
                const delay =
                  !(autoTouchEnabled && accessibilityConnected && isTargetAppAllowedNow) &&
                  urgentOptions.introEnabled &&
                  !(reducedMotionSim || urgentOptions.calmMode)
                    ? 1700
                    : 0;
                const tid = window.setTimeout(() => {
                  recordCategoryRing('URGENT');
                  playAlertSound({
                    soundIndex: urgentOptions.soundIndex,
                    repeat: urgentOptions.soundRepeat,
                    onCycleStart: (ts) => setAudioCycleStartPerfMs(ts),
                  });
                }, delay);
                urgentLifecycleTimersRef.current.push(tid);
              }
            }}
            onRandomizePrice={() => {
              const pool = [36800, 41200, 58500, 12400, 9800];
              const nextPrice = pool[Math.floor(Math.random() * pool.length)] + Math.floor(Math.random() * 9) * 100;
              setSpecBanners((prev) => {
                const hasUrg = prev.some((b) => b.kind === 'URGENT');
                if (!hasUrg) {
                  return [
                    {
                      id: `urgent_price_${Date.now()}`,
                      orderId: `Q-${Math.random().toString(16).slice(2, 6).toUpperCase()}`,
                      kind: 'URGENT',
                      priceWon: nextPrice,
                      typeCargoLine: '퀵 · 급송 · 소형',
                      metaPrefix: 'SRC',
                      metaText: '수락버튼 단가 · 금액 갱신',
                      confidenceScore: 96,
                      confidenceGrade: '인식',
                      dlBoostPoints: dlSnapshot.lastBoostPoints,
                    },
                    ...prev,
                  ];
                }
                return prev.map((b) => (b.kind === 'URGENT' ? { ...b, priceWon: nextPrice } : b));
              });
              setUrgentTriggerKey((k) => k + 1);
            }}
            onDismissUrgent={() => dismissUrgentBannersNow(true)}
            dlSnapshot={dlSnapshot}
            analyticsRecords={sampleRecords}
            onManualCaptureCurrentOrder={() => {
              const price = evaluatedScreen.priceEval.primaryPrice ?? 13200;
              const qtLabel =
                evaluatedScreen.quickTypeInfo.displayLabel &&
                evaluatedScreen.quickTypeInfo.displayLabel !== '퀵 유형 미감지'
                  ? evaluatedScreen.quickTypeInfo.displayLabel
                  : '퀵 급송';
              const activeCategory: OrderClassCategory = alertEvaluations.urgent.eligible
                ? 'URGENT'
                : alertEvaluations.smallPrice.eligible
                  ? 'MICRO'
                  : alertEvaluations.check.eligible
                    ? 'CONFIRM'
                    : 'UNVERIFIED';
              const saveToGallery = urgentOptions.autoCaptureGalleryEnabled;
              const learned = webDeepLearningEngine.captureAndLearnUrgentOrder({
                fingerprint: `snap_${scenario.id}_${price}_${Date.now()}`,
                category: activeCategory,
                input: {
                  appPackage: simulatedActiveApp,
                  quickTypeLabel: qtLabel,
                  cargoLabel: evaluatedScreen.matchedCargo.join('·') || '소형',
                  priceWon: price,
                  priceSourceLabel: evaluatedScreen.priceEval.primarySourceLabel || '수락버튼 단가',
                  hasLiteralQuickBadge: !evaluatedScreen.quickTypeInfo.isNonQuickService,
                  buttonVerified: effectiveHasAcceptButton,
                  isSingleOrderScreen: true,
                  hasCrossContamination: false,
                  consecutiveFrames: 2,
                  isOcrSource: true,
                },
                routeHint: scenario.ocrLines.slice(0, 2).join(' → '),
                timestamp: nowTimeString(),
                saveToGallery,
                outcomeReason: `수동 캡처 (${activeCategory})`,
              });
              setDlSnapshot(learned.snapshot);
              appendLog(
                `🧠 [DL 수동캡처·학습] ${qtLabel} ${price.toLocaleString('ko-KR')}원 ${saveToGallery ? '갤러리 저장' : '내부 저장'} 완료 (누적 ${learned.snapshot.totalLifetimeCaptured}장 · 정확도 ${learned.snapshot.estimatedAccuracyPct}% · 보정 ${learned.snapshot.lastBoostPoints >= 0 ? '+' : ''}${learned.snapshot.lastBoostPoints}p)`,
                'info'
              );
            }}
            onDownloadAnalyticsJson={() => {
              const json = webDeepLearningEngine.buildAnalyticsReportJson(sampleRecords, APP_VERSION);
              const stamp = new Date().toISOString().replace(/[-:T]/g, '').slice(0, 14);
              triggerTextDownload(json, `quickcall_analytics_v${APP_VERSION}_${stamp}.json`, 'application/json;charset=utf-8');
              appendLog(`📥 [분석 JSON 다운로드] 누적 캡처 ${dlSnapshot.totalLifetimeCaptured}건 + 판정로그 ${sampleRecords.length}건 저장`, 'info');
            }}
            onDownloadAnalyticsCsv={() => {
              const csv = webDeepLearningEngine.buildAnalyticsReportCsv(sampleRecords);
              const stamp = new Date().toISOString().replace(/[-:T]/g, '').slice(0, 14);
              triggerTextDownload(csv, `quickcall_analytics_v${APP_VERSION}_${stamp}.csv`, 'text/csv;charset=utf-8');
              appendLog(`📊 [엑셀 CSV 다운로드] 누적 캡처 ${dlSnapshot.totalLifetimeCaptured}건 + 판정로그 ${sampleRecords.length}건 저장`, 'info');
            }}
            onFeedbackSample={(sampleId, isTruePositive) => {
              const nextSnap = webDeepLearningEngine.applyFeedback(sampleId, isTruePositive);
              setDlSnapshot(nextSnap);
              appendLog(
                `🧠 [DL 피드백 재학습] ${isTruePositive ? '정확함(양성)' : '오탐(음성)'} 반영 → 모델 정확도 ${nextSnap.estimatedAccuracyPct}%`,
                'info'
              );
            }}
            onResetDl={() => {
              dlCapturedFingerprintsRef.current.clear();
              alertedSessionKeysRef.current.clear();
              const nextSnap = webDeepLearningEngine.reset();
              setDlSnapshot(nextSnap);
              setSampleRecords([]);
              try {
                window.localStorage.removeItem('quickcall_analytics_samples_v2');
              } catch {
                // ignore
              }
              appendLog('🧠 온디바이스 딥러닝 가중치·캡처 기록·누적 판정/걸러짐 분석 로그가 초기화되었습니다. (실제 휴대폰 갤러리 원본은 안전하게 보존)', 'info');
            }}
          />
          </div>

          {/* 페이지 4 하단: 알림 필터 게이트 v1.0 · 사이버펑크 HUD & 온디바이스 표본 로그 검증 */}
          <div className={controllerPage === 'dl' ? 'rounded-lg border border-slate-800 bg-[#05080D] text-slate-100 p-3 space-y-2.5' : 'hidden'}>
            <div className="flex flex-wrap items-start justify-between gap-2">
              <div className="min-w-0 flex-1">
                <div className="font-hud-mono text-[11px] font-bold tracking-wider text-[#22D3EE]">
                  FILTER GATE v1.0 // HUD &amp; SAMPLE LOGGER
                </div>
                <p className="text-[11px] text-slate-400">
                  긴급은 F1·F3·F5 차단 제외 · 확인/소액 신뢰도·폭주·F4 우선권 검증
                </p>
              </div>
              <button
                type="button"
                onClick={() => setReducedMotionSim((v) => !v)}
                className={`px-2.5 py-1 text-[10.5px] font-hud-mono border whitespace-nowrap shrink-0 ${
                  reducedMotionSim
                    ? 'border-amber-400 text-amber-300 bg-amber-400/10'
                    : 'border-slate-700 text-slate-300 bg-slate-900'
                }`}
              >
                {reducedMotionSim ? 'REDUCED MOTION ON' : 'MOTION ON'}
              </button>
            </div>

            <div className="flex flex-wrap items-center gap-1.5">
              <span className="text-[11px] text-slate-400 mr-1">F1 신뢰도 테스트:</span>
              {(
                [
                  { id: 'auto', label: '자동 산출' },
                  { id: 'high', label: '높음 (92%)' },
                  { id: 'mid', label: '중간 (72%·진동)' },
                  { id: 'low', label: '낮음 (52%·불확실)' },
                ] as const
              ).map((opt) => (
                <button
                  key={opt.id}
                  type="button"
                  onClick={() => setConfidenceSimMode(opt.id)}
                  className={`px-2 py-1 text-[10.5px] font-semibold border transition-colors ${
                    confidenceSimMode === opt.id
                      ? 'border-cyan-400 bg-cyan-400/20 text-cyan-200'
                      : 'border-slate-700 bg-slate-900 text-slate-300 hover:border-slate-500'
                  }`}
                >
                  {opt.label}
                </button>
              ))}
              <button
                type="button"
                onClick={() => setBurstModeSim((v) => !v)}
                className={`px-2 py-1 text-[10.5px] font-semibold border transition-colors ${
                  burstModeSim
                    ? 'border-emerald-400 bg-emerald-400/20 text-emerald-200'
                    : 'border-slate-700 bg-slate-900 text-slate-300 hover:border-slate-500'
                }`}
              >
                {burstModeSim ? 'F3 폭주 요약 ON' : 'F3 폭주 요약 OFF'}
              </button>
            </div>

            <div className="pt-2 border-t border-slate-800 flex flex-col sm:flex-row sm:items-center sm:justify-between gap-2 text-[11px]">
              <span className="font-hud-mono text-slate-300">
                표본 로그 {sampleRecords.length}/50건 ({sampleRecords.length >= 50 ? '임계치 제안 가능 · 자동 적용 안 함' : '30일 온디바이스 보존'})
              </span>
              <div className="flex items-center gap-1.5 shrink-0">
                <button
                  type="button"
                  onClick={() => {
                    const json = webDeepLearningEngine.buildAnalyticsReportJson(sampleRecords, APP_VERSION);
                    const stamp = new Date().toISOString().replace(/[-:T]/g, '').slice(0, 14);
                    triggerTextDownload(json, `quickcall_analytics_v${APP_VERSION}_${stamp}.json`, 'application/json;charset=utf-8');
                  }}
                  disabled={sampleRecords.length === 0 && dlSnapshot.totalLifetimeCaptured === 0}
                  className="px-2.5 py-1 border border-cyan-500/60 text-cyan-300 disabled:opacity-40 text-[10.5px] font-hud-mono whitespace-nowrap"
                >
                  JSON 내보내기
                </button>
                <button
                  type="button"
                  onClick={() => {
                    setSampleRecords([]);
                    try {
                      window.localStorage.removeItem('quickcall_analytics_samples_v2');
                    } catch {
                      // ignore
                    }
                  }}
                  disabled={sampleRecords.length === 0}
                  className="px-2.5 py-1 border border-slate-700 text-slate-400 disabled:opacity-40 text-[10.5px] font-hud-mono whitespace-nowrap"
                >
                  로그 초기화
                </button>
              </div>
            </div>
          </div>

          {/* 페이지 5: 감지 기록 및 오류 로그 */}
          <div className={controllerPage === 'logs' ? 'space-y-2' : 'hidden'}>
            <div className="flex items-center justify-between">
              <span className="text-xs font-semibold text-slate-700">감지 기록 및 오류 로그</span>
              <button
                type="button"
                onClick={() => setLogs([])}
                className="flex items-center gap-1 text-xs text-slate-500 hover:text-slate-800 whitespace-nowrap"
              >
                <Trash2 className="w-3 h-3" />
                비우기
              </button>
            </div>
            <div className="max-h-[420px] min-h-[200px] overflow-y-auto bg-slate-50 border border-slate-200 rounded-lg p-2.5 space-y-1.5 font-mono text-[11px] tabular-nums">
              {logs.length === 0 ? (
                <div className="text-slate-400">감지 기록이 없습니다.</div>
              ) : (
                logs.map((entry) => (
                  <div
                    key={entry.id}
                    className={
                      entry.kind === 'error'
                        ? 'text-red-700'
                        : entry.kind === 'click'
                          ? 'text-emerald-700 font-semibold'
                          : entry.kind === 'detect'
                            ? 'text-blue-800'
                            : 'text-slate-600'
                    }
                  >
                    <span className="text-slate-400 mr-1.5">{entry.time}</span>
                    {entry.message}
                  </div>
                ))
              )}
            </div>
          </div>
        </section>
      </div>
    </div>
  );
}
