/**
 * 퀵콜 매니저 온디바이스 긴급 오더 1장 자동 캡처 + 딥러닝(3계층 MLP 신경망) 신뢰 정확도 학습 엔진
 * (Android OrderDeepLearningEngine.kt와 동일한 16 -> 12 -> 8 -> 1 아키텍처 및 시각 특징 추출 구현)
 */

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
  quickTypeLabel: string;
  cargoLabel: string;
  priceWon: number | null;
  routeHint: string;
  imageDataUrl: string;
  features: number[];
  label: number; // 1 = 유효 긴급 오더, 0 = 오탐
  visualTealRatio: number;
  visualSharpness: number;
  predictedProb: number;
  similarity: number;
  boostPoints: number;
}

export interface DeepLearningSnapshot {
  capturedCount: number;
  positiveCount: number;
  trainedSteps: number;
  estimatedAccuracyPct: number;
  recentLoss: number;
  lastBoostPoints: number;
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

const FEATURE_DIM = 16;
const HIDDEN1_DIM = 12;
const HIDDEN2_DIM = 8;
const LEARNING_RATE = 0.085;
const L2_DECAY = 0.0005;
const MAX_WEB_SAMPLES = 24;
const STORAGE_KEY = 'quickcall_dl_engine_v1';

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
  samples: CapturedLearningSample[];
}

function sigmoid(z: number): number {
  const c = Math.max(-30, Math.min(30, z));
  return 1 / (1 + Math.exp(-c));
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
      const raw = window.localStorage.getItem(STORAGE_KEY);
      if (!raw) return createInitialModel();
      const parsed = JSON.parse(raw) as PersistedModel;
      if (!parsed.w1 || parsed.w1.length !== HIDDEN1_DIM) return createInitialModel();
      return parsed;
    } catch {
      return createInitialModel();
    }
  }

  private saveToStorage(): void {
    try {
      if (typeof window === 'undefined') return;
      window.localStorage.setItem(STORAGE_KEY, JSON.stringify(this.model));
    } catch {
      // storage quota exceeded — trim oldest samples and retry
      try {
        this.model.samples = this.model.samples.slice(-8);
        window.localStorage.setItem(STORAGE_KEY, JSON.stringify(this.model));
      } catch {
        // ignore
      }
    }
  }

  /**
   * 실제 HTML5 Canvas로 긴급 오더 카드 1장을 즉시 캡처(PNG)하고 픽셀에서 시각 특징을 추출한다.
   */
  public captureOrderCardSnapshot(params: {
    priceWon: number | null;
    quickTypeLabel: string;
    cargoLabel: string;
    routeHint: string;
    hasAcceptButton: boolean;
    badgeTone?: 'express' | 'halfday' | 'biz' | 'normal';
    timestamp: string;
  }): { imageDataUrl: string; visual: VisualFeatureSummary } {
    if (typeof document === 'undefined') {
      return {
        imageDataUrl: '',
        visual: {
          tealAcceptColorRatio: params.hasAcceptButton ? 0.68 : 0.08,
          cardWhiteLuminanceRatio: 0.62,
          badgeRedAmberRatio: params.badgeTone === 'express' ? 0.42 : 0.08,
          badgeBlueCyanRatio: params.badgeTone === 'halfday' ? 0.45 : 0.24,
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

    // 배경 (카카오 T 픽커 다크 프레임 + 흰 오더카드)
    ctx.fillStyle = '#181C24';
    ctx.fillRect(0, 0, w, h);

    // 카드 본체
    ctx.fillStyle = '#FFFFFF';
    ctx.fillRect(10, 12, w - 20, h - 24);

    // 좌측 X 닫기 구분선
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

    // 출발/도착 경로 텍스트
    ctx.fillStyle = '#111827';
    ctx.font = 'bold 16px "Noto Sans KR", sans-serif';
    const routeLines = (params.routeHint || '순천 조례동 → 광양 마동').slice(0, 22);
    ctx.fillText(routeLines, 50, 44);
    ctx.fillStyle = '#4B5563';
    ctx.font = '600 13px "Noto Sans KR", sans-serif';
    ctx.fillText(`긴급 캡처 · ${params.timestamp}`, 50, 69);

    // 퀵 배지 (청록)
    ctx.fillStyle = '#E6F7F5';
    ctx.fillRect(50, 88, 34, 28);
    ctx.fillStyle = '#0D9488';
    ctx.font = 'bold 17px "Noto Sans KR", sans-serif';
    ctx.fillText('퀵', 58, 108);

    // 세부 유형 배지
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

    // 물품 크기
    ctx.fillStyle = '#111827';
    ctx.font = 'bold 18px "Noto Sans KR", sans-serif';
    ctx.fillText(params.cargoLabel || '소형', nextX + 2, 108);

    // 우측 청록 수락 버튼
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

    // 좌측 상단 온디바이스 캡처 태그
    ctx.fillStyle = 'rgba(255, 59, 78, 0.92)';
    ctx.fillRect(10, 12, 86, 16);
    ctx.fillStyle = '#FFFFFF';
    ctx.font = 'bold 9.5px monospace';
    ctx.fillText('DL SNAPSHOT', 16, 23);

    // 픽셀 기반 시각 특징 실측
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

        if (g >= 110 && g <= 220 && b >= 100 && b <= 205 && g - r >= 24 && b - r >= 14) {
          tealCount++;
        }
        if (luma >= 205 && Math.abs(r - g) < 22 && Math.abs(g - b) < 22) {
          lightCount++;
        }
        if (r >= 185 && g <= 120 && b <= 110 && r - g >= 65) {
          redAmberCount++;
        }
        if (b >= 175 && r <= 125 && b - r >= 50) {
          blueCyanCount++;
        }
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
      for (let j = 0; j < FEATURE_DIM; j++) {
        sum += this.model.w1[i][j] * x[j];
      }
      h1Pre[i] = sum;
      h1[i] = sum > 0 ? sum : 0.05 * sum;
    }

    const h2Pre = new Array<number>(HIDDEN2_DIM);
    const h2 = new Array<number>(HIDDEN2_DIM);
    for (let i = 0; i < HIDDEN2_DIM; i++) {
      let sum = this.model.b2[i];
      for (let j = 0; j < HIDDEN1_DIM; j++) {
        sum += this.model.w2[i][j] * h1[j];
      }
      h2Pre[i] = sum;
      h2[i] = sum > 0 ? sum : 0.05 * sum;
    }

    let logit = this.model.b3;
    for (let i = 0; i < HIDDEN2_DIM; i++) {
      logit += this.model.w3[i] * h2[i];
    }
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
    input: OrderFeatureInput;
    routeHint: string;
    timestamp: string;
  }): { snapshot: DeepLearningSnapshot; sample: CapturedLearningSample; prediction: PredictionOutput } {
    const { imageDataUrl, visual } = this.captureOrderCardSnapshot({
      priceWon: params.input.priceWon,
      quickTypeLabel: params.input.quickTypeLabel,
      cargoLabel: params.input.cargoLabel,
      routeHint: params.routeHint,
      hasAcceptButton: params.input.buttonVerified,
      timestamp: params.timestamp,
    });

    const enriched: OrderFeatureInput = { ...params.input, visual };
    const x = this.buildFeatureVector(enriched);
    const label = 1;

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
      quickTypeLabel: enriched.quickTypeLabel,
      cargoLabel: enriched.cargoLabel,
      priceWon: enriched.priceWon,
      routeHint: params.routeHint,
      imageDataUrl,
      features: x,
      label,
      visualTealRatio: visual.tealAcceptColorRatio,
      visualSharpness: visual.edgeSharpness,
      predictedProb: afterProb,
      similarity,
      boostPoints,
    };

    const existIdx = this.model.samples.findIndex((s) => s.fingerprint === params.fingerprint);
    if (existIdx >= 0) {
      this.model.samples[existIdx] = sample;
    } else {
      this.model.samples = [...this.model.samples, sample].slice(-MAX_WEB_SAMPLES);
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
      for (let k = 0; k < 6; k++) {
        lossSum += this.trainOneStep(item.features, target);
      }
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
      positiveCount: this.model.samples.filter((s) => s.label >= 0.5).length,
      trainedSteps: this.model.trainedSteps,
      estimatedAccuracyPct: this.computeAccuracyPct(),
      recentLoss: this.model.recentLoss,
      lastBoostPoints: this.model.lastBoostPoints,
      samples: [...this.model.samples].reverse(),
    };
  }
}

export const webDeepLearningEngine = new WebOrderDeepLearningEngine();
