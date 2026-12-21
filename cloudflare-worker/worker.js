/**
 * Optional Instant Trigger Bridge (Cloudflare Workers - 100% Free, 0ms Sleep)
 * Triggers GitHub Actions cloud-worker.yml immediately when invoked by:
 *   - Telegram Webhook (POST /telegram)
 *   - Naqel Android App (POST /trigger)
 *
 * Required Cloudflare Worker Secrets:
 *   GITHUB_TOKEN  - Fine-grained PAT with Actions: Read and write on Alssaedy50/TEL-DRIVE-BOT
 *   GITHUB_REPO   - Alssaedy50/TEL-DRIVE-BOT
 *   TRIGGER_KEY   - Optional shared secret header (X-Trigger-Key) for /trigger
 */

export default {
  async fetch(request, env) {
    const url = new URL(request.url);

    if (request.method === 'GET' && url.pathname === '/health') {
      return Response.json({ ok: true, mode: 'github-actions-bridge' });
    }

    if (request.method === 'POST' && (url.pathname === '/trigger' || url.pathname === '/telegram')) {
      if (url.pathname === '/trigger' && env.TRIGGER_KEY) {
        const key = request.headers.get('X-Trigger-Key') || '';
        if (key !== env.TRIGGER_KEY) {
          return Response.json({ ok: false, error: 'Unauthorized' }, { status: 401 });
        }
      }

      const body = await request.json().catch(() => ({}));
      const jobId = typeof body.jobId === 'string' ? body.jobId : '';
      const repo = env.GITHUB_REPO || 'Alssaedy50/TEL-DRIVE-BOT';

      const ghRes = await fetch(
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
            inputs: {
              job_id: jobId,
              max_minutes: '180',
            },
          }),
        }
      );

      if (!ghRes.ok) {
        return Response.json(
          { ok: false, status: ghRes.status },
          { status: 502 }
        );
      }

      return Response.json({ ok: true, dispatched: true });
    }

    return Response.json({ ok: false, error: 'Not Found' }, { status: 404 });
  },
};
