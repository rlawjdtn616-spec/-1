import JSZip from 'jszip';
import { ANDROID_PROJECT_FILES } from '../data/androidProjectManifest';
import { ZIP_LATEST_FILENAME } from '../data/appVersion';
import { triggerBlobSave } from './apkDownloader';

let cachedZipBlob: Blob | null = null;

export async function downloadAndroidProjectZip(): Promise<void> {
  if (!cachedZipBlob) {
    const zip = new JSZip();
    const root = zip.folder('QuickCallManager');
    if (!root) {
      throw new Error('ZIP 폴더 생성에 실패했습니다.');
    }

    for (const file of ANDROID_PROJECT_FILES) {
      root.file(file.path, file.content);
    }

    cachedZipBlob = await zip.generateAsync({ type: 'blob' });
  }

  triggerBlobSave(cachedZipBlob, ZIP_LATEST_FILENAME);
}
