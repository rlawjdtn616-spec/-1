import { ALERT_CENTER_SOUNDS } from '../data/alertCenterSounds';

let playbackToken = 0;
let activeAudio: HTMLAudioElement | null = null;
let repeatTimerId: number | null = null;

export interface PlayAlertSoundOptions {
  soundIndex: number;
  repeat: number; // 1, 2, 3, 5, 10, or 0 for continuous loop
  volume?: number;
  onCycleStart?: (startedAtPerfMs: number, soundIndex: number) => void;
  onComplete?: () => void;
}

export function stopAlertSound(): void {
  playbackToken += 1;
  if (repeatTimerId !== null) {
    window.clearTimeout(repeatTimerId);
    repeatTimerId = null;
  }
  if (activeAudio) {
    try {
      activeAudio.pause();
      activeAudio.currentTime = 0;
    } catch {
      // ignore audio pause errors
    }
    activeAudio = null;
  }
}

export function playAlertSound({
  soundIndex,
  repeat,
  volume = 0.95,
  onCycleStart,
  onComplete,
}: PlayAlertSoundOptions): void {
  stopAlertSound();
  const safeIndex = Math.max(0, Math.min(ALERT_CENTER_SOUNDS.length - 1, soundIndex));
  const sound = ALERT_CENTER_SOUNDS[safeIndex];
  if (!sound) return;

  const myToken = playbackToken;
  const cycleMs = Math.max(300, sound.durationMs);
  let playedCount = 0;

  const runCycle = () => {
    if (myToken !== playbackToken) return;
    const nowPerf = performance.now();
    onCycleStart?.(nowPerf, safeIndex);

    try {
      const audio = new Audio(sound.url);
      audio.volume = Math.max(0, Math.min(1, volume));
      activeAudio = audio;
      void audio.play().catch(() => {
        // Ignore browser autoplay restrictions until user interacts
      });
    } catch {
      // Ignore audio creation errors
    }

    playedCount += 1;
    if (repeat === 0 || playedCount < repeat) {
      repeatTimerId = window.setTimeout(runCycle, cycleMs);
    } else {
      repeatTimerId = window.setTimeout(() => {
        if (myToken === playbackToken) {
          onComplete?.();
        }
      }, cycleMs);
    }
  };

  runCycle();
}

export function sampleTrackFrame(
  soundIndex: number,
  startedAtPerfMs: number,
  nowPerfMs: number
): { hz: number; amp: number; active: boolean } {
  const safeIndex = Math.max(0, Math.min(ALERT_CENTER_SOUNDS.length - 1, soundIndex));
  const sound = ALERT_CENTER_SOUNDS[safeIndex];
  if (!sound || startedAtPerfMs <= 0) {
    return { hz: 0, amp: 0, active: false };
  }
  const elapsedSec = (nowPerfMs - startedAtPerfMs) / 1000;
  const frameIdx = Math.floor(elapsedSec / 0.025);
  if (elapsedSec >= 0 && frameIdx < sound.freqs.length) {
    return {
      hz: sound.freqs[frameIdx] ?? 0,
      amp: (sound.amps[frameIdx] ?? 0) / 99,
      active: true,
    };
  }
  return { hz: 0, amp: 0, active: false };
}

export interface TrackBeatSnapshot {
  hz: number;
  amp: number;
  peak: number;
  beatCount: number;
  progress: number;
  active: boolean;
}

export function sampleTrackBeat(
  soundIndex: number,
  startedAtPerfMs: number,
  nowPerfMs: number
): TrackBeatSnapshot {
  const safeIndex = Math.max(0, Math.min(ALERT_CENTER_SOUNDS.length - 1, soundIndex));
  const sound = ALERT_CENTER_SOUNDS[safeIndex];
  if (!sound || startedAtPerfMs <= 0 || sound.amps.length === 0) {
    return { hz: 0, amp: 0, peak: 0, beatCount: 0, progress: 0, active: false };
  }
  const elapsedSec = (nowPerfMs - startedAtPerfMs) / 1000;
  const frameFloat = elapsedSec / 0.025;
  const frameIdx = Math.floor(frameFloat);
  if (elapsedSec < 0 || frameIdx >= sound.amps.length) {
    return { hz: 0, amp: 0, peak: 0, beatCount: 0, progress: 0, active: false };
  }

  const rawAmp = (sound.amps[frameIdx] ?? 0) / 99;
  const nextAmp = (sound.amps[Math.min(sound.amps.length - 1, frameIdx + 1)] ?? 0) / 99;
  const frac = Math.max(0, Math.min(1, frameFloat - frameIdx));
  const smoothAmp = rawAmp * (1 - frac) + nextAmp * frac;

  const prevAmp = (sound.amps[Math.max(0, frameIdx - 1)] ?? 0) / 99;
  const prev2Amp = (sound.amps[Math.max(0, frameIdx - 2)] ?? 0) / 99;
  const onsetDelta = Math.max(0, rawAmp - Math.min(prevAmp, prev2Amp));
  const peak = Math.min(1, Math.max(0, onsetDelta * 2.2 + (rawAmp > 0.78 ? (rawAmp - 0.55) * 1.4 : 0)));

  let beatCount = 0;
  let lastHitIdx = -10;
  for (let i = 1; i <= frameIdx; i++) {
    const a = (sound.amps[i] ?? 0) / 99;
    const p = (sound.amps[i - 1] ?? 0) / 99;
    const isHit = (a - p > 0.24 && a > 0.48) || (a > 0.88 && p <= 0.82);
    if (isHit && i - lastHitIdx >= 3) {
      beatCount += 1;
      lastHitIdx = i;
    }
  }

  return {
    hz: sound.freqs[frameIdx] ?? 0,
    amp: smoothAmp,
    peak,
    beatCount,
    progress: Math.min(1, frameIdx / Math.max(1, sound.amps.length - 1)),
    active: true,
  };
}

