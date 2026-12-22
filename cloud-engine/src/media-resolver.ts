import { execFile, spawn } from 'child_process';
import fs from 'fs';
import os from 'os';
import path from 'path';
import { promisify } from 'util';
import { MediaFormatOption, MediaInspectResult, MediaQuality } from './types.js';

const execFileAsync = promisify(execFile);

function detectPlatformAr(url: string): string {
  const u = url.toLowerCase();
  if (u.includes('youtube.com') || u.includes('youtu.be')) return 'يوتيوب';
  if (u.includes('tiktok.com')) return 'تيك توك';
  if (u.includes('instagram.com')) return 'إنستغرام';
  if (u.includes('twitter.com') || u.includes('x.com')) return 'إكس';
  if (u.includes('facebook.com') || u.includes('fb.watch')) return 'فيسبوك';
  if (u.includes('t.me') || u.includes('telegram.')) return 'تليجرام';
  return 'رابط وسائط';
}

export async function inspectMediaUrl(url: string): Promise<MediaInspectResult> {
  const { stdout } = await execFileAsync(
    'yt-dlp',
    ['--dump-single-json', '--no-playlist', '--no-warnings', url],
    { timeout: 25_000, maxBuffer: 15 * 1024 * 1024 }
  );

  const info = JSON.parse(stdout);
  const rawFormats: any[] = Array.isArray(info.formats) ? info.formats : [];

  const qualityBuckets: { quality: MediaQuality; maxHeight: number; labelAr: string }[] = [
    { quality: '1080', maxHeight: 1080, labelAr: 'فيديو فائق الوضوح (1080)' },
    { quality: '720', maxHeight: 720, labelAr: 'فيديو عالي الوضوح (720)' },
    { quality: '480', maxHeight: 480, labelAr: 'فيديو متوسط (480)' },
    { quality: '360', maxHeight: 360, labelAr: 'فيديو خفيف (360)' },
  ];

  const formats: MediaFormatOption[] = [];
  for (const bucket of qualityBuckets) {
    const match = rawFormats
      .filter((f) => Number(f.height || 0) === bucket.maxHeight && f.vcodec !== 'none')
      .sort((a, b) => Number(b.filesize || b.filesize_approx || 0) - Number(a.filesize || a.filesize_approx || 0))[0];

    if (match) {
      formats.push({
        id: String(match.format_id || bucket.quality),
        labelAr: bucket.labelAr,
        quality: bucket.quality,
        ext: 'mp4',
        estimatedBytes: Number(match.filesize || match.filesize_approx || 0),
        isAudioOnly: false,
      });
    }
  }

  if (formats.length === 0) {
    formats.push({
      id: 'best',
      labelAr: 'أفضل جودة متاحة',
      quality: 'best',
      ext: 'mp4',
      estimatedBytes: Number(info.filesize || info.filesize_approx || 0),
      isAudioOnly: false,
    });
  }

  const bestAudio = rawFormats
    .filter((f) => f.vcodec === 'none' && f.acodec !== 'none')
    .sort((a, b) => Number(b.abr || 0) - Number(a.abr || 0))[0];

  formats.push({
    id: 'audio',
    labelAr: 'صوت فقط',
    quality: 'audio',
    ext: 'm4a',
    estimatedBytes: Number(bestAudio?.filesize || bestAudio?.filesize_approx || 0),
    isAudioOnly: true,
  });

  return {
    title: String(info.title || 'ملف وسائط').slice(0, 120),
    platformAr: detectPlatformAr(url),
    durationSec: Number(info.duration || 0),
    thumbnailUrl: typeof info.thumbnail === 'string' ? info.thumbnail : null,
    formats,
  };
}

/**
 * Downloads media using yt-dlp with fast stream-copy muxing (no CPU-heavy re-encoding).
 * Always cleans up temp directory on cancellation or error.
 */
export async function downloadMediaToTemp(opts: {
  url: string;
  quality: MediaQuality;
  signal: AbortSignal;
}): Promise<{ filePath: string; fileName: string; mimeType: string; sizeBytes: number; cleanup: () => void }> {
  const tempDir = fs.mkdtempSync(path.join(os.tmpdir(), 'teledrive-media-'));
  const cleanup = () => {
    fs.rmSync(tempDir, { recursive: true, force: true });
  };

  const outTemplate = path.join(tempDir, '%(title).80s.%(ext)s');
  const isYoutube = /youtu\.?be/i.test(opts.url);

  const buildArgs = (clientProfile: string, relaxedFormat: boolean): string[] => {
    const a = [
      '--no-playlist',
      '--no-warnings',
      '--no-check-certificates',
      '--geo-bypass',
      '--js-runtimes',
      'node',
      '-o',
      outTemplate,
    ];
    if (isYoutube && clientProfile) {
      a.push('--extractor-args', `youtube:player_client=${clientProfile}`);
    }
    if (opts.quality === 'audio') {
      a.push('-f', 'bestaudio[ext=m4a]/bestaudio/best', '--extract-audio', '--audio-format', 'm4a');
    } else if (relaxedFormat) {
      a.push('-f', 'best[ext=mp4]/best', '--merge-output-format', 'mp4');
    } else if (opts.quality === 'best') {
      a.push('-f', 'bestvideo[ext=mp4]+bestaudio[ext=m4a]/bestvideo+bestaudio/best[ext=mp4]/best', '--merge-output-format', 'mp4');
    } else {
      const h = Number(opts.quality) || 720;
      a.push(
        '-f',
        `bestvideo[height<=${h}][ext=mp4]+bestaudio[ext=m4a]/bestvideo[height<=${h}]+bestaudio/best[height<=${h}]/best`,
        '--merge-output-format',
        'mp4'
      );
    }
    a.push(opts.url);
    return a;
  };

  const runYtDlp = (args: string[]) =>
    new Promise<void>((resolve, reject) => {
      const child = spawn('yt-dlp', args, { stdio: ['ignore', 'pipe', 'pipe'] });
      let stderr = '';
      child.stderr.on('data', (d) => {
        stderr += d.toString();
      });

      const onAbort = () => {
        child.kill('SIGTERM');
        reject(new Error(String(opts.signal.reason || 'CANCELLED_BY_USER')));
      };
      opts.signal.addEventListener('abort', onAbort, { once: true });

      child.on('error', (err) => {
        opts.signal.removeEventListener('abort', onAbort);
        reject(err);
      });
      child.on('close', (code) => {
        opts.signal.removeEventListener('abort', onAbort);
        if (code === 0) resolve();
        else reject(new Error(stderr.trim() || `YT_DLP_EXIT_${code}`));
      });
    });

  const attempts = isYoutube
    ? [
        buildArgs('android_vr,tv_embedded', false),
        buildArgs('tv,mweb,ios', false),
        buildArgs('android_vr', true),
      ]
    : [buildArgs('', false), buildArgs('', true)];

  try {
    let lastErr: unknown = null;
    for (const args of attempts) {
      try {
        await runYtDlp(args);
        lastErr = null;
        break;
      } catch (err) {
        if (opts.signal.aborted) throw err;
        lastErr = err;
        console.warn('[yt-dlp] Attempt failed, trying fallback:', String((err as Error)?.message || err).slice(0, 220));
      }
    }
    if (lastErr) throw lastErr;

    const files = fs.readdirSync(tempDir).filter((f) => !f.endsWith('.part'));
    if (files.length === 0) {
      throw new Error('MEDIA_OUTPUT_NOT_FOUND');
    }
    const fileName = files[0];
    const filePath = path.join(tempDir, fileName);
    const stat = fs.statSync(filePath);
    const isAudio = fileName.toLowerCase().endsWith('.m4a') || fileName.toLowerCase().endsWith('.mp3');

    return {
      filePath,
      fileName,
      mimeType: isAudio ? 'audio/mp4' : 'video/mp4',
      sizeBytes: stat.size,
      cleanup,
    };
  } catch (err) {
    cleanup();
    throw err;
  }
}
