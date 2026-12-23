import { useMemo, useState } from 'react';
import { Check, Copy, Download, FileCode2 } from 'lucide-react';
import { ANDROID_PROJECT_FILES, AndroidProjectFile } from '../data/androidProjectManifest';

interface ProjectSourceExplorerProps {
  onDownloadZip: () => Promise<void>;
  isDownloading: boolean;
}

const CATEGORIES: Array<AndroidProjectFile['category'] | '전체'> = [
  '전체',
  'Kotlin 소스',
  'XML 리소스',
  'Gradle 설정',
  '테스트 및 문서',
];

export function ProjectSourceExplorer({ onDownloadZip, isDownloading }: ProjectSourceExplorerProps) {
  const [category, setCategory] = useState<(typeof CATEGORIES)[number]>('전체');
  const [selectedPath, setSelectedPath] = useState<string>(ANDROID_PROJECT_FILES[0].path);
  const [copiedPath, setCopiedPath] = useState<string | null>(null);

  const filteredFiles = useMemo(() => {
    if (category === '전체') return ANDROID_PROJECT_FILES;
    return ANDROID_PROJECT_FILES.filter((f) => f.category === category);
  }, [category]);

  const activeFile = useMemo(
    () => ANDROID_PROJECT_FILES.find((f) => f.path === selectedPath) ?? filteredFiles[0] ?? ANDROID_PROJECT_FILES[0],
    [selectedPath, filteredFiles]
  );

  const handleCopy = async () => {
    try {
      await navigator.clipboard.writeText(activeFile.content);
      setCopiedPath(activeFile.path);
      setTimeout(() => setCopiedPath(null), 1500);
    } catch {
      // 클립보드 권한 제한 시 무시
    }
  };

  return (
    <div className="space-y-4">
      <div className="bg-white border border-slate-200 rounded-xl p-4 flex flex-col sm:flex-row sm:items-center sm:justify-between gap-3">
        <div>
          <h2 className="text-base font-bold text-slate-900">Android Studio Kotlin 전체 프로젝트 ({ANDROID_PROJECT_FILES.length}개 파일)</h2>
          <p className="text-xs text-slate-600 mt-0.5">
            minSdk 28 · targetSdk 35 · Kotlin 1.9.24 · ML Kit 한국어 기기 내 OCR · Jetpack WindowManager 폴드5 대응
          </p>
        </div>
        <button
          type="button"
          onClick={onDownloadZip}
          disabled={isDownloading}
          className="flex items-center justify-center gap-2 px-4 py-2.5 rounded-lg bg-blue-700 text-white text-xs font-semibold hover:bg-blue-800 disabled:opacity-50 transition-colors whitespace-nowrap shrink-0 min-h-[40px]"
        >
          <Download className="w-4 h-4" />
          {isDownloading ? 'ZIP 압축 생성 중...' : 'Android Studio ZIP 다운로드'}
        </button>
      </div>

      <div className="grid grid-cols-1 lg:grid-cols-12 gap-4 items-start">
        {/* 파일 목록 사이드바 */}
        <aside className="lg:col-span-4 bg-white border border-slate-200 rounded-xl p-3 space-y-3">
          <div className="flex flex-wrap gap-1 p-1 bg-slate-100 rounded-lg">
            {CATEGORIES.map((cat) => (
              <button
                key={cat}
                type="button"
                onClick={() => setCategory(cat)}
                className={`px-2.5 py-1.5 text-xs font-medium rounded-md transition-colors whitespace-nowrap ${
                  category === cat ? 'bg-white text-slate-900 shadow-sm' : 'text-slate-600 hover:text-slate-900'
                }`}
              >
                {cat}
              </button>
            ))}
          </div>

          <div className="divide-y divide-slate-100 max-h-[600px] overflow-y-auto">
            {filteredFiles.map((file) => {
              const isSelected = file.path === activeFile.path;
              const fileName = file.path.split('/').pop() ?? file.path;
              return (
                <button
                  key={file.path}
                  type="button"
                  onClick={() => setSelectedPath(file.path)}
                  className={`w-full text-left px-3 py-2.5 rounded-lg transition-colors ${
                    isSelected ? 'bg-blue-50 text-blue-900' : 'hover:bg-slate-50 text-slate-800'
                  }`}
                >
                  <div className="flex items-center gap-2">
                    <FileCode2 className={`w-4 h-4 shrink-0 ${isSelected ? 'text-blue-700' : 'text-slate-400'}`} />
                    <span className="text-xs font-semibold truncate">{fileName}</span>
                  </div>
                  <div className="text-[11px] text-slate-500 truncate mt-0.5 pl-6">{file.summary}</div>
                </button>
              );
            })}
          </div>
        </aside>

        {/* 코드 뷰어 */}
        <div className="lg:col-span-8 bg-white border border-slate-200 rounded-xl overflow-hidden">
          <div className="px-4 py-3 border-b border-slate-200 flex items-center justify-between gap-3 bg-slate-50">
            <div className="min-w-0">
              <div className="font-mono text-xs font-semibold text-slate-900 truncate">{activeFile.path}</div>
              <div className="text-xs text-slate-500 truncate mt-0.5">{activeFile.summary}</div>
            </div>
            <button
              type="button"
              onClick={handleCopy}
              className="flex items-center gap-1.5 px-3 py-1.5 rounded-lg border border-slate-200 bg-white text-xs font-medium text-slate-700 hover:bg-slate-100 transition-colors whitespace-nowrap shrink-0 min-h-[36px]"
            >
              {copiedPath === activeFile.path ? (
                <>
                  <Check className="w-3.5 h-3.5 text-emerald-700" />
                  복사됨
                </>
              ) : (
                <>
                  <Copy className="w-3.5 h-3.5" />
                  코드 복사
                </>
              )}
            </button>
          </div>
          <pre className="p-4 text-xs leading-relaxed font-mono text-slate-800 bg-white overflow-x-auto max-h-[620px] overflow-y-auto">
            <code>{activeFile.content}</code>
          </pre>
        </div>
      </div>
    </div>
  );
}
