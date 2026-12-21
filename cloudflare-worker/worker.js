/**
 * Instant Trigger Bridge (Cloudflare Workers - 100% Free, 0ms Sleep, No Credit Card)
 * Triggers GitHub Actions cloud-worker.yml immediately when invoked by:
 *   - Telegram Webhook: POST /telegram
 *   - Naqel Android App: POST /trigger
 *   - Health Check:      GET /health
 *
 * Required Cloudflare Worker Variables / Secrets:
 *   GITHUB_TOKEN  - GitHub Fine-grained PAT with Actions (Read and write) on Alssaedy50/TEL-DRIVE-BOT
 *   GITHUB_REPO   - Alssaedy50/TEL-DRIVE-BOT (optional, defaults to Alssaedy50/TEL-DRIVE-BOT)
 *   TRIGGER_KEY   - Optional secret for POST /trigger (X-Trigger-Key header)
 */

async function dispatchCloudWorker(env, inputs) {
  const repo = env.GITHUB_REPO || 'Alssaedy50/TEL-DRIVE-BOT';
  return fetch(
    `https://api.github.com/repos/${repo}/actions/workflows/cloud-worker.yml/dispatches`,
    {
      method: 'POST',
      headers: {
        Authorization: `Bearer ${env.GITHUB_TOKEN}`,
        Accept: 'application/vnd.github+json',
        'User-Agent': 'naqel-cloudflare-bridge',
        'Content-Type': 'application/json',
      },
      body: JSON.stringify({
        ref: 'main',
        inputs,
      }),
    }
  );
}

export default {
  async fetch(request, env, ctx) {
    const url = new URL(request.url);

    if (request.method === 'GET' && url.pathname === '/health') {
      return Response.json({ ok: true, mode: 'github-actions-bridge' });
    }

    // 1. Instant Telegram Webhook receiver
    if (request.method === 'POST' && url.pathname === '/telegram') {
      const rawBody = await request.text();
      if (!rawBody || rawBody.length > 60000) {
        return Response.json({ ok: true, skipped: true });
      }

      ctx.waitUntil(
        dispatchCloudWorker(env, {
          telegram_update: rawBody,
          max_minutes: '180',
        })
      );

      // Respond 200 OK to Telegram immediately so Telegram never retries
      return Response.json({ ok: true });
    }

    // 2. Instant trigger from Android app or manual call
    if (request.method === 'POST' && url.pathname === '/trigger') {
      if (env.TRIGGER_KEY) {
        const key = request.headers.get('X-Trigger-Key') || '';
        if (key !== env.TRIGGER_KEY) {
          return Response.json({ ok: false, error: 'Unauthorized' }, { status: 401 });
        }
      }

      const body = await request.json().catch(() => ({}));
      const jobId = typeof body.jobId === 'string' ? body.jobId : '';
      const ghRes = await dispatchCloudWorker(env, {
        job_id: jobId,
        max_minutes: '180',
      });

      if (!ghRes.ok) {
        return Response.json({ ok: false, status: ghRes.status }, { status: 502 });
      }
      return Response.json({ ok: true, dispatched: true });
    }

    return Response.json({ ok: false, error: 'Not Found' }, { status: 404 });
  },
};
