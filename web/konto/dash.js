/* Zeichnet das Dashboard.
   Dash.zeige(konto) erwartet, was vici.me() liefert:
   {email, avatar, since, apps:[{app:'silence',points,friends,...}], tage:[...]}
   tage ist optional: bis zu 30 Einträge, ältester zuerst. Jedes Feld darf fehlen.
   {tag:'2026-12-23', scr, lock, att, schritte, ziel, kcal, schlaf:[von,bis], puls, ruhe, hrv, kg,
    sperren:[[von,bis,name]], sport:[[von,bis,name]]}
   Silence schickt scr, lock, att, sperren. Heart Beat schickt schritte, ziel, kcal, sport
   und, wenn eingeschaltet, leben: {punkte, alter, jahre, schritte, puls, tipp, teile:[[name,text,punkte,jahre]]} oder {aus:true}.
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
 heart:['Heart Beat','Schritte, Sport und deine Lebensstil-Übersicht. Einschalten in der App unter Einstellungen, vici-Konto.','/heartbeat']};
const MASSE={
 schlaf:['Schlaf',schlafMin,dauer,'geschlafen',['länger','kürzer']],
 schritte:['Schritte',t=>t.schritte,v=>nf.format(Math.round(v)),'gemacht',['mehr','weniger']],
 lock:['Gesperrt',t=>t.lock,dauer,'gesperrt',['länger','kürzer']]};
let K,T,W,wahl,mass='schritte',erst=true;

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
 const name=(app('silence')||{}).name||(K.email||'').split('@')[0];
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
 }else{const s=app('silence');
  f=[...(s?[['Punkte',s.points||0,'','in Silence'],['Freunde',s.friends||0,'','in Silence']]:[]),['Apps verbunden',s?1:0,'','von 2']]}
 $('.kern').replaceChildren(...f.map(([l,w,a,z])=>{const n=el('span','fig');zahl(n,w,a);return el('div','',el('h3','',l),n,el('p','leise',z||' '))}));
}

function band(){
 const t=wahl,info=$('.info'),ruhe=t?'Tippe einen Block an':'';info.textContent=ruhe;
 const jetzt=t&&t.jetzt;
 const spuren=[['Schlaf','heart','schlaf',t=>t.schlaf?[[...t.schlaf,'Geschlafen']]:[]],['Handy gesperrt','silence','sperren',t=>t.sperren||[]],['Bewegung','heart','sport',t=>t.sport||[]]].filter(x=>x[2]!=='schlaf'||hat('schlaf'));
 $('.spuren').replaceChildren(...spuren.map(([l,a,f,hol])=>{const bahn=el('div','bahn');
  if(!hat(f)){bahn.classList.add('leer');bahn.append(el('span','',APPS[a][0]+' schickt noch nichts'))}
  else for(const[von,bis,n]of hol(t)){const x=Math.max(0,von);
   const text=n+', '+uhr(von)+' bis '+uhr(bis)+' ('+dauer(bis-von)+')';
   const b=knopf(f==='schlaf'?'hell':'',text,()=>{bahn.parentNode.parentNode.querySelectorAll('button').forEach(k=>k.setAttribute('aria-pressed',k===b));info.textContent=text});
   b.onpointerenter=()=>info.textContent=text;b.onpointerleave=()=>{const g=$('.spuren [aria-pressed=true]');info.textContent=g?g.getAttribute('aria-label'):ruhe};
   b.style.setProperty('--l',x/14.4+'%');b.style.setProperty('--w',(Math.min(1440,bis)-x)/14.4+'%');bahn.append(b)}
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
 const k=[['Schritte, 7 Tage',t=>t.schritte,()=>nf.format(Math.round(mittel(W.map(t=>t.schritte))||0))+' im Schnitt'],['Sport',t=>t.schritte==null?null:sportMin(t),()=>dauer(W.reduce((a,t)=>a+sportMin(t),0))+' in 7 Tagen'],['Schlaf',schlafMin,dauer],['Aktive Kalorien',t=>t.kcal,v=>nf.format(v)+' kcal'],['Puls',t=>t.puls,v=>v+' bpm'],['Ruhepuls',t=>t.ruhe,v=>v+' bpm'],['Pulsvariabilität',t=>t.hrv,v=>v+' ms'],['Gewicht',t=>t.kg,v=>nf.format(v)+' kg']].filter(x=>W.some(t=>x[1](t)!=null));
 $('.kacheln').className='kacheln'+(k.length<4?' wenig k'+(k.length+1):'');
 const tage=()=>{const z=el('div','tagz',...W.map(t=>el('span','',WT[datum(t).getDay()])));z.setAttribute('aria-hidden','true');return z};
 $('.kacheln').replaceChildren(S,...k.map(([l,hol,f],i)=>{const v=hol(t);const d=el('div',i%2?'dk':'',el('h3','',l),el('b','',v==null&&f.length?'–':f(v)));d.append(linie(W.map(hol)),tage());return d}))
}

function vergleich(){const paare=Object.keys(MASSE).filter(k=>T.filter(t=>t.scr!=null&&MASSE[k][1](t)!=null).length>=14);
 $('.verg').hidden=!paare.length;if(!paare.length)return;if(!paare.includes(mass))mass=paare[0];
 $('.wahl').replaceChildren(...paare.map(k=>{const b=knopf('','',()=>{mass=k;vergleich()},MASSE[k][0]);b.setAttribute('aria-pressed',k===mass);return b}));
 const[l,hol,f,verb,[mehr,wen]]=MASSE[mass],d=T.filter(t=>t.scr!=null&&hol(t)!=null&&!t.jetzt),s=[...d].sort((a,b)=>a.scr-b.scr),h=Math.floor(s.length/2);
 const a=mittel(s.slice(0,h).map(hol)),b=mittel(s.slice(-h).map(hol)),diff=a-b;
 $('.satz').textContent=Math.abs(diff)<b*.02?'Viel oder wenig Handy macht hier bei dir keinen Unterschied.':'An deinen '+h+' Tagen mit wenig Handy hast du im Schnitt '+f(Math.abs(diff))+(mass==='schritte'?' Schritte ':' ')+(diff>0?mehr:wen)+' '+verb+' als an den '+h+' mit viel.';
 const m1=Math.max(...T.map(t=>t.scr||0),1),m2=Math.max(...T.map(t=>hol(t)||0),1),info=$('.vinfo'),ruhe='Tippe einen Tag an';info.textContent=ruhe;$('.unten').textContent=l;$('.bis').textContent=istHeute(T.at(-1))?'heute':'bis '+datum(T.at(-1)).toLocaleDateString('de-DE',{day:'numeric',month:'long'});
 $('.spiegel').replaceChildren(...T.map(t=>{const o=el('u'),u=el('u'),v=hol(t);o.style.setProperty('--h',(t.scr||0)/m1*100+'%');u.style.setProperty('--h',(v||0)/m2*100+'%');
  const x=datum(t).toLocaleDateString('de-DE',{weekday:'short',day:'numeric',month:'numeric'})+' '+dauer(t.scr||0)+' Handy, '+l+' '+(v==null?'–':f(v));const k=knopf('',x,()=>info.textContent=x,o,u);k.onpointerenter=k.onfocus=()=>info.textContent=x;return k}));
}

// Gesundheit: Schnitt der letzten 7 vollen Tage, heute zählt noch nicht. Regeln stehen für alle lesbar im HTML unter „So wird gerechnet“.
const SCHRITTE=7000,SPORT=150,ZEIT=[120,360];
const sportMin=t=>(t.sport||[]).reduce((a,s)=>a+s[1]-s[0],0),anteil=x=>Math.max(0,Math.min(1,x));
function gesund(tage){
 const sc=tage.map(t=>t.scr).filter(x=>x!=null),b=tage.filter(t=>t.schritte!=null);
 const scr=sc.length>=3?mittel(sc):null,st=b.length>=3?mittel(b.map(t=>t.schritte)):null,sp=st==null?null:b.reduce((a,t)=>a+sportMin(t),0)*7/b.length;
 const pz=scr==null?null:50*anteil((ZEIT[1]-scr)/(ZEIT[1]-ZEIT[0])),ps=st==null?null:anteil(st/SCHRITTE);
 return{scr,st,sp,pz,ps,koerper:st==null?null:Math.round(70*ps+30*anteil(sp/SPORT)),psyche:pz==null||ps==null?null:Math.round(pz+50*ps)}}
function gesundheit(){
 const voll=T.filter(t=>!istHeute(t)),g=gesund(voll.slice(-7)),v=gesund(voll.slice(-14,-7));$('.ges').hidden=!T.length;if(!T.length)return;
 $('.wovon').textContent='Aus deiner Bildschirmzeit und Bewegung der letzten 7 vollen Tage. Eine Schätzung, keine Diagnose.';
 const fehlt=[g.scr==null&&'Bildschirmzeit aus Silence',g.st==null&&'Bewegung aus Heart Beat'].filter(Boolean);
 const zeile=(l,w,a)=>{const u=el('u',a==null?'nix':'');if(a!=null)u.style.setProperty('--w',a*100+'%');return el('li','',el('span','',l),el('span','',a==null?'fehlt noch':w),u)};
 const zs=zeile('Schritte am Tag',nf.format(Math.round(g.st||0))+' von '+nf.format(SCHRITTE),g.ps),mehr=Math.ceil((SCHRITTE-(g.st||0))/100)*100;
 const schritte='Am meisten bringen dir gerade '+nf.format(mehr)+' Schritte mehr am Tag.';
 const wert=(name,p,alt,zeilen,braucht,tipp)=>{const n=el('span','fig');
  if(p==null)n.textContent='–';else zahl(n,p)
  const d=alt==null||p==null?null:p-alt;
  return el('div','wert',el('h3','',name),n,el('p','leise',p==null?'Dafür fehlt: '+braucht.join(' und ')+'. Nötig sind 3 volle Tage.':'von 100 Punkten'+(d==null?'':Math.abs(d)<3?', wie in der Woche davor':', '+Math.abs(d)+(d>0?' mehr':' weniger')+' als in der Woche davor')),el('ul','',...zeilen),p==null?null:el('p','tipp',tipp))};
 const fs=70*(1-(g.ps||0)),fp=30*(1-anteil((g.sp||0)/SPORT)),mz=50-(g.pz||0),ms=50*(1-(g.ps||0));
 $('.werte').replaceChildren(
  wert('Körper',g.koerper,v.koerper,[zs,zeile('Sport in 7 Tagen',dauer(g.sp||0)+' von '+dauer(SPORT),g.sp==null?null:anteil(g.sp/SPORT))],fehlt.filter(x=>x.includes('Heart')),fs+fp<1?'Mehr Punkte gibt es hier nicht. Halte das.':fs>=fp?schritte:'Am meisten bringen dir gerade '+dauer(Math.ceil(SPORT-g.sp))+' mehr Sport in der Woche.'),
  wert('Psyche, grob geschätzt',g.psyche,v.psyche,[zeile('Bildschirmzeit am Tag',dauer(g.scr||0)+', Ziel '+dauer(ZEIT[0]),g.pz==null?null:g.pz/50),zs.cloneNode(true)],fehlt,mz+ms<1?'Mehr Punkte gibt es hier nicht. Halte das.':mz>=ms?'Am meisten bringen dir gerade '+dauer(Math.ceil((g.scr-ZEIT[0])/5)*5)+' weniger Handy am Tag.':schritte))}

// Lebensstil aus Heart Beat: fertig gerechnet in der App, aus Heart Beat und Silence. Hier nur gezeichnet, gleicher Pulsring wie dort:
// so viele Wellen wie der Ruhepuls Schläge hat, immer Orange, die Mitte in der Farbe der Seite.
const misch=(a,b,t)=>a.map((x,i)=>Math.round(x+(b[i]-x)*t)),rgb=(c,a=1)=>'rgba('+c+','+a+')',dunkel=matchMedia('(prefers-color-scheme:dark)');
function ring(cv,l){const c=cv.getContext('2d'),OR=[232,89,26],ruhig=matchMedia('(prefers-reduced-motion:reduce)').matches,wl=Number.isFinite(l.puls)?Math.max(0,Math.min(200,Math.round(l.puls))):0;
 let s=7;const zu=()=>(s=s*16807%2147483647)/2147483647,pk=[];
 for(let i=0,n=Math.min(250,Math.round((l.schritte||0)/100));i<n;i++){let w,q;do{w=zu()*6.2832;q=Math.sqrt(.2+.68*zu())}while(Math.abs(q*Math.cos(w))<.74&&q*Math.sin(w)>-.46&&q*Math.sin(w)<.58);pk.push([w,q,zu(),.45+.5*zu()])}
 const mal=z=>{const b=cv.clientWidth,d=Math.min(2,devicePixelRatio||1);if(!b)return;if(cv.width!==Math.round(b*d))cv.width=cv.height=Math.round(b*d);c.setTransform(d,0,0,d,0,0);c.clearRect(0,0,b,b);const m=b/2,r=b*.4,nacht=dunkel.matches,GR=nacht?[23,22,20]:[241,231,211];
  const um=(r,dreh)=>{const n=Math.max(120,wl*10);c.beginPath();for(let i=0;i<=n;i++){const w=i*2*Math.PI/n,q=r*(1+(wl?.017*Math.cos(wl*w):0));c.lineTo(m+q*Math.cos(w+dreh),m+q*Math.sin(w+dreh))}c.closePath()};
  let g=c.createRadialGradient(m,m,0,m,m,r*1.24);g.addColorStop(0,rgb(OR,.3));g.addColorStop(.78,rgb(OR,.3));g.addColorStop(1,rgb(OR,0));c.fillStyle=g;c.fillRect(0,0,b,b);
  um(r,z*.03);g=c.createRadialGradient(m,m,0,m,m,r*1.02);for(const[p,x]of[[0,GR],[.5,GR],[.74,misch(GR,OR,nacht?.2:.22)],[1,misch(GR,OR,nacht?.72:.8)]])g.addColorStop(p,rgb(x));c.fillStyle=g;c.fill();
  pk.forEach(([w,q,gr,a],i)=>{const v=w+.07*Math.sin(z*.4+i);c.fillStyle=rgb(nacht?[255,217,184]:[142,47,6],a);c.beginPath();c.arc(m+r*q*Math.cos(v),m+r*q*Math.sin(v),r*(.006+.009*gr),0,7);c.fill()});
  for(let i=0;i<3;i++){um(r*(1-i*.035),z*.03*(i%2?-1:1));c.strokeStyle=i?rgb(OR,.55-i*.15):rgb(nacht?OR:[200,70,15]);c.lineWidth=r*(i?.008:.016);c.stroke()}};
 mal(0);dunkel.addEventListener('change',()=>cv.isConnected&&mal(0));let an=false,t0=0;const lauf=t=>{if(!cv.isConnected||!an)return;if(t-t0>32){t0=t;mal(t/1000)}requestAnimationFrame(lauf)};
 new IntersectionObserver(e=>{an=e[0].isIntersecting&&!ruhig;mal(0);if(an)requestAnimationFrame(lauf)}).observe(cv)}
const segmente=p=>{const s=el('div','seg');s.setAttribute('aria-hidden','true');for(let i=0;i<10;i++){const x=el('i');x.style.setProperty('--w',Math.max(0,Math.min(1,p/10-i))*100+'%');s.append(x)}return s};
const jahreText=d=>{d=Math.round(d*10)/10;return nf.format(Math.abs(d))+(Math.abs(d)===1?' Jahr':' Jahre')};
function lebensstil(){const letzte=[...T].reverse().find(t=>t.leben),aus=!!(letzte&&letzte.leben.aus),l=wahl&&wahl.leben&&!wahl.leben.aus?wahl.leben:letzte&&letzte.leben;
 const da=!aus&&l&&Number.isFinite(l.punkte);$('.leb').hidden=!da;if(aus||da)$('.ges').hidden=true;if(!da)return;
 const alter=Number.isFinite(l.alter)&&Number.isFinite(l.jahre),d=alter?Math.round((l.alter-l.jahre)*10)/10:0,cv=el('canvas'),n=el('span','fig');cv.setAttribute('aria-hidden','true');
 const mal=v=>n.textContent=alter?v.toLocaleString('de-DE',{minimumFractionDigits:1,maximumFractionDigits:1}):nf.format(Math.round(v)),ziel=alter?l.alter:l.punkte,start=alter?l.jahre:0;
 if(!erst||matchMedia('(prefers-reduced-motion:reduce)').matches)mal(ziel);else{const t0=performance.now(),lauf=x=>{if(!n.isConnected)return;const t=Math.min(1,Math.max(0,(x-t0)/1400));mal(start+(ziel-start)*(1-(1-t)**3));if(t<1)requestAnimationFrame(lauf)};mal(start);requestAnimationFrame(lauf)}
 const u=el('b','',alter?(d?jahreText(d)+(d<0?' jünger':' älter'):'so alt wie du'):'von 100 Punkten');
 $('.orb').replaceChildren(cv,el('div','',n,el('span','',alter?'Puls-Alter':'Lebensstil'),u));ring(cv,l);
 $('.stand').replaceChildren(el('div','',el('h3','','Lebensstil'),el('b','',Math.round(l.punkte)+' von 100')),segmente(l.punkte),el('p','',l.tipp||''));
 $('.teile').replaceChildren(...(Array.isArray(l.teile)?l.teile:[]).filter(x=>Array.isArray(x)&&Number.isFinite(x[2])).map(([a,b,p,j])=>{const w=el('b','',alter?(j?(j<0?'−':'+')+jahreText(j):'neutral'):p+' Punkte');return el('li','',el('h3','',String(a)),w,el('span','leise',String(b)),segmente(p))}))}

function rest(){
 const fehlt=[!app('silence')&&'silence',!hat('schritte')&&'heart'].filter(Boolean);
 $('.offen').hidden=!fehlt.length;$('.offen ul').replaceChildren(...fehlt.map(k=>{const[n,t,h]=APPS[k],a=el('a','',el('b','',n),el('span','',t),el('span','','Zur App'));a.href=h;return el('li','',a)}));
 $('.leiste nav').replaceChildren(...[['.leb','lebensstil','Lebensstil'],['.ges','gesundheit','Gesundheit'],['.sil','silence','Silence'],['.heart','heart','Heart Beat'],['.konto','konto','Konto']].filter(x=>!$(x[0]).hidden).map(([s,i,n])=>{$(s).id='d-'+i;const a=el('a','',n);a.href='#d-'+i;return a}));
 $('.kdaten').replaceChildren(...[['E-Mail',K.email||'–'],['Dabei seit',K.since?new Date(K.since).toLocaleDateString('de-DE',{day:'numeric',month:'long',year:'numeric'}):'–'],['Tarif','Free']].map(([a,b])=>el('div','',el('dt','',a),el('dd','',b))));
}
function alles(){kopf();band();gesundheit();lebensstil();silence();heart();vergleich();rest()}
function waehle(t){wahl=t;const von=document.activeElement,w=von&&von.closest('.woche,.saeulen'),i=w&&[...w.children].indexOf(von),s=w&&(w.matches('.woche')?'.woche':'.saeulen');kopf();band();lebensstil();silence();heart();if(s)$(s).children[i].focus({preventScroll:true})}
const iso=d=>[d.getFullYear(),String(d.getMonth()+1).padStart(2,'0'),String(d.getDate()).padStart(2,'0')].join('-');
function luecken(tage){ // fehlende Tage leer auffüllen, damit Wochentage und Abstände stimmen
 if(!tage.length)return[];const m=Object.fromEntries(tage.map(t=>[t.tag,t])),e=datum(tage.at(-1)),a=datum(tage[0]),out=[],n=new Date();
 for(let i=29;i>=0;i--){const d=new Date(e.getFullYear(),e.getMonth(),e.getDate()-i);if(i>6&&d<a)continue;const t={...(m[iso(d)]||{tag:iso(d)})};
  if(istHeute(t)&&!t.jetzt)t.jetzt=n.getHours()*60+n.getMinutes()||1;out.push(t)}return out}
return{zeige(k){K=k;T=luecken(k.tage||[]);W=T.slice(-7);wahl=T.at(-1);erst=true;alles();erst=false}}
})();
