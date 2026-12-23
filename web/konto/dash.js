/* Zeichnet das Dashboard.
   Dash.zeige(konto) erwartet, was vici.me() liefert:
   {email, avatar, since, apps:[{app:'silence',points,friends,...}], tage:[...]}
   tage ist optional: bis zu 30 Einträge, ältester zuerst. Jedes Feld darf fehlen.
   {tag:'2026-12-23', scr, lock, att, schlaf:[von,bis], schritte, ziel, kcal, puls, ruhe, hrv, kg,
    sperren:[[von,bis,name]], sport:[[von,bis,name]], bots:[[min,name]], geteilt:[[min,name]]}
   Zeiten in Minuten ab Mitternacht, scr und lock in Minuten. */
const Dash=(()=>{
const $=s=>document.querySelector('#dash '+s);
const el=(t,c,...k)=>{const n=document.createElement(t);if(c)n.className=c;n.append(...k.filter(x=>x!=null));return n};
const knopf=(c,name,tun,...k)=>{const b=el('button',c,...k);b.type='button';if(name)b.setAttribute('aria-label',name);b.onclick=tun;return b};
const nf=new Intl.NumberFormat('de-DE',{maximumFractionDigits:1});
const uhr=m=>{m=((Math.round(m)%1440)+1440)%1440;return String(Math.floor(m/60)).padStart(2,'0')+':'+String(m%60).padStart(2,'0')};
const teile=m=>{m=Math.round(m);const h=Math.floor(m/60);return h?[[h,'h'],[m%60,'min']]:[[m,'min']]};
const dauer=m=>teile(m).filter((p,i)=>!i||p[0]).map(p=>p.join(' ')).join(' ');
const schlafMin=t=>t.schlaf?t.schlaf[1]-t.schlaf[0]:null;
const datum=t=>{const[y,m,d]=t.tag.split('-');return new Date(+y,m-1,+d)};
const WT=['So','Mo','Di','Mi','Do','Fr','Sa'];
const mittel=a=>{a=a.filter(x=>x!=null);return a.length?a.reduce((x,y)=>x+y,0)/a.length:null};
const APPS={
 silence:['Silence','Bildschirmzeit, Sperren, abgefangene Öffnungen und dein Rang.','/silence'],
 heart:['Heart Beat','Schritte, Schlaf, Puls und Gewicht.','/heartbeat'],
 getout:['Get Out','Was deine Bots erledigt haben und was als Nächstes läuft.','/getout'],
 linked:['Linked','Was du zwischen deinen Geräten geteilt hast.','/link']};
const MASSE={
 schlaf:['Schlaf',schlafMin,dauer,'geschlafen',['länger','kürzer']],
 schritte:['Schritte',t=>t.schritte,v=>nf.format(Math.round(v)),'gemacht',['mehr','weniger']],
 lock:['Gesperrt',t=>t.lock,dauer,'gesperrt',['länger','kürzer']]};
let K,T,W,wahl,mass='schlaf',erst=true;

function zahl(ziel,wert,art){ // große Zahl mit kleinen Einheiten
 const mal=v=>ziel.replaceChildren(...(art==='dauer'?teile(v).flatMap(([z,e])=>[String(z),el('i','',e)]):[nf.format(Math.round(v))]));
 if(wert==null){ziel.textContent='–';return}
 if(!erst||matchMedia('(prefers-reduced-motion:reduce)').matches){mal(wert);return}
 const t0=performance.now();const lauf=n=>{if(!ziel.isConnected)return;const t=Math.min(1,Math.max(0,(n-t0)/1400));mal(wert*(1-(1-t)**3));if(t<1)requestAnimationFrame(lauf)};mal(0);requestAnimationFrame(lauf)}
function abstand(v,alle,fmt,[mehr,weniger]){const m=mittel(alle);if(v==null||m==null||alle.filter(x=>x!=null).length<3)return'';
 const d=v-m;return Math.abs(d)<m*.03?'wie sonst':fmt(Math.abs(d))+' '+(d>0?mehr:weniger)+' als sonst'}
const istHeute=t=>datum(t).toDateString()===new Date().toDateString();
const app=n=>(K.apps||[]).find(a=>a.app===n);
const hat=f=>T.some(t=>t[f]!=null&&(!Array.isArray(t[f])||t[f].length));

function kopf(){
 const name=(app('silence')||{}).name||(app('mohamed')||{}).name||(K.email||'').split('@')[0];
 $('.hallo').textContent='Hallo '+name;
 const b=$('.bild');b.replaceChildren();if(K.avatar){const i=el('img');i.src=K.avatar;i.alt='';b.append(i)}else b.textContent=(name[0]||'?').toUpperCase();
 $('.woche').hidden=!T.length;
 $('.woche').replaceChildren(...W.map(t=>{const d=datum(t);const k=knopf('',d.toLocaleDateString('de-DE',{weekday:'long',day:'numeric',month:'long'}),()=>waehle(t),WT[d.getDay()],el('b','',String(d.getDate())));k.setAttribute('aria-pressed',t===wahl);return k}));
 const t=wahl,heute=t&&istHeute(t);
 $('.wann').textContent=t?(heute?'Heute, ':'')+datum(t).toLocaleDateString('de-DE',{weekday:'long',day:'numeric',month:'long'}):'Deine Apps schicken noch keine Tageswerte. Bis dahin siehst du hier deinen Kontostand.';
 let f;
 if(t){const v=x=>T.filter(y=>y!==t).map(x);
  f=[['Bildschirmzeit',t.scr,'dauer',abstand(t.scr,v(x=>x.scr),dauer,['mehr','weniger'])],
   ['Gesperrt',t.lock,'dauer',abstand(t.lock,v(x=>x.lock),dauer,['länger','kürzer'])],
   ['Geschlafen',schlafMin(t),'dauer',abstand(schlafMin(t),v(schlafMin),dauer,['länger','kürzer'])],
   ['Schritte',t.schritte,'',abstand(t.schritte,v(x=>x.schritte),x=>nf.format(Math.round(x)),['mehr','weniger'])]].filter((x,i)=>T.some(v=>[v.scr,v.lock,schlafMin(v),v.schritte][i]!=null));
  if(f.length<4&&hat('att'))f.push(['Abgefangen',t.att,'','Öffnungen gesperrter Apps']);
  if(f.length<4&&app('silence'))f.push(['Punkte',app('silence').points||0,'','in Silence'])
 }else{const s=app('silence'),m=app('mohamed');
  f=[...(s?[['Punkte',s.points||0,'','in Silence'],['Freunde',s.friends||0,'','in Silence']]:[]),...(m?[['Nachrichten',m.messages||0,'','an Mohamed'],['Erinnerungen',m.memories||0,'','bei Mohamed']]:[])];
  if(f.length<4)f.push(['Apps verbunden',[s,m,app('heart'),app('linked')].filter(Boolean).length,'','von 4'])}
 $('.kern').replaceChildren(...f.map(([l,w,a,z])=>{const n=el('span','fig');zahl(n,w,a);return el('div','',el('h3','',l),n,el('p','leise',z||' '))}));
}

function band(){
 const t=wahl,info=$('.info'),ruhe=t?'Tippe einen Block an':'';info.textContent=ruhe;
 const jetzt=t&&t.jetzt;
 const spuren=[['Schlaf','heart','schlaf',t=>t.schlaf?[[...t.schlaf,'Geschlafen']]:[]],['Handy gesperrt','silence','sperren',t=>t.sperren||[]],['Bewegung','heart','sport',t=>t.sport||[]],['Bots','getout','bots',t=>(t.bots||[]).map(([m,n])=>[m,null,n])],['Geteilt','linked','geteilt',t=>(t.geteilt||[]).map(([m,n])=>[m,null,n])]];
 $('.spuren').replaceChildren(...spuren.map(([l,a,f,hol])=>{const bahn=el('div','bahn');
  if(!hat(f)){bahn.classList.add('leer');bahn.append(el('span','',APPS[a][0]+' schickt noch nichts'))}
  else for(const[von,bis,n]of hol(t)){const p=bis==null,x=Math.max(0,von);
   const text=n+(p?', '+uhr(von)+' Uhr':', '+uhr(von)+' bis '+uhr(bis)+' ('+dauer(bis-von)+')');
   const b=knopf(p?'punkt':f==='schlaf'?'hell':'',text,()=>{bahn.parentNode.parentNode.querySelectorAll('button').forEach(k=>k.setAttribute('aria-pressed',k===b));info.textContent=text});
   b.onpointerenter=()=>info.textContent=text;b.onpointerleave=()=>{const g=$('.spuren [aria-pressed=true]');info.textContent=g?g.getAttribute('aria-label'):ruhe};
   b.style.setProperty('--l',x/14.4+'%');if(!p)b.style.setProperty('--w',(Math.min(1440,bis)-x)/14.4+'%');bahn.append(b)}
  if(jetzt&&hat(f)){const j=el('span','jetzt');j.style.setProperty('--l',jetzt/14.4+'%');bahn.append(j)}
  return el('div','spur',el('span','',l),bahn)}))
}

function silence(){const s=app('silence'),an=!!s;$('.sil').hidden=!an;if(!an)return;
 const zeit=hat('scr');$('.silzeit').hidden=!zeit;$('.sil .zwei').classList.toggle('nur',!zeit);
 if(zeit){const m=mittel(W.map(t=>t.scr)),vor=mittel(T.slice(-14,-7).map(t=>t.scr)),mx=Math.max(...W.map(t=>t.scr||0),1);
  zahl($('.silzeit .fig'),m,'dauer');
  $('.silzeit .leise').textContent='pro Tag'+(vor?', '+Math.abs(Math.round((m/vor-1)*100))+' % '+(m<vor?'weniger':'mehr')+' als in der Woche davor':'');
  $('.saeulen').replaceChildren(...W.map(t=>{const u=el('u');u.style.setProperty('--h',(t.scr||0)/mx*200+'px');
   if(t.scr==null)u.className='nix';
   const v=t.scr||0,b=knopf('',WT[datum(t).getDay()]+', '+(t.scr==null?'keine Daten':dauer(v)),()=>waehle(t),el('em','',t.scr==null?'–':Math.floor(v/60)+':'+String(Math.round(v%60)).padStart(2,'0')),u,WT[datum(t).getDay()]);b.setAttribute('aria-pressed',t===wahl);return b}))}
 const z=[];if(wahl&&wahl.lock!=null)z.push(['Gesperrt',dauer(wahl.lock)]);if(wahl&&wahl.att!=null)z.push(['Abgefangene Öffnungen',nf.format(wahl.att)]);
 z.push(['Punkte',nf.format(s.points||0)]);if(!s.rang)z.push(['Freunde',nf.format(s.friends||0)]);if(s.code)z.push(['Dein Freundescode',s.code]);
 $('.silliste').replaceChildren(...z.map(([a,b])=>el('div','',el('dt','',a),el('dd','',b))));
 $('.rang').hidden=!s.rang;if(s.rang){const mx=Math.max(...s.rang.map(r=>r.points),1);
  $('.rang ul').replaceChildren(...s.rang.map((r,i)=>{const u=el('u');u.style.setProperty('--w',r.points/mx*100+'%');return el('li',r.me?'ich':'',el('span','',String(i+1)),el('span','',r.me?'Du':r.name),u,el('b','',nf.format(r.points)))}))}
}

function linie(werte){const NS='http://www.w3.org/2000/svg',s=document.createElementNS(NS,'svg');s.setAttribute('aria-hidden','true');
 const da=werte.map((v,i)=>[i,v]).filter(p=>p[1]!=null),lo=Math.min(...da.map(p=>p[1])),hi=Math.max(...da.map(p=>p[1]))||1;
 const malen=()=>{const b=s.clientWidth;if(!b)return;const pt=da.map(([i,v])=>[i*b/6,64-(hi===lo?.5:(v-lo)/(hi-lo))*56]);s.replaceChildren();
  const p=document.createElementNS(NS,'path');p.setAttribute('d','M'+pt.map(q=>q.join(' ')).join('L'));s.append(p);
  for(const[x,y]of pt){const c=document.createElementNS(NS,'circle');c.setAttribute('cx',x);c.setAttribute('cy',y);c.setAttribute('r',4);s.append(c)}};
 linie.ro=linie.ro||new ResizeObserver(es=>es.forEach(e=>e.target.malen&&e.target.malen()));s.malen=malen;linie.ro.observe(s);return s}
function heart(){const an=hat('schritte');$('.heart').hidden=!an;if(!an)return;const t=wahl,ziel=t.ziel||8000;
 const n=el('span','fig');zahl(n,t.schritte);const st=el('div','stufen');st.setAttribute('aria-hidden','true');for(let i=0;i<10;i++)st.append(el('i',(t.schritte||0)>=(i+1)*ziel/10?'an':''));
 const rest=ziel-(t.schritte||0);
 const S=el('div','schritte',el('h3','',"Schritte"),n,st,el('p','',rest>0?'Noch '+nf.format(rest)+' bis '+nf.format(ziel):'Ziel von '+nf.format(ziel)+' geschafft'));
 const k=[['Schlaf',schlafMin,dauer],['Aktive Kalorien',t=>t.kcal,v=>nf.format(v)+' kcal'],['Puls',t=>t.puls,v=>v+' bpm'],['Ruhepuls',t=>t.ruhe,v=>v+' bpm'],['Pulsvariabilität',t=>t.hrv,v=>v+' ms'],['Gewicht',t=>t.kg,v=>nf.format(v)+' kg']];
 const tage=()=>{const z=el('div','tagz',...W.map(t=>el('span','',WT[datum(t).getDay()])));z.setAttribute('aria-hidden','true');return z};
 $('.kacheln').replaceChildren(S,...k.map(([l,hol,f],i)=>{const v=hol(t);const d=el('div',i%2?'dk':'',el('h3','',l),el('b','',v==null?'–':f(v)));if(W.some(t=>hol(t)!=null))d.append(linie(W.map(hol)),tage());return d}))
}

function vergleich(){const paare=Object.keys(MASSE).filter(k=>T.filter(t=>t.scr!=null&&MASSE[k][1](t)!=null).length>=14);
 $('.verg').hidden=!paare.length;if(!paare.length)return;if(!paare.includes(mass))mass=paare[0];
 $('.wahl').replaceChildren(...paare.map(k=>{const b=knopf('','',()=>{mass=k;vergleich()},MASSE[k][0]);b.setAttribute('aria-pressed',k===mass);return b}));
 const[l,hol,f,verb,[mehr,wen]]=MASSE[mass],d=T.filter(t=>t.scr!=null&&hol(t)!=null&&!t.jetzt),s=[...d].sort((a,b)=>a.scr-b.scr),h=Math.floor(s.length/2);
 const a=mittel(s.slice(0,h).map(hol)),b=mittel(s.slice(-h).map(hol)),diff=a-b;
 $('.satz').textContent=Math.abs(diff)<b*.02?'Viel oder wenig Handy macht hier bei dir keinen Unterschied.':'An deinen '+h+' Tagen mit wenig Handy hast du im Schnitt '+f(Math.abs(diff))+' '+(diff>0?mehr:wen)+' '+verb+' als an den '+h+' mit viel.';
 const m1=Math.max(...T.map(t=>t.scr||0),1),m2=Math.max(...T.map(t=>hol(t)||0),1),info=$('.vinfo'),ruhe='Tippe einen Tag an';info.textContent=ruhe;$('.unten').textContent=l;$('.bis').textContent=istHeute(T.at(-1))?'heute':'bis '+datum(T.at(-1)).toLocaleDateString('de-DE',{day:'numeric',month:'long'});
 $('.spiegel').replaceChildren(...T.map(t=>{const o=el('u'),u=el('u'),v=hol(t);o.style.setProperty('--h',(t.scr||0)/m1*100+'%');u.style.setProperty('--h',(v||0)/m2*100+'%');
  const x=datum(t).toLocaleDateString('de-DE',{weekday:'short',day:'numeric',month:'numeric'})+' '+dauer(t.scr||0)+' Handy, '+l+' '+(v==null?'–':f(v));const k=knopf('',x,()=>info.textContent=x,o,u);k.onpointerenter=k.onfocus=()=>info.textContent=x;return k}));
}

function rest(){
 const m=app('mohamed'),bots=hat('bots'),go=!!m||bots,li=hat('geteilt');$('.out').hidden=!go;$('.lin').hidden=!li;$('.paar').hidden=!go&&!li;
 $('.paar').style.gridTemplateColumns=go&&li?'':'minmax(0,1fr)';
 const gross=(z,v,a)=>{const n=el('span','fig');zahl(n,v);z.replaceChildren(n,el('p','leise',a))};
 if(go){const tage=W.flatMap(t=>t.bots||[]);if(bots)gross($('.out .zahl'),tage.length,'Aufgaben haben deine Bots in 7 Tagen erledigt');else gross($('.out .zahl'),m.messages||0,'Nachrichten an Mohamed');
  const plan=K.plan||[],j=(T.at(-1)||{}).jetzt||0,nx=plan.findIndex(p=>p[0]>j);
  $('.out ul').replaceChildren(...(plan.length?plan.map(([z,n],i)=>el('li',i===nx?'next':'',el('span','',n),el('span','',i===nx?'als Nächstes, '+uhr(z):z<=j?'erledigt um '+uhr(z):uhr(z)))):m?[el('li','',el('span','','Erinnerungen'),el('span','',nf.format(m.memories||0)))]:[]))}
 if(li){const g=W.flatMap(t=>(t.geteilt||[]).map(x=>[t,...x]));gross($('.lin .zahl'),g.length,'Mal geteilt in 7 Tagen');
  $('.lin ul').replaceChildren(...g.slice(-4).reverse().map(([t,z,n])=>el('li','',el('span','',n),el('span','',(istHeute(t)?'heute':WT[datum(t).getDay()])+' '+uhr(z)))))}
 const fehlt=[!app('silence')&&'silence',!hat('schritte')&&'heart',!go&&'getout',!li&&'linked'].filter(Boolean);
 $('.offen').hidden=!fehlt.length;$('.offen ul').replaceChildren(...fehlt.map(k=>{const[n,t,h]=APPS[k],a=el('a','',el('b','',n),el('span','',t),el('span','','Zur App'));a.href=h;return el('li','',a)}));
 $('.leiste nav').replaceChildren(...[['.sil','silence','Silence'],['.heart','heart','Heart Beat'],['.out','getout','Get Out'],['.lin','linked','Linked'],['.konto','konto','Konto']].filter(x=>!$(x[0]).hidden).map(([s,i,n])=>{$(s).id='d-'+i;const a=el('a','',n);a.href='#d-'+i;return a}));
 $('.kdaten').replaceChildren(...[['E-Mail',K.email||'–'],['Dabei seit',K.since?new Date(K.since).toLocaleDateString('de-DE',{day:'numeric',month:'long',year:'numeric'}):'–'],['Tarif','Free']].map(([a,b])=>el('div','',el('dt','',a),el('dd','',b))));
}
function alles(){kopf();band();silence();heart();vergleich();rest()}
function waehle(t){wahl=t;const von=document.activeElement,w=von&&von.closest('.woche,.saeulen'),i=w&&[...w.children].indexOf(von),s=w&&(w.matches('.woche')?'.woche':'.saeulen');kopf();band();silence();heart();if(s)$(s).children[i].focus({preventScroll:true})}
const iso=d=>[d.getFullYear(),String(d.getMonth()+1).padStart(2,'0'),String(d.getDate()).padStart(2,'0')].join('-');
function luecken(tage){ // fehlende Tage leer auffüllen, damit Wochentage und Abstände stimmen
 if(!tage.length)return[];const m=Object.fromEntries(tage.map(t=>[t.tag,t])),e=datum(tage.at(-1)),a=datum(tage[0]),out=[],n=new Date();
 for(let i=29;i>=0;i--){const d=new Date(e.getFullYear(),e.getMonth(),e.getDate()-i);if(i>6&&d<a)continue;const t={...(m[iso(d)]||{tag:iso(d)})};
  if(istHeute(t)&&!t.jetzt)t.jetzt=n.getHours()*60+n.getMinutes()||1;out.push(t)}return out}
return{zeige(k){K=k;T=luecken(k.tage||[]);W=T.slice(-7);wahl=T.at(-1);erst=true;alles();erst=false}}
})();
