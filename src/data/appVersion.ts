export interface VersionHistoryEntry {
  version: string;
  versionCode: number;
  date: string;
  changes: string[];
  summaryInline: string;
}

export const APP_VERSION = '2.8.0';
export const APP_VERSION_CODE = 25;
export const APK_LATEST_FILENAME = `QuickCallManager-v${APP_VERSION}-debug.apk`;
export const ZIP_LATEST_FILENAME = `QuickCallManager_v${APP_VERSION}_GalaxyZFold5.zip`;

export const VERSION_CHANGELOG_INLINE =
  'v2.8.0(Android 9 레거시 저장소 권한 제거 · 외부 갤러리 자동저장 기본 OFF 보류 · Gradle 3GB/daemon 전환 · CI 핵심 오류 최우선 출력)';

export const VERSION_HISTORY: VersionHistoryEntry[] = [
  {
    version: '2.8.0',
    versionCode: 25,
    date: '2026-12-28',
    summaryInline: VERSION_CHANGELOG_INLINE,
    changes: [
      'Android 9 이하 레거시 외부 저장소 권한(WRITE_EXTERNAL_STORAGE) 및 구형 MediaScannerConnection 분기 제거',
      '실제 휴대폰 갤러리 자동 저장(Pictures/QuickCall_Orders)은 빌드 안정화 확인 전까지 기본 OFF로 보류(앱 내부 딥러닝 캡처·분석은 정상 유지)',
      '대용량 Kotlin 파일 컴파일 메모리 부족 방지를 위해 Gradle 메모리 상향(-Xmx3072m / MaxMetaspaceSize=1024m) 및 Kotlin daemon 모드 전환',
      'GitHub Actions CI 빌드 실패 시 일반 로그를 제외하고 실패 작업과 e:/AAPT:/FAILURE: 핵심 오류 줄을 맨 아래(=== EXACT ERROR ===) 및 Summary 빨간 배너에 최우선 표시',
    ],
  },
  {
    version: '2.7.0',
    versionCode: 24,
    date: '2026-12-26',
    summaryInline:
      'v2.7.0(휴대폰 갤러리 자동 저장 · 딥러닝 정교 분류체계 & 걸러진 알림 이유 분석 · JSON/CSV 분석 리포트 다운로드 · 누적 분석량 영구 보존 및 초기화)',
    changes: [
      '실제 휴대폰 갤러리 자동 저장 연동(Android MediaStore Pictures/QuickCall_Orders): 퀵오더 카드 표출 시 자동터치 최우선 실행 후 비동기로 화면 캡처를 휴대폰 갤러리 앨범에 자동 저장 (Android 10+ 무권한 저장, Android 9 이하 미디어 스캐너 폴백)',
      '자동터치 ON 상태에서도 딥러닝 자동캡처·학습이 정상 작동하도록 차단 조건 해제 (1순위 자동터치 제스처 발송 직후 백그라운드 비동기 캡처·학습)',
      '전문 분류체계 및 걸러진 알림(FILTERED) 정교 분석 엔진 구축: 긴급·확인·소액·불확실·걸러짐 5대 분류와 블랙리스트·단가미달·비퀵·배정완료·팝업가림·폭주차단·쿨타임·저신뢰도 등 사유별 직관적 한글 설명 및 누적 집계 제공',
      '누적 분석 리포트 원클릭 다운로드(JSON · 엑셀용 UTF-8 BOM CSV) 및 Android Downloads 폴더 저장·공유 지원, 누적 학습/분석량 영구 보존 및 안전한 초기화 기능 제공',
      '긴급 배너 수락 완료 후에도 설정 표출시간까지 배너 유지 옵션(기본 ON) 통합 반영',
    ],
  },
  {
    version: '2.6.0',
    versionCode: 23,
    date: '2026-12-26',
    summaryInline:
      'v2.6.0(기준단가 동적 연동 · 확인/소액/불확실 표출시간 & 폭주방지 · 소액 기준금액 자유변경 · 화면꺼짐 소액 ON/OFF · 자동터치 속도/1~3회 연속터치 · 수락하기 기준단가 필수 검증)',
    changes: [
      '확인(CONFIRM)·소액(MICRO)·불확실(UNVERIFIED) 배너 표출 시간(5초~5분 12단계) 개별 설정 및 소액·불확실 폭주 방지(엄격·표준·여유 프리셋 & 차단 카운트) 신설',
      '소액 퀵 기준 금액 자유 변경(기본 6,000원) 및 기준단가(minPriceWon) 동적 연동: 기준단가를 변경하면 긴급알림·단가 조건이 즉시 연동되며, 기존 3조건 및 단가포함 3조건 규칙을 그대로 유지',
      '화면 꺼짐(AOD) 시 긴급알림을 제외한 소액 퀵 알림만 독립적으로 켜고 끄는 스위치 추가 및 패턴 잠금 상태 OS 제약 안내 반영',
      '자동터치 정밀 제어: 속도 프리셋 4단계(초고속·빠름·평균·안전) + 수락 버튼 감지 시 1~3회 연속터치 ON/OFF 추가, 수락/수락하기 버튼 모두 기존 조건 + 기준단가 충족 시에만 터치하도록 엄격화',
    ],
  },
  {
    version: '2.5.0',
    versionCode: 22,
    date: '2026-12-24',
    summaryInline:
      'v2.5.0(화면 내부 색칠만 완전 제거 · 테두리 & 사이렌 경광등 유지): 모든 알림(긴급·확인·소액·불확실)에서 화면 내부를 물들이는 색칠/틴트만 완전히 제거하고, 화면 외곽 테두리 경보 띠·카드 외곽 광채·8모듈 사이렌 경광등과 v2.5.0 기능은 그대로 유지',
    changes: [
      '터치 통과 및 자동터치 최우선 보장(QuickCallAccessibilityService): 소액(MICRO)·확인(CONFIRM)·불확실(UNVERIFIED) 배너는 FLAG_NOT_TOUCHABLE을 유지하여 화면 터치를 절대 막지 않으며, 자동터치(dispatchGesture) 실행 직전 동기 강제 통과 처리로 모든 알림보다 항상 우선 실행',
      '화면 내부 색칠(틴트)만 완전 제거 · 테두리/사이렌 경광등 유지: 긴급·확인·소액·불확실 모든 알림에서 화면 내부를 덮는 색칠/비네팅/플래시와 카드 내부 붉은 틴트를 완전히 제거하는 대신, 화면 외곽 테두리 경보 띠(ScreenEdgeBandView/.qac-rim)·카드 외곽 광채(OuterGlowHaloView)·8모듈 사이렌 경광등·스포트라이트 콘은 그대로 유지',
      '거슬리던 우상단 십자가(+) 잔상 및 노이즈 삭제: OpticalLightbarView 모듈 우상단 + 글린트와 CornerFlashOverlayView 4방향 십자가 별빛, 촌스러운 노란 공사테이프·CRT 스캔라인·과한 코너 브래킷·리벳·흰색 속보 바·바늘 크로스헤어 전면 제거',
      '상용 프로그램급 모노리식 스모크드 옵시디언 티타늄 디자인 통일: 안드로이드 광학바·긴급배너(LIVE 도트·실크 단가 셰이더·프로스티드 캡슐·화이버옵틱 라인)·적색경보 카드(다크 크림슨 콘솔 티커)·확인배너·잠금화면 OLED HUD 및 웹 시뮬레이터를 v2.5.0 기준으로 100% 일치시킴',
    ],
  },
  {
    version: '2.4.0',
    versionCode: 21,
    date: '2026-12-24',
    summaryInline: VERSION_CHANGELOG_INLINE,
    changes: [
      '광학 8모듈 LED 바(OpticalLightbarView & 웹 .qac-lx) 플래그십 하드웨어 재설계: CNC 브러시드 아노다이즈드 티타늄 질감, 중앙 M4|M5 머시닝 센터 브릿지·핀, 카운터성크 Torx/육각 패스너 4점, 상단 사파이어 캐치라이트, 모듈 내부 프레넬 마이크로 리브, 인접 모듈 물리적 빛 번짐, 색온도 전이 HDR 코어, 전면 사파이어 글래스 대각 스윕',
      '긴급 배너(PREMIUM_HUD) & 적색경보 카드(RED_ALERT_CARD) & 확인 배너(CONFIRM) 럭셔리 콕핏 개편: 이중 머시닝 베벨, 크로노그래프 레인지파인더 눈금, 리벳 핀 포함 메탈릭 앰버 L-브래킷, 슬림 4dp 카본/앰버 해저드 바, 보석형 건메탈 코너 비콘(+4방 글린트), 메탈릭 화이트→로즈 단가 시어 및 부드러운 확산 광채 펄스, 페이딩 헤어라인 텔레메트리 구분선, 0dB 기준선·피크 틱·코어 광채 오실로스코프, 유리 돔 30° 눈금·타겟 락 블립 레이더',
      '화면 꺼짐(AOD) 잠금화면 ScreenOffAlertActivity 플래그십 고도화: 카테고리별 전체 화면 OLED 앰비언트 방사형 백라이트, 프로스티드 옵시디언 상단 푸시 캡슐, 가격 상하 페이딩 헤어라인, 48sp 메탈릭 단가 시어 및 호흡하는 확산 글로우, 크로노그래프 눈금·리벳 브래킷 전술 카드 적용',
      '실기기 Android 앱과 웹 시뮬레이터 CSS(.qac-in·.qac-br·.qac-lx·.qac-haz·.qac-c-in·.qc-red-core·qac-pf)를 동일 플래그십 v2.4.0 기준으로 완전 동기화',
    ],
  },
  {
    version: '2.3.0',
    versionCode: 20,
    date: '2026-12-24',
    summaryInline:
      '시뮬레이터 1:1 고급 전술 UI 고도화: 16종 광학 렌즈 벡터 컷아웃·미러링·4색 삼각 섬광, 앰버 코너 L브래킷, 4모서리 회전 프레넬 비콘, CRT 스캔라인·외곽 드롭 글로우, 적색경보 크로매틱 글리치·사선 칩, 잠금화면 전술 HUD 개편',
    changes: [
      '16종 광학 모듈 렌즈 아이콘 전면 재설계(24×24 정규화 벡터 컷아웃): 삼각 경고(내부 베벨+느낌표+4상 섬광 색변환), 3단 프레넬 리니어 슬릿, 좌/우 대칭 더블 셰브론·3연 전술 화살표(M5~M8 미러링), 육각 바이오해저드·고압 번개, 트레포일 방사능 원반, 확성기 사이렌 파동, 진동 경보종, 열쇠구멍 팔각 봉인, 응급 십자 방패까지 시뮬레이터 SVG와 동일 디테일로 통일',
      'OpticalLightbarView 시뮬레이터 패턴 1:1 정렬: 경찰 경광등 4단계 스트로브 시퀀스, 좌/우 더블 팝 교차, 부드러운 아날로그 핑퐁 테일, 블록 슬램(quad_slam) 적용',
      '프리미엄 긴급 배너(PREMIUM_HUD) & 적색경보 카드(RED_ALERT_CARD) 고급화: 외곽 ADD 드롭 글로우 후광, 4개 앰버 코너 L-브래킷(.qac-br), 4모서리 회전 프레넬 비콘(.qac-bkc), CRT 스캔라인 질감, 가격 후광, 발광 5-bar 신뢰도, 시안/레드 크로매틱 글리치 제목, -10° 사선 호박색 칩, 듀얼 레이어 화면 테두리 광원(.qac-rim) 탑재',
      '화면 꺼짐(AOD) 잠금화면 ScreenOffAlertActivity 플래그십 개편: 챔퍼+스캔라인+앰버 브래킷+회전 코닉 테두리(TacticalLockScreenCardDrawable), 74dp 옵시디언 쇼케이스, 실시간 점멸 도트 캡슐 및 부드러운 상단 카운트다운 진행 바 적용',
    ],
  },
  {
    version: '2.2.0',
    versionCode: 19,
    date: '2026-12-24',
    summaryInline:
      '실기기 HDR 가산(ADD) 광학 엔진 개편(외곽 하우징 네온 후광·두꺼운 유광 베젤·볼록 유리 반사광·아나모픽 십자가 레이저 플레어·별빛 글린트) · 폴드5 커버화면 탭/프리셋/렌즈 16종 잘림 완전 해소',
    changes: [
      'Android OpticalLightbarView HDR 가산(PorterDuff.Mode.ADD) 광학 엔진으로 전면 고도화: 시뮬레이터의 mix-blend-mode: screen급 채도·휘도를 실기기에 직접 구현하여 어두운 배경 위 탁한 발색 해소',
      '아나모픽 십자가 레이저 플레어 스파이크(수평/수직 백색 코어 광선) 및 중심 스타버스트·렌즈 코너 별빛 글린트 추가, 상하 광학 헤드룸 자동 배정으로 발광 잘림 제거',
      '다층 외곽 하우징 네온 후광, 2.8dp 두꺼운 유광 베젤(상단 42% 스페큘러 + 하단 그림자), 7개 발광 수직 격벽, 깊은 옵시디언 반사컵 소켓 및 볼록 유리 렌즈 반사광(Gloss Sweep) 적용',
      '갤럭시 Z 폴드5 커버 화면 UI 정밀 개선: 쇼케이스 높이 확대(76dp→96dp, 잠금화면 44dp→64dp), 서브탭·프리셋 6종·렌즈 16종을 한 줄 자동 크기 조절(autoSizeText) 전술 필로 개편해 잘림(...)·어색한 줄바꿈 완전 해소',
    ],
  },
  {
    version: '2.1.0',
    versionCode: 18,
    date: '2026-12-24',
    summaryInline:
      '화면 꺼짐(AOD/잠금화면) 퀵 오더 알림 접근 감지 · WakeLock/fullScreenIntent 화면 깨우기 · 잠금화면 전술 HUD 및 알림 [수락] 즉시 실행 · 잠금해제 60초 자동터치 연동',
    changes: [
      'Android QuickCallNotificationListenerService(알림 접근 서비스) 신규 탑재: 화면 꺼짐(AOD/잠금화면) 중 수신되는 카카오 T 픽커 짧은 푸시("8,700원 오더 수락")를 놓치지 않고 즉시 감지 및 중복 제거',
      'ScreenOffAlertActivity 잠금화면 전술 HUD 신설: WakeLock + USE_FULL_SCREEN_INTENT로 화면을 깨우고 라이브 8모듈 광학 LED 바·단가·신뢰도·3버튼(알림 [수락] 즉시 실행 / 화면 깨우고 알림 열기 / 닫기) 제공',
      '잠금해제 60초 자동터치 연동 브리지 구축: 전체 앱 열기 시 KeyguardManager.requestDismissKeyguard() 후 인증 완료 직후 접근성 자동터치 최우선 스캔 재개',
      '웹 시뮬레이터 화면 꺼짐(AOD) 테스트 모드 추가: 실제 검은 화면 상단 알림 캡슐 재현 → 알림 감지 → 화면 깨우기 → 전술 HUD·사운드·수락 버튼 전 과정 검증 가능',
    ],
  },
  {
    version: '2.0.0',
    versionCode: 17,
    date: '2026-12-23',
    summaryInline:
      '시뮬레이터↔실기기 1:1 비주얼 통일 · 원형 4×3 LED 반사컵 소켓/고채도 알갱이 복구(하우징 프레임 발광 유지) · 확인알람 폭주방지 · 긴급/확인/소액 개별 쿨타임(0~5분) · 다중배너 7초 전환 및 설정시간 준수 순차 종료',
    changes: [
      '시뮬레이터↔실기기 1:1 비주얼 정밀 통일: 안드로이드 실기기 코너 섬광 돌출(+) 라인을 챔퍼 L브래킷 광택으로 교체, 확인 배너(CONFIRM) 좌측 시안 글로우 바 및 5단 신뢰도 게이지 추가, 배지·파형 스트립 불투명도 보강',
      '이전 버전 원형 LED 알갱이 선명광 복구(하우징 프레임 발광 유지): 백색 물빠짐 보간 제거, #04070C 반사컵 소켓·순수 포화 원색 돔·30% 핀포인트 필라멘트 코어 복원, 알갱이 레이저 광도 50%~200% 지원',
      '확인알람 폭주 방지 신설(ON/OFF·엄격/표준/여유 프리셋·차단 카운트) 및 긴급/확인/소액 3종 개별 쿨타임(0초 끔 ~ 5분 13옵션) 독립 적용',
      '다중 긴급 배너 규칙 고도화: 고액 단가순 정렬·1건당 7초 캐러셀 전환·사용자 설정 표출 시간(5초~5분 12옵션) 엄격 준수 및 만료 건부터 순차 종료',
    ],
  },
  {
    version: '1.9.1',
    versionCode: 16,
    date: '2026-12-23',
    summaryInline:
      '실기기 다크 전술 HUD 1:1 전면 개편 · 배너·LED 4개 서브탭 & 인라인 타일(18패턴·16렌즈·M1~M8·알림음40) · 방사형 네온 블룸 & 4-KPI 딥러닝 대시보드',
    changes: [
      '실기기 Android UI 전면 1:1 고도화: 밝은 배경·하얀 탭·단순 라디오 다이얼로그를 제거하고 웹 시뮬레이터와 동일한 다크 전술 HUD(#050811/#0A101E/#0E1629) 테마로 전면 재구성',
      '배너·LED 센터 4개 서브탭(배너·제어 / LED·프레임 / 렌즈·광원 / 알림음40) 및 상시 LIVE 8모듈 광학 쇼케이스와 방사형 네온 블룸(clipChildren=false) 적용',
      'OpticalLensIconView 전용 벡터 뷰로 16종 경보 렌즈 타일(4×4)·M1~M8 컬러 모듈 타일(4×2)·18종 발광 패턴·프레임/색상 스와치·40종 알림음 2열 카드를 인라인 그리드로 즉시 선택 가능',
      '온디바이스 딥러닝 4-KPI 대시보드 카드 및 3개 타깃(긴급/확인/소액)별 40종 알림음 반복 횟수·원터치 미리듣기 통합',
    ],
  },
  {
    version: '1.9.0',
    versionCode: 15,
    date: '2026-12-23',
    summaryInline: VERSION_CHANGELOG_INLINE,
    changes: [
      '웹 시뮬레이터의 전문화 WAV 알림음 40종(5.43MB) 전체를 Android 앱 assets/alert_sounds/에 오프라인 내장 및 AlertSoundCatalog.kt·SoundPlayer.kt 반복 재생(1·2·3·5·10·연속)·미리듣기/정지 엔진 연동',
      'BannerSpecRenderer 광학 라이트바 엔진 전면 업그레이드: 18종 발광 패턴, 4종 프레임 모드, 9종 프레임 색상, 16종 Canvas 경고 렌즈 기호, 5종 렌즈 점멸, 8종 렌즈 색상, 5종 셀 채움, 6종 도트 매트릭스, 4종 점멸 속도, 휘도·빛번짐·채도 보정, M1~M8 개별 모듈 마스크 적용',
      '설정 화면(배너·LED 탭) 내부에 LiveOpticalPreviewView 실시간 애니메이션 프리뷰 임베드 및 모든 세부 옵션·슬라이더·40종 알림음 선택 다이얼로그 연결',
      '배너별 개별 테스트 발령(프리미엄 HUD / 적색경보 카드 / 확인 배너 / 소액 배너 / 불확실 무음 배너), 쿨다운 주기 설정, AlertSampleLogger 온디바이스 표본 JSON 내보내기 및 초기화 기능 추가',
    ],
  },
  {
    version: '1.8.5',
    versionCode: 14,
    date: '2026-12-23',
    summaryInline: VERSION_CHANGELOG_INLINE,
    changes: [
      '웹 시뮬레이터 컨트롤러를 5개 페이지 탭(감지·필터 / 알람·터치 / 배너·광학바 / 딥러닝·검증 / 로그)으로 분리해 긴 단일 스크롤 제거',
      '배너·광학바 센터 내부를 4개 서브 탭(배너·제어 / LED·프레임 / 렌즈·광원 / 알림음40)으로 분리하고, 알람·터치에 배너별 전환(전체 / 1.긴급 / 2.확인 / 3.소액) 추가',
      '실기기 Android 앱(activity_main.xml + MainActivity.kt)에도 동일한 5페이지 탭 바(OCR·필터 / 알람 1·2·3 / 배너·LED / 자동터치 / 권한·로그) 및 배너별 알람 전환 적용',
      'Fold5 커버 화면 웹 UI 버튼 줄바꿈·넘침 수정: 화면공유 OCR 1+2 그리드, 딥러닝 피드백 버튼(정확함/오탐/PNG) 가로 정렬 및 필터 게이트 초기화 버튼 세로 꺾임 방지',
    ],
  },
  {
    version: '1.8.4',
    versionCode: 13,
    date: '2026-12-23',
    summaryInline: 'Fold5 실기기 버튼·글꼴 잘림 전면 개선 · 긴급 배너/인트로 겹침 제거 · 8각 속보카드 클리핑 보정',
    changes: [
      '갤럭시 Z Fold5 커버 화면(좁은 폭 + 큰 글꼴) 버튼 세로 잘림 및 1글자 축약(경/단/4) 전면 해결: 모든 MaterialButton 기본 inset 제거 + 2x2 그리드 재배치 + 다크 헤더 카드 적용',
      'BannerSpecRenderer 오버레이 겹침·클리핑 완전 수정: 시스템 fontScale 안전 클램프, 프리미엄 HUD 헤더(확인0:01 겹침) 분리, 파형/Hz 고정폭, RX/ID 및 하단 메타-신뢰도 간격 확보',
      '적색경보 속보 카드 8각 클리핑 컨테이너(OctagonClipFrameLayout) 신규 적용, 헤더 타이머 분리로 신뢰도 줄바꿈 어긋남 제거, 전체화면 인트로(적색 경보/긴급) 좌우 잘림 및 겹침 해결',
      '단가 미확인 + 낮은 신뢰도(65% 미만) 오더가 적색 긴급 카드로 오표시되지 않도록 황색 UNVERIFIED 카드로 안전 표시, 상태바 HUD 캡슐 시계·알림 아이콘 회피 여백 확대',
    ],
  },
  {
    version: '1.8.3',
    versionCode: 12,
    date: '2026-12-23',
    summaryInline: '인앱 최신 APK 확인·다운로드·설치 · GitHub Release 직접 .apk 배포 · SHA-256 무결성 검증',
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
