import {exactAccountApp, BEATDROP_CONFIG} from "./beatdrop-account-config.mjs";

// Thin production controller for the exact Firebase Auth instance. SDK is injected only to allow
// local deterministic tests; real entry passes the pinned official modular SDK. No Firestore.
export function createFirebaseWebAccount({origin, auth, sdk}) {
  let phase = "checking", epoch = 0, lease = null, verifiedUser = null, label = "", message = "", disposed = false;
  const subscribers = new Set();
  let unsubscribe = () => {};
  const trusted = () => !disposed && exactAccountApp(origin, auth?.app);
  const publish = () => {
    const state = Object.freeze({phase, label, message});
    for (const listener of subscribers) listener(state);
  };
  function set(next, info = "") {
    phase = next; message = info; if (next !== "signed-in") { lease = null; verifiedUser = null; label = ""; }
    publish();
  }
  function invalidate(next, info = "") {
    epoch++; lease = null; label = ""; set(next, info);
  }
  function blocked() { invalidate("blocked", "Account could not be verified. Sign out before trying again."); }
  async function prove(user, generation) {
    if (!trusted() || !user || typeof user.uid !== "string" ||
        !/^[A-Za-z0-9_-]{1,128}$/.test(user.uid)) return null;
    let evidence;
    try { evidence = await user.getIdTokenResult(); } catch { return null; }
    const claims = evidence?.claims;
    if (!trusted() || generation !== epoch || auth.currentUser !== user || !claims ||
        claims.aud !== BEATDROP_CONFIG.projectId ||
        claims.iss !== "https://securetoken.google.com/" + BEATDROP_CONFIG.projectId ||
        claims.sub !== user.uid || claims.firebase?.sign_in_provider !== "google.com") return null;
    // Identity comes from the SDK current UID and its Firebase token claims, never from picker/email.
    const display = user.emailVerified === true && typeof user.email === "string" && user.email.length <= 254
      && !/[\x00-\x1f\x7f]/.test(user.email) ? user.email : "";
    return Object.freeze({uid:user.uid, display, user});
  }
  function accept(identity, generation) {
    if (!trusted() || generation !== epoch || !identity || auth.currentUser !== identity.user) return false;
    verifiedUser = identity.user; lease = Object.freeze({uid:identity.uid});
    label = identity.display; set("signed-in");
    return true;
  }
  async function observe(user) {
    if (!trusted()) { blocked(); return; }
    // Explicit operations own their own proof fence; observer events cannot resurrect a lease.
    if (phase === "signing-in" || phase === "clearing" || phase === "blocked") return;
    if (auth.currentUser !== user) return; // stale observer event, not current SDK authority
    invalidate("checking");
    const generation = epoch;
    if (user === null && auth.currentUser === null) { set("guest"); return; }
    const identity = await prove(user, generation);
    if (generation !== epoch || !trusted()) return;
    if (!accept(identity, generation)) blocked();
  }
  if (trusted()) {
    try { unsubscribe = sdk.onAuthStateChanged(auth, user => { void observe(user); }, () => blocked()); }
    catch { blocked(); }
  } else set("unavailable", "Account configuration is unavailable.");
  async function signIn() {
    if (!trusted() || phase !== "guest" || auth.currentUser !== null) return false;
    invalidate("signing-in");
    const generation = epoch;
    try {
      const provider = new sdk.GoogleAuthProvider();
      provider.setCustomParameters({prompt:"select_account"});
      // Invoked directly by the explicit button event, before any await. No addScope call.
      const result = await sdk.signInWithPopup(auth, provider);
      const identity = await prove(result?.user, generation);
      if (generation !== epoch || !trusted()) return false;
      if (!accept(identity, generation)) { blocked(); return false; }
      return true;
    } catch {
      if (generation === epoch && trusted()) {
        if (auth.currentUser === null) set("guest", "Sign-in did not finish. You can try again.");
        else blocked();
      }
      return false;
    }
  }
  async function signOut() {
    if (!trusted() || !["signed-in","blocked"].includes(phase)) return false;
    invalidate("clearing"); // Revocation precedes async SDK sign-out.
    const generation = epoch;
    try {
      await sdk.signOut(auth);
      if (!trusted() || generation !== epoch || auth.currentUser !== null) {
        if (generation === epoch) blocked();
        return false;
      }
      set("guest"); return true;
    } catch { if (generation === epoch && trusted()) blocked(); return false; }
  }
  return Object.freeze({
    subscribe(listener) { subscribers.add(listener); listener(Object.freeze({phase,label,message}));
      return () => subscribers.delete(listener); },
    signIn, signOut,
    ownerLease: () => trusted() && phase === "signed-in" && auth.currentUser === verifiedUser && auth.currentUser?.uid === lease?.uid ? lease : null,
    owns: expected => expected !== null && expected !== undefined && lease === expected &&
      trusted() && phase === "signed-in" && auth.currentUser === verifiedUser && auth.currentUser?.uid === lease.uid,
    dispose() { if (disposed) return; disposed = true; epoch++; lease = null; verifiedUser = null; label = ""; unsubscribe(); subscribers.clear(); }
  });
}
