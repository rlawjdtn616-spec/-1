import React, { useEffect, useRef, useState } from 'react';
import {
  Brain,
  Camera,
  Check,
  Download,
  RefreshCw,
  RotateCcw,
  ShieldAlert,
  Sparkles,
  ThumbsDown,
  ThumbsUp,
  Volume2,
  VolumeX,
  X,
} from 'lucide-react';
import {
  ALERT_AUDIO_SYNC_MODES,
  ALERT_CELL_FILL_MODES,
  ALERT_CENTER_SOUNDS,
  ALERT_COOLDOWN_OPTIONS,
  ALERT_CUSTOM_COLOR_SWATCHES,
  ALERT_DISPLAY_DURATION_OPTIONS,
  ALERT_DOT_COLORS,
  ALERT_DOT_MATRIX_MODES,
  ALERT_FLASH_LEVELS,
  ALERT_FRAME_COLORS,
  ALERT_FRAME_MODES,
  ALERT_FRAME_PATTERNS,
  ALERT_LED_COLORS,
  ALERT_LED_EMISSIONS,
  ALERT_LED_LENS_STYLES,
  ALERT_LED_PATTERNS,
  ALERT_LENS_COLORS,
  ALERT_LENS_STROBE_MODES,
  ALERT_MODULE_COLOR_FLOWS,
  ALERT_MODULE_COLOR_PRESETS,
  ALERT_REPEAT_OPTIONS,
  ALERT_SOUND_CATEGORIES,
  ALERT_STROBE_SPEEDS,
  ALERT_TRIANGLE_MODES,
} from '../data/alertCenterSounds';
import { sampleTrackBeat, sampleTrackFrame } from '../utils/alertCenterAudio';
import {
  AnalyticsSampleRecord,
  computeClassificationSummary,
  DeepLearningSnapshot,
  getCategoryLabelKo,
  getOutputModeLabelKo,
  getReasonLabelKo,
  isFilteredRecord,
} from '../utils/orderDeepLearningEngine';
import type { ConfidenceGradeKo } from './CyberpunkBannerStack';

export type UrgentAlertStyleId = 'PREMIUM_HUD' | 'RED_ALERT_CARD';
export type LedPatternId = (typeof ALERT_LED_PATTERNS)[number]['id'];
export type LedColorId = (typeof ALERT_LED_COLORS)[number]['id'];
export type LedEmissionId = (typeof ALERT_LED_EMISSIONS)[number]['id'];
export type LedLensStyleId = (typeof ALERT_LED_LENS_STYLES)[number]['id'];
export type TriangleModeId = (typeof ALERT_TRIANGLE_MODES)[number]['id'];
export type StrobeSpeedId = (typeof ALERT_STROBE_SPEEDS)[number]['id'];
export type LensStrobeModeId = (typeof ALERT_LENS_STROBE_MODES)[number]['id'];
export type LensColorId = (typeof ALERT_LENS_COLORS)[number]['id'];
export type DotMatrixModeId = (typeof ALERT_DOT_MATRIX_MODES)[number]['id'];
export type CellFillModeId = (typeof ALERT_CELL_FILL_MODES)[number]['id'];
export type ModuleColorFlowId = (typeof ALERT_MODULE_COLOR_FLOWS)[number]['id'];
export type FrameModeId = (typeof ALERT_FRAME_MODES)[number]['id'];
export type FramePatternId = (typeof ALERT_FRAME_PATTERNS)[number]['id'];
export type FrameColorId = (typeof ALERT_FRAME_COLORS)[number]['id'];
export type DotColorId = (typeof ALERT_DOT_COLORS)[number]['id'];
export type AudioSyncModeId = (typeof ALERT_AUDIO_SYNC_MODES)[number]['id'];
export type FlashLevelId = (typeof ALERT_FLASH_LEVELS)[number]['id'];
export type RepeatCount = (typeof ALERT_REPEAT_OPTIONS)[number]['value'];
export type AlertDisplaySec = (typeof ALERT_DISPLAY_DURATION_OPTIONS)[number];
export type AlertCooldownSec = (typeof ALERT_COOLDOWN_OPTIONS)[number];

export interface UrgentAlertOptions {
  style: UrgentAlertStyleId;
  introEnabled: boolean;
  screenBandEnabled: boolean;
  bandGlow: number; // 0.2 .. 1.0
  displaySeconds: AlertDisplaySec;
  keepBannerAfterAccept: boolean;
  calmMode: boolean;
  autoCaptureLearningEnabled: boolean;
  autoCaptureGalleryEnabled: boolean;
  ledPattern: LedPatternId;
  ledColor: LedColorId;
  ledCustomColor: string; // 직접 단색 선택 HEX
  ledEmission: LedEmissionId; // 표준/강한 발산/레이저 빔/로컬라이저 폭발
  ledLensEnabled: boolean; // 광학 모듈 렌즈 표시 켜기/끄기
  ledLensStyle: LedLensStyleId; // 8종 전문 광학 모듈 렌즈 형태
  ledHazardStripe: boolean; // 빗금 경고무늬 켜기/끄기
  ledTriangleMode: TriangleModeId; // 삼각형 섬광 색변환/모듈 색연동/고대비 블랙/화이트 고정
  ledLensStrobe: LensStrobeModeId; // 광학 모듈 렌즈 점멸 방식
  ledLensColor: LensColorId; // 광학 모듈 렌즈 독립 색상
  ledLensCustomColor: string; // 렌즈 직접 지정 HEX
  ledDotMatrix: DotMatrixModeId; // 네모박스 안 원형 알갱이 전체 발광 모드
  ledCellFillMode: CellFillModeId; // 네모칸 내부 통합 발광 모드 (패턴색/알갱이색/자동색전환/끔)
  ledModuleMask: boolean[]; // 8모듈 개별 ON/OFF 선택 (길이 8)
  ledModuleColors: Array<string | null>; // 8모듈 개별 지정 색상 (null = 패턴 기본)
  ledModuleColorFlow: ModuleColorFlowId; // 8모듈 색상 순차 회전/교차/왕복/자동 색순환
  ledFrameMode: FrameModeId; // 하우징 외곽 + 7격벽 발광 모드 (끔/동시/프레임만/백색4x3)
  ledFramePattern: FramePatternId; // 하우징 프레임 전용 12종 발광 패턴
  ledFrameColor: FrameColorId; // 하우징 프레임 색상
  ledFrameCustomColor: string; // 하우징 프레임 직접 지정 HEX
  ledFrameIntensityPercent: number; // 50 .. 200 (프레임 발광 강도 %)
  ledDotColor: DotColorId; // 원형 LED 알갱이 색상
  ledDotCustomColor: string; // 원형 LED 알갱이 직접 지정 HEX
  ledDotIntensityPercent: number; // 50 .. 200 (알갱이 레이저 광도 %)
  ledDotPulseSpeedMs: number; // 200 .. 2000 (빛 펄스 속도 ms)
  ledDotPulseDepthPercent: number; // 0 .. 100 (빛 펄스 깊이 %)
  ledAudioSync: AudioSyncModeId; // 알림음 박자 연동 모드
  ledBrightnessNit: number; // 100 .. 3000
  ledGlowPercent: number; // 0 .. 200 (탐조등 발산 강도 %)
  ledCrossFlarePercent: number; // 0 .. 200 (각 모듈 중앙 십자가 후광 밝기 %)
  ledSaturationPercent: number; // 100 .. 200 (채도 보정 %)
  ledStrobeSpeed: StrobeSpeedId; // 느림/표준/긴급/초긴급
  flashLevel: FlashLevelId;
  soundIndex: number; // 0 .. 39 (긴급 경보음)
  soundRepeat: RepeatCount; // 1,2,3,5,10,0(연속)
  confirmSoundIndex: number; // 0 .. 39 (확인 경보음)
  confirmSoundRepeat: RepeatCount;
  cooldownSeconds: AlertCooldownSec;
}

export function formatUrgentDurationLabel(sec: number): string {
  if (sec >= 60 && sec % 60 === 0) return `${sec / 60}분`;
  return `${sec}초`;
}

export function computePriceDigitScale(priceWon: number | null): number {
  const digits = Math.max(0, Math.floor(priceWon ?? 0)).toString().length;
  if (digits >= 7) return 0.78;
  if (digits === 6) return 0.88;
  return 1.0;
}

function getLedPalette(
  colorId: LedColorId,
  customColor: string = '#ff1428'
): readonly [string, string, string, string] {
  if (colorId === 'custom') {
    const safeHex = /^#[0-9a-fA-F]{6}$/.test(customColor) ? customColor : '#ff1428';
    return [safeHex, safeHex, safeHex, safeHex];
  }
  const found = ALERT_LED_COLORS.find((c) => c.id === colorId) ?? ALERT_LED_COLORS[0];
  return found.palette;
}

function getEightModuleBaseColors(colorId: LedColorId, customColor: string = '#ff1428'): string[] {
  if (colorId === 'aurora') {
    return ['#ff1428', '#ff6a00', '#ffc400', '#00e676', '#00f0ff', '#1f7bff', '#b042ff', '#ff2a85'];
  }
  if (colorId === 'police_tri') {
    return ['#ff1428', '#ff1428', '#ff1428', '#ffffff', '#ffffff', '#1f7bff', '#1f7bff', '#1f7bff'];
  }
  if (colorId === 'rb') {
    return ['#ff1428', '#ff1428', '#ff1428', '#ff1428', '#1f7bff', '#1f7bff', '#1f7bff', '#1f7bff'];
  }
  const pal = getLedPalette(colorId, customColor);
  return [0, 1, 2, 3, 4, 5, 6, 7].map((i) => pal[i % 4]);
}

function getStrobeSpeedSec(speedId: StrobeSpeedId = 'normal'): number {
  return ALERT_STROBE_SPEEDS.find((s) => s.id === speedId)?.sec ?? 1.1;
}

function isYellowHex(hex: string): boolean {
  const m = /^#?([0-9a-f]{6})$/i.exec((hex || '').trim());
  if (!m) return false;
  const n = parseInt(m[1], 16);
  const r = (n >> 16) & 255;
  const g = (n >> 8) & 255;
  const b = n & 255;
  return r >= 190 && g >= 140 && b <= 125;
}

function getLedDelaySec(pattern: LedPatternId, idx: number, speedSec: number): number {
  const distCenter = Math.abs(idx - 3.5);
  if (pattern === 'lr') return idx < 4 ? 0 : -(speedSec * 1.4);
  if (pattern === 'run') return idx * (speedSec * 0.1) - speedSec;
  if (pattern === 'loc') return distCenter * (speedSec * 0.125) - speedSec;
  if (pattern === 'inward') return (3.5 - distCenter) * (speedSec * 0.13) - speedSec;
  if (pattern === 'center_pop') return distCenter * (speedSec * 0.085) - speedSec;
  if (pattern === 'tactical') return idx % 2 === 0 ? 0 : -(speedSec * 0.425);
  if (pattern === 'wave_alt') return idx % 2 === 0 ? 0 : -(speedSec * 0.36);
  if (pattern === 'laser') return idx * (speedSec * 0.07) - speedSec;
  if (
    pattern === 'steady_all' ||
    pattern === 'pingpong' ||
    pattern === 'police' ||
    pattern === 'police_chase' ||
    pattern === 'police_alt' ||
    pattern === 'quad_slam' ||
    pattern === 'split_dbl' ||
    pattern === 'all' ||
    pattern === 'st'
  ) {
    return 0;
  }
  return -(idx % 4) * (speedSec * 0.7);
}

function resolveDotColorHex(dotColor: DotColorId, dotCustomColor: string): string | null {
  if (dotColor === 'auto') return null;
  if (dotColor === 'cycle') return '#ff1428';
  if (dotColor === 'custom') {
    return /^#[0-9a-fA-F]{6}$/.test(dotCustomColor) ? dotCustomColor : '#ffffff';
  }
  return ALERT_DOT_COLORS.find((c) => c.id === dotColor)?.hex || '#ffffff';
}

function isSafeHex(hex: string | null | undefined): hex is string {
  return typeof hex === 'string' && /^#[0-9a-fA-F]{6}$/.test(hex);
}

function getEmissionBase(emission: LedEmissionId): number {
  if (emission === 'localizer') return 1.35;
  if (emission === 'laser') return 1.15;
  if (emission === 'bloom') return 1.0;
  return 0.6;
}

export const buildAlertCenterCssVars = (options: UrgentAlertOptions): React.CSSProperties => {
  const palette = getLedPalette(options.ledColor, options.ledCustomColor);
  const k = Math.max(0.03, Math.min(1, options.ledBrightnessNit / 3000));
  const g = (0.4 + 1.8 * k).toFixed(2);
  const glowFactor = Math.max(0, Math.min(2, (options.ledGlowPercent ?? 130) / 100));
  const flareFactor = Math.max(0, Math.min(2, (options.ledCrossFlarePercent ?? 100) / 100));
  const frameInt = Math.max(0.5, Math.min(2, (options.ledFrameIntensityPercent ?? 140) / 100));
  const accent = options.ledColor === 'q' ? '#ff1428' : palette[0];
  const frameColorId = options.ledFrameColor ?? 'red';
  const frameColorEntry = ALERT_FRAME_COLORS.find((c) => c.id === frameColorId);
  const frameMainColor =
    frameColorId === 'auto'
      ? accent
      : frameColorId === 'custom'
        ? /^#[0-9a-fA-F]{6}$/.test(options.ledFrameCustomColor ?? '')
          ? options.ledFrameCustomColor
          : '#ff1428'
        : frameColorId === 'rb'
          ? '#ff1428'
          : frameColorEntry?.hex || '#ff1428';
  const frameSubColor =
    frameColorId === 'rb'
      ? '#1f7bff'
      : frameColorId === 'auto'
        ? accent
        : frameMainColor;
  const em = getEmissionBase(options.ledEmission ?? 'localizer') * glowFactor;
  const sat = Math.max(1, Math.min(2, (options.ledSaturationPercent ?? 135) / 100));
  const spd = getStrobeSpeedSec(options.ledStrobeSpeed ?? 'normal');
  const lensColorEntry = ALERT_LENS_COLORS.find((c) => c.id === options.ledLensColor);
  const lensFg =
    options.ledLensColor === 'custom'
      ? /^#[0-9a-fA-F]{6}$/.test(options.ledLensCustomColor)
        ? options.ledLensCustomColor
        : '#ffffff'
      : lensColorEntry?.hex || '#ffffff';
  const dotColorEntry = ALERT_DOT_COLORS.find((c) => c.id === options.ledDotColor);
  const dotCustomC =
    options.ledDotColor === 'custom'
      ? /^#[0-9a-fA-F]{6}$/.test(options.ledDotCustomColor)
        ? options.ledDotCustomColor
        : '#ffffff'
      : dotColorEntry?.hex || '#ffffff';
  const dotInt = Math.max(0.5, Math.min(2.0, (options.ledDotIntensityPercent ?? 130) / 100));
  const dotSpdSec = Math.max(0.2, Math.min(2, (options.ledDotPulseSpeedMs ?? 450) / 1000));
  const dotDepth = Math.max(0, Math.min(1, (options.ledDotPulseDepthPercent ?? 85) / 100));
  const dotMin = Math.max(0.05, 1 - dotDepth);
  // 복원된 선명 다이오드 광학 곡선: 모든 구간(50~200%)에서 원형 LED 알갱이 분리도와 원색 채도 보존
  const bloomNorm = Math.max(0, Math.min(1, (dotInt - 0.8) / 1.2));
  const dotBloom = Math.pow(bloomNorm, 1.1) * 0.52;
  const dotBlurPx = 0;
  return {
    ['--qac-cA' as string]: palette[0],
    ['--qac-cB' as string]: palette[1],
    ['--qac-cC' as string]: palette[2],
    ['--qac-cD' as string]: palette[3],
    ['--qac-accent' as string]: accent,
    ['--qac-frame-c' as string]: frameMainColor,
    ['--qac-frame-c2' as string]: frameSubColor,
    ['--qac-frame-int' as string]: String(frameInt.toFixed(2)),
    ['--qac-lens-fg' as string]: lensFg,
    ['--qac-dot-custom-c' as string]: dotCustomC,
    ['--qac-dot-c' as string]: options.ledDotColor === 'auto' ? undefined : dotCustomC,
    ['--qac-dot-int' as string]: String(dotInt.toFixed(2)),
    ['--qac-dot-spd' as string]: `${dotSpdSec.toFixed(2)}s`,
    ['--qac-dot-min' as string]: String(dotMin.toFixed(2)),
    ['--qac-dot-bloom' as string]: String(dotBloom.toFixed(3)),
    ['--qac-dot-blur' as string]: `${dotBlurPx.toFixed(2)}px`,
    ['--qac-core-op' as string]: String(Math.min(0.75, 0.28 + dotInt * 0.2).toFixed(2)),
    ['--qac-k' as string]: String(k.toFixed(3)),
    ['--qac-g' as string]: g,
    ['--qac-em' as string]: String(em.toFixed(2)),
    ['--qac-sat' as string]: String(sat.toFixed(2)),
    ['--qac-spd' as string]: `${spd.toFixed(2)}s`,
    ['--qac-glow' as string]: String(options.bandGlow),
    ['--qc-glow' as string]: String(options.bandGlow),
    ['--qac-flare' as string]: String(flareFactor.toFixed(2)),
  };
};

export const SirenSvg: React.FC<{ className?: string; amberRays?: boolean }> = ({
  className = 'w-6 h-6',
  amberRays = false,
}) => (
  <svg viewBox="0 0 100 90" className={className} aria-hidden="true">
    <path
      d="M24 66V40a26 26 0 0 1 52 0v26z"
      fill={amberRays ? '#ff2d46' : '#ff3b4e'}
      stroke={amberRays ? '#ffb3bd' : 'none'}
      strokeWidth={amberRays ? 3 : 0}
    />
    <path
      d="M35 58V41a15 15 0 0 1 12-14"
      fill="none"
      stroke="#ffffff"
      strokeWidth="6"
      strokeLinecap="round"
    />
    <path d="M14 68h72l6 16H8z" fill="#dce6f5" />
    <path
      d="M50 10V1M24 20l-8-8M76 20l8-8M13 42H2M87 42h11"
      stroke={amberRays ? '#ffc22e' : '#ff9aa3'}
      strokeWidth={amberRays ? 5 : 6}
      strokeLinecap="round"
    />
  </svg>
);

/**
 * 글자 해독 연출 텍스트 컴포넌트 (인트로용)
 */
const DecodeText: React.FC<{ text: string; durationMs?: number; triggerKey: number }> = ({
  text,
  durationMs = 950,
  triggerKey,
}) => {
  const [rendered, setRendered] = useState(text);

  useEffect(() => {
    const pool = '01▲▼◆#%/';
    let raf = 0;
    const t0 = performance.now();
    const tick = () => {
      const p = Math.min(1, (performance.now() - t0) / durationMs);
      const locked = Math.floor(p * text.length);
      const next = [...text]
        .map((ch, idx) =>
          ch === ' ' ? ' ' : idx < locked ? ch : pool[Math.floor(Math.random() * pool.length)]
        )
        .join('');
      setRendered(next);
      if (p < 1) {
        raf = requestAnimationFrame(tick);
      }
    };
    raf = requestAnimationFrame(tick);
    return () => cancelAnimationFrame(raf);
  }, [text, durationMs, triggerKey]);

  return <>{rendered}</>;
};

/**
 * 오도미터 숫자 롤링 컴포넌트
 */
export const RollingOdometer: React.FC<{
  value: number;
  calm?: boolean;
  triggerKey: number;
}> = ({ value, calm = false, triggerKey }) => {
  const [displayed, setDisplayed] = useState<number>(calm ? value : 0);
  const [bumped, setBumped] = useState<boolean>(false);

  useEffect(() => {
    if (calm) {
      setDisplayed(value);
      setBumped(false);
      return;
    }
    setDisplayed(0);
    const t = window.setTimeout(() => {
      setDisplayed(value);
      setBumped(true);
    }, 100);
    const t2 = window.setTimeout(() => setBumped(false), 820);
    return () => {
      window.clearTimeout(t);
      window.clearTimeout(t2);
    };
  }, [value, calm, triggerKey]);

  const formatted = displayed.toLocaleString('ko-KR');
  const chars = [...formatted];
  let digitIdx = 0;

  return (
    <span className={`inline-flex items-baseline ${bumped && !calm ? 'qc-odo-bump' : ''}`}>
      {chars.map((ch, idx) => {
        if (/\d/.test(ch)) {
          const digit = Number(ch);
          const delayMs = digitIdx * 65;
          digitIdx += 1;
          return (
            <span
              key={`d-${idx}-${chars.length}`}
              className="inline-block h-[1.1em] overflow-hidden w-[0.6em] text-center align-bottom"
            >
              <span
                className="block"
                style={{
                  transform: `translateY(-${digit * 10}%)`,
                  transition: calm
                    ? 'none'
                    : `transform 0.85s cubic-bezier(.12,.8,.2,1) ${delayMs}ms`,
                }}
              >
                {[0, 1, 2, 3, 4, 5, 6, 7, 8, 9].map((k) => (
                  <i key={k} className="block not-italic h-[1.1em] leading-[1.1]">
                    {k}
                  </i>
                ))}
              </span>
            </span>
          );
        }
        return (
          <span key={`s-${idx}`} className="inline-block w-[0.28em] text-center">
            {ch}
          </span>
        );
      })}
    </span>
  );
};

function formatMmSs(sec: number): string {
  const safe = Math.max(0, sec);
  const mm = String(Math.floor(safe / 60)).padStart(2, '0');
  const ss = String(safe % 60).padStart(2, '0');
  return `${mm}:${ss}`;
}

/**
 * 실시간 경보음 파형(Canvas) + 주파수(Hz) 표시줄
 */
const LiveWaveformStrip: React.FC<{
  soundIndex: number;
  audioCycleStartPerfMs: number;
  isNarrow?: boolean;
}> = ({ soundIndex, audioCycleStartPerfMs, isNarrow = false }) => {
  const canvasRef = useRef<HTMLCanvasElement | null>(null);
  const [hzText, setHzText] = useState<string>('—');
  const sound = ALERT_CENTER_SOUNDS[soundIndex] ?? ALERT_CENTER_SOUNDS[0];

  useEffect(() => {
    let raf = 0;
    let lastUpdate = 0;
    const draw = () => {
      const now = performance.now();
      const cv = canvasRef.current;
      const frame = sampleTrackFrame(soundIndex, audioCycleStartPerfMs, now);
      if (cv) {
        const ctx = cv.getContext('2d');
        if (ctx) {
          const W = cv.width;
          const H = cv.height;
          const cyc = Math.min(14, Math.max(1.5, frame.hz / 180));
          const sp = now / 90;
          ctx.clearRect(0, 0, W, H);
          ctx.strokeStyle = frame.active && frame.amp > 0.02 ? '#ff4a5c' : '#552028';
          ctx.lineWidth = 1.6;
          ctx.shadowColor = '#ff2a3d';
          ctx.shadowBlur = frame.active ? 5 : 0;
          ctx.beginPath();
          const drawAmp = frame.active ? frame.amp : 0.04;
          for (let i = 0; i <= W; i++) {
            const y =
              H / 2 - Math.tanh(2.4 * Math.sin((i / W) * cyc * 6.283 + sp)) * drawAmp * (H / 2 - 3);
            if (i === 0) ctx.moveTo(i, y);
            else ctx.lineTo(i, y);
          }
          ctx.stroke();
        }
      }
      if (now - lastUpdate > 60) {
        lastUpdate = now;
        setHzText(frame.active && frame.hz > 0 ? frame.hz.toLocaleString('ko-KR') : '—');
      }
      raf = requestAnimationFrame(draw);
    };
    raf = requestAnimationFrame(draw);
    return () => cancelAnimationFrame(raf);
  }, [soundIndex, audioCycleStartPerfMs]);

  return (
    <div className="flex flex-wrap items-center justify-center gap-x-2 gap-y-0.5 mt-1.5 px-1.5 py-1 border-y border-[#ff2a3d]/30 bg-black/65">
      <canvas
        ref={canvasRef}
        width={isNarrow ? 76 : 108}
        height={22}
        className="shrink-0"
        aria-hidden="true"
      />
      <span className="font-hud-num text-[10.5px] text-[#9fb0c4] whitespace-nowrap shrink-0">
        <b className="text-[13px] text-white font-bold inline-block min-w-[3.1em] text-right tabular-nums">
          {hzText}
        </b>{' '}
        Hz
      </span>
      <span className="text-[10.5px] text-[#d6e2f0] leading-tight break-keep text-center">
        {sound.number} · {sound.name}
      </span>
    </div>
  );
};

/**
 * 투광성 SMD/COB 멀티 칩 LED 기판 프레임 SVG (내부광·원형 알갱이 색상을 가리지 않도록 다크 반투명 설계)
 */
const renderSmdChipArraySvg = () => (
  <svg viewBox="0 0 40 32" preserveAspectRatio="xMidYMid slice" aria-hidden="true">
    {/* 투광성 다크 세라믹 테두리 & 회로 트레이스 */}
    <rect x="0.6" y="0.6" width="38.8" height="30.8" rx="2" fill="#070c14" fillOpacity="0.28" stroke="rgba(255,255,255,0.22)" strokeWidth="0.6" />
    {/* 좌우 장착 노치 */}
    <circle cx="0" cy="16" r="1.8" fill="#05080d" fillOpacity="0.8" />
    <circle cx="40" cy="16" r="1.8" fill="#05080d" fillOpacity="0.8" />
    {/* +/− 메탈릭 전극 패드 */}
    <rect x="2.6" y="4.2" width="3.2" height="5.8" rx="1.4" fill="#d4b13f" fillOpacity="0.72" />
    <path d="M4.2 12.6v2.4M3 13.8h2.4" stroke="#f0d266" strokeOpacity="0.7" strokeWidth="0.8" strokeLinecap="round" />
    <rect x="34.2" y="22" width="3.2" height="5.8" rx="1.4" fill="#d4b13f" fillOpacity="0.72" />
    <path d="M34.6 19.2h2.4" stroke="#f0d266" strokeOpacity="0.7" strokeWidth="0.8" strokeLinecap="round" />
    {/* 미세 SMD 저항 & 좌하단 드라이버 IC */}
    <rect x="9.6" y="3.2" width="2.5" height="1.4" rx="0.2" transform="rotate(-38 10.9 3.9)" fill="#0f1520" stroke="rgba(255,255,255,0.32)" strokeWidth="0.25" />
    <rect x="28.6" y="20.4" width="2.5" height="1.4" rx="0.2" transform="rotate(-40 29.9 21.1)" fill="#0f1520" stroke="rgba(255,255,255,0.32)" strokeWidth="0.25" />
    <rect x="4.6" y="23.6" width="3.4" height="3.8" rx="0.4" transform="rotate(-32 6.3 25.5)" fill="#0c111a" stroke="rgba(255,255,255,0.28)" strokeWidth="0.3" />
    {/* 팔각 고밀도 SMD/COB 마이크로 LED 다이 배열 (반투명 하이라이트로 셀 본색 & 알갱이 광원 보존) */}
    <g fill="#ffffff" fillOpacity="0.28">
      <rect x="15.8" y="5.4" width="3" height="3" rx="0.4" />
      <rect x="21.2" y="5.4" width="3" height="3" rx="0.4" />
      <rect x="13" y="9.4" width="3" height="3" rx="0.4" />
      <rect x="16.8" y="9.4" width="3" height="3" rx="0.4" />
      <rect x="20.6" y="9.4" width="3" height="3" rx="0.4" />
      <rect x="24.4" y="9.4" width="3" height="3" rx="0.4" />
      <rect x="11.2" y="13.4" width="3" height="3" rx="0.4" />
      <rect x="15" y="13.4" width="3" height="3" rx="0.4" />
      <rect x="18.8" y="13.4" width="3" height="3" rx="0.4" fillOpacity="0.65" />
      <rect x="22.6" y="13.4" width="3" height="3" rx="0.4" />
      <rect x="26.4" y="13.4" width="3" height="3" rx="0.4" />
      <rect x="11.2" y="17.4" width="3" height="3" rx="0.4" />
      <rect x="15" y="17.4" width="3" height="3" rx="0.4" />
      <rect x="18.8" y="17.4" width="3" height="3" rx="0.4" fillOpacity="0.55" />
      <rect x="22.6" y="17.4" width="3" height="3" rx="0.4" />
      <rect x="26.4" y="17.4" width="3" height="3" rx="0.4" />
      <rect x="13" y="21.4" width="3" height="3" rx="0.4" />
      <rect x="16.8" y="21.4" width="3" height="3" rx="0.4" />
      <rect x="20.6" y="21.4" width="3" height="3" rx="0.4" />
      <rect x="24.4" y="21.4" width="3" height="3" rx="0.4" />
      <rect x="15.8" y="25.4" width="3" height="3" rx="0.4" />
      <rect x="21.2" y="25.4" width="3" height="3" rx="0.4" />
    </g>
  </svg>
);

/**
 * 실제 발광하는 4x3 원형 LED 알갱이 다이오드 배열 SVG (이전 버전 선명 광학 튜닝)
 * (어두운 반사컵 베젤 + 포화 색 돔 + 정밀 핀포인트 화이트 필라멘트 코어로 개별 알갱이 분리도 유지)
 */
const LED_BEAD_COORDS: ReadonlyArray<[number, number]> = [
  [5.5, 5.5], [13.8, 5.5], [22.2, 5.5], [30.5, 5.5],
  [5.5, 14],  [13.8, 14],  [22.2, 14],  [30.5, 14],
  [5.5, 22.5],[13.8, 22.5],[22.2, 22.5],[30.5, 22.5],
];

const renderLedBeadsSvg = (
  beadColor: string,
  intensityPercent: number,
  subtle: boolean
) => {
  const clamped = Math.max(50, Math.min(200, intensityPercent));
  const t = (clamped - 50) / 150;
  const haloR = subtle ? 2.4 : 2.85 + t * 1.95;
  const haloOp = subtle ? 0.34 : 0.42 + t * 0.38;
  const ringR = subtle ? 1.85 : 2.15 + t * 0.45;
  const coreR = subtle ? 0.72 : 0.76 + t * 0.46;
  const bezelOp = subtle ? 0.65 : 0.82;

  return (
    <svg
      viewBox="0 0 36 28"
      preserveAspectRatio="none"
      className="qac-beads-svg"
      aria-hidden="true"
    >
      {LED_BEAD_COORDS.map(([cx, cy], i) => (
        <g key={i}>
          <circle cx={cx} cy={cy} r={haloR} fill={beadColor} fillOpacity={haloOp} />
          <circle cx={cx} cy={cy} r={ringR + 0.6} fill="#04070c" fillOpacity={bezelOp} />
          <circle cx={cx} cy={cy} r={ringR} fill={beadColor} fillOpacity={subtle ? 0.86 : 1} />
          <circle cx={cx} cy={cy} r={coreR} fill="#ffffff" fillOpacity={subtle ? 0.76 : 0.94} />
        </g>
      ))}
    </svg>
  );
};

/**
 * 경보·긴급·심각·재난·안전·최후프로토콜 전용 단색 고대비 광학 모듈 렌즈 16종
 * (삼각 경고 그대로 유지 · 더블 스트로브 기준 솔리드 모노크롬 실루엣 + 네거티브 컷아웃)
 */
const renderOpticalLensSvg = (
  style: LedLensStyleId,
  opts: { className?: string; modIdx?: number; triangleMode?: TriangleModeId }
) => {
  const baseCls = `qac-lens-svg lens-pro-${style} ${opts.className ?? 'w-[20px] h-[20px]'}`;
  const modIdx = opts.modIdx ?? 0;
  const triMode = opts.triangleMode ?? 'flash';

  switch (style) {
    case 'beacon':
      return (
        <svg viewBox="0 0 24 22" className={baseCls} aria-hidden="true">
          {/* 단색 경광등 비콘: 방사 광선 + 돔 + 받침대 */}
          <g className="beacon-rays">
            <path className="lens-shape-fill" d="M12 0.8 13.5 4.4h-3Z" fill="#fff" stroke="#06090e" strokeWidth="0.45" strokeLinejoin="round" />
            <path className="lens-shape-fill" d="M4.3 3.4 7.5 6.0 5.5 7.7Z" fill="#fff" stroke="#06090e" strokeWidth="0.45" strokeLinejoin="round" />
            <path className="lens-shape-fill" d="M19.7 3.4 18.5 7.7 16.5 6.0Z" fill="#fff" stroke="#06090e" strokeWidth="0.45" strokeLinejoin="round" />
            <path className="lens-shape-fill" d="M1.2 10.6 5.0 9.6v2.8Z" fill="#fff" stroke="#06090e" strokeWidth="0.45" strokeLinejoin="round" />
            <path className="lens-shape-fill" d="M22.8 10.6 19.0 12.4V9.6Z" fill="#fff" stroke="#06090e" strokeWidth="0.45" strokeLinejoin="round" />
          </g>
          <g className="beacon-core">
            <path className="lens-shape-fill" d="M6.4 16.2V11.2a5.6 5.6 0 0 1 11.2 0v5.0Z" fill="#fff" stroke="#06090e" strokeWidth="0.65" strokeLinejoin="round" />
            <path d="M9.0 14.6v-3.2a3.0 3.0 0 0 1 1.7-2.7" fill="none" stroke="#06090e" strokeWidth="1.25" strokeLinecap="round" />
            <rect className="lens-shape-fill" x="4.0" y="16.4" width="16.0" height="4.0" rx="1.1" fill="#fff" stroke="#06090e" strokeWidth="0.65" />
          </g>
        </svg>
      );
    case 'slit':
      return (
        <svg viewBox="0 0 28 18" className={baseCls} aria-hidden="true">
          {/* 단색 3단 리니어 경광 바 (프레넬 수직 슬릿 컷아웃) */}
          <g className="slit-slab slit-top">
            <rect className="lens-shape-fill" x="1.8" y="1.4" width="24.4" height="4.2" rx="1.2" fill="#fff" stroke="#06090e" strokeWidth="0.6" />
            <line x1="8.0" y1="2.0" x2="8.0" y2="5.0" stroke="#06090e" strokeOpacity="0.55" strokeWidth="0.95" />
            <line x1="14.0" y1="2.0" x2="14.0" y2="5.0" stroke="#06090e" strokeOpacity="0.55" strokeWidth="0.95" />
            <line x1="20.0" y1="2.0" x2="20.0" y2="5.0" stroke="#06090e" strokeOpacity="0.55" strokeWidth="0.95" />
          </g>
          <g className="slit-slab slit-mid">
            <rect className="lens-shape-fill" x="0.8" y="6.9" width="26.4" height="4.2" rx="1.2" fill="#fff" stroke="#06090e" strokeWidth="0.6" />
            <line x1="7.2" y1="7.5" x2="7.2" y2="10.5" stroke="#06090e" strokeOpacity="0.55" strokeWidth="0.95" />
            <line x1="14.0" y1="7.5" x2="14.0" y2="10.5" stroke="#06090e" strokeOpacity="0.55" strokeWidth="0.95" />
            <line x1="20.8" y1="7.5" x2="20.8" y2="10.5" stroke="#06090e" strokeOpacity="0.55" strokeWidth="0.95" />
          </g>
          <g className="slit-slab slit-bot">
            <rect className="lens-shape-fill" x="1.8" y="12.4" width="24.4" height="4.2" rx="1.2" fill="#fff" stroke="#06090e" strokeWidth="0.6" />
            <line x1="8.0" y1="13.0" x2="8.0" y2="16.0" stroke="#06090e" strokeOpacity="0.55" strokeWidth="0.95" />
            <line x1="14.0" y1="13.0" x2="14.0" y2="16.0" stroke="#06090e" strokeOpacity="0.55" strokeWidth="0.95" />
            <line x1="20.0" y1="13.0" x2="20.0" y2="16.0" stroke="#06090e" strokeOpacity="0.55" strokeWidth="0.95" />
          </g>
        </svg>
      );
    case 'chevron': {
      // 8모듈 대칭 단색 블록 대피 셰브론: 좌4 >>> / 우4 <<<
      const flip = modIdx >= 4 ? 'scale(-1 1) translate(-24 0)' : undefined;
      return (
        <svg viewBox="0 0 24 22" className={baseCls} aria-hidden="true">
          <g transform={flip}>
            <path className="lens-shape-fill chev-1" d="M2.2 2.4h5.6l6.2 8.6-6.2 8.6H2.2l6.0-8.6Z" fill="#fff" stroke="#06090e" strokeWidth="0.65" strokeLinejoin="round" />
            <path className="lens-shape-fill chev-2" d="M10.2 2.4h5.6L22 11l-6.2 8.6h-5.6l6.0-8.6Z" fill="#fff" stroke="#06090e" strokeWidth="0.65" strokeLinejoin="round" />
          </g>
        </svg>
      );
    }
    case 'crosshair':
      return (
        <svg viewBox="0 0 24 24" className={baseCls} aria-hidden="true">
          {/* 단색 팔각 긴급 정지각 배지 + 선명한 '!' 네거티브 컷아웃 */}
          <g className="emblem-pulse">
            <path className="lens-shape-fill" d="M7.6 1.8h8.8l5.8 5.8v8.8l-5.8 5.8H7.6l-5.8-5.8V7.6Z" fill="#fff" stroke="#06090e" strokeWidth="0.7" strokeLinejoin="round" />
            <path d="M8.6 3.9h6.8l4.7 4.7v6.8l-4.7 4.7H8.6l-4.7-4.7V8.6Z" fill="none" stroke="#06090e" strokeOpacity="0.46" strokeWidth="0.85" />
            <rect x="10.45" y="6.2" width="3.1" height="7.6" rx="1.2" fill="#06090e" />
            <circle cx="12" cy="16.8" r="1.75" fill="#06090e" />
          </g>
        </svg>
      );
    case 'diamond':
      return (
        <svg viewBox="0 0 24 24" className={baseCls} aria-hidden="true">
          {/* 단색 재난/위험물 마름모 표지 + 내부 프레임 + '!' 컷아웃 */}
          <g className="emblem-pulse">
            <path className="lens-shape-fill" d="M12 1.2 22.8 12 12 22.8 1.2 12Z" fill="#fff" stroke="#06090e" strokeWidth="0.7" strokeLinejoin="round" />
            <path d="M12 4.1 19.9 12 12 19.9 4.1 12Z" fill="none" stroke="#06090e" strokeOpacity="0.48" strokeWidth="0.9" strokeLinejoin="round" />
            <rect x="10.55" y="6.8" width="2.9" height="6.8" rx="1.15" fill="#06090e" />
            <circle cx="12" cy="16.2" r="1.6" fill="#06090e" />
          </g>
        </svg>
      );
    case 'honeycomb':
      return (
        <svg viewBox="0 0 24 24" className={baseCls} aria-hidden="true">
          {/* 단색 육각 생체 위험 표지 + 3엽 바이오해저드 네거티브 컷아웃 */}
          <g className="emblem-strobe">
            <path className="lens-shape-fill" d="M12 1.2 21.4 6.6v10.8L12 22.8 2.6 17.4V6.6Z" fill="#fff" stroke="#06090e" strokeWidth="0.7" strokeLinejoin="round" />
            <g fill="none" stroke="#06090e" strokeWidth="1.9" strokeLinecap="round">
              <circle cx="12" cy="8.2" r="2.75" />
              <circle cx="8.6" cy="14.2" r="2.75" />
              <circle cx="15.4" cy="14.2" r="2.75" />
            </g>
            <circle cx="12" cy="12.2" r="2.0" fill="#06090e" />
            <circle cx="12" cy="12.2" r="0.85" fill="#fff" className="lens-shape-fill" />
          </g>
        </svg>
      );
    case 'dual_bar':
      return (
        <svg viewBox="0 0 24 22" className={baseCls} aria-hidden="true">
          {/* Linear-12 스타일 교차 점멸 트윈 리니어 렌즈 + 수평 프레넬 리브 */}
          <g className="bar-l">
            <rect className="lens-shape-fill" x="2.6" y="2.0" width="6.8" height="18.0" rx="1.6" fill="#fff" stroke="#06090e" strokeWidth="0.6" />
            <line x1="3.4" y1="6.4" x2="8.6" y2="6.4" stroke="#06090e" strokeOpacity="0.48" strokeWidth="0.8" />
            <line x1="3.4" y1="11" x2="8.6" y2="11" stroke="#06090e" strokeOpacity="0.48" strokeWidth="0.8" />
            <line x1="3.4" y1="15.6" x2="8.6" y2="15.6" stroke="#06090e" strokeOpacity="0.48" strokeWidth="0.8" />
          </g>
          <g className="bar-r">
            <rect className="lens-shape-fill" x="14.6" y="2.0" width="6.8" height="18.0" rx="1.6" fill="#fff" stroke="#06090e" strokeWidth="0.6" />
            <line x1="15.4" y1="6.4" x2="20.6" y2="6.4" stroke="#06090e" strokeOpacity="0.48" strokeWidth="0.8" />
            <line x1="15.4" y1="11" x2="20.6" y2="11" stroke="#06090e" strokeOpacity="0.48" strokeWidth="0.8" />
            <line x1="15.4" y1="15.6" x2="20.6" y2="15.6" stroke="#06090e" strokeOpacity="0.48" strokeWidth="0.8" />
          </g>
          {/* 중앙 고전압 아크 방전 브릿지 */}
          <line className="lens-shape-stroke bar-arc" x1="12" y1="1.2" x2="12" y2="20.8" stroke="#fff" strokeWidth="1.4" strokeDasharray="2.2 1.6" strokeLinecap="round" />
          <path className="lens-shape-fill bar-arc" d="M12 7.8 14.2 11 12 14.2 9.8 11Z" fill="#fff" />
        </svg>
      );
    case 'radar':
      return (
        <svg viewBox="0 0 24 22" className={baseCls} aria-hidden="true">
          {/* 단색 긴급 확성기 사이렌 + 이중 방출 파동 블록 */}
          <path className="lens-shape-fill" d="M2.2 8.0h4.2l7.4-5.2v16.4L6.4 14.0H2.2a1.0 1.0 0 0 1-1.0-1.0V9.0a1.0 1.0 0 0 1 1.0-1.0Z" fill="#fff" stroke="#06090e" strokeWidth="0.65" strokeLinejoin="round" />
          <path className="lens-shape-fill" d="M4.2 14.2h2.8l1.2 5.4H5.2Z" fill="#fff" stroke="#06090e" strokeWidth="0.6" strokeLinejoin="round" />
          <line x1="6.4" y1="8.4" x2="6.4" y2="13.6" stroke="#06090e" strokeOpacity="0.52" strokeWidth="0.95" />
          <path className="lens-shape-fill siren-wave-1" d="M16.2 6.8a5.8 5.8 0 0 1 0 8.4l-1.9-1.6a3.4 3.4 0 0 0 0-5.2Z" fill="#fff" stroke="#06090e" strokeWidth="0.45" strokeLinejoin="round" />
          <path className="lens-shape-fill siren-wave-2" d="M19.8 3.6a9.8 9.8 0 0 1 0 14.8l-1.9-1.7a7.3 7.3 0 0 0 0-11.4Z" fill="#fff" stroke="#06090e" strokeWidth="0.45" strokeLinejoin="round" />
        </svg>
      );
    case 'turbine':
      return (
        <svg viewBox="0 0 24 24" className={baseCls} aria-hidden="true">
          {/* 단색 방사능 경고 원반 + 트레포일 네거티브 컷아웃 */}
          <circle className="lens-shape-fill" cx="12" cy="12" r="10.4" fill="#fff" stroke="#06090e" strokeWidth="0.7" />
          <g className="rad-spin" fill="#06090e">
            <path d="M12 12 7.5 4.2a9.0 9.0 0 0 1 9.0 0Z" />
            <path d="M12 12h9.0a9.0 9.0 0 0 1-4.5 7.8Z" />
            <path d="M12 12 7.5 19.8A9.0 9.0 0 0 1 3.0 12Z" />
          </g>
          <circle className="lens-shape-fill" cx="12" cy="12" r="3.2" fill="#fff" />
          <circle cx="12" cy="12" r="1.8" fill="#06090e" />
        </svg>
      );
    case 'waveform':
      return (
        <svg viewBox="0 0 24 24" className={baseCls} aria-hidden="true">
          {/* 단색 심각 경보종 + 진동 블록 */}
          <g className="bell-wave">
            <path className="lens-shape-fill" d="M2.6 5.4a9.2 9.2 0 0 0-1.4 5.0l2.1.4a7.1 7.1 0 0 1 1.1-3.8Z" fill="#fff" stroke="#06090e" strokeWidth="0.4" strokeLinejoin="round" />
            <path className="lens-shape-fill" d="M21.4 5.4a9.2 9.2 0 0 1 1.4 5.0l-2.1.4a7.1 7.1 0 0 0-1.1-3.8Z" fill="#fff" stroke="#06090e" strokeWidth="0.4" strokeLinejoin="round" />
          </g>
          <g className="bell-body">
            <path className="lens-shape-fill" d="M12 2.2a1.7 1.7 0 0 1 1.7 1.7v.6a6.1 6.1 0 0 1 4.6 5.9v4.4l2.1 2.4v1.6H3.6v-1.6l2.1-2.4v-4.4a6.1 6.1 0 0 1 4.6-5.9v-.6A1.7 1.7 0 0 1 12 2.2Z" fill="#fff" stroke="#06090e" strokeWidth="0.65" strokeLinejoin="round" />
            <line x1="6.4" y1="15.0" x2="17.6" y2="15.0" stroke="#06090e" strokeOpacity="0.52" strokeWidth="0.95" />
            <path className="lens-shape-fill" d="M9.2 19.2h5.6a2.8 2.8 0 0 1-5.6 0Z" fill="#fff" stroke="#06090e" strokeWidth="0.6" />
          </g>
        </svg>
      );
    case 'orbit':
      return (
        <svg viewBox="0 0 24 24" className={baseCls} aria-hidden="true">
          {/* 단색 최후 프로토콜 육각 봉인 락다운 인장 + 열쇠구멍 컷아웃 */}
          <g className="emblem-pulse">
            <path className="lens-shape-fill" d="M7.6 1.6h8.8l6.0 6.0v8.8l-6.0 6.0H7.6l-6.0-6.0V7.6Z" fill="#fff" stroke="#06090e" strokeWidth="0.7" strokeLinejoin="round" />
            <path d="M8.9 4.2h6.2l4.7 4.7v6.2l-4.7 4.7H8.9l-4.7-4.7V8.9Z" fill="none" stroke="#06090e" strokeOpacity="0.45" strokeWidth="0.9" />
            <circle cx="12" cy="10.2" r="2.9" fill="#06090e" />
            <path d="M10.4 11.4h3.2l1.1 5.6H9.3Z" fill="#06090e" />
          </g>
        </svg>
      );
    case 'shutter':
      return (
        <svg viewBox="0 0 24 24" className={baseCls} aria-hidden="true">
          {/* 단색 격리 봉쇄(출입금지) 원형 방호 마크 */}
          <g className="lockdown-pulse">
            <circle className="lens-shape-fill" cx="12" cy="12" r="10.4" fill="#fff" stroke="#06090e" strokeWidth="0.7" />
            <circle cx="12" cy="12" r="6.8" fill="#06090e" />
            <line x1="6.4" y1="17.6" x2="17.6" y2="6.4" stroke="#fff" strokeWidth="3.2" strokeLinecap="butt" className="lens-shape-stroke" />
          </g>
        </svg>
      );
    case 'arrow_chase': {
      const flip = modIdx >= 4 ? 'scale(-1 1) translate(-24 0)' : undefined;
      return (
        <svg viewBox="0 0 24 22" className={baseCls} aria-hidden="true">
          {/* 단색 3연 긴급 출동 전술 블록 화살표 */}
          <g transform={flip}>
            <path className="lens-shape-fill arrow-s1" d="M1.2 4.0h4.2l4.4 7-4.4 7H1.2l4.2-7Z" fill="#fff" stroke="#06090e" strokeWidth="0.6" strokeLinejoin="round" />
            <path className="lens-shape-fill arrow-s2" d="M8.0 4.0h4.2l4.4 7-4.4 7H8.0l4.2-7Z" fill="#fff" stroke="#06090e" strokeWidth="0.6" strokeLinejoin="round" />
            <path className="lens-shape-fill arrow-s3" d="M14.8 4.0h4.2L23.4 11 19.0 18h-4.2l4.2-7Z" fill="#fff" stroke="#06090e" strokeWidth="0.6" strokeLinejoin="round" />
          </g>
        </svg>
      );
    }
    case 'volt':
      return (
        <svg viewBox="0 0 24 24" className={baseCls} aria-hidden="true">
          {/* 단색 고압 위험 배지 + 날카로운 번개 컷아웃 */}
          <g className="volt-flash">
            <path className="lens-shape-fill" d="M12 1.4 22.0 7.0v10.0L12 22.6 2.0 17.0V7.0Z" fill="#fff" stroke="#06090e" strokeWidth="0.7" strokeLinejoin="round" />
            <path d="M13.8 4.2 6.8 13.0h4.6L10.0 19.8 17.6 10.6h-4.6Z" fill="#06090e" stroke="#06090e" strokeWidth="0.3" strokeLinejoin="round" />
          </g>
        </svg>
      );
    case 'matrix_scan':
      return (
        <svg viewBox="0 0 24 24" className={baseCls} aria-hidden="true">
          {/* 단색 방호 안전 방패 + 응급 십자 컷아웃 */}
          <g className="emblem-pulse">
            <path className="lens-shape-fill" d="M12 1.4 21.2 4.6v6.8c0 5.6-3.9 9.4-9.2 11.2-5.3-1.8-9.2-5.6-9.2-11.2V4.6Z" fill="#fff" stroke="#06090e" strokeWidth="0.7" strokeLinejoin="round" />
            <path d="M12 3.8 19.0 6.2v5.1c0 4.3-2.9 7.2-7.0 8.7-4.1-1.5-7.0-4.4-7.0-8.7V6.2Z" fill="none" stroke="#06090e" strokeOpacity="0.45" strokeWidth="0.8" />
            <rect x="10.2" y="6.8" width="3.6" height="9.4" rx="0.6" fill="#06090e" />
            <rect x="7.3" y="9.7" width="9.4" height="3.6" rx="0.6" fill="#06090e" />
          </g>
        </svg>
      );
    case 'triangle':
    default:
      return (
        <svg viewBox="0 0 24 22" className={`${baseCls} tri-${triMode}`} aria-hidden="true">
          {/* 깔끔한 스텔스 삼각 경고 (돌출 선 제거) */}
          <path className="tri-body" d="M12 2.2 21.8 19.6H2.2Z" strokeWidth="1.65" strokeLinejoin="round" />
          <path d="M12 5.4 18.8 17.8H5.2Z" fill="none" stroke="rgba(255,255,255,0.48)" strokeWidth="0.7" strokeLinejoin="round" />
          <path className="tri-bang" d="M12 8.2v5.1M12 15.8v1.2" strokeWidth="2.15" strokeLinecap="round" />
        </svg>
      );
  }
};

const DEFAULT_MODULE_MASK_8: boolean[] = [true, true, true, true, true, true, true, true];
const DEFAULT_MODULE_COLORS_8: Array<string | null> = [null, null, null, null, null, null, null, null];

export const OpticalLedLightBar: React.FC<{
  pattern: LedPatternId;
  colorId?: LedColorId;
  customColor?: string;
  emission?: LedEmissionId;
  lensEnabled?: boolean;
  lensStyle?: LedLensStyleId;
  hazardStripe?: boolean;
  triangleMode?: TriangleModeId;
  lensStrobe?: LensStrobeModeId;
  lensColor?: LensColorId;
  dotMatrix?: DotMatrixModeId;
  cellFillMode?: CellFillModeId;
  moduleMask?: boolean[];
  moduleColors?: Array<string | null>;
  moduleColorFlow?: ModuleColorFlowId;
  frameMode?: FrameModeId;
  framePattern?: FramePatternId;
  frameColor?: FrameColorId;
  dotColor?: DotColorId;
  dotCustomColor?: string;
  dotIntensityPercent?: number;
  crossFlarePercent?: number;
  audioSync?: AudioSyncModeId;
  soundIndex?: number;
  audioCycleStartPerfMs?: number;
  strobeSpeed?: StrobeSpeedId;
  isNarrow?: boolean;
  showPriceCone?: boolean;
}> = ({
  pattern,
  colorId = 'q',
  customColor = '#ff1428',
  emission = 'localizer',
  lensEnabled = true,
  lensStyle = 'triangle',
  hazardStripe = false,
  triangleMode = 'flash',
  lensStrobe = 'sync',
  lensColor = 'auto',
  dotMatrix = 'full',
  cellFillMode = 'pattern',
  moduleMask = DEFAULT_MODULE_MASK_8,
  moduleColors = DEFAULT_MODULE_COLORS_8,
  moduleColorFlow = 'fixed',
  frameMode = 'frame_plus',
  framePattern = 'solid',
  frameColor = 'red',
  dotColor = 'auto',
  dotCustomColor = '#ffffff',
  dotIntensityPercent = 220,
  crossFlarePercent = 100,
  audioSync = 'off',
  soundIndex = 0,
  audioCycleStartPerfMs = 0,
  strobeSpeed = 'normal',
  isNarrow = false,
  showPriceCone = false,
}) => {
  const stageRef = useRef<HTMLDivElement | null>(null);
  const modRefs = useRef<Array<HTMLElement | null>>([]);
  const eightBaseColors = getEightModuleBaseColors(colorId, customColor);
  const dotHex = resolveDotColorHex(dotColor, dotCustomColor);
  const subtleBeads = dotMatrix === 'subtle';
  const showFourColorHazard = hazardStripe && colorId === 'q';
  const hazardAll =
    hazardStripe &&
    (colorId === 'y' || colorId === 'hazard' || (colorId === 'custom' && isYellowHex(customColor)));
  const hazardDotYellow =
    hazardStripe && Boolean(dotHex && isYellowHex(dotHex));
  const showLaserBeam = emission === 'laser' || emission === 'localizer' || pattern === 'laser';
  const speedSec = getStrobeSpeedSec(strobeSpeed);

  const isJsPattern =
    pattern === 'pingpong' ||
    pattern === 'police' ||
    pattern === 'police_chase' ||
    pattern === 'police_alt' ||
    pattern === 'quad_slam';
  const needsBeatRaf = (audioSync !== 'off' || dotMatrix === 'pulse') && audioCycleStartPerfMs > 0;
  const needsJsPatternRaf = isJsPattern && audioSync !== 'vu' && audioSync !== 'beat_step';
  const needsFlowRaf = moduleColorFlow !== 'fixed';

  useEffect(() => {
    const stageEl = stageRef.current;
    if (!stageEl) return;
    if (!needsBeatRaf && !needsJsPatternRaf && !needsFlowRaf) {
      stageEl.classList.remove('sync-active');
      stageEl.style.removeProperty('--qac-beat-amp');
      stageEl.style.removeProperty('--qac-beat-peak');
      stageEl.style.removeProperty('--qac-hz-hue');
      modRefs.current.forEach((m, idx) => {
        if (!m) return;
        m.style.removeProperty('--qac-o');
        m.style.removeProperty('--qac-lc');
        m.style.removeProperty('--qac-lcb');
        m.style.removeProperty('--qac-haz');
        m.style.removeProperty('background-color');
        const ov = moduleColors[idx];
        const effEight = getEightModuleBaseColors(colorId, customColor);
        const paletteDrivenMulti = colorId === 'aurora' || colorId === 'police_tri';
        const fixedHex = isSafeHex(ov) ? ov : paletteDrivenMulti ? effEight[idx] : null;
        if (fixedHex) {
          m.style.setProperty('--qac-mod-c', fixedHex);
          m.style.setProperty('--qac-cA', fixedHex);
          m.style.setProperty('--qac-cB', fixedHex);
          m.style.setProperty('--qac-cC', fixedHex);
          m.style.setProperty('--qac-cD', fixedHex);
          m.classList.add('has-mod-color');
          m.classList.toggle('mod-is-yellow', hazardStripe && isYellowHex(fixedHex));
        } else {
          m.style.removeProperty('--qac-mod-c');
          m.style.removeProperty('--qac-cA');
          m.style.removeProperty('--qac-cB');
          m.style.removeProperty('--qac-cC');
          m.style.removeProperty('--qac-cD');
          m.classList.remove('has-mod-color');
          const baseC = effEight[idx];
          m.classList.toggle(
            'mod-is-yellow',
            hazardStripe &&
              (isYellowHex(baseC) || (cellFillMode === 'dot' && Boolean(dotHex && isYellowHex(dotHex))))
          );
        }
      });
      return;
    }

    const pal = getLedPalette(colorId, customColor);
    const effEightAll = getEightModuleBaseColors(colorId, customColor);
    const hasCustomAny = moduleColors.some((c) => isSafeHex(c));
    const isMonoPalette = colorId === 'r' || colorId === 'w' || colorId === 'y' || colorId === 'c' || colorId === 'custom';
    const AUTO_SPECTRUM = ['#ff1428', '#ff6a00', '#ffc400', '#18ff6d', '#00f0ff', '#1f7bff', '#b042ff', '#ff2a85'];
    const flowSource8: string[] = [0, 1, 2, 3, 4, 5, 6, 7].map((i) => {
      if (isSafeHex(moduleColors[i])) return moduleColors[i]!;
      if (isMonoPalette && !hasCustomAny) {
        const monoSeq = [pal[0], '#ffffff', '#ffc400', '#00f0ff', pal[0], '#1f7bff', '#ffc400', '#ff2a85'];
        return monoSeq[i];
      }
      return effEightAll[i];
    });
    const pingSeq = [0, 1, 2, 3, 4, 5, 6, 7, 6, 5, 4, 3, 2, 1];
    const getFlowColor = (idx: number, elapsedMs: number): string | null => {
      if (moduleColorFlow === 'fixed') return null;
      const stepMs = Math.max(120, speedSec * 280);
      const step = Math.floor(elapsedMs / stepMs);
      if (moduleColorFlow === 'shift_ltr') return flowSource8[((idx - (step % 8)) % 8 + 8) % 8];
      if (moduleColorFlow === 'shift_rtl') return flowSource8[(idx + (step % 8)) % 8];
      if (moduleColorFlow === 'alternate') {
        if (step % 2 === 0) return flowSource8[idx];
        return colorId === 'rb' && !hasCustomAny ? flowSource8[(idx + 4) % 8] : flowSource8[idx ^ 1];
      }
      if (moduleColorFlow === 'pingpong') {
        const off = pingSeq[step % pingSeq.length];
        return flowSource8[((idx - off) % 8 + 8) % 8];
      }
      return AUTO_SPECTRUM[step % AUTO_SPECTRUM.length];
    };

    const startMs = performance.now();
    const isRedBlue = colorId === 'rb';
    const colL = isRedBlue ? '#ff1428' : pal[0];
    const colR = isRedBlue ? '#1f7bff' : pal[1];
    let raf = 0;

    const getModColor = (idx: number, fallbackCol: string, elapsedMs = 0) => {
      const flowCol = getFlowColor(idx, elapsedMs);
      if (flowCol) return flowCol;
      const ov = moduleColors[idx];
      return isSafeHex(ov) ? ov : fallbackCol;
    };

    const applyCell = (
      m: HTMLElement | null,
      idx: number,
      on: number,
      col: string,
      _coreWhite = false,
      elapsedMs = 0
    ) => {
      if (!m) return;
      if (moduleMask[idx] === false) {
        m.style.setProperty('--qac-o', '0');
        m.style.setProperty('--qac-haz', '0');
        m.style.setProperty('--qac-lc', '#121720');
        m.style.setProperty('--qac-lcb', '#06090e');
        m.style.setProperty('background-color', '#06090e');
        return;
      }
      const effectiveCol = getModColor(idx, col, elapsedMs);
      const clamped = Math.max(0, Math.min(1, on));
      const isYellow = hazardStripe && clamped > 0.08 && isYellowHex(effectiveCol);
      m.style.setProperty('--qac-o', clamped.toFixed(2));
      m.style.setProperty('--qac-haz', isYellow ? '1' : '0');
      m.style.setProperty('--qac-lc', clamped > 0.08 ? effectiveCol : '#1a212b');
      m.style.setProperty('--qac-lcb', clamped > 0.08 ? effectiveCol : '#070a0f');
      m.style.setProperty('background-color', clamped > 0.08 ? effectiveCol : '#080b10');
    };

    const tick = () => {
      const now = performance.now();
      const elapsed = now - startMs;
      let beatActive = false;

      if (needsFlowRaf) {
        modRefs.current.forEach((m, idx) => {
          if (!m) return;
          const fc = getFlowColor(idx, elapsed);
          if (!fc) return;
          m.style.setProperty('--qac-mod-c', fc);
          m.style.setProperty('--qac-cA', fc);
          m.style.setProperty('--qac-cB', fc);
          m.style.setProperty('--qac-cC', fc);
          m.style.setProperty('--qac-cD', fc);
          m.classList.add('has-mod-color');
          m.classList.toggle(
            'mod-is-yellow',
            hazardStripe &&
              (isYellowHex(fc) || (cellFillMode === 'dot' && Boolean(dotHex && isYellowHex(dotHex))))
          );
          if (pattern === 'steady_all' || pattern === 'st') {
            m.style.setProperty('--qac-haz', hazardStripe && isYellowHex(fc) ? '1' : '0');
          }
        });
      }

      if (needsBeatRaf) {
        const beat = sampleTrackBeat(soundIndex, audioCycleStartPerfMs, now);
        if (beat.active) {
          beatActive = true;
          stageEl.classList.add('sync-active');
          stageEl.style.setProperty('--qac-beat-amp', beat.amp.toFixed(3));
          stageEl.style.setProperty('--qac-beat-peak', beat.peak.toFixed(3));

          if (audioSync === 'hz_color') {
            const normHz = Math.max(0, Math.min(1, (beat.hz - 200) / 2600));
            stageEl.style.setProperty('--qac-hz-hue', `${Math.round(normHz * 210)}deg`);
          } else {
            stageEl.style.removeProperty('--qac-hz-hue');
          }

          if (audioSync === 'vu') {
            const litRadius = beat.amp * 4.2;
            modRefs.current.forEach((m, idx) => {
              const dist = Math.abs(idx - 3.5);
              const on = dist <= litRadius ? Math.min(1, 0.72 + beat.peak * 0.28) : 0;
              const col = isRedBlue
                ? idx < 4
                  ? '#ff1428'
                  : '#1f7bff'
                : dist <= 1.5
                  ? pal[0]
                  : dist <= 2.5
                    ? pal[2]
                    : pal[1];
              applyCell(m, idx, on, col, false, elapsed);
            });
          } else if (audioSync === 'beat_step') {
            const head = beat.beatCount % 8;
            const stepColor = pal[beat.beatCount % 4];
            modRefs.current.forEach((m, idx) => {
              const dist = Math.min(Math.abs(idx - head), 8 - Math.abs(idx - head));
              const on = dist === 0 ? 1 : dist === 1 ? Math.max(0.35, beat.amp * 0.85) : 0;
              const col = isRedBlue ? (idx < 4 ? '#ff1428' : '#1f7bff') : stepColor;
              applyCell(m, idx, on, col, false, elapsed);
            });
          }
        } else {
          stageEl.classList.remove('sync-active');
          stageEl.style.setProperty('--qac-beat-amp', '0');
          stageEl.style.setProperty('--qac-beat-peak', '0');
          stageEl.style.removeProperty('--qac-hz-hue');
        }
      }

      if (needsJsPatternRaf) {
        if (pattern === 'pingpong') {
          const periodMs = Math.max(380, speedSec * 780);
          const phase = (elapsed % (periodMs * 2)) / periodMs;
          const pos = phase <= 1 ? phase * 7 : (2 - phase) * 7;
          modRefs.current.forEach((m, idx) => {
            const dist = Math.abs(idx - pos);
            const on = dist < 0.7 ? 1 : dist < 1.65 ? Math.max(0, 1 - (dist - 0.55) / 1.15) : 0;
            const bounceCol = isRedBlue ? (idx < 4 ? '#ff1428' : '#1f7bff') : phase <= 1 ? colL : colR;
            applyCell(m, idx, on, bounceCol, dist < 0.35, elapsed);
          });
        } else if (pattern === 'police') {
          const cycleMs = Math.max(1200, speedSec * 2200);
          const t = (elapsed % cycleMs) / cycleMs;
          modRefs.current.forEach((m, idx) => {
            const isLeft = idx < 4;
            const baseCol = isRedBlue ? (isLeft ? '#ff1428' : '#1f7bff') : isLeft ? colL : colR;
            let on = 0;
            let flashWhite = false;
            if (t < 0.3) {
              const sub = (t / 0.3) * 6;
              on = isLeft && Math.floor(sub) % 2 === 0 ? 1 : 0;
            } else if (t < 0.6) {
              const sub = ((t - 0.3) / 0.3) * 6;
              on = !isLeft && Math.floor(sub) % 2 === 0 ? 1 : 0;
            } else if (t < 0.84) {
              const sub = Math.floor(((t - 0.6) / 0.24) * 6);
              const pairA = idx === 0 || idx === 1 || idx === 4 || idx === 5;
              on = (sub % 2 === 0 ? pairA : !pairA) ? 1 : 0;
            } else {
              const sub = Math.floor(((t - 0.84) / 0.16) * 4);
              on = sub % 2 === 0 ? 1 : 0;
              flashWhite = sub === 2 && (idx === 3 || idx === 4);
            }
            applyCell(m, idx, on, baseCol, flashWhite, elapsed);
          });
        } else if (pattern === 'police_alt') {
          // 고속 좌4 / 우4 전체 교차 스트로브 (더블 팝 포함)
          const cycleMs = Math.max(460, speedSec * 820);
          const step = Math.floor(((elapsed % cycleMs) / cycleMs) * 8);
          const leftPhase = step === 0 || step === 2;
          const rightPhase = step === 4 || step === 6;
          modRefs.current.forEach((m, idx) => {
            const isLeft = idx < 4;
            const baseCol = isRedBlue ? (isLeft ? '#ff1428' : '#1f7bff') : isLeft ? colL : colR;
            const on = isLeft ? (leftPhase ? 1 : 0) : rightPhase ? 1 : 0;
            applyCell(m, idx, on, baseCol, on === 1 && (step === 2 || step === 6), elapsed);
          });
        } else if (pattern === 'police_chase') {
          const periodMs = Math.max(460, speedSec * 820);
          const step = Math.floor(((elapsed % periodMs) / periodMs) * 8);
          modRefs.current.forEach((m, idx) => {
            const redA = step % 8;
            const redB = (step + 1) % 8;
            const bluA = (step + 4) % 8;
            const bluB = (step + 5) % 8;
            if (idx === redA || idx === redB) {
              applyCell(m, idx, 1, isRedBlue ? '#ff1428' : colL, idx === redA, elapsed);
            } else if (idx === bluA || idx === bluB) {
              applyCell(m, idx, 1, isRedBlue ? '#1f7bff' : colR, idx === bluA, elapsed);
            } else {
              applyCell(m, idx, 0, '#1a212b', false, elapsed);
            }
          });
        } else if (pattern === 'quad_slam') {
          const periodMs = Math.max(420, speedSec * 720);
          const seq = [0, 1, 2, 3, 2, 1];
          const block = seq[Math.floor(((elapsed % periodMs) / periodMs) * seq.length)];
          modRefs.current.forEach((m, idx) => {
            const inBlock = Math.floor(idx / 2) === block;
            const blkCol = isRedBlue
              ? block < 2
                ? '#ff1428'
                : '#1f7bff'
              : pal[block % 4];
            applyCell(m, idx, inBlock ? 1 : 0, blkCol, inBlock && idx % 2 === 0, elapsed);
          });
        }
      } else if (!beatActive && !needsJsPatternRaf) {
        modRefs.current.forEach((m) => {
          if (!m) return;
          m.style.removeProperty('--qac-o');
          m.style.removeProperty('--qac-lc');
          m.style.removeProperty('--qac-lcb');
          m.style.removeProperty('background-color');
        });
      }

      raf = requestAnimationFrame(tick);
    };
    raf = requestAnimationFrame(tick);
    return () => cancelAnimationFrame(raf);
  }, [
    needsBeatRaf,
    needsJsPatternRaf,
    needsFlowRaf,
    moduleColorFlow,
    hazardStripe,
    cellFillMode,
    dotHex,
    pattern,
    moduleMask,
    moduleColors,
    audioSync,
    soundIndex,
    audioCycleStartPerfMs,
    colorId,
    customColor,
    speedSec,
  ]);

  const patternClass =
    pattern === 'st'
      ? 'st'
      : pattern === 'steady_all'
        ? 'pat-steady_all'
        : pattern === 'loc'
          ? 'pat-loc'
          : pattern === 'run'
            ? 'pat-run'
            : pattern === 'all'
              ? 'pat-all'
              : pattern === 'laser'
                ? 'pat-laser'
                : pattern === 'pingpong'
                  ? 'pat-pingpong'
                  : pattern === 'police'
                    ? 'pat-police'
                    : pattern === 'police_chase'
                      ? 'pat-police_chase'
                      : pattern === 'police_alt'
                        ? 'pat-police_alt'
                        : pattern === 'split_dbl'
                          ? 'pat-split_dbl'
                          : pattern === 'inward'
                            ? 'pat-inward'
                            : pattern === 'center_pop'
                              ? 'pat-center_pop'
                              : pattern === 'tactical'
                                ? 'pat-tactical'
                                : pattern === 'wave_alt'
                                  ? 'pat-wave_alt'
                                  : pattern === 'quad_slam'
                                    ? 'pat-quad_slam'
                                    : '';

  const syncClass =
    audioSync === 'pulse'
      ? 'sync-pulse'
      : audioSync === 'vu'
        ? 'sync-vu'
        : audioSync === 'hz_color'
          ? 'sync-hz'
          : audioSync === 'beat_step'
            ? 'sync-step'
            : '';

  const dotColorClass =
    dotColor === 'auto'
      ? 'dot-color-auto'
      : dotColor === 'cycle'
        ? 'dot-color-cycle'
        : 'dot-color-override';
  const frameActiveClass =
    frameMode !== 'off'
      ? `frame-on ${isNarrow ? 'frame-narrow' : ''} fpat-${framePattern} ${
          frameColor === 'rb' ? 'frame-rb' : ''
        } ${frameMode === 'frame_only' ? 'frame-only' : ''} ${
          frameMode === 'frame_white_cells' ? 'frame-white-cells' : ''
        }`
      : '';
  const stageClass = `qac-bar-stage em-${emission} ${syncClass} ${colorId === 'cycle' ? 'cycle' : ''} ${crossFlarePercent <= 0 ? 'flare-off' : ''}`;
  const barClass = `qac-lx ${frameActiveClass} ${patternClass} ${colorId === 'rb' ? 'color-rb' : ''} ${needsFlowRaf ? 'flow-active' : ''} fill-${cellFillMode} dot-${dotMatrix} ${dotColorClass} ${hazardStripe ? 'hazard-on' : ''} ${hazardAll ? 'hazard-all' : ''} ${hazardDotYellow ? 'hazard-dot-yellow' : ''} ${showFourColorHazard ? '' : 'no-hazard'}`;

  const lensStrobeClass = lensStrobe !== 'sync' ? `lens-${lensStrobe}` : '';
  const lensColorClass =
    lensColor === 'cycle'
      ? 'lens-color-cycle'
      : lensColor !== 'auto'
        ? 'lens-tinted'
        : '';

  const renderLensIcon = (modIdx: number) => {
    if (!lensEnabled) return null;
    const sizeCls =
      lensStyle === 'slit'
        ? isNarrow
          ? 'w-[22px] h-[15px]'
          : 'w-[28px] h-[18px]'
        : isNarrow
          ? 'w-[20px] h-[19px]'
          : 'w-[25px] h-[23px]';
    const extraCls =
      lensStyle === 'triangle'
        ? `tri-${triangleMode} ${lensStrobeClass} ${lensColorClass}`
        : `${lensStrobeClass} ${lensColorClass}`;
    return renderOpticalLensSvg(lensStyle, {
      className: `${sizeCls} ${extraCls}`,
      modIdx,
      triangleMode,
    });
  };

  return (
    <div ref={stageRef} className={stageClass} aria-hidden="true">
      {/* 고채도 컬러 발산 블룸 레이어 */}
      <div className="qac-bar-spill" />

      {/* 하단 금액으로 쏘아 내리는 컬러 스포트라이트 콘 */}
      {showPriceCone && (emission === 'localizer' || emission === 'bloom' || emission === 'laser') && (
        <div className="qac-loc-price-cone" />
      )}

      {/* 8모듈 다크 티타늄 하우징: .qac-lx 내부에는 오직 8개의 모듈(.qac-mx)만 배치하여 M1~M8 위치 밀림 원천 차단 */}
      <div className="relative z-[4] w-full">
        <div className={barClass} data-pat={pattern}>
          {[0, 1, 2, 3, 4, 5, 6, 7].map((idx) => {
            const isModEnabled = moduleMask[idx] !== false;
            const modColor = isSafeHex(moduleColors[idx]) ? moduleColors[idx]! : null;
            const paletteDrivenMulti = colorId === 'aurora' || colorId === 'police_tri';
            const fixedCellHex = modColor || (paletteDrivenMulti ? eightBaseColors[idx] : null);
            const cellBaseColor = modColor || eightBaseColors[idx];
            const beadFill = dotHex || 'var(--qac-lc)';
            const modYellow =
              hazardStripe &&
              (isYellowHex(cellBaseColor) ||
                (cellFillMode === 'dot' && Boolean(dotHex && isYellowHex(dotHex))));
            const cellStyle: React.CSSProperties = {
              ['--qac-d' as string]: `${getLedDelaySec(pattern, idx, speedSec).toFixed(2)}s`,
              ...(fixedCellHex
                ? {
                    ['--qac-mod-c' as string]: fixedCellHex,
                    ['--qac-cA' as string]: fixedCellHex,
                    ['--qac-cB' as string]: fixedCellHex,
                    ['--qac-cC' as string]: fixedCellHex,
                    ['--qac-cD' as string]: fixedCellHex,
                  }
                : {}),
              ...(dotHex ? { ['--qac-dot-c' as string]: dotHex } : {}),
            };

            return (
              <i
                key={idx}
                ref={(el) => {
                  modRefs.current[idx] = el;
                }}
                className={`qac-mx ${isNarrow ? 'h-[30px]' : 'h-[38px]'} ${isModEnabled ? '' : 'mod-disabled'} ${modColor ? 'has-mod-color' : ''} ${modYellow ? 'mod-is-yellow' : ''}`}
                style={cellStyle}
              >
                <span className="qac-chip-array">{renderSmdChipArraySvg()}</span>
                <span className="qac-cell-fill" />
                <span className="qac-hazard-mask" />
                <span className="qac-core-emitter" />
                <span className="qac-led-chamber">
                  <span className="qac-beads-anim">
                    {renderLedBeadsSvg(beadFill, dotIntensityPercent, subtleBeads)}
                    <span className="qac-led-glare-gate" />
                  </span>
                </span>
                <span className="qac-flare-h" />
                <span className="qac-flare-v" />
                <u />
                {renderLensIcon(idx)}
              </i>
            );
          })}
        </div>
        {showLaserBeam && <div className="qac-laser-core" />}
      </div>
    </div>
  );
};

/**
 * 폴드5 화면 전체 오버레이 (회전 테두리 라이트 링 + 가격 섬광 + 인트로 컷인)
 */
export const UrgentFullscreenOverlays: React.FC<{
  active: boolean;
  settling: boolean;
  showIntro: boolean;
  priceWon: number | null;
  options: UrgentAlertOptions;
  triggerKey: number;
}> = ({ active, settling, showIntro, options, triggerKey }) => {
  if (!active && !showIntro) return null;
  const calm = options.calmMode;
  return (
    <div
      key={`ov-${triggerKey}`}
      className={`pointer-events-none absolute inset-0 z-[26] overflow-hidden ${
        settling ? 'qac-settle' : ''
      } ${calm ? 'qac-calm' : ''}`}
      style={buildAlertCenterCssVars(options)}
      aria-hidden="true"
    >
      {/* 화면 외곽 테두리 회전 라이트 링 (내부 색칠/비네팅 없이 베젤 테두리만 발광) */}
      {active && options.screenBandEnabled && (
        <>
          <div className="qac-rim">
            <i />
            <i />
          </div>
          {!calm && !settling && (
            <div className="qac-rings">
              <i />
              <i />
              <i />
            </div>
          )}
        </>
      )}

      {/* 상하 슬림 엣지 컷인 (배경 100% 투명) */}
      {showIntro && options.introEnabled && !calm && (
        <div className="qac-boot">
          <div className="qac-hz-line" />
        </div>
      )}
    </div>
  );
};

/**
 * 긴급 경보 배너 카드 (첨부파일 퀵콜 긴급 경보 센터 v2 디자인)
 */
export const PremiumUrgentBannerCard: React.FC<{
  priceWon: number | null;
  typeCargoLine: string;
  metaText: string;
  orderId?: string;
  confidenceScore: number;
  confidenceGrade: ConfidenceGradeKo;
  dlBoostPoints?: number;
  isReAlert?: boolean;
  isNarrow?: boolean;
  isWide?: boolean;
  settling: boolean;
  leaving: boolean;
  calm: boolean;
  displaySeconds: number;
  startedAtMs: number;
  triggerKey: number;
  urgentOptions?: UrgentAlertOptions;
  audioCycleStartPerfMs?: number;
  rxTimeText?: string;
  onDismiss: () => void;
}> = ({
  priceWon,
  typeCargoLine,
  metaText,
  orderId = 'Q-0000',
  confidenceScore,
  confidenceGrade,
  dlBoostPoints = 0,
  isReAlert = false,
  isNarrow = false,
  isWide = false,
  settling,
  leaving,
  calm,
  displaySeconds,
  startedAtMs,
  triggerKey,
  urgentOptions,
  audioCycleStartPerfMs = 0,
  rxTimeText,
  onDismiss,
}) => {
  const [nowMs, setNowMs] = useState<number>(() => Date.now());
  const rxLabel = rxTimeText ?? new Date(startedAtMs).toLocaleTimeString('ko-KR', { hour12: false });

  useEffect(() => {
    const id = window.setInterval(() => setNowMs(Date.now()), 160);
    return () => window.clearInterval(id);
  }, [startedAtMs]);

  const elapsedMs = Math.max(0, nowMs - startedAtMs);
  const elapsedSec = Math.floor(elapsedMs / 1000);
  const durMs = Math.max(3000, displaySeconds * 1000);
  const remainRatio = Math.max(0, Math.min(1, (durMs - elapsedMs) / durMs));
  const litBars = Math.max(0, Math.min(5, Math.round(confidenceScore / 20)));
  const dlLabel = dlBoostPoints !== 0 ? ` · DL ${dlBoostPoints > 0 ? '+' : ''}${dlBoostPoints}p` : '';
  const digitScale = computePriceDigitScale(priceWon);
  const priceFontPx = Math.max(22, Math.round((isNarrow ? 30 : isWide ? 40 : 35) * digitScale));
  const wonFontPx = isNarrow ? 13 : isWide ? 16 : 15;
  const pattern: LedPatternId = urgentOptions?.ledPattern ?? 'x';
  const colorId: LedColorId = urgentOptions?.ledColor ?? 'q';
  const customColor: string = urgentOptions?.ledCustomColor ?? '#ff1428';
  const emission: LedEmissionId = urgentOptions?.ledEmission ?? 'localizer';
  const lensEnabled: boolean = urgentOptions?.ledLensEnabled ?? true;
  const lensStyle: LedLensStyleId = urgentOptions?.ledLensStyle ?? 'triangle';
  const hazardStripe: boolean = urgentOptions?.ledHazardStripe ?? false;
  const triangleMode: TriangleModeId = urgentOptions?.ledTriangleMode ?? 'flash';
  const lensStrobe: LensStrobeModeId = urgentOptions?.ledLensStrobe ?? 'sync';
  const lensColor: LensColorId = urgentOptions?.ledLensColor ?? 'auto';
  const dotMatrix: DotMatrixModeId = urgentOptions?.ledDotMatrix ?? 'full';
  const cellFillMode: CellFillModeId = urgentOptions?.ledCellFillMode ?? 'pattern';
  const moduleMask: boolean[] =
    urgentOptions?.ledModuleMask?.length === 8
      ? urgentOptions.ledModuleMask
      : DEFAULT_MODULE_MASK_8;
  const moduleColors: Array<string | null> =
    urgentOptions?.ledModuleColors?.length === 8
      ? urgentOptions.ledModuleColors
      : DEFAULT_MODULE_COLORS_8;
  const moduleColorFlow: ModuleColorFlowId = urgentOptions?.ledModuleColorFlow ?? 'fixed';
  const dotColor: DotColorId = urgentOptions?.ledDotColor ?? 'auto';
  const dotCustomColor: string = urgentOptions?.ledDotCustomColor ?? '#ffffff';
  const dotIntensityPercent: number = urgentOptions?.ledDotIntensityPercent ?? 220;
  const audioSync: AudioSyncModeId = urgentOptions?.ledAudioSync ?? 'off';
  const strobeSpeed: StrobeSpeedId = urgentOptions?.ledStrobeSpeed ?? 'normal';
  const soundIdx = urgentOptions?.soundIndex ?? 0;
  const cooldownSec = urgentOptions?.cooldownSeconds ?? 180;
  const fxActive = !calm && !settling && (urgentOptions?.flashLevel ?? 'low') !== 'off';
  const shortId = orderId.startsWith('Q-') ? orderId : `Q-${orderId.slice(-4).toUpperCase().replace(/[^A-Z0-9]/g, 'X')}`;

  return (
    <div
      className={`pointer-events-auto cursor-pointer select-none ${settling ? 'qac-settle' : ''} ${
        leaving ? 'qac-leave' : ''
      } ${calm ? 'qac-calm' : ''} ${fxActive ? 'qac-fx-active' : ''}`}
      style={urgentOptions ? buildAlertCenterCssVars(urgentOptions) : undefined}
      role="alert"
      tabIndex={0}
      onClick={onDismiss}
      onKeyDown={(e) => {
        if (e.key === 'Enter' || e.key === ' ') {
          e.preventDefault();
          onDismiss();
        }
      }}
      aria-label="긴급 경보. 누르면 닫힙니다"
    >
      <div className="qac-u-wrap">
        {/* 네 모서리 프레넬 렌즈 회전 비콘 */}
        <div className="qac-bkc" aria-hidden="true">
          <i className="qac-bk tl" style={{ ['--qac-bo' as string]: '0s' }}>
            <b className="qac-bz w" />
            <b className="qac-bz r" />
            <b className="qac-bd" />
          </i>
          <i className="qac-bk tr" style={{ ['--qac-bo' as string]: '-0.3s' }}>
            <b className="qac-bz w" />
            <b className="qac-bz r" />
            <b className="qac-bd" />
          </i>
          <i className="qac-bk bl" style={{ ['--qac-bo' as string]: '-0.6s' }}>
            <b className="qac-bz w" />
            <b className="qac-bz r" />
            <b className="qac-bd" />
          </i>
          <i className="qac-bk br" style={{ ['--qac-bo' as string]: '-0.9s' }}>
            <b className="qac-bz w" />
            <b className="qac-bz r" />
            <b className="qac-bd" />
          </i>
        </div>

        {/* 비클리핑 8모듈 광학 LED 라이트 바 오버레이 (배너 바깥과 하단 금액까지 발산) */}
        <div
          className={`absolute left-0 right-0 z-20 pointer-events-none ${
            isNarrow ? 'top-[9px] px-[8px]' : 'top-[11px] px-[10px]'
          }`}
        >
          <OpticalLedLightBar
            pattern={pattern}
            colorId={colorId}
            customColor={customColor}
            emission={emission}
            lensEnabled={lensEnabled}
            lensStyle={lensStyle}
            hazardStripe={hazardStripe}
            triangleMode={triangleMode}
            lensStrobe={lensStrobe}
            lensColor={lensColor}
            dotMatrix={dotMatrix}
            cellFillMode={cellFillMode}
            moduleMask={moduleMask}
            moduleColors={moduleColors}
            moduleColorFlow={moduleColorFlow}
            frameMode={urgentOptions?.ledFrameMode ?? 'frame_plus'}
            framePattern={urgentOptions?.ledFramePattern ?? 'solid'}
            frameColor={urgentOptions?.ledFrameColor ?? 'red'}
            dotColor={dotColor}
            dotCustomColor={dotCustomColor}
            dotIntensityPercent={dotIntensityPercent}
            crossFlarePercent={urgentOptions?.ledCrossFlarePercent ?? 100}
            audioSync={audioSync}
            soundIndex={soundIdx}
            audioCycleStartPerfMs={audioCycleStartPerfMs}
            strobeSpeed={strobeSpeed}
            isNarrow={isNarrow}
            showPriceCone
          />
        </div>

        <div className="qac-bn qac-cut">
          <div className={`qac-in qac-cut ${isNarrow ? 'px-2 pt-2 pb-4' : 'px-2.5 pt-2.5 pb-4'}`}>
            {/* 앰버 코너 브래킷 */}
            <i className="qac-br tl" />
            <i className="qac-br tr" />
            <i className="qac-br bl" />
            <i className="qac-br rr" />

            {/* 상단 카운트다운 진행 바 */}
            <div
              className="absolute left-0 top-0 right-0 h-[3px] z-20 origin-left"
              style={{
                background: 'linear-gradient(90deg, var(--qac-accent, #ff2a3d), #ffffff)',
                transform: `scaleX(${remainRatio})`,
              }}
            />

            {/* 8모듈 광학 LED 라이트 바 자리 확보 스페이서 */}
            <div className={isNarrow ? 'h-[50px]' : 'h-[58px]'} aria-hidden="true" />

            {/* 럭셔리 인스트루먼트 헤더 */}
            <div className="relative flex items-center justify-between px-2.5 pt-0.5">
              <div className="flex items-center gap-1.5 shrink-0">
                <span className="w-[5.5px] h-[5.5px] rounded-full bg-[#ff3b50] animate-pulse" />
                <span className="text-[9.5px] font-bold tracking-[0.14em] text-[#ff6b7a]">LIVE</span>
              </div>
              <span className={`font-semibold tracking-[0.04em] text-[#f1f5f9] truncate px-2 ${isNarrow ? 'text-[11px]' : 'text-[12px]'}`}>
                긴급 오더 · 즉시 확인{isReAlert ? ' (재알림)' : ''}
              </span>
              <span className="font-hud-num text-[10px] text-[#94a3b8] tabular-nums shrink-0">
                {formatMmSs(elapsedSec)}
              </span>
            </div>

            {/* 중앙 히어로 단가 + 프로스티드 옵시디언 캡슐 */}
            <div className="qac-core text-center my-2">
              <div className="relative z-10 flex flex-col items-center">
                <div
                  className="qac-price-pulse font-hud-num inline-flex items-baseline justify-center font-bold leading-none"
                  style={{ fontSize: `${priceFontPx}px` }}
                >
                  {priceWon !== null && priceWon > 0 ? (
                    <>
                      <RollingOdometer value={priceWon} calm={calm} triggerKey={triggerKey} />
                      <em className="not-italic ml-1 font-medium text-[#dce3ee]" style={{ fontSize: `${wonFontPx}px` }}>
                        원
                      </em>
                    </>
                  ) : (
                    <span>확인 필요</span>
                  )}
                </div>
                <div
                  className={`mt-2 inline-block px-3 py-1 rounded-full bg-[#0e1420]/80 border border-white/25 font-semibold text-[#e8eef7] tracking-[0.04em] leading-snug text-center break-keep ${
                    isNarrow ? 'text-[11px]' : 'text-[12px]'
                  }`}
                >
                  {typeCargoLine}
                </div>
              </div>
            </div>

            {/* 실시간 파형 + Hz 주파수 + 선택 경보음 이름 */}
            <LiveWaveformStrip
              soundIndex={soundIdx}
              audioCycleStartPerfMs={audioCycleStartPerfMs}
              isNarrow={isNarrow}
            />

            {/* 수신 시각 / 오더 ID / 중복 차단 (잘림 없이 전체 표시) */}
            <div className="font-hud-num flex flex-wrap items-center justify-between gap-x-2 gap-y-0.5 px-1 pt-1 text-[9.5px] text-[#b4c5d8] tracking-[0.03em]">
              <span>RX {rxLabel}</span>
              <span className="break-keep">
                ID {shortId} · 중복 차단 {cooldownSec}s
              </span>
            </div>

            {/* 하단 단가 출처 + 5-bar 신뢰도 미터 (퀵 정보 전체 표시) */}
            <div className="flex flex-wrap items-center justify-between gap-x-2 gap-y-1 px-1 pt-1">
              <div className="text-[10.5px] text-[#d6e2f0] leading-snug break-keep flex-1 min-w-[140px]">
                {metaText}
                {dlLabel}
              </div>
              <div className="flex items-end gap-1.5 shrink-0 ml-auto">
                <div className="flex items-end gap-[2px] h-[16px]">
                  {[0, 1, 2, 3, 4].map((i) => {
                    const lit = i < litBars;
                    return (
                      <i
                        key={i}
                        className={`block ${isNarrow ? 'w-[3.5px]' : 'w-[4.5px]'} ${
                          lit && !calm ? 'qc-bar-lit' : ''
                        }`}
                        style={{
                          height: `${5 + i * 2.8}px`,
                          backgroundColor: lit ? '#ff2a3d' : '#26323f',
                          boxShadow: lit ? '0 0 6px #ff2a3d' : 'none',
                          animationDelay: `${160 + i * 110}ms`,
                        }}
                      />
                    );
                  })}
                </div>
                <span className="text-[9.5px] text-[#9fb0c4] whitespace-nowrap leading-none">
                  <b className="font-hud-num text-[13px] text-white mr-0.5">{confidenceScore}%</b>
                  {confidenceGrade}
                </span>
              </div>
            </div>

            {/* 하단 황흑 경고 스트라이프 */}
            <div className="qac-haz" aria-hidden="true" />
          </div>
        </div>
      </div>
    </div>
  );
};

/**
 * 확인(CONFIRM) 배너 카드 (첨부파일 퀵콜 긴급 경보 센터 v2 디자인)
 */
export const ConfirmAlertBannerCard: React.FC<{
  priceWon: number | null;
  typeCargoLine: string;
  metaText: string;
  confidenceScore: number;
  confidenceGrade: ConfidenceGradeKo;
  modeSuffix?: string;
  isNarrow?: boolean;
  onDismiss: () => void;
}> = ({
  priceWon,
  typeCargoLine,
  metaText,
  confidenceScore,
  confidenceGrade,
  modeSuffix = '',
  isNarrow = false,
  onDismiss,
}) => {
  return (
    <div
      role="button"
      tabIndex={0}
      onClick={onDismiss}
      onKeyDown={(e) => {
        if (e.key === 'Enter' || e.key === ' ') {
          e.preventDefault();
          onDismiss();
        }
      }}
      title="클릭하여 확인 배너 닫기"
      className="pointer-events-auto cursor-pointer select-none qac-c-wrap cyber-banner-enter"
    >
      <div className="qac-c-bn qac-cut-sm">
        <div
          className={`qac-c-in qac-cut-sm grid grid-cols-[1fr_auto] items-baseline gap-x-2 gap-y-0.5 ${
            isNarrow ? 'px-2.5 py-2' : 'px-3 py-2.5'
          }`}
        >
          <span
            className={`font-black tracking-[0.09em] text-[#9eeeff] whitespace-nowrap ${
              isNarrow ? 'text-[10.5px]' : 'text-[11.5px]'
            }`}
          >
            CONFIRM · 확인{modeSuffix}
          </span>
          <span
            className={`font-hud-num text-[#9eeeff] text-right leading-snug break-keep ${
              isNarrow ? 'text-[11px]' : 'text-[12.5px]'
            }`}
          >
            {priceWon !== null && priceWon > 0 && (
              <>
                <b className="text-white font-bold">{priceWon.toLocaleString('ko-KR')}</b>원 ·{' '}
              </>
            )}
            {typeCargoLine}
          </span>
          <div className="col-span-2 flex flex-wrap items-center justify-between gap-x-2 gap-y-0.5 min-w-0">
            <span className="text-[10.5px] text-[#c7d7e8] leading-snug break-keep flex-1 min-w-[140px]">
              {metaText}
            </span>
            <span className="font-hud-num text-[9.5px] text-[#7de8fa] shrink-0 whitespace-nowrap ml-auto">
              {confidenceScore}% {confidenceGrade}
            </span>
          </div>
        </div>
      </div>
    </div>
  );
};

/**
 * 스타일 2: 퀵긴급 적색경보 속보 카드 (기존 스타일 유지)
 */
export const RedAlertBreakingCard: React.FC<{
  priceWon: number | null;
  typeCargoLine: string;
  metaText: string;
  confidenceScore: number;
  confidenceGrade: ConfidenceGradeKo;
  dlBoostPoints?: number;
  isReAlert?: boolean;
  isNarrow?: boolean;
  isWide?: boolean;
  settling: boolean;
  leaving: boolean;
  calm: boolean;
  displaySeconds?: number;
  startedAtMs: number;
  triggerKey: number;
  onDismiss: () => void;
}> = ({
  priceWon,
  typeCargoLine,
  metaText,
  confidenceScore,
  confidenceGrade,
  dlBoostPoints = 0,
  isReAlert = false,
  isNarrow = false,
  isWide = false,
  settling,
  leaving,
  calm,
  displaySeconds = 60,
  startedAtMs,
  triggerKey,
  onDismiss,
}) => {
  const [remainSec, setRemainSec] = useState(displaySeconds);
  const [countPrice, setCountPrice] = useState(priceWon ?? 0);

  useEffect(() => {
    const id = window.setInterval(() => {
      const elapsed = Math.max(0, Math.floor((Date.now() - startedAtMs) / 1000));
      setRemainSec(Math.max(0, displaySeconds - elapsed));
    }, 300);
    return () => window.clearInterval(id);
  }, [startedAtMs, displaySeconds]);

  useEffect(() => {
    const target = priceWon ?? 0;
    if (calm || target <= 0) {
      setCountPrice(target);
      return;
    }
    let raf = 0;
    const t0 = performance.now();
    const step = (now: number) => {
      const p = Math.min(1, (now - t0) / 680);
      setCountPrice(Math.round(target * p));
      if (p < 1) raf = requestAnimationFrame(step);
    };
    raf = requestAnimationFrame(step);
    return () => cancelAnimationFrame(raf);
  }, [priceWon, calm, triggerKey]);

  const chips = [
    ...typeCargoLine
      .split(/[·+\s]+/)
      .map((s) => s.trim())
      .filter(Boolean)
      .slice(0, 3),
    '수락 확인',
  ];
  const dlLabel = dlBoostPoints !== 0 ? ` (DL ${dlBoostPoints > 0 ? '+' : ''}${dlBoostPoints}p)` : '';
  const digitScale = computePriceDigitScale(priceWon);
  const radarSize = isNarrow ? 56 : isWide ? 80 : 68;
  const priceFontPx = Math.max(19, Math.round((isNarrow ? 24 : isWide ? 34 : 29) * digitScale));

  return (
    <div
      className={`pointer-events-auto cursor-pointer select-none ${settling ? 'qc-settle' : ''} ${leaving ? 'qc-leave' : ''}`}
      role="alert"
      tabIndex={0}
      onClick={onDismiss}
      onKeyDown={(e) => {
        if (e.key === 'Enter' || e.key === ' ') {
          e.preventDefault();
          onDismiss();
        }
      }}
      aria-label="적색경보. 누르면 닫힙니다"
    >
      <div className="qc-red-wrap">
        <div className="qc-red-frame qc-octagon-cut">
          <div className="qc-red-core qc-octagon-cut overflow-hidden text-[#eef5ff]">
            <div className="qc-hazard-bar" />

            <div className={`flex items-center justify-between ${isNarrow ? 'px-2.5 pt-1.5' : 'px-3.5 pt-2'}`}>
              <h3
                className={`${isNarrow ? 'text-[14px]' : 'text-[16px]'} font-black text-white`}
                style={{ textShadow: '0 0 12px #ff2d46, 2px 0 #38e1ff, -2px 0 #ff2d46' }}
              >
                긴급 오더 포착{isReAlert ? ' (재알림)' : ''}
              </h3>
              <div className="flex gap-1">
                <i className="qc-lamp" />
                <i className="qc-lamp" style={{ animationDelay: '0.18s' }} />
                <i className="qc-lamp" style={{ animationDelay: '0.36s' }} />
              </div>
            </div>

            <div className={`flex items-center ${isNarrow ? 'gap-2 px-2.5 py-1.5' : 'gap-3 px-3.5 py-2'}`}>
              <div className="qc-radar shrink-0" style={{ width: `${radarSize}px`, height: `${radarSize}px` }}>
                <SirenSvg
                  amberRays
                  className={isNarrow ? 'w-[30px] h-[27px] relative z-10' : 'w-[38px] h-[34px] relative z-10'}
                />
              </div>
              <div className="min-w-0 flex-1">
                <div
                  className="font-hud-num font-bold leading-none text-white"
                  style={{ fontSize: `${priceFontPx}px`, textShadow: '0 0 16px #ff2d46' }}
                >
                  {countPrice > 0 ? countPrice.toLocaleString('ko-KR') : '확인'}
                  {countPrice > 0 && <small className="text-[0.48em] ml-0.5">원</small>}
                </div>
                <div className="flex flex-wrap gap-1 mt-1.5">
                  {chips.map((c, idx) => (
                    <span
                      key={idx}
                      className={`border border-[#ffc22e] text-[#ffc22e] font-black ${
                        isNarrow ? 'px-1.5 py-0.5 text-[10px]' : 'px-2 py-0.5 text-[11px]'
                      }`}
                      style={{ transform: 'skewX(-10deg)' }}
                    >
                      {c}
                    </span>
                  ))}
                </div>
              </div>
            </div>

            <div className={`flex items-center justify-between gap-2 pb-1 text-[10.5px] text-[#aab8d0] ${isNarrow ? 'px-2.5' : 'px-3.5'}`}>
              <span className="shrink-0">신뢰도</span>
              <div
                className="flex-1 h-[7px]"
                style={{
                  background: 'repeating-linear-gradient(90deg, #38e1ff 0 6px, transparent 6px 9px)',
                  clipPath: `inset(0 ${Math.max(0, 100 - confidenceScore)}% 0 0)`,
                }}
              />
              <b className="font-hud-num text-[11px] text-[#38e1ff] whitespace-nowrap">
                {confidenceScore}% {confidenceGrade}
                {dlLabel} · {formatMmSs(remainSec)}
              </b>
            </div>

            <div className="flex items-center bg-[#14090d] text-[#f1e5e8] font-semibold text-[11px] overflow-hidden whitespace-nowrap border-t border-white/10">
              <b className="bg-[#c81e32] text-white px-2.5 py-1 relative z-10 shrink-0 tracking-[0.08em]">속보</b>
              <div className="overflow-hidden flex-1">
                <p className="qc-news-track py-1">
                  {typeCargoLine} {priceWon ? `${priceWon.toLocaleString('ko-KR')}원` : ''} 오더 포착 ({metaText}).
                  배너를 터치하면 바로 닫힙니다.
                </p>
              </div>
            </div>
          </div>
        </div>
      </div>
    </div>
  );
};

/**
 * 시뮬레이터 설정 패널: 퀵콜 긴급 경보 센터 v2 옵션(경광 LED / 40종 알림음 / 반복 / 쿨타임 / 섬광) + 1장 자동 캡처 온디바이스 딥러닝
 */
export const UrgentOptionsAndLearningPanel: React.FC<{
  options: UrgentAlertOptions;
  onChangeOptions: (patch: Partial<UrgentAlertOptions>) => void;
  soundEnabled: boolean;
  onToggleSound: () => void;
  onPreviewSound: (target: 'urgent' | 'confirm', soundIndex: number, repeat: RepeatCount) => void;
  audioCycleStartPerfMs?: number;
  urgentActive: boolean;
  idleSuppressRemainingSec: number;
  reAlertBlockedMsg: string | null;
  onRefireUrgent: () => void;
  onTestMultiUrgent?: () => void;
  onTestReAlertSameOrder: () => void;
  onRandomizePrice: () => void;
  onDismissUrgent: () => void;
  dlSnapshot: DeepLearningSnapshot;
  analyticsRecords?: AnalyticsSampleRecord[];
  onManualCaptureCurrentOrder: () => void;
  onFeedbackSample: (sampleId: string, isTruePositive: boolean) => void;
  onDownloadAnalyticsJson?: () => void;
  onDownloadAnalyticsCsv?: () => void;
  onResetDl: () => void;
  sectionMode?: 'both' | 'alert_center' | 'deep_learning';
}> = ({
  options,
  onChangeOptions,
  soundEnabled,
  onToggleSound,
  onPreviewSound,
  audioCycleStartPerfMs = 0,
  urgentActive,
  idleSuppressRemainingSec,
  reAlertBlockedMsg,
  onRefireUrgent,
  onTestMultiUrgent,
  onTestReAlertSameOrder,
  onRandomizePrice,
  onDismissUrgent,
  dlSnapshot,
  analyticsRecords = [],
  onManualCaptureCurrentOrder,
  onFeedbackSample,
  onDownloadAnalyticsJson,
  onDownloadAnalyticsCsv,
  onResetDl,
  sectionMode = 'both',
}) => {
  const [soundTarget, setSoundTarget] = useState<'urgent' | 'confirm'>('urgent');
  const [selectedModTarget, setSelectedModTarget] = useState<'all' | number>('all');
  const [alertTab, setAlertTab] = useState<'banner' | 'led' | 'lens' | 'sound'>('banner');
  const [dlViewTab, setDlViewTab] = useState<'captures' | 'filtered' | 'all_logs'>('captures');
  const [confirmResetDl, setConfirmResetDl] = useState<boolean>(false);
  const showAlertCenter = sectionMode === 'both' || sectionMode === 'alert_center';
  const showDeepLearning = sectionMode === 'both' || sectionMode === 'deep_learning';
  const activeSoundIndex = soundTarget === 'urgent' ? options.soundIndex : options.confirmSoundIndex;
  const activeRepeat = soundTarget === 'urgent' ? options.soundRepeat : options.confirmSoundRepeat;
  const activeFlash = ALERT_FLASH_LEVELS.find((f) => f.id === options.flashLevel) ?? ALERT_FLASH_LEVELS[1];
  const modMaskArr =
    options.ledModuleMask?.length === 8 ? options.ledModuleMask : DEFAULT_MODULE_MASK_8;
  const modColorsArr =
    options.ledModuleColors?.length === 8 ? options.ledModuleColors : DEFAULT_MODULE_COLORS_8;
  const activeDotHex = resolveDotColorHex(options.ledDotColor, options.ledDotCustomColor);
  const activeFillLabel =
    ALERT_CELL_FILL_MODES.find((f) => f.id === (options.ledCellFillMode ?? 'pattern'))?.label ?? '패턴 색연동';
  const activeDotLabel =
    ALERT_DOT_MATRIX_MODES.find((d) => d.id === options.ledDotMatrix)?.label ?? '최대 상시발광';

  const cycleDuration = () => {
    const idx = ALERT_DISPLAY_DURATION_OPTIONS.indexOf(options.displaySeconds);
    const next = ALERT_DISPLAY_DURATION_OPTIONS[(idx + 1) % ALERT_DISPLAY_DURATION_OPTIONS.length];
    onChangeOptions({ displaySeconds: next });
  };

  const cycleFlash = () => {
    const idx = ALERT_FLASH_LEVELS.findIndex((f) => f.id === options.flashLevel);
    const next = ALERT_FLASH_LEVELS[(idx + 1) % ALERT_FLASH_LEVELS.length];
    onChangeOptions({ flashLevel: next.id });
  };

  const cycleCooldown = () => {
    const idx = ALERT_COOLDOWN_OPTIONS.indexOf(options.cooldownSeconds);
    const next = ALERT_COOLDOWN_OPTIONS[(idx + 1) % ALERT_COOLDOWN_OPTIONS.length];
    onChangeOptions({ cooldownSeconds: next });
  };

  return (
    <div className="space-y-3">
      {/* A. 퀵콜 긴급 경보 센터 v2 설정 & 제어 카드 */}
      {showAlertCenter && (
      <div className="rounded-xl border border-[#1d3345] bg-[#02030a] text-[#f1f6ff] p-3.5 space-y-3">
        <div className="flex items-start justify-between gap-2">
          <div>
            <div className="flex items-center gap-1.5 text-xs font-bold text-[#ff8a95]">
              <ShieldAlert className="w-3.5 h-3.5 text-[#ff2a3d]" />
              긴급·확인 경보 배너 &amp; 알림음 센터
            </div>
            <p className="text-[11px] text-[#9fb0c4] mt-0.5">
              경보 대기 중 · 쿨타임 <span className="font-hud-num text-white">{options.cooldownSeconds}</span>초 · 남은 시간{' '}
              <span className="font-hud-num text-[#5ce1ff]">{idleSuppressRemainingSec}</span>초
            </p>
          </div>
        </div>

        {/* 배너·광학바·알림음 서브 페이지 탭 */}
        <div
          className="grid grid-cols-4 gap-1 rounded-lg bg-[#080e16] border border-[#1d3345] p-1"
          role="tablist"
          aria-label="경보 배너 제어 페이지"
        >
          {(
            [
              { id: 'banner', label: '배너·제어' },
              { id: 'led', label: 'LED·프레임' },
              { id: 'lens', label: '렌즈·광원' },
              { id: 'sound', label: '알림음40' },
            ] as const
          ).map((tab) => {
            const active = alertTab === tab.id;
            return (
              <button
                key={tab.id}
                type="button"
                role="tab"
                aria-selected={active}
                onClick={() => setAlertTab(tab.id)}
                className={`min-h-[34px] px-1 rounded text-[11px] font-bold transition-colors whitespace-nowrap ${
                  active
                    ? 'bg-[#ff2a3d]/20 text-[#ffb3bc] border border-[#ff2a3d]'
                    : 'bg-transparent text-[#9fb0c4] border border-transparent hover:text-white'
                }`}
              >
                {tab.label}
              </button>
            );
          })}
        </div>

        {/* 배너 디자인 스타일 전환 (배너·제어 탭) */}
        <div className={alertTab === 'banner' ? 'space-y-3' : 'hidden'}>
        <div className="grid grid-cols-2 gap-1.5">
          <button
            type="button"
            onClick={() => onChangeOptions({ style: 'PREMIUM_HUD' })}
            className={`px-2.5 py-2 text-left border transition-colors min-h-[44px] ${
              options.style === 'PREMIUM_HUD'
                ? 'border-[#ff2a3d] bg-[#1a050a] text-white'
                : 'border-[#1d3345] bg-[#0a1018] text-[#9fb0c4] hover:border-[#5ce1ff]'
            }`}
          >
            <div className="text-xs font-bold flex items-center justify-between">
              <span>긴급 경보 센터형</span>
              {options.style === 'PREMIUM_HUD' && <Check className="w-3.5 h-3.5 text-[#ff8a95]" />}
            </div>
            <div className="text-[10px] text-[#9fb0c4] mt-0.5">8모듈 LED·비콘4·파형Hz</div>
          </button>
          <button
            type="button"
            onClick={() => onChangeOptions({ style: 'RED_ALERT_CARD' })}
            className={`px-2.5 py-2 text-left border transition-colors min-h-[44px] ${
              options.style === 'RED_ALERT_CARD'
                ? 'border-[#ff2a3d] bg-[#1a050a] text-white'
                : 'border-[#1d3345] bg-[#0a1018] text-[#9fb0c4] hover:border-[#5ce1ff]'
            }`}
          >
            <div className="text-xs font-bold flex items-center justify-between">
              <span>적색경보 속보 카드</span>
              {options.style === 'RED_ALERT_CARD' && <Check className="w-3.5 h-3.5 text-[#ff8a95]" />}
            </div>
            <div className="text-[10px] text-[#9fb0c4] mt-0.5">8각 프레임·레이더·속보</div>
          </button>
        </div>

        {/* 반복 횟수 설정 */}
        <div className="space-y-1.5" role="group" aria-label="알림음 반복 횟수">
          <div className="flex items-center justify-between text-[11px] text-[#9fb0c4]">
            <span>반복 ({soundTarget === 'urgent' ? '긴급알림' : '확인알림'})</span>
            <span className="text-white font-semibold">
              {ALERT_CENTER_SOUNDS[activeSoundIndex]?.number} · {ALERT_CENTER_SOUNDS[activeSoundIndex]?.name}
            </span>
          </div>
          <div className="flex flex-wrap gap-1.5">
            {ALERT_REPEAT_OPTIONS.map((opt) => {
              const selected = activeRepeat === opt.value;
              return (
                <button
                  key={opt.value}
                  type="button"
                  aria-pressed={selected}
                  onClick={() => {
                    if (soundTarget === 'urgent') {
                      onChangeOptions({ soundRepeat: opt.value });
                    } else {
                      onChangeOptions({ confirmSoundRepeat: opt.value });
                    }
                    onPreviewSound(soundTarget, activeSoundIndex, opt.value);
                  }}
                  className={`min-h-[38px] px-2.5 text-xs font-bold border transition-colors ${
                    selected
                      ? 'border-[#ff2a3d] text-[#ff8a95] bg-[#1a050a]'
                      : 'border-[#1d3345] text-[#f1f6ff] bg-[#0a1018] hover:border-[#5ce1ff]'
                  }`}
                >
                  {opt.label}
                </button>
              );
            })}
          </div>
        </div>
        </div>

        {/* 경광 LED 설정 · 전문가용 8모듈 탐조등 광학 바 제어 콘솔 (LED·프레임 / 렌즈·광원 탭) */}
        <div className={alertTab === 'led' || alertTab === 'lens' ? 'space-y-2.5 pt-2 border-t border-[#1d3345]' : 'hidden'} role="group" aria-label="8모듈 광학 바 설정">
          <div className="flex items-center justify-between gap-2">
            <span className="text-[11px] font-bold text-[#ffb3bc]">8모듈 광학 바 전문가 제어 (원형 LED·프레임·렌즈)</span>
            <span className="font-hud-num text-[10px] text-[#5ce1ff]">
              {options.ledBrightnessNit.toLocaleString('ko-KR')} nit · {options.ledGlowPercent}%
            </span>
          </div>

          {/* 실시간 8모듈 광학 바 미리보기 */}
          <div
            className={`relative rounded-md border border-[#1d3345] bg-[#04060c] px-2 py-5 overflow-hidden ${
              options.calmMode ? 'qac-calm' : ''
            }`}
            style={buildAlertCenterCssVars(options)}
          >
            <OpticalLedLightBar
              pattern={options.ledPattern}
              colorId={options.ledColor}
              customColor={options.ledCustomColor}
              emission={options.ledEmission}
              lensEnabled={options.ledLensEnabled}
              lensStyle={options.ledLensStyle}
              hazardStripe={options.ledHazardStripe}
              triangleMode={options.ledTriangleMode}
              lensStrobe={options.ledLensStrobe}
              lensColor={options.ledLensColor}
              dotMatrix={options.ledDotMatrix}
              cellFillMode={options.ledCellFillMode ?? 'pattern'}
              moduleMask={modMaskArr}
              moduleColors={modColorsArr}
              moduleColorFlow={options.ledModuleColorFlow ?? 'fixed'}
              frameMode={options.ledFrameMode ?? 'frame_plus'}
              framePattern={options.ledFramePattern ?? 'solid'}
              frameColor={options.ledFrameColor ?? 'red'}
              dotColor={options.ledDotColor}
              dotCustomColor={options.ledDotCustomColor}
              dotIntensityPercent={options.ledDotIntensityPercent}
              crossFlarePercent={options.ledCrossFlarePercent ?? 100}
              audioSync={options.ledAudioSync}
              soundIndex={options.soundIndex}
              audioCycleStartPerfMs={audioCycleStartPerfMs}
              strobeSpeed={options.ledStrobeSpeed}
              showPriceCone={false}
            />
          </div>

          {/* LED·프레임 전용 제어 구역 */}
          <div className={alertTab === 'led' ? 'space-y-2.5' : 'hidden'}>
          {/* 전문가 원클릭 프리셋 (6종 · 모듈 내 혼색 방지 + 이전 버전처럼 렌즈 없이 깔끔하게 자동 패턴 작동) */}
          <div className="grid grid-cols-3 gap-1">
            <button
              type="button"
              onClick={() =>
                onChangeOptions({
                  ledPattern: 'steady_all',
                  ledEmission: 'localizer',
                  ledCellFillMode: 'pattern',
                  ledDotMatrix: 'full',
                  ledDotColor: 'auto',
                  ledDotIntensityPercent: 140,
                  ledLensEnabled: false,
                  ledBrightnessNit: 2800,
                  ledGlowPercent: 150,
                  ledSaturationPercent: 165,
                  ledModuleMask: [true, true, true, true, true, true, true, true],
                  ledModuleColors: [null, null, null, null, null, null, null, null],
                  ledModuleColorFlow: 'fixed',
                })
              }
              className="min-h-[32px] px-1 text-[10px] font-bold border border-[#ffb020]/85 bg-gradient-to-r from-[#2c1904] to-[#0a1929] text-[#ffe082] hover:border-white whitespace-nowrap"
            >
              전체 8모듈 상시
            </button>
            <button
              type="button"
              onClick={() =>
                onChangeOptions({
                  ledPattern: 'police',
                  ledColor: 'rb',
                  ledEmission: 'localizer',
                  ledHazardStripe: false,
                  ledCellFillMode: 'pattern',
                  ledDotMatrix: 'full',
                  ledDotColor: 'auto',
                  ledDotIntensityPercent: 140,
                  ledLensEnabled: false,
                  ledBrightnessNit: 3000,
                  ledGlowPercent: 165,
                  ledSaturationPercent: 165,
                  ledStrobeSpeed: 'urgent',
                  ledModuleMask: [true, true, true, true, true, true, true, true],
                  ledModuleColors: [null, null, null, null, null, null, null, null],
                  ledModuleColorFlow: 'fixed',
                })
              }
              className="min-h-[32px] px-1 text-[10px] font-bold border border-[#3b82f6]/80 bg-gradient-to-r from-[#24060b] to-[#061830] text-white hover:border-white whitespace-nowrap"
            >
              경찰 적·청
            </button>
            <button
              type="button"
              onClick={() =>
                onChangeOptions({
                  ledPattern: 'loc',
                  ledColor: 'r',
                  ledEmission: 'localizer',
                  ledHazardStripe: false,
                  ledCellFillMode: 'pattern',
                  ledDotMatrix: 'full',
                  ledDotColor: 'auto',
                  ledLensEnabled: false,
                  ledBrightnessNit: 2800,
                  ledGlowPercent: 160,
                  ledSaturationPercent: 160,
                  ledStrobeSpeed: 'urgent',
                  ledModuleMask: [true, true, true, true, true, true, true, true],
                  ledModuleColors: [null, null, null, null, null, null, null, null],
                  ledModuleColorFlow: 'fixed',
                })
              }
              className="min-h-[32px] px-1 text-[10px] font-bold border border-[#ff2a3d]/70 bg-[#1a050a] text-[#ff9aa4] hover:border-white whitespace-nowrap"
            >
              로컬라이저
            </button>
            <button
              type="button"
              onClick={() =>
                onChangeOptions({
                  ledPattern: 'st',
                  ledColor: 'r',
                  ledEmission: 'bloom',
                  ledHazardStripe: false,
                  ledCellFillMode: 'pattern',
                  ledDotMatrix: 'full',
                  ledDotColor: 'auto',
                  ledLensEnabled: false,
                  ledBrightnessNit: 3000,
                  ledGlowPercent: 150,
                  ledSaturationPercent: 170,
                  ledModuleMask: [true, true, true, true, true, true, true, true],
                  ledModuleColors: [null, null, null, null, null, null, null, null],
                  ledModuleColorFlow: 'fixed',
                })
              }
              className="min-h-[32px] px-1 text-[10px] font-bold border border-[#ffb020]/70 bg-[#241604] text-[#ffd479] hover:border-white whitespace-nowrap"
            >
              단색 탐조등
            </button>
            <button
              type="button"
              onClick={() =>
                onChangeOptions({
                  ledPattern: 'x',
                  ledColor: 'q',
                  ledEmission: 'bloom',
                  ledHazardStripe: true,
                  ledCellFillMode: 'pattern',
                  ledDotMatrix: 'full',
                  ledDotColor: 'auto',
                  ledTriangleMode: 'contrast',
                  ledLensEnabled: false,
                  ledBrightnessNit: 2600,
                  ledGlowPercent: 130,
                  ledSaturationPercent: 150,
                  ledStrobeSpeed: 'normal',
                  ledModuleMask: [true, true, true, true, true, true, true, true],
                  ledModuleColors: [null, null, null, null, null, null, null, null],
                  ledModuleColorFlow: 'fixed',
                })
              }
              className="min-h-[32px] px-1 text-[10px] font-bold border border-[#1d3345] bg-[#0a1018] text-[#f1f6ff] hover:border-[#5ce1ff] whitespace-nowrap"
            >
              4색 빗금
            </button>
            <button
              type="button"
              onClick={() =>
                onChangeOptions({
                  ledPattern: 'laser',
                  ledColor: 'c',
                  ledEmission: 'laser',
                  ledHazardStripe: false,
                  ledCellFillMode: 'pattern',
                  ledDotMatrix: 'full',
                  ledDotColor: 'auto',
                  ledLensEnabled: false,
                  ledBrightnessNit: 2800,
                  ledGlowPercent: 170,
                  ledSaturationPercent: 160,
                  ledStrobeSpeed: 'hyper',
                  ledModuleMask: [true, true, true, true, true, true, true, true],
                  ledModuleColors: [null, null, null, null, null, null, null, null],
                  ledModuleColorFlow: 'fixed',
                })
              }
              className="min-h-[32px] px-1 text-[10px] font-bold border border-[#5ce1ff]/70 bg-[#07202b] text-[#9eeeff] hover:border-white whitespace-nowrap"
            >
              레이저 스캔
            </button>
          </div>

          {/* 빗금 경고무늬 ON/OFF + 섬광 속도 (모바일 세로 줄바꿈 방지 2단 분리) */}
          <div className="space-y-1.5">
            <button
              type="button"
              aria-pressed={options.ledHazardStripe}
              onClick={() => onChangeOptions({ ledHazardStripe: !options.ledHazardStripe })}
              className={`min-h-[34px] w-full px-3 text-[11px] font-bold border whitespace-nowrap transition-colors ${
                options.ledHazardStripe
                  ? 'border-[#ffc400] bg-[#241b00] text-[#ffe066]'
                  : 'border-[#1d3345] bg-[#0a1018] text-[#9fb0c4]'
              }`}
            >
              빗금 경고무늬 (황색 셀 자동 빗금) · {options.ledHazardStripe ? '켜짐 ON' : '꺼짐 OFF'}
            </button>
            <div className="grid grid-cols-4 gap-1">
              {ALERT_STROBE_SPEEDS.map((sp) => (
                <button
                  key={sp.id}
                  type="button"
                  aria-pressed={options.ledStrobeSpeed === sp.id}
                  onClick={() => onChangeOptions({ ledStrobeSpeed: sp.id })}
                  className={`min-h-[34px] px-1 text-[10.5px] font-bold border transition-colors whitespace-nowrap ${
                    options.ledStrobeSpeed === sp.id
                      ? 'border-[#ff2a3d] bg-[#1a050a] text-[#ff8a95]'
                      : 'border-[#1d3345] bg-[#0a1018] text-[#cbd5e1]'
                  }`}
                >
                  {sp.label}
                </button>
              ))}
            </div>
          </div>

          {/* 삼각형 경고표시 섬광 모드 */}
          <div className="space-y-1">
            <div className="text-[10.5px] font-semibold text-[#9fb0c4]">삼각형 경고표시 섬광</div>
            <div className="grid grid-cols-4 gap-1">
              {ALERT_TRIANGLE_MODES.map((tm) => {
                const selected = options.ledTriangleMode === tm.id;
                return (
                  <button
                    key={tm.id}
                    type="button"
                    aria-pressed={selected}
                    onClick={() => onChangeOptions({ ledTriangleMode: tm.id })}
                    className={`min-h-[34px] px-1.5 text-[10.5px] font-bold border transition-colors ${
                      selected
                        ? 'border-[#ffb020] text-[#ffd479] bg-[#241604]'
                        : 'border-[#1d3345] text-[#f1f6ff] bg-[#0a1018] hover:border-[#5ce1ff]'
                    }`}
                  >
                    {tm.label}
                  </button>
                );
              })}
            </div>
          </div>

          {/* 8모듈 개별 빛 ON/OFF 및 개별 색상 지정 (M1~M8) */}
          <div className="space-y-2 rounded border border-[#1d3345] bg-[#060b12] p-2">
            <div className="space-y-1">
              <span className="text-[10.5px] font-semibold text-[#9fb0c4] block">
                8모듈 개별 빛 ON/OFF · 개별 색상 (M1~M8)
              </span>
              <div className="flex flex-wrap gap-1">
                {(
                  [
                    ['전체 켜기', [true, true, true, true, true, true, true, true]],
                    ['전체 끄기', [false, false, false, false, false, false, false, false]],
                    ['좌4', [true, true, true, true, false, false, false, false]],
                    ['우4', [false, false, false, false, true, true, true, true]],
                    ['홀수', [true, false, true, false, true, false, true, false]],
                    ['짝수', [false, true, false, true, false, true, false, true]],
                    ['양끝', [true, true, false, false, false, false, true, true]],
                    ['중앙', [false, false, true, true, true, true, false, false]],
                  ] as const
                ).map(([label, mask]) => (
                  <button
                    key={label}
                    type="button"
                    onClick={() => onChangeOptions({ ledModuleMask: [...mask] })}
                    className="px-1.5 py-0.5 text-[9.5px] font-bold border border-[#1e3a52] bg-[#0a1320] text-[#9eeeff] hover:border-white whitespace-nowrap"
                  >
                    {label}
                  </button>
                ))}
              </div>
            </div>

            {/* M1~M8 ON/OFF 토글 + 각 모듈 현재 색상 표시 스트립 */}
            <div className="grid grid-cols-8 gap-1">
              {[0, 1, 2, 3, 4, 5, 6, 7].map((mIdx) => {
                const enabled = modMaskArr[mIdx] !== false;
                const ovColor = isSafeHex(modColorsArr[mIdx]) ? modColorsArr[mIdx]! : null;
                const previewPal = getLedPalette(options.ledColor, options.ledCustomColor);
                const chipColor =
                  ovColor ||
                  (options.ledColor === 'rb'
                    ? mIdx < 4
                      ? '#ff1428'
                      : '#1f7bff'
                    : previewPal[mIdx % 4]);
                return (
                  <button
                    key={mIdx}
                    type="button"
                    aria-pressed={enabled}
                    onClick={() => {
                      const next = [...modMaskArr];
                      next[mIdx] = !enabled;
                      onChangeOptions({ ledModuleMask: next });
                    }}
                    className={`min-h-[34px] px-0.5 text-[9.5px] font-hud-num font-bold border flex flex-col items-center justify-between py-1 transition-colors ${
                      enabled
                        ? 'border-[#5ce1ff]/80 bg-[#081a26] text-white'
                        : 'border-[#1f2937] bg-[#06080d] text-[#4b5563]'
                    }`}
                  >
                    <span>M{mIdx + 1}</span>
                    <span
                      className="w-full h-[5px] rounded-[1px]"
                      style={{
                        backgroundColor: enabled ? chipColor : '#111827',
                        boxShadow: enabled ? `0 0 6px ${chipColor}` : undefined,
                      }}
                    />
                  </button>
                );
              })}
            </div>

            {/* 8모듈 색상 일괄 프리셋 */}
            <div className="flex flex-wrap gap-1 pt-0.5">
              {ALERT_MODULE_COLOR_PRESETS.map((preset) => (
                <button
                  key={preset.id}
                  type="button"
                  onClick={() => onChangeOptions({ ledModuleColors: [...preset.colors] })}
                  className="px-1.5 py-1 text-[9.5px] font-bold border border-[#2b3f63] bg-[#0b1322] text-[#dcebff] hover:border-[#ffb020] whitespace-nowrap"
                >
                  {preset.label}
                </button>
              ))}
            </div>

            {/* 8모듈 색상 자동 흐름 / 교차·순차 전환 (4색 빗금처럼 모든 색상에서 차례대로 회전) */}
            <div className="space-y-1 pt-1.5 border-t border-[#162536]">
              <div className="flex items-center justify-between gap-2">
                <span className="text-[10px] font-semibold text-[#5ce1ff]">
                  8모듈 색상 흐름 · 교차 / 순차 전환
                </span>
                <span className="text-[9.5px] text-[#ffd479] font-bold">
                  {ALERT_MODULE_COLOR_FLOWS.find((f) => f.id === (options.ledModuleColorFlow ?? 'fixed'))?.label ?? '고정'}
                </span>
              </div>
              <div className="grid grid-cols-3 gap-1">
                {ALERT_MODULE_COLOR_FLOWS.map((flow) => {
                  const active = (options.ledModuleColorFlow ?? 'fixed') === flow.id;
                  return (
                    <button
                      key={flow.id}
                      type="button"
                      aria-pressed={active}
                      onClick={() => onChangeOptions({ ledModuleColorFlow: flow.id })}
                      className={`min-h-[30px] px-1 text-[10px] font-bold border transition-colors whitespace-nowrap ${
                        active
                          ? 'border-[#5ce1ff] bg-[#072433] text-[#9eeeff] shadow-[0_0_8px_rgba(92,225,255,0.28)]'
                          : 'border-[#1d3345] bg-[#0a1018] text-[#cbd5e1] hover:border-[#5ce1ff]'
                      }`}
                    >
                      {flow.label}
                    </button>
                  );
                })}
              </div>
            </div>

            {/* 모듈별 개별 색상 지정기 */}
            <div className="space-y-1.5 pt-1 border-t border-[#162536]">
              <div className="flex items-center justify-between gap-2">
                <span className="text-[10px] font-semibold text-[#ffd479]">
                  개별 색 편집 대상: {selectedModTarget === 'all' ? '전체 (M1~M8)' : `M${selectedModTarget + 1}`}
                </span>
                <button
                  type="button"
                  onClick={() => {
                    if (selectedModTarget === 'all') {
                      onChangeOptions({ ledModuleColors: [null, null, null, null, null, null, null, null] });
                    } else {
                      const next = [...modColorsArr];
                      next[selectedModTarget] = null;
                      onChangeOptions({ ledModuleColors: next });
                    }
                  }}
                  className="px-1.5 py-0.5 text-[9.5px] font-bold border border-[#334155] bg-[#0d1420] text-[#cbd5e1] hover:border-white"
                >
                  패턴색 복귀
                </button>
              </div>
              <div className="grid grid-cols-9 gap-1">
                <button
                  type="button"
                  onClick={() => setSelectedModTarget('all')}
                  className={`min-h-[26px] text-[9px] font-bold border ${
                    selectedModTarget === 'all'
                      ? 'border-[#ffb020] bg-[#2a1b02] text-[#ffe066]'
                      : 'border-[#1d3345] bg-[#0a1018] text-[#9fb0c4]'
                  }`}
                >
                  전체
                </button>
                {[0, 1, 2, 3, 4, 5, 6, 7].map((mIdx) => (
                  <button
                    key={mIdx}
                    type="button"
                    onClick={() => setSelectedModTarget(mIdx)}
                    className={`min-h-[26px] text-[9px] font-hud-num font-bold border ${
                      selectedModTarget === mIdx
                        ? 'border-[#ffb020] bg-[#2a1b02] text-[#ffe066]'
                        : 'border-[#1d3345] bg-[#0a1018] text-[#9fb0c4]'
                    }`}
                  >
                    {mIdx + 1}
                  </button>
                ))}
              </div>
              <div className="flex flex-wrap items-center gap-1.5">
                {ALERT_CUSTOM_COLOR_SWATCHES.map((hex) => (
                  <button
                    key={`mod-${hex}`}
                    type="button"
                    aria-label={`모듈 색 ${hex}`}
                    onClick={() => {
                      if (selectedModTarget === 'all') {
                        onChangeOptions({
                          ledModuleColors: [hex, hex, hex, hex, hex, hex, hex, hex],
                          ledModuleMask: [true, true, true, true, true, true, true, true],
                        });
                      } else {
                        const nextC = [...modColorsArr];
                        nextC[selectedModTarget] = hex;
                        const nextM = [...modMaskArr];
                        nextM[selectedModTarget] = true;
                        onChangeOptions({ ledModuleColors: nextC, ledModuleMask: nextM });
                      }
                    }}
                    className="w-5 h-5 rounded-full border border-white/40 hover:scale-110 transition-transform"
                    style={{ backgroundColor: hex, boxShadow: `0 0 6px ${hex}88` }}
                  />
                ))}
                <input
                  type="color"
                  aria-label="선택 모듈 직접 색상"
                  value={
                    selectedModTarget !== 'all' && isSafeHex(modColorsArr[selectedModTarget])
                      ? modColorsArr[selectedModTarget]!
                      : '#00f0ff'
                  }
                  onChange={(e) => {
                    const hex = e.target.value;
                    if (selectedModTarget === 'all') {
                      onChangeOptions({ ledModuleColors: [hex, hex, hex, hex, hex, hex, hex, hex] });
                    } else {
                      const nextC = [...modColorsArr];
                      nextC[selectedModTarget] = hex;
                      const nextM = [...modMaskArr];
                      nextM[selectedModTarget] = true;
                      onChangeOptions({ ledModuleColors: nextC, ledModuleMask: nextM });
                    }
                  }}
                  className="w-6 h-6 p-0 border border-[#1d3345] bg-transparent cursor-pointer"
                />
              </div>
            </div>
          </div>

          {/* 발광 패턴 (18종 · 렌즈 8종 연동 구동 · 좁은 모바일 화면 3열) */}
          <div className="space-y-1">
            <div className="flex flex-wrap items-center justify-between gap-1">
              <span className="text-[10.5px] font-semibold text-[#9fb0c4]">발광 패턴 (18종 · 렌즈 동시 연동)</span>
              <span className="text-[9.5px] text-[#5ce1ff]">적·청 선택 시 경찰차 패턴 자동 분리</span>
            </div>
            <div className="grid grid-cols-3 gap-1">
              {ALERT_LED_PATTERNS.map((pat) => {
                const selected = options.ledPattern === pat.id;
                const isPolice =
                  pat.id === 'police' || pat.id === 'police_chase' || pat.id === 'police_alt';
                const isSteadyAll = pat.id === 'steady_all';
                return (
                  <button
                    key={pat.id}
                    type="button"
                    aria-pressed={selected}
                    onClick={() => onChangeOptions({ ledPattern: pat.id })}
                    className={`min-h-[34px] px-1 text-[10.5px] font-bold border transition-colors whitespace-nowrap ${
                      selected
                        ? isPolice
                          ? 'border-[#3b82f6] text-white bg-gradient-to-r from-[#2c060d] to-[#082140] shadow-[0_0_8px_rgba(59,130,246,0.4)]'
                          : isSteadyAll
                            ? 'border-[#ffb020] text-[#ffe082] bg-[#2a1b02]'
                            : 'border-[#ff2a3d] text-[#ff8a95] bg-[#1a050a]'
                        : isPolice
                          ? 'border-[#2b3f63] text-[#bfe0ff] bg-[#091224] hover:border-[#3b82f6]'
                          : isSteadyAll
                            ? 'border-[#6e4c0e] text-[#ffd479] bg-[#1b1203] hover:border-[#ffb020]'
                            : 'border-[#1d3345] text-[#f1f6ff] bg-[#0a1018] hover:border-[#5ce1ff]'
                    }`}
                  >
                    {pat.label}
                  </button>
                );
              })}
            </div>
          </div>

          {/* 강한 빛 발산 옵션 (4종) */}
          <div className="space-y-1">
            <div className="text-[10.5px] font-semibold text-[#9fb0c4]">빛 발산 · 레이저 강도</div>
            <div className="grid grid-cols-2 gap-1.5">
              {ALERT_LED_EMISSIONS.map((em) => {
                const selected = options.ledEmission === em.id;
                return (
                  <button
                    key={em.id}
                    type="button"
                    aria-pressed={selected}
                    onClick={() => onChangeOptions({ ledEmission: em.id })}
                    className={`min-h-[34px] px-2 text-[11px] font-bold border transition-colors ${
                      selected
                        ? 'border-[#ffb020] text-[#ffd479] bg-[#241604]'
                        : 'border-[#1d3345] text-[#f1f6ff] bg-[#0a1018] hover:border-[#5ce1ff]'
                    }`}
                  >
                    {em.label}
                  </button>
                );
              })}
            </div>
          </div>

          {/* 8모듈 하우징 프레임(빨강 주영역 · 외곽 + 7개 격벽) 전용 제어 엔진 */}
          <div className="space-y-2 rounded border border-[#ff1428]/70 bg-[#140408] p-2.5">
            <div className="flex flex-wrap items-center justify-between gap-1.5">
              <span className="text-[11px] font-bold text-[#ff8a95]">
                하우징 프레임 발광 (빨강 주영역 · 외곽+7격벽)
              </span>
              <button
                type="button"
                onClick={() =>
                  onChangeOptions({
                    ledFrameMode: 'frame_white_cells',
                    ledFramePattern: 'solid',
                    ledFrameColor: 'red',
                    ledFrameIntensityPercent: 150,
                    ledLensEnabled: false,
                    ledHazardStripe: false,
                    ledModuleMask: [true, true, true, true, true, true, true, true],
                  })
                }
                className="px-2 py-0.5 text-[9.5px] font-bold border border-[#ff2a3d] bg-[#2a060e] text-white hover:border-[#ffe066] whitespace-nowrap"
              >
                첨부 예시 스타일 적용 (빨강 프레임+백색 4x3)
              </button>
            </div>

            {/* 프레임 모드 (4종) */}
            <div className="grid grid-cols-2 gap-1">
              {ALERT_FRAME_MODES.map((fm) => {
                const active = (options.ledFrameMode ?? 'frame_plus') === fm.id;
                return (
                  <button
                    key={fm.id}
                    type="button"
                    aria-pressed={active}
                    onClick={() => onChangeOptions({ ledFrameMode: fm.id })}
                    className={`min-h-[30px] px-1.5 text-[10px] font-bold border transition-colors whitespace-nowrap ${
                      active
                        ? 'border-[#ff2a3d] bg-[#330812] text-white shadow-[0_0_8px_rgba(255,20,40,0.45)]'
                        : 'border-[#33151e] bg-[#0a0508] text-[#cbd5e1] hover:border-[#ff4a5c]'
                    }`}
                  >
                    {fm.label}
                  </button>
                );
              })}
            </div>

            {/* 프레임 발광 패턴 (12종) */}
            <div className={`space-y-1 ${(options.ledFrameMode ?? 'frame_plus') === 'off' ? 'opacity-45' : ''}`}>
              <span className="text-[10px] font-semibold text-[#ffd479] block">
                프레임 발광 패턴 (12종)
              </span>
              <div className="grid grid-cols-3 gap-1">
                {ALERT_FRAME_PATTERNS.map((fp) => {
                  const active = (options.ledFramePattern ?? 'solid') === fp.id;
                  return (
                    <button
                      key={fp.id}
                      type="button"
                      aria-pressed={active}
                      onClick={() =>
                        onChangeOptions({
                          ledFrameMode:
                            (options.ledFrameMode ?? 'frame_plus') === 'off'
                              ? 'frame_plus'
                              : options.ledFrameMode,
                          ledFramePattern: fp.id,
                        })
                      }
                      className={`min-h-[28px] px-1 text-[9.5px] font-bold border transition-colors whitespace-nowrap ${
                        active
                          ? 'border-[#ffc400] bg-[#2c1d02] text-[#ffe066]'
                          : 'border-[#2f161f] bg-[#0a0608] text-[#cbd5e1] hover:border-[#ffc400]'
                      }`}
                    >
                      {fp.label}
                    </button>
                  );
                })}
              </div>
            </div>

            {/* 프레임 색상 (10종 + 컬러피커) */}
            <div className={`space-y-1 ${(options.ledFrameMode ?? 'frame_plus') === 'off' ? 'opacity-45' : ''}`}>
              <span className="text-[10px] font-semibold text-[#ff9aa4] block">
                프레임 주영역 색상 (10종)
              </span>
              <div className="flex flex-wrap items-center gap-1">
                {ALERT_FRAME_COLORS.map((fc) => {
                  const active = (options.ledFrameColor ?? 'red') === fc.id;
                  return (
                    <button
                      key={fc.id}
                      type="button"
                      aria-pressed={active}
                      onClick={() => onChangeOptions({ ledFrameColor: fc.id })}
                      className={`min-h-[26px] px-1.5 text-[9.5px] font-bold border flex items-center gap-1 transition-colors whitespace-nowrap ${
                        active
                          ? 'border-white bg-[#2c0912] text-white'
                          : 'border-[#2f161f] bg-[#0a0608] text-[#cbd5e1] hover:border-[#ff4a5c]'
                      }`}
                    >
                      <span
                        className="w-2.5 h-2.5 rounded-full border border-white/50 shrink-0"
                        style={{
                          background:
                            fc.id === 'rb'
                              ? 'linear-gradient(90deg,#ff1428 50%,#1f7bff 50%)'
                              : fc.id === 'auto'
                                ? 'conic-gradient(#ff1428,#ffc400,#00e5ff,#b042ff,#ff1428)'
                                : fc.id === 'custom'
                                  ? options.ledFrameCustomColor ?? '#ff1428'
                                  : fc.hex,
                        }}
                      />
                      {fc.label}
                    </button>
                  );
                })}
                <input
                  type="color"
                  aria-label="프레임 직접 색상"
                  value={options.ledFrameCustomColor ?? '#ff1428'}
                  onChange={(e) =>
                    onChangeOptions({ ledFrameColor: 'custom', ledFrameCustomColor: e.target.value })
                  }
                  className="w-6 h-6 p-0 border border-[#3a1a24] bg-transparent cursor-pointer"
                />
              </div>
            </div>

            {/* 프레임 광도 슬라이더 */}
            <label className="block space-y-0.5 pt-0.5">
              <div className="flex items-center justify-between text-[10px]">
                <span className="text-[#ff9aa4]">프레임 발광 강도</span>
                <b className="font-hud-num text-white">{options.ledFrameIntensityPercent ?? 140}%</b>
              </div>
              <input
                type="range"
                min={50}
                max={200}
                step={5}
                value={options.ledFrameIntensityPercent ?? 140}
                onChange={(e) =>
                  onChangeOptions({ ledFrameIntensityPercent: Number(e.target.value) })
                }
                className="w-full accent-[#ff1428]"
              />
            </label>
          </div>

          {/* 네모칸 색상 모드 (18종 색패턴 · 단색 / 색상 변경 + 광원없는 테두리 발광) */}
          <div className="space-y-1.5">
            <div className="flex flex-wrap items-center justify-between gap-1">
              <span className="text-[10.5px] font-semibold text-[#9fb0c4]">
                네모칸 색상 모드 · 18종 색패턴 / 단색
              </span>
              <button
                type="button"
                aria-pressed={(options.ledCellFillMode ?? 'pattern') === 'frame'}
                onClick={() =>
                  onChangeOptions({
                    ledCellFillMode: (options.ledCellFillMode ?? 'pattern') === 'frame' ? 'pattern' : 'frame',
                  })
                }
                className={`px-2 py-0.5 text-[9.5px] font-bold border transition-colors whitespace-nowrap ${
                  (options.ledCellFillMode ?? 'pattern') === 'frame'
                    ? 'border-[#5ce1ff] bg-[#062433] text-[#9eeeff] shadow-[0_0_8px_rgba(92,225,255,0.3)]'
                    : 'border-[#334155] bg-[#0a1018] text-[#cbd5e1] hover:border-[#5ce1ff]'
                }`}
              >
                {(options.ledCellFillMode ?? 'pattern') === 'frame'
                  ? '✓ 셀 테두리만 발광 중'
                  : '셀 테두리만 발광'}
              </button>
            </div>
            <div className="grid grid-cols-3 gap-1">
              {ALERT_LED_COLORS.map((col) => {
                const selected = options.ledColor === col.id;
                const swatchBg =
                  col.id === 'q'
                    ? 'linear-gradient(90deg,#ff1f33 33%,#fff 33% 66%,#ffb000 66%)'
                    : col.id === 'rb'
                      ? 'linear-gradient(90deg,#ff1428 50%,#1f7bff 50%)'
                      : col.id === 'rw'
                        ? 'linear-gradient(90deg,#ff1428 50%,#fff 50%)'
                        : col.id === 'rbyw'
                          ? 'linear-gradient(90deg,#ff1428 25%,#1f7bff 25% 50%,#ffc400 50% 75%,#fff 75%)'
                          : col.id === 'fire'
                            ? 'linear-gradient(90deg,#ff1428,#ff5500,#ffb800)'
                            : col.id === 'emerald'
                              ? 'linear-gradient(90deg,#00e676,#fff,#00e5ff)'
                              : col.id === 'hazard'
                                ? 'repeating-linear-gradient(-45deg,#ffc400 0 3px,#0a0c10 3px 6px)'
                                : col.id === 'cyber'
                                  ? 'linear-gradient(90deg,#00f0ff,#ff2a85,#9c4dff)'
                                  : col.id === 'violet'
                                    ? 'linear-gradient(90deg,#b042ff,#fff,#ff2a85)'
                                    : col.id === 'ice'
                                      ? 'linear-gradient(90deg,#80f5ff,#1f7bff,#fff)'
                                      : col.id === 'police_tri'
                                        ? 'linear-gradient(90deg,#ff1428 33%,#fff 33% 66%,#1f7bff 66%)'
                                        : col.id === 'aurora'
                                          ? 'linear-gradient(90deg,#ff1428,#ff6a00,#ffc400,#00e676,#00f0ff,#1f7bff,#b042ff,#ff2a85)'
                                          : col.id === 'cycle'
                                            ? 'conic-gradient(#ff1428,#ffb000,#00e5ff,#c42bff,#ff1428)'
                                            : col.id === 'custom'
                                              ? options.ledCustomColor
                                              : col.palette[0];
                return (
                  <button
                    key={col.id}
                    type="button"
                    aria-pressed={selected}
                    onClick={() => onChangeOptions({ ledColor: col.id })}
                    className={`min-h-[32px] px-1.5 text-[10px] font-bold border flex items-center gap-1 transition-colors whitespace-nowrap ${
                      selected
                        ? 'border-[#ff2a3d] text-[#ff8a95] bg-[#1a050a] shadow-[0_0_8px_rgba(255,42,61,0.3)]'
                        : 'border-[#1d3345] text-[#f1f6ff] bg-[#0a1018] hover:border-[#5ce1ff]'
                    }`}
                  >
                    <span
                      className="w-2.5 h-2.5 rounded-full border border-white/50 shrink-0"
                      style={{ background: swatchBg }}
                    />
                    <span className="truncate">{col.label}</span>
                  </button>
                );
              })}
            </div>

            {/* 직접 단색 변경 스와치 + 컬러피커 */}
            <div className="flex items-center gap-1.5 pt-1 flex-wrap">
              <span className="text-[10px] text-[#9fb0c4] mr-0.5">단색 직접 지정:</span>
              {ALERT_CUSTOM_COLOR_SWATCHES.map((hex) => {
                const active = options.ledColor === 'custom' && options.ledCustomColor.toLowerCase() === hex.toLowerCase();
                return (
                  <button
                    key={hex}
                    type="button"
                    aria-label={`단색 ${hex}`}
                    onClick={() => onChangeOptions({ ledColor: 'custom', ledCustomColor: hex })}
                    className={`w-5 h-5 rounded-full border transition-transform ${
                      active ? 'border-white scale-110 ring-2 ring-[#5ce1ff]' : 'border-white/30'
                    }`}
                    style={{ backgroundColor: hex }}
                  />
                );
              })}
              <input
                type="color"
                aria-label="직접 색상 선택기"
                value={options.ledCustomColor}
                onChange={(e) => onChangeOptions({ ledColor: 'custom', ledCustomColor: e.target.value })}
                className="w-6 h-6 p-0 border border-[#1d3345] bg-transparent cursor-pointer"
              />
            </div>
          </div>
          </div>

          {/* 렌즈·광원 전용 제어 구역 */}
          <div className={alertTab === 'lens' ? 'space-y-2.5' : 'hidden'}>
          {/* 모듈 렌즈 표시 ON/OFF + 전문 동적 광학 모듈 렌즈 형태 (16종) */}
          <div className="space-y-1.5">
            <div className="flex items-center justify-between gap-2">
              <span className="text-[10.5px] font-semibold text-[#9fb0c4]">
                광학 모듈 렌즈 형태 (16종 · 경보·재난 단색)
              </span>
              <button
                type="button"
                aria-pressed={options.ledLensEnabled}
                onClick={() => onChangeOptions({ ledLensEnabled: !options.ledLensEnabled })}
                className={`min-h-[26px] px-2.5 text-[10px] font-bold border transition-colors ${
                  options.ledLensEnabled
                    ? 'border-[#5ce1ff] text-[#9eeeff] bg-[#07202b]'
                    : 'border-[#334155] text-[#94a3b8] bg-[#0a0f16]'
                }`}
              >
                렌즈 {options.ledLensEnabled ? '켜짐 ON' : '꺼짐 OFF'}
              </button>
            </div>
            <div className={`grid grid-cols-4 gap-1.5 ${options.ledLensEnabled ? '' : 'opacity-45'}`}>
              {ALERT_LED_LENS_STYLES.map((lens) => {
                const selected = options.ledLensEnabled && options.ledLensStyle === lens.id;
                return (
                  <button
                    key={lens.id}
                    type="button"
                    aria-pressed={selected}
                    onClick={() => onChangeOptions({ ledLensEnabled: true, ledLensStyle: lens.id })}
                    className={`min-h-[46px] px-1 py-1 text-[10px] font-bold border flex flex-col items-center justify-center gap-0.5 transition-colors ${
                      selected
                        ? 'border-[#5ce1ff] text-[#9eeeff] bg-[#07202b] shadow-[0_0_8px_rgba(92,225,255,0.28)]'
                        : 'border-[#1d3345] text-[#f1f6ff] bg-[#0a1018] hover:border-[#5ce1ff]'
                    }`}
                  >
                    <span className="flex items-center justify-center w-5 h-5 text-white">
                      {renderOpticalLensSvg(lens.id, {
                        className: lens.id === 'slit' ? 'w-5 h-3.5' : 'w-4 h-4',
                        modIdx: 1,
                        triangleMode: 'contrast',
                      })}
                    </span>
                    <span className="leading-tight whitespace-nowrap">{lens.label}</span>
                  </button>
                );
              })}
            </div>
          </div>

          {/* 광학 모듈 렌즈 점멸 방식 (5종) */}
          <div className="space-y-1">
            <div className="text-[10.5px] font-semibold text-[#9fb0c4]">광학 모듈 렌즈 점멸</div>
            <div className="flex flex-wrap gap-1.5">
              {ALERT_LENS_STROBE_MODES.map((m) => {
                const selected = options.ledLensStrobe === m.id;
                return (
                  <button
                    key={m.id}
                    type="button"
                    aria-pressed={selected}
                    onClick={() => onChangeOptions({ ledLensStrobe: m.id })}
                    className={`min-h-[32px] px-2 text-[10.5px] font-bold border transition-colors ${
                      selected
                        ? 'border-[#5ce1ff] text-[#9eeeff] bg-[#07202b]'
                        : 'border-[#1d3345] text-[#f1f6ff] bg-[#0a1018] hover:border-[#5ce1ff]'
                    }`}
                  >
                    {m.label}
                  </button>
                );
              })}
            </div>
          </div>

          {/* 광학 모듈 렌즈 독립 색상 */}
          <div className="space-y-1">
            <div className="text-[10.5px] font-semibold text-[#9fb0c4]">광학 모듈 렌즈 색 변경</div>
            <div className="flex flex-wrap gap-1.5">
              {ALERT_LENS_COLORS.map((lc) => {
                const selected = options.ledLensColor === lc.id;
                return (
                  <button
                    key={lc.id}
                    type="button"
                    aria-pressed={selected}
                    onClick={() => onChangeOptions({ ledLensColor: lc.id })}
                    className={`min-h-[30px] px-2 text-[10.5px] font-bold border flex items-center gap-1 transition-colors ${
                      selected
                        ? 'border-[#ffb020] text-[#ffd479] bg-[#241604]'
                        : 'border-[#1d3345] text-[#f1f6ff] bg-[#0a1018] hover:border-[#5ce1ff]'
                    }`}
                  >
                    {lc.id !== 'auto' && (
                      <span
                        className="w-2.5 h-2.5 rounded-full border border-white/40 shrink-0"
                        style={{
                          background:
                            lc.id === 'cycle'
                              ? 'conic-gradient(#ff1428,#ffc400,#18ff6d,#00e5ff,#c42bff,#ff1428)'
                              : lc.id === 'custom'
                                ? options.ledLensCustomColor
                                : lc.hex,
                        }}
                      />
                    )}
                    {lc.label}
                  </button>
                );
              })}
              <input
                type="color"
                aria-label="렌즈 직접 색상 선택"
                value={options.ledLensCustomColor}
                onChange={(e) => onChangeOptions({ ledLensColor: 'custom', ledLensCustomColor: e.target.value })}
                className="w-7 h-7 p-0 border border-[#1d3345] bg-transparent cursor-pointer"
              />
            </div>
          </div>

          {/* 원형 LED 알갱이 발광 · 네모칸 내부 광학 제어 (이전 버전 선명 다이오드 복원) */}
          <div className="space-y-2 rounded border border-[#ff2a3d]/60 bg-[#120409] p-2.5">
            <div className="flex items-start justify-between gap-2">
              <div className="space-y-0.5">
                <div className="flex items-center gap-1.5">
                  <span
                    className="w-3 h-3 rounded-full border border-white/80 shrink-0"
                    style={{
                      background:
                        options.ledDotColor === 'cycle'
                          ? 'conic-gradient(#ff1428,#ffc400,#18ff6d,#00f0ff,#d44bff,#ff1428)'
                          : activeDotHex || '#ff1428',
                      boxShadow: `0 0 8px ${activeDotHex || '#ff1428'}`,
                    }}
                  />
                  <span className="text-[11px] font-bold text-[#ff9aa4]">
                    원형 LED 알갱이 발광 · 네모칸 내부 발광 모드
                  </span>
                </div>
                <div className="text-[9.5px] text-[#ffd479]">
                  {activeFillLabel} · {activeDotLabel}
                </div>
              </div>
              <span className="font-hud-num text-[10px] text-white whitespace-nowrap shrink-0">
                {Math.min(200, options.ledDotIntensityPercent)}% · {options.ledDotPulseSpeedMs}ms
              </span>
            </div>

            {/* 네모칸 내부 채움 빛 모드 (좁은 모바일 화면 2x2 잘림 방지) */}
            <div className="space-y-1">
              <div className="flex flex-wrap items-center justify-between gap-1">
                <span className="text-[10px] font-semibold text-[#ffd479]">네모칸 내부 발광 모드</span>
                <button
                  type="button"
                  onClick={() =>
                    onChangeOptions({
                      ledCellFillMode: 'dot',
                      ledDotMatrix: options.ledDotMatrix === 'off' ? 'full' : options.ledDotMatrix,
                    })
                  }
                  className="px-2 py-0.5 text-[9.5px] font-bold border border-[#5ce1ff]/70 bg-[#07202b] text-[#9eeeff] hover:border-white whitespace-nowrap"
                >
                  알갱이 색을 칸 내부에도 채우기
                </button>
              </div>
              <div className="grid grid-cols-3 gap-1">
                {ALERT_CELL_FILL_MODES.map((fm) => {
                  const selected = (options.ledCellFillMode ?? 'pattern') === fm.id;
                  const isFrame = fm.id === 'frame';
                  return (
                    <button
                      key={fm.id}
                      type="button"
                      aria-pressed={selected}
                      onClick={() => onChangeOptions({ ledCellFillMode: fm.id })}
                      className={`min-h-[32px] px-1.5 text-[10px] font-bold border transition-colors whitespace-nowrap ${
                        selected
                          ? isFrame
                            ? 'border-[#5ce1ff] text-[#9eeeff] bg-[#062433] shadow-[0_0_8px_rgba(92,225,255,0.28)]'
                            : 'border-[#ffc400] text-[#ffe066] bg-[#2a1b02]'
                          : 'border-[#2c151c] text-[#cbd5e1] bg-[#0a0608] hover:border-[#ffc400]'
                      }`}
                    >
                      {fm.label}
                    </button>
                  );
                })}
              </div>
            </div>

            {/* 원형 LED 알갱이 발광 모드 */}
            <div className="space-y-1">
              <div className="text-[10px] font-semibold text-[#ff9aa4]">원형 LED 알갱이 발광</div>
              <div className="grid grid-cols-3 gap-1">
                {ALERT_DOT_MATRIX_MODES.map((dm) => {
                  const selected = options.ledDotMatrix === dm.id;
                  return (
                    <button
                      key={dm.id}
                      type="button"
                      aria-pressed={selected}
                      onClick={() => onChangeOptions({ ledDotMatrix: dm.id })}
                      className={`min-h-[32px] px-1.5 text-[10.5px] font-bold border transition-colors ${
                        selected
                          ? 'border-white text-white bg-[#ff2a3d]/35 shadow-[0_0_10px_rgba(255,42,61,0.55)]'
                          : 'border-[#2c151c] text-[#f1f6ff] bg-[#0a0608] hover:border-[#ff8a95]'
                      }`}
                    >
                      {dm.label}
                    </button>
                  );
                })}
              </div>
            </div>

            {/* 알갱이 독립 색상 변경 */}
            <div className="flex flex-wrap items-center gap-1.5">
              {ALERT_DOT_COLORS.map((dc) => {
                const selected = options.ledDotColor === dc.id;
                return (
                  <button
                    key={dc.id}
                    type="button"
                    aria-pressed={selected}
                    onClick={() => onChangeOptions({ ledDotColor: dc.id })}
                    className={`min-h-[28px] px-2 text-[10px] font-bold border flex items-center gap-1 transition-colors ${
                      selected
                        ? 'border-white text-white bg-[#241604]'
                        : 'border-[#2c151c] text-[#cbd5e1] bg-[#0a0608] hover:border-[#5ce1ff]'
                    }`}
                  >
                    {dc.id !== 'auto' && (
                      <span
                        className="w-2.5 h-2.5 rounded-full border border-white/60 shrink-0"
                        style={{
                          background:
                            dc.id === 'cycle'
                              ? 'conic-gradient(#ff1428,#ffc400,#18ff6d,#00f0ff,#d44bff,#ff1428)'
                              : dc.id === 'custom'
                                ? options.ledDotCustomColor
                                : dc.hex,
                          boxShadow: dc.id !== 'cycle' ? `0 0 6px ${dc.id === 'custom' ? options.ledDotCustomColor : dc.hex}` : undefined,
                        }}
                      />
                    )}
                    {dc.label}
                  </button>
                );
              })}
              <input
                type="color"
                aria-label="원형 알갱이 직접 색상 선택"
                value={options.ledDotCustomColor}
                onChange={(e) => onChangeOptions({ ledDotColor: 'custom', ledDotCustomColor: e.target.value })}
                className="w-6 h-6 p-0 border border-[#2c151c] bg-transparent cursor-pointer"
              />
            </div>

            {/* 레이저 강도 / 빛 펄스 속도 / 빛 펄스 깊이 슬라이더 */}
            <div className="space-y-1.5 pt-1">
              <label className="grid gap-0.5 text-[10.5px] text-[#ffd7db]">
                <span className="flex items-center justify-between gap-2">
                  <span>알갱이 레이저 광도 (주 발광 강도)</span>
                  <span className="flex items-center gap-1.5">
                    <span className="text-[9.5px] font-semibold text-[#ffcf70]">
                      {options.ledDotIntensityPercent <= 100
                        ? '개별 알갱이 선명'
                        : options.ledDotIntensityPercent <= 150
                          ? '고휘도 선명 코어'
                          : '레이저 다이오드 극광'}
                    </span>
                    <b className="font-hud-num text-white">{Math.min(200, options.ledDotIntensityPercent)}%</b>
                  </span>
                </span>
                <input
                  type="range"
                  min={50}
                  max={200}
                  step={10}
                  value={Math.min(200, options.ledDotIntensityPercent)}
                  onChange={(e) => onChangeOptions({ ledDotIntensityPercent: Number(e.target.value) })}
                  className="w-full accent-[#ffffff]"
                />
              </label>

              <label className="grid gap-0.5 text-[10.5px] text-[#ffd7db]">
                <span className="flex items-center justify-between">
                  <span>빛 펄스 속도 (빠름 ← → 느림)</span>
                  <b className="font-hud-num text-[#ffd479]">{(options.ledDotPulseSpeedMs / 1000).toFixed(2)}초</b>
                </span>
                <input
                  type="range"
                  min={200}
                  max={2000}
                  step={50}
                  value={options.ledDotPulseSpeedMs}
                  onChange={(e) => onChangeOptions({ ledDotPulseSpeedMs: Number(e.target.value) })}
                  className="w-full accent-[#ffb020]"
                />
              </label>

              <label className="grid gap-0.5 text-[10.5px] text-[#ffd7db]">
                <span className="flex items-center justify-between">
                  <span>빛 펄스 깊이 (명암 깜빡임 폭)</span>
                  <b className="font-hud-num text-[#5ce1ff]">{options.ledDotPulseDepthPercent}%</b>
                </span>
                <input
                  type="range"
                  min={0}
                  max={100}
                  step={5}
                  value={options.ledDotPulseDepthPercent}
                  onChange={(e) => onChangeOptions({ ledDotPulseDepthPercent: Number(e.target.value) })}
                  className="w-full accent-[#5ce1ff]"
                />
              </label>

              <label className="grid gap-0.5 text-[10.5px] text-[#ffd7db] pt-1 border-t border-[#3b1520]">
                <span className="flex items-center justify-between gap-2">
                  <span>각 모듈 중앙 십자가 후광 밝기</span>
                  <span className="flex items-center gap-1.5">
                    <span className="text-[9.5px] font-semibold text-[#9eeeff]">
                      {(options.ledCrossFlarePercent ?? 100) === 0
                        ? '완전 끔'
                        : (options.ledCrossFlarePercent ?? 100) <= 60
                          ? '은은함'
                          : (options.ledCrossFlarePercent ?? 100) <= 130
                            ? '표준'
                            : '극강 십자 섬광'}
                    </span>
                    <b className="font-hud-num text-white">{options.ledCrossFlarePercent ?? 100}%</b>
                  </span>
                </span>
                <input
                  type="range"
                  min={0}
                  max={200}
                  step={10}
                  value={options.ledCrossFlarePercent ?? 100}
                  onChange={(e) => onChangeOptions({ ledCrossFlarePercent: Number(e.target.value) })}
                  className="w-full accent-[#ffe066]"
                />
                <div className="grid grid-cols-4 gap-1 pt-0.5">
                  {[
                    ['끔 0%', 0],
                    ['약 50%', 50],
                    ['표준 100%', 100],
                    ['극강 200%', 200],
                  ].map(([label, val]) => (
                    <button
                      key={String(val)}
                      type="button"
                      onClick={() => onChangeOptions({ ledCrossFlarePercent: val as number })}
                      className={`min-h-[24px] text-[9.5px] font-bold border ${
                        (options.ledCrossFlarePercent ?? 100) === val
                          ? 'border-[#ffe066] bg-[#2a1b02] text-[#ffe066]'
                          : 'border-[#2c151c] bg-[#0a0608] text-[#cbd5e1] hover:border-[#ffe066]'
                      }`}
                    >
                      {label}
                    </button>
                  ))}
                </div>
              </label>
            </div>
          </div>

          {/* 알림음 박자 연동 옵션 */}
          <div className="space-y-1">
            <div className="text-[10.5px] font-semibold text-[#9fb0c4]">알림음 박자 실시간 연동</div>
            <div className="flex flex-wrap gap-1.5">
              {ALERT_AUDIO_SYNC_MODES.map((sm) => {
                const selected = options.ledAudioSync === sm.id;
                return (
                  <button
                    key={sm.id}
                    type="button"
                    aria-pressed={selected}
                    onClick={() => onChangeOptions({ ledAudioSync: sm.id })}
                    className={`min-h-[34px] px-2.5 text-[10.5px] font-bold border transition-colors ${
                      selected
                        ? 'border-[#18ff6d] text-[#a7ffca] bg-[#062111]'
                        : 'border-[#1d3345] text-[#f1f6ff] bg-[#0a1018] hover:border-[#5ce1ff]'
                    }`}
                  >
                    {sm.label}
                  </button>
                );
              })}
            </div>
          </div>

          {/* 전문가 광학 캘리브레이션 슬라이더 3종 */}
          <div className="space-y-2 rounded border border-[#1d3345] bg-[#070b12] p-2.5">
            <label className="grid gap-1 text-[11px] text-[#9fb0c4]">
              <span className="flex items-center justify-between">
                <span>모듈 휘도 (렌즈 내부 출력)</span>
                <b className="font-hud-num text-white">{options.ledBrightnessNit.toLocaleString('ko-KR')} nit</b>
              </span>
              <input
                type="range"
                min={100}
                max={3000}
                step={100}
                value={options.ledBrightnessNit}
                onChange={(e) => onChangeOptions({ ledBrightnessNit: Number(e.target.value) })}
                className="w-full accent-[#ff2a3d]"
              />
            </label>

            <label className="grid gap-1 text-[11px] text-[#9fb0c4]">
              <span className="flex items-center justify-between">
                <span>탐조등 발산 강도 (외곽 후광·금액 빔)</span>
                <b className="font-hud-num text-[#ffd479]">{options.ledGlowPercent}%</b>
              </span>
              <input
                type="range"
                min={0}
                max={200}
                step={10}
                value={options.ledGlowPercent}
                onChange={(e) => onChangeOptions({ ledGlowPercent: Number(e.target.value) })}
                className="w-full accent-[#ffb020]"
              />
            </label>

            <label className="grid gap-1 text-[11px] text-[#9fb0c4]">
              <span className="flex items-center justify-between">
                <span>색 채도 보정 (원색 선명도)</span>
                <b className="font-hud-num text-[#5ce1ff]">{options.ledSaturationPercent}%</b>
              </span>
              <input
                type="range"
                min={100}
                max={200}
                step={5}
                value={options.ledSaturationPercent}
                onChange={(e) => onChangeOptions({ ledSaturationPercent: Number(e.target.value) })}
                className="w-full accent-[#5ce1ff]"
              />
            </label>
          </div>
          </div>
        </div>

        {/* 경보음 40종 선택 (알림음 탭 전용) */}
        <div className={alertTab === 'sound' ? 'space-y-2 pt-2 border-t border-[#1d3345]' : 'hidden'}>
          <div className="flex items-center gap-1.5">
            <button
              type="button"
              onClick={() => setSoundTarget('urgent')}
              className={`flex-1 min-h-[36px] text-xs font-bold border transition-colors ${
                soundTarget === 'urgent'
                  ? 'border-[#ff2a3d] bg-[#1a050a] text-[#ff8a95]'
                  : 'border-[#1d3345] bg-[#0a1018] text-[#9fb0c4]'
              }`}
            >
              긴급 알림음 ({ALERT_CENTER_SOUNDS[options.soundIndex]?.name})
            </button>
            <button
              type="button"
              onClick={() => setSoundTarget('confirm')}
              className={`flex-1 min-h-[36px] text-xs font-bold border transition-colors ${
                soundTarget === 'confirm'
                  ? 'border-[#5ce1ff] bg-[#07202b] text-[#9eeeff]'
                  : 'border-[#1d3345] bg-[#0a1018] text-[#9fb0c4]'
              }`}
            >
              확인 알림음 ({ALERT_CENTER_SOUNDS[options.confirmSoundIndex]?.name})
            </button>
          </div>

          <div className="max-h-64 overflow-y-auto pr-1 space-y-2.5" role="group" aria-label="경보음 40종 선택">
            {ALERT_SOUND_CATEGORIES.map((catTitle, catIdx) => {
              const items = ALERT_CENTER_SOUNDS.filter((s) => s.categoryIndex === catIdx);
              return (
                <div key={catTitle} className="space-y-1">
                  <div className="text-[11px] font-semibold text-[#9fb0c4] tracking-wide">
                    {catTitle}
                  </div>
                  <div className="grid grid-cols-2 gap-1.5">
                    {items.map((sound) => {
                      const selected = activeSoundIndex === sound.id;
                      return (
                        <button
                          key={sound.id}
                          type="button"
                          aria-pressed={selected}
                          onClick={() => {
                            if (soundTarget === 'urgent') {
                              onChangeOptions({ soundIndex: sound.id });
                            } else {
                              onChangeOptions({ confirmSoundIndex: sound.id });
                            }
                            onPreviewSound(soundTarget, sound.id, activeRepeat);
                          }}
                          className={`min-h-[40px] px-2 py-1.5 text-left text-[11.5px] font-bold border leading-tight transition-colors ${
                            selected
                              ? soundTarget === 'urgent'
                                ? 'border-[#ff2a3d] text-[#ff8a95] bg-[#1a050a]'
                                : 'border-[#5ce1ff] text-[#9eeeff] bg-[#07202b]'
                              : 'border-[#1d3345] text-[#f1f6ff] bg-[#0a1018] hover:border-[#5ce1ff]'
                          }`}
                        >
                          {sound.name}
                        </button>
                      );
                    })}
                  </div>
                </div>
              );
            })}
          </div>
        </div>

        {/* 주요 제어 버튼 그리드 (배너·제어 및 알림음 탭) */}
        <div className={alertTab === 'banner' || alertTab === 'sound' ? 'grid grid-cols-2 gap-1.5 pt-2 border-t border-[#1d3345]' : 'hidden'}>
          <button
            type="button"
            onClick={onRefireUrgent}
            className={`${onTestMultiUrgent ? '' : 'col-span-2 '}min-h-[44px] px-3 text-xs font-bold border border-[#ff2a3d] text-[#ff8a95] bg-[#1a050a] hover:bg-[#2c0912] flex items-center justify-center gap-1.5 transition-colors`}
          >
            <RefreshCw className="w-3.5 h-3.5" />
            긴급 경보 발령
          </button>

          {onTestMultiUrgent && (
            <button
              type="button"
              onClick={onTestMultiUrgent}
              className="min-h-[44px] px-2.5 text-xs font-bold border border-[#22d3ee] text-[#9eeeff] bg-[#061c29] hover:bg-[#0b2a3d] flex items-center justify-center gap-1 transition-colors"
            >
              다중 긴급 3건 테스트
            </button>
          )}

          {/* 긴급 배너 표출 시간 12옵션 직접 선택 (다중 배너여도 엄격 준수) */}
          <div className="col-span-2 rounded border border-[#1d3345] bg-[#070d16] p-2 space-y-1.5">
            <div className="flex items-center justify-between gap-2 text-[10.5px]">
              <span className="font-bold text-[#9eeeff]">긴급 배너 표출 시간 (다중 배너도 준수 · 순차 종료)</span>
              <b className="font-hud-num text-white">{formatUrgentDurationLabel(options.displaySeconds)}</b>
            </div>
            <div className="grid grid-cols-4 gap-1">
              {ALERT_DISPLAY_DURATION_OPTIONS.map((sec) => {
                const selected = options.displaySeconds === sec;
                return (
                  <button
                    key={`dur-${sec}`}
                    type="button"
                    aria-pressed={selected}
                    onClick={() => onChangeOptions({ displaySeconds: sec })}
                    className={`min-h-[28px] px-1 text-[10px] font-bold border transition-colors ${
                      selected
                        ? 'border-[#ff2a3d] bg-[#2a0610] text-white'
                        : 'border-[#1d3345] bg-[#0a1018] text-[#cbd5e1] hover:border-[#5ce1ff]'
                    }`}
                  >
                    {formatUrgentDurationLabel(sec)}
                  </button>
                );
              })}
            </div>
            <button
              type="button"
              aria-pressed={options.keepBannerAfterAccept}
              onClick={() => onChangeOptions({ keepBannerAfterAccept: !options.keepBannerAfterAccept })}
              className={`w-full mt-1.5 min-h-[36px] px-2.5 py-1.5 text-left border flex items-center justify-between gap-2 transition-colors ${
                options.keepBannerAfterAccept
                  ? 'border-[#ff2a3d] bg-[#1f060c] text-white'
                  : 'border-[#1d3345] bg-[#0a1018] text-[#94a3b8]'
              }`}
            >
              <span className="text-[10.5px] font-bold leading-snug">
                수락 완료 후에도 설정 표출시간까지 배너 유지 후 자동 종료
              </span>
              <span
                className={`shrink-0 px-1.5 py-0.5 text-[10px] font-bold rounded ${
                  options.keepBannerAfterAccept
                    ? 'bg-[#ff2a3d] text-white'
                    : 'bg-[#1e293b] text-[#94a3b8]'
                }`}
              >
                {options.keepBannerAfterAccept
                  ? `유지 ON (${formatUrgentDurationLabel(options.displaySeconds)})`
                  : '즉시 닫힘 OFF'}
              </span>
            </button>
          </div>

          <button
            type="button"
            aria-pressed={soundEnabled}
            onClick={onToggleSound}
            className={`min-h-[40px] px-2.5 text-xs font-bold border flex items-center justify-center gap-1 transition-colors ${
              soundEnabled
                ? 'border-[#ff2a3d] bg-[#1a050a] text-[#ff8a95]'
                : 'border-[#1d3345] bg-[#0a1018] text-[#f1f6ff]'
            }`}
          >
            {soundEnabled ? <Volume2 className="w-3.5 h-3.5" /> : <VolumeX className="w-3.5 h-3.5" />}
            {soundEnabled ? '효과음 끄기' : '효과음 켜기'}
          </button>

          <button
            type="button"
            aria-pressed={options.screenBandEnabled}
            onClick={() => onChangeOptions({ screenBandEnabled: !options.screenBandEnabled })}
            className={`min-h-[40px] px-2.5 text-xs font-bold border transition-colors ${
              options.screenBandEnabled
                ? 'border-[#ff2a3d] bg-[#1a050a] text-[#ff8a95]'
                : 'border-[#1d3345] bg-[#0a1018] text-[#f1f6ff]'
            }`}
          >
            {options.screenBandEnabled ? '테두리 띠 켬' : '테두리 띠 끔'}
          </button>

          <button
            type="button"
            onClick={cycleDuration}
            className="min-h-[40px] px-2.5 text-xs font-bold border border-[#1d3345] bg-[#0a1018] hover:border-[#5ce1ff] text-[#f1f6ff] transition-colors"
          >
            표시 시간 {formatUrgentDurationLabel(options.displaySeconds)}
          </button>

          <button
            type="button"
            onClick={onRandomizePrice}
            className="min-h-[40px] px-2.5 text-xs font-bold border border-[#1d3345] bg-[#0a1018] hover:border-[#5ce1ff] text-[#f1f6ff] transition-colors"
          >
            금액 갱신
          </button>

          <button
            type="button"
            aria-pressed={options.calmMode}
            onClick={() => onChangeOptions({ calmMode: !options.calmMode })}
            className={`min-h-[40px] px-2.5 text-xs font-bold border transition-colors ${
              options.calmMode
                ? 'border-[#ffb020] bg-[#2a1d04] text-[#ffd479]'
                : 'border-[#1d3345] bg-[#0a1018] text-[#f1f6ff]'
            }`}
          >
            움직임 줄이기
          </button>

          <button
            type="button"
            onClick={cycleFlash}
            className={`min-h-[40px] px-2.5 text-xs font-bold border transition-colors ${
              options.flashLevel !== 'off'
                ? 'border-[#ff2a3d] bg-[#1a050a] text-[#ff8a95]'
                : 'border-[#1d3345] bg-[#0a1018] text-[#f1f6ff]'
            }`}
          >
            섬광 {activeFlash.label}
          </button>

          <button
            type="button"
            onClick={cycleCooldown}
            className="min-h-[40px] px-2.5 text-xs font-bold border border-[#1d3345] bg-[#0a1018] hover:border-[#5ce1ff] text-[#f1f6ff] transition-colors"
          >
            긴급 쿨타임 {options.cooldownSeconds === 0 ? '끔' : formatUrgentDurationLabel(options.cooldownSeconds)}
          </button>

          <button
            type="button"
            onClick={onTestReAlertSameOrder}
            className="min-h-[40px] px-2.5 text-xs font-bold border border-[#1d3345] bg-[#0a1018] hover:border-[#5ce1ff] text-[#f1f6ff] transition-colors"
          >
            같은 오더 재수신 시험
          </button>

          <button
            type="button"
            onClick={onDismissUrgent}
            className="col-span-2 min-h-[40px] px-2.5 text-xs font-bold border border-[#1d3345] bg-[#0a1018] hover:border-[#ff2a3d] text-[#f1f6ff] flex items-center justify-center gap-1 transition-colors"
          >
            <X className="w-3.5 h-3.5" />
            경보 해제
          </button>
        </div>

        {/* 가장자리 밝기 슬라이더 및 설계서 다운로드 (배너·제어 탭) */}
        <div className={alertTab === 'banner' ? 'space-y-3' : 'hidden'}>
        <label className="grid gap-1 text-[11px] text-[#9fb0c4]">
          <span>
            가장자리 밝기 <b className="font-hud-num text-white">{Math.round(options.bandGlow * 100)}%</b>
          </span>
          <input
            type="range"
            min={0.2}
            max={1}
            step={0.05}
            value={options.bandGlow}
            onChange={(e) => onChangeOptions({ bandGlow: parseFloat(e.target.value) })}
            className="w-full accent-[#5ce1ff]"
          />
        </label>

        {reAlertBlockedMsg && (
          <div className="border border-dashed border-[#ff2a3d]/70 bg-[#1a050a] px-3 py-2 text-[11px] text-[#ff8a95]">
            {reAlertBlockedMsg}
          </div>
        )}

        {!urgentActive && idleSuppressRemainingSec > 0 && !reAlertBlockedMsg && (
          <div className="border border-dashed border-[#1d3345] px-3 py-2 text-[11px] text-[#9fb0c4]">
            긴급 쿨타임 대기 중 · 다음 울림까지{' '}
            <b className="font-hud-num text-[#5ce1ff]">{idleSuppressRemainingSec}</b>초
          </div>
        )}

        <details className="border border-[#1d3345] p-2.5 text-[11px] text-[#9fb0c4] leading-relaxed">
          <summary className="cursor-pointer font-bold text-white">제품 사양 (시안 기준)</summary>
          <ul className="mt-2 ml-4 list-disc space-y-0.5">
            <li>경광 LED 바: 8모듈 광학 경고 바(중앙 검정선 제거 · 개별 M1~M8 ON/OFF·색상 지정·순차/교차/왕복/자동색순환 흐름 · 하우징 프레임 발광 · 광원없는 테두리 발광 모드 · 투광 SMD/COB 칩 + 네모칸 내부광 + 실제 SVG 4x3 원형 LED 알갱이 + 삼각경고 포함 16종 동적 광학 렌즈), 패턴 18종</li>
            <li>적·청 경찰 경광등: 좌측 4모듈 적색 / 우측 4모듈 청색 자동 분리 및 위그왜그·쌍교차 추격·전체 더블 스트로브</li>
            <li>모서리 프레넬 렌즈 비콘 4곳: 적색·백색 빔과 레이저 침 360도 회전 + 방사형 돔 글로우</li>
            <li>다중 긴급 배너: 고액 단가순 정렬 · 1건당 7초 순환 · 설정한 배너 표출 시간(5초~5분 12옵션) 준수 · 시간 만료 건부터 순차 종료</li>
            <li>경보음: 40종 WAV(32kHz·16bit·모노), 반복 1·2·3·5·10회 또는 연속, 긴급·확인·소액 카테고리별 독립 쿨타임(0초 끔~5분) 및 폭주 제한 지원</li>
          </ul>
        </details>

        <a
          href="/api/download-alert-sound-pdf"
          download="퀵콜_알림음_광학바_디자인_설명서.pdf"
          className="flex items-center justify-between gap-2 border border-rose-500/40 bg-rose-950/35 hover:bg-rose-900/45 px-3 py-2 text-[11px] font-bold text-rose-100 transition-colors"
        >
          <span className="truncate">알림음 · 8모듈 광학바 디자인 설계서 (별도 PDF · 5페이지)</span>
          <span className="flex items-center gap-1 shrink-0 text-rose-300 font-hud-mono text-[10px]">
            <Download className="w-3.5 h-3.5" />
            PDF 저장
          </span>
        </a>

        <a
          href="/api/download-alert-module-zip"
          download="퀵콜_긴급확인배너_알림음센터_8광학모듈.zip"
          className="flex items-center justify-between gap-2 border border-amber-500/45 bg-amber-950/35 hover:bg-amber-900/45 px-3 py-2 text-[11px] font-bold text-amber-100 transition-colors"
        >
          <span className="truncate">긴급·확인 배너 + 알림음 센터(40종 WAV) + 8모듈 광학바 파일 (.zip)</span>
          <span className="flex items-center gap-1 shrink-0 text-amber-300 font-hud-mono text-[10px]">
            <Download className="w-3.5 h-3.5" />
            ZIP 저장
          </span>
        </a>
        </div>
      </div>
      )}

      {/* B. 퀵오더 자동 캡처 · 휴대폰 갤러리 저장 · 온디바이스 딥러닝(MLP) 전문 분석 대시보드 (v2.7.0) */}
      {showDeepLearning && (() => {
        const clsSummary = computeClassificationSummary(analyticsRecords, dlSnapshot);
        const filteredLogs = analyticsRecords.filter((r) => isFilteredRecord(r));
        const hasAnyAnalytics = dlSnapshot.capturedCount > 0 || analyticsRecords.length > 0 || dlSnapshot.totalLifetimeCaptured > 0;
        const catColor = (key: string) => {
          if (key === 'URGENT') return 'text-rose-300 border-rose-700/60 bg-rose-950/35';
          if (key === 'CONFIRM' || key === 'CHECK') return 'text-cyan-300 border-cyan-700/60 bg-cyan-950/35';
          if (key === 'MICRO' || key === 'SMALL_PRICE') return 'text-emerald-300 border-emerald-700/60 bg-emerald-950/35';
          if (key === 'UNVERIFIED') return 'text-amber-300 border-amber-700/60 bg-amber-950/35';
          return 'text-slate-300 border-slate-700 bg-slate-900/80';
        };
        const barColor = (key: string) => {
          if (key === 'URGENT') return 'bg-rose-500';
          if (key === 'CONFIRM') return 'bg-cyan-400';
          if (key === 'MICRO') return 'bg-emerald-400';
          if (key === 'UNVERIFIED') return 'bg-amber-400';
          return 'bg-slate-400';
        };

        return (
          <div className="rounded-xl border border-cyan-900/60 bg-[#060C16] text-slate-100 p-3.5 space-y-3">
            <div className="flex flex-wrap items-start justify-between gap-2">
              <div className="min-w-0 flex-1">
                <div className="flex items-center gap-1.5 font-hud-mono text-[11px] font-bold tracking-wider text-[#22d3ee]">
                  <Brain className="w-3.5 h-3.5 shrink-0" />
                  ON-DEVICE DL v2.7 // AUTO CAPTURE &amp; ANALYTICS
                </div>
                <p className="text-[11px] text-slate-400 mt-0.5">
                  자동터치 최우선 발송 직후 비동기 캡처 → 16차원 특징 추출 → 3계층 신경망(16→12→8→1) 학습 &amp; 갤러리 저장
                </p>
              </div>
              <div className="flex flex-wrap items-center gap-1.5 shrink-0">
                <button
                  type="button"
                  onClick={() =>
                    onChangeOptions({ autoCaptureLearningEnabled: !options.autoCaptureLearningEnabled })
                  }
                  className={`px-2 py-1 text-[10.5px] font-bold border transition-colors whitespace-nowrap ${
                    options.autoCaptureLearningEnabled
                      ? 'border-cyan-400 bg-cyan-500/20 text-cyan-200'
                      : 'border-slate-700 bg-slate-900 text-slate-400'
                  }`}
                >
                  {options.autoCaptureLearningEnabled ? '자동캡처·학습 ON' : '자동캡처 OFF'}
                </button>
                <button
                  type="button"
                  onClick={() =>
                    onChangeOptions({ autoCaptureGalleryEnabled: !options.autoCaptureGalleryEnabled })
                  }
                  className={`px-2 py-1 text-[10.5px] font-bold border transition-colors whitespace-nowrap ${
                    options.autoCaptureGalleryEnabled
                      ? 'border-emerald-400 bg-emerald-500/20 text-emerald-200'
                      : 'border-slate-700 bg-slate-900 text-slate-400'
                  }`}
                >
                  {options.autoCaptureGalleryEnabled ? '갤러리 저장 ON' : '갤러리 저장 OFF'}
                </button>
              </div>
            </div>

            <div className="grid grid-cols-2 sm:grid-cols-5 gap-1.5 text-center">
              <div className="bg-slate-900/90 border border-slate-800 px-2 py-1.5">
                <div className="text-[10px] text-slate-400">누적 캡처</div>
                <div className="font-hud-num text-sm font-bold text-white">
                  {dlSnapshot.totalLifetimeCaptured}장
                </div>
                <div className="text-[9.5px] text-slate-500">보관 {dlSnapshot.capturedCount}장</div>
              </div>
              <div className="bg-slate-900/90 border border-slate-800 px-2 py-1.5">
                <div className="text-[10px] text-slate-400">갤러리 저장</div>
                <div className="font-hud-num text-sm font-bold text-sky-300">
                  {dlSnapshot.gallerySavedCount}장
                </div>
                <div className="text-[9.5px] text-slate-500 truncate">QuickCall_Orders</div>
              </div>
              <div className="bg-slate-900/90 border border-slate-800 px-2 py-1.5">
                <div className="text-[10px] text-slate-400">신뢰 정확도</div>
                <div className="font-hud-num text-sm font-bold text-emerald-300">
                  {dlSnapshot.estimatedAccuracyPct}%
                </div>
                <div className="text-[9.5px] text-slate-500">
                  양{dlSnapshot.positiveCount} · 오{dlSnapshot.negativeCount}
                </div>
              </div>
              <div className="bg-slate-900/90 border border-slate-800 px-2 py-1.5">
                <div className="text-[10px] text-slate-400">신뢰도 보정</div>
                <div className="font-hud-num text-sm font-bold text-cyan-300">
                  {dlSnapshot.lastBoostPoints >= 0 ? `+${dlSnapshot.lastBoostPoints}p` : `${dlSnapshot.lastBoostPoints}p`}
                </div>
                <div className="text-[9.5px] text-slate-500">최대 ±16p</div>
              </div>
              <div className="col-span-2 sm:col-span-1 bg-slate-900/90 border border-slate-800 px-2 py-1.5">
                <div className="text-[10px] text-slate-400">학습/손실</div>
                <div className="font-hud-num text-sm font-bold text-amber-300">
                  {dlSnapshot.trainedSteps}회
                </div>
                <div className="text-[9.5px] text-slate-500">Loss {dlSnapshot.recentLoss.toFixed(2)}</div>
              </div>
            </div>

            {/* 5대 분류체계 누적 집계 */}
            <div className="rounded-lg border border-slate-800 bg-slate-950/70 p-2.5 space-y-2">
              <div className="flex flex-wrap items-center justify-between gap-2 text-[10.5px]">
                <span className="font-bold text-cyan-200">5대 분류체계 누적 분석</span>
                <span className="font-hud-mono text-slate-400">
                  총 판정 {clsSummary.totalEvaluated}건 · 걸러짐 {clsSummary.filteredTotal}건
                </span>
              </div>
              <div className="h-2 w-full rounded overflow-hidden flex bg-slate-900 border border-slate-800">
                {clsSummary.byCategory.map((item) => {
                  const pct = clsSummary.totalEvaluated > 0 ? item.ratioPct : 0;
                  if (pct <= 0) return null;
                  return (
                    <div
                      key={`bar-${item.key}`}
                      className={barColor(item.key)}
                      style={{ width: `${Math.max(4, pct)}%` }}
                      title={`${item.label}: ${item.count}건 (${pct}%)`}
                    />
                  );
                })}
              </div>
              <div className="grid grid-cols-2 sm:grid-cols-5 gap-1.5">
                {clsSummary.byCategory.map((item) => (
                  <div
                    key={`cls-${item.key}`}
                    className={`rounded border px-2 py-1.5 text-left ${catColor(item.key)}`}
                  >
                    <div className="flex items-center justify-between gap-1">
                      <span className="text-[10.5px] font-bold">{item.short}</span>
                      <span className="font-hud-num text-xs font-bold">{item.count}건</span>
                    </div>
                    <div className="font-hud-mono text-[9.5px] opacity-80 mt-0.5">
                      {item.avgScore > 0 ? `평균 ${item.avgScore}%` : '대기'}
                      {item.avgPriceWon ? ` · ${(item.avgPriceWon / 1000).toFixed(1)}k` : ''}
                    </div>
                  </div>
                ))}
              </div>
            </div>

            {/* 실행·다운로드·초기화 액션 바 */}
            <div className="grid grid-cols-1 sm:grid-cols-2 gap-1.5">
              <button
                type="button"
                onClick={onManualCaptureCurrentOrder}
                className="px-2.5 py-2 text-[11px] font-bold bg-cyan-950/70 hover:bg-cyan-900/70 border border-cyan-500/60 text-cyan-200 flex items-center justify-center gap-1.5 transition-colors"
              >
                <Camera className="w-3.5 h-3.5 shrink-0" />
                현재 화면 수동 캡처·갤러리 저장 &amp; 학습
              </button>
              <div className="flex items-center gap-1.5">
                <button
                  type="button"
                  onClick={onDownloadAnalyticsJson}
                  disabled={!hasAnyAnalytics}
                  className="flex-1 px-2 py-2 text-[10.5px] font-bold bg-sky-950/70 hover:bg-sky-900/70 border border-sky-500/60 text-sky-200 disabled:opacity-40 flex items-center justify-center gap-1 whitespace-nowrap"
                >
                  <Download className="w-3.5 h-3.5 shrink-0" />
                  분석 JSON
                </button>
                <button
                  type="button"
                  onClick={onDownloadAnalyticsCsv}
                  disabled={!hasAnyAnalytics}
                  className="flex-1 px-2 py-2 text-[10.5px] font-bold bg-emerald-950/70 hover:bg-emerald-900/70 border border-emerald-500/60 text-emerald-200 disabled:opacity-40 flex items-center justify-center gap-1 whitespace-nowrap"
                >
                  <Download className="w-3.5 h-3.5 shrink-0" />
                  엑셀 CSV
                </button>
                {!confirmResetDl ? (
                  <button
                    type="button"
                    onClick={() => setConfirmResetDl(true)}
                    disabled={!hasAnyAnalytics}
                    className="px-2.5 py-2 text-[10.5px] font-semibold border border-rose-700/70 bg-rose-950/40 text-rose-200 hover:bg-rose-900/50 disabled:opacity-40 flex items-center gap-1 whitespace-nowrap shrink-0"
                  >
                    <RotateCcw className="w-3 h-3" />
                    초기화
                  </button>
                ) : (
                  <div className="flex items-center gap-1 shrink-0">
                    <button
                      type="button"
                      onClick={() => {
                        onResetDl();
                        setConfirmResetDl(false);
                      }}
                      className="px-2 py-2 text-[10.5px] font-bold border border-rose-500 bg-rose-600 text-white whitespace-nowrap"
                    >
                      확정
                    </button>
                    <button
                      type="button"
                      onClick={() => setConfirmResetDl(false)}
                      className="px-2 py-2 text-[10.5px] font-semibold border border-slate-700 text-slate-300 whitespace-nowrap"
                    >
                      취소
                    </button>
                  </div>
                )}
              </div>
            </div>

            {/* 뷰 전환 탭: 캡처·학습 갤러리 / 걸러진 알림 이유 / 전체 판정 로그 */}
            <div className="flex items-center gap-1 border-b border-slate-800 pb-1.5">
              <button
                type="button"
                onClick={() => setDlViewTab('captures')}
                className={`px-2.5 py-1 text-[10.5px] font-bold border transition-colors ${
                  dlViewTab === 'captures'
                    ? 'border-cyan-400 bg-cyan-500/20 text-cyan-200'
                    : 'border-slate-800 bg-slate-900/60 text-slate-400 hover:text-slate-200'
                }`}
              >
                캡처·학습 갤러리 ({dlSnapshot.samples.length})
              </button>
              <button
                type="button"
                onClick={() => setDlViewTab('filtered')}
                className={`px-2.5 py-1 text-[10.5px] font-bold border transition-colors ${
                  dlViewTab === 'filtered'
                    ? 'border-amber-400 bg-amber-500/20 text-amber-200'
                    : 'border-slate-800 bg-slate-900/60 text-slate-400 hover:text-slate-200'
                }`}
              >
                걸러진 알림 분석 ({clsSummary.filteredTotal})
              </button>
              <button
                type="button"
                onClick={() => setDlViewTab('all_logs')}
                className={`px-2.5 py-1 text-[10.5px] font-bold border transition-colors ${
                  dlViewTab === 'all_logs'
                    ? 'border-emerald-400 bg-emerald-500/20 text-emerald-200'
                    : 'border-slate-800 bg-slate-900/60 text-slate-400 hover:text-slate-200'
                }`}
              >
                전체 판정 로그 ({analyticsRecords.length})
              </button>
            </div>

            {dlViewTab === 'captures' && (
              dlSnapshot.samples.length === 0 ? (
                <div className="border border-dashed border-slate-800 p-3 text-center text-[11px] text-slate-400">
                  퀵오더 카드가 표출되면 자동터치를 먼저 실행한 뒤 화면 1장이 자동 캡처되어 이곳과 갤러리 앨범(`Pictures/QuickCall_Orders`)에 누적됩니다.
                </div>
              ) : (
                <div className="space-y-2 max-h-80 overflow-y-auto pr-0.5">
                  {dlSnapshot.samples.slice(0, 12).map((sample) => (
                    <div
                      key={sample.id}
                      className="flex flex-col sm:flex-row sm:items-center gap-2.5 bg-slate-900/80 border border-slate-800 p-2.5 rounded-lg"
                    >
                      <div className="flex items-center gap-2.5 min-w-0 flex-1">
                        <img
                          src={sample.imageDataUrl}
                          alt={`${sample.quickTypeLabel} 캡처`}
                          className="w-20 h-12 sm:w-24 sm:h-14 object-cover border border-slate-700 shrink-0 bg-slate-950 rounded"
                        />
                        <div className="min-w-0 flex-1 space-y-0.5">
                          <div className="flex flex-wrap items-center justify-between gap-1">
                            <span className="text-[11px] font-bold text-white truncate">
                              <span className={`inline-block mr-1 px-1 py-0.2 rounded border text-[9.5px] ${catColor(sample.category)}`}>
                                {getCategoryLabelKo(sample.category)}
                              </span>
                              {sample.quickTypeLabel} {sample.cargoLabel} ·{' '}
                              {sample.priceWon ? `${sample.priceWon.toLocaleString('ko-KR')}원` : '단가확인'}
                            </span>
                            <span
                              className={`font-hud-mono text-[10px] px-1.5 py-0.5 shrink-0 whitespace-nowrap ${
                                sample.label >= 0.5
                                  ? 'bg-emerald-950 text-emerald-300 border border-emerald-700/60'
                                  : 'bg-rose-950 text-rose-300 border border-rose-700/60'
                              }`}
                            >
                              {sample.label >= 0.5 ? '정확함(양성)' : '오탐보정'}
                            </span>
                          </div>
                          <div className="font-hud-mono text-[10px] text-slate-400">
                            {sample.timestamp} · 확률 {Math.round(sample.predictedProb * 100)}% · 유사도{' '}
                            {Math.round(sample.similarity * 100)}% · 청록 {Math.round(sample.visualTealRatio * 100)}% · 선명도{' '}
                            {Math.round(sample.visualSharpness * 100)}% · 보정{' '}
                            {sample.boostPoints >= 0 ? `+${sample.boostPoints}p` : `${sample.boostPoints}p`}
                          </div>
                          {sample.gallerySaved && (
                            <div className="text-[9.5px] text-sky-300/90 truncate">
                              갤러리 연동: {sample.galleryFileName}
                            </div>
                          )}
                        </div>
                      </div>
                      <div className="flex flex-wrap items-center gap-1.5 pt-1 border-t border-slate-800/80 sm:border-t-0 sm:pt-0 sm:justify-end shrink-0">
                        <button
                          type="button"
                          onClick={() => onFeedbackSample(sample.id, true)}
                          className="px-2 py-1 text-[10.5px] font-semibold bg-emerald-950/70 hover:bg-emerald-900/70 border border-emerald-700/60 text-emerald-200 flex items-center gap-1 whitespace-nowrap"
                        >
                          <ThumbsUp className="w-2.5 h-2.5 shrink-0" />
                          정확함
                        </button>
                        <button
                          type="button"
                          onClick={() => onFeedbackSample(sample.id, false)}
                          className="px-2 py-1 text-[10.5px] font-semibold bg-rose-950/70 hover:bg-rose-900/70 border border-rose-700/60 text-rose-200 flex items-center gap-1 whitespace-nowrap"
                        >
                          <ThumbsDown className="w-2.5 h-2.5 shrink-0" />
                          오탐
                        </button>
                        <a
                          href={sample.imageDataUrl}
                          download={`quickcall_${sample.category}_${sample.id}.png`}
                          className="ml-auto sm:ml-0 px-2 py-1 text-[10.5px] font-semibold border border-slate-700 text-slate-300 hover:text-white flex items-center gap-1 whitespace-nowrap"
                        >
                          <Download className="w-2.5 h-2.5 shrink-0" />
                          PNG
                        </a>
                      </div>
                    </div>
                  ))}
                </div>
              )
            )}

            {dlViewTab === 'filtered' && (
              clsSummary.filteredReasons.length === 0 ? (
                <div className="border border-dashed border-slate-800 p-3 text-center text-[11px] text-slate-400">
                  아직 걸러진(차단/보류) 알림 기록이 없습니다. 블랙리스트·단가 미달·비퀵·팝업·배정 완료·폭주/쿨타임 차단 시 이유와 함께 여기에 누적됩니다.
                </div>
              ) : (
                <div className="space-y-2 max-h-80 overflow-y-auto pr-0.5">
                  <div className="space-y-1">
                    {clsSummary.filteredReasons.map((fr) => (
                      <div
                        key={fr.reasonCode}
                        className="rounded border border-amber-800/50 bg-amber-950/20 px-2.5 py-2 flex items-start justify-between gap-2"
                      >
                        <div className="min-w-0 flex-1">
                          <div className="text-[11px] font-bold text-amber-200">{fr.reasonKo}</div>
                          <div className="font-hud-mono text-[9.5px] text-slate-400 mt-0.5">
                            코드: {fr.reasonCode} · 최근 {fr.lastTime}
                            {fr.lastPriceWon ? ` · ${fr.lastPriceWon.toLocaleString('ko-KR')}원` : ''}
                          </div>
                        </div>
                        <span className="shrink-0 font-hud-num text-xs font-bold text-amber-300 px-1.5 py-0.5 border border-amber-700/60 bg-amber-950/50 rounded">
                          {fr.count}건
                        </span>
                      </div>
                    ))}
                  </div>
                  <div className="pt-1 border-t border-slate-800 space-y-1">
                    <div className="text-[10px] font-bold text-slate-400">최근 걸러진 항목 상세</div>
                    {filteredLogs.slice(0, 10).map((r) => (
                      <div
                        key={`flt-${r.id}`}
                        className="text-[10.5px] bg-slate-900/70 border border-slate-800/90 px-2 py-1.5 rounded flex items-center justify-between gap-2"
                      >
                        <div className="min-w-0">
                          <span className="text-slate-400 font-hud-mono mr-1.5">{r.time}</span>
                          <span className="text-slate-100 font-semibold">{r.reasonKo || getReasonLabelKo(r.reason, r.detail)}</span>
                        </div>
                        <span className="shrink-0 font-hud-mono text-[10px] text-amber-300">
                          {r.priceWon ? `${r.priceWon.toLocaleString('ko-KR')}원` : '단가없음'}
                        </span>
                      </div>
                    ))}
                  </div>
                </div>
              )
            )}

            {dlViewTab === 'all_logs' && (
              analyticsRecords.length === 0 ? (
                <div className="border border-dashed border-slate-800 p-3 text-center text-[11px] text-slate-400">
                  누적 판정 로그가 없습니다. 시뮬레이터를 실행하면 통과·걸러짐 모든 기록이 이곳에 쌓입니다.
                </div>
              ) : (
                <div className="space-y-1 max-h-80 overflow-y-auto pr-0.5">
                  {analyticsRecords.slice(0, 40).map((r) => (
                    <div
                      key={`all-${r.id}`}
                      className={`rounded border px-2 py-1.5 text-[10.5px] flex items-start justify-between gap-2 ${
                        isFilteredRecord(r)
                          ? 'border-amber-900/50 bg-amber-950/15'
                          : 'border-slate-800 bg-slate-900/70'
                      }`}
                    >
                      <div className="min-w-0 flex-1">
                        <div className="flex flex-wrap items-center gap-1.5">
                          <span className="font-hud-mono text-slate-400">{r.time}</span>
                          <span className={`px-1 border rounded text-[9.5px] font-bold ${catColor(r.category)}`}>
                            {getCategoryLabelKo(r.category)}
                          </span>
                          <span className="text-slate-200 font-semibold truncate">
                            {r.reasonKo || getReasonLabelKo(r.reason, r.detail)}
                          </span>
                        </div>
                        <div className="font-hud-mono text-[9.5px] text-slate-400 mt-0.5">
                          {getOutputModeLabelKo(r.mode)} · 신뢰도 {r.score}%({r.grade})
                          {r.summary ? ` · ${r.summary}` : ''}
                        </div>
                      </div>
                      <span className="shrink-0 font-hud-num text-[10.5px] font-bold text-white">
                        {r.priceWon ? `${r.priceWon.toLocaleString('ko-KR')}원` : '-'}
                      </span>
                    </div>
                  ))}
                </div>
              )
            )}

            <div className="flex items-start gap-1.5 text-[10.5px] text-cyan-300/85 bg-slate-950/60 border border-slate-800/80 rounded p-2">
              <Sparkles className="w-3.5 h-3.5 shrink-0 mt-0.5" />
              <div className="space-y-0.5 leading-snug">
                <div>
                  외부 서버 전송 0% · 실제 Android 휴대폰에서는 <b>Pictures/QuickCall_Orders</b> 갤러리 앨범에 사진이 자동 저장되고, <b>Downloads</b> 폴더로 JSON/CSV 분석 파일을 바로 저장·공유합니다.
                </div>
                <div className="text-slate-400">
                  초기화 안내: [초기화] 버튼 실행 시 누적 분석량·판정 로그·학습 가중치·앱 내부 캡처가 초기화됩니다. (실제 휴대폰 갤러리 앨범에 저장된 원본 사진은 안전하게 보존됩니다.)
                </div>
              </div>
            </div>
          </div>
        );
      })()}
    </div>
  );
};
