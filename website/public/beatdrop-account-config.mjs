// Exact public Web Firebase client config for the BeatDrop account project. Never use QR project config.
export const CANONICAL_ORIGIN = "https://beatdrop.web.app";
export const ACCOUNT_APP_NAME = "beatdrop-account";
export const BEATDROP_CONFIG = Object.freeze({
  "apiKey": "AIzaSyA0MowTooWFR_QP4SFXjwrOU6P1aMBtiMs",
  "authDomain": "beatdrop-preview.firebaseapp.com",
  "projectId": "beatdrop-preview",
  "messagingSenderId": "879802915798",
  "appId": "1:879802915798:web:5267da14687f80b0c1e3e277"
});
export function exactAccountApp(origin, app) {
  return origin === CANONICAL_ORIGIN && app?.name === ACCOUNT_APP_NAME &&
    Object.entries(BEATDROP_CONFIG).every(([key, value]) => app.options?.[key] === value);
}
