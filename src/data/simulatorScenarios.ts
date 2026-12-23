export type QuickTypeId = '일반' | '예약' | '급송' | '반나절' | '제휴' | '비즈';
export type CargoKeywordId = '초소형' | '소형' | '중형';

export const QUICK_TYPE_OPTIONS: Array<{ id: QuickTypeId; label: string }> = [
  { id: '일반', label: '일반 퀵' },
  { id: '예약', label: '예약' },
  { id: '급송', label: '급송' },
  { id: '반나절', label: '반나절' },
  { id: '제휴', label: '제휴' },
  { id: '비즈', label: '비즈' },
];

export const CARGO_KEYWORD_OPTIONS: CargoKeywordId[] = ['초소형', '소형', '중형'];
export const TARGET_KEYWORDS = ['일반', '예약', '급송', '반나절', '제휴', '비즈', '초소형', '소형', '중형'] as const;

export type FoldMode = 'cover' | 'unfolded';
export type Orientation = 'portrait' | 'landscape';

export interface NormalizedBox {
  label: string;
  kind: 'keyword' | 'quicktype' | 'price' | 'accept' | 'excluded' | 'popup';
  xPct: number;
  yPct: number;
  wPct: number;
  hPct: number;
}

export interface SimulatorScenario {
  id: string;
  title: string;
  subtitle: string;
  sourceType: 'interactive-mockup' | 'attached-screenshot';
  isFloatingCardInteractive?: boolean;
  isScreenOffPopup?: boolean;
  imageSrc?: string;
  recommendedFold?: FoldMode;
  ocrLines: string[];
  boxes: NormalizedBox[];
  hasAcceptButton: boolean;
  hasDetailsButton: boolean;
  hasSkipButton?: boolean;
  hasBlockingPopup: boolean;
  popupReason?: string;
  orderRows?: string[][];
  mockOrder?: {
    orderCode: string;
    badges: string[];
    title: string;
    priceLabel?: string;
    priceText: string;
    pickup: string;
    dropoff: string;
    cargoInfo: string;
    buttons: Array<{ label: string; variant: 'details' | 'accept' | 'secondary' }>;
  };
}

export interface QuickTypeResult {
  hasQuickBadge: boolean;
  isGeneralQuick: boolean;
  types: QuickTypeId[];
  displayLabel: string;
  isNonQuickService: boolean;
  nonQuickServiceLabel?: string;
}

const NON_QUICK_SERVICE_BADGES = ['도보', '대리', '화물', '택배', '용달', '배달', '한차'];

const SUB_QUICK_TYPES: QuickTypeId[] = ['급송', '반나절', '예약', '제휴', '비즈'];
const NON_BADGE_PROSE_MARKERS = [
  '퀵비',
  '퀵서비스',
  '퀵 서비스',
  '서비스사',
  '회원',
  '오더입니다',
  '오더는',
  '유의사항',
  '안내',
  '카드를당겨서',
  '도보배송',
  '하차배송',
  '한차배송',
  '퀵서포트모드',
  '서포트모드',
  '오더카드대기',
  '리스트설정',
  '가까운순',
  '추천순',
  '거리순',
  '최신순',
  '카드설정',
  '수요지도',
  '최대합짐개수',
  '한차배송신청내역',
];

export function matchCargoSizesFromText(text: string): CargoKeywordId[] {
  const sanitized = text.replace(/단거리/g, ' ');
  const matched: CargoKeywordId[] = [];
  if (sanitized.includes('초소형')) matched.push('초소형');
  if (/(?<!초)소형/.test(sanitized)) matched.push('소형');
  if (sanitized.includes('중형')) matched.push('중형');
  return matched;
}

function isPureBadgeCompoundToken(cleanKorean: string): boolean {
  if (!cleanKorean || cleanKorean.length > 12 || cleanKorean.includes('단거리')) return false;
  let remaining = cleanKorean.startsWith('퀵') ? cleanKorean.slice(1) : cleanKorean;
  const badgePieces: string[] = [
    ...SUB_QUICK_TYPES,
    '일반',
    '초소형',
    '소형',
    '중형',
    '승용차',
    '승',
    '오토바이',
    '다마스',
    '라보',
    '배송',
  ];
  let progressed = true;
  while (remaining.length > 0 && progressed) {
    progressed = false;
    for (const piece of badgePieces) {
      if (remaining.startsWith(piece)) {
        remaining = remaining.slice(piece.length);
        progressed = true;
        break;
      }
    }
  }
  return remaining.length === 0;
}

export function classifyQuickTypeFromOcrLines(lines: string[]): QuickTypeResult {
  const foundLabels: string[] = [];
  const allTypes: QuickTypeId[] = [];
  let hasGeneral = false;
  let nonQuickLabel: string | undefined;

  for (const raw of lines) {
    const line = raw.trim().replace(/단거리/g, ' ');
    const compact = line.replace(/[\s▾▼⌄^>✓]+/g, '');
    if (!line || compact.length > 65) continue;
    if (compact === '퀵배송' || compact === '신규' || compact === '내오더') continue;
    if (NON_BADGE_PROSE_MARKERS.some((m) => compact.includes(m.replace(/\s+/g, '')))) continue;

    const parts = line.split(/\s+/).filter(Boolean);
    const hasQuickAnchor = parts.some((p) => {
      const clean = p.replace(/[^가-힣]/g, '');
      if (!clean || clean.includes('단거리')) return false;
      return (
        clean === '퀵' ||
        (clean.startsWith('퀵') &&
          clean.length <= 8 &&
          (SUB_QUICK_TYPES.some((t) => clean.includes(t)) ||
            clean.includes('일반') ||
            clean.includes('초소형') ||
            clean.includes('소형') ||
            clean.includes('중형') ||
            clean === '배송'))
      );
    });
    const found: QuickTypeId[] = [];
    for (const part of parts) {
      const cleanKorean = part.replace(/[^가-힣]/g, '');
      if (!isPureBadgeCompoundToken(cleanKorean)) continue;
      for (const sub of SUB_QUICK_TYPES) {
        if (cleanKorean.includes(sub) && !found.includes(sub)) {
          found.push(sub);
        }
      }
    }
    const hasCargoBadge = parts.some((p) => {
      const c = p.replace(/[^가-힣]/g, '');
      return isPureBadgeCompoundToken(c) && (c.includes('초소형') || c.includes('소형') || c.includes('중형'));
    });

    if (!hasQuickAnchor && !(found.length > 0 && hasCargoBadge)) {
      if (!nonQuickLabel) {
        for (const p of parts) {
          const cleanKorean = p.replace(/[^가-힣]/g, '');
          if (NON_QUICK_SERVICE_BADGES.includes(cleanKorean)) {
            nonQuickLabel = cleanKorean;
            break;
          }
        }
      }
      continue;
    }

    if (found.length === 0) {
      hasGeneral = true;
      if (!allTypes.includes('일반')) allTypes.push('일반');
      if (!foundLabels.includes('일반 퀵')) foundLabels.push('일반 퀵');
    } else {
      for (const sub of found) {
        if (!allTypes.includes(sub)) allTypes.push(sub);
      }
      const label = `퀵 · ${found.join(' · ')}`;
      if (!foundLabels.includes(label)) foundLabels.push(label);
    }
  }

  if (foundLabels.length === 0) {
    if (nonQuickLabel) {
      return {
        hasQuickBadge: false,
        isGeneralQuick: false,
        types: [],
        displayLabel: `${nonQuickLabel} (퀵 아님)`,
        isNonQuickService: true,
        nonQuickServiceLabel: nonQuickLabel,
      };
    }
    return {
      hasQuickBadge: false,
      isGeneralQuick: false,
      types: [],
      displayLabel: '퀵 유형 미확인',
      isNonQuickService: false,
    };
  }

  return {
    hasQuickBadge: true,
    isGeneralQuick: hasGeneral,
    types: allTypes,
    displayLabel: foundLabels.join(' / '),
    isNonQuickService: false,
  };
}

const NON_PRICE_UNIT_REGEX = /\d[\d.,]*\s*(?:km|m|cm|mm|kg|g|분|시간|초|건|호|번길|길|박스|층|%)/gi;
const TIME_OR_DATE_REGEX = /\b\d{1,2}\s*[:/]\s*\d{1,2}\b/g;
const HYPHEN_NUMBER_REGEX = /\b\d+\s*-\s*\d+\b/g;
const COMMA_PRICE_REGEX = /(?<!\d)([1-9]\d{0,2}(?:,\d{3})+)\s*(?:원|P|p)?(?!\d)/g;
const SUFFIX_PRICE_REGEX = /(?<!\d)([1-9]\d{2,6})\s*(?:원|P|p)(?!\w)/g;

const STRICT_EXCLUDED_MARKERS = ['유의사항', '영수증', '계좌', '보내드리', '쳐서', '물품가', '상품가'];
const COD_MARKERS = ['착불', '받아야할현금', '현금'];
const FINAL_PROFIT_MARKERS = ['최종수익', '예상수익', '총수익'];
const FARE_MARKERS = ['배송비', '배정단가', '추천가', '기본요금'];

export interface PriceEvalResult {
  prices: number[];
  primaryPrice: number | null;
  primarySourceLabel: string;
  meetsCondition: boolean;
}

function extractLinePrices(rawLine: string): number[] {
  const cleaned = rawLine
    .replace(NON_PRICE_UNIT_REGEX, ' ')
    .replace(TIME_OR_DATE_REGEX, ' ')
    .replace(HYPHEN_NUMBER_REGEX, ' ');
  const found = new Set<number>();
  for (const match of cleaned.matchAll(COMMA_PRICE_REGEX)) {
    const value = Number.parseInt(match[1].replace(/,/g, ''), 10);
    if (value >= 100 && value <= 2_000_000) found.add(value);
  }
  for (const match of cleaned.matchAll(SUFFIX_PRICE_REGEX)) {
    const value = Number.parseInt(match[1], 10);
    if (value >= 100 && value <= 2_000_000) found.add(value);
  }
  return Array.from(found);
}

export function evaluatePricesFromOcrLines(
  lines: string[],
  minPriceWon: number,
  filterEnabled: boolean
): PriceEvalResult {
  const candidates: Array<{ amount: number; priority: number; label: string }> = [];
  let inMemo = false;

  for (const raw of lines) {
    const line = raw.trim();
    const compact = line.replace(/\s+/g, '');
    if (!line) continue;

    if (compact.includes('유의사항')) inMemo = true;
    if (
      FINAL_PROFIT_MARKERS.some((m) => compact.includes(m)) ||
      FARE_MARKERS.some((m) => compact.includes(m)) ||
      COD_MARKERS.some((m) => compact.includes(m))
    ) {
      inMemo = false;
    }

    if (inMemo || STRICT_EXCLUDED_MARKERS.some((m) => compact.includes(m))) {
      continue;
    }

    const isFinal = FINAL_PROFIT_MARKERS.some((m) => compact.includes(m));
    const isFare = FARE_MARKERS.some((m) => compact.includes(m));
    const isCod = COD_MARKERS.some((m) => compact.includes(m));
    const priority = isFinal ? 4 : isFare ? 2 : isCod ? 0 : 1;
    const label = isFinal ? '최종 수익' : isFare ? '배송비' : isCod ? '착불 단가' : '인식 단가';

    for (const amount of extractLinePrices(line)) {
      candidates.push({ amount, priority, label });
    }
  }

  const nonCod = candidates.filter((c) => c.priority > 0);
  const active = nonCod.length > 0 ? nonCod : candidates;

  const prices = Array.from(new Set(active.map((c) => c.amount)));
  active.sort((a, b) => b.priority - a.priority || b.amount - a.amount);
  const best = active[0] ?? null;

  const meetsCondition = !filterEnabled
    ? true
    : best && best.priority >= 4
      ? best.amount >= minPriceWon
      : prices.some((p) => p >= minPriceWon);

  return {
    prices,
    primaryPrice: best?.amount ?? null,
    primarySourceLabel: best?.label ?? '단가',
    meetsCondition,
  };
}

export function formatWon(amount: number): string {
  return `${amount.toLocaleString('ko-KR')}원`;
}

export const SIMULATOR_SCENARIOS: SimulatorScenario[] = [
  {
    id: 'floating_card_vertical_auto_accept',
    title: '01. 플로팅 오더카드 · 자동 수락 터치 (상·하 이동)',
    subtitle: '화면 공유 없이도 작동 · "수락" 사라질 때까지 사람처럼 터치 · 완료 후 옵션 계속 유지',
    sourceType: 'interactive-mockup',
    isFloatingCardInteractive: true,
    recommendedFold: 'cover',
    ocrLines: [
      '강남 신사 2.5km',
      '화성 동탄 36km',
      '퀵 소형',
      '36,800 P',
      '수락',
    ],
    boxes: [
      { label: '일반 퀵 · 소형', kind: 'quicktype', xPct: 24, yPct: 50, wPct: 24, hPct: 5 },
      { label: '36,800P / 수락 (자동 터치)', kind: 'accept', xPct: 67, yPct: 40, wPct: 27, hPct: 16 },
    ],
    hasAcceptButton: true,
    hasDetailsButton: false,
    hasBlockingPopup: false,
    mockOrder: {
      orderCode: '플로팅 오더카드',
      badges: ['퀵', '소형'],
      title: '강남 신사 2.5km → 화성 동탄 36km',
      priceLabel: '수락 단가',
      priceText: '36,800 P',
      pickup: '강남 신사 2.5km',
      dropoff: '화성 동탄 36km',
      cargoInfo: '좌우 이동 불가 · 위아래 위치 이동 가능 카드',
      buttons: [{ label: '수락', variant: 'accept' }],
    },
  },
  {
    id: 'real_oneui_floating_details_4400',
    title: '02. 홈 화면 플로팅 카드 · 상세보기 차단 (실제 화면)',
    subtitle: "4,400P / '상세보기' 청록색 박스 — 상세보기·금액 미달 이중 차단",
    sourceType: 'attached-screenshot',
    imageSrc: '/assets/aistudio/Screenshot_20261213_170819_One_UI_Home_7b6fe9d0.jpg',
    recommendedFold: 'cover',
    ocrLines: [
      '순천 왕조1 1....',
      '순천 ... 1.8km',
      '퀵 단거리 준비 ...',
      '4,400 P',
      '상세보기',
      '카드를 당겨서 위치를 이동할 수 있어요',
    ],
    boxes: [
      { label: '일반 퀵 ([퀵] 단거리)', kind: 'quicktype', xPct: 14, yPct: 18.8, wPct: 35, hPct: 3.4 },
      { label: '상세보기 4,400P (터치 절대 차단)', kind: 'excluded', xPct: 68, yPct: 9.0, wPct: 29, hPct: 13.8 },
    ],
    hasAcceptButton: false,
    hasDetailsButton: true,
    hasBlockingPopup: false,
  },
  {
    id: 'mockup_quick_card_list_variants',
    title: '03. 유형별 오더카드 목록 (수락 6종)',
    subtitle: '소형 · 중형+급송 · 예약(단독) · 중형+반나절 · 소형+제휴 · 중형+일반',
    sourceType: 'attached-screenshot',
    imageSrc: '/assets/aistudio/______________UI_mockup_c53a9efe.png',
    recommendedFold: 'cover',
    ocrLines: [
      '광주 순천시 1.2km 퀵 소형 9,800 P 수락',
      '여수 학동 3.1km 퀵 중형 급송 15,600 P 수락',
      '순천 왕조1 1.8km 예약 소형 11,900 P 수락',
      '목포 옥암동 6.7km 퀵 중형 반나절 18,400 P 수락',
      '광양 중마동 2.9km 퀵 소형 제휴 12,300 P 수락',
      '전남 광주 5.2km 퀵 중형 일반 14,700 P 수락',
    ],
    orderRows: [
      ['광주 순천시 1.2km', '퀵 소형', '9,800 P 수락'],
      ['여수 학동 3.1km', '퀵 중형 급송', '15,600 P 수락'],
      ['순천 왕조1 1.8km', '예약 소형', '11,900 P 수락'],
      ['목포 옥암동 6.7km', '퀵 중형 반나절', '18,400 P 수락'],
      ['광양 중마동 2.9km', '퀵 소형 제휴', '12,300 P 수락'],
      ['전남 광주 5.2km', '퀵 중형 일반', '14,700 P 수락'],
    ],
    boxes: [
      { label: '일반 퀵 · 소형', kind: 'quicktype', xPct: 13, yPct: 9.5, wPct: 21, hPct: 4.5 },
      { label: '9,800P 수락', kind: 'accept', xPct: 71, yPct: 2.0, wPct: 27, hPct: 12.2 },
      { label: '15,600P 수락', kind: 'accept', xPct: 71, yPct: 17.8, wPct: 27, hPct: 12.2 },
      { label: '예약 · 소형 11,900P 수락', kind: 'accept', xPct: 71, yPct: 33.6, wPct: 27, hPct: 12.2 },
      { label: '14,700P 수락 ([일반])', kind: 'accept', xPct: 71, yPct: 81.2, wPct: 27, hPct: 12.2 },
    ],
    hasAcceptButton: true,
    hasDetailsButton: false,
    hasBlockingPopup: false,
  },
  {
    id: 'real_general_quick_18164',
    title: '04. 일반 퀵 · 소형 · 최종 수익 18,164원 (실제 화면)',
    subtitle: '단독 [퀵] 배지 + 유의사항 15,000원·착불 14,400원 제외 + 수락하기',
    sourceType: 'attached-screenshot',
    imageSrc: '/assets/aistudio/Screenshot_20250807_051344_Kakao_T_Picker_7b533bbe.jpg',
    recommendedFold: 'cover',
    ocrLines: [
      '퀵',
      '전남 순천시 조곡동 픽업 1.6km',
      '물품 정보 소형 세 변의 합 100cm 5kg 이하',
      '유의사항 제품값 영수증이랑 계좌 보내주시면 퀵비 15000원으로 쳐서 이따 오후 18시 30분에 일괄로 같이 보내드리겠습니다',
      '간략히 보기',
      '배송지에서 받아야 할 현금 착불 14,400원',
      '최종 수익 18,164원',
      '배송비 11,664원',
      '프로모션 6,500원',
      '넘기기',
      '수락하기',
    ],
    boxes: [
      { label: '일반 퀵 ([퀵] 단독)', kind: 'quicktype', xPct: 3, yPct: 21, wPct: 12, hPct: 3.3 },
      { label: '소형', kind: 'keyword', xPct: 23, yPct: 41.2, wPct: 13, hPct: 2.5 },
      { label: '유의사항/착불 제외', kind: 'excluded', xPct: 4, yPct: 68.5, wPct: 92, hPct: 7.5 },
      { label: '최종 수익 18,164원', kind: 'price', xPct: 58, yPct: 78.2, wPct: 34, hPct: 3.6 },
      { label: '넘기기 (제외)', kind: 'excluded', xPct: 0, yPct: 94.2, wPct: 41, hPct: 5.8 },
      { label: '수락하기 (확인됨)', kind: 'accept', xPct: 41, yPct: 94.2, wPct: 59, hPct: 5.8 },
    ],
    hasAcceptButton: true,
    hasDetailsButton: false,
    hasSkipButton: true,
    hasBlockingPopup: false,
  },
  {
    id: 'real_reservation_quick_8829',
    title: '05. 퀵 · 예약 · 소형 · 8,829P (실제 화면)',
    subtitle: '[퀵] [예약] 배지 조합 + 최종 수익 8,829P + 수락하기',
    sourceType: 'attached-screenshot',
    imageSrc: '/assets/aistudio/Screenshot_20261206_165826_Kakao_T_Picker_0ff42188.jpg',
    recommendedFold: 'cover',
    ocrLines: [
      '퀵 예약',
      '내일 11:00 픽업예약',
      '물품 정보 소형 세 변의 합 100cm 5kg 이하',
      '유의사항 도착 전 전화주세요',
      '최종 수익 8,829 P',
      '배송비 8,829P',
      '넘기기',
      '수락하기',
    ],
    boxes: [
      { label: '퀵 · 예약', kind: 'quicktype', xPct: 3, yPct: 25.3, wPct: 26, hPct: 3.5 },
      { label: '소형', kind: 'keyword', xPct: 37, yPct: 64.8, wPct: 15, hPct: 3 },
      { label: '최종 수익 8,829원', kind: 'price', xPct: 52, yPct: 84.5, wPct: 39, hPct: 3.5 },
      { label: '넘기기 (제외)', kind: 'excluded', xPct: 0, yPct: 94.2, wPct: 41, hPct: 5.8 },
      { label: '수락하기 (확인됨)', kind: 'accept', xPct: 41, yPct: 94.2, wPct: 59, hPct: 5.8 },
    ],
    hasAcceptButton: true,
    hasDetailsButton: false,
    hasSkipButton: true,
    hasBlockingPopup: false,
  },
  {
    id: 'real_quick_list_36800',
    title: '06. 일반 퀵 · 소형 오더카드 (36,800P 수락)',
    subtitle: '[퀵] 옆에 크기(소형)만 표시된 일반 퀵 카드 · 급송 카드(21,480)',
    sourceType: 'attached-screenshot',
    imageSrc: '/assets/aistudio/Screenshot_20261213_224208_Gallery_f467c7c2.jpg',
    recommendedFold: 'cover',
    ocrLines: [
      '강남 신사 2.5km 화성 동탄 36km',
      '퀵 소형',
      '36,800 P',
      '수락',
      '퀵 급송 소형 강남 학동 21,480',
    ],
    boxes: [
      { label: '일반 퀵 · 소형', kind: 'quicktype', xPct: 20, yPct: 32, wPct: 18, hPct: 8 },
      { label: '36,800P / 수락 (확인됨)', kind: 'accept', xPct: 65, yPct: 7.5, wPct: 27, hPct: 34 },
    ],
    hasAcceptButton: true,
    hasDetailsButton: false,
    hasBlockingPopup: false,
  },
  {
    id: 'support_order_micro_9600',
    title: '07. 서포트 오더 · [퀵] 초소형 · 착불 9,600P',
    subtitle: '일반 퀵(초소형) 오더카드 · 소형 오인식 방지 + 착불 단독 단가 인식',
    sourceType: 'interactive-mockup',
    ocrLines: [
      '퀵 배송 서포트 오더 작게 보기',
      '강남 도곡 1.2m',
      '종로 효제 8.9km',
      '퀵 초소형 13:00 배송',
      '착불 9,600 P',
      '넘기기',
      '수락하기',
    ],
    boxes: [
      { label: '일반 퀵 ([퀵] + 초소형)', kind: 'quicktype', xPct: 6, yPct: 12, wPct: 32, hPct: 5 },
      { label: '초소형', kind: 'keyword', xPct: 21, yPct: 44, wPct: 16, hPct: 5 },
      { label: '착불 9,600원 (충족)', kind: 'price', xPct: 6, yPct: 29, wPct: 45, hPct: 6 },
      { label: '넘기기 (제외)', kind: 'excluded', xPct: 6, yPct: 84, wPct: 34, hPct: 9 },
      { label: '수락하기 (확인됨)', kind: 'accept', xPct: 43, yPct: 84, wPct: 51, hPct: 9 },
    ],
    hasAcceptButton: true,
    hasDetailsButton: false,
    hasSkipButton: true,
    hasBlockingPopup: false,
    mockOrder: {
      orderCode: '서포트 오더',
      badges: ['퀵', '초소형'],
      title: '13:00 배송 · 서포트 오더',
      priceLabel: '착불',
      priceText: '9,600 P',
      pickup: '강남 도곡 1.2km',
      dropoff: '종로 효제 8.9km',
      cargoInfo: '퀵 초소형 · 별도 유형 배지 없음 (일반 퀵)',
      buttons: [
        { label: '넘기기', variant: 'details' },
        { label: '수락하기', variant: 'accept' },
      ],
    },
  },
  {
    id: 'list_halfday_vs_general_medium',
    title: '08. 오더 목록 ([퀵] 반나절 5,832 vs [퀵] 중형... 6,804)',
    subtitle: '말줄임(...) 카드에서도 Y축 행 분리로 반나절(5,832)·중형(6,804) 독립 판별',
    sourceType: 'interactive-mockup',
    ocrLines: [
      '퀵 반나절 ... 남구 효덕 5,832',
      '퀵 중형... 북구 용봉 6,804',
    ],
    orderRows: [
      ['퀵 반나절 ... 남구 효덕 5,832'],
      ['퀵 중형... 북구 용봉 6,804'],
    ],
    boxes: [
      { label: '퀵 · 반나절 (5,832원 미만)', kind: 'excluded', xPct: 6, yPct: 12, wPct: 48, hPct: 5 },
      { label: '일반 퀵 · 중형', kind: 'quicktype', xPct: 6, yPct: 44, wPct: 34, hPct: 5 },
      { label: '6,804원 (충족)', kind: 'price', xPct: 6, yPct: 29, wPct: 45, hPct: 6 },
    ],
    hasAcceptButton: false,
    hasDetailsButton: false,
    hasBlockingPopup: false,
    mockOrder: {
      orderCode: '오더 리스트',
      badges: ['퀵', '중형...'],
      title: '일반 퀵 중형... (북구 용봉)',
      priceLabel: '목록 단가',
      priceText: '6,804',
      pickup: '6.0km 동구 / 퀵 반나절... (5,832)',
      dropoff: '8.0km 남구 / 퀵 중형... (6,804)',
      cargoInfo: '우측 수락 버튼 없는 목록 화면 (클릭 비활성화 안전 유지)',
      buttons: [{ label: '목록 확인 중 (수락 버튼 없음)', variant: 'secondary' }],
    },
  },
  {
    id: 'mixed_service_y_axis_rows_21480',
    title: '13. 혼합 목록 Y축 분리 (퀵 21,480 / 도보 2,500 / 대리 27,000)',
    subtitle: '같은 Y축 행 단위로 3건 분리 · 도보/대리 제외 + 대리 27,000원 혼입 차단',
    sourceType: 'interactive-mockup',
    recommendedFold: 'cover',
    ocrLines: [
      '퀵 급송 소형 강남 3.7km 영등포 여의 학동 21,480',
      '도보 준비 10분 150m 60분 내 234m 파리바게트 도곡캐슬 2,500',
      '대리 성동구 25분 150m 수서동 금호동 금호역 추천가 27,000',
    ],
    orderRows: [
      ['퀵 급송 소형 강남', '3.7km 영등포 여의 학동', '21,480'],
      ['도보 준비 10분 150m 60분 내', '234m 파리바게트 도곡캐슬', '2,500'],
      ['대리 성동구 25분', '150m 수서동 금호동 금호역', '추천가 27,000'],
    ],
    boxes: [
      { label: '1행: 퀵·급송 소형 · 21,480원 (Y축 분리)', kind: 'quicktype', xPct: 4, yPct: 24, wPct: 92, hPct: 18 },
      { label: '2행: 도보 · 2,500원 (퀵 아님 · 제외)', kind: 'excluded', xPct: 4, yPct: 44, wPct: 92, hPct: 18 },
      { label: '3행: 대리 · 27,000원 (퀵 아님 · 혼입 차단)', kind: 'excluded', xPct: 4, yPct: 64, wPct: 92, hPct: 18 },
    ],
    hasAcceptButton: false,
    hasDetailsButton: false,
    hasBlockingPopup: false,
    mockOrder: {
      orderCode: 'Y축 3건 분리',
      badges: ['퀵', '급송', '소형'],
      title: '1건: 퀵·급송 21,480 | 2건: 도보 2,500 | 3건: 대리 27,000',
      priceLabel: '1건 퀵 단가',
      priceText: '21,480',
      pickup: '2행 [도보] 234m 파리바게트 → 도곡캐슬 (2,500 · 제외)',
      dropoff: '3행 [대리] 150m 수서동 → 금호동 금호역 (27,000 · 제외)',
      cargoInfo: '대리 27,000원이 퀵 행 단가로 섞이지 않고 Y축 행별로 별도 판별됩니다.',
      buttons: [{ label: '목록 Y축 행 분리 확인 (수락 버튼 없음)', variant: 'secondary' }],
    },
  },
  {
    id: 'real_half_day_quick',
    title: '09. 배정 이후 화면 · 픽업 완료하기 (자동 터치 중지 대상)',
    subtitle: 'Screenshot_20261202_141627_Kakao_T_Picker_01720042.jpg',
    sourceType: 'attached-screenshot',
    imageSrc: '/assets/aistudio/Screenshot_20261202_141627_Kakao_T_Picker_01720042.jpg',
    recommendedFold: 'cover',
    ocrLines: [
      'KJ0R7ZR 퀵 반나절',
      '픽업을 완료해 주세요',
      '길안내',
      '픽업 완료하기',
    ],
    boxes: [
      { label: '퀵 · 반나절', kind: 'quicktype', xPct: 58, yPct: 11.8, wPct: 32, hPct: 4.5 },
      { label: '픽업 완료하기 (수락 아님 · 자동터치 중지)', kind: 'excluded', xPct: 40, yPct: 85.2, wPct: 60, hPct: 9.2 },
    ],
    hasAcceptButton: false,
    hasDetailsButton: false,
    hasBlockingPopup: false,
  },
  {
    id: 'real_fold5_half_day_biz',
    title: '10. Z 폴드5 펼친 화면 · 퀵 · 반나절 · 비즈',
    subtitle: 'Screenshot_20261206_154456_Kakao_T_Picker_6a0119d0.jpg',
    sourceType: 'attached-screenshot',
    imageSrc: '/assets/aistudio/Screenshot_20261206_154456_Kakao_T_Picker_6a0119d0.jpg',
    recommendedFold: 'unfolded',
    ocrLines: [
      'KJ02GWZ 퀵 반나절 비즈',
      '픽업지로 출발해 주세요',
      '16분 소요 예정',
      '물품 준비 요청 픽업 출발',
    ],
    boxes: [
      { label: '퀵 · 반나절 · 비즈', kind: 'quicktype', xPct: 72, yPct: 12.5, wPct: 24, hPct: 4.5 },
      { label: '물품 준비 요청 (수락 아님 · 자동터치 중지)', kind: 'excluded', xPct: 40, yPct: 84, wPct: 60, hPct: 10 },
    ],
    hasAcceptButton: false,
    hasDetailsButton: false,
    hasBlockingPopup: false,
  },
  {
    id: 'real_express_reservation_popup',
    title: '11. 퀵 · 급송 · 예약 (안내 팝업 차단)',
    subtitle: 'Screenshot_20261207_080049_Kakao_T_Picker_acc0187c.jpg',
    sourceType: 'attached-screenshot',
    imageSrc: '/assets/aistudio/Screenshot_20261207_080049_Kakao_T_Picker_acc0187c.jpg',
    recommendedFold: 'cover',
    ocrLines: [
      'KJ066YS 퀵 급송 예약',
      '고객에게 오더번호 안내 후 물건을 픽업해 주세요',
      '확인했어요',
    ],
    boxes: [
      { label: '퀵 · 급송 · 예약', kind: 'quicktype', xPct: 50, yPct: 12.5, wPct: 39, hPct: 4.2 },
      { label: '안내 팝업 가림 (클릭 차단)', kind: 'popup', xPct: 4, yPct: 21, wPct: 92, hPct: 72 },
    ],
    hasAcceptButton: false,
    hasDetailsButton: false,
    hasBlockingPopup: true,
    popupReason: '모달 안내 팝업("확인했어요")이 화면을 가리고 있어 클릭을 차단했습니다.',
  },
  {
    id: 'real_below_6000_5994',
    title: '12. 중형 · 5,994P (6,000원 미만 제외)',
    subtitle: 'Screenshot_20261208_144139_Kakao_T_Picker_815bbd09.jpg',
    sourceType: 'attached-screenshot',
    imageSrc: '/assets/aistudio/Screenshot_20261208_144139_Kakao_T_Picker_815bbd09.jpg',
    recommendedFold: 'cover',
    ocrLines: [
      '물품 정보 중형 세 변의 합 140cm 20kg 이하',
      '유의사항 책 3박스입니다.',
      '최종 수익 5,994 P',
      '배송비 5,994P',
      '길안내',
      '배송 완료하기',
    ],
    boxes: [
      { label: '중형', kind: 'keyword', xPct: 38, yPct: 17, wPct: 16, hPct: 4.5 },
      { label: '최종 수익 5,994원 (미달)', kind: 'excluded', xPct: 54, yPct: 45, wPct: 28, hPct: 5 },
      { label: '배송 완료하기 (수락 아님)', kind: 'excluded', xPct: 40, yPct: 85, wPct: 60, hPct: 10 },
    ],
    hasAcceptButton: false,
    hasDetailsButton: false,
    hasBlockingPopup: false,
  },
  {
    id: 'screen_off_quick_popup_wake',
    title: '14. 화면 꺼짐 상태 · 퀵 팝업 수신 시 자동 깨우기 & 알람',
    subtitle: '잠금/꺼짐 상태에서 퀵 급송 소형 19,400P 팝업 수신 시 화면 깨우기 + 알람 + 수락 인식',
    sourceType: 'interactive-mockup',
    isScreenOffPopup: true,
    recommendedFold: 'cover',
    ocrLines: [
      '카카오 T 픽커',
      '퀵 급송 소형',
      '강남 역삼 1.9km → 송파 잠실 8.2km',
      '19,400 P',
      '수락',
    ],
    boxes: [
      { label: '퀵 · 급송 · 소형', kind: 'quicktype', xPct: 8, yPct: 37, wPct: 44, hPct: 7 },
      { label: '19,400P (화면 꺼짐 깨우기)', kind: 'price', xPct: 8, yPct: 50, wPct: 45, hPct: 6 },
      { label: '수락 (잠금화면 팝업)', kind: 'accept', xPct: 64, yPct: 47, wPct: 28, hPct: 12 },
    ],
    hasAcceptButton: true,
    hasDetailsButton: false,
    hasBlockingPopup: false,
    mockOrder: {
      orderCode: '화면 꺼짐 팝업',
      badges: ['퀵', '급송', '소형'],
      title: '강남 역삼 1.9km → 송파 잠실 8.2km',
      priceLabel: '팝업 단가',
      priceText: '19,400 P',
      pickup: '강남 역삼 1.9km',
      dropoff: '송파 잠실 8.2km',
      cargoInfo: '휴대폰 화면 OFF 상태에서 퀵 팝업/알림 수신 시 화면을 깨우고 알람을 울립니다.',
      buttons: [{ label: '수락', variant: 'accept' }],
    },
  },
  {
    id: 'real_my_order_in_progress',
    title: '15. 내 오더 · 배정 완료 화면 (알람/터치 차단)',
    subtitle: 'Screenshot_20261214_193621_Kakao_T_Picker_59ab61a7.jpg',
    sourceType: 'attached-screenshot',
    imageSrc: '/assets/aistudio/Screenshot_20261214_193621_Kakao_T_Picker_59ab61a7.jpg',
    recommendedFold: 'cover',
    ocrLines: [
      '퀵 최대 합짐 개수 6건',
      '20:01까지',
      '퀵',
      '픽업 덕연동 고스트 전자담배',
      '배송지: 왕조1동',
      '초소형',
      '한차배송 신청내역 보기',
      '내 오더 1',
    ],
    boxes: [
      { label: '배정 완료/내 오더 (알람 차단)', kind: 'excluded', xPct: 6, yPct: 11, wPct: 88, hPct: 39 },
    ],
    hasAcceptButton: false,
    hasDetailsButton: false,
    hasBlockingPopup: false,
  },
  {
    id: 'real_half_day_car_reservation_sheet',
    title: '16. 퀵 · 반나절 · 승용차 · 예약 (수락하기 바텀시트)',
    subtitle: 'Screenshot_20261214_204124_Kakao_T_Picker_d8533690.jpg',
    sourceType: 'attached-screenshot',
    imageSrc: '/assets/aistudio/Screenshot_20261214_204124_Kakao_T_Picker_d8533690.jpg',
    recommendedFold: 'cover',
    ocrLines: [
      '퀵 반나절 승용차 예약',
      '내일 13:00 픽업예약',
      '전남광주 순천시 장천동 풀잎 픽업 3.9km',
      '전남광주 순천시 서면 동산초등학교 배송 4.7km',
      '넘기기',
      '수락하기',
    ],
    boxes: [
      { label: '퀵 · 반나절 · 예약', kind: 'quicktype', xPct: 2, yPct: 42, wPct: 34, hPct: 5 },
      { label: '넘기기 (제외)', kind: 'excluded', xPct: 0, yPct: 85, wPct: 41, hPct: 9 },
      { label: '수락하기 (확인 버튼)', kind: 'accept', xPct: 41, yPct: 85, wPct: 59, hPct: 9 },
    ],
    hasAcceptButton: true,
    hasDetailsButton: false,
    hasSkipButton: true,
    hasBlockingPopup: false,
  },
  {
    id: 'blacklist_stage1_blocked_water',
    title: '17. 기피 단어 1단계 차단 (생수 10박스 · 8,000원)',
    subtitle: '기피 품목 포함 + 일반 단가(25,000원 미만) → 자동 터치 및 긴급/확인 경보 완전 차단',
    sourceType: 'interactive-mockup',
    recommendedFold: 'cover',
    ocrLines: [
      '강남 신사 2.5km',
      '화성 동탄 36km',
      '퀵 소형',
      '생수 10박스 엘리베이터 없는 4층',
      '8,000 P',
      '수락',
    ],
    boxes: [
      { label: '기피 단어 [생수] 감지 (차단)', kind: 'excluded', xPct: 6, yPct: 40, wPct: 88, hPct: 8 },
      { label: '일반 퀵 · 소형', kind: 'quicktype', xPct: 24, yPct: 50, wPct: 24, hPct: 5 },
      { label: '8,000P', kind: 'price', xPct: 67, yPct: 40, wPct: 27, hPct: 7 },
      { label: '수락 (차단됨)', kind: 'excluded', xPct: 67, yPct: 49, wPct: 27, hPct: 9 },
    ],
    hasAcceptButton: true,
    hasDetailsButton: false,
    hasBlockingPopup: false,
    mockOrder: {
      orderCode: '기피단어 1단계 차단',
      badges: ['퀵', '소형', '생수'],
      title: '생수 10박스 엘리베이터 없는 4층 배송',
      priceLabel: '일반 단가',
      priceText: '8,000 P',
      pickup: '강남 신사 2.5km',
      dropoff: '화성 동탄 36km',
      cargoInfo: '기피 키워드(생수)가 감지되었으며 단가가 예외 기준(25,000원) 미만이므로 모든 경보 및 자동터치를 차단합니다.',
      buttons: [{ label: '수락 (차단)', variant: 'details' }],
    },
  },
  {
    id: 'blacklist_stage2_high_profit_cake',
    title: '18. 기피 단어 2단계 고단가 예외 (케이크 배송 · 28,000원)',
    subtitle: '기피 품목이지만 25,000원 이상 고단가 → 자동터치 오작동 방지 차단 + [확인 알람(파란 배너)] 안내',
    sourceType: 'interactive-mockup',
    recommendedFold: 'cover',
    ocrLines: [
      '강남 신사 2.5km',
      '화성 동탄 36km',
      '퀵 소형',
      '대형 3단 생크림 케이크 조심 운송',
      '28,000 P',
      '수락',
    ],
    boxes: [
      { label: '기피 단어 [케이크] (고단가 예외)', kind: 'keyword', xPct: 6, yPct: 40, wPct: 88, hPct: 8 },
      { label: '일반 퀵 · 소형', kind: 'quicktype', xPct: 24, yPct: 50, wPct: 24, hPct: 5 },
      { label: '28,000P (고단가)', kind: 'price', xPct: 67, yPct: 40, wPct: 27, hPct: 7 },
      { label: '수락 (확인 후 직접 터치)', kind: 'accept', xPct: 67, yPct: 49, wPct: 27, hPct: 9 },
    ],
    hasAcceptButton: true,
    hasDetailsButton: false,
    hasBlockingPopup: false,
    mockOrder: {
      orderCode: '기피단어 2단계 고단가 예외',
      badges: ['퀵', '소형', '케이크'],
      title: '대형 3단 생크림 케이크 조심 운송',
      priceLabel: '고단가 예외',
      priceText: '28,000 P',
      pickup: '강남 신사 2.5km',
      dropoff: '화성 동탄 36km',
      cargoInfo: '기피 품목(케이크)이지만 28,000원 고수익 오더입니다. 자동 터치 오작동을 방지하고 파란 배너 확인 알람으로 기사가 직접 확인할 수 있도록 안내합니다.',
      buttons: [{ label: '수락 (직접 확인)', variant: 'accept' }],
    },
  },
  {
    id: 'real_small_price_halfday_micro_4374',
    title: '19. 가로형 플로팅 소액 퀵 · 반나절 초소형 4,374원 (수락)',
    subtitle: 'Screenshot_20261215_120805_Google_71a35037.jpg — 단가 미달이어도 퀵+수락 건은 청록색 배너+TTS 안내',
    sourceType: 'attached-screenshot',
    imageSrc: '/assets/aistudio/Screenshot_20261215_120805_Google_71a35037.jpg',
    recommendedFold: 'cover',
    ocrLines: [
      '순천 왕조1 2.2km',
      '순천 조례 1.8km',
      '퀵 반나절 초소형',
      '4,374 P',
      '수락',
    ],
    boxes: [
      { label: '퀵 · 반나절 · 초소형', kind: 'quicktype', xPct: 14, yPct: 37, wPct: 50, hPct: 6 },
      { label: '4,374P (소액 단가)', kind: 'price', xPct: 68, yPct: 31, wPct: 27, hPct: 5 },
      { label: '수락 (소액 퀵 수락 알람)', kind: 'accept', xPct: 68, yPct: 36, wPct: 27, hPct: 8 },
    ],
    hasAcceptButton: true,
    hasDetailsButton: false,
    hasBlockingPopup: false,
    mockOrder: {
      orderCode: '소액 퀵 수락 오더',
      badges: ['퀵', '반나절', '초소형'],
      title: '순천 왕조1 2.2km → 순천 조례 1.8km',
      priceLabel: '소액 단가',
      priceText: '4,374 P',
      pickup: '순천 왕조1 2.2km',
      dropoff: '순천 조례 1.8km',
      cargoInfo: '단가가 6,000원 미달이지만 수락 버튼이 있는 실제 퀵 건입니다. 전용 청록색 배너와 TTS 음성으로 기사에게 즉시 알립니다.',
      buttons: [{ label: '수락', variant: 'accept' }],
    },
  },
  {
    id: 'real_small_price_general_small_4197',
    title: '20. 가로형 플로팅 소액 퀵 · 일반 소형 4,197원 (수락)',
    subtitle: 'Screenshot_20261215_110210_One_UI_Home_e23a7d85.jpg — 홈화면 위 가로 플로팅 오더카드',
    sourceType: 'attached-screenshot',
    imageSrc: '/assets/aistudio/Screenshot_20261215_110210_One_UI_Home_e23a7d85.jpg',
    recommendedFold: 'cover',
    ocrLines: [
      '광양 광양 8.7km',
      '광양 광 700m',
      '퀵 소형',
      '4,197 P',
      '수락',
    ],
    boxes: [
      { label: '일반 퀵 · 소형', kind: 'quicktype', xPct: 14, yPct: 37, wPct: 30, hPct: 6 },
      { label: '4,197P (소액 단가)', kind: 'price', xPct: 68, yPct: 31, wPct: 27, hPct: 5 },
      { label: '수락 (소액 퀵 수락 알람)', kind: 'accept', xPct: 68, yPct: 36, wPct: 27, hPct: 8 },
    ],
    hasAcceptButton: true,
    hasDetailsButton: false,
    hasBlockingPopup: false,
    mockOrder: {
      orderCode: '소액 퀵 수락 오더',
      badges: ['퀵', '소형'],
      title: '광양 광양 8.7km → 광양 700m',
      priceLabel: '소액 단가',
      priceText: '4,197 P',
      pickup: '광양 광양 8.7km',
      dropoff: '광양 광 700m',
      cargoInfo: '단가 4,197원 소액 오더이지만 수락 버튼 확인됨 → 청록색 배너 + 전용 차임 + TTS 음성 안내 발동',
      buttons: [{ label: '수락', variant: 'accept' }],
    },
  },
  {
    id: 'real_detail_button_short_distance_blocked',
    title: '21. 단거리 배지 + "상세보기" 버튼 (알람·수락 완전 제외)',
    subtitle: 'Screenshot_20261215_181656_Chrome_3fff7594.jpg — 단거리 단어 및 상세보기 버튼 차단 검증',
    sourceType: 'attached-screenshot',
    imageSrc: '/assets/aistudio/Screenshot_20261215_181656_Chrome_3fff7594.jpg',
    recommendedFold: 'cover',
    ocrLines: [
      '순천 조곡 800m',
      '순천 ... 2.0km',
      '퀵 단거리 준비',
      '4,000 P',
      '상세보기',
    ],
    boxes: [
      { label: '단거리 배지 (인식 제외)', kind: 'excluded', xPct: 22, yPct: 70, wPct: 20, hPct: 20 },
      { label: '4,000P', kind: 'price', xPct: 70, yPct: 30, wPct: 24, hPct: 25 },
      { label: '상세보기 (수락 버튼 아님)', kind: 'excluded', xPct: 70, yPct: 56, wPct: 24, hPct: 35 },
    ],
    hasAcceptButton: false,
    hasDetailsButton: true,
    hasBlockingPopup: false,
  },
  {
    id: 'real_multi_floating_card_stack_grid',
    title: '22. 앱 밖 멀티 플로팅 오더카드 스택 (5건 연속 팝업)',
    subtitle: '한국 퀵배송 주문 카드 그리드.png — 16,000P~24,000P 퀵(소형/중형/반나절/급송/예약) 긴급알람',
    sourceType: 'attached-screenshot',
    imageSrc: '/assets/aistudio/_________________9ec4b9cf.png',
    recommendedFold: 'cover',
    ocrLines: [
      '강남 신사 2.5km / 송파 잠실 6.1km',
      '퀵 소형 배송 · 16,000 P 수락',
      '마포 공덕 1.8km / 용산 한강로 4.2km',
      '퀵 중형 배송 · 20,000 P 수락',
      '서초 교대 1.2km / 강남 역삼 3.9km',
      '퀵 반나절 배송 · 22,000 P 수락',
      '인천 부평 2.8km / 부천 상동 5.7km',
      '퀵 급송 배송 · 24,000 P 수락',
      '대구 수성 2.2km / 중구 동성로 5.8km',
      '퀵 예약 배송 · 19,000 P 수락',
    ],
    orderRows: [
      ['강남 신사 2.5km / 송파 잠실 6.1km', '퀵 소형 배송 · 16,000 P 수락'],
      ['마포 공덕 1.8km / 용산 한강로 4.2km', '퀵 중형 배송 · 20,000 P 수락'],
      ['서초 교대 1.2km / 강남 역삼 3.9km', '퀵 반나절 배송 · 22,000 P 수락'],
      ['인천 부평 2.8km / 부천 상동 5.7km', '퀵 급송 배송 · 24,000 P 수락'],
      ['대구 수성 2.2km / 중구 동성로 5.8km', '퀵 예약 배송 · 19,000 P 수락'],
    ],
    boxes: [
      { label: '퀵 소형 16,000P', kind: 'quicktype', xPct: 10, yPct: 2, wPct: 60, hPct: 17 },
      { label: '수락', kind: 'accept', xPct: 72, yPct: 2, wPct: 26, hPct: 17 },
      { label: '퀵 중형 20,000P', kind: 'quicktype', xPct: 10, yPct: 22, wPct: 60, hPct: 17 },
      { label: '수락', kind: 'accept', xPct: 72, yPct: 22, wPct: 26, hPct: 17 },
      { label: '퀵 반나절 22,000P', kind: 'quicktype', xPct: 10, yPct: 42, wPct: 60, hPct: 17 },
      { label: '수락', kind: 'accept', xPct: 72, yPct: 42, wPct: 26, hPct: 17 },
      { label: '퀵 급송 24,000P', kind: 'quicktype', xPct: 10, yPct: 62, wPct: 60, hPct: 17 },
      { label: '수락', kind: 'accept', xPct: 72, yPct: 62, wPct: 26, hPct: 17 },
      { label: '퀵 예약 19,000P', kind: 'quicktype', xPct: 10, yPct: 82, wPct: 60, hPct: 17 },
      { label: '수락', kind: 'accept', xPct: 72, yPct: 82, wPct: 26, hPct: 17 },
    ],
    hasAcceptButton: true,
    hasDetailsButton: false,
    hasBlockingPopup: false,
    mockOrder: {
      orderCode: '플로팅 멀티 오더카드 5건',
      badges: ['퀵', '급송', '반나절', '예약', '소형', '중형'],
      title: '인천 부평 2.8km → 부천 상동 5.7km',
      priceLabel: '최고 단가',
      priceText: '24,000 P',
      pickup: '인천 부평 2.8km',
      dropoff: '부천 상동 5.7km',
      cargoInfo: '앱 밖에서 뜬 5건의 플로팅 팝업 오더카드 중 고단가 급송(24,000원)을 우선 인식하여 긴급 알람을 울립니다.',
      buttons: [{ label: '수락', variant: 'accept' }],
    },
  },
];

export function computeFold5Geometry(foldMode: FoldMode, orientation: Orientation) {
  if (foldMode === 'cover') {
    return orientation === 'portrait'
      ? { widthPx: 904, heightPx: 2316, dpi: 420, label: '접은 화면(커버) · 904×2316 · 세로' }
      : { widthPx: 2316, heightPx: 904, dpi: 420, label: '접은 화면(커버) · 2316×904 · 가로' };
  }
  return orientation === 'portrait'
    ? { widthPx: 1812, heightPx: 2176, dpi: 420, label: '펼친 화면(메인) · 1812×2176 · 세로' }
    : { widthPx: 2176, heightPx: 1812, dpi: 420, label: '펼친 화면(메인) · 2176×1812 · 세로' };
}
