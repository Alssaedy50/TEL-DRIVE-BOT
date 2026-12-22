import worker from '../cloudflare-worker/worker.js';

export const config = {
  runtime: 'edge',
};

export default async function handler(request, event) {
  const ctx = {
    waitUntil: (promise) => {
      if (event && typeof event.waitUntil === 'function') {
        event.waitUntil(promise);
      }
    },
  };
  return worker.fetch(request, process.env, ctx);
}
