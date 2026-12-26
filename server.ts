import express from 'express';
import crypto from 'crypto';
import fs from 'fs';
import http from 'http';
import path from 'path';

const PORT = 3000;
const CHUNK_SIZE_BYTES = 4 * 1024 * 1024; // 4MB per chunk (well below proxy limits)
const APK_FILENAME = 'QuickCallManager-v1.7.0-prebuilt-debug.apk';

interface ChunkManifest {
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
}

type ApkSource =
  | {
      kind: 'chunks';
      chunksDir: string;
      filename: string;
      versionName: string;
      versionCode: number;
      sourceVersion: string;
      prebuiltBinaryVersion: string;
      changelogSummary: string;
      builtAt: string;
      sizeBytes: number;
      chunkSizeBytes: number;
      totalChunks: number;
      sha256: string;
    }
  | {
      kind: 'single';
      filePath: string;
      filename: string;
      versionName: string;
      versionCode: number;
      sourceVersion: string;
      prebuiltBinaryVersion: string;
      changelogSummary: string;
      builtAt: string;
      sizeBytes: number;
      chunkSizeBytes: number;
      totalChunks: number;
      sha256: string;
    };

let cachedSource: ApkSource | null = null;

function resolveChunksDir(): string | null {
  const candidates = [
    path.resolve(process.cwd(), 'public/downloads/apk-chunks'),
    path.resolve(process.cwd(), 'dist/downloads/apk-chunks'),
  ];
  for (const dir of candidates) {
    if (fs.existsSync(path.join(dir, 'manifest.json'))) {
      return dir;
    }
  }
  return null;
}

function resolveSingleApkPath(): string | null {
  const candidates = [
    path.resolve(process.cwd(), 'public/downloads', APK_FILENAME),
    path.resolve(process.cwd(), 'dist/downloads', APK_FILENAME),
  ];
  for (const candidate of candidates) {
    if (fs.existsSync(candidate)) {
      return candidate;
    }
  }
  return null;
}

function chunkFilePath(chunksDir: string, index: number): string {
  return path.join(chunksDir, `chunk-${String(index).padStart(3, '0')}.bin`);
}

function getApkSource(): ApkSource | null {
  const chunksDir = resolveChunksDir();
  if (chunksDir) {
    const manifestPath = path.join(chunksDir, 'manifest.json');
    try {
      const raw = fs.readFileSync(manifestPath, 'utf-8');
      const manifest = JSON.parse(raw) as ChunkManifest;
      if (
        manifest &&
        manifest.totalChunks > 0 &&
        manifest.sizeBytes > 0 &&
        fs.existsSync(chunkFilePath(chunksDir, 0)) &&
        fs.existsSync(chunkFilePath(chunksDir, manifest.totalChunks - 1))
      ) {
        cachedSource = {
          kind: 'chunks',
          chunksDir,
          filename: manifest.filename || APK_FILENAME,
          versionName: manifest.versionName || '1.7.0',
          versionCode: manifest.versionCode ?? 8,
          sourceVersion: manifest.sourceVersion || '2.7.0',
          prebuiltBinaryVersion: manifest.prebuiltBinaryVersion || '1.7.0',
          changelogSummary:
            manifest.changelogSummary ||
            '서버 내장 프리빌드 APK는 v1.7.0(versionCode 8)이며, 휴대폰 갤러리 자동 저장·딥러닝 정교 분류체계 & 걸러진 알림 분석·JSON/CSV 분석 다운로드가 반영된 v2.7.0(versionCode 24)은 GitHub Actions Release 또는 Kotlin 소스 ZIP으로 빌드해야 합니다.',
          builtAt: manifest.builtAt || new Date().toISOString(),
          sizeBytes: manifest.sizeBytes,
          chunkSizeBytes: manifest.chunkSizeBytes || CHUNK_SIZE_BYTES,
          totalChunks: manifest.totalChunks,
          sha256: manifest.sha256 || '',
        };
        return cachedSource;
      }
    } catch {
      // Fall through to single-file lookup
    }
  }

  const filePath = resolveSingleApkPath();
  if (!filePath) return null;

  const stat = fs.statSync(filePath);
  if (cachedSource && cachedSource.kind === 'single' && cachedSource.filePath === filePath && cachedSource.sizeBytes === stat.size) {
    return cachedSource;
  }

  const hash = crypto.createHash('sha256');
  const fd = fs.openSync(filePath, 'r');
  const buf = Buffer.allocUnsafe(1024 * 1024);
  try {
    let bytesRead = 0;
    while ((bytesRead = fs.readSync(fd, buf, 0, buf.length, null)) > 0) {
      hash.update(buf.subarray(0, bytesRead));
    }
  } finally {
    fs.closeSync(fd);
  }

  cachedSource = {
    kind: 'single',
    filePath,
    filename: APK_FILENAME,
    versionName: '1.7.0',
    versionCode: 8,
    sourceVersion: '2.7.0',
    prebuiltBinaryVersion: '1.7.0',
    changelogSummary: '서버 내장 프리빌드 APK는 v1.7.0(versionCode 8)이며, 휴대폰 갤러리 자동 저장·딥러닝 정교 분류체계 & 걸러진 알림 분석·JSON/CSV 분석 다운로드가 반영된 v2.7.0(versionCode 24)은 GitHub Actions Release 또는 Kotlin 소스 ZIP으로 빌드해야 합니다.',
    builtAt: stat.mtime.toISOString(),
    sizeBytes: stat.size,
    chunkSizeBytes: CHUNK_SIZE_BYTES,
    totalChunks: Math.ceil(stat.size / CHUNK_SIZE_BYTES),
    sha256: hash.digest('hex'),
  };
  return cachedSource;
}

async function startServer() {
  const app = express();

  app.get('/api/apk-meta', (_req, res) => {
    const source = getApkSource();
    if (!source) {
      res.status(404).json({
        available: false,
        filename: APK_FILENAME,
        versionName: '1.7.0',
        versionCode: 8,
        sourceVersion: '2.7.0',
        prebuiltBinaryVersion: '1.7.0',
        changelogSummary: '서버 내장 프리빌드 APK는 v1.7.0(versionCode 8)이며, 휴대폰 갤러리 자동 저장·딥러닝 정교 분류체계 & 걸러진 알림 분석·JSON/CSV 분석 다운로드가 반영된 v2.7.0(versionCode 24)은 GitHub Actions Release 또는 Kotlin 소스 ZIP으로 빌드해야 합니다.',
        sizeBytes: 0,
        chunkSizeBytes: CHUNK_SIZE_BYTES,
        totalChunks: 0,
        sha256: '',
        message: 'APK 파일을 찾을 수 없습니다.',
      });
      return;
    }
    res.setHeader('Cache-Control', 'no-store');
    res.json({
      available: true,
      filename: source.filename,
      versionName: source.versionName,
      versionCode: source.versionCode,
      sourceVersion: source.sourceVersion,
      prebuiltBinaryVersion: source.prebuiltBinaryVersion,
      changelogSummary: source.changelogSummary,
      builtAt: source.builtAt,
      sizeBytes: source.sizeBytes,
      chunkSizeBytes: source.chunkSizeBytes,
      totalChunks: source.totalChunks,
      sha256: source.sha256,
    });
  });

  app.get('/api/apk-chunk', (req, res) => {
    const source = getApkSource();
    if (!source) {
      res.status(404).json({ error: 'APK 파일을 찾을 수 없습니다.' });
      return;
    }

    const index = Number.parseInt(String(req.query.index ?? ''), 10);
    if (!Number.isFinite(index) || index < 0 || index >= source.totalChunks) {
      res.status(400).json({ error: '잘못된 청크 인덱스입니다.' });
      return;
    }

    if (source.kind === 'chunks') {
      const partPath = chunkFilePath(source.chunksDir, index);
      if (!fs.existsSync(partPath)) {
        res.status(404).json({ error: `APK 청크(${index})를 찾을 수 없습니다.` });
        return;
      }
      const stat = fs.statSync(partPath);
      res.setHeader('Content-Type', 'application/octet-stream');
      res.setHeader('Content-Length', String(stat.size));
      res.setHeader('Cache-Control', 'public, max-age=3600');
      fs.createReadStream(partPath).pipe(res);
      return;
    }

    const start = index * source.chunkSizeBytes;
    const end = Math.min(start + source.chunkSizeBytes, source.sizeBytes);
    const length = end - start;
    const buffer = Buffer.allocUnsafe(length);

    const fd = fs.openSync(source.filePath, 'r');
    try {
      const read = fs.readSync(fd, buffer, 0, length, start);
      res.setHeader('Content-Type', 'application/octet-stream');
      res.setHeader('Content-Length', String(read));
      res.setHeader('Cache-Control', 'public, max-age=3600');
      res.status(200).send(buffer.subarray(0, read));
    } finally {
      fs.closeSync(fd);
    }
  });

  app.get('/api/download-apk', async (_req, res) => {
    const source = getApkSource();
    if (!source) {
      res.status(404).send('APK 파일을 찾을 수 없습니다.');
      return;
    }

    res.setHeader('Content-Type', 'application/vnd.android.package-archive');
    res.setHeader('Content-Disposition', `attachment; filename="${source.filename}"`);
    res.setHeader('Content-Length', String(source.sizeBytes));
    res.setHeader('Cache-Control', 'no-store');

    if (source.kind === 'single') {
      res.sendFile(source.filePath);
      return;
    }

    try {
      for (let i = 0; i < source.totalChunks; i++) {
        const partPath = chunkFilePath(source.chunksDir, i);
        await new Promise<void>((resolve, reject) => {
          const rs = fs.createReadStream(partPath);
          rs.on('error', reject);
          rs.on('end', resolve);
          rs.pipe(res, { end: false });
        });
      }
      res.end();
    } catch {
      if (!res.headersSent) {
        res.status(500).send('APK 스트리밍 중 오류가 발생했습니다.');
      } else {
        res.end();
      }
    }
  });

  app.get('/api/download-guide', (_req, res) => {
    const guideCandidates = [
      path.resolve(process.cwd(), 'public/downloads/QuickCallManager-Guide.txt'),
      path.resolve(process.cwd(), 'dist/downloads/QuickCallManager-Guide.txt'),
    ];
    const guidePath = guideCandidates.find((p) => fs.existsSync(p));
    if (!guidePath) {
      res.status(404).send('설명서 텍스트 파일을 찾을 수 없습니다.');
      return;
    }
    const encodedName = encodeURIComponent('퀵콜매니저_기능_및_지침_설명서.txt');
    res.setHeader('Content-Type', 'text/plain; charset=utf-8');
    res.setHeader(
      'Content-Disposition',
      `attachment; filename="QuickCallManager-Guide.txt"; filename*=UTF-8''${encodedName}`,
    );
    res.sendFile(guidePath);
  });

  app.get('/api/download-guide-pdf', (_req, res) => {
    const pdfCandidates = [
      path.resolve(process.cwd(), 'public/downloads/QuickCallManager-Guide.pdf'),
      path.resolve(process.cwd(), 'dist/downloads/QuickCallManager-Guide.pdf'),
    ];
    const pdfPath = pdfCandidates.find((p) => fs.existsSync(p));
    if (!pdfPath) {
      res.status(404).send('설명서 PDF 파일을 찾을 수 없습니다.');
      return;
    }
    const encodedName = encodeURIComponent('퀵콜매니저_기능_및_지침_설명서.pdf');
    res.setHeader('Content-Type', 'application/pdf');
    res.setHeader('Cache-Control', 'no-cache');
    res.setHeader(
      'Content-Disposition',
      `attachment; filename="QuickCallManager-Guide.pdf"; filename*=UTF-8''${encodedName}`,
    );
    res.sendFile(pdfPath);
  });

  app.get('/api/download-alert-sound-pdf', (_req, res) => {
    const pdfCandidates = [
      path.resolve(process.cwd(), 'public/downloads/QuickCall-Alert-Sound-Design.pdf'),
      path.resolve(process.cwd(), 'dist/downloads/QuickCall-Alert-Sound-Design.pdf'),
    ];
    const pdfPath = pdfCandidates.find((p) => fs.existsSync(p));
    if (!pdfPath) {
      res.status(404).send('알림음·광학바 디자인 PDF 파일을 찾을 수 없습니다.');
      return;
    }
    const encodedName = encodeURIComponent('퀵콜_알림음_광학바_디자인_설명서.pdf');
    res.setHeader('Content-Type', 'application/pdf');
    res.setHeader('Cache-Control', 'no-cache');
    res.setHeader(
      'Content-Disposition',
      `attachment; filename="QuickCall-Alert-Sound-Design.pdf"; filename*=UTF-8''${encodedName}`,
    );
    res.sendFile(pdfPath);
  });

  app.get('/api/download-alert-module-zip', (_req, res) => {
    const zipCandidates = [
      path.resolve(process.cwd(), 'public/downloads/QuickCall-Alert-Optical-Module.zip'),
      path.resolve(process.cwd(), 'dist/downloads/QuickCall-Alert-Optical-Module.zip'),
    ];
    const zipPath = zipCandidates.find((p) => fs.existsSync(p));
    if (!zipPath) {
      res.status(404).send('긴급·확인 배너/알림음/광학모듈 ZIP 파일을 찾을 수 없습니다.');
      return;
    }
    const encodedName = encodeURIComponent('퀵콜_긴급확인배너_알림음센터_8광학모듈.zip');
    res.setHeader('Content-Type', 'application/zip');
    res.setHeader('Cache-Control', 'no-cache');
    res.setHeader(
      'Content-Disposition',
      `attachment; filename="QuickCall-Alert-Optical-Module.zip"; filename*=UTF-8''${encodedName}`,
    );
    res.sendFile(zipPath);
  });

  const httpServer = http.createServer(app);
  let viteServer: { close: () => Promise<void> } | null = null;

  if (process.env.NODE_ENV !== 'production') {
    const { createServer: createViteServer } = await import('vite');
    const vite = await createViteServer({
      server: {
        middlewareMode: true,
        hmr: process.env.DISABLE_HMR === 'true' ? false : { server: httpServer },
      },
      appType: 'spa',
    });
    viteServer = vite;
    app.use(vite.middlewares);
  } else {
    const distDir = path.resolve(process.cwd(), 'dist');
    app.use(express.static(distDir));
    app.get('*', (_req, res) => {
      res.sendFile(path.join(distDir, 'index.html'));
    });
  }

  httpServer.on('error', (err) => {
    console.error('HTTP server error:', err);
    process.exit(1);
  });

  const shutdown = async () => {
    if (viteServer) {
      await viteServer.close().catch(() => {});
    }
    httpServer.close(() => {
      process.exit(0);
    });
  };

  process.once('SIGTERM', () => {
    void shutdown();
  });
  process.once('SIGINT', () => {
    void shutdown();
  });

  httpServer.listen(PORT, '0.0.0.0', () => {
    console.log(`QuickCall Manager server listening on http://0.0.0.0:${PORT}`);
  });
}

startServer().catch((err) => {
  console.error('Failed to start server:', err);
  process.exit(1);
});
