/**
 * 퀵콜 매니저 온디바이스 퀵오더 자동 캡처 + 딥러닝(3계층 MLP 신경망) + 정교 분석 리포트 엔진 (v2.7.0)
 * (Android OrderDeepLearningEngine.kt / AlertSampleLogger.kt와 동일한 16 -> 12 -> 8 -> 1 아키텍처,
 *  5대 분류체계, 걸러진 알림 사유 사전, JSON/CSV 분석 리포트 내보내기 구현)
 */

export type OrderClassCategory = 'URGENT' | 'CONFIRM' | 'MICRO' | 'UNVERIFIED';
export type AnalyticsRecordCategory = OrderClassCategory | 'FILTERED';

export interface VisualFeatureSummary {
  tealAcceptColorRatio: number;
  cardWhiteLuminanceRatio: number;
  badgeRedAmberRatio: number;
  badgeBlueCyanRatio: number;
  edgeSharpness: number;
  capturedBitmapAvailable: boolean;
}

export interface OrderFeatureInput {
  appPackage: string;
  quickTypeLabel: string;
  cargoLabel: string;
  priceWon: number | null;
  priceSourceLabel: string;
  hasLiteralQuickBadge: boolean;
  buttonVerified: boolean;
  isSingleOrderScreen: boolean;
  hasCrossContamination: boolean;
  consecutiveFrames: number;
  isOcrSource: boolean;
  visual?: VisualFeatureSummary;
}

export interface CapturedLearningSample {
  id: string;
  timestamp: string;
  timestampMs: number;
  fingerprint: string;
  category: OrderClassCategory;
  quickTypeLabel: string;
  cargoLabel: string;
  priceWon: number | null;
  priceSourceLabel: string;
  routeHint: string;
  imageDataUrl: string;
  gallerySaved: boolean;
  galleryFileName: string;
  features: number[];
  label: number; // 1 = 유효 오더, 0 = 오탐
  visualTealRatio: number;
  visualSharpness: number;
  predictedProb: number;
  similarity: number;
  boostPoints: number;
  outcomeReason?: string;
}

export interface AnalyticsSampleRecord {
  id: number;
  time: string;
  timestampMs?: number;
  category: string; // URGENT | CHECK | SMALL_PRICE | UNVERIFIED | FILTERED
  priceWon: number | null;
  score: number;
  grade: '인식' | '중간' | '낮음';
  mode: string;
  reason: string;
  reasonKo?: string;
  detail?: string;
  source?: string;
  summary?: string;
}

export interface DeepLearningSnapshot {
  capturedCount: number;
  totalLifetimeCaptured: number;
  gallerySavedCount: number;
  positiveCount: number;
  negativeCount: number;
  trainedSteps: number;
  estimatedAccuracyPct: number;
  recentLoss: number;
  lastBoostPoints: number;
  lastGalleryFileName: string | null;
  categoryCounts: Record<OrderClassCategory, number>;
  samples: CapturedLearningSample[];
}

export interface PredictionOutput {
  neuralProbability: number;
  visualSimilarity: number;
  confidenceDeltaPoints: number;
  calibratedScore: number;
  learnedSampleCount: number;
  modelAccuracyPct: number;
}

export const CATEGORY_LABELS_KO: Record<string, { label: string; short: string; desc: string }> = {
  URGENT: { label: '긴급 오더', short: '긴급', desc: '단가·유형·크기·수락 조건 충족' },
  CONFIRM: { label: '확인 알림', short: '확인', desc: '검색어/키워드 조건 일치 알림' },
  CHECK: { label: '확인 알림', short: '확인', desc: '검색어/키워드 조건 일치 알림' },
  MICRO: { label: '소액 퀵', short: '소액', desc: '소액 기준금액 미만 퀵 오더' },
  SMALL_PRICE: { label: '소액 퀵', short: '소액', desc: '소액 기준금액 미만 퀵 오더' },
  UNVERIFIED: { label: '불확실(무음)', short: '불확실', desc: '낮은 신뢰도 · 무음 배너만 표시' },
  FILTERED: { label: '걸러진 알림', short: '걸러짐', desc: '규칙·필터에 의해 알림/터치 차단' },
};

export const REASON_LABELS_KO: Record<string, string> = {
  PASS: '정상 통과 · 모든 감지 조건 충족',
  MID_CONF: '중간 신뢰도(60~84%) · 오탐 방지용 배너+진동만 출력',
  LOW_CONF: '낮은 신뢰도(60% 미만) · 소리 차단 후 불확실(무음) 배너만 표시',
  DUP_ORDER: '동일 오더 중복 감지(180초 억제) · 같은 오더 재울림 차단',
  SCROLL_UNSTABLE: '화면 스크롤 이동 중 · 흔들림 안정화 대기',
  FRAME_UNSTABLE: '연속 프레임 검증 미완료 · 오인식 방지 대기',
  BURST_MODE: '폭주 요약 모드 · 다량 오더 수신으로 알림음 생략(진동/배너)',
  SOUND_SKIPPED_BY_PRIORITY: '긴급 오디오 우선권(F4) · 긴급 경보음 재생 중 보조음 생략',
  TRANSITION_GUARD: '화면 전환 직후(0.7초) · 잔상 오감지 보호 구간',
  WARMUP_GUARD: '서비스 시작 직후(5초) · 초기 워밍업 보호 구간',
  URGENT_FLOOD_GUARD: '긴급 폭주 방지 · 짧은 간격 재발령/상한 초과 차단',
  CHECK_FLOOD_GUARD: '확인 폭주 방지 · 짧은 간격 확인알람 반복 차단',
  SMALL_PRICE_FLOOD_GUARD: '소액 폭주 방지 · 짧은 간격 소액알람 반복 차단',
  UNVERIFIED_FLOOD_GUARD: '불확실 폭주 방지 · 저신뢰 배너 연발 차단',
  CATEGORY_COOLDOWN: '카테고리 쿨타임 적용 중 · 설정된 재알림 대기 시간',
  URGENT_GUARD: '긴급 폭주/쿨타임 보호 · 무음 배너만 유지',
  BLACKLIST_BLOCKED: '제외 키워드(블랙리스트) 감지 · 알림 및 자동터치 차단',
  BELOW_MIN_PRICE: '기준단가 미달 · 설정 최소금액보다 낮아 긴급/터치 제외',
  NON_QUICK_SERVICE: '비퀵 서비스(택시·대리 등) · 퀵 오더가 아니므로 제외',
  ASSIGNED_SCREEN: '배정 완료/내 오더 화면 · 이미 수락된 오더 중복 알림 차단',
  POPUP_BLOCKED: '안내 팝업 가림 감지 · 오터치 방지를 위해 차단',
  NO_ACCEPT_BUTTON: '수락 버튼 없음(상세보기/정보카드) · 자동터치 대상 제외',
  CATEGORY_DISABLED: '알람 스위치 꺼짐 · 사용자가 해당 카테고리 알림 비활성화',
  APP_EXCLUDED: '대상 앱 제외 · 허용 목록에 없는 앱 화면이므로 무시',
  SCREEN_OFF_SMALL_DISABLED: '화면 꺼짐 소액 차단 · 꺼진 화면에서 소액 알림 꺼짐 설정',
  CONDITION_MISMATCH: '유형·크기 조건 불일치 · 선택된 퀵/물품 크기 외 오더',
};

export const OUTPUT_MODE_LABELS_KO: Record<string, string> = {
  NORMAL: '정상 출력(배너+알림음)',
  BANNER_VIBRATE: '배너+진동(음 생략)',
  BANNER_AND_VIBRATE_ONLY: '배너+진동(음 생략)',
  SILENT_UNCERTAIN: '불확실 무음 배너',
  SILENT_UNCERTAIN_BANNER: '불확실 무음 배너',
  COOLDOWN_OR_FLOOD_SILENT: '쿨타임·폭주 무음 유지',
  SUPPRESSED: '차단·걸러짐(미출력)',
  FILTERED_OUT: '차단·걸러짐(미출력)',
};

export function getReasonLabelKo(code: string, fallbackDetail?: string): string {
  const mapped = REASON_LABELS_KO[code];
  if (mapped) {
    return fallbackDetail ? `${mapped} (${fallbackDetail})` : mapped;
  }
  return fallbackDetail || code || '기타 필터 기준';
}

export function getCategoryLabelKo(category: string): string {
  return CATEGORY_LABELS_KO[category]?.label ?? category;
}

export function getOutputModeLabelKo(mode: string): string {
  return OUTPUT_MODE_LABELS_KO[mode] ?? mode;
}

export function isFilteredRecord(record: Pick<AnalyticsSampleRecord, 'category' | 'mode' | 'reason'>): boolean {
  if (record.category === 'FILTERED') return true;
  if (record.mode === 'SUPPRESSED' || record.mode === 'FILTERED_OUT' || record.mode === 'COOLDOWN_OR_FLOOD_SILENT') {
    return true;
  }
  return (
    record.reason.includes('FLOOD_GUARD') ||
    record.reason.includes('COOLDOWN') ||
    record.reason.includes('BLOCKED') ||
    record.reason === 'DUP_ORDER' ||
    record.reason === 'NON_QUICK_SERVICE' ||
    record.reason === 'BELOW_MIN_PRICE' ||
    record.reason === 'ASSIGNED_SCREEN' ||
    record.reason === 'APP_EXCLUDED' ||
    record.reason === 'CATEGORY_DISABLED' ||
    record.reason === 'CONDITION_MISMATCH' ||
    record.reason === 'NO_ACCEPT_BUTTON' ||
    record.reason === 'SCREEN_OFF_SMALL_DISABLED'
  );
}

export interface ClassificationSummary {
  totalEvaluated: number;
  byCategory: Array<{
    key: AnalyticsRecordCategory;
    label: string;
    short: string;
    count: number;
    ratioPct: number;
    avgScore: number;
    avgPriceWon: number | null;
  }>;
  filteredTotal: number;
  filteredReasons: Array<{
    reasonCode: string;
    reasonKo: string;
    count: number;
    lastPriceWon: number | null;
    lastTime: string;
  }>;
}

export function computeClassificationSummary(
  records: AnalyticsSampleRecord[],
  dlSnapshot?: DeepLearningSnapshot
): ClassificationSummary {
  const buckets: Record<AnalyticsRecordCategory, AnalyticsSampleRecord[]> = {
    URGENT: [],
    CONFIRM: [],
    MICRO: [],
    UNVERIFIED: [],
    FILTERED: [],
  };

  const reasonMap = new Map<
    string,
    { count: number; lastPriceWon: number | null; lastTime: string; detail?: string }
  >();

  for (const r of records) {
    if (isFilteredRecord(r)) {
      buckets.FILTERED.push(r);
      const prev = reasonMap.get(r.reason);
      if (prev) {
        prev.count += 1;
      } else {
        reasonMap.set(r.reason, {
          count: 1,
          lastPriceWon: r.priceWon,
          lastTime: r.time,
          detail: r.detail,
        });
      }
      continue;
    }
    if (r.category === 'URGENT') buckets.URGENT.push(r);
    else if (r.category === 'CONFIRM' || r.category === 'CHECK') buckets.CONFIRM.push(r);
    else if (r.category === 'MICRO' || r.category === 'SMALL_PRICE') buckets.MICRO.push(r);
    else if (r.category === 'UNVERIFIED') buckets.UNVERIFIED.push(r);
    else buckets.FILTERED.push(r);
  }

  const totalEvaluated = records.length;
  const keys: AnalyticsRecordCategory[] = ['URGENT', 'CONFIRM', 'MICRO', 'UNVERIFIED', 'FILTERED'];
  const byCategory = keys.map((key) => {
    const items = buckets[key];
    const count =
      items.length > 0
        ? items.length
        : key !== 'FILTERED' && dlSnapshot
          ? dlSnapshot.categoryCounts[key] ?? 0
          : 0;
    const denom = Math.max(1, totalEvaluated > 0 ? totalEvaluated : dlSnapshot?.totalLifetimeCaptured ?? 1);
    const avgScore =
      items.length > 0
        ? Math.round(items.reduce((acc, it) => acc + it.score, 0) / items.length)
        : 0;
    const priced = items.filter((it) => it.priceWon !== null && it.priceWon > 0);
    const avgPriceWon =
      priced.length > 0
        ? Math.round(priced.reduce((acc, it) => acc + (it.priceWon ?? 0), 0) / priced.length)
        : null;
    return {
      key,
      label: CATEGORY_LABELS_KO[key].label,
      short: CATEGORY_LABELS_KO[key].short,
      count,
      ratioPct: totalEvaluated > 0 ? Math.round((items.length / denom) * 100) : 0,
      avgScore,
      avgPriceWon,
    };
  });

  const filteredReasons = Array.from(reasonMap.entries())
    .map(([reasonCode, info]) => ({
      reasonCode,
      reasonKo: getReasonLabelKo(reasonCode, info.detail),
      count: info.count,
      lastPriceWon: info.lastPriceWon,
      lastTime: info.lastTime,
    }))
    .sort((a, b) => b.count - a.count);

  return {
    totalEvaluated,
    byCategory,
    filteredTotal: buckets.FILTERED.length,
    filteredReasons,
  };
}

const FEATURE_DIM = 16;
const HIDDEN1_DIM = 12;
const HIDDEN2_DIM = 8;
const LEARNING_RATE = 0.085;
const L2_DECAY = 0.0005;
const MAX_WEB_SAMPLES = 36;
const STORAGE_KEY = 'quickcall_dl_engine_v2';

interface PersistedModel {
  w1: number[][];
  b1: number[];
  w2: number[][];
  b2: number[];
  w3: number[];
  b3: number;
  trainedSteps: number;
  recentLoss: number;
  lastBoostPoints: number;
  totalLifetimeCaptured: number;
  gallerySavedCount: number;
  lastGalleryFileName: string | null;
  categoryCounts: Record<OrderClassCategory, number>;
  samples: CapturedLearningSample[];
}

function sigmoid(z: number): number {
  const c = Math.max(-30, Math.min(30, z));
  return 1 / (1 + Math.exp(-c));
}

function emptyCategoryCounts(): Record<OrderClassCategory, number> {
  return { URGENT: 0, CONFIRM: 0, MICRO: 0, UNVERIFIED: 0 };
}

function createInitialModel(): PersistedModel {
  const domainPrior = [
    0.65, 0.45, 0.6, 0.7, 0.35, 0.45, 0.75, 0.3,
    0.8, 0.45, 0.55, 0.35, 0.3, 0.3, 0.5, 0.55,
  ];
  const w1: number[][] = [];
  const b1: number[] = [];
  for (let i = 0; i < HIDDEN1_DIM; i++) {
    b1.push(-0.15 + (i % 3) * 0.06);
    const row: number[] = [];
    for (let j = 0; j < FEATURE_DIM; j++) {
      const harmonic = (((i * 7 + j * 13) % 11) - 5) * 0.03;
      row.push(domainPrior[j] * 0.28 + harmonic);
    }
    w1.push(row);
  }
  const w2: number[][] = [];
  const b2: number[] = [];
  for (let i = 0; i < HIDDEN2_DIM; i++) {
    b2.push(-0.1 + (i % 2) * 0.05);
    const row: number[] = [];
    for (let j = 0; j < HIDDEN1_DIM; j++) {
      const harmonic = (((i * 5 + j * 11) % 9) - 4) * 0.04;
      row.push(0.22 + harmonic);
    }
    w2.push(row);
  }
  const w3: number[] = [];
  for (let i = 0; i < HIDDEN2_DIM; i++) {
    w3.push(0.3 + (i % 3) * 0.05);
  }
  return {
    w1,
    b1,
    w2,
    b2,
    w3,
    b3: -1.15,
    trainedSteps: 0,
    recentLoss: 0.22,
    lastBoostPoints: 0,
    totalLifetimeCaptured: 0,
    gallerySavedCount: 0,
    lastGalleryFileName: null,
    categoryCounts: emptyCategoryCounts(),
    samples: [],
  };
}

class WebOrderDeepLearningEngine {
  private model: PersistedModel;

  constructor() {
    this.model = this.loadFromStorage();
  }

  private loadFromStorage(): PersistedModel {
    try {
      if (typeof window === 'undefined') return createInitialModel();
      const raw =
        window.localStorage.getItem(STORAGE_KEY) ||
        window.localStorage.getItem('quickcall_dl_engine_v1');
      if (!raw) return createInitialModel();
      const parsed = JSON.parse(raw) as Partial<PersistedModel>;
      if (!parsed.w1 || parsed.w1.length !== HIDDEN1_DIM) return createInitialModel();
      const base = createInitialModel();
      const samples = Array.isArray(parsed.samples)
        ? parsed.samples.map((s) => ({
            ...s,
            category: (s.category as OrderClassCategory) || 'URGENT',
            priceSourceLabel: s.priceSourceLabel || '수락버튼 단가',
            gallerySaved: Boolean(s.gallerySaved),
            galleryFileName: s.galleryFileName || '',
          }))
        : [];
      return {
        ...base,
        ...parsed,
        totalLifetimeCaptured: parsed.totalLifetimeCaptured ?? samples.length,
        gallerySavedCount: parsed.gallerySavedCount ?? samples.filter((s) => s.gallerySaved).length,
        lastGalleryFileName: parsed.lastGalleryFileName ?? null,
        categoryCounts: {
          ...emptyCategoryCounts(),
          ...(parsed.categoryCounts || {}),
        },
        samples,
      };
    } catch {
      return createInitialModel();
    }
  }

  private saveToStorage(): void {
    try {
      if (typeof window === 'undefined') return;
      window.localStorage.setItem(STORAGE_KEY, JSON.stringify(this.model));
    } catch {
      try {
        this.model.samples = this.model.samples.slice(-10);
        window.localStorage.setItem(STORAGE_KEY, JSON.stringify(this.model));
      } catch {
        // ignore quota errors
      }
    }
  }

  public captureOrderCardSnapshot(params: {
    category?: OrderClassCategory;
    priceWon: number | null;
    quickTypeLabel: string;
    cargoLabel: string;
    routeHint: string;
    hasAcceptButton: boolean;
    gallerySaved?: boolean;
    timestamp: string;
  }): { imageDataUrl: string; visual: VisualFeatureSummary } {
    const category = params.category ?? 'URGENT';
    if (typeof document === 'undefined') {
      return {
        imageDataUrl: '',
        visual: {
          tealAcceptColorRatio: params.hasAcceptButton ? 0.68 : 0.08,
          cardWhiteLuminanceRatio: 0.62,
          badgeRedAmberRatio: 0.14,
          badgeBlueCyanRatio: 0.24,
          edgeSharpness: 0.84,
          capturedBitmapAvailable: true,
        },
      };
    }

    const w = 360;
    const h = 152;
    const canvas = document.createElement('canvas');
    canvas.width = w;
    canvas.height = h;
    const ctx = canvas.getContext('2d');
    if (!ctx) {
      return {
        imageDataUrl: '',
        visual: {
          tealAcceptColorRatio: 0.5,
          cardWhiteLuminanceRatio: 0.5,
          badgeRedAmberRatio: 0.1,
          badgeBlueCyanRatio: 0.2,
          edgeSharpness: 0.75,
          capturedBitmapAvailable: false,
        },
      };
    }

    ctx.fillStyle = '#181C24';
    ctx.fillRect(0, 0, w, h);

    ctx.fillStyle = '#FFFFFF';
    ctx.fillRect(10, 12, w - 20, h - 24);

    ctx.strokeStyle = '#E5E7EB';
    ctx.lineWidth = 1;
    ctx.beginPath();
    ctx.moveTo(40, 12);
    ctx.lineTo(40, h - 12);
    ctx.stroke();

    ctx.strokeStyle = '#6B7280';
    ctx.lineWidth = 2;
    ctx.beginPath();
    ctx.moveTo(20, 70);
    ctx.lineTo(30, 80);
    ctx.moveTo(30, 70);
    ctx.lineTo(20, 80);
    ctx.stroke();

    ctx.fillStyle = '#111827';
    ctx.font = 'bold 16px "Noto Sans KR", sans-serif';
    const routeLines = (params.routeHint || '순천 조례동 → 광양 마동').slice(0, 22);
    ctx.fillText(routeLines, 50, 44);
    ctx.fillStyle = '#4B5563';
    ctx.font = '600 12px "Noto Sans KR", sans-serif';
    ctx.fillText(`${getCategoryLabelKo(category)} 캡처 · ${params.timestamp}`, 50, 69);

    ctx.fillStyle = '#E6F7F5';
    ctx.fillRect(50, 88, 34, 28);
    ctx.fillStyle = '#0D9488';
    ctx.font = 'bold 17px "Noto Sans KR", sans-serif';
    ctx.fillText('퀵', 58, 108);

    const isExpress = params.quickTypeLabel.includes('급송');
    const isHalf = params.quickTypeLabel.includes('반나절');
    let nextX = 90;
    if (isExpress) {
      ctx.fillStyle = '#E11D48';
      ctx.fillRect(nextX, 88, 48, 28);
      ctx.fillStyle = '#FFFFFF';
      ctx.font = 'bold 15px "Noto Sans KR", sans-serif';
      ctx.fillText('급송', nextX + 9, 108);
      nextX += 54;
    } else if (isHalf) {
      ctx.fillStyle = '#DBEAFE';
      ctx.fillRect(nextX, 88, 58, 28);
      ctx.fillStyle = '#2563EB';
      ctx.font = 'bold 15px "Noto Sans KR", sans-serif';
      ctx.fillText('반나절', nextX + 7, 108);
      nextX += 64;
    }

    ctx.fillStyle = '#111827';
    ctx.font = 'bold 18px "Noto Sans KR", sans-serif';
    ctx.fillText(params.cargoLabel || '소형', nextX + 2, 108);

    if (params.hasAcceptButton) {
      ctx.fillStyle = '#149B8E';
      ctx.fillRect(242, 20, 100, 112);
      ctx.fillStyle = '#FFFFFF';
      ctx.font = 'bold 18px "Chakra Petch", sans-serif';
      const priceStr = params.priceWon ? `${params.priceWon.toLocaleString('ko-KR')} P` : '단가 확인';
      ctx.fillText(priceStr, 250, 62);
      ctx.font = 'bold 22px "Noto Sans KR", sans-serif';
      ctx.fillText('수락', 270, 98);
    }

    const tagColor =
      category === 'URGENT'
        ? 'rgba(225, 29, 72, 0.94)'
        : category === 'CONFIRM'
          ? 'rgba(14, 116, 144, 0.94)'
          : category === 'MICRO'
            ? 'rgba(5, 150, 105, 0.94)'
            : 'rgba(217, 119, 6, 0.94)';
    ctx.fillStyle = tagColor;
    ctx.fillRect(10, 12, 108, 16);
    ctx.fillStyle = '#FFFFFF';
    ctx.font = 'bold 9.5px monospace';
    ctx.fillText(`DL · ${category}`, 15, 23);

    if (params.gallerySaved) {
      ctx.fillStyle = 'rgba(15, 23, 42, 0.88)';
      ctx.fillRect(w - 118, h - 26, 108, 14);
      ctx.fillStyle = '#38BDF8';
      ctx.font = 'bold 8.5px monospace';
      ctx.fillText('GALLERY SAVED', w - 110, h - 16);
    }

    const imgData = ctx.getImageData(0, 0, w, h).data;
    const sampleStep = 4;
    let tealCount = 0;
    let lightCount = 0;
    let redAmberCount = 0;
    let blueCyanCount = 0;
    let total = 0;
    let gradSum = 0;
    let gradCount = 0;

    for (let y = 0; y < h; y += sampleStep) {
      for (let x = 0; x < w; x += sampleStep) {
        const idx = (y * w + x) * 4;
        const r = imgData[idx];
        const g = imgData[idx + 1];
        const b = imgData[idx + 2];
        const luma = (r * 299 + g * 587 + b * 114) / 1000;
        total++;

        if (g >= 110 && g <= 220 && b >= 100 && b <= 205 && g - r >= 24 && b - r >= 14) tealCount++;
        if (luma >= 205 && Math.abs(r - g) < 22 && Math.abs(g - b) < 22) lightCount++;
        if (r >= 185 && g <= 120 && b <= 110 && r - g >= 65) redAmberCount++;
        if (b >= 175 && r <= 125 && b - r >= 50) blueCyanCount++;

        if (x + sampleStep < w && y + sampleStep < h) {
          const idxR = (y * w + (x + sampleStep)) * 4;
          const idxD = ((y + sampleStep) * w + x) * 4;
          const lR = (imgData[idxR] * 299 + imgData[idxR + 1] * 587 + imgData[idxR + 2] * 114) / 1000;
          const lD = (imgData[idxD] * 299 + imgData[idxD + 1] * 587 + imgData[idxD + 2] * 114) / 1000;
          gradSum += Math.abs(lR - luma) + Math.abs(lD - luma);
          gradCount++;
        }
      }
    }

    const avgGrad = gradCount > 0 ? gradSum / gradCount : 0;
    const visual: VisualFeatureSummary = {
      tealAcceptColorRatio: Math.min(1, (tealCount / Math.max(1, total)) * 4.2),
      cardWhiteLuminanceRatio: Math.min(1, (lightCount / Math.max(1, total)) * 1.4),
      badgeRedAmberRatio: Math.min(1, (redAmberCount / Math.max(1, total)) * 8.0),
      badgeBlueCyanRatio: Math.min(1, (blueCyanCount / Math.max(1, total)) * 8.0),
      edgeSharpness: Math.min(1, avgGrad / 42),
      capturedBitmapAvailable: true,
    };

    const imageDataUrl = canvas.toDataURL('image/png');
    return { imageDataUrl, visual };
  }

  public buildFeatureVector(input: OrderFeatureInput): number[] {
    const price = Math.max(0, input.priceWon ?? 0);
    const hasValidPrice = price >= 100 ? 1 : 0;
    const normalizedPriceLog = price >= 100 ? Math.max(0, Math.min(1, (Math.log10(price) - 2) / 4)) : 0;
    const src = input.priceSourceLabel;
    const priceSourceStrength =
      src.includes('최종') || src.includes('예상') || src.includes('총')
        ? 1.0
        : src.includes('수락') || src.includes('P')
          ? 0.92
          : src.includes('배송비') || src.includes('운임') || src.includes('배정')
            ? 0.75
            : src.length > 0 && !src.includes('착불')
              ? 0.55
              : src.includes('착불')
                ? 0.3
                : 0.1;

    const quickTypeStrength = input.quickTypeLabel.includes('급송')
      ? 1.0
      : input.quickTypeLabel.includes('비즈') || input.quickTypeLabel.includes('제휴')
        ? 0.9
        : input.quickTypeLabel.includes('예약') || input.quickTypeLabel.includes('반나절')
          ? 0.85
          : input.quickTypeLabel.includes('퀵') || input.quickTypeLabel.includes('일반')
            ? 0.75
            : 0.15;

    const v = input.visual ?? {
      tealAcceptColorRatio: input.buttonVerified ? 0.65 : 0.15,
      cardWhiteLuminanceRatio: 0.55,
      badgeRedAmberRatio: 0.12,
      badgeBlueCyanRatio: 0.2,
      edgeSharpness: 0.78,
      capturedBitmapAvailable: false,
    };

    return [
      hasValidPrice,
      normalizedPriceLog,
      priceSourceStrength,
      input.hasLiteralQuickBadge ? 1.0 : 0.2,
      quickTypeStrength,
      input.cargoLabel.length > 0 ? 1.0 : 0.25,
      input.buttonVerified ? 1.0 : 0.2,
      input.isSingleOrderScreen ? 1.0 : 0.55,
      input.hasCrossContamination ? 0.0 : 1.0,
      Math.max(0, Math.min(4, input.consecutiveFrames)) / 4.0,
      v.tealAcceptColorRatio,
      v.cardWhiteLuminanceRatio,
      v.badgeRedAmberRatio,
      v.badgeBlueCyanRatio,
      v.edgeSharpness,
      input.isOcrSource && v.capturedBitmapAvailable ? 0.95 : 0.74,
    ];
  }

  private forward(x: number[]) {
    const h1Pre = new Array<number>(HIDDEN1_DIM);
    const h1 = new Array<number>(HIDDEN1_DIM);
    for (let i = 0; i < HIDDEN1_DIM; i++) {
      let sum = this.model.b1[i];
      for (let j = 0; j < FEATURE_DIM; j++) sum += this.model.w1[i][j] * x[j];
      h1Pre[i] = sum;
      h1[i] = sum > 0 ? sum : 0.05 * sum;
    }

    const h2Pre = new Array<number>(HIDDEN2_DIM);
    const h2 = new Array<number>(HIDDEN2_DIM);
    for (let i = 0; i < HIDDEN2_DIM; i++) {
      let sum = this.model.b2[i];
      for (let j = 0; j < HIDDEN1_DIM; j++) sum += this.model.w2[i][j] * h1[j];
      h2Pre[i] = sum;
      h2[i] = sum > 0 ? sum : 0.05 * sum;
    }

    let logit = this.model.b3;
    for (let i = 0; i < HIDDEN2_DIM; i++) logit += this.model.w3[i] * h2[i];
    const output = sigmoid(logit);
    return { h1Pre, h1, h2Pre, h2, logit, output };
  }

  private trainOneStep(x: number[], target: number): number {
    const c = this.forward(x);
    const eps = 1e-7;
    const p = Math.max(eps, Math.min(1 - eps, c.output));
    const loss = -(target * Math.log(p) + (1 - target) * Math.log(1 - p));

    const dLogit = c.output - target;
    const dH2 = new Array<number>(HIDDEN2_DIM).fill(0);
    for (let i = 0; i < HIDDEN2_DIM; i++) {
      dH2[i] = dLogit * this.model.w3[i];
      this.model.w3[i] -= LEARNING_RATE * (dLogit * c.h2[i] + L2_DECAY * this.model.w3[i]);
    }
    this.model.b3 -= LEARNING_RATE * dLogit;

    const dH1 = new Array<number>(HIDDEN1_DIM).fill(0);
    for (let i = 0; i < HIDDEN2_DIM; i++) {
      const d2 = dH2[i] * (c.h2Pre[i] > 0 ? 1 : 0.05);
      for (let j = 0; j < HIDDEN1_DIM; j++) {
        dH1[j] += d2 * this.model.w2[i][j];
        this.model.w2[i][j] -= LEARNING_RATE * (d2 * c.h1[j] + L2_DECAY * this.model.w2[i][j]);
      }
      this.model.b2[i] -= LEARNING_RATE * d2;
    }

    for (let i = 0; i < HIDDEN1_DIM; i++) {
      const d1 = dH1[i] * (c.h1Pre[i] > 0 ? 1 : 0.05);
      for (let j = 0; j < FEATURE_DIM; j++) {
        this.model.w1[i][j] -= LEARNING_RATE * (d1 * x[j] + L2_DECAY * this.model.w1[i][j]);
      }
      this.model.b1[i] -= LEARNING_RATE * d1;
    }
    return loss;
  }

  private computeSimilarity(x: number[]): number {
    const positives = this.model.samples.filter((s) => s.label >= 0.5);
    if (positives.length === 0) return 0.74;
    const centroid = new Array<number>(FEATURE_DIM).fill(0);
    for (const s of positives) {
      for (let i = 0; i < FEATURE_DIM; i++) centroid[i] += s.features[i];
    }
    for (let i = 0; i < FEATURE_DIM; i++) centroid[i] /= positives.length;

    let dot = 0;
    let nA = 0;
    let nB = 0;
    for (let i = 0; i < FEATURE_DIM; i++) {
      dot += x[i] * centroid[i];
      nA += x[i] * x[i];
      nB += centroid[i] * centroid[i];
    }
    if (nA <= 1e-9 || nB <= 1e-9) return 0.5;
    return Math.max(0, Math.min(1, dot / (Math.sqrt(nA) * Math.sqrt(nB))));
  }

  private computeAccuracyPct(): number {
    if (this.model.samples.length === 0) return 84;
    let correct = 0;
    for (const s of this.model.samples) {
      const pred = this.forward(s.features).output >= 0.5 ? 1 : 0;
      if (pred === s.label) correct++;
    }
    const empirical = correct / this.model.samples.length;
    const blend = Math.min(0.88, this.model.samples.length / 10);
    const val = 0.84 * (1 - blend) + empirical * blend;
    return Math.max(55, Math.min(99, Math.round(val * 100)));
  }

  public predictAndCalibrate(baseScore: number, input: OrderFeatureInput): PredictionOutput {
    const x = this.buildFeatureVector(input);
    const prob = this.forward(x).output;
    const similarity = this.computeSimilarity(x);
    const sampleCount = this.model.samples.length;
    const maturity = Math.min(1, 0.22 + sampleCount * 0.07);
    const combined = Math.max(0, Math.min(1, prob * 0.72 + similarity * 0.28));
    const delta = Math.max(-16, Math.min(16, Math.round((combined - 0.55) * 34 * maturity)));
    const calibratedScore = Math.max(0, Math.min(100, baseScore + delta));
    return {
      neuralProbability: prob,
      visualSimilarity: similarity,
      confidenceDeltaPoints: delta,
      calibratedScore,
      learnedSampleCount: sampleCount,
      modelAccuracyPct: this.computeAccuracyPct(),
    };
  }

  public captureAndLearnUrgentOrder(params: {
    fingerprint: string;
    category?: OrderClassCategory;
    input: OrderFeatureInput;
    routeHint: string;
    timestamp: string;
    saveToGallery?: boolean;
    outcomeReason?: string;
  }): { snapshot: DeepLearningSnapshot; sample: CapturedLearningSample; prediction: PredictionOutput } {
    const category: OrderClassCategory = params.category ?? 'URGENT';
    const gallerySaved = params.saveToGallery !== false;
    const stamp = new Date().toISOString().replace(/[-:T]/g, '').slice(0, 14);
    const priceTag = params.input.priceWon ? `${params.input.priceWon}` : '0';
    const galleryFileName = gallerySaved
      ? `Pictures/QuickCall_Orders/quickcall_${category}_${stamp}_${priceTag}.png`
      : '';

    const { imageDataUrl, visual } = this.captureOrderCardSnapshot({
      category,
      priceWon: params.input.priceWon,
      quickTypeLabel: params.input.quickTypeLabel,
      cargoLabel: params.input.cargoLabel,
      routeHint: params.routeHint,
      hasAcceptButton: params.input.buttonVerified,
      gallerySaved,
      timestamp: params.timestamp,
    });

    const enriched: OrderFeatureInput = { ...params.input, visual };
    const x = this.buildFeatureVector(enriched);
    const label = category === 'UNVERIFIED' ? 0 : 1;

    let lossSum = 0;
    let lossCount = 0;
    for (let k = 0; k < 3; k++) {
      lossSum += this.trainOneStep(x, label);
      lossCount++;
    }
    const replayCount = Math.min(10, this.model.samples.length);
    for (let k = 0; k < replayCount; k++) {
      const s = this.model.samples[this.model.samples.length - 1 - k];
      lossSum += this.trainOneStep(s.features, s.label);
      lossCount++;
    }

    this.model.trainedSteps += 1;
    if (lossCount > 0) {
      this.model.recentLoss = this.model.recentLoss * 0.6 + (lossSum / lossCount) * 0.4;
    }

    const afterProb = this.forward(x).output;
    const similarity = this.computeSimilarity(x);
    const maturity = Math.min(1, 0.22 + (this.model.samples.length + 1) * 0.07);
    const boostPoints = Math.max(
      -16,
      Math.min(16, Math.round(((afterProb * 0.72 + similarity * 0.28) - 0.55) * 34 * maturity))
    );
    this.model.lastBoostPoints = boostPoints;

    const sample: CapturedLearningSample = {
      id: `dl_${Date.now()}_${Math.random().toString(36).slice(2, 6)}`,
      timestamp: params.timestamp,
      timestampMs: Date.now(),
      fingerprint: params.fingerprint,
      category,
      quickTypeLabel: enriched.quickTypeLabel,
      cargoLabel: enriched.cargoLabel,
      priceWon: enriched.priceWon,
      priceSourceLabel: enriched.priceSourceLabel || '수락버튼 단가',
      routeHint: params.routeHint,
      imageDataUrl,
      gallerySaved,
      galleryFileName,
      features: x,
      label,
      visualTealRatio: visual.tealAcceptColorRatio,
      visualSharpness: visual.edgeSharpness,
      predictedProb: afterProb,
      similarity,
      boostPoints,
      outcomeReason: params.outcomeReason || (category === 'URGENT' ? '긴급 조건 충족' : CATEGORY_LABELS_KO[category].desc),
    };

    const existIdx = this.model.samples.findIndex((s) => s.fingerprint === params.fingerprint);
    if (existIdx >= 0) {
      this.model.samples[existIdx] = sample;
    } else {
      this.model.samples = [...this.model.samples, sample].slice(-MAX_WEB_SAMPLES);
      this.model.totalLifetimeCaptured += 1;
      if (gallerySaved) {
        this.model.gallerySavedCount += 1;
        this.model.lastGalleryFileName = galleryFileName;
      }
      this.model.categoryCounts[category] = (this.model.categoryCounts[category] ?? 0) + 1;
    }
    this.saveToStorage();

    const prediction = this.predictAndCalibrate(84, enriched);
    return { snapshot: this.getSnapshot(), sample, prediction };
  }

  public applyFeedback(sampleId: string, isTruePositive: boolean): DeepLearningSnapshot {
    const idx = this.model.samples.findIndex((s) => s.id === sampleId);
    if (idx >= 0) {
      const target = isTruePositive ? 1 : 0;
      const item = this.model.samples[idx];
      let lossSum = 0;
      for (let k = 0; k < 6; k++) lossSum += this.trainOneStep(item.features, target);
      this.model.trainedSteps += 1;
      this.model.recentLoss = this.model.recentLoss * 0.6 + (lossSum / 6) * 0.4;
      const newProb = this.forward(item.features).output;
      this.model.samples[idx] = { ...item, label: target, predictedProb: newProb };
      this.saveToStorage();
    }
    return this.getSnapshot();
  }

  public reset(): DeepLearningSnapshot {
    this.model = createInitialModel();
    this.saveToStorage();
    return this.getSnapshot();
  }

  public getSnapshot(): DeepLearningSnapshot {
    return {
      capturedCount: this.model.samples.length,
      totalLifetimeCaptured: this.model.totalLifetimeCaptured,
      gallerySavedCount: this.model.gallerySavedCount,
      positiveCount: this.model.samples.filter((s) => s.label >= 0.5).length,
      negativeCount: this.model.samples.filter((s) => s.label < 0.5).length,
      trainedSteps: this.model.trainedSteps,
      estimatedAccuracyPct: this.computeAccuracyPct(),
      recentLoss: this.model.recentLoss,
      lastBoostPoints: this.model.lastBoostPoints,
      lastGalleryFileName: this.model.lastGalleryFileName,
      categoryCounts: { ...this.model.categoryCounts },
      samples: [...this.model.samples].reverse(),
    };
  }

  public buildAnalyticsReportJson(samples: AnalyticsSampleRecord[], appVersion: string): string {
    const snap = this.getSnapshot();
    const summary = computeClassificationSummary(samples, snap);
    const avgTeal =
      snap.samples.length > 0
        ? Math.round((snap.samples.reduce((a, s) => a + s.visualTealRatio, 0) / snap.samples.length) * 100)
        : 0;
    const avgSharp =
      snap.samples.length > 0
        ? Math.round((snap.samples.reduce((a, s) => a + s.visualSharpness, 0) / snap.samples.length) * 100)
        : 0;

    const report = {
      schemaVersion: '2.7.0',
      appVersion,
      generatedAt: new Date().toISOString(),
      environment: 'WEB_SIMULATOR_ON_DEVICE',
      privacy: '외부 서버 전송 0% · 기기 로컬 브라우저 저장소 전용',
      model: {
        architecture: 'MLP 16 -> 12 -> 8 -> 1 (LeakyReLU + BCE + L2 + Experience Replay)',
        estimatedAccuracyPct: snap.estimatedAccuracyPct,
        recentLoss: Number(snap.recentLoss.toFixed(4)),
        trainedSteps: snap.trainedSteps,
        lastBoostPoints: snap.lastBoostPoints,
        totalLifetimeCaptured: snap.totalLifetimeCaptured,
        storedCaptureCount: snap.capturedCount,
        gallerySavedCount: snap.gallerySavedCount,
        lastGalleryFileName: snap.lastGalleryFileName,
        positiveCount: snap.positiveCount,
        negativeCount: snap.negativeCount,
        avgTealAcceptButtonPct: avgTeal,
        avgImageSharpnessPct: avgSharp,
      },
      classificationSummary: summary,
      thresholdProposal: {
        sampleCount: samples.length,
        minRequired: 50,
        ready: samples.length >= 50,
        note: '50건 이상 누적 시 임계치 조정 제안만 산출하며 자동 적용하지 않습니다.',
      },
      capturedLearningSamples: snap.samples.map((s) => ({
        id: s.id,
        timestamp: s.timestamp,
        category: s.category,
        categoryKo: getCategoryLabelKo(s.category),
        quickTypeLabel: s.quickTypeLabel,
        cargoLabel: s.cargoLabel,
        priceWon: s.priceWon,
        priceSourceLabel: s.priceSourceLabel,
        routeHint: s.routeHint,
        gallerySaved: s.gallerySaved,
        galleryFileName: s.galleryFileName,
        labelKo: s.label >= 0.5 ? '정확함(양성)' : '오탐(음성)',
        predictedProbPct: Math.round(s.predictedProb * 100),
        similarityPct: Math.round(s.similarity * 100),
        boostPoints: s.boostPoints,
        visualTealPct: Math.round(s.visualTealRatio * 100),
        visualSharpnessPct: Math.round(s.visualSharpness * 100),
        outcomeReason: s.outcomeReason || '',
      })),
      evaluatedAndFilteredLogs: samples.map((r) => ({
        id: r.id,
        time: r.time,
        category: r.category,
        categoryKo: getCategoryLabelKo(r.category),
        isFiltered: isFilteredRecord(r),
        priceWon: r.priceWon,
        confidenceScore: r.score,
        confidenceGrade: r.grade,
        outputMode: r.mode,
        outputModeKo: getOutputModeLabelKo(r.mode),
        reasonCode: r.reason,
        reasonKo: r.reasonKo || getReasonLabelKo(r.reason, r.detail),
        summary: r.summary || '',
        source: r.source || 'SIMULATOR',
      })),
    };
    return JSON.stringify(report, null, 2);
  }

  public buildAnalyticsReportCsv(samples: AnalyticsSampleRecord[]): string {
    const esc = (v: string | number | null | undefined) => {
      const s = v === null || v === undefined ? '' : String(v);
      return `"${s.replace(/"/g, '""')}"`;
    };
    const rows: string[] = [
      ['기록구분', '시각', '분류', '걸러짐여부', '단가(원)', '신뢰도(%)', '등급', '출력모드', '사유코드', '직관적사유(한글)', '상세/요약', '출처'].map(esc).join(','),
    ];
    for (const r of samples) {
      rows.push(
        [
          '판정로그',
          r.time,
          getCategoryLabelKo(r.category),
          isFilteredRecord(r) ? '걸러짐' : '통과',
          r.priceWon ?? '',
          r.score,
          r.grade,
          getOutputModeLabelKo(r.mode),
          r.reason,
          r.reasonKo || getReasonLabelKo(r.reason, r.detail),
          r.summary || r.detail || '',
          r.source || 'SIMULATOR',
        ]
          .map(esc)
          .join(',')
      );
    }
    const snap = this.getSnapshot();
    for (const s of snap.samples) {
      rows.push(
        [
          'DL캡처',
          s.timestamp,
          getCategoryLabelKo(s.category),
          s.label >= 0.5 ? '양성학습' : '오탐보정',
          s.priceWon ?? '',
          Math.round(s.predictedProb * 100),
          s.label >= 0.5 ? '정확함' : '오탐',
          s.gallerySaved ? '갤러리저장' : '내부저장',
          `BOOST_${s.boostPoints >= 0 ? '+' : ''}${s.boostPoints}p`,
          s.outcomeReason || '',
          `${s.quickTypeLabel} ${s.cargoLabel} · ${s.galleryFileName}`,
          'ON_DEVICE_DL',
        ]
          .map(esc)
          .join(',')
      );
    }
    return `\uFEFF${rows.join('\n')}`;
  }
}

export function triggerTextDownload(content: string, filename: string, mimeType: string): void {
  const blob = new Blob([content], { type: mimeType });
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url;
  a.download = filename;
  document.body.appendChild(a);
  a.click();
  document.body.removeChild(a);
  URL.revokeObjectURL(url);
}

export const webDeepLearningEngine = new WebOrderDeepLearningEngine();
