'use strict';
// Recipient page for a BeatDrop QR on Firestore (#6). Same encryption as
// the Vercel resolver page: the identifier is encrypted in the browser to
// the per-QR public key; Firestore stores ciphertext only. Transport is
// the Firestore REST API directly (Spark plan has no Cloud Functions);
// firestore.rules enforces who may read/write what.
const tokenMatch = /^\/(?:qr|v)\/([A-Za-z0-9_-]{43})$/.exec(location.pathname);
const token = tokenMatch ? tokenMatch[1] : null;
const statusEl = document.getElementById('status'), form = document.getElementById('form'),
  watch = document.getElementById('watch');
const channelEl = document.getElementById('channel'), identifierEl = document.getElementById('identifier');
const labelEl = document.getElementById('identifier-label'), consentText = document.getElementById('consent-text');
let publicKey = null, registered = false, terminal = false, config = null, tokenHash = null;
const CHANNELS = {
  whatsapp: { label: 'WhatsApp number (international)', type: 'tel', autocomplete: 'tel', placeholder: '+972…', name: 'WhatsApp',
    normalize: v => { const d = v.replace(/[^0-9+]/g, ''); return /^\+[1-9][0-9]{7,14}$/.test(d) ? d : null; } },
  instagram: { label: 'Instagram handle', type: 'text', autocomplete: 'off', placeholder: '@your.handle', name: 'Instagram',
    normalize: v => { const h = v.trim().replace(/^@/, '').toLowerCase();
      return /^[a-z0-9._]{1,30}$/.test(h) && !h.startsWith('.') && !h.endsWith('.') && !h.includes('..') ? h : null; } },
  email: { label: 'Email address', type: 'email', autocomplete: 'email', placeholder: 'you@example.com', name: 'email',
    normalize: v => { const e = v.trim().toLowerCase();
      return e.length <= 254 && /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(e) ? e : null; } }
};
function hideWatch() { watch.hidden = true; watch.removeAttribute('href'); }
function setStatus(m) { if (statusEl.textContent !== m) statusEl.textContent = m; }
function syncChannel() {
  const c = CHANNELS[channelEl.value];
  labelEl.textContent = c.label; identifierEl.type = c.type;
  identifierEl.autocomplete = c.autocomplete; identifierEl.placeholder = c.placeholder;
  consentText.textContent = "I agree to receive this video's link from the photographer by " + c.name +
    ". My details are encrypted for the photographer's phone and used for this video only.";
}
channelEl.addEventListener('change', syncChannel); syncChannel();
function b64u(bytes) { let s = ''; for (const b of new Uint8Array(bytes)) s += String.fromCharCode(b);
  return btoa(s).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, ''); }
function unb64u(text) { const s = atob(text.replace(/-/g, '+').replace(/_/g, '/'));
  return Uint8Array.from(s, c => c.charCodeAt(0)); }
async function sha256Hex(text) {
  const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(text));
  return [...new Uint8Array(digest)].map(b => b.toString(16).padStart(2, '0')).join('');
}
async function init() {
  // Firebase Hosting serves the web config at this reserved URL.
  const r = await fetch('/__/firebase/init.json', { cache: 'no-store' });
  if (!r.ok) throw Error('config');
  config = await r.json();
  tokenHash = await sha256Hex(token);
}
function docUrl(path) {
  return 'https://firestore.googleapis.com/v1/projects/' + config.projectId +
    '/databases/(default)/documents/' + path + '?key=' + config.apiKey;
}
async function encryptRegistration(channel, identifier) {
  const subtle = crypto.subtle, enc = new TextEncoder();
  const ownerKey = await subtle.importKey('spki', unb64u(publicKey),
    { name: 'ECDH', namedCurve: 'P-256' }, false, []);
  const ephemeral = await subtle.generateKey({ name: 'ECDH', namedCurve: 'P-256' }, true, ['deriveBits']);
  const shared = await subtle.deriveBits({ name: 'ECDH', public: ownerKey }, ephemeral.privateKey, 256);
  const hkdf = await subtle.importKey('raw', shared, 'HKDF', false, ['deriveKey']);
  const aes = await subtle.deriveKey({ name: 'HKDF', hash: 'SHA-256', salt: enc.encode(token),
    info: enc.encode('beatdrop-registration-v1') }, hkdf,
    { name: 'AES-GCM', length: 256 }, false, ['encrypt']);
  const iv = crypto.getRandomValues(new Uint8Array(12));
  const plaintext = enc.encode(JSON.stringify(
    { channel, identifier, consent: true, consentEpochMillis: Date.now() }));
  const ciphertext = await subtle.encrypt(
    { name: 'AES-GCM', iv, additionalData: enc.encode(token) }, aes, plaintext);
  return { ephemeralKey: b64u(await subtle.exportKey('spki', ephemeral.publicKey)),
    iv: b64u(iv), ciphertext: b64u(ciphertext) };
}
async function check() {
  if (terminal) return;
  try {
    if (!config) await init();
    const response = await fetch(docUrl('qr/' + tokenHash), { cache: 'no-store' });
    if (terminal) return;
    if (response.status === 404 || response.status === 403) {
      terminal = true; form.hidden = true; hideWatch();
      setStatus('This video is unavailable or expired. Ask the photographer for a new link.');
      return;
    }
    if (!response.ok) throw Error();
    const fields = (await response.json()).fields || {};
    if (terminal) return;
    publicKey = fields.publicKey && fields.publicKey.stringValue || null;
    const state = fields.state && fields.state.stringValue;
    if (state === 'revoked') {
      terminal = true; form.hidden = true; hideWatch();
      setStatus('This video is unavailable or expired. Ask the photographer for a new link.');
      return;
    }
    if (state === 'ready' && fields.link) {
      watch.href = fields.link.stringValue; watch.hidden = false;
      setStatus(registered ? 'Registered. Your video is ready.' : 'Your video is ready.');
    } else {
      hideWatch();
      setStatus(registered ? 'Registered. Waiting for your video…'
        : 'Your video is being prepared. Register below or wait here.');
    }
    form.hidden = registered || !publicKey;
    setTimeout(check, 10000);
  } catch { if (!terminal) { setStatus('Connection unavailable. Retrying…'); setTimeout(check, 10000); } }
}
form.addEventListener('submit', async e => {
  e.preventDefault();
  if (terminal || registered || !publicKey) return;
  const channel = channelEl.value;
  const identifier = CHANNELS[channel].normalize(identifierEl.value);
  if (!identifier) { setStatus('Check the details you entered and try again.'); return; }
  if (!document.getElementById('consent').checked) {
    setStatus('Please tick the consent box to register.'); return;
  }
  try {
    const payload = await encryptRegistration(channel, identifier);
    const body = { fields: {
      ephemeralKey: { stringValue: payload.ephemeralKey },
      iv: { stringValue: payload.iv },
      ciphertext: { stringValue: payload.ciphertext },
      receivedAt: { timestampValue: new Date().toISOString() }
    } };
    const r = await fetch(docUrl('qr/' + tokenHash + '/registrations'),
      { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) });
    if (!r.ok) { setStatus('Registration failed. Try again.'); return; }
    registered = true; form.hidden = true; identifierEl.value = '';
    setStatus(watch.hidden ? 'Registered. Waiting for your video…' : 'Registered. Your video is ready.');
  } catch { setStatus('Registration failed. Try again.'); }
});
if (token) check();
else { terminal = true; form.hidden = true; hideWatch(); setStatus('Open a valid BeatDrop video link.'); }
