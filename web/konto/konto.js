const AUTH='/auth',API='/rest';
const $=s=>document.querySelector(s);
let jwt=null,jwtAt=0,mode='in',mail='',me=null;
async function http(url,{method='POST',body,headers={},cred=false}={}){
 const r=await fetch(url,{method,credentials:cred?'include':'omit',headers:{'Content-Type':'application/json',...headers},body:body===undefined?undefined:JSON.stringify(body)});
 const t=await r.text();let j=null;try{j=t?JSON.parse(t):null}catch(_){}
 return{ok:r.ok,code:r.status,j,h:r.headers}}
const post=(p,b)=>http(AUTH+p,{body:b,cred:true});
async function getJwt(force){
 if(!force&&jwt&&Date.now()-jwtAt<600000)return jwt;
 let r=await http(AUTH+'/get-session',{method:'GET',cred:true});
 let t=r.h.get('set-auth-jwt');
 if(!t){r=await http(AUTH+'/token',{method:'GET',cred:true});t=r.ok&&r.j&&r.j.token}
 if(t){jwt=t;jwtAt=Date.now();return t}return null}
const rpc=async(fn,b)=>{const t=await getJwt();if(!t)throw new Error('login');
 const r=await http(API+'/rpc/'+fn,{body:b||{},headers:{Authorization:'Bearer '+t}});if(!r.ok)throw new Error((r.j&&r.j.message)||r.code);return r.j};
const msgOf=r=>{const m=(r.j&&(r.j.message||r.j.error))||'';
 if(r.code===401||/invalid (email|password)/i.test(m))return'E-Mail oder Passwort falsch.';
 if(/exist|already/i.test(m))return'Zu dieser E-Mail gibt es schon ein Konto. Melde dich an.';
 if(/password/i.test(m)&&/short|least|length|weak/i.test(m))return'Das Passwort ist zu kurz.';
 if(/otp|code/i.test(m))return'Der Code stimmt nicht oder ist abgelaufen.';
 if(r.code===429)return'Zu viele Versuche. Warte kurz.';return'Das hat nicht geklappt ('+r.code+(m?': '+m:'')+').'};
function show(id){$('#dash').hidden=id!=='dash';$('#tor').hidden=id==='dash';for(const s of['auth','verify','fsec'])$('#'+s).hidden=s!==id}
function say(id,t){$('#'+id).textContent=t}
// Linked liest die Sprache im selben Browser aus diesem Eintrag. Es gibt ihn nur, solange man angemeldet ist.
function merkeSprache(l){try{l===undefined?localStorage.removeItem('vici-sprache'):localStorage.setItem('vici-sprache',JSON.stringify(l||''))}catch(_){}}
async function ladeSprache(){try{const l=await rpc('sprache');$('#sprache').value=l||'';merkeSprache(l)}catch(_){$('.spr').hidden=true}}
$('#sprache').onchange=async e=>{const l=e.target.value||null;try{await rpc('set_sprache',{p_sprache:l});merkeSprache(l);say('pmsg','Sprache gespeichert.')}catch(_){say('pmsg','Die Sprache konnte nicht gespeichert werden.')}};
function paint(m){me=m;$('#rm').hidden=!m.avatar;show('dash');Dash.zeige(m)}
async function load(){if(!await getJwt()){merkeSprache();show('auth');return}
 try{let m=await rpc('me');
  for(let i=0;i<3&&(!m||!m.email);i++){await new Promise(r=>setTimeout(r,900));await getJwt(true);m=await rpc('me')}
  if(!m||!m.email){show('auth');say('msg','Anmeldung ok, aber das Konto konnte nicht geladen werden. Bitte Seite neu laden.');return}
  paint(m);ladeSprache()}catch(e){console.error(e);show('auth');say('msg','Dein Konto konnte nicht geladen werden. Bitte Seite neu laden.')}}
async function afterSignIn(){
 if(!await getJwt(true)){say('msg','Anmeldung ok, aber die Sitzung konnte nicht gestartet werden. Erlaube Cookies für diese Seite.');return}
 say('msg','');await load()}
$('#swap').onclick=()=>{mode=mode==='in'?'up':'in';$('#go').textContent=mode==='in'?'Anmelden':'Konto erstellen';
 $('#swap').textContent=mode==='in'?'Noch kein Konto? Konto erstellen':'Schon ein Konto? Anmelden';say('msg','')};
$('#authform').addEventListener('submit',async e=>{e.preventDefault();const b=$('#go');b.disabled=true;say('msg','Einen Moment …');
 mail=$('#mail').value.trim();const pw=$('#pw').value;
 try{if(mode==='up'){const r=await post('/sign-up/email',{email:mail,password:pw,name:mail.split('@')[0].slice(0,24)||'Player'});
   if(r.ok){const s=await post('/sign-in/email',{email:mail,password:pw});
    if(s.ok){$('#pw').value='';await afterSignIn()}else say('msg',msgOf(s))}else say('msg',msgOf(r))}
  else{const r=await post('/sign-in/email',{email:mail,password:pw});
   if(r.ok){$('#pw').value='';await afterSignIn()}
   else if(r.code===403&&/verif/i.test(JSON.stringify(r.j)||'')){await post('/email-otp/send-verification-otp',{email:mail,type:'email-verification'});say('msg','');$('#vmail').textContent=mail;show('verify')}
   else say('msg',msgOf(r))}}
 catch(_){say('msg','Keine Verbindung. Versuch es später.')}b.disabled=false});
$('#verifyform').addEventListener('submit',async e=>{e.preventDefault();
 try{const r=await post('/email-otp/verify-email',{email:mail,otp:$('#otp').value.trim()});
  if(!r.ok){say('vmsg',msgOf(r));return}
  $('#otp').value='';const s=await post('/sign-in/email',{email:mail,password:$('#pw').value||''});
  if(s.ok){$('#pw').value='';await afterSignIn()}else{show('auth');mode='in';say('msg','E-Mail bestätigt. Melde dich jetzt an.')}}
 catch(_){say('vmsg','Keine Verbindung.')}});
$('#resend').onclick=async()=>{try{const r=await post('/email-otp/send-verification-otp',{email:mail,type:'email-verification'});say('vmsg',r.ok?'Neuer Code ist unterwegs.':msgOf(r))}catch(_){say('vmsg','Keine Verbindung.')}};
$('#forgot').onclick=async()=>{mail=$('#mail').value.trim();if(!mail){say('msg','Trag oben deine E-Mail ein.');return}
 try{const r=await post('/email-otp/send-verification-otp',{email:mail,type:'forget-password'});if(!r.ok){say('msg',msgOf(r));return}}catch(_){say('msg','Keine Verbindung.');return}
 say('msg','');$('#fmail').textContent=mail;show('fsec')};
$('#forgotform').addEventListener('submit',async e=>{e.preventDefault();
 try{const r=await post('/email-otp/reset-password',{email:mail,otp:$('#fotp').value.trim(),password:$('#fpw').value});
  if(!r.ok){say('fmsg',msgOf(r));return}
  $('#fotp').value='';const pw=$('#fpw').value;$('#fpw').value='';
  const s=await post('/sign-in/email',{email:mail,password:pw});if(s.ok)await afterSignIn();else{show('auth');say('msg','Passwort gespeichert. Melde dich an.')}}
 catch(_){say('fmsg','Keine Verbindung.')}});
$('#logout').onclick=async()=>{try{await post('/sign-out',{})}catch(_){}jwt=null;merkeSprache();location.reload()};
$('#export').onclick=()=>{const a=document.createElement('a');a.href=URL.createObjectURL(new Blob([JSON.stringify(me,(k,v)=>k==='avatar'?undefined:v,2)],{type:'application/json'}));a.download='vici-daten.json';a.click();URL.revokeObjectURL(a.href)};
async function setAvatar(v){try{await rpc('set_avatar',{p_avatar:v});me.avatar=v;paint(me);say('pmsg','')}catch(_){say('pmsg','Das Bild konnte nicht gespeichert werden.')}}
$('#file').onchange=e=>{const f=e.target.files[0];e.target.value='';if(!f)return;
 const img=new Image(),u=URL.createObjectURL(f);
 img.onload=()=>{const n=256,c=document.createElement('canvas');c.width=c.height=n;const s=Math.min(img.width,img.height);
  c.getContext('2d').drawImage(img,(img.width-s)/2,(img.height-s)/2,s,s,0,0,n,n);URL.revokeObjectURL(u);setAvatar(c.toDataURL('image/jpeg',.85))};
 img.onerror=()=>{URL.revokeObjectURL(u);say('pmsg','Das ist kein Bild.')};img.src=u};
$('#rm').onclick=()=>setAvatar(null);
load();
