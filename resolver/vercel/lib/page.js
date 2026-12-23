// Recipient page for a BeatDrop QR. Served by the resolver at /v/<token>.
// The identifier is encrypted in the browser to the per-QR public key that
// BeatDrop registered; the resolver only ever stores ciphertext.
export const PAGE = `<!doctype html><html lang="en"><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>BeatDrop • Your video</title>
<style>body{font:16px system-ui;background:#f8f6ff;color:#241c32;margin:0;padding:24px}main{max-width:420px;margin:8vh auto;background:white;border-radius:24px;padding:24px;box-shadow:0 8px 36px #251c3214}input,button,select{font:inherit;padding:12px;border-radius:12px}input[type=text],input[type=tel],input[type=email],select{box-sizing:border-box;width:100%;border:1px solid #aaa;margin-top:6px}button{background:#6750a4;color:white;border:0;width:100%;margin:16px 0;cursor:pointer}#watch{display:block;text-align:center;background:#6750a4;color:white;padding:14px;border-radius:12px;text-decoration:none;margin:16px 0}label{display:block;margin-top:16px}.hint{color:#5b5470;font-size:14px}</style>
<main><h1>Your BeatDrop video</h1><p id="status" role="status" aria-atomic="true">Checking video…</p><a id="watch" hidden>Open video</a>
<form id="form" hidden>
<label for="channel">Send me the link by</label>
<select id="channel">
<option value="whatsapp">WhatsApp</option>
<option value="instagram">Instagram</option>
<option value="email">Email</option>
</select>
<label for="identifier" id="identifier-label">WhatsApp number (international)</label>
<input id="identifier" type="tel" autocomplete="tel" placeholder="+972…" required>
<label><input id="consent" type="checkbox" required> <span id="consent-text">I agree to receive this video's link from the photographer by WhatsApp. My details are encrypted for the photographer's phone and used for this video only.</span></label>
<button>Register for this video</button>
<p class="hint">Or just keep this page open or bookmark it: it shows the video when the link is ready. This page and any registration expire after seven days.</p>
</form></main>
<script src="/recipient.js" defer></script></html>`;

export const JS = `'use strict';
const token=location.pathname.split('/').pop();
const statusEl=document.getElementById('status'),form=document.getElementById('form'),watch=document.getElementById('watch');
const channelEl=document.getElementById('channel'),identifierEl=document.getElementById('identifier');
const labelEl=document.getElementById('identifier-label'),consentText=document.getElementById('consent-text');
let publicKey=null,registered=false,terminal=false;
const CHANNELS={
 whatsapp:{label:'WhatsApp number (international)',type:'tel',autocomplete:'tel',placeholder:'+972…',name:'WhatsApp',
  normalize:v=>{const d=v.replace(/[^0-9+]/g,'');return /^\\+[1-9][0-9]{7,14}$/.test(d)?d:null;}},
 instagram:{label:'Instagram handle',type:'text',autocomplete:'off',placeholder:'@your.handle',name:'Instagram',
  normalize:v=>{const h=v.trim().replace(/^@/,'').toLowerCase();return /^[a-z0-9._]{1,30}$/.test(h)&&!h.startsWith('.')&&!h.endsWith('.')&&!h.includes('..')?h:null;}},
 email:{label:'Email address',type:'email',autocomplete:'email',placeholder:'you@example.com',name:'email',
  normalize:v=>{const e=v.trim().toLowerCase();return e.length<=254&&/^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$/.test(e)?e:null;}}
};
function setStatus(message){if(statusEl.textContent!==message)statusEl.textContent=message;}
function syncChannel(){
 const c=CHANNELS[channelEl.value];
 labelEl.textContent=c.label;identifierEl.type=c.type;
 identifierEl.autocomplete=c.autocomplete;identifierEl.placeholder=c.placeholder;
 consentText.textContent="I agree to receive this video's link from the photographer by "+c.name+". My details are encrypted for the photographer's phone and used for this video only.";
}
channelEl.addEventListener('change',syncChannel);syncChannel();
function b64u(bytes){let s='';for(const b of new Uint8Array(bytes))s+=String.fromCharCode(b);return btoa(s).replace(/\\+/g,'-').replace(/\\//g,'_').replace(/=+$/,'');}
function unb64u(text){const s=atob(text.replace(/-/g,'+').replace(/_/g,'/'));return Uint8Array.from(s,c=>c.charCodeAt(0));}
async function encryptRegistration(channel,identifier){
 const subtle=crypto.subtle,enc=new TextEncoder();
 const ownerKey=await subtle.importKey('spki',unb64u(publicKey),{name:'ECDH',namedCurve:'P-256'},false,[]);
 const ephemeral=await subtle.generateKey({name:'ECDH',namedCurve:'P-256'},true,['deriveBits']);
 const shared=await subtle.deriveBits({name:'ECDH',public:ownerKey},ephemeral.privateKey,256);
 const hkdf=await subtle.importKey('raw',shared,'HKDF',false,['deriveKey']);
 const aes=await subtle.deriveKey({name:'HKDF',hash:'SHA-256',salt:enc.encode(token),
   info:enc.encode('beatdrop-registration-v1')},hkdf,{name:'AES-GCM',length:256},false,['encrypt']);
 const iv=crypto.getRandomValues(new Uint8Array(12));
 const plaintext=enc.encode(JSON.stringify({channel,identifier,consent:true,consentEpochMillis:Date.now()}));
 const ciphertext=await subtle.encrypt({name:'AES-GCM',iv,additionalData:enc.encode(token)},aes,plaintext);
 return {ephemeralKey:b64u(await subtle.exportKey('spki',ephemeral.publicKey)),iv:b64u(iv),ciphertext:b64u(ciphertext)};
}
async function check(){
 if(terminal)return;
 try{
  const response=await fetch('/api/public/'+token,{cache:'no-store'});
  if(terminal)return;
  if(response.status===404){terminal=true;form.hidden=true;
   setStatus('This video is unavailable or expired. Ask the photographer for a new link.');return;}
  if(!response.ok)throw Error();
  const data=await response.json();
  if(terminal)return;
  publicKey=data.publicKey||null;
  if(data.ready){watch.href=data.link;watch.hidden=false;
   setStatus(registered?'Registered. Your video is ready.':'Your video is ready.');}
  else setStatus(registered?'Registered. Waiting for your video…':'Your video is being prepared. Register below or wait here.');
  form.hidden=registered||!publicKey;
  setTimeout(check,10000);
 }catch{if(!terminal){setStatus('Connection unavailable. Retrying…');setTimeout(check,10000);}}
}
form.addEventListener('submit',async e=>{
 e.preventDefault();
 if(terminal||registered||!publicKey)return;
 const channel=channelEl.value;
 const identifier=CHANNELS[channel].normalize(identifierEl.value);
 if(!identifier){setStatus('Check the details you entered and try again.');return;}
 if(!document.getElementById('consent').checked){setStatus('Please tick the consent box to register.');return;}
 try{
  const payload=await encryptRegistration(channel,identifier);
  const r=await fetch('/api/register/'+token,{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(payload)});
  if(!r.ok){const data=await r.json().catch(()=>({}));setStatus(data.error||'Registration failed. Try again.');return;}
  registered=true;form.hidden=true;identifierEl.value='';
  setStatus(watch.hidden?'Registered. Waiting for your video…':'Registered. Your video is ready.');
 }catch{setStatus('Registration failed. Try again.');}
});
check();`;
