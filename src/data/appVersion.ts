export interface VersionHistoryEntry {
  version: string;
  versionCode: number;
  date: string;
  changes: string[];
  summaryInline: string;
}

export const APP_VERSION = '1.8.3';
export const APP_VERSION_CODE = 12;
export const APK_LATEST_FILENAME = `QuickCallManager-v${APP_VERSION}-debug.apk`;
export const ZIP_LATEST_FILENAME = `QuickCallManager_v${APP_VERSION}_GalaxyZFold5.zip`;

export const VERSION_CHANGELOG_INLINE =
  '인앱 최신 APK 확인·다운로드·설치 · GitHub Release 직접 .apk 배포 · SHA-256 무결성 검증';

export const VERSION_HISTORY: VersionHistoryEntry[] = [
  {
    version: '1.8.3',
    versionCode: 12,
    date: '2026-12-23',
    summaryInline: VERSION_CHANGELOG_INLINE,
    changes: [
      '앱 내 [최신 APK 인앱 업데이트] 기능 탑재: 서버 주소(/api/apk-meta) 또는 GitHub 저장소(owner/repo)에서 최신 APK 빌드를 확인·다운로드·바로 설치',
      '보안·무결성 강화: 사용자 버튼 클릭 시에만 HTTPS 통신 수행(OCR·화면 정보 외부 전송 없음), SHA-256 해시 검증 및 FileProvider 안전 설치 적용',
      'GitHub Actions 워크플로우 고도화: ZIP 아티팩트 외에 GitHub Release에 순수 .apk 파일과 latest.json을 직접 첨부해 휴대폰에서 압축 해제 없이 즉시 설치 가능',
    ],
  },
  {
    version: '1.8.2',
    versionCode: 11,
    date: '2026-12-23',
    summaryInline: '폭주 제한 설정 · 상태바(시간·배터리 줄) 무침범 배치 · 배너 겹침 제거 · 실기기 알림 디자인 시뮬레이터 통일',
    changes: [
      '긴급알림 폭주 제한 사용자 설정 추가: 폭주 제한 ON/OFF 스위치, 엄격(4초·1건)/표준(2.5초·2건)/여유(1.2초·4건) 프리셋 및 차단 카운터 초기화',
      '자동터치 배너 기본값을 맨 위 시간·배터리 상태바 줄(화면 침범 0%)로 배치하고, 폴드5 커버 펀치홀·시계·배터리 아이콘 영역 자동 회피 적용',
      '배너 중복·겹침 원천 차단: 긴급/확인 경보 배너 표시 중 자동터치 HUD 자동 숨김, 전체화면 인트로 연출 중 뒤쪽 경보 카드 숨김',
      'Android 실기기 알림 디자인 1:1 통일: BannerSpecRenderer 프리미엄 긴급 배너를 상단 8모듈 광학바 + 중앙 대형 적/백 단가 + 파형 Hz + RX/ID 행으로 시뮬레이터와 동일하게 개편',
    ],
  },
  {
    version: '1.8.1',
    versionCode: 10,
    date: '2026-12-22',
    summaryInline: '폴드5 8모듈 광학바 실기기 탑재 · OCR 자동터치 최우선 · 배너 위 알림창/초소형 3단 모드',
    changes: [
      '폴드5 실기기 Android 코드 전수 점검: BannerSpecRenderer 컴파일 오류(COLOR_TEXT_PRIMARY) 수정 및 네이티브 Canvas 8모듈 광학 LED 바(적·청/로컬라이저/탐조등/4색빗금/삼각·더블스트로브) 실기기 이식',
      '화면공유 OCR 경로(ScreenCaptureOcrService)에서도 자동터치 판단·실행을 긴급알림보다 무조건 먼저 수행하도록 우선순위·폭주 차단(4단계) 완전 동기화',
      '자동터치 배너 3단 최소화 모드(위 알림창만·초소형 미니 점·전체 바) 추가 — 위 알림창만 선택 시 화면 가림 0%로 휴대폰 상단 상태바에만 작게 표시',
      '폴드5 커버(23.1:9) 펀치홀 컷아웃·언폴드(21.6:18) 상단 여백 실기기 인셋 보정 적용',
    ],
  },
  {
    version: '1.8.0',
    versionCode: 9,
    date: '2026-12-22',
    summaryInline: VERSION_CHANGELOG_INLINE,
    changes: [
      '긴급알림 폭주 차단(2.5초 쿨다운 · 20초 2건 상한 · 프레임당 1건 · 자동터치 중 15초 재알림 억제)',
      '긴급알림이 울려도 자동터치 판단·제스처 실행 무조건 최우선(인트로 차단 제거)',
      '상단 자동터치 배너 최소화 캡슐 기본 적용 및 터치 확장/축소 전환 지원',
      '신규 최신 버전 감지 시 APK 자동 다운로드 및 버전 옆 변경 이력 즉시 표기',
    ],
  },
  {
    version: '1.7.0',
    versionCode: 8,
    date: '2026-12-22',
    summaryInline: '8모듈 광학 바 M8 휘도 균일화 · 16종 단색 경보 렌즈 업그레이드',
    changes: [
      'M8 모듈 휘도 균일화 및 8개 모듈 광도 밸런스 조정',
      '경보·긴급 알림 전용 16종 단색 광학 모듈 렌즈 업그레이드',
    ],
  },
  {
    version: '1.6.0',
    versionCode: 7,
    date: '2026-12-21',
    summaryInline: '네모칸 내부광·원형 LED 알갱이 통합 광원 & 4색 빗금 패턴',
    changes: [
      '8모듈 개별 LED 제어 콘솔 및 자동 순차·교차 발광 패턴 추가',
      '폴드5 접은 화면/펼친 화면 배너 스케일 및 수락 버튼 정밀 검증',
    ],
  },
];
