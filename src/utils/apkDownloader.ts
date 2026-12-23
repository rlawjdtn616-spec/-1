import { APP_VERSION, APP_VERSION_CODE, VERSION_CHANGELOG_INLINE } from '../data/appVersion';

export interface ApkMeta {
  available?: boolean;
  filename: string;
  versionName?: string;
  versionCode?: number;
  sourceVersion?: string;
  prebuiltBinaryVersion?: string;
  changelogSummary?: string;
  builtAt?: string;
  sizeBytes: number;
  chunkSizeBytes: number;
  totalChunks: number;
  sha256: string;
  message?: string;
}

export interface ApkDownloadProgress {
  loadedBytes: number;
  totalBytes: number;
  percent: number;
  currentChunk: number;
  totalChunks: number;
}

export interface DownloadResult {
  mode: 'apk';
  meta: ApkMeta;
}

const RELEASE_STORAGE_KEY = 'quickcall_last_apk_release_key';

let cachedApkBlob: {
  blob: Blob;
  filename: string;
  releaseKey: string;
  sizeBytes: number;
  sha256: string;
} | null = null;
let activeDownloadPromise: Promise<void> | null = null;

export function getApkReleaseKey(meta: Pick<ApkMeta, 'versionName' | 'versionCode' | 'sha256' | 'filename'>): string {
  const ver = meta.versionName || APP_VERSION;
  const code = meta.versionCode ?? APP_VERSION_CODE;
  const sha = (meta.sha256 || '').slice(0, 12);
  return `${ver}|${code}|${sha}|${meta.filename}`;
}

export function hasDownloadedApkRelease(meta: ApkMeta): boolean {
  try {
    return localStorage.getItem(RELEASE_STORAGE_KEY) === getApkReleaseKey(meta);
  } catch {
    return false;
  }
}

export function markApkReleaseDownloaded(meta: ApkMeta): void {
  try {
    localStorage.setItem(RELEASE_STORAGE_KEY, getApkReleaseKey(meta));
  } catch {
    // ignore storage errors
  }
}

export async function fetchApkMeta(): Promise<ApkMeta> {
  const metaRes = await fetch('/api/apk-meta', { cache: 'no-store' });
  if (!metaRes.ok) {
    throw new Error('APK 파일 정보를 불러오지 못했습니다. 잠시 후 다시 시도해 주세요.');
  }
  const meta = (await metaRes.json()) as ApkMeta;
  return {
    ...meta,
    versionName: meta.versionName || APP_VERSION,
    versionCode: meta.versionCode ?? APP_VERSION_CODE,
    changelogSummary: meta.changelogSummary || VERSION_CHANGELOG_INLINE,
  };
}

export function triggerBlobSave(blob: Blob, filename: string): void {
  const url = URL.createObjectURL(blob);
  const anchor = document.createElement('a');
  anchor.href = url;
  anchor.download = filename;
  anchor.rel = 'noopener';
  anchor.style.display = 'none';
  document.body.appendChild(anchor);
  anchor.click();
  anchor.remove();
  setTimeout(() => URL.revokeObjectURL(url), 15000);
}

export function hasCachedApk(): boolean {
  return cachedApkBlob !== null;
}

export function saveCachedApkNow(expectedReleaseKey?: string): boolean {
  if (!cachedApkBlob) return false;
  if (expectedReleaseKey && cachedApkBlob.releaseKey !== expectedReleaseKey) return false;
  triggerBlobSave(cachedApkBlob.blob, cachedApkBlob.filename);
  return true;
}

export async function downloadApkChunked(
  onProgress?: (progress: ApkDownloadProgress) => void,
  prefetchedMeta?: ApkMeta
): Promise<DownloadResult> {
  const meta = prefetchedMeta ?? (await fetchApkMeta());
  if (meta.available === false || meta.totalChunks <= 0 || meta.sizeBytes <= 0) {
    throw new Error(meta.message || '서버에 APK 파일이 준비되어 있지 않습니다.');
  }

  const releaseKey = getApkReleaseKey(meta);

  if (
    cachedApkBlob &&
    cachedApkBlob.releaseKey === releaseKey &&
    cachedApkBlob.blob.size === meta.sizeBytes &&
    cachedApkBlob.sha256 === meta.sha256
  ) {
    onProgress?.({
      loadedBytes: meta.sizeBytes,
      totalBytes: meta.sizeBytes,
      percent: 100,
      currentChunk: meta.totalChunks,
      totalChunks: meta.totalChunks,
    });
    triggerBlobSave(cachedApkBlob.blob, meta.filename);
    markApkReleaseDownloaded(meta);
    return { mode: 'apk', meta };
  }

  if (activeDownloadPromise) {
    await activeDownloadPromise;
    if (cachedApkBlob && cachedApkBlob.releaseKey === releaseKey) {
      triggerBlobSave(cachedApkBlob.blob, cachedApkBlob.filename);
      markApkReleaseDownloaded(meta);
    }
    return { mode: 'apk', meta };
  }

  activeDownloadPromise = (async () => {
    const chunks: ArrayBuffer[] = [];
    let loadedBytes = 0;

    for (let i = 0; i < meta.totalChunks; i++) {
      const chunkRes = await fetch(`/api/apk-chunk?index=${i}`, { cache: 'no-store' });
      if (!chunkRes.ok) {
        throw new Error(`APK 다운로드 조각(${i + 1}/${meta.totalChunks}) 전송에 실패했습니다.`);
      }
      const buffer = await chunkRes.arrayBuffer();
      chunks.push(buffer);
      loadedBytes += buffer.byteLength;

      onProgress?.({
        loadedBytes,
        totalBytes: meta.sizeBytes,
        percent: Math.min(100, Math.round((loadedBytes / meta.sizeBytes) * 100)),
        currentChunk: i + 1,
        totalChunks: meta.totalChunks,
      });
    }

    const blob = new Blob(chunks, { type: 'application/vnd.android.package-archive' });
    if (blob.size !== meta.sizeBytes) {
      throw new Error(`APK 파일 크기 검증 실패 (${blob.size} / ${meta.sizeBytes} bytes)`);
    }

    cachedApkBlob = {
      blob,
      filename: meta.filename,
      releaseKey,
      sizeBytes: meta.sizeBytes,
      sha256: meta.sha256,
    };
    triggerBlobSave(blob, meta.filename);
    markApkReleaseDownloaded(meta);
  })();

  try {
    await activeDownloadPromise;
  } finally {
    activeDownloadPromise = null;
  }

  return { mode: 'apk', meta };
}
