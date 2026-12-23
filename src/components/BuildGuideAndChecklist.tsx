import { useEffect, useState } from 'react';
import { AlertTriangle, CheckSquare, Download, RotateCcw, Square } from 'lucide-react';
import {
  APP_VERSION,
  VERSION_CHANGELOG_INLINE,
  ZIP_LATEST_FILENAME,
} from '../data/appVersion';

interface BuildGuideProps {
  mode: 'build' | 'checklist';
  onDownloadZip: () => Promise<void>;
  onDownloadApk: () => Promise<void>;
  isDownloading: boolean;
  apkAvailable?: boolean;
}

interface ChecklistItem {
  id: string;
  group: string;
  text: string;
}

const FOLD5_CHECKLIST: ChecklistItem[] = [
  { id: 'kw-1', group: '퀵 유형 배지 및 크기 인식', text: "[퀵] 단독 배지, [퀵] 옆 초소형·소형·중형, [퀵][중형][일반] 등이 '일반 퀵'으로 정확히 판별되는지 확인" },
  { id: 'kw-2', group: '퀵 유형 배지 및 크기 인식', text: "[퀵] 옆 또는 단독 배지(예약·급송·반나절·제휴·비즈, 급송·예약, 반나절·비즈) 및 '초소형'·'소형'·'중형' 인식 확인" },
  { id: 'kw-3', group: '단가(최종 수익) 판별', text: '유의사항(예: 퀵비 15000원)을 제외하고 수락 단가·최종 수익(6,000원 이상)으로 판별하며, 단독 착불도 정상 인식' },
  { id: 'kw-4', group: '단가(최종 수익) 판별', text: '4,374P, 4,197P 등 6,000원 미만 오더 중 수락 버튼이 있는 퀵 건은 소액 퀵 수락 알람(청록 배너+TTS)이 울리고, 상세보기·단거리는 제외되는지 확인' },
  { id: 'btn-1', group: '수락 버튼 및 상세보기 차단', text: "홈 화면 플로팅 카드의 '4,000 P / 상세보기' 청록색 박스 등 상세보기는 절대 터치하지 않음" },
  { id: 'btn-2', group: '수동·자동 수락 및 비수락 화면', text: "'픽업 완료하기', '배송 완료하기', '길안내' 화면에서 수락 버튼으로 착각하지 않음" },
  { id: 'btn-3', group: '수락 버튼 및 상세보기 차단', text: "'오더 유형 안내(확인)', '확인했어요' 안내 팝업이 가린 상태에서 클릭 차단 작동" },
  { id: 'btn-4', group: '수락 버튼 및 상세보기 차단', text: "앱 밖(내비/웹/홈)에서 플로팅 오더카드가 화면 상단~하단(4%~98%) 어디에 떠 있어도 금액+수락 박스만 정확히 인식" },
  { id: 'clk-1', group: '수동 확인 클릭 & 자동 수락 터치', text: '자동 터치 스위치를 꺼둔 상태에서는 기존처럼 알림만 울리고 사용자 확인 버튼 누르기 전까지 터치하지 않음' },
  { id: 'clk-2', group: '수동 확인 클릭 & 자동 수락 터치', text: "화면 공유 없이도 접근성으로 청록색 '수락' 박스가 사라질 때까지(건당 최대 15회 엄격 제한) 터치하며, 검정색 원과 상단 미니 작동창 표시 확인" },
  { id: 'clk-3', group: '수동 확인 클릭 & 자동 수락 터치', text: "긴급알람(빨간배너)·확인알람(파란배너)·소액알람(청록배너)이 비퀵(도보·대리)과 같은 화면 반복 울림을 차단하고, 화면 꺼짐 팝업에도 반응하는지 확인" },
  { id: 'fold-1', group: '갤럭시 Z 폴드5 최적화', text: '접은 화면(커버 23.1:9)에서 OCR 및 플로팅 오더카드 좌표 정확도 확인' },
  { id: 'fold-2', group: '갤럭시 Z 폴드5 최적화', text: '펼친 화면(메인 21.6:18, 하단 태스크바 포함)에서 버튼 좌표 정확도 확인' },
  { id: 'fold-3', group: '갤럭시 Z 폴드5 최적화', text: 'OCR 실행 중 접기 ↔ 펼치기, 가로/세로 회전 시 VirtualDisplay 자동 재조정 확인' },
  { id: 'fold-4', group: '갤럭시 Z 폴드5 최적화', text: '배터리 최적화 제외 설정 후 백그라운드 포그라운드 서비스 유지 확인' },
];

const STORAGE_KEY = 'quickcall_fold5_checklist_v2';

export function BuildGuideAndChecklist({
  mode,
  onDownloadZip,
  onDownloadApk,
  isDownloading,
  apkAvailable = false,
}: BuildGuideProps) {
  const [checkedIds, setCheckedIds] = useState<Record<string, boolean>>(() => {
    try {
      const saved = localStorage.getItem(STORAGE_KEY);
      return saved ? (JSON.parse(saved) as Record<string, boolean>) : {};
    } catch {
      return {};
    }
  });

  useEffect(() => {
    try {
      localStorage.setItem(STORAGE_KEY, JSON.stringify(checkedIds));
    } catch {
      // localStorage 사용 불가 시 무시
    }
  }, [checkedIds]);

  const toggleItem = (id: string) => {
    setCheckedIds((prev) => ({ ...prev, [id]: !prev[id] }));
  };

  const completedCount = FOLD5_CHECKLIST.filter((item) => checkedIds[item.id]).length;

  if (mode === 'build') {
    return (
      <div className="space-y-6 max-w-4xl">
        <div className="bg-white border border-slate-200 rounded-xl p-6 space-y-4">
          <div className="flex flex-col sm:flex-row sm:items-center sm:justify-between gap-3 pb-4 border-b border-slate-100">
            <div>
              <div className="flex flex-wrap items-center gap-2">
                <h2 className="text-lg font-bold text-slate-900">프로젝트 ZIP 다운로드 및 APK 빌드 안내</h2>
                <span className="px-1.5 py-0.5 rounded bg-blue-100 text-blue-800 text-[11px] font-mono font-bold">
                  v{APP_VERSION}
                </span>
                <span className="px-2 py-0.5 rounded bg-emerald-50 border border-emerald-200 text-emerald-900 text-[11px] font-medium">
                  {VERSION_CHANGELOG_INLINE}
                </span>
              </div>
              <p className="text-xs text-slate-500 mt-1">
                {apkAvailable
                  ? `v${APP_VERSION} 최신 Kotlin 수정본이 모두 담긴 소스 ZIP(${ZIP_LATEST_FILENAME})을 내려받아 Android Studio 또는 GitHub Actions로 실제 v${APP_VERSION} APK를 빌드할 수 있습니다. (즉시 내려받는 프리빌드 APK는 구버전 v1.7.0 바이너리입니다.)`
                  : `v${APP_VERSION} 최신 수정본이 반영된 Android Studio 소스 ZIP(${ZIP_LATEST_FILENAME})을 내려받아 Android Studio 또는 GitHub Actions로 APK를 빌드할 수 있습니다.`}
              </p>
            </div>
            <div className="flex flex-wrap items-center gap-2 shrink-0">
              <button
                type="button"
                onClick={onDownloadZip}
                disabled={isDownloading}
                className="flex items-center justify-center gap-2 px-4 py-2.5 rounded-lg bg-blue-700 text-white text-xs font-semibold hover:bg-blue-800 disabled:opacity-50 whitespace-nowrap shrink-0 min-h-[40px]"
              >
                <Download className="w-4 h-4" />
                {isDownloading ? 'ZIP 생성 중...' : `v${APP_VERSION} 최신 소스 ZIP 다운로드`}
              </button>
              {apkAvailable && (
                <button
                  type="button"
                  onClick={onDownloadApk}
                  className="flex items-center justify-center gap-2 px-4 py-2.5 rounded-lg border border-slate-300 bg-white text-slate-800 text-xs font-semibold hover:bg-slate-50 whitespace-nowrap shrink-0 min-h-[40px]"
                >
                  <Download className="w-4 h-4" />
                  구버전 v1.7.0 프리빌드 APK
                </button>
              )}
            </div>
          </div>

          <div className="space-y-5 text-sm text-slate-700 leading-relaxed">
            <section className="space-y-2">
              <h3 className="font-bold text-slate-900">1. 실제 v{APP_VERSION} APK 파일 생성 절차</h3>
              <ol className="list-decimal pl-5 space-y-1.5">
                <li>상단의 <strong>v{APP_VERSION} 최신 소스 ZIP 다운로드</strong>를 눌러 <code className="font-mono text-xs bg-slate-100 px-1.5 py-0.5 rounded">{ZIP_LATEST_FILENAME}</code> 압축을 해제합니다. (즉시 다운로드 APK는 구버전 v1.7.0 바이너리이므로 실제 v{APP_VERSION} 기능을 휴대폰에 설치하려면 소스 ZIP 빌드가 필요합니다.)</li>
                <li><strong>Android Studio (Ladybug 2024.2 이상)</strong> 에서 <strong>Open</strong>을 선택해 압축 해제한 폴더를 엽니다.</li>
                <li>Gradle Sync가 완료되면 상단 메뉴 <strong>Build &gt; Build Bundle(s) / APK(s) &gt; Build APK(s)</strong> 를 실행합니다.</li>
                <li>생성된 <code className="font-mono text-xs bg-slate-100 px-1.5 py-0.5 rounded">app/build/outputs/apk/debug/app-debug.apk</code> 파일을 갤럭시 Z 폴드5로 전송해 설치하면 앱 정보에서 <strong>버전 {APP_VERSION}</strong>으로 표시됩니다.</li>
              </ol>
              <div className="mt-3 rounded-lg border border-slate-200 bg-slate-50 p-3 text-xs text-slate-700">
                <strong>PC·ZIP 해제 없이 휴대폰에서 바로 APK 받기 (GitHub Release 자동 빌드):</strong> ZIP을 압축 해제한 폴더를 GitHub 새 저장소에 업로드하면 포함된 <code className="font-mono bg-white px-1 py-0.5 rounded border border-slate-200">.github/workflows/build-apk.yml</code>이 자동 실행되어 <strong>Releases</strong>에 순수 <code className="font-mono bg-white px-1 py-0.5 rounded border border-slate-200">QuickCallManager-v{APP_VERSION}-debug.apk</code>와 <code className="font-mono bg-white px-1 py-0.5 rounded border border-slate-200">latest.json</code>을 직접 첨부합니다. 이후 앱 내 <strong>최신 APK 인앱 업데이트</strong> 카드에 저장소(<code className="font-mono bg-white px-1 py-0.5 rounded border border-slate-200">owner/repo</code>)를 입력하면 휴대폰 앱 안에서 최신 빌드를 바로 확인·다운로드·설치할 수 있습니다.
              </div>
            </section>

            <section className="space-y-2 pt-3 border-t border-slate-100">
              <h3 className="font-bold text-slate-900">2. 갤럭시 Z 폴드5 필수 권한 및 One UI 설정</h3>
              <ul className="list-disc pl-5 space-y-1.5">
                <li><strong>제한된 설정 허용 (Android 13 이상)</strong>: APK를 직접 설치한 경우, <em>설정 &gt; 애플리케이션 &gt; 퀵콜 매니저 &gt; 우측 상단 ⋮ &gt; 제한된 설정 허용</em>을 먼저 눌러야 접근성 서비스를 켤 수 있습니다.</li>
                <li><strong>접근성 서비스</strong>: <em>설정 &gt; 접근성 &gt; 설치된 앱 &gt; 퀵콜 매니저 클릭 보조</em>를 활성화합니다.</li>
                <li><strong>화면 공유 없이 자동 터치 및 앱별 선택</strong>: 접근성 서비스가 켜지면 자동 터치가 바로 활성화되며, 앱 내 <strong>앱별로 고르기</strong> 버튼으로 카카오 T 픽커 등 원하는 앱에서만 작동하도록 지정할 수 있습니다.</li>
                <li><strong>배터리 최적화 제외</strong>: 삼성 One UI 백그라운드 절전으로 서비스가 종료되지 않도록 앱 내 <strong>배터리 최적화</strong> 버튼에서 <em>제한 없음</em>을 선택합니다.</li>
              </ul>
            </section>

            <section className="space-y-2 pt-3 border-t border-slate-100">
              <h3 className="font-bold text-slate-900">3. 긴급알람(빨간배너) · 확인알람(파란배너) · 화면 공유(OCR) 동작 원칙</h3>
              <p>
                진짜 &apos;퀵&apos; 배지와 선택한 유형·크기·최소 단가(6,000원 이상 포함 3가지 이상)를 모두 충족하면 <strong>빨간색 [긴급알람] 배너 + 사이렌</strong>이 울리며, 자동 수락 터치 ON 시 건당 <strong>최대 15회 제한</strong> 내에서 &apos;수락&apos;이 사라질 때까지 터치합니다. &apos;단거리&apos;·단독 &apos;퀵&apos;·비퀵(도보·대리·화물)을 제외한 2가지 이상 검색어·금액 조합이 보이면 <strong>파란색 [확인알람] 배너</strong>에 인식 검색어를 띄우며, 화면 꺼짐 중 퀵 팝업 수신 시에도 화면을 깨워 알림을 울립니다. <strong>화면 공유(OCR)</strong>를 함께 켜면 접근성만으로 읽히지 않는 이미지형 카드·지도 오버레이까지 픽셀 단위로 실시간 판독합니다.
              </p>
            </section>
          </div>
        </div>
      </div>
    );
  }

  return (
    <div className="space-y-4 max-w-4xl">
      <div className="rounded-xl border border-amber-300 bg-amber-50/70 px-4 py-3 text-sm text-amber-950 flex items-start gap-2.5">
        <AlertTriangle className="w-4 h-4 text-amber-700 shrink-0 mt-0.5" />
        <div>
          <strong>실기기 검증 상태 고지:</strong> 아래 체크리스트는 Android Kotlin 소스 구현이 완료된 항목들이며, <strong>실제 삼성 갤럭시 Z 폴드5 실기기에서의 동작은 아직 검증되지 않았습니다.</strong> APK를 빌드해 설치한 뒤 직접 테스트하며 항목을 체크하세요.
        </div>
      </div>

      <div className="bg-white border border-slate-200 rounded-xl p-5 space-y-4">
        <div className="flex items-center justify-between pb-3 border-b border-slate-100">
          <div>
            <h2 className="text-base font-bold text-slate-900">갤럭시 Z 폴드5 실기기 테스트 체크리스트</h2>
            <p className="text-xs text-slate-500 font-mono tabular-nums mt-0.5">
              직접 확인 완료: {completedCount} / {FOLD5_CHECKLIST.length}
            </p>
          </div>
          <button
            type="button"
            onClick={() => setCheckedIds({})}
            className="flex items-center gap-1.5 px-3 py-1.5 rounded-lg border border-slate-200 text-xs font-medium text-slate-700 hover:bg-slate-50 min-h-[36px]"
          >
            <RotateCcw className="w-3.5 h-3.5" />
            체크 초기화
          </button>
        </div>

        <div className="divide-y divide-slate-100">
          {FOLD5_CHECKLIST.map((item) => {
            const checked = Boolean(checkedIds[item.id]);
            return (
              <button
                key={item.id}
                type="button"
                onClick={() => toggleItem(item.id)}
                className="w-full text-left py-3 px-2 flex items-start gap-3 hover:bg-slate-50 rounded-lg transition-colors"
              >
                {checked ? (
                  <CheckSquare className="w-4 h-4 text-emerald-700 shrink-0 mt-0.5" />
                ) : (
                  <Square className="w-4 h-4 text-slate-400 shrink-0 mt-0.5" />
                )}
                <div className="space-y-0.5">
                  <div className="text-[11px] font-semibold text-slate-500">{item.group}</div>
                  <div className={`text-sm ${checked ? 'line-through text-slate-400' : 'text-slate-900'}`}>
                    {item.text}
                  </div>
                </div>
              </button>
            );
          })}
        </div>
      </div>
    </div>
  );
}
