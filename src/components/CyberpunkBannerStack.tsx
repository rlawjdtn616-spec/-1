import React, { useEffect, useMemo, useState } from 'react';
import {
  computePriceDigitScale,
  ConfirmAlertBannerCard,
  PremiumUrgentBannerCard,
  RedAlertBreakingCard,
  UrgentAlertOptions,
} from './UrgentAlertExperience';

export type CyberBannerKind = 'URGENT' | 'CONFIRM' | 'MICRO' | 'UNVERIFIED';
export type ConfidenceGradeKo = '인식' | '중간' | '낮음';

export interface CyberSpecBanner {
  id: string;
  orderId: string;
  kind: CyberBannerKind;
  priceWon: number | null;
  typeCargoLine: string;
  metaPrefix: 'SRC' | 'MATCH';
  metaText: string;
  confidenceScore: number;
  confidenceGrade: ConfidenceGradeKo;
  vibrateOnly?: boolean;
  silentOnly?: boolean;
  prioritySoundSkipped?: boolean;
  dlBoostPoints?: number;
  isReAlert?: boolean;
  acceptedHold?: boolean;
  startedAtMs?: number;
  expiresAtMs?: number;
}

export type AutoTouchHudMode = 'statusbar' | 'notification' | 'micro' | 'expanded';

interface CyberpunkBannerStackProps {
  showHud: boolean;
  hudChipText: string;
  hudActive: boolean;
  hudMode?: AutoTouchHudMode;
  hudMinimized?: boolean;
  onChangeHudMode?: (mode: AutoTouchHudMode) => void;
  onToggleHudMinimize?: () => void;
  floodBlockedCount?: number;
  autoTouchPriorityActive?: boolean;
  banners: CyberSpecBanner[];
  reducedMotion?: boolean;
  isNarrow?: boolean;
  isWide?: boolean;
  carouselDurationSec?: number;
  urgentOptions?: UrgentAlertOptions;
  urgentSettling?: boolean;
  urgentLeaving?: boolean;
  urgentStartedAtMs?: number;
  urgentTriggerKey?: number;
  audioCycleStartPerfMs?: number;
  onDismissBanner?: (id: string) => void;
  onDismissAll?: () => void;
}

const CAROUSEL_INTERVAL_MS = 7000;

const KIND_STYLE: Record<
  CyberBannerKind,
  {
    tag: string;
    neon: string;
    sub: string;
    tintBg: string;
    glow: string;
    borderGrad: string;
    blink: boolean;
    priority: number;
  }
> = {
  URGENT: {
    tag: 'URGENT · 긴급',
    neon: '#FF3B4E',
    sub: '#FF9AA3',
    tintBg: 'linear-gradient(120deg, rgba(255,59,78,0.22) 0%, rgba(255,59,78,0.03) 68%, transparent 100%)',
    glow: 'drop-shadow(0 0 8px rgba(255,59,78,0.42))',
    borderGrad: 'linear-gradient(135deg, #FF3B4E 0%, #FF9AA3 52%, #FF3B4E 100%)',
    blink: true,
    priority: 0,
  },
  CONFIRM: {
    tag: 'CONFIRM · 확인',
    neon: '#22D3EE',
    sub: '#7DE8FA',
    tintBg: 'linear-gradient(120deg, rgba(34,211,238,0.16) 0%, rgba(34,211,238,0.02) 68%, transparent 100%)',
    glow: 'drop-shadow(0 0 6px rgba(34,211,238,0.45))',
    borderGrad: 'linear-gradient(135deg, #22D3EE 0%, #0A1A26 60%, #22D3EE 100%)',
    blink: false,
    priority: 1,
  },
  MICRO: {
    tag: 'MICRO · 소액',
    neon: '#34F5C5',
    sub: '#8FFAE0',
    tintBg: 'linear-gradient(120deg, rgba(52,245,197,0.16) 0%, rgba(52,245,197,0.02) 68%, transparent 100%)',
    glow: 'drop-shadow(0 0 7px rgba(52,245,197,0.32))',
    borderGrad: 'linear-gradient(135deg, #34F5C5 0%, #8FFAE0 52%, #34F5C5 100%)',
    blink: false,
    priority: 2,
  },
  UNVERIFIED: {
    tag: 'UNVERIFIED · 불확실',
    neon: '#FBBF24',
    sub: '#FCD571',
    tintBg: 'linear-gradient(120deg, rgba(251,191,36,0.15) 0%, rgba(251,191,36,0.02) 68%, transparent 100%)',
    glow: 'drop-shadow(0 0 6px rgba(251,191,36,0.30))',
    borderGrad: 'linear-gradient(135deg, #FBBF24 0%, #FCD571 52%, #FBBF24 100%)',
    blink: false,
    priority: 3,
  },
};

function formatMmSs(sec: number): string {
  const safe = Math.max(0, sec);
  const mm = String(Math.floor(safe / 60)).padStart(2, '0');
  const ss = String(safe % 60).padStart(2, '0');
  return `${mm}:${ss}`;
}

export function litBarsForScore(score: number): number {
  const clamped = Math.max(0, Math.min(100, score));
  return Math.max(0, Math.min(5, Math.round(clamped / 20)));
}

export const CyberpunkBannerStack: React.FC<CyberpunkBannerStackProps> = ({
  showHud,
  hudChipText,
  hudActive,
  hudMode,
  hudMinimized = true,
  onChangeHudMode,
  onToggleHudMinimize,
  floodBlockedCount = 0,
  autoTouchPriorityActive = false,
  banners,
  reducedMotion = false,
  isNarrow = false,
  isWide = false,
  carouselDurationSec = 180,
  urgentOptions,
  urgentSettling = false,
  urgentLeaving = false,
  urgentStartedAtMs = Date.now(),
  urgentTriggerKey = 0,
  audioCycleStartPerfMs = 0,
  onDismissBanner,
  onDismissAll,
}) => {
  // 오더 단위 그룹화 + 고액순 정렬 (다중 퀵 2건 이상이면 상단 최대 2박스 캐러셀 전환)
  const orderGroups = useMemo(() => {
    const map = new Map<string, CyberSpecBanner[]>();
    banners.forEach((b) => {
      const key = b.orderId || b.id;
      const list = map.get(key) ?? [];
      list.push(b);
      map.set(key, list);
    });
    return Array.from(map.entries())
      .map(([orderId, items]) => {
        const sorted = [...items].sort(
          (a, b) => KIND_STYLE[a.kind].priority - KIND_STYLE[b.kind].priority
        );
        const maxPrice = Math.max(...sorted.map((x) => x.priceWon ?? 0));
        return {
          orderId,
          maxPrice,
          items: sorted.slice(0, 2),
        };
      })
      .sort((a, b) => b.maxPrice - a.maxPrice);
  }, [banners]);

  const isMultiOrder = orderGroups.length >= 2;
  const firstOrderId = orderGroups[0]?.orderId ?? '';
  const [pageIndex, setPageIndex] = useState(0);
  const [pageStartedAtMs, setPageStartedAtMs] = useState(() => Date.now());
  const [nowMs, setNowMs] = useState(() => Date.now());

  useEffect(() => {
    setPageIndex((prev) => {
      if (orderGroups.length === 0) return 0;
      if (prev >= orderGroups.length) return 0;
      return prev;
    });
    setPageStartedAtMs(Date.now());
  }, [firstOrderId, orderGroups.length]);

  useEffect(() => {
    if (!isMultiOrder) return;
    const tickId = window.setInterval(() => {
      const now = Date.now();
      setNowMs(now);
      if (now - pageStartedAtMs >= CAROUSEL_INTERVAL_MS) {
        setPageIndex((prev) => (prev + 1) % orderGroups.length);
        setPageStartedAtMs(now);
      }
    }, 180);
    return () => window.clearInterval(tickId);
  }, [isMultiOrder, orderGroups.length, pageStartedAtMs]);

  const safePageIndex = orderGroups.length > 0 ? pageIndex % orderGroups.length : 0;
  const visibleBanners = useMemo(() => {
    if (!isMultiOrder) {
      return [...banners]
        .sort((a, b) => {
          const pDiff = KIND_STYLE[a.kind].priority - KIND_STYLE[b.kind].priority;
          if (pDiff !== 0) return pDiff;
          return (b.priceWon ?? 0) - (a.priceWon ?? 0);
        })
        .slice(0, 2);
    }
    return orderGroups[safePageIndex]?.items ?? [];
  }, [isMultiOrder, banners, orderGroups, safePageIndex]);

  const effectiveHudMode: AutoTouchHudMode = hudMode ?? (hudMinimized ? 'statusbar' : 'expanded');
  const showFloatingHudBar =
    showHud &&
    effectiveHudMode !== 'statusbar' &&
    effectiveHudMode !== 'notification' &&
    visibleBanners.length === 0;

  if (!showFloatingHudBar && visibleBanners.length === 0) return null;

  const hasUrgentBanner = visibleBanners.some((b) => b.kind === 'URGENT');
  const calmEffective = reducedMotion || !!urgentOptions?.calmMode;
  const pageElapsedMs = Math.max(0, nowMs - pageStartedAtMs);
  const pageProgress = Math.max(0, Math.min(1, pageElapsedMs / CAROUSEL_INTERVAL_MS));
  const fallbackDurSec = urgentOptions?.displaySeconds ?? carouselDurationSec;
  const maxExpiresAtMs = banners.reduce<number>(
    (acc, b) => (b.expiresAtMs && b.expiresAtMs > acc ? b.expiresAtMs : acc),
    0
  );
  const carouselRemainSec =
    maxExpiresAtMs > 0
      ? Math.max(0, Math.ceil((maxExpiresAtMs - nowMs) / 1000))
      : Math.max(0, fallbackDurSec - Math.floor(Math.max(0, nowMs - urgentStartedAtMs) / 1000));

  const jumpPage = (nextIdx: number) => {
    if (orderGroups.length === 0) return;
    const normalized = (nextIdx + orderGroups.length) % orderGroups.length;
    setPageIndex(normalized);
    setPageStartedAtMs(Date.now());
    setNowMs(Date.now());
  };

  return (
    <div
      className={`absolute top-1.5 inset-x-1.5 z-30 flex flex-col pointer-events-none ${
        calmEffective ? 'cyber-reduced-motion' : ''
      }`}
    >
      {/* 상단 고정 HUD: 4단 모드 ('statusbar' 시계·배터리 줄 0% 침범 / 'notification' 위 알림창 / 'micro' 초소형 / 'expanded' 전체 바) — 경보 배너 표시 중 자동 숨김 */}
      {showFloatingHudBar && (
        effectiveHudMode === 'micro' ? (
          <div className="flex items-center justify-end gap-1">
            <button
              type="button"
              onClick={() => (onChangeHudMode ? onChangeHudMode('expanded') : onToggleHudMinimize?.())}
              title="상단 자동터치 HUD 펼치기"
              className={`pointer-events-auto inline-flex items-center gap-1 rounded-full px-1.5 py-[2px] bg-[#050A12]/90 border shadow-[0_2px_6px_rgba(0,0,0,0.5)] transition-colors ${
                hudActive
                  ? 'border-[#34F5C5]/80 text-[#34F5C5]'
                  : hasUrgentBanner
                    ? 'border-[#FF3B4E]/80 text-[#FF9AA3]'
                    : 'border-[#22D3EE]/70 text-[#7DE8FA]'
              }`}
            >
              <span
                className={`w-1.5 h-1.5 rounded-full shrink-0 ${
                  hudActive ? 'bg-[#34F5C5] animate-pulse' : hasUrgentBanner ? 'bg-[#FF3B4E]' : 'bg-[#22D3EE]'
                }`}
              />
              <span className="font-hud-mono font-bold text-[8.5px] tracking-[0.02em] whitespace-nowrap leading-none">
                {hudChipText}
              </span>
              {floodBlockedCount > 0 && (
                <span className="text-[8px] font-mono font-bold text-amber-300 leading-none">
                  ·폭주{floodBlockedCount}
                </span>
              )}
              <span className="text-[8px] opacity-75 leading-none">▾</span>
            </button>
            {onChangeHudMode && (
              <button
                type="button"
                onClick={() => onChangeHudMode('statusbar')}
                title="화면 영역 침범 없이 맨 위 시간·배터리 줄로 이동"
                className="pointer-events-auto px-1.5 py-[2px] rounded-full bg-[#050A12]/85 border border-cyan-500/60 text-[8px] font-semibold text-cyan-200 hover:bg-slate-800 whitespace-nowrap leading-none"
              >
                시간줄
              </button>
            )}
            {onChangeHudMode && (
              <button
                type="button"
                onClick={() => onChangeHudMode('notification')}
                title="화면 위 플로팅 배너를 숨기고 휴대폰 위 알림창에만 작게 표시"
                className="pointer-events-auto px-1.5 py-[2px] rounded-full bg-[#050A12]/85 border border-slate-600/80 text-[8px] font-semibold text-slate-200 hover:bg-slate-800 whitespace-nowrap leading-none"
              >
                알림창
              </button>
            )}
          </div>
        ) : (
          <div className="pointer-events-auto w-full bg-black/95 px-2 py-1 flex items-center justify-between gap-1.5 border border-[#0b3a44]">
            <div className="flex items-center gap-1.5 min-w-0">
              <span
                className={`font-hud-mono tracking-[0.06em] text-[#eef5ff] uppercase whitespace-nowrap ${
                  isNarrow ? 'text-[9.5px]' : 'text-[10px]'
                }`}
              >
                <b className="text-[#22d3ee]">QUICKCALL</b> // {autoTouchPriorityActive ? '터치 최우선' : '감시 중'}
              </span>
              {floodBlockedCount > 0 && (
                <span className="px-1 py-0.5 text-[8.5px] font-mono font-bold bg-amber-950 text-amber-300 border border-amber-500/60 whitespace-nowrap">
                  폭주차단 {floodBlockedCount}
                </span>
              )}
            </div>
            <div className="flex items-center gap-1 shrink-0">
              <span
                className={`px-1.5 py-0.5 font-hud-mono font-bold tracking-[0.04em] whitespace-nowrap ${
                  isNarrow ? 'text-[8.5px]' : 'text-[9.5px]'
                }`}
                style={{
                  color: hasUrgentBanner ? '#ff9aa3' : hudActive ? '#34F5C5' : '#22D3EE',
                  backgroundColor: hasUrgentBanner
                    ? 'rgba(255,59,78,0.14)'
                    : hudActive
                      ? 'rgba(52,245,197,0.14)'
                      : 'rgba(34,211,238,0.10)',
                  border: `1px solid ${
                    hasUrgentBanner
                      ? '#ff3b4e'
                      : hudActive
                        ? 'rgba(52,245,197,0.7)'
                        : 'rgba(34,211,238,0.75)'
                  }`,
                }}
              >
                ● {hudChipText}
              </span>
              {onChangeHudMode && (
                <button
                  type="button"
                  onClick={() => onChangeHudMode('statusbar')}
                  className="px-1.5 py-0.5 text-[8.5px] font-mono font-semibold text-cyan-200 bg-cyan-950/90 border border-cyan-600/60 hover:bg-cyan-900 whitespace-nowrap"
                >
                  시간줄
                </button>
              )}
              {onChangeHudMode && (
                <button
                  type="button"
                  onClick={() => onChangeHudMode('notification')}
                  className="px-1.5 py-0.5 text-[8.5px] font-mono font-semibold text-emerald-200 bg-emerald-950/90 border border-emerald-600/60 hover:bg-emerald-900 whitespace-nowrap"
                >
                  알림창
                </button>
              )}
              {(onChangeHudMode || onToggleHudMinimize) && (
                <button
                  type="button"
                  onClick={() => (onChangeHudMode ? onChangeHudMode('micro') : onToggleHudMinimize?.())}
                  className="px-1.5 py-0.5 text-[8.5px] font-mono font-semibold text-slate-300 bg-slate-900 border border-slate-700 hover:bg-slate-800 whitespace-nowrap"
                >
                  미니점 ▴
                </button>
              )}
            </div>
          </div>
        )
      )}

      {/* 다중 퀵 오더(2건 이상) 7초 오른쪽 전환 컴팩트 캐러셀 헤더 바 */}
      {isMultiOrder && (
        <div className="pointer-events-auto mt-[4px] bg-[#040912]/95 border border-[#22d3ee]/60 overflow-hidden">
          <div className="px-2 py-1 flex items-center justify-between gap-1.5">
            <span
              className={`font-hud-mono font-bold text-[#7de8fa] leading-tight whitespace-nowrap ${
                isNarrow ? 'text-[9px]' : 'text-[10px]'
              }`}
            >
              다중 퀵 {safePageIndex + 1}/{orderGroups.length} · 고액순 7초 전환 · {formatMmSs(carouselRemainSec)}
            </span>
            <div className="flex items-center gap-1 shrink-0">
              <button
                type="button"
                aria-label="이전 오더"
                onClick={() => jumpPage(safePageIndex - 1)}
                className="w-5 h-5 flex items-center justify-center bg-[#0f1f30] hover:bg-[#1a334d] text-[#dcebfa] border border-[#2a4a6a] text-[12px] leading-none"
              >
                ‹
              </button>
              <button
                type="button"
                aria-label="다음 오더"
                onClick={() => jumpPage(safePageIndex + 1)}
                className="w-5 h-5 flex items-center justify-center bg-[#0f1f30] hover:bg-[#1a334d] text-[#dcebfa] border border-[#2a4a6a] text-[12px] leading-none"
              >
                ›
              </button>
              <button
                type="button"
                onClick={() => (onDismissAll ? onDismissAll() : onDismissBanner?.(visibleBanners[0]?.id ?? ''))}
                className="px-1.5 h-5 bg-[#2a0c13] hover:bg-[#47141f] text-[#ff9aa3] border border-[#ff3b4e]/70 text-[9.5px] font-bold leading-none"
              >
                닫기
              </button>
            </div>
          </div>

          <div className="px-2 pb-1 flex items-center justify-center gap-1.5">
            {orderGroups.map((g, idx) => (
              <button
                key={g.orderId}
                type="button"
                aria-label={`${idx + 1}번째 오더 보기`}
                onClick={() => jumpPage(idx)}
                className={`h-1.5 transition-all ${
                  idx === safePageIndex ? 'w-4 bg-[#22d3ee]' : 'w-1.5 bg-[#2a4054] hover:bg-[#466785]'
                }`}
              />
            ))}
          </div>

          <div className="w-full h-[2px] bg-[#0f1f30]">
            <div
              className="h-full bg-gradient-to-r from-[#22d3ee] to-[#ff3b4e] origin-left"
              style={{ transform: `scaleX(${pageProgress})` }}
            />
          </div>
        </div>
      )}

      {/* 현재 페이지 배너(최대 2박스): 오른쪽에서 슬라이드 전환 */}
      <div
        key={isMultiOrder ? `page-${safePageIndex}-${orderGroups[safePageIndex]?.orderId}` : 'single-page'}
        className={`flex flex-col ${isMultiOrder && !calmEffective ? 'qc-carousel-slide-in' : ''}`}
      >
        {visibleBanners.map((banner, idx) => {
          const st = KIND_STYLE[banner.kind];
          const prev = idx > 0 ? visibleBanners[idx - 1] : null;
          const isSameOrderPair = prev !== null && prev.orderId.length > 0 && prev.orderId === banner.orderId;
          const marginTopClass =
            idx === 0 ? (showFloatingHudBar || isMultiOrder ? 'mt-[5px]' : '') : isSameOrderPair ? 'mt-[4px]' : 'mt-[5px]';

          if (banner.kind === 'URGENT') {
            const styleId = urgentOptions?.style ?? 'PREMIUM_HUD';
            const itemStartedAt = banner.startedAtMs ?? urgentStartedAtMs;
            const displaySeconds =
              banner.expiresAtMs && itemStartedAt
                ? Math.max(1, Math.round((banner.expiresAtMs - itemStartedAt) / 1000))
                : (urgentOptions?.displaySeconds ?? 60);
            const handleSingleUrgentDismiss = () => {
              if (onDismissBanner) onDismissBanner(banner.id);
              else onDismissAll?.();
            };
            return (
              <div key={banner.id} className={marginTopClass}>
                {styleId === 'RED_ALERT_CARD' ? (
                  <RedAlertBreakingCard
                    priceWon={banner.priceWon}
                    typeCargoLine={banner.typeCargoLine}
                    metaText={banner.metaText}
                    confidenceScore={banner.confidenceScore}
                    confidenceGrade={banner.confidenceGrade}
                    dlBoostPoints={banner.dlBoostPoints}
                    isReAlert={banner.isReAlert}
                    isNarrow={isNarrow}
                    isWide={isWide}
                    settling={urgentSettling}
                    leaving={urgentLeaving}
                    calm={calmEffective}
                    displaySeconds={displaySeconds}
                    startedAtMs={itemStartedAt}
                    triggerKey={urgentTriggerKey}
                    onDismiss={handleSingleUrgentDismiss}
                  />
                ) : (
                  <PremiumUrgentBannerCard
                    priceWon={banner.priceWon}
                    typeCargoLine={banner.typeCargoLine}
                    metaText={banner.metaText}
                    orderId={banner.orderId}
                    confidenceScore={banner.confidenceScore}
                    confidenceGrade={banner.confidenceGrade}
                    dlBoostPoints={banner.dlBoostPoints}
                    isReAlert={banner.isReAlert}
                    isNarrow={isNarrow}
                    isWide={isWide}
                    settling={urgentSettling}
                    leaving={urgentLeaving}
                    calm={calmEffective}
                    displaySeconds={displaySeconds}
                    startedAtMs={itemStartedAt}
                    triggerKey={urgentTriggerKey}
                    urgentOptions={urgentOptions}
                    audioCycleStartPerfMs={audioCycleStartPerfMs}
                    onDismiss={handleSingleUrgentDismiss}
                  />
                )}
              </div>
            );
          }

          const modeSuffix = banner.silentOnly
            ? ' · 무음'
            : banner.prioritySoundSkipped
              ? ' · F4 음생략'
              : banner.vibrateOnly
                ? ' · 진동'
                : '';

          if (banner.kind === 'CONFIRM') {
            return (
              <div key={banner.id} className={marginTopClass}>
                <ConfirmAlertBannerCard
                  priceWon={banner.priceWon}
                  typeCargoLine={banner.typeCargoLine}
                  metaText={banner.metaText}
                  confidenceScore={banner.confidenceScore}
                  confidenceGrade={banner.confidenceGrade}
                  modeSuffix={modeSuffix}
                  isNarrow={isNarrow}
                  onDismiss={() => (onDismissAll ? onDismissAll() : onDismissBanner?.(banner.id))}
                />
              </div>
            );
          }

          const litBars = litBarsForScore(banner.confidenceScore);
          const digitScale = computePriceDigitScale(banner.priceWon);
          const priceFontPx = Math.max(15, Math.round((isNarrow ? 17.5 : isWide ? 22 : 19) * digitScale));
          const typeFontPx = isNarrow ? 11.5 : isWide ? 13.5 : 12.5;
          const metaFontPx = isNarrow ? 9.5 : isWide ? 11.5 : 10.5;

          return (
            <div
              key={banner.id}
              onClick={() => (onDismissAll ? onDismissAll() : onDismissBanner?.(banner.id))}
              role="button"
              tabIndex={0}
              onKeyDown={(e) => {
                if (e.key === 'Enter' || e.key === ' ') {
                  if (onDismissAll) onDismissAll();
                  else onDismissBanner?.(banner.id);
                }
              }}
              title="클릭하여 배너 닫기"
              className={`pointer-events-auto cursor-pointer select-none cyber-banner-enter ${marginTopClass}`}
              style={{ filter: st.glow }}
            >
              <div className="cyber-chamfer p-[1.5px]" style={{ background: st.borderGrad }}>
                <div
                  className={`cyber-chamfer relative overflow-hidden flex items-center justify-between gap-2 ${
                    isNarrow ? 'px-2 py-1.5' : isWide ? 'px-3 py-2.5' : 'px-2.5 py-2'
                  }`}
                  style={{
                    background: 'radial-gradient(120% 140% at 20% 0%, #0E1A2B 0%, #05080D 82%)',
                  }}
                >
                  <div className="absolute inset-0 pointer-events-none" style={{ background: st.tintBg }} />
                  <div className="absolute inset-0 pointer-events-none cyber-grid-scanline" />

                  {/* 좌측 콘텐츠: 단가 가림 방지 + 정보 전체 줄바꿈 표시 */}
                  <div className="relative z-10 min-w-0 flex-1">
                    <div className="flex flex-wrap items-center gap-x-1.5 gap-y-0.5">
                      <span
                        className={`font-hud-mono font-bold tracking-[0.08em] uppercase whitespace-nowrap ${
                          isNarrow ? 'text-[9px]' : 'text-[10px]'
                        }`}
                        style={{ color: st.sub }}
                      >
                        {st.tag}
                        {modeSuffix}
                      </span>
                    </div>

                    {banner.kind === 'UNVERIFIED' ? (
                      <div
                        className="font-hud-num text-[15px] font-bold leading-tight whitespace-normal break-words mt-0.5"
                        style={{
                          color: st.sub,
                          textShadow: `0 0 8px ${st.neon}66`,
                        }}
                      >
                        인식 불확실 — 직접 확인
                      </div>
                    ) : (
                      <div className="flex flex-wrap items-baseline gap-x-1.5 gap-y-0.5 mt-0.5 min-w-0">
                        {banner.priceWon !== null && banner.priceWon > 0 && (
                          <span className="shrink-0 flex items-baseline">
                            <span
                              className="font-hud-num font-bold leading-none text-white"
                              style={{ fontSize: `${priceFontPx}px` }}
                            >
                              {banner.priceWon.toLocaleString('ko-KR')}
                            </span>
                            <span
                              className="font-hud-num text-[11px] font-bold ml-0.5"
                              style={{ color: st.sub }}
                            >
                              원
                            </span>
                          </span>
                        )}
                        <span
                          className="font-bold whitespace-normal break-words leading-snug"
                          style={{
                            fontSize: `${typeFontPx}px`,
                            color: '#DCEBFA',
                          }}
                        >
                          {banner.typeCargoLine}
                        </span>
                      </div>
                    )}

                    <div
                      className="font-hud-mono text-[#9DB4CA] whitespace-normal break-words leading-snug mt-0.5"
                      style={{ fontSize: `${metaFontPx}px` }}
                    >
                      {banner.kind === 'UNVERIFIED'
                        ? `단가 출처 불분명 ▸ ${banner.metaText}`
                        : `${banner.metaPrefix} ▸ ${banner.metaText}`}
                    </div>
                  </div>

                  {/* 우측 5-bar 신뢰도 미터 + % + 등급 */}
                  <div className="relative z-10 shrink-0 flex flex-col items-end justify-center pl-1.5 border-l border-white/10">
                    <div className="flex items-end gap-[2px] h-[16px]" aria-label={`신뢰도 ${banner.confidenceScore}%`}>
                      {[0, 1, 2, 3, 4].map((barIdx) => {
                        const isLit = barIdx < litBars;
                        const heightPx = 5.5 + barIdx * 2.5;
                        return (
                          <span
                            key={barIdx}
                            className={isNarrow ? 'w-[3px]' : 'w-[3.5px]'}
                            style={{
                              height: `${heightPx}px`,
                              backgroundColor: isLit ? st.neon : '#26303D',
                              boxShadow: isLit ? `0 0 5px ${st.neon}88` : 'none',
                            }}
                          />
                        );
                      })}
                    </div>
                    <span className="font-hud-mono text-[9.5px] font-bold text-white leading-none mt-1">
                      {Math.max(0, Math.min(100, banner.confidenceScore))}%
                    </span>
                    <span
                      className="font-hud-mono text-[8.5px] font-bold leading-tight"
                      style={{ color: st.sub }}
                    >
                      {banner.confidenceGrade}
                    </span>
                  </div>
                </div>
              </div>
            </div>
          );
        })}
      </div>
    </div>
  );
};
