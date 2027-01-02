const CANONICAL = 'https://beatdrop.web.app';
const QR_ORIGINS = new Set([CANONICAL,'https://beatdrop.firebaseapp.com','https://beatdrop-qr.web.app','https://beatdrop-qr.firebaseapp.com']);
export function parseVideoLink(value) {
  if (typeof value !== 'string' || value.length > 2000) return null;
  try {
    const url = new URL(value.trim());
    if (!QR_ORIGINS.has(url.origin) || url.username || url.password || url.search || url.hash) return null;
    const match = /^\/(qr|v)\/([A-Za-z0-9_-]{43})$/.exec(url.pathname);
    if (!match || (url.origin.includes('beatdrop-qr.') && match[1] !== 'v')) return null;
    return CANONICAL + '/qr/' + match[2];
  } catch { return null; }
}
if (typeof document !== 'undefined') {
  const form = document.getElementById('open-video');
  form?.addEventListener('submit', event => {
    event.preventDefault();
    const field = document.getElementById('video-url');
    const message = document.getElementById('video-message');
    const target = parseVideoLink(field.value);
    if (!target) { message.textContent = 'Enter a valid BeatDrop video link.'; field.focus(); return; }
    field.value = ''; message.textContent = ''; window.location.assign(target);
  });
}
