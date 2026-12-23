import assert from 'node:assert/strict';
import test from 'node:test';
import { createHandler, memoryStore, randomToken } from '../lib/core.js';

const subtle = crypto.subtle;
const b64u = bytes => Buffer.from(bytes).toString('base64url');

async function ownerKeys() {
  const pair = await subtle.generateKey({ name: 'ECDH', namedCurve: 'P-256' }, true, ['deriveBits']);
  return {
    pair,
    publicKey: b64u(await subtle.exportKey('spki', pair.publicKey)),
  };
}

// Mirrors recipient.js encryptRegistration exactly.
async function encryptRegistration(token, publicKey, payload) {
  const enc = new TextEncoder();
  const ownerKey = await subtle.importKey('spki', Buffer.from(publicKey, 'base64url'),
    { name: 'ECDH', namedCurve: 'P-256' }, false, []);
  const ephemeral = await subtle.generateKey({ name: 'ECDH', namedCurve: 'P-256' }, true, ['deriveBits']);
  const shared = await subtle.deriveBits({ name: 'ECDH', public: ownerKey }, ephemeral.privateKey, 256);
  const hkdf = await subtle.importKey('raw', shared, 'HKDF', false, ['deriveKey']);
  const aes = await subtle.deriveKey(
    { name: 'HKDF', hash: 'SHA-256', salt: enc.encode(token), info: enc.encode('beatdrop-registration-v1') },
    hkdf, { name: 'AES-GCM', length: 256 }, false, ['encrypt']);
  const iv = crypto.getRandomValues(new Uint8Array(12));
  const ciphertext = await subtle.encrypt(
    { name: 'AES-GCM', iv, additionalData: enc.encode(token) }, aes,
    enc.encode(JSON.stringify(payload)));
  return { ephemeralKey: b64u(await subtle.exportKey('spki', ephemeral.publicKey)), iv: b64u(iv), ciphertext: b64u(ciphertext) };
}

async function decryptRegistration(token, privateKey, registration) {
  const enc = new TextEncoder();
  const ephemeral = await subtle.importKey('spki', Buffer.from(registration.ephemeralKey, 'base64url'),
    { name: 'ECDH', namedCurve: 'P-256' }, false, []);
  const shared = await subtle.deriveBits({ name: 'ECDH', public: ephemeral }, privateKey, 256);
  const hkdf = await subtle.importKey('raw', shared, 'HKDF', false, ['deriveKey']);
  const aes = await subtle.deriveKey(
    { name: 'HKDF', hash: 'SHA-256', salt: enc.encode(token), info: enc.encode('beatdrop-registration-v1') },
    hkdf, { name: 'AES-GCM', length: 256 }, false, ['decrypt']);
  const plaintext = await subtle.decrypt(
    { name: 'AES-GCM', iv: Buffer.from(registration.iv, 'base64url'), additionalData: enc.encode(token) },
    aes, Buffer.from(registration.ciphertext, 'base64url'));
  return JSON.parse(new TextDecoder().decode(plaintext));
}

function setup(options = {}) {
  const store = memoryStore();
  let clock = 1_798_000_000_000;
  const handle = createHandler({ store, now: () => clock, ...options });
  return { store, handle, advance: ms => { clock += ms; } };
}

const call = (handle, method, path, { headers = {}, body, ip = '192.0.2.1' } = {}) =>
  handle({ method, path, headers, body: body === undefined ? '' : JSON.stringify(body), ip })
    .then(r => ({ ...r, json: r.headers['content-type'].startsWith('application/json') ? JSON.parse(r.body) : null }));

test('end to end: reserve, register encrypted, publish, owner fetch, revoke', async () => {
  const { store, handle } = setup();
  const token = randomToken();
  const owner = randomToken();
  const keys = await ownerKeys();

  let r = await call(handle, 'POST', `/api/reserve/${token}`,
    { headers: { 'x-beatdrop-owner': owner }, body: { publicKey: keys.publicKey } });
  assert.equal(r.status, 200);
  assert.deepEqual(r.json, { reserved: true, registration: true });
  // Idempotent retry, and a stranger cannot take over the token.
  r = await call(handle, 'POST', `/api/reserve/${token}`,
    { headers: { 'x-beatdrop-owner': owner }, body: { publicKey: keys.publicKey } });
  assert.equal(r.status, 200);
  r = await call(handle, 'POST', `/api/reserve/${token}`,
    { headers: { 'x-beatdrop-owner': randomToken() }, body: { publicKey: keys.publicKey } });
  assert.equal(r.status, 404);

  r = await call(handle, 'GET', `/api/public/${token}`);
  assert.equal(r.json.ready, false);
  assert.equal(r.json.publicKey, keys.publicKey);
  assert.equal(r.json.link, null);

  const payload = { channel: 'whatsapp', identifier: '+972500000000', consent: true, consentEpochMillis: 1798000000000 };
  const encrypted = await encryptRegistration(token, keys.publicKey, payload);
  r = await call(handle, 'POST', `/api/register/${token}`, { body: encrypted });
  assert.equal(r.status, 200);
  // The server never holds the identifier or the raw token/owner secret.
  const stored = JSON.stringify([...store.records.values(), ...store.registrations.values()]);
  assert.ok(!stored.includes('+972500000000'));
  assert.ok(!stored.includes(token) && !stored.includes(owner));

  // Public state never exposes registrations.
  r = await call(handle, 'GET', `/api/public/${token}`);
  assert.ok(!('registrations' in r.json));

  // Owner fetch requires the capability and returns ciphertext only.
  r = await call(handle, 'GET', `/api/owner/${token}`, { headers: { 'x-beatdrop-owner': randomToken() } });
  assert.equal(r.status, 404);
  r = await call(handle, 'GET', `/api/owner/${token}`, { headers: { 'x-beatdrop-owner': owner } });
  assert.equal(r.json.registrations.length, 1);
  assert.deepEqual(await decryptRegistration(token, keys.pair.privateKey, r.json.registrations[0]), payload);

  // Publish only an allowlisted provider link; same link retries safely.
  r = await call(handle, 'POST', `/api/publish/${token}`,
    { headers: { 'x-beatdrop-owner': owner }, body: { link: 'https://example.invalid/video' } });
  assert.equal(r.status, 400);
  const link = 'https://photos.app.goo.gl/Synthetic_123';
  for (let i = 0; i < 2; i++) {
    r = await call(handle, 'POST', `/api/publish/${token}`,
      { headers: { 'x-beatdrop-owner': owner }, body: { link } });
    assert.equal(r.status, 200);
  }
  r = await call(handle, 'POST', `/api/publish/${token}`,
    { headers: { 'x-beatdrop-owner': owner }, body: { link: 'https://photos.app.goo.gl/Other_456' } });
  assert.equal(r.status, 409);
  r = await call(handle, 'GET', `/api/public/${token}`);
  assert.deepEqual([r.json.ready, r.json.link], [true, link]);

  // Revoke hides the page and deletes registrations.
  r = await call(handle, 'POST', `/api/revoke/${token}`, { headers: { 'x-beatdrop-owner': owner }, body: {} });
  assert.equal(r.status, 200);
  r = await call(handle, 'GET', `/api/public/${token}`);
  assert.equal(r.status, 404);
  r = await call(handle, 'GET', `/api/owner/${token}`, { headers: { 'x-beatdrop-owner': owner } });
  assert.deepEqual([r.json.revoked, r.json.registrations.length], [true, 0]);
});

test('expiry, page, validation and rate limiting', async () => {
  const { handle, advance } = setup();
  const token = randomToken();
  const owner = randomToken();
  const keys = await ownerKeys();
  await call(handle, 'POST', `/api/reserve/${token}`,
    { headers: { 'x-beatdrop-owner': owner }, body: { publicKey: keys.publicKey } });

  let r = await call(handle, 'GET', `/v/${token}`);
  assert.equal(r.status, 200);
  assert.match(r.body, /WhatsApp/);
  assert.match(r.body, /Instagram/);
  assert.match(r.body, /consent/);
  r = await call(handle, 'GET', '/recipient.js');
  assert.match(r.body, /beatdrop-registration-v1/);

  r = await call(handle, 'POST', `/api/register/${token}`,
    { body: { ephemeralKey: 'nope', iv: 'x', ciphertext: 'y' } });
  assert.equal(r.status, 400);
  r = await call(handle, 'POST', `/api/reserve/${randomToken()}`,
    { headers: { 'x-beatdrop-owner': owner }, body: { publicKey: 'nope' } });
  assert.equal(r.status, 400);

  advance(7 * 24 * 3600 * 1000 + 1);
  r = await call(handle, 'GET', `/api/public/${token}`);
  assert.equal(r.status, 404);

  // Reserve rate limit: 30/hour/IP.
  for (let i = 0; i < 30; i++) {
    r = await call(handle, 'POST', `/api/reserve/${randomToken()}`,
      { headers: { 'x-beatdrop-owner': owner }, body: { publicKey: keys.publicKey }, ip: '192.0.2.99' });
    assert.equal(r.status, 200);
  }
  r = await call(handle, 'POST', `/api/reserve/${randomToken()}`,
    { headers: { 'x-beatdrop-owner': owner }, body: { publicKey: keys.publicKey }, ip: '192.0.2.99' });
  assert.equal(r.status, 429);
});

test('create key gates reserve when configured (self-host)', async () => {
  const { handle } = setup({ createKey: 'synthetic-create-key-0123456789' });
  const keys = await ownerKeys();
  let r = await call(handle, 'POST', `/api/reserve/${randomToken()}`,
    { headers: { 'x-beatdrop-owner': randomToken() }, body: { publicKey: keys.publicKey } });
  assert.equal(r.status, 403);
  r = await call(handle, 'POST', `/api/reserve/${randomToken()}`, {
    headers: { 'x-beatdrop-owner': randomToken(), 'x-beatdrop-create': 'synthetic-create-key-0123456789' },
    body: { publicKey: keys.publicKey },
  });
  assert.equal(r.status, 200);
});
