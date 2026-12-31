import { Router } from 'express';
import { requireAdmin } from './auth-middleware.js';
import {
  analyzeStudyContent,
  buildMedbotContextHeader,
  evaluateMessageForForward,
} from './study-ai.js';
import {
  clearForwardLogs,
  deleteStudyEvent,
  getForwardConfig,
  getForwardStats,
  getStudyConfig,
  listForwardLogs,
  listStudyEvents,
  saveForwardConfig,
  saveStudyEvent,
  updateStudySecrets,
} from './study-store.js';
import { studyTelegramService } from './study-telegram.js';

/**
 * Owner-only (/api/study/*) router powering StudyAlert & MEDBOT-JS smart forwarding.
 * Strictly isolated from the 50-user Naqel allowlist via requireAdmin.
 */
export const studyRouter = Router();
studyRouter.use(requireAdmin);

studyRouter.get('/health', async (_req, res) => {
  try {
    const [cfg, fwd, stats, safety, authorized] = await Promise.all([
      getStudyConfig(),
      getForwardConfig(),
      getForwardStats(),
      studyTelegramService.getSafetyStatus(),
      studyTelegramService.isAuthorized(),
    ]);
    const hasAi = Boolean(cfg.geminiApiKey || cfg.groqApiKey || cfg.openrouterApiKey);
    const hasMtproto = Boolean(cfg.telegramApiId && cfg.telegramApiHash);
    res.json({
      ok: true,
      hasAi,
      hasMtproto,
      telegramAuthorized: authorized,
      monitoredCount: cfg.monitoredChannels.length,
      aiStatus: cfg.lastAiStatus,
      aiProvider: cfg.lastAiProvider,
      aiModel: cfg.lastAiModel,
      telegramSafety: safety,
      forwardStatus: {
        enabled: fwd.enabled,
        dryRun: fwd.dryRun,
        targetConfigured: Boolean(fwd.target.trim()),
        stats,
      },
    });
  } catch (err) {
    res.status(500).json({ errorAr: (err as Error).message });
  }
});

studyRouter.post('/config', async (req, res) => {
  try {
    const body = req.body || {};
    const current = await getStudyConfig();
    const apiIdRaw = Number(body.telegramApiId ?? body.telegram_api_id ?? 0);
    const apiHashRaw = String(body.telegramApiHash ?? body.telegram_api_hash ?? '').trim();
    const geminiKey = String(body.geminiApiKey ?? body.gemini_api_key ?? '').trim();
    const groqKey = String(body.groqApiKey ?? body.groq_api_key ?? '').trim();
    const openrouterKey = String(body.openrouterApiKey ?? body.openrouter_api_key ?? '').trim();

    const patch: Parameters<typeof updateStudySecrets>[0] = {};
    if (Number.isFinite(apiIdRaw) && apiIdRaw > 0) patch.telegramApiId = apiIdRaw;
    if (apiHashRaw) patch.telegramApiHash = apiHashRaw;
    if (geminiKey) patch.geminiApiKey = geminiKey;
    if (groqKey) patch.groqApiKey = groqKey;
    if (openrouterKey) patch.openrouterApiKey = openrouterKey;

    await updateStudySecrets(patch);

    if (
      (patch.telegramApiId && patch.telegramApiId !== current.telegramApiId) ||
      (patch.telegramApiHash && patch.telegramApiHash !== current.telegramApiHash)
    ) {
      await studyTelegramService.resetClient();
    }
    res.json({ ok: true, status: 'saved' });
  } catch (err) {
    res.status(400).json({ errorAr: (err as Error).message });
  }
});

studyRouter.post('/auth/send-code', async (req, res) => {
  try {
    const phone = String(req.body?.phone || '').trim();
    const result = await studyTelegramService.sendLoginCode(phone);
    res.json(result);
  } catch (err) {
    res.status(400).json({ errorAr: (err as Error).message });
  }
});

studyRouter.post('/auth/verify', async (req, res) => {
  try {
    const phone = String(req.body?.phone || '').trim();
    const code = String(req.body?.code || '').trim();
    const password = req.body?.password ? String(req.body.password) : null;
    const result = await studyTelegramService.verifyLoginCode(phone, code, password);
    res.json(result);
  } catch (err) {
    res.status(400).json({ errorAr: (err as Error).message });
  }
});

studyRouter.get('/channels', async (_req, res) => {
  try {
    const channels = await studyTelegramService.listSubscribedChannels();
    res.json({ channels });
  } catch (err) {
    res.status(400).json({ errorAr: (err as Error).message });
  }
});

studyRouter.post('/channels/select', async (req, res) => {
  try {
    const rawIds = req.body?.channelIds ?? req.body?.channel_ids ?? [];
    if (!Array.isArray(rawIds)) {
      res.status(400).json({ errorAr: 'قائمة القنوات غير صالحة.' });
      return;
    }
    const chosen = await studyTelegramService.selectMonitoredChannels(
      rawIds.map((x) => String(x))
    );
    res.json({ ok: true, count: chosen.length, channels: chosen });
  } catch (err) {
    res.status(400).json({ errorAr: (err as Error).message });
  }
});

studyRouter.get('/events', async (req, res) => {
  try {
    const limit = Number(req.query.limit || 100);
    const events = await listStudyEvents(Number.isFinite(limit) ? limit : 100);
    res.json({ events });
  } catch (err) {
    res.status(500).json({ errorAr: (err as Error).message });
  }
});

studyRouter.delete('/events/:id', async (req, res) => {
  try {
    await deleteStudyEvent(String(req.params.id));
    res.json({ ok: true });
  } catch (err) {
    res.status(400).json({ errorAr: (err as Error).message });
  }
});

studyRouter.get('/events/export.ics', async (_req, res) => {
  const events = await listStudyEvents(200);
  const lines = [
    'BEGIN:VCALENDAR',
    'VERSION:2.0',
    'PRODID:-//NaqelStudyAssistant//AR',
    'CALSCALE:GREGORIAN',
  ];
  for (const ev of events) {
    if (!ev.date) continue;
    const dateCompact = ev.date.replace(/-/g, '');
    const startCompact = (ev.startTime || '08:00').replace(/:/g, '') + '00';
    const endCompact = (ev.endTime || '09:00').replace(/:/g, '') + '00';
    lines.push(
      'BEGIN:VEVENT',
      `UID:${ev.id}@naqelstudy`,
      `DTSTART:${dateCompact}T${startCompact}`,
      `DTEND:${dateCompact}T${endCompact}`,
      `SUMMARY:${ev.title} (${ev.course})`,
      `LOCATION:${ev.locationOrLink || ''}`,
      `DESCRIPTION:${ev.notes || ''}`,
      'END:VEVENT'
    );
  }
  lines.push('END:VCALENDAR');
  res.setHeader('Content-Type', 'text/calendar; charset=utf-8');
  res.setHeader('Content-Disposition', 'attachment; filename=study_schedule.ics');
  res.send(lines.join('\r\n'));
});

studyRouter.post('/analyze', async (req, res) => {
  try {
    const cfg = await getStudyConfig();
    const keys = {
      geminiApiKey: String(req.body?.geminiApiKey || cfg.geminiApiKey || '').trim(),
      groqApiKey: cfg.groqApiKey,
      openrouterApiKey: cfg.openrouterApiKey,
    };
    if (!keys.geminiApiKey && !keys.groqApiKey && !keys.openrouterApiKey) {
      res.status(400).json({ errorAr: 'يرجى إدخال مفتاح ذكاء اصطناعي أولاً.' });
      return;
    }
    const text = String(req.body?.text || '');
    const channelTitle = String(req.body?.channelTitle || 'تحليل مباشر').trim();
    const mimeType = req.body?.mimeType ? String(req.body.mimeType) : null;
    const fileName = req.body?.fileName ? String(req.body.fileName) : null;
    let fileBytes: Buffer | null = null;
    if (typeof req.body?.fileBase64 === 'string' && req.body.fileBase64.trim()) {
      const b64 = req.body.fileBase64.includes(',')
        ? req.body.fileBase64.split(',', 2)[1]
        : req.body.fileBase64;
      fileBytes = Buffer.from(b64, 'base64');
    }

    const parsed = await analyzeStudyContent({
      keys,
      channelId: 'direct',
      channelTitle,
      messageId: Date.now(),
      text,
      fileBytes,
      mimeType,
      fileName,
    });
    const saved = [];
    for (const ev of parsed) {
      saved.push(await saveStudyEvent(ev));
    }
    res.json({ extracted: saved.length > 0, count: saved.length, events: saved });
  } catch (err) {
    res.status(400).json({ errorAr: (err as Error).message });
  }
});

studyRouter.post('/sync', async (req, res) => {
  try {
    const limit = Number(req.query.limit || req.body?.limit || 8);
    const force = req.query.force === 'true' || Boolean(req.body?.force);
    const result = await studyTelegramService.syncRecentStudyEvents(limit, force);
    res.json(result);
  } catch (err) {
    res.status(400).json({ errorAr: (err as Error).message });
  }
});

studyRouter.get('/forward/config', async (_req, res) => {
  try {
    const [config, stats, safety] = await Promise.all([
      getForwardConfig(),
      getForwardStats(),
      studyTelegramService.getSafetyStatus(),
    ]);
    res.json({ config, stats, safety });
  } catch (err) {
    res.status(500).json({ errorAr: (err as Error).message });
  }
});

studyRouter.post('/forward/config', async (req, res) => {
  try {
    const saved = await saveForwardConfig(req.body || {});
    if (saved.enabled && (await studyTelegramService.isAuthorized())) {
      await studyTelegramService.startRealtimeListener();
    }
    const safety = await studyTelegramService.getSafetyStatus();
    res.json({ ok: true, config: saved, safety });
  } catch (err) {
    res.status(400).json({ errorAr: (err as Error).message });
  }
});

studyRouter.post('/forward/run', async (req, res) => {
  try {
    const limit = Number(req.query.limit || req.body?.limit || 15);
    const force = req.query.force === 'true' || Boolean(req.body?.force);
    const summary = await studyTelegramService.syncForwardMessages(limit, force);
    const stats = await getForwardStats();
    res.json({ ...summary, stats });
  } catch (err) {
    res.status(400).json({ errorAr: (err as Error).message });
  }
});

studyRouter.post('/forward/test', async (req, res) => {
  try {
    const [cfg, fwd] = await Promise.all([getStudyConfig(), getForwardConfig()]);
    const keys = {
      geminiApiKey: cfg.geminiApiKey,
      groqApiKey: cfg.groqApiKey,
      openrouterApiKey: cfg.openrouterApiKey,
    };
    if (!keys.geminiApiKey && !keys.groqApiKey && !keys.openrouterApiKey) {
      res.status(400).json({ errorAr: 'يرجى إدخال مفتاح ذكاء اصطناعي أولاً.' });
      return;
    }
    const body = req.body || {};
    const { decision, provider, model } = await evaluateMessageForForward({
      keys,
      channelTitle: String(body.channelTitle || 'قناة طبية تجريبية'),
      text: String(body.text || ''),
      mediaKind: String(body.mediaKind || 'text'),
      fileName: body.fileName ? String(body.fileName) : null,
      mimeType: body.mimeType ? String(body.mimeType) : null,
      fileSizeBytes: Number(body.fileSizeBytes || 0),
      durationSeconds: body.durationSeconds ? Number(body.durationSeconds) : null,
      contextBefore: Array.isArray(body.contextBefore)
        ? body.contextBefore.map((x: unknown) => String(x))
        : [],
      contextAfter: Array.isArray(body.contextAfter)
        ? body.contextAfter.map((x: unknown) => String(x))
        : [],
      excludeRules:
        typeof body.excludeRules === 'string' ? body.excludeRules : fwd.excludeRules,
    });
    const contextHeader = buildMedbotContextHeader(decision);
    let effectiveAction = decision.decision;
    if (effectiveAction === 'forward' && decision.confidence < fwd.minConfidence) {
      effectiveAction = 'review';
    }
    res.json({ decision, effectiveAction, contextHeader, provider, model });
  } catch (err) {
    res.status(400).json({ errorAr: (err as Error).message });
  }
});

studyRouter.get('/forward/logs', async (req, res) => {
  try {
    const limit = Number(req.query.limit || 100);
    const [logs, stats] = await Promise.all([
      listForwardLogs(Number.isFinite(limit) ? limit : 100),
      getForwardStats(),
    ]);
    res.json({ logs, stats });
  } catch (err) {
    res.status(500).json({ errorAr: (err as Error).message });
  }
});

studyRouter.delete('/forward/logs', async (_req, res) => {
  try {
    await clearForwardLogs();
    const stats = await getForwardStats();
    res.json({ ok: true, stats });
  } catch (err) {
    res.status(400).json({ errorAr: (err as Error).message });
  }
});
