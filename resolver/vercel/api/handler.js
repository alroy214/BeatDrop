// Vercel function entry point. vercel.json rewrites every path here with
// the original path in ?path=, so /v/<token> and /api/... share one core.
import { createHandler } from '../lib/core.js';
import { blobStore } from '../lib/blob-store.js';

const handle = createHandler({
  store: blobStore(),
  createKey: process.env.BEATDROP_CREATE_KEY || '',
});

export default async function handler(req, res) {
  const url = new URL(req.url, 'https://resolver.invalid');
  const path = '/' + (url.searchParams.get('path') || '').replace(/^\/+/, '');
  let body = '';
  if (req.method === 'POST') {
    const chunks = [];
    let size = 0;
    for await (const chunk of req) {
      size += chunk.length;
      if (size > 8192) break;
      chunks.push(chunk);
    }
    body = Buffer.concat(chunks).toString('utf8');
  }
  const headers = {};
  for (const [name, value] of Object.entries(req.headers)) {
    headers[name.toLowerCase()] = Array.isArray(value) ? value[0] : value;
  }
  const ip = (headers['x-forwarded-for'] || '').split(',')[0].trim();
  const result = await handle({ method: req.method, path, headers, body, ip });
  res.statusCode = result.status;
  for (const [name, value] of Object.entries(result.headers)) res.setHeader(name, value);
  res.end(result.body);
}
