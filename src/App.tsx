/**
 * @license
 * SPDX-License-Identifier: Apache-2.0
 */

import { useCallback, useEffect, useRef, useState } from 'react';
import { CheckCircle2, Download, FileText, Loader2 } from 'lucide-react';
import { BuildGuideAndChecklist } from './components/BuildGuideAndChecklist';
import { Fold5Simulator } from './components/Fold5Simulator';
import { ProjectSourceExplorer } from './components/ProjectSourceExplorer';
import {
  ApkDownloadProgress,
  ApkMeta,
  downloadApkChunked,
  fetchApkMeta,
  getApkReleaseKey,
  hasDownloadedApkRelease,
  saveCachedApkNow,
} from './utils/apkDownloader';
import { downloadAndroidProjectZip } from './utils/zipExporter';
import {
  APP_VERSION,
  VERSION_CHANGELOG_INLINE,
  VERSION_HISTORY,
} from './data/appVersion';

type ActiveTab = 'simulator' | 'source' | 'build' | 'checklist';

const NAV_ITEMS: Array<{ id: ActiveTab; label: string }> = [
  { id: 'simulator', label: '실시간 시뮬레이터' },
  { id: 'source', label: 'Android Kotlin 소스' },
  { id: 'build', label: '빌드 및 설치 안내' },
  { id: 'checklist', label: 'Z 폴드5 테스트' },
];

export default function App() {
  const [activeTab, setActiveTab] = useState<ActiveTab>('simulator');
  const [isDownloadingZip, setIsDownloadingZip] = useState<boolean>(false);
  const [downloadError, setDownloadError] = useState<string | null>(null);

  const [apkStatus, setApkStatus] = useState<'idle' | 'downloading' | 'ready' | 'error'>('idle');
  const [apkAvailableOnServer, setApkAvailableOnServer] = useState<boolean>(true);
  const [apkMeta, setApkMeta] = useState<ApkMeta | null>(null);
  const [apkProgress, setApkProgress] = useState<ApkDownloadProgress | null>(null);
  const [apkError, setApkError] = useState<string | null>(null);
  const [isNewReleaseAutoTriggered, setIsNewReleaseAutoTriggered] = useState<boolean>(false);
  const [showChangelogHistory, setShowChangelogHistory] = useState<boolean>(false);
  const autoStartedRef = useRef<boolean>(false);

  const handleDownloadApk = useCallback(async (prefetchedMeta?: ApkMeta) => {
    setApkError(null);
    const validMeta =
      prefetchedMeta &&
      typeof prefetchedMeta.filename === 'string' &&
      typeof prefetchedMeta.sizeBytes === 'number'
        ? prefetchedMeta
        : undefined;
    const expectedKey = validMeta ? getApkReleaseKey(validMeta) : undefined;
    if (saveCachedApkNow(expectedKey)) {
      setApkAvailableOnServer(true);
      setApkStatus('ready');
      return;
    }

    setApkStatus('downloading');
    try {
      const result = await downloadApkChunked((progress) => {
        setApkProgress(progress);
      }, validMeta);
      setApkMeta(result.meta);
      setApkAvailableOnServer(true);
      setApkStatus('ready');
    } catch (err) {
      setApkStatus('error');
      setApkError(err instanceof Error ? err.message : 'APK 다운로드 중 오류가 발생했습니다.');
    }
  }, []);

  // 페이지 진입 시 서버 프리빌드 APK 버전 확인 (프리빌드 바이너리가 소스 v1.8.2와 일치할 때만 자동 다운로드)
  useEffect(() => {
    if (autoStartedRef.current) return;
    autoStartedRef.current = true;
    let active = true;
    (async () => {
      try {
        const meta = await fetchApkMeta();
        if (!active) return;
        setApkMeta(meta);
        if (meta.available === false) {
          setApkAvailableOnServer(false);
          return;
        }
        setApkAvailableOnServer(true);
        const binaryVersion = meta.prebuiltBinaryVersion || meta.versionName || '1.7.0';
        if (binaryVersion === APP_VERSION) {
          if (!hasDownloadedApkRelease(meta)) {
            setIsNewReleaseAutoTriggered(true);
          }
          await handleDownloadApk(meta);
        }
      } catch {
        setApkAvailableOnServer(false);
      }
    })();
    return () => {
      active = false;
    };
  }, [handleDownloadApk]);

  const handleDownloadZip = async () => {
    setIsDownloadingZip(true);
    setDownloadError(null);
    try {
      await downloadAndroidProjectZip();
    } catch (err) {
      setDownloadError(err instanceof Error ? err.message : 'ZIP 생성 중 오류가 발생했습니다.');
    } finally {
      setIsDownloadingZip(false);
    }
  };

  const activeVersion = APP_VERSION;
  const prebuiltVersion = apkMeta?.prebuiltBinaryVersion || apkMeta?.versionName || '1.7.0';
  const isPrebuiltOutdated = prebuiltVersion !== APP_VERSION;
  const activeChangelog = VERSION_CHANGELOG_INLINE;
  const activeApkFilename = apkMeta?.filename || `QuickCallManager-v${prebuiltVersion}-prebuilt-debug.apk`;
  const loadedMb = apkProgress ? (apkProgress.loadedBytes / (1024 * 1024)).toFixed(1) : '0.0';
  const totalBytes = apkProgress?.totalBytes || apkMeta?.sizeBytes || 28984205;
  const totalMb = (totalBytes / (1024 * 1024)).toFixed(1);

  return (
    <div className="min-h-screen bg-slate-50 text-slate-900 flex flex-col">
      {/* 3-Zone Top Bar Contract */}
      <header className="sticky top-0 z-30 bg-white border-b border-slate-200">
        <div className="max-w-7xl mx-auto px-4 sm:px-6 h-16 flex items-center justify-between gap-8">
          {/* Zone 1: Single-line Brand Wordmark + Version */}
          <a
            href="#top"
            onClick={(e) => {
              e.preventDefault();
              setActiveTab('simulator');
            }}
            className="flex items-center gap-2 text-lg font-bold tracking-tight text-slate-900 whitespace-nowrap shrink-0"
          >
            <span>퀵콜 매니저</span>
            <span className="px-1.5 py-0.5 rounded bg-blue-50 border border-blue-200 text-blue-800 text-[11px] font-mono font-bold">
              v{activeVersion}
            </span>
          </a>

          {/* Zone 2: 4 Single-line Navigation Links */}
          <nav className="hidden md:flex items-center gap-6" aria-label="주요 메뉴">
            {NAV_ITEMS.map((item) => {
              const isActive = activeTab === item.id;
              return (
                <button
                  key={item.id}
                  type="button"
                  onClick={() => setActiveTab(item.id)}
                  className={`py-2 text-sm font-medium border-b-2 transition-colors whitespace-nowrap shrink-0 ${
                    isActive
                      ? 'border-blue-700 text-slate-900 font-semibold'
                      : 'border-transparent text-slate-600 hover:text-slate-900'
                  }`}
                >
                  {item.label}
                </button>
              );
            })}
          </nav>

          {/* Zone 3: 1 Primary CTA */}
          {isPrebuiltOutdated ? (
            <button
              type="button"
              onClick={() => void handleDownloadZip()}
              disabled={isDownloadingZip}
              className="flex items-center gap-2 px-4 py-2 text-xs font-semibold text-white bg-blue-700 rounded-lg hover:bg-blue-800 disabled:opacity-50 transition-colors whitespace-nowrap shrink-0 min-h-[40px]"
            >
              {isDownloadingZip ? (
                <Loader2 className="w-3.5 h-3.5 animate-spin" />
              ) : (
                <Download className="w-3.5 h-3.5" />
              )}
              {isDownloadingZip ? '소스 ZIP 생성 중...' : `v${activeVersion} 소스 ZIP 받기`}
            </button>
          ) : (
            <button
              type="button"
              onClick={() => void handleDownloadApk()}
              className="flex items-center gap-2 px-4 py-2 text-xs font-semibold text-white bg-blue-700 rounded-lg hover:bg-blue-800 transition-colors whitespace-nowrap shrink-0 min-h-[40px]"
            >
              {apkStatus === 'downloading' ? (
                <Loader2 className="w-3.5 h-3.5 animate-spin" />
              ) : (
                <Download className="w-3.5 h-3.5" />
              )}
              {apkStatus === 'downloading'
                ? `APK 받는 중 ${apkProgress?.percent ?? 0}%`
                : apkStatus === 'ready'
                  ? `v${activeVersion} APK 다시 저장`
                  : `v${activeVersion} APK 다운로드`}
            </button>
          )}
        </div>

        {/* Mobile navigation strip */}
        <nav
          className="md:hidden border-t border-slate-100 px-4 flex items-center gap-4 overflow-x-auto"
          aria-label="모바일 메뉴"
        >
          {NAV_ITEMS.map((item) => {
            const isActive = activeTab === item.id;
            return (
              <button
                key={item.id}
                type="button"
                onClick={() => setActiveTab(item.id)}
                className={`py-2.5 text-xs font-medium border-b-2 whitespace-nowrap shrink-0 ${
                  isActive
                    ? 'border-blue-700 text-slate-900 font-semibold'
                    : 'border-transparent text-slate-600'
                }`}
              >
                {item.label}
              </button>
            );
          })}
        </nav>
      </header>

      <main className="flex-1 max-w-7xl w-full mx-auto px-4 sm:px-6 py-6 space-y-6">
        <div className="space-y-1.5">
          <div className="flex flex-wrap items-center gap-2">
            <h1 className="text-2xl sm:text-3xl font-bold tracking-tight text-slate-900 text-balance">
              삼성 갤럭시 Z 폴드5 전용 퀵콜 매니저
            </h1>
            <span className="px-2 py-0.5 rounded-md bg-blue-700 text-white text-xs font-mono font-bold">
              v{activeVersion}
            </span>
            <span className="px-2.5 py-0.5 rounded-md bg-emerald-50 border border-emerald-200 text-emerald-900 text-xs font-semibold">
              {activeChangelog}
            </span>
          </div>
          <p className="text-sm text-slate-600">
            카카오 T 픽커 퀵 유형(일반 퀵·예약·급송·반나절·제휴·비즈)·물품 크기·단가(6,000원 이상 긴급 / 6,000원 미만 소액 수락 알람) 실시간 감지 및 플로팅 오더카드 자동 터치(상세보기 제외) Android Kotlin 앱
          </p>
        </div>

        {/* 최신 소스 ZIP 및 프리빌드 APK 상태 패널 */}
        <div className="bg-white border border-slate-200 rounded-xl p-4 space-y-3">
          {isPrebuiltOutdated && (
            <div className="rounded-lg border border-amber-300 bg-amber-50 px-3.5 py-2.5 text-xs text-amber-950 leading-relaxed">
              <strong>실제 휴대폰 설치 버전 안내 (중요):</strong> 서버에 내장된 즉시 다운로드 APK(<code className="font-mono bg-white/80 px-1 py-0.5 rounded">{activeApkFilename}</code>)는 <strong>구버전 v{prebuiltVersion}</strong> 바이너리입니다. 이 웹 실행 환경에는 Android SDK·Gradle이 없어 서버에서 <code className="font-mono bg-white/80 px-1 py-0.5 rounded">v{APP_VERSION}</code> APK를 직접 컴파일할 수 없습니다. <strong>[v{APP_VERSION} 최신 소스 ZIP]</strong>을 GitHub에 올리면 <strong>GitHub Release</strong>에 압축 없는 순수 <code className="font-mono bg-white/80 px-1 py-0.5 rounded">.apk</code>가 자동 배포되며, 앱 안의 <strong>최신 APK 인앱 업데이트</strong>로 클릭 한 번에 바로 내려받아 설치할 수 있습니다.
            </div>
          )}

          <div className="flex flex-col sm:flex-row sm:items-center sm:justify-between gap-3">
            <div className="space-y-1">
              <div className="flex flex-wrap items-center gap-2 text-sm font-bold text-slate-900">
                {apkStatus === 'ready' && (
                  <CheckCircle2 className="w-4 h-4 text-emerald-700 shrink-0" />
                )}
                {apkStatus === 'downloading' && <Loader2 className="w-4 h-4 text-blue-700 animate-spin shrink-0" />}
                <span>
                  {apkStatus === 'downloading'
                    ? `프리빌드 APK 다운로드 중 (${apkProgress?.percent ?? 0}% · ${loadedMb} / ${totalMb} MB)`
                    : apkStatus === 'ready'
                      ? `${activeApkFilename} 다운로드 완료`
                      : apkStatus === 'error'
                        ? 'APK 다운로드 오류'
                        : isPrebuiltOutdated
                          ? `최신 v${APP_VERSION} Kotlin 소스 ZIP 준비됨 (프리빌드 APK는 v${prebuiltVersion})`
                          : `${activeApkFilename} 다운로드 준비 완료`}
                </span>
                <span className="px-1.5 py-0.5 rounded bg-blue-100 text-blue-800 text-[11px] font-mono font-bold">
                  소스 v{activeVersion}
                </span>
                {isPrebuiltOutdated && (
                  <span className="px-1.5 py-0.5 rounded bg-amber-100 text-amber-900 text-[11px] font-mono font-bold">
                    프리빌드 APK v{prebuiltVersion}
                  </span>
                )}
                <span className="px-2 py-0.5 rounded bg-emerald-50 border border-emerald-200 text-emerald-900 text-[11px] font-medium">
                  {activeChangelog}
                </span>
                {isNewReleaseAutoTriggered && !isPrebuiltOutdated && (
                  <span className="px-1.5 py-0.5 rounded bg-amber-100 text-amber-900 text-[11px] font-semibold">
                    신규 버전 자동 감지·저장
                  </span>
                )}
              </div>
              <p className="text-xs text-slate-500">
                {isPrebuiltOutdated
                  ? `v${APP_VERSION}의 전체 Android Kotlin 소스(누락 파일 0개, 갤러리 자동 저장·5대 분류·걸러진 알림 분석·JSON/CSV 다운로드·자동터치/경보 기능 포함)는 [v${APP_VERSION} 최신 소스 ZIP]에 100% 반영되어 있으며, 구버전 프리빌드(v${prebuiltVersion}) APK는 필요 시 수동으로 받을 수 있습니다.`
                  : `갤럭시 Z 폴드5용 최신 설치 APK(${activeApkFilename})를 내려받을 수 있습니다.`}
              </p>
            </div>

            <div className="flex flex-wrap items-center gap-2 shrink-0">
              <button
                type="button"
                onClick={() => void handleDownloadZip()}
                disabled={isDownloadingZip}
                className="flex items-center gap-1.5 px-4 py-2 rounded-lg bg-blue-700 text-white text-xs font-semibold hover:bg-blue-800 disabled:opacity-50 transition-colors whitespace-nowrap min-h-[40px]"
              >
                <Download className="w-3.5 h-3.5" />
                {isDownloadingZip ? 'ZIP 생성 중...' : `v${APP_VERSION} 최신 소스 ZIP`}
              </button>
              <button
                type="button"
                onClick={() => void handleDownloadApk()}
                className="flex items-center gap-1.5 px-3 py-2 rounded-lg border border-slate-300 bg-white text-slate-800 text-xs font-semibold hover:bg-slate-50 transition-colors whitespace-nowrap min-h-[40px]"
              >
                <Download className="w-3.5 h-3.5" />
                {isPrebuiltOutdated
                  ? `구버전 v${prebuiltVersion} APK`
                  : apkStatus === 'ready'
                    ? 'APK 바로 저장'
                    : 'APK 다운로드'}
              </button>
              <a
                href="/api/download-apk"
                download={activeApkFilename}
                className="px-3 py-2 rounded-lg border border-slate-200 text-xs font-medium text-slate-700 hover:bg-slate-50 transition-colors whitespace-nowrap min-h-[40px] flex items-center"
              >
                APK 직접 링크
              </a>
              <button
                type="button"
                onClick={() => setShowChangelogHistory((v) => !v)}
                className="px-3 py-2 rounded-lg border border-emerald-200 bg-emerald-50 text-xs font-semibold text-emerald-900 hover:bg-emerald-100 transition-colors whitespace-nowrap min-h-[40px]"
              >
                업그레이드 기록 ({VERSION_HISTORY.length}) {showChangelogHistory ? '▴' : '▾'}
              </button>
              <a
                href="/api/download-guide-pdf"
                download="퀵콜매니저_기능_및_지침_설명서.pdf"
                className="flex items-center gap-1.5 px-3 py-2 rounded-lg border border-sky-200 bg-sky-50 text-xs font-semibold text-sky-800 hover:bg-sky-100 transition-colors whitespace-nowrap min-h-[40px]"
              >
                <FileText className="w-3.5 h-3.5 text-sky-700" />
                기능·지침 설명서 (.pdf)
              </a>
              <a
                href="/api/download-alert-sound-pdf"
                download="퀵콜_알림음_광학바_디자인_설명서.pdf"
                className="flex items-center gap-1.5 px-3 py-2 rounded-lg border border-rose-200 bg-rose-50 text-xs font-semibold text-rose-800 hover:bg-rose-100 transition-colors whitespace-nowrap min-h-[40px]"
              >
                <FileText className="w-3.5 h-3.5 text-rose-700" />
                알림음·광학바 설계서 (.pdf)
              </a>
              <a
                href="/api/download-alert-module-zip"
                download="퀵콜_긴급확인배너_알림음센터_8광학모듈.zip"
                className="flex items-center gap-1.5 px-3 py-2 rounded-lg border border-amber-200 bg-amber-50 text-xs font-semibold text-amber-900 hover:bg-amber-100 transition-colors whitespace-nowrap min-h-[40px]"
              >
                <Download className="w-3.5 h-3.5 text-amber-700" />
                긴급·알림음·광학모듈 (.zip)
              </a>
              <a
                href="/api/download-guide"
                download="퀵콜매니저_기능_및_지침_설명서.txt"
                className="flex items-center gap-1.5 px-3 py-2 rounded-lg border border-slate-200 bg-slate-50 text-xs font-medium text-slate-700 hover:bg-slate-100 transition-colors whitespace-nowrap min-h-[40px]"
              >
                <FileText className="w-3.5 h-3.5 text-slate-600" />
                설명서 (.txt)
              </a>
            </div>
          </div>

          {showChangelogHistory && (
            <div className="rounded-lg border border-slate-200 bg-slate-50 p-3 space-y-2 text-xs">
              {VERSION_HISTORY.map((entry) => (
                <div key={entry.version} className="space-y-1 pb-2 last:pb-0 border-b last:border-b-0 border-slate-200">
                  <div className="flex flex-wrap items-center gap-2">
                    <span className="px-1.5 py-0.5 rounded bg-blue-700 text-white font-mono font-bold text-[11px]">
                      v{entry.version}
                    </span>
                    <span className="text-slate-500 font-mono text-[11px]">{entry.date}</span>
                    <span className="font-semibold text-slate-900">{entry.summaryInline}</span>
                  </div>
                  <ul className="list-disc pl-5 text-slate-700 space-y-0.5">
                    {entry.changes.map((line) => (
                      <li key={line}>{line}</li>
                    ))}
                  </ul>
                </div>
              ))}
            </div>
          )}

          {apkStatus === 'downloading' && (
            <div className="w-full h-2 bg-slate-100 rounded-full overflow-hidden">
              <div
                className="h-full bg-blue-700 transition-all duration-150"
                style={{ width: `${apkProgress?.percent ?? 0}%` }}
              />
            </div>
          )}

          {apkError && (
            <div className="text-xs text-red-700 font-medium">{apkError}</div>
          )}
        </div>

        {downloadError && (
          <div className="rounded-lg border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-800">
            {downloadError}
          </div>
        )}

        {activeTab === 'simulator' && <Fold5Simulator />}
        {activeTab === 'source' && (
          <ProjectSourceExplorer onDownloadZip={handleDownloadZip} isDownloading={isDownloadingZip} />
        )}
        {activeTab === 'build' && (
          <BuildGuideAndChecklist
            mode="build"
            onDownloadZip={handleDownloadZip}
            onDownloadApk={() => handleDownloadApk()}
            isDownloading={isDownloadingZip}
            apkAvailable={apkAvailableOnServer}
          />
        )}
        {activeTab === 'checklist' && (
          <BuildGuideAndChecklist
            mode="checklist"
            onDownloadZip={handleDownloadZip}
            onDownloadApk={() => handleDownloadApk()}
            isDownloading={isDownloadingZip}
            apkAvailable={apkAvailableOnServer}
          />
        )}
      </main>
    </div>
  );
}
