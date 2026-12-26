import rootBuildGradle from '../../android-project/build.gradle.kts?raw';
import settingsGradle from '../../android-project/settings.gradle.kts?raw';
import gradleProperties from '../../android-project/gradle.properties?raw';
import gradleWrapperProps from '../../android-project/gradle/wrapper/gradle-wrapper.properties?raw';
import appBuildGradle from '../../android-project/app/build.gradle.kts?raw';
import proguardRules from '../../android-project/app/proguard-rules.pro?raw';
import androidManifest from '../../android-project/app/src/main/AndroidManifest.xml?raw';
import accessibilityConfig from '../../android-project/app/src/main/res/xml/accessibility_service_config.xml?raw';
import stringsXml from '../../android-project/app/src/main/res/values/strings.xml?raw';
import colorsXml from '../../android-project/app/src/main/res/values/colors.xml?raw';
import themesXml from '../../android-project/app/src/main/res/values/themes.xml?raw';
import bgInputBoxXml from '../../android-project/app/src/main/res/drawable/bg_input_box.xml?raw';
import bgVersionBadgeXml from '../../android-project/app/src/main/res/drawable/bg_version_badge.xml?raw';
import bgInfoBoxXml from '../../android-project/app/src/main/res/drawable/bg_info_box.xml?raw';
import bgCrimsonBoxXml from '../../android-project/app/src/main/res/drawable/bg_crimson_box.xml?raw';
import bgCyanBoxXml from '../../android-project/app/src/main/res/drawable/bg_cyan_box.xml?raw';
import bgKpiTileXml from '../../android-project/app/src/main/res/drawable/bg_kpi_tile.xml?raw';
import bgLedShowcaseXml from '../../android-project/app/src/main/res/drawable/bg_led_showcase.xml?raw';
import activityMainXml from '../../android-project/app/src/main/res/layout/activity_main.xml?raw';
import overlayBannerXml from '../../android-project/app/src/main/res/layout/overlay_confirm_banner.xml?raw';
import mainActivityKt from '../../android-project/app/src/main/java/com/quickcall/manager/MainActivity.kt?raw';
import quickCallStateKt from '../../android-project/app/src/main/java/com/quickcall/manager/model/QuickCallState.kt?raw';
import quickTypeClassifierKt from '../../android-project/app/src/main/java/com/quickcall/manager/ocr/QuickTypeClassifier.kt?raw';
import keywordMatcherKt from '../../android-project/app/src/main/java/com/quickcall/manager/ocr/KeywordMatcher.kt?raw';
import priceParserKt from '../../android-project/app/src/main/java/com/quickcall/manager/ocr/PriceParser.kt?raw';
import buttonDetectorKt from '../../android-project/app/src/main/java/com/quickcall/manager/ocr/ButtonDetector.kt?raw';
import foldDisplayMonitorKt from '../../android-project/app/src/main/java/com/quickcall/manager/ocr/FoldDisplayMonitor.kt?raw';
import screenCaptureServiceKt from '../../android-project/app/src/main/java/com/quickcall/manager/ocr/ScreenCaptureOcrService.kt?raw';
import soundPlayerKt from '../../android-project/app/src/main/java/com/quickcall/manager/sound/SoundPlayer.kt?raw';
import alertSoundCatalogKt from '../../android-project/app/src/main/java/com/quickcall/manager/sound/AlertSoundCatalog.kt?raw';
import autoAcceptEvaluatorKt from '../../android-project/app/src/main/java/com/quickcall/manager/ocr/AutoAcceptEvaluator.kt?raw';
import accessibilityServiceKt from '../../android-project/app/src/main/java/com/quickcall/manager/accessibility/QuickCallAccessibilityService.kt?raw';
import bannerSpecRendererKt from '../../android-project/app/src/main/java/com/quickcall/manager/accessibility/BannerSpecRenderer.kt?raw';
import liveOpticalPreviewViewKt from '../../android-project/app/src/main/java/com/quickcall/manager/accessibility/LiveOpticalPreviewView.kt?raw';
import opticalLensIconViewKt from '../../android-project/app/src/main/java/com/quickcall/manager/accessibility/OpticalLensIconView.kt?raw';
import alertFilterGateKt from '../../android-project/app/src/main/java/com/quickcall/manager/alert/AlertFilterGate.kt?raw';
import alertSampleLoggerKt from '../../android-project/app/src/main/java/com/quickcall/manager/alert/AlertSampleLogger.kt?raw';
import orderDeepLearningEngineKt from '../../android-project/app/src/main/java/com/quickcall/manager/alert/OrderDeepLearningEngine.kt?raw';
import quickCallNotificationListenerKt from '../../android-project/app/src/main/java/com/quickcall/manager/alert/QuickCallNotificationListenerService.kt?raw';
import screenOffOrderBridgeKt from '../../android-project/app/src/main/java/com/quickcall/manager/alert/ScreenOffOrderBridge.kt?raw';
import screenOffAlertActivityKt from '../../android-project/app/src/main/java/com/quickcall/manager/ScreenOffAlertActivity.kt?raw';
import activityScreenOffAlertXml from '../../android-project/app/src/main/res/layout/activity_screen_off_alert.xml?raw';
import apkUpdaterKt from '../../android-project/app/src/main/java/com/quickcall/manager/updater/ApkUpdater.kt?raw';
import filePathsXml from '../../android-project/app/src/main/res/xml/file_paths.xml?raw';
import keywordMatcherTestKt from '../../android-project/app/src/test/java/com/quickcall/manager/KeywordMatcherTest.kt?raw';
import alertFilterGateTestKt from '../../android-project/app/src/test/java/com/quickcall/manager/AlertFilterGateTest.kt?raw';
import orderDeepLearningEngineTestKt from '../../android-project/app/src/test/java/com/quickcall/manager/alert/OrderDeepLearningEngineTest.kt?raw';
import apkUpdaterTestKt from '../../android-project/app/src/test/java/com/quickcall/manager/updater/ApkUpdaterTest.kt?raw';
import readmeGuide from '../../android-project/README_BUILD_INSTALL_KO.md?raw';
import fold5Checklist from '../../android-project/GALAXY_Z_FOLD5_TEST_CHECKLIST.md?raw';
import githubBuildApk from '../../android-project/.github/workflows/build-apk.yml?raw';

export interface AndroidProjectFile {
  path: string;
  category: 'Kotlin 소스' | 'XML 리소스' | 'Gradle 설정' | '테스트 및 문서';
  language: 'kotlin' | 'xml' | 'gradle' | 'markdown' | 'properties';
  content: string;
  summary: string;
}

export const ANDROID_PROJECT_FILES: AndroidProjectFile[] = [
  {
    path: 'app/src/main/java/com/quickcall/manager/MainActivity.kt',
    category: 'Kotlin 소스',
    language: 'kotlin',
    content: mainActivityKt,
    summary: '메인 화면 UI, 퀵 유형·크기 선택 칩, 권한 요청, 폴드 상태 반영',
  },
  {
    path: 'app/src/main/java/com/quickcall/manager/ocr/ScreenCaptureOcrService.kt',
    category: 'Kotlin 소스',
    language: 'kotlin',
    content: screenCaptureServiceKt,
    summary: 'MediaProjection 포그라운드 서비스 및 기기 내 Google ML Kit 한국어 OCR 실행',
  },
  {
    path: 'app/src/main/java/com/quickcall/manager/ocr/QuickTypeClassifier.kt',
    category: 'Kotlin 소스',
    language: 'kotlin',
    content: quickTypeClassifierKt,
    summary: '[퀵] 단독(일반 퀵) 및 옆 배지(예약·급송·반나절·제휴·비즈) 조합 정밀 판별',
  },
  {
    path: 'app/src/main/java/com/quickcall/manager/ocr/KeywordMatcher.kt',
    category: 'Kotlin 소스',
    language: 'kotlin',
    content: keywordMatcherKt,
    summary: '퀵 유형·물품 크기(초소형·소형·중형) 조합 매칭 및 중복 알림 방지',
  },
  {
    path: 'app/src/main/java/com/quickcall/manager/ocr/PriceParser.kt',
    category: 'Kotlin 소스',
    language: 'kotlin',
    content: priceParserKt,
    summary: '최종 수익·수락 단가 최우선 추출 (유의사항·착불·거리·무게 숫자 제외)',
  },
  {
    path: 'app/src/main/java/com/quickcall/manager/ocr/ButtonDetector.kt',
    category: 'Kotlin 소스',
    language: 'kotlin',
    content: buttonDetectorKt,
    summary: '상세보기·넘기기·완료 버튼·안내 팝업 제외, 수락/수락하기 버튼 영역·크기 판별',
  },
  {
    path: 'app/src/main/java/com/quickcall/manager/ocr/FoldDisplayMonitor.kt',
    category: 'Kotlin 소스',
    language: 'kotlin',
    content: foldDisplayMonitorKt,
    summary: '갤럭시 Z 폴드5 접은/펼친 화면, 회전, 해상도/DPI 변경 감지',
  },
  {
    path: 'app/src/main/java/com/quickcall/manager/accessibility/QuickCallAccessibilityService.kt',
    category: 'Kotlin 소스',
    language: 'kotlin',
    content: accessibilityServiceKt,
    summary: '사용자 확인 후 1회 클릭 실행, 중복 클릭·화면 전환·팝업 차단 안전장치',
  },
  {
    path: 'app/src/main/java/com/quickcall/manager/ocr/AutoAcceptEvaluator.kt',
    category: 'Kotlin 소스',
    language: 'kotlin',
    content: autoAcceptEvaluatorKt,
    summary: 'Y축 행 분리·문맥 판별, 2단계 기피 단어 필터링, 사람 손 터치 간격 생성',
  },
  {
    path: 'app/src/main/java/com/quickcall/manager/sound/SoundPlayer.kt',
    category: 'Kotlin 소스',
    language: 'kotlin',
    content: soundPlayerKt,
    summary: '오디오 덕킹, 긴급/확인 우선순위 큐, 오프라인 40종 WAV 반복 재생, 미리듣기/정지, 한국어 TTS',
  },
  {
    path: 'app/src/main/java/com/quickcall/manager/sound/AlertSoundCatalog.kt',
    category: 'Kotlin 소스',
    language: 'kotlin',
    content: alertSoundCatalogKt,
    summary: '전문화 알림음 40종 오프라인 WAV 카탈로그 (전자경보·더블비프·단타·프리미엄 4×10종)',
  },
  {
    path: 'app/src/main/java/com/quickcall/manager/accessibility/BannerSpecRenderer.kt',
    category: 'Kotlin 소스',
    language: 'kotlin',
    content: bannerSpecRendererKt,
    summary: '긴급/적색경보/확인/소액/불확실 배너 + 8모듈 광학 LED 바(18패턴·16렌즈·프레임·채움·도트) 렌더러',
  },
  {
    path: 'app/src/main/java/com/quickcall/manager/accessibility/LiveOpticalPreviewView.kt',
    category: 'Kotlin 소스',
    language: 'kotlin',
    content: liveOpticalPreviewViewKt,
    summary: '설정 화면 배너·LED 탭 내부 임베디드 실시간 8모듈 광학 LED 프리뷰 뷰',
  },
  {
    path: 'app/src/main/java/com/quickcall/manager/accessibility/OpticalLensIconView.kt',
    category: 'Kotlin 소스',
    language: 'kotlin',
    content: opticalLensIconViewKt,
    summary: '16종 경고 렌즈 기호를 인라인 타일에 직접 그리는 전용 Canvas 벡터 뷰',
  },
  {
    path: 'app/src/main/java/com/quickcall/manager/alert/AlertFilterGate.kt',
    category: 'Kotlin 소스',
    language: 'kotlin',
    content: alertFilterGateKt,
    summary: '알림 필터 게이트 v1.0 (F1 신뢰도·F2 Y독립 180초 중복억제·F3 폭주·F4 우선권·F5 전환/워밍업)',
  },
  {
    path: 'app/src/main/java/com/quickcall/manager/alert/AlertSampleLogger.kt',
    category: 'Kotlin 소스',
    language: 'kotlin',
    content: alertSampleLoggerKt,
    summary: '온디바이스 비공개 표본 로거 (30일 보존·JSON 내보내기·50건 제안 전용)',
  },
  {
    path: 'app/src/main/java/com/quickcall/manager/alert/OrderDeepLearningEngine.kt',
    category: 'Kotlin 소스',
    language: 'kotlin',
    content: orderDeepLearningEngineKt,
    summary: '온디바이스 퀵오더 자동 캡처 · MediaStore 갤러리 저장 & 16→12→8→1 MLP 딥러닝·JSON/CSV 분석 엔진',
  },
  {
    path: 'app/src/main/java/com/quickcall/manager/alert/QuickCallNotificationListenerService.kt',
    category: 'Kotlin 소스',
    language: 'kotlin',
    content: quickCallNotificationListenerKt,
    summary: '화면 꺼짐(AOD/잠금화면) 퀵 오더 푸시 알림 실시간 감지 및 수락 액션 연동 서비스',
  },
  {
    path: 'app/src/main/java/com/quickcall/manager/alert/ScreenOffOrderBridge.kt',
    category: 'Kotlin 소스',
    language: 'kotlin',
    content: screenOffOrderBridgeKt,
    summary: '화면 꺼짐 알림 중복 억제·풀스크린 웨이크업 인텐트 및 잠금해제 60초 자동터치 연동 브리지',
  },
  {
    path: 'app/src/main/java/com/quickcall/manager/ScreenOffAlertActivity.kt',
    category: 'Kotlin 소스',
    language: 'kotlin',
    content: screenOffAlertActivityKt,
    summary: '잠금화면/AOD 전용 전술 HUD 화면 깨우기 액티비티 및 즉시 수락/앱 열기 제어',
  },
  {
    path: 'app/src/main/java/com/quickcall/manager/updater/ApkUpdater.kt',
    category: 'Kotlin 소스',
    language: 'kotlin',
    content: apkUpdaterKt,
    summary: 'HTTPS 전용 인앱 최신 APK 확인·다운로드·SHA-256 검증·FileProvider 설치 업데이터',
  },
  {
    path: 'app/src/main/java/com/quickcall/manager/model/QuickCallState.kt',
    category: 'Kotlin 소스',
    language: 'kotlin',
    content: quickCallStateKt,
    summary: '앱 상태 모델 및 실시간 감지 로그 저장소',
  },
  {
    path: 'app/src/main/AndroidManifest.xml',
    category: 'XML 리소스',
    language: 'xml',
    content: androidManifest,
    summary: '포그라운드 서비스(mediaProjection), 접근성 서비스, Z 폴드5 configChanges 선언',
  },
  {
    path: 'app/src/main/res/layout/activity_main.xml',
    category: 'XML 리소스',
    language: 'xml',
    content: activityMainXml,
    summary: '메인 화면 한국어 UI 레이아웃(시작/일시정지/정지, 6개 검색어, 확인 클릭, 로그)',
  },
  {
    path: 'app/src/main/res/layout/overlay_confirm_banner.xml',
    category: 'XML 리소스',
    language: 'xml',
    content: overlayBannerXml,
    summary: '다른 앱 위 사용자 확인 클릭 배너 레이아웃(선택 권한)',
  },
  {
    path: 'app/src/main/res/layout/activity_screen_off_alert.xml',
    category: 'XML 리소스',
    language: 'xml',
    content: activityScreenOffAlertXml,
    summary: '화면 꺼짐(AOD/잠금화면) 전술 HUD 알림 액티비티 레이아웃',
  },
  {
    path: 'app/src/main/res/xml/accessibility_service_config.xml',
    category: 'XML 리소스',
    language: 'xml',
    content: accessibilityConfig,
    summary: '접근성 제스처 및 창 내용 확인 설정',
  },
  {
    path: 'app/src/main/res/xml/file_paths.xml',
    category: 'XML 리소스',
    language: 'xml',
    content: filePathsXml,
    summary: '인앱 APK 설치용 FileProvider 캐시 경로 선언',
  },
  {
    path: 'app/src/main/res/values/strings.xml',
    category: 'XML 리소스',
    language: 'xml',
    content: stringsXml,
    summary: '한국어 앱 문자열 및 접근성 서비스 설명',
  },
  {
    path: 'app/src/main/res/values/colors.xml',
    category: 'XML 리소스',
    language: 'xml',
    content: colorsXml,
    summary: 'UI 색상 토큰 정의',
  },
  {
    path: 'app/src/main/res/values/themes.xml',
    category: 'XML 리소스',
    language: 'xml',
    content: themesXml,
    summary: 'Material 3 앱 테마 및 Fold5 버튼/카드 공통 스타일',
  },
  {
    path: 'app/src/main/res/drawable/bg_input_box.xml',
    category: 'XML 리소스',
    language: 'xml',
    content: bgInputBoxXml,
    summary: '둥근 모서리 입력창 배경 드로어블',
  },
  {
    path: 'app/src/main/res/drawable/bg_version_badge.xml',
    category: 'XML 리소스',
    language: 'xml',
    content: bgVersionBadgeXml,
    summary: '다크 헤더 버전 배지 배경 드로어블',
  },
  {
    path: 'app/src/main/res/drawable/bg_info_box.xml',
    category: 'XML 리소스',
    language: 'xml',
    content: bgInfoBoxXml,
    summary: '다크 전술 HUD 설정 그룹 박스 배경 드로어블',
  },
  {
    path: 'app/src/main/res/drawable/bg_crimson_box.xml',
    category: 'XML 리소스',
    language: 'xml',
    content: bgCrimsonBoxXml,
    summary: '크림슨 긴급 경보 HUD 섹션 배경 드로어블',
  },
  {
    path: 'app/src/main/res/drawable/bg_cyan_box.xml',
    category: 'XML 리소스',
    language: 'xml',
    content: bgCyanBoxXml,
    summary: '시안 딥러닝·전술 HUD 섹션 배경 드로어블',
  },
  {
    path: 'app/src/main/res/drawable/bg_kpi_tile.xml',
    category: 'XML 리소스',
    language: 'xml',
    content: bgKpiTileXml,
    summary: '4-KPI 대시보드 및 서브탭 바 타일 배경 드로어블',
  },
  {
    path: 'app/src/main/res/drawable/bg_led_showcase.xml',
    category: 'XML 리소스',
    language: 'xml',
    content: bgLedShowcaseXml,
    summary: '실시간 8모듈 광학 LED 바 쇼케이스 배경 드로어블',
  },
  {
    path: 'app/build.gradle.kts',
    category: 'Gradle 설정',
    language: 'gradle',
    content: appBuildGradle,
    summary: '앱 모듈 빌드 설정(minSdk 28, targetSdk 35, ML Kit Korean OCR, WindowManager)',
  },
  {
    path: 'build.gradle.kts',
    category: 'Gradle 설정',
    language: 'gradle',
    content: rootBuildGradle,
    summary: '루트 Gradle 플러그인 버전(AGP 8.5.2, Kotlin 1.9.24)',
  },
  {
    path: 'settings.gradle.kts',
    category: 'Gradle 설정',
    language: 'gradle',
    content: settingsGradle,
    summary: '저장소 및 모듈 구성',
  },
  {
    path: 'gradle.properties',
    category: 'Gradle 설정',
    language: 'properties',
    content: gradleProperties,
    summary: 'Gradle JVM 및 AndroidX 속성',
  },
  {
    path: 'gradle/wrapper/gradle-wrapper.properties',
    category: 'Gradle 설정',
    language: 'properties',
    content: gradleWrapperProps,
    summary: 'Gradle 8.7 래퍼 배포 설정',
  },
  {
    path: 'app/proguard-rules.pro',
    category: 'Gradle 설정',
    language: 'properties',
    content: proguardRules,
    summary: 'ML Kit 난독화 예외 규칙',
  },
  {
    path: 'app/src/test/java/com/quickcall/manager/KeywordMatcherTest.kt',
    category: '테스트 및 문서',
    language: 'kotlin',
    content: keywordMatcherTestKt,
    summary: '6개 검색어 매칭 및 중복 알림 방지 단위 테스트',
  },
  {
    path: 'app/src/test/java/com/quickcall/manager/AlertFilterGateTest.kt',
    category: '테스트 및 문서',
    language: 'kotlin',
    content: alertFilterGateTestKt,
    summary: '알림 필터 기능명세 v1.0 16개 수용 시나리오 및 사이버펑크 5-bar 미터 JUnit 테스트',
  },
  {
    path: 'app/src/test/java/com/quickcall/manager/alert/OrderDeepLearningEngineTest.kt',
    category: '테스트 및 문서',
    language: 'kotlin',
    content: orderDeepLearningEngineTestKt,
    summary: '온디바이스 딥러닝 엔진 16차원 특징·온라인 학습·재알림 억제 JUnit 테스트',
  },
  {
    path: 'app/src/test/java/com/quickcall/manager/updater/ApkUpdaterTest.kt',
    category: '테스트 및 문서',
    language: 'kotlin',
    content: apkUpdaterTestKt,
    summary: '인앱 APK 업데이터 URL 파싱·버전 비교·파일명 검증 JUnit 테스트',
  },
  {
    path: 'README_BUILD_INSTALL_KO.md',
    category: '테스트 및 문서',
    language: 'markdown',
    content: readmeGuide,
    summary: 'Android Studio APK 빌드 및 갤럭시 Z 폴드5 설치·권한 설명서',
  },
  {
    path: 'GALAXY_Z_FOLD5_TEST_CHECKLIST.md',
    category: '테스트 및 문서',
    language: 'markdown',
    content: fold5Checklist,
    summary: '실기기 검증을 위한 갤럭시 Z 폴드5 테스트 체크리스트',
  },
  {
    path: '.github/workflows/build-apk.yml',
    category: 'Gradle 설정',
    language: 'properties',
    content: githubBuildApk,
    summary: 'Android Studio 없이 GitHub Actions에서 app-debug.apk 자동 빌드 워크플로우',
  },
];
