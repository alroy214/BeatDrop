// Vercel Blob (private store) storage adapter for the QR resolver.
// One blob per QR record plus one blob per registration, so a recipient
// registering can never race the owner publishing. Pathnames carry only
// sha256(token); the raw token, owner capability and plaintext identifiers
// are never stored.
import { randomBytes } from 'node:crypto';
import { del, get, list, put } from '@vercel/blob';

async function readJson(pathname) {
  const result = await get(pathname, { access: 'private', useCache: false });
  if (!result || result.statusCode !== 200 || !result.stream) return null;
  const text = await new Response(result.stream).text();
  try { return JSON.parse(text); } catch { return null; }
}

async function writeJson(pathname, value) {
  await put(pathname, JSON.stringify(value), {
    access: 'private',
    addRandomSuffix: false,
    allowOverwrite: true,
    contentType: 'application/json',
  });
}

export function blobStore() {
  const recordPath = hash => `qr/${hash}/record.json`;
  const registrationPrefix = hash => `qr/${hash}/reg/`;
  return {
    async getRecord(hash) { return readJson(recordPath(hash)); },
    async putRecord(hash, record) { await writeJson(recordPath(hash), record); },
    async listRegistrations(hash) {
      const { blobs } = await list({ prefix: registrationPrefix(hash), limit: 100 });
      const registrations = [];
      for (const blob of blobs) {
        const value = await readJson(blob.pathname);
        if (value) registrations.push(value);
      }
      registrations.sort((a, b) => (a.receivedAt || 0) - (b.receivedAt || 0));
      return registrations;
    },
    async putRegistration(hash, registration) {
      const name = randomBytes(16).toString('hex');
      await writeJson(`${registrationPrefix(hash)}${name}.json`, registration);
    },
    async deleteRegistrations(hash) {
      const { blobs } = await list({ prefix: registrationPrefix(hash), limit: 1000 });
      if (blobs.length) await del(blobs.map(blob => blob.url));
    },
  };
}
