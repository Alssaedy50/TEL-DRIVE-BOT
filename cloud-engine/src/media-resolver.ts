import { execFile, spawn } from 'child_process';
import fs from 'fs';
import os from 'os';
import path from 'path';
import { promisify } from 'util';
import { getYoutubeCookiesFromConfig } from './firestore.js';
import { MediaFormatOption, MediaInspectResult, MediaQuality } from './types.js';

const execFileAsync = promisify(execFile);

function detectPlatformAr(url: string): string {
  const u = url.toLowerCase();
  if (u.includes('youtube.com') || u.includes('youtu.be')) return 'يوتيوب';
  if (u.includes('tiktok.com')) return 'تيك توك';
  if (u.includes('instagram.com') || u.includes('instagr.am')) return 'إنستغرام';
  if (u.includes('twitter.com') || u.includes('x.com')) return 'إكس';
  if (u.includes('facebook.com') || u.includes('fb.watch') || u.includes('fb.com')) return 'فيسبوك';
  if (u.includes('t.me') || u.includes('telegram.')) return 'تليجرام';
  if (u.includes('vimeo.com')) return 'فيميو';
  if (u.includes('dailymotion.com') || u.includes('dai.ly')) return 'ديلي موشن';
  if (u.includes('soundcloud.com')) return 'ساوند كلاود';
  if (u.includes('reddit.com') || u.includes('redd.it')) return 'ريديت';
  if (u.includes('pinterest.com') || u.includes('pin.it')) return 'بنترست';
  if (u.includes('twitch.tv')) return 'تويتش';
  if (u.includes('snapchat.com')) return 'سناب شات';
  if (u.includes('threads.net')) return 'ثريدز';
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
function extractYoutubeVideoId(url: string): string | null {
  const m =
    url.match(/(?:youtube\.com\/watch\?[^#]*v=|youtu\.be\/|youtube\.com\/shorts\/|youtube\.com\/embed\/)([A-Za-z0-9_-]{11})/) ||
    null;
  return m ? m[1] : null;
}

async function downloadViaCloudFallback(opts: {
  url: string;
  quality: MediaQuality;
  tempDir: string;
  signal: AbortSignal;
}): Promise<{ filePath: string; fileName: string; mimeType: string; sizeBytes: number } | null> {
  const videoId = extractYoutubeVideoId(opts.url);
  if (!videoId) return null;

  const isAudio = opts.quality === 'audio' || opts.quality === 'audio_mp3' || opts.quality === 'audio_low';
  const maxHeight = opts.quality === 'best' ? 1080 : Number(opts.quality) || 720;

  const pipedInstances = [
    'https://pipedapi.kavin.rocks',
    'https://pipedapi.adminforge.de',
    'https://api.piped.private.coffee',
    'https://pipedapi.r4fo.com',
  ];

  let streamUrl = '';
  let title = `youtube_${videoId}`;

  for (const base of pipedInstances) {
    if (opts.signal.aborted) throw new Error(String(opts.signal.reason || 'CANCELLED_BY_USER'));
    try {
      const res = await fetch(`${base}/streams/${videoId}`, {
        headers: { 'User-Agent': 'Mozilla/5.0' },
        signal: AbortSignal.any([opts.signal, AbortSignal.timeout(12_000)]),
      });
      if (!res.ok) continue;
      const data = (await res.json()) as any;
      if (data.title) title = String(data.title);
      if (isAudio) {
        const audios: any[] = Array.isArray(data.audioStreams) ? data.audioStreams : [];
        const pick =
          audios.find((a) => String(a.mimeType || '').includes('mp4') && a.url) ||
          audios.find((a) => a.url);
        if (pick?.url) {
          streamUrl = String(pick.url);
          break;
        }
      } else {
        const videos: any[] = Array.isArray(data.videoStreams) ? data.videoStreams : [];
        const muxed = videos
          .filter((v) => !v.videoOnly && v.url)
          .sort((a, b) => Number(b.height || 0) - Number(a.height || 0));
        const pick = muxed.find((v) => Number(v.height || 0) <= maxHeight) || muxed[0];
        if (pick?.url) {
          streamUrl = String(pick.url);
          break;
        }
      }
    } catch {
      // Try next instance
    }
  }

  if (!streamUrl) {
    const invidiousInstances = [
      'https://inv.nadeko.net',
      'https://invidious.nerdvpn.de',
      'https://yewtu.be',
    ];
    for (const base of invidiousInstances) {
      if (opts.signal.aborted) throw new Error(String(opts.signal.reason || 'CANCELLED_BY_USER'));
      try {
        const res = await fetch(`${base}/api/v1/videos/${videoId}`, {
          headers: { 'User-Agent': 'Mozilla/5.0' },
          signal: AbortSignal.any([opts.signal, AbortSignal.timeout(12_000)]),
        });
        if (!res.ok) continue;
        const data = (await res.json()) as any;
        if (data.title) title = String(data.title);
        if (isAudio) {
          const adaptive: any[] = Array.isArray(data.adaptiveFormats) ? data.adaptiveFormats : [];
          const pick = adaptive.find((f) => String(f.type || '').startsWith('audio/mp4') && f.url);
          if (pick?.url) {
            streamUrl = String(pick.url);
            break;
          }
        } else {
          const formats: any[] = Array.isArray(data.formatStreams) ? data.formatStreams : [];
          const pick =
            formats
              .filter((f) => f.url)
              .sort((a, b) => Number(b.resolution || 0) - Number(a.resolution || 0))[0] || null;
          if (pick?.url) {
            streamUrl = String(pick.url);
            break;
          }
        }
      } catch {
        // Try next instance
      }
    }
  }

  if (!streamUrl) return null;

  const ext = isAudio ? 'm4a' : 'mp4';
  const safeTitle = title.replace(/[\\/:*?"<>|]/g, '_').trim().slice(0, 80) || `youtube_${videoId}`;
  const fileName = `${safeTitle}.${ext}`;
  const filePath = path.join(opts.tempDir, fileName);

  const dlRes = await fetch(streamUrl, {
    headers: { 'User-Agent': 'Mozilla/5.0' },
    signal: opts.signal,
  });
  if (!dlRes.ok || !dlRes.body) return null;

  const out = fs.createWriteStream(filePath);
  const reader = dlRes.body.getReader();
  try {
    while (true) {
      if (opts.signal.aborted) throw new Error(String(opts.signal.reason || 'CANCELLED_BY_USER'));
      const { done, value } = await reader.read();
      if (done) break;
      if (value) out.write(Buffer.from(value));
    }
  } finally {
    reader.releaseLock();
    await new Promise<void>((resolve) => out.end(resolve));
  }

  const stat = fs.statSync(filePath);
  if (stat.size < 1024) return null;
  return {
    filePath,
    fileName,
    mimeType: isAudio ? 'audio/mp4' : 'video/mp4',
    sizeBytes: stat.size,
  };
}

async function downloadDirectHttpFallback(opts: {
  url: string;
  tempDir: string;
  signal: AbortSignal;
}): Promise<{ filePath: string; fileName: string; mimeType: string; sizeBytes: number } | null> {
  try {
    const res = await fetch(opts.url, {
      headers: {
        'User-Agent':
          'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36',
        Accept: '*/*',
      },
      redirect: 'follow',
      signal: AbortSignal.any([opts.signal, AbortSignal.timeout(120_000)]),
    });
    if (!res.ok || !res.body) return null;
    const ct = (res.headers.get('content-type') || '').toLowerCase();
    if (ct.includes('text/html') || ct.includes('application/xhtml') || ct.includes('application/json')) {
      return null;
    }
    const cd = res.headers.get('content-disposition') || '';
    const cdMatch = cd.match(/filename\*?=(?:UTF-8'')?["']?([^"';]+)["']?/i);
    let rawName = cdMatch?.[1] ? decodeURIComponent(cdMatch[1].trim()) : '';
    if (!rawName) {
      try {
        const u = new URL(res.url || opts.url);
        const seg = decodeURIComponent(u.pathname.split('/').filter(Boolean).pop() || '');
        if (seg && seg.length <= 100) rawName = seg;
      } catch {}
    }
    const extFromMime = ct.includes('webm')
      ? 'webm'
      : ct.includes('quicktime')
        ? 'mov'
        : ct.includes('audio/mpeg')
          ? 'mp3'
          : ct.includes('audio/')
            ? 'm4a'
            : ct.includes('pdf')
              ? 'pdf'
              : ct.includes('zip')
                ? 'zip'
                : 'mp4';
    const base = (rawName || `media_${Date.now()}`)
      .replace(/[\\/:*?"<>|]/g, '_')
      .trim()
      .slice(0, 80);
    const fileName = /\.[a-z0-9]{2,5}$/i.test(base) ? base : `${base}.${extFromMime}`;
    const filePath = path.join(opts.tempDir, fileName);

    const out = fs.createWriteStream(filePath);
    const reader = res.body.getReader();
    try {
      while (true) {
        if (opts.signal.aborted) throw new Error(String(opts.signal.reason || 'CANCELLED_BY_USER'));
        const { done, value } = await reader.read();
        if (done) break;
        if (value) out.write(Buffer.from(value));
      }
    } finally {
      reader.releaseLock();
      await new Promise<void>((resolve) => out.end(resolve));
    }

    const stat = fs.statSync(filePath);
    if (stat.size < 1024) return null;
    const mimeType = ct.split(';')[0].trim() || (fileName.endsWith('.mp3') ? 'audio/mpeg' : 'video/mp4');
    return { filePath, fileName, mimeType, sizeBytes: stat.size };
  } catch (err) {
    if (opts.signal.aborted) throw err;
    return null;
  }
}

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

  let cookiesPath: string | null = null;
  let rawCookies = (process.env.YOUTUBE_COOKIES || '').trim();
  if (isYoutube && !rawCookies) {
    rawCookies = (await getYoutubeCookiesFromConfig()) || '';
  }
  if (isYoutube && rawCookies) {
    try {
      const decoded = rawCookies.includes('youtube.com')
        ? rawCookies
        : Buffer.from(rawCookies, 'base64').toString('utf8');
      const hasAuthCookie = /\b(SAPISID|__Secure-3PSID|__Secure-1PSID|SID|HSID|SSID)\b/.test(decoded);
      if (decoded.includes('youtube.com') && hasAuthCookie) {
        cookiesPath = path.join(tempDir, 'cookies.txt');
        fs.writeFileSync(cookiesPath, decoded, 'utf8');
      } else if (decoded.includes('youtube.com')) {
        console.warn('[yt-dlp] Ignoring visitor-only cookies (missing Google auth session cookies).');
      }
    } catch {
      cookiesPath = null;
    }
  }

  const buildArgs = (clientProfile: string, relaxedFormat: boolean, useCookies: boolean, mobileUa: boolean = false): string[] => {
    const a = [
      '--no-playlist',
      '--no-warnings',
      '--no-check-certificates',
      '--geo-bypass',
      '--retries',
      '3',
      '--fragment-retries',
      '3',
      '-o',
      outTemplate,
    ];
    if (useCookies && cookiesPath) {
      a.push('--cookies', cookiesPath);
    }
    if (isYoutube) {
      a.push('--js-runtimes', 'deno', '--js-runtimes', 'node', '--remote-components', 'ejs:github');
      a.push('--extractor-args', 'youtubepot-bgutilhttp:base_url=http://127.0.0.1:4416');
      if (clientProfile) {
        a.push('--extractor-args', `youtube:player_client=${clientProfile}`);
      }
    } else {
      a.push(
        '--user-agent',
        mobileUa
          ? 'Mozilla/5.0 (iPhone; CPU iPhone OS 17_5 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.5 Mobile/15E148 Safari/604.1'
          : 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36'
      );
      a.push('--add-header', 'Accept-Language:ar,en-US;q=0.9,en;q=0.8');
    }
    if (opts.quality === 'audio_mp3') {
      a.push('-f', 'bestaudio/best', '--extract-audio', '--audio-format', 'mp3', '--audio-quality', '192K');
    } else if (opts.quality === 'audio_low') {
      a.push('-f', 'worstaudio/bestaudio/best', '--extract-audio', '--audio-format', 'mp3', '--audio-quality', '64K');
    } else if (opts.quality === 'audio') {
      a.push('-f', 'bestaudio[ext=m4a]/bestaudio/best', '--extract-audio', '--audio-format', 'm4a');
    } else if (relaxedFormat) {
      a.push('-f', 'bestvideo+bestaudio/best', '--merge-output-format', 'mp4');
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

      const attemptTimer = setTimeout(() => {
        try { child.kill('SIGKILL'); } catch {}
        reject(new Error('YT_DLP_ATTEMPT_TIMEOUT'));
      }, 3 * 60 * 1000);

      const onAbort = () => {
        clearTimeout(attemptTimer);
        try { child.kill('SIGTERM'); } catch {}
        reject(new Error(String(opts.signal.reason || 'CANCELLED_BY_USER')));
      };
      opts.signal.addEventListener('abort', onAbort, { once: true });

      child.on('error', (err) => {
        clearTimeout(attemptTimer);
        opts.signal.removeEventListener('abort', onAbort);
        reject(err);
      });
      child.on('close', (code) => {
        clearTimeout(attemptTimer);
        opts.signal.removeEventListener('abort', onAbort);
        if (code === 0) resolve();
        else reject(new Error(stderr.trim() || `YT_DLP_EXIT_${code}`));
      });
    });

  const attempts = isYoutube
    ? [
        // Layer 1: Verified logged-in cookies + bgutil PO Token + Deno EJS (highest success on Azure IPs)
        ...(cookiesPath
          ? [
              buildArgs('mweb,web,tv', false, true),
              buildArgs('web,tv_embedded', true, true),
            ]
          : []),
        // Layer 2: Cookie-less PO Token + Deno EJS clients
        buildArgs('mweb,web,tv_simply', false, false),
        buildArgs('tv_simply,mweb,android_vr', true, false),
        buildArgs('android_vr,ios', true, false),
        buildArgs('', true, false),
      ]
    : [
        buildArgs('', false, false, false),
        buildArgs('', true, false, false),
        buildArgs('', true, false, true),
      ];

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
    if (lastErr && isYoutube) {
      console.warn('[yt-dlp] All direct attempts failed; trying cloud Piped/Invidious fallback...');
      const fb = await downloadViaCloudFallback({
        url: opts.url,
        quality: opts.quality,
        tempDir,
        signal: opts.signal,
      });
      if (fb) {
        return { ...fb, cleanup };
      }
    }
    if (lastErr && !isYoutube) {
      console.warn('[yt-dlp] Non-YouTube attempt failed; trying direct HTTP stream fallback...');
      const directFb = await downloadDirectHttpFallback({
        url: opts.url,
        tempDir,
        signal: opts.signal,
      });
      if (directFb) {
        return { ...directFb, cleanup };
      }
    }
    if (lastErr) throw lastErr;

    const files = fs.readdirSync(tempDir).filter((f) => !f.endsWith('.part') && f !== 'cookies.txt');
    if (files.length === 0) {
      throw new Error('MEDIA_OUTPUT_NOT_FOUND');
    }
    const rawFileName = files[0];
    const filePath = path.join(tempDir, rawFileName);
    const cleanedName = rawFileName
      .replace(/^[^|]{0,90}(?:views|reactions|likes|comments|مشاهدة|تفاعلاً|تفاعل|إعجاب)[^|]*[|｜]\s*/i, '')
      .trim();
    const fileName = cleanedName.length >= 5 ? cleanedName : rawFileName;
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
