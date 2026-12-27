/* Mail search over VMA Mail System (22.12.2026).
   Keeps a copy of the mail on this PC (IndexedDB of the VMA site) and searches subject, text, sender and attachment names.
   Reads only (GET): mail/msgs?highfid=&pageno= (folder lists) and mail/msgs?action=dets&msgno=&highfid= (one message),
   plus Supply / Spare case lists (suppl/supcadmin, spcs/scadmin) for case statuses.
   Never opens an unread message (white row), so nothing is marked as read; never moves, deletes or sends. */
(async function(){
var ID='wml',old=document.getElementById(ID);if(old){old.remove();return;}
var ROOT='/'+(location.pathname.split('/')[1]||'vma'),MS=location.origin+ROOT+'/mail/msgs';
var NOW=new Date();
var SKIP=/^(drafts|trash|shared drafts)$/i;
function esc(s){return String(s==null?'':s).replace(/[&<>"']/g,function(c){return {'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c];});}
function clean(s){return String(s||'').replace(/\u00a0/g,' ').replace(/\s+/g,' ').trim();}
function pad(n){return (n<10?'0':'')+n;}
function lsGet(k){try{return JSON.parse(localStorage.getItem(k)||'null');}catch(e){return null;}}
function lsSet(k,v){try{localStorage.setItem(k,JSON.stringify(v));}catch(e){}}
function sleep(ms){return new Promise(function(r){setTimeout(r,ms);});}

/* ---------- VMA reads (GET only, checked) ---------- */
function decode(r,b){
  var head=new TextDecoder('iso-8859-1').decode(b.slice(0,4096));
  var cs=((r.headers.get('content-type')||'').match(/charset=["']?([\w-]+)/i)||head.match(/charset=["']?([\w-]+)/i)||[])[1]||'utf-8';
  try{return new TextDecoder(cs).decode(b);}catch(e){return new TextDecoder('utf-8').decode(b);}
}
function allowed(u){
  if(u.origin!==location.origin)return false;
  var a=u.searchParams.get('action')||'',p=u.pathname;
  if(p===ROOT+'/mail/msgs'){
    var ks=[];u.searchParams.forEach(function(v,k){ks.push(k);});
    if(ks.some(function(k){return !/^(highfid|pageno|msgno|action)$/.test(k);}))return false;
    return a===''||(a==='dets'&&/^\d+$/.test(u.searchParams.get('msgno')||''));
  }
  if(p===ROOT+'/suppl/supcadmin'||p===ROOT+'/spcs/scadmin')return a===''||a==='view';
  return false;
}
async function get(url){
  var u=new URL(url,location.href);
  if(!allowed(u))throw new Error('unexpected request');
  for(var at=1;at<=2;at++){
    var ac=new AbortController(),t=setTimeout(function(){ac.abort();},45000);
    try{
      var r=await fetch(u.href,{credentials:'same-origin',cache:'no-store',signal:ac.signal});
      if(!r.ok)throw new Error('VMA ответила HTTP '+r.status);
      var doc=new DOMParser().parseFromString(decode(r,await r.arrayBuffer()),'text/html');
      if(doc.querySelector('input[type="password"]'))throw new Error('VMA просит войти заново — войдите и нажмите ↻');
      return doc;
    }catch(e){
      if(at===2||/войти/.test(e.message))throw new Error(e.name==='AbortError'?'VMA не ответила за 45 с':e.message);
      await sleep(1500);
    }finally{clearTimeout(t);}
  }
}

/* ---------- IndexedDB: m = messages by msgno, k = settings ---------- */
var DB=await new Promise(function(ok){try{var r=indexedDB.open('wml',1);r.onupgradeneeded=function(){r.result.createObjectStore('m',{keyPath:'n'});r.result.createObjectStore('k');};r.onsuccess=function(){ok(r.result);};r.onerror=function(){ok(null);};}catch(e){ok(null);}});
function dbAll(){return new Promise(function(ok){if(!DB)return ok([]);var q=DB.transaction('m').objectStore('m').getAll();q.onsuccess=function(){ok(q.result||[]);};q.onerror=function(){ok([]);};});}
function dbPut(arr){return new Promise(function(ok){if(!DB||!arr.length)return ok();var t=DB.transaction('m','readwrite'),s=t.objectStore('m');arr.forEach(function(v){var c={};for(var k in v)if(k[0]!=='_')c[k]=v[k];s.put(c);});t.oncomplete=ok;t.onerror=ok;t.onabort=ok;});}
function kGet(k){return new Promise(function(ok){if(!DB)return ok(lsGet('wml_'+k));var q=DB.transaction('k').objectStore('k').get(k);q.onsuccess=function(){ok(q.result||null);};q.onerror=function(){ok(null);};});}
function kPut(k,v){return new Promise(function(ok){if(!DB){lsSet('wml_'+k,v);return ok();}var t=DB.transaction('k','readwrite');t.objectStore('k').put(v,k);t.oncomplete=ok;t.onerror=ok;});}

/* ---------- parsing ---------- */
function ymd(s){var m=String(s||'').match(/(\d{1,2})-(\d{1,2})-(\d{4})/);return m?(+m[3])*10000+(+m[2])*100+(+m[1]):0;}
function dstr(d){d=d||0;return d?pad(d%100)+'.'+pad(Math.floor(d/100)%100)+'.'+Math.floor(d/10000):'';}
/* folder tree links (Inbox, Sent… with counts) and the "move to" select (every private folder) */
function parseFolders(doc){
  var F={};
  doc.querySelectorAll('select[name="tofid"] option').forEach(function(o){
    var v=o.value;if(!/^\d+$/.test(v))return;
    var nm=clean(o.textContent).replace(/^(private|shared)\s*:\s*/i,'');F[v]={id:v,name:nm.replace(/^inbox\//i,''),full:nm};
  });
  doc.querySelectorAll('a[href*="msgs?highfid="]').forEach(function(a){
    var h=a.getAttribute('href')||'';if(/explist|pageno|sortby|action/.test(h))return;
    var v=(h.match(/highfid=(\d+)/)||[])[1],m=clean(a.textContent).match(/^(.+?)\s*\((\d+)\)$/);if(!v||!m)return;
    if(!F[v])F[v]={id:v,name:m[1],full:m[1]};
    F[v].cnt=+m[2];if(v==='1')F[v].name=F[v].full='Shared Drafts';
  });
  return F;
}
function parseList(doc){
  var rows=[];
  doc.querySelectorAll('input[name="actionmsgid"]').forEach(function(cb){
    var tr=cb.closest('tr');if(!tr)return;var td=tr.querySelectorAll('td');if(td.length<6)return;
    var a=td[3].querySelector('a[href*="msgno="]');
    var n=+((a&&a.getAttribute('href').match(/msgno=(\d+)/))||[0,cb.value])[1];if(!n)return;
    var st=(tr.getAttribute('style')||'')+' '+(tr.getAttribute('bgcolor')||'');
    rows.push({n:n,fr:clean(td[1].textContent),s:clean(td[3].textContent),d:ymd(td[4].textContent),sz:clean(td[5].textContent),
      rd:!/#?f{6}\b/i.test(st.replace(/border-color:[^;]*/ig,''))});
  });
  var m=clean(doc.body?doc.body.textContent:'').match(/Messages\s+\d+\s*-\s*\d+\s+of\s+(\d+)/i);
  return {rows:rows,total:m?+m[1]:rows.length};
}
var SIG=/^\s*(best regards|kind regards|warm regards|regards|br,?$|b\.?r\.?$|thanks (&|and) (best )?regards|with (best |kind )?regards|thanks,?$|thank you,?$|rgds)/i;
var QUOTE=/^\s*(-{2,}\s*(original|forwarded) message|from:\s|sent:\s|on\s.{4,90}\swrote:|_{6,}|-{20,}\s*$|>)/i;
function textOf(el){
  var c=el.cloneNode(true);
  c.querySelectorAll('script,style').forEach(function(x){x.remove();});
  c.querySelectorAll('br').forEach(function(x){x.replaceWith('\n');});
  c.querySelectorAll('div,p,tr,li,h1,h2,h3,h4').forEach(function(x){x.append('\n');});
  return (c.textContent||'').replace(/\u00a0/g,' ').replace(/[ \t]+/g,' ').replace(/ *\n */g,'\n').replace(/\n{3,}/g,'\n\n').trim();
}
function parseDets(doc){
  var st=[].find.call(doc.querySelectorAll('strong'),function(s){return /^Date:$/i.test(clean(s.textContent));});
  if(!st)return null;
  var tb=st.closest('table'),H={},body=null;
  [].forEach.call(tb.querySelectorAll('tr'),function(tr){
    var s=tr.querySelector('strong'),td=tr.querySelectorAll('td');
    if(s&&td.length>=2)H[clean(s.textContent).replace(/:$/,'').toLowerCase()]=clean(td[1].textContent);
    else if(td.length===1&&td[0].getAttribute('colspan')==='2')body=td[0];
  });
  var at=[];
  if(body)body.querySelectorAll('a[href*="MailDisplay"]').forEach(function(a){var m=clean(a.textContent).match(/view attachment\s+(.+?)(\s+\([^)]*\))?$/i);at.push(m?m[1]:clean(a.textContent));});
  var txt='';
  if(body){
    var pre=body.querySelector('pre');
    if(pre)txt=textOf(pre);
    else{var c=body.cloneNode(true);c.querySelectorAll('a[href*="MailDisplay"]').forEach(function(x){x.remove();});c.querySelectorAll('[data-marker="__SIG_PRE__"]').forEach(function(x){x.remove();});txt=textOf(c).replace(/^-{10,}.*part \d+.*$/gim,'');}
  }
  /* own text = until the quoted mail; the signature is dropped; the quote is kept short (forwards carry the content there) */
  var L=txt.split('\n'),own=[],q=[],inQ=false,sig=false;
  for(var i=0;i<L.length;i++){
    var l=L[i];
    if(!inQ&&QUOTE.test(l)&&own.join('').trim()){inQ=true;}
    if(inQ){q.push(l.replace(/^>\s?/,''));continue;}
    if(sig)continue;
    if(SIG.test(l)&&own.join('').trim()){sig=true;continue;}
    own.push(l);
  }
  var b=own.join('\n').replace(/\n{3,}/g,'\n\n').trim(),qq=q.join('\n').replace(/\n{3,}/g,'\n\n').trim();
  return {s:H.subject||'',from:H.from||'',to:H.to||'',cc:H.cc||'',dt:H.date||'',by:H['dist by']||'',at:at,b:b.slice(0,3000),q:qq.slice(0,1500)};
}
/* case numbers in mail: ES-157/25, V-112/26 … (a letter part is needed, so dates are not taken) */
var REF=/\b([A-Z]{1,4})\s?-\s?(\d{1,4})\s?\/\s?(\d{2})\b/g;
function refsOf(t){var o={},m;REF.lastIndex=0;while((m=REF.exec(String(t||'').toUpperCase())))o[m[1]+'-'+(+m[2])+'/'+m[3]]=1;return Object.keys(o);}

/* ---------- state ---------- */
var M={},FOL={},FS={},CASE={};   /* M msgno -> msg; FOL folder id -> {name}; FS folder id -> {page,done,total}; CASE ref -> status */
var S=lsGet('wml1')||{q:'',y:'',f:'',sel:''};
function saveS(){lsSet('wml1',S);}
(await dbAll()).forEach(function(m){M[m.n]=m;});
FOL=(await kGet('fol'))||{};FS=(await kGet('fs'))||{};CASE=(await kGet('case'))||{};
var OUT=/^(sent|drafts\/sent)$/i;
function isOut(m){var f=FOL[m.f];return m.f==='76'||(f&&OUT.test(f.full||f.name));}

/* ---------- search ---------- */
function norm(s){return String(s||'').toLowerCase().replace(/ё/g,'е').replace(/[^a-z0-9а-я\/]+/g,' ').replace(/([a-zа-я])\1+/g,'$1');}
function hay(m){if(m._h===undefined)m._h=' '+norm([m.s,m.fr,m.from,m.to,m.cc,(m.at||[]).join(' '),m.b,m.q].join(' '))+' ';return m._h;}
var VOC=null,VOCN=0;
function vocab(){var n=Object.keys(M).length;if(VOC&&VOCN===n)return VOC;var s=new Set();for(var k in M)hay(M[k]).split(' ').forEach(function(w){if(w.length>=4&&!/\d/.test(w))s.add(w);});VOC=Array.from(s);VOCN=n;return VOC;}
function lev1(a,b,max){
  if(Math.abs(a.length-b.length)>max)return false;
  var p=[],i,j;for(j=0;j<=b.length;j++)p[j]=j;
  for(i=1;i<=a.length;i++){var c=[i],mn=i;for(j=1;j<=b.length;j++){c[j]=Math.min(p[j]+1,c[j-1]+1,p[j-1]+(a[i-1]===b[j-1]?0:1));if(c[j]<mn)mn=c[j];}if(mn>max)return false;p=c;}
  return p[b.length]<=max;
}
/* query: words joined by space or + must all be there; a typo of one letter (two in long words) is forgiven */
function parseQ(q){
  return norm(String(q||'').replace(/\+/g,' ')).split(' ').filter(Boolean).map(function(w){
    var alts=[w];
    if(w.length>=5&&!/\d/.test(w)){var mx=w.length>=9?2:1,seen={};seen[w]=1;vocab().forEach(function(v){if(v.indexOf(w)>=0||v.length<w.length-mx)return;for(var L=w.length-mx;L<=w.length+mx;L++){var pf=v.slice(0,L);if(pf.length===L&&!seen[pf]&&lev1(w,pf,mx)){seen[pf]=1;alts.push(pf);break;}}});}
    return alts.slice(0,30);
  });
}
function rxOf(W){
  var parts=[];W.forEach(function(al){al.forEach(function(w){var r=w.split('').map(function(ch){return /[a-zа-я]/.test(ch)?ch.replace(/е/,'[её]')+'+':ch.replace(/[.*+?^${}()|[\]\\\/]/g,'\\$&');}).join(w.length<=2?'':'[^a-z0-9а-яё]?');parts.push(w.length<=2?'(?<![a-z0-9а-яё])'+r+'(?![a-z0-9а-яё])':r);});});
  return parts.length?new RegExp('('+parts.join('|')+')','gi'):null;
}
function mark(s,rx){var t=esc(s);return rx?t.replace(rx,'<mark>$1</mark>'):t;}
function matches(m,W){var h=hay(m);return W.every(function(al){return al.some(function(w){return h.indexOf(w.length<=2?' '+w+' ':w)>=0;});});}

/* ---------- threads: same subject (without Re:/FW:) or same case number ---------- */
function subjKey(s){
  var t=String(s||'').replace(/\.\.\.\s*$/,'');
  for(var i=0;i<6;i++)t=t.replace(/^\s*((re|fw|fwd|fd|tr|aw|wg|antw|follow up msg)\s*(\[\d+\])?\s*[:\/]\s*)/i,'');
  return norm(t).replace(/\b(lng\/c|lng c|lngc|clean planet|clp|v7cy8|imo \d+)\b/g,' ').replace(/\s+/g,' ').trim().slice(0,100);
}
function trunc(m){return m.b===undefined&&/\.\.\.\s*$/.test(m.s||'');}
var TH=null,THN=-1;
function threads(){
  var n=Object.keys(M).length;if(TH&&THN===n&&!TDIRTY)return TH;
  var par={};function f(x){while(par[x]!==x){par[x]=par[par[x]];x=par[x];}return x;}function u(a,b){a=f(a);b=f(b);if(a!==b)par[a]=b;}
  var keyOwner={},refOwner={},tr=[];
  for(var k in M){
    var m=M[k],id='m'+m.n;par[id]=id;
    var sk=subjKey(m.s);
    if(trunc(m))tr.push([sk,id]);else if(sk.length>=4){if(keyOwner[sk])u(id,keyOwner[sk]);else keyOwner[sk]=id;}
    /* case numbers in the subject join threads; in the text only when there are one or two (a weekly report lists them all) */
    var rs=refsOf(m.s),rb=refsOf((m.b||'').slice(0,800));
    m._r=rs.concat(rb.length<=2?rb.filter(function(x){return rs.indexOf(x)<0;}):[]);
    rs.forEach(function(r){if(refOwner[r])u(id,refOwner[r]);else refOwner[r]=id;});
  }
  /* list subjects are cut with "..." (unread mail): join with a full subject that starts the same */
  var keys=Object.keys(keyOwner).sort();
  tr.forEach(function(x){
    var sk=x[0],lo=0,hi=keys.length;
    while(lo<hi){var mid=(lo+hi)>>1;if(keys[mid]<sk)lo=mid+1;else hi=mid;}
    if(sk.length>=8&&lo<keys.length&&keys[lo].indexOf(sk)===0)u(x[1],keyOwner[keys[lo]]);
    else if(sk.length>=4){var kk='~'+sk;if(keyOwner[kk])u(x[1],keyOwner[kk]);else keyOwner[kk]=x[1];}
  });
  var g={};for(var k2 in M){var r=f('m'+k2);(g[r]=g[r]||[]).push(M[k2]);}
  TH={};for(var r2 in g){var ms=g[r2].sort(function(a,b){return a.d-b.d||a.n-b.n;});TH[r2]=ms;ms.forEach(function(m){m._t=r2;});}
  THN=n;TDIRTY=false;return TH;
}
var TDIRTY=true;
var DONE=/(received on ?board|rcvd on ?board|received onboard|delivered on ?board|delivered to (the )?(vessel|ship)|landed on ?board|received in good (order|condition)|(spares?|items?|goods|parcels?|cases?|colli|package)( \w+){0,3} (have been |has been |were |was |are )?(received|rcvd|delivered)|case (can be |may be |is |has been )?closed|pls close (the )?case|please close (the )?case|delivery note signed|duly received)/i;
var ASK=/(confirm|advise|inform|revert|notify|update)( \w+){0,3} (when|once|upon|after|if|whether)|pls confirm|please confirm|to be confirmed|not (yet )?(been )?(received|delivered)|yet to be|still (not|pending|awaiting)|awaiting|will be delivered|to be delivered|pending delivery|eta\b/i;
function sentences(t){return String(t||'').split(/[\n.!?]+/).map(clean).filter(Boolean);}
function verdict(ms){
  var last=ms[ms.length-1],hit=null;
  for(var i=ms.length-1;i>=0&&!hit;i--){
    var ss=sentences(ms[i].s+'\n'+(ms[i].b||''));
    for(var j=0;j<ss.length;j++){if(DONE.test(ss[j])&&!ASK.test(ss[j])){hit={m:ms[i],t:ss[j]};break;}}
  }
  var cs=[],seen={};ms.forEach(function(m){(m._r||[]).forEach(function(r){var c=CASE[r]||CASE[r.replace(/^[A-Z]+-/,'')];if(c&&!seen[c.no]){seen[c.no]=1;cs.push(c);}});});
  var csDone=cs.length&&cs.every(function(c){return /clos|receiv|deliver|complet|^CLO|^REC/i.test(c.st);});
  var days=Math.round((todayN()-dnum(last.d))/864e5);
  if(hit&&(!cs.length||csDone))return {k:'ok',l:'похоже, привезли / закрыто',why:hit,cs:cs};
  if(csDone)return {k:'ok',l:'кейс закрыт в VMA',why:hit,cs:cs};
  if(hit)return {k:'ok',l:'похоже, получено',why:hit,cs:cs};
  if(isOut(last)&&days>=3)return {k:'wait',l:'ждём ответа · '+days+' дн',why:null,cs:cs};
  if(!isOut(last)&&/(pls|please|kindly)\s+(confirm|advise|revert|reply|send|provide|forward)/i.test(last.b||''))return {k:'ask',l:'просят наш ответ',why:null,cs:cs};
  return {k:'open',l:'в работе',why:null,cs:cs};
}
function dnum(d){return new Date(Math.floor(d/10000),Math.floor(d/100)%100-1,d%100).getTime();}
function todayN(){return new Date(NOW.getFullYear(),NOW.getMonth(),NOW.getDate()).getTime();}

/* ---------- reading VMA: folder lists, then texts of read messages, newest first ---------- */
var RUN=false,STOP=false,ERR='',PROG={pages:0,bodies:0},LASTDRAW=0;
function alive(){return !!document.getElementById(ID)&&!STOP;}
async function saveFS(){await kPut('fs',FS);}
/* texts are read by themselves only for the last 6 months (lighter on VMA); older ones after «Тексты старых писем» */
function txtCut(){if(S.oldTxt)return 0;var d=new Date();d.setMonth(d.getMonth()-6);return d.getFullYear()*10000+(d.getMonth()+1)*100+d.getDate();}
function oldLeft(){var c=txtCut(),n=0;if(!c)return 0;for(var k in M){var m=M[k];if(m.rd&&m.b===undefined&&(m.e||0)<2&&m.d<c)n++;}return n;}
function bodyQueue(){
  var q=[],cut=txtCut();for(var k in M){var m=M[k];if(m.rd&&m.b===undefined&&(m.e||0)<2&&m.d>=cut)q.push(m);}
  return q.sort(function(a,b){return b.d-a.d||b.n-a.n;});
}
async function readPage(fid,p){
  var doc=await get(MS+'?highfid='+fid+'&pageno='+p),L=parseList(doc),put=[],known=0;
  if(p===0&&fid===firstFolder()){var F=parseFolders(doc);if(Object.keys(F).length){F['50']=F['50']||{id:'50',name:'Inbox',full:'Inbox'};for(var k in F)FOL[k]=Object.assign(FOL[k]||{},F[k]);await kPut('fol',FOL);}}
  L.rows.forEach(function(r){
    var m=M[r.n];
    if(m&&m.f===fid&&m.rd===r.rd){known++;return;}
    if(!m){m=M[r.n]={n:r.n};TDIRTY=true;}
    m.f=fid;m.fr=r.fr;if(!m.s||m.b===undefined)m.s=r.s;m.d=r.d;m.sz=r.sz;m.rd=r.rd;delete m._h;put.push(m);
  });
  await dbPut(put);PROG.pages++;
  FS[fid]=FS[fid]||{page:0,done:false};FS[fid].total=L.total;
  return {rows:L.rows.length,allKnown:L.rows.length>0&&known===L.rows.length,pages:Math.ceil(L.total/10)};
}
function firstFolder(){return '50';}
/* one folder failing does not stop the others; a lost login stops everything */
async function rp(f,p){try{return await readPage(f,p);}catch(e){if(/войти/.test(e.message))throw e;ERR=((FOL[f]||{}).name||f)+': '+e.message;return null;}}
function folderIds(){var ids=Object.keys(FOL).filter(function(k){return !SKIP.test(FOL[k].full||FOL[k].name);});if(ids.indexOf('50')<0)ids.unshift('50');if(ids.indexOf('76')<0)ids.push('76');return ids;}
async function crawlLists(full){
  await readPage('50',0);   /* folder names come from the first page */
  var ids=folderIds();
  if(full)ids.forEach(function(f){FS[f]={page:0,done:false};});
  /* new mail on top: every finished folder is read from page 0 until a page has nothing new */
  for(var i=0;i<ids.length&&alive();i++){
    var f=ids[i];if(!FS[f]||!FS[f].done)continue;
    for(var p=0;alive();p++){var r=await rp(f,p);draw();if(!r||r.allKnown||p+1>=r.pages)break;}
  }
  await saveFS();
  /* first reading: page by page, all folders in turn, remembered so it goes on next time */
  var more=true;
  while(more&&alive()){
    more=false;
    for(var j=0;j<ids.length&&alive();j++){
      var g=ids[j];FS[g]=FS[g]||{page:0,done:false};if(FS[g].done)continue;
      var r2=await rp(g,FS[g].page);if(!r2)continue;
      FS[g].page++;if(!r2.rows||FS[g].page>=r2.pages){FS[g].done=true;FS[g].page=0;}else more=true;
      await saveFS();draw();
    }
  }
}
async function crawlBodies(){
  var idle=0;
  while(alive()){
    var q=bodyQueue();
    if(!q.length){if(!LISTING)break;await sleep(1500);continue;}
    var batch=q.slice(0,40),put=[];
    await pool(batch,async function(m){
      if(!alive())return;
      try{
        var p=parseDets(await get(MS+'?action=dets&msgno='+m.n+'&highfid='+m.f));
        if(!p){m.e=(m.e||0)+1;}
        else{if(p.s)m.s=p.s;m.from=p.from;m.to=p.to;m.cc=p.cc;m.at=p.at;m.b=p.b;m.q=p.q;m.by=p.by;delete m._h;TDIRTY=true;PROG.bodies++;}
      }catch(e){if(/войти/.test(e.message)){ERR=e.message;STOP=true;}m.e=(m.e||0)+1;}
      put.push(m);
    },2);
    await dbPut(put);draw();
  }
}
async function pool(items,fn,par){var next=0;async function w(){while(next<items.length){await fn(items[next++]);}}var ws=[];for(var i=0;i<Math.min(par,items.length);i++)ws.push(w());await Promise.all(ws);}
/* case statuses from the Supply and Spare case lists (the Cases bookmark remembers which list addresses work) */
async function readCases(){
  var cl=(lsGet('csx1')||{}).lists||{},vsl=new URL(location.href).searchParams.get('vslid')||lsGet('wmr1vsl')||'622';
  var urls=[cl.supply||ROOT+'/suppl/supcadmin?action=view&vslid='+vsl,cl.spare||ROOT+'/spcs/scadmin?action=view&vslid='+vsl],got={};
  for(var i=0;i<urls.length;i++){
    try{
      var doc=await get(urls[i]),src=i?'Spare':'Supply';
      doc.querySelectorAll('a[href*="action=dets"]').forEach(function(a){
        var no=clean(a.textContent);if(!/\d+\s*\/\s*\d\d/.test(no))return;
        var tr=a.closest('tr'),td=[].slice.call(tr?tr.querySelectorAll('td'):[]);
        var stc=td.find(function(x,j){return j>1&&(x.getAttribute('title')||/displayActiveLabel/.test(x.getAttribute('onmouseover')||''));});
        var st=stc?(stc.getAttribute('title')||((stc.getAttribute('onmouseover')||'').match(/displayActiveLabel\([^,]*,\s*'([^']*)'/)||[])[1]||clean(stc.textContent)):clean((td[2]||{}).textContent||'');
        var c={no:no,src:src,st:st,href:new URL(a.getAttribute('href'),new URL(urls[i],location.href)).href};
        var r=refsOf(no);if(r.length)got[r[0]]=c;var dg=(no.match(/(\d+)\s*\/\s*(\d\d)/)||[]);if(dg[1])got[(+dg[1])+'/'+dg[2]]=got[(+dg[1])+'/'+dg[2]]?{no:'?',st:'?'}:c;
      });
    }catch(e){if(/войти/.test(e.message))throw e;}
  }
  for(var k in got)if(got[k].no==='?')delete got[k];
  if(Object.keys(got).length){CASE=got;await kPut('case',CASE);}
}
var LISTING=false;
async function sync(full){
  if(RUN)return;RUN=true;STOP=false;ERR='';PROG={pages:0,bodies:0};LISTING=true;draw();
  try{
    readCases().catch(function(){});
    var lists=crawlLists(full).catch(function(e){ERR=e.message;STOP=/войти/.test(e.message);}).then(function(){LISTING=false;});
    await Promise.all([lists,crawlBodies().catch(function(e){ERR=e.message;})]);
    if(!STOP)await crawlBodies().catch(function(e){ERR=e.message;});
  }finally{RUN=false;LISTING=false;draw(true);}
}

/* ---------- UI ---------- */
var R=document.createElement('div');R.id=ID;
var css='#wml{position:fixed;inset:0;z-index:2147483646;background:#F4F6F8;color:#16202B;font:14px/1.4 Arial,Helvetica,sans-serif;display:flex;flex-direction:column;text-align:left}'+
'#wml *{box-sizing:border-box;font-family:inherit}'+
'#wml .hd{display:flex;flex-wrap:wrap;gap:8px;align-items:center;padding:10px 14px;background:#00007F;color:#fff}'+
'#wml .hd b.t{font-size:18px;margin-right:4px}'+
'#wml input.q{flex:1;min-width:260px;height:38px;border:0;border-radius:7px;padding:0 12px;font-size:16px;color:#16202B}'+
'#wml select{height:36px;border:0;border-radius:6px;padding:0 6px;font-size:14px;max-width:200px}'+
'#wml button{cursor:pointer;font-size:14px;border-radius:6px}'+
'#wml .bt{height:36px;padding:0 12px;border:0;background:#fff;color:#16202B}'+
'#wml .ai{background:#FFD54F;font-weight:bold}'+
'#wml .st{display:flex;flex-wrap:wrap;gap:6px 14px;align-items:center;padding:7px 14px;font-size:13px;background:#EEF3FA;color:#22324A;border-bottom:1px solid #DCE3EA}'+
'#wml .st .bar{display:inline-block;width:120px;height:8px;background:#fff;border-radius:4px;vertical-align:middle;overflow:hidden;margin:0 6px}'+
'#wml .st .bar i{display:block;height:100%;background:#1F4E8C}'+
'#wml .lk{border:1px solid #C9D2DC;background:#fff;padding:3px 9px;font-size:12px}'+
'#wml .bd{flex:1;display:flex;gap:14px;padding:12px 14px;min-height:0}'+
'#wml .tl{width:44%;max-width:600px;overflow-y:auto;display:flex;flex-direction:column;gap:8px;padding-right:4px}'+
'#wml .tc{background:#fff;border:1px solid #DCE3EA;border-radius:9px;padding:10px 12px;cursor:pointer;display:flex;flex-direction:column;gap:4px}'+
'#wml .tc.on{border-color:#00007F;box-shadow:inset 0 0 0 2px #00007F}'+
'#wml .tc .s{font-weight:bold;font-size:14px}'+
'#wml .m{color:#4A5868;font-size:12.5px}'+
'#wml .lb{display:inline-block;font-size:11px;font-weight:bold;border-radius:999px;padding:2px 8px;margin-right:6px}'+
'#wml .k-ok{background:#E3F4E8;color:#1D6B36}#wml .k-wait{background:#FEF0C7;color:#93370D}#wml .k-ask{background:#FDE7E5;color:#8C1D13}#wml .k-open{background:#E8EDFB;color:#1F3A8A}'+
'#wml .cs{display:inline-block;font-size:12px;border-radius:5px;padding:2px 7px;margin:2px 4px 0 0;background:#EEF1F4;color:#4A5868;text-decoration:none}'+
'#wml .cs.ok{background:#E3F4E8;color:#1D6B36}'+
'#wml .tv{flex:1;min-width:0;background:#fff;border:1px solid #DCE3EA;border-radius:9px;overflow-y:auto}'+
'#wml .tv .th{padding:12px 14px;border-bottom:1px solid #DCE3EA;position:sticky;top:0;background:#fff}'+
'#wml .tv .th .s{font-size:16px;font-weight:bold;margin-bottom:4px}'+
'#wml .ms{display:flex;gap:12px;padding:10px 14px;border-bottom:1px solid #EEF1F4}'+
'#wml .ms.hit{background:#FFFBEA}'+
'#wml .ms .d{width:86px;flex:none;font-size:12px;color:#4A5868}'+
'#wml .ms .x{flex:1;min-width:0;font-size:13px}'+
'#wml .ms .tx{white-space:pre-wrap;margin-top:3px;line-height:1.45}'+
'#wml .ms .at{color:#1F4E8C;font-size:12px;margin-top:3px}'+
'#wml .ms a.op{font-size:12px;white-space:nowrap;color:#1F4E8C}'+
'#wml .more{color:#1F4E8C;cursor:pointer;font-size:12px}'+
'#wml mark{background:#FFE58F;color:inherit;padding:0 1px;border-radius:2px}'+
'#wml .msg{padding:24px;color:#4A5868;font-size:15px}'+
'#wml .dlg{position:absolute;inset:0;background:rgba(22,32,43,.45);display:flex;justify-content:center;align-items:flex-start;padding:30px 14px;overflow:auto}'+
'#wml .dlg>div{width:100%;max-width:880px;background:#fff;border-radius:12px;padding:16px 18px;display:flex;flex-direction:column;gap:10px}'+
'#wml .dlg input[type=text]{height:38px;border:1px solid #C9D2DC;border-radius:6px;padding:0 10px;font-size:14px;width:100%}'+
'#wml .dlg textarea{width:100%;height:380px;font:12px/1.5 Consolas,monospace;border:1px solid #C9D2DC;border-radius:8px;padding:8px}'+
'#wml .dlg .w{font-size:12px;color:#8C1D13;background:#FDE7E5;border-radius:8px;padding:8px 10px}'+
'#wml .pb{height:38px;padding:0 14px;border:0;background:#00007F;color:#fff;font-weight:bold}'+
'#wml .sb{height:38px;padding:0 12px;border:1px solid #C9D2DC;background:#fff}';
R.innerHTML='<style>'+css+'</style><div class="hd"><b class="t">Почта</b>'+
  '<input class="q" placeholder="Что ищем: fall arrestor, co2 cartridge, ES-157/25… (все слова сразу, опечатка не страшна)">'+
  '<select data-y aria-label="Год"></select><select data-f aria-label="Папка"></select>'+
  '<button class="bt ai" data-a="ai">Для ИИ…</button><button class="bt" data-a="close">Закрыть ✕</button></div>'+
  '<div class="st"></div><div class="bd"><div class="tl"></div><div class="tv"></div></div>';
document.body.appendChild(R);
var Q=R.querySelector('input.q'),ST=R.querySelector('.st'),TL=R.querySelector('.tl'),TV=R.querySelector('.tv'),YS=R.querySelector('[data-y]'),FSel=R.querySelector('[data-f]');
Q.value=S.q||'';setTimeout(function(){Q.focus();Q.select();},50);
var RES=[],OPEN={},W=[],RX=null;
function cnt(){var a=0,b=0,u=0;for(var k in M){a++;if(M[k].b!==undefined)b++;else if(!M[k].rd)u++;}return {all:a,txt:b,unread:u};}
function status(){
  var c=cnt(),h='Копия почты на этом ПК: <b>'+c.all.toLocaleString('ru')+'</b> писем, с текстом <b>'+c.txt.toLocaleString('ru')+'</b>';
  if(c.unread)h+=' · непрочитанных '+c.unread+' (их текст не открываю, чтобы не пометить прочитанными)';
  if(RUN){
    var left=bodyQueue().length,fl=folderIds().filter(function(f){return !(FS[f]&&FS[f].done);}).length;
    h+=' · <b>читаю VMA</b>'+(LISTING?' списки (папок осталось '+fl+')':'')+' · тексты <span class="bar"><i style="width:'+(c.txt+left?Math.round(c.txt*100/(c.txt+left)):0)+'%"></i></span>осталось '+left+' <button class="lk" data-a="stop">Стоп</button>';
  }else h+=(oldLeft()?' <button class="lk" data-a="old" title="Тексты писем старше 6 месяцев: VMA отдаёт их по одному, это долго — запускайте в спокойное время">Тексты старых писем ('+oldLeft()+')</button>':'')+' <button class="lk" data-a="sync" title="Прочитать новые письма и дочитать тексты">↻ Новые письма</button> <button class="lk" data-a="full" title="Перечитать списки всех папок заново">Перечитать все списки</button>';
  var lt=S.last?new Date(S.last):null,od=lt&&Date.now()-S.last>864e5;if(lt)h+=' <span class="m"'+(od?' style="background:#FFE2BD;color:#7F3D00;padding:1px 6px;border-radius:4px"':'')+'>обновлено '+pad(lt.getDate())+'.'+pad(lt.getMonth()+1)+' '+pad(lt.getHours())+':'+pad(lt.getMinutes())+(od?' — старше суток, нажмите ↻ Новые письма':'')+'</span>';
  if(ERR)h+=' <b style="color:#8C1D13">'+esc(ERR)+'</b>';
  if(Q.value.trim())h+='<span style="margin-left:auto">Найдено: <b>'+RES.length+'</b> переписок · <b>'+RES.reduce(function(s,t){return s+t.hits;},0)+'</b> писем'+(RES.alts?' · '+esc(RES.alts):'')+(RES.stale?' <button class="lk" data-a="re">обновить выдачу</button>':'')+'</span>';
  ST.innerHTML=h;
}
function draw(force){
  if(!document.getElementById(ID))return;
  var t=Date.now();if(!force&&t-LASTDRAW<800)return;LASTDRAW=t;
  if(RES.length||!Q.value.trim())RES.stale=Q.value.trim()&&RES.n!==cnt().txt;else if(Q.value.trim()){search();return;}
  status();
}
function selects(){
  var ys={};for(var k in M){var y=Math.floor((M[k].d||0)/10000);if(y)ys[y]=1;}
  YS.innerHTML='<option value="">Все годы</option>'+Object.keys(ys).sort().reverse().map(function(y){return '<option'+(S.y===y?' selected':'')+'>'+y+'</option>';}).join('');
  FSel.innerHTML='<option value="">Все папки</option>'+folderIds().map(function(f){var o=FOL[f]||{name:f};return '<option value="'+f+'"'+(S.f===f?' selected':'')+'>'+esc(o.name)+'</option>';}).join('');
}
function search(){
  S.q=Q.value;saveS();
  W=parseQ(Q.value);RX=rxOf(W);RES=[];RES.n=cnt().txt;
  var extra=[];W.forEach(function(al){if(al.length>1)extra.push(al[0]+' ≈ '+al.slice(1,4).join(', '));});RES.alts=extra.join('; ');
  if(!W.length){TL.innerHTML='';TV.innerHTML='<div class="msg">Напишите, что ищем. Ищу в теме, тексте, отправителе и названиях вложений по всей копии почты.<br><br>Нажмите на переписку — справа все её письма по датам.</div>';status();return;}
  var T=threads(),by={};
  for(var k in M){var m=M[k];if(S.y&&Math.floor(m.d/10000)!==+S.y)continue;if(S.f&&m.f!==S.f)continue;if(matches(m,W)){by[m._t]=(by[m._t]||0)+1;}}
  for(var t in by){var ms=T[t];RES.push({id:t,ms:ms,hits:by[t],last:ms[ms.length-1]});}
  RES.sort(function(a,b){return b.last.d-a.last.d||b.last.n-a.last.n;});
  var h='',max=150;
  RES.slice(0,max).forEach(function(r){
    var v=r.v=verdict(r.ms),l=r.last,first=r.ms[0];
    h+='<div class="tc'+(S.sel===r.id?' on':'')+'" data-t="'+esc(r.id)+'"><div><span class="lb k-'+v.k+'">'+esc(v.l)+'</span><span class="m">'+r.ms.length+' писем · '+dstr(first.d)+(first.d!==l.d?'–'+dstr(l.d):'')+(r.hits<r.ms.length?' · совпало '+r.hits:'')+'</span></div>'+
      '<div class="s">'+mark(l.s||first.s,RX)+'</div>'+
      '<div class="m">Последнее: '+(isOut(l)?'мы → ':'')+esc(short(isOut(l)?(l.to||l.fr):(l.from||l.fr)))+' · '+dstr(l.d)+(v.why?' · «'+mark(cut(v.why.t,90),RX)+'»':'')+'</div>'+
      (v.cs.length?'<div>'+v.cs.map(csChip).join('')+'</div>':'')+'</div>';
  });
  if(RES.length>max)h+='<div class="msg">Показаны '+max+' самых свежих из '+RES.length+'. Уточните поиск или выберите год.</div>';
  if(!RES.length)h='<div class="msg">Ничего не нашлось'+(RUN?' — ещё читаю почту, попробуйте через минуту':'')+'.</div>';
  TL.innerHTML=h;
  if(!RES.some(function(r){return r.id===S.sel;}))S.sel=RES.length?RES[0].id:'';
  showThread();status();
}
function short(s){return clean(String(s||'').replace(/<[^>]*>|&lt;.*?&gt;|\S+@\S+/g,'')).replace(/[,;]\s*$/,'').slice(0,60)||clean(s).slice(0,60);}
function cut(s,n){s=clean(s);return s.length>n?s.slice(0,n-1)+'…':s;}
function csChip(c){var ok=/clos|receiv|deliver|complet|^CLO|^REC/i.test(c.st);return '<a class="cs'+(ok?' ok':'')+'" href="'+esc(c.href||'#')+'" target="_blank" rel="noopener">'+esc(c.src+' '+c.no+' · '+c.st)+'</a>';}
function showThread(){
  var r=RES.find(function(x){return x.id===S.sel;});
  TL.querySelectorAll('.tc').forEach(function(e){e.classList.toggle('on',e.dataset.t===S.sel);});
  if(!r){TV.innerHTML='';return;}
  var v=r.v||verdict(r.ms),h='<div class="th"><div class="s">'+mark(r.last.s||r.ms[0].s,RX)+'</div><span class="lb k-'+v.k+'">'+esc(v.l)+'</span>'+
    (v.why?'<span class="m">'+dstr(v.why.m.d)+': «'+mark(cut(v.why.t,160),RX)+'»</span>':'')+(v.cs.length?'<div>'+v.cs.map(csChip).join('')+'</div>':'')+'</div>';
  r.ms.forEach(function(m){
    var hit=W.length&&matches(m,W),out=isOut(m),txt=m.b!==undefined?(m.b||'(пусто)'):'',op=OPEN[m.n];
    var full=txt+(m.q?'\n\n— цитата —\n'+m.q:'');
    var t0=txt||m.q||'',show=op?full:(t0.length>420?t0.slice(0,419)+'…':t0);
    h+='<div class="ms'+(hit?' hit':'')+'"><div class="d">'+dstr(m.d)+'<br>'+(out?'исходящее':'входящее')+'<br><span class="m">'+esc((FOL[m.f]||{}).name||'')+'</span></div><div class="x">'+
      '<div><b>'+esc(short(out?'Мы':(m.from||m.fr)))+'</b> <span class="m">→ '+esc(short(out?(m.to||m.fr):(m.to||'')))+'</span></div>'+
      (m.b===undefined?'<div class="m">'+(m.rd?'текст ещё не прочитан':'не прочитано в VMA — текст не открываю, чтобы не снять «непрочитано»')+'</div>':'<div class="tx">'+mark(show,RX)+'</div>'+((full.length>show.length||op)?'<span class="more" data-o="'+m.n+'">'+(op?'свернуть':'показать полностью')+'</span>':''))+
      ((m.at&&m.at.length)?'<div class="at">Вложения: '+mark(m.at.join(', '),RX)+'</div>':'')+
      '</div><a class="op" href="'+esc(MS+'?action=dets&msgno='+m.n+'&highfid='+m.f)+'" target="_blank" rel="noopener">Открыть ↗</a></div>';
  });
  TV.innerHTML=h;TV.scrollTop=0;
}

/* ---------- "For AI": a compact extract of the found threads with the question ---------- */
function scrub(s){
  return String(s||'').replace(/\S+@\S+\.\w+/g,'[email]').replace(/\b(t|tel|tlf|mob|mobile|phone|fax|cell|whatsapp)\b\s*[:.]?\s*\+?[\d][\d\s()\/.-]{5,}\d/gi,'[тел]').replace(/\+\d[\d\s()\/.-]{7,}\d/g,'[тел]').replace(/[ \t]+/g,' ').replace(/\n{2,}/g,'\n').trim();
}
function aiText(question,opt){
  var lines=['Отвечай только по письмам и статусам ниже. Указывай дату и письмо, на которое опираешься. Если в письмах ответа нет — так и скажи, не угадывай.','Письма — переписка судна LNGC CLEAN PLANET с офисом, агентами и поставщиками. «Мы» = судно.','','ВОПРОС: '+question,''];
  var cs={};RES.forEach(function(r){(r.v||verdict(r.ms)).cs.forEach(function(c){cs[c.src+' '+c.no]=c.st;});});
  if(opt.cs&&Object.keys(cs).length){lines.push('СТАТУСЫ КЕЙСОВ В VMA: '+Object.keys(cs).map(function(k){return k+' — '+cs[k];}).join('; '));lines.push('');}
  var budget=opt.max,list=opt.one?RES.filter(function(r){return r.id===S.sel;}):RES.slice(0,12);
  list.forEach(function(r,i){
    var head='=== Переписка '+(i+1)+': '+cut(r.last.s||r.ms[0].s,120)+' · '+r.ms.length+' писем';
    lines.push(head);budget-=head.length;
    r.ms.forEach(function(m){
      if(budget<=0)return;
      var body=m.b!==undefined?m.b:'(текст не прочитан)';if(body.length<120&&m.q)body+=' | цитата: '+m.q.slice(0,500);
      var t='['+dstr(m.d)+' '+(isOut(m)?'Мы → '+short(m.to||m.fr):short(m.from||m.fr)+' → '+(short(m.to)||'нам'))+'] '+(m.s&&m.s!==r.last.s?'Тема: '+m.s+'. ':'')+cut(opt.scrub?scrub(body):body,opt.one?1500:700)+((m.at&&m.at.length)?' (вложения: '+m.at.join(', ')+')':'');
      lines.push(t);budget-=t.length;
    });
    lines.push('');
  });
  if(budget<=0)lines.push('… (обрезано по длине — уточните поиск или выберите одну переписку)');
  return lines.join('\n');
}
function aiDialog(){
  if(!RES.length){alert('Сначала найдите письма — выжимка делается из найденного.');return;}
  var d=document.createElement('div');d.className='dlg';
  var q0='Привозили ли на судно '+clean(Q.value)+'? Когда, по какому кейсу или письму? Закрыт ли вопрос?';
  d.innerHTML='<div><b style="font-size:18px">Для ИИ: выжимка по «'+esc(clean(Q.value))+'»</b>'+
    '<label class="m">Вопрос<input type="text" data-k="q" value="'+esc(q0)+'"></label>'+
    '<div style="display:flex;flex-wrap:wrap;gap:6px 16px;font-size:13px">'+
    '<label><input type="checkbox" data-k="one"> только открытая переписка</label>'+
    '<label><input type="checkbox" data-k="cs" checked> статусы кейсов из VMA</label>'+
    '<label><input type="checkbox" data-k="scrub" checked> убрать e-mail и телефоны</label></div>'+
    '<textarea readonly></textarea>'+
    '<div style="display:flex;flex-wrap:wrap;gap:8px;align-items:center"><span class="m" data-k="n"></span>'+
    '<button class="pb" data-k="copy">Копировать</button><button class="sb" data-k="dl">Скачать .txt</button><button class="sb" data-k="x" style="margin-left:auto">Закрыть</button></div>'+
    '<div class="w">Это переписка компании. Вставлять её во внешний ИИ можно, только если это разрешают правила компании (IT / кибербезопасность).</div></div>';
  R.appendChild(d);
  var ta=d.querySelector('textarea');
  function opt(){return {one:d.querySelector('[data-k=one]').checked,cs:d.querySelector('[data-k=cs]').checked,scrub:d.querySelector('[data-k=scrub]').checked,max:24000};}
  function upd(){ta.value=aiText(d.querySelector('[data-k=q]').value,opt());d.querySelector('[data-k=n]').textContent='≈ '+ta.value.length.toLocaleString('ru')+' символов';}
  upd();
  d.addEventListener('input',upd);d.addEventListener('change',upd);
  d.addEventListener('click',function(e){
    var k=e.target.dataset&&e.target.dataset.k;
    if(e.target===d||k==='x'){d.remove();return;}
    if(k==='copy'){ta.focus();ta.select();var ok=false;try{ok=document.execCommand('copy');}catch(x){}e.target.textContent=ok?'Скопировано ✓':'Выделено — Ctrl+C';setTimeout(function(){e.target.textContent='Копировать';},1800);}
    if(k==='dl'){var a=document.createElement('a');a.href=URL.createObjectURL(new Blob([ta.value],{type:'text/plain;charset=utf-8'}));a.download='mail-'+norm(Q.value).trim().replace(/\s+/g,'-').slice(0,40)+'.txt';document.body.appendChild(a);a.click();setTimeout(function(){URL.revokeObjectURL(a.href);a.remove();},500);}
  });
}

/* ---------- events ---------- */
var tmr;Q.addEventListener('input',function(){clearTimeout(tmr);tmr=setTimeout(search,250);});
YS.addEventListener('change',function(){S.y=YS.value;search();});
FSel.addEventListener('change',function(){S.f=FSel.value;search();});
function onKey(e){
  if(!document.getElementById(ID)){document.removeEventListener('keydown',onKey,true);return;}
  if(R.contains(e.target))e.stopPropagation();
  if(e.key==='Escape'){e.preventDefault();var dl=R.querySelector('.dlg');if(dl){dl.remove();return;}if(Q.value){Q.value='';search();}else close();}
}
document.addEventListener('keydown',onKey,true);
function close(){STOP=true;R.remove();document.removeEventListener('keydown',onKey,true);}
R.addEventListener('click',function(e){
  var t=e.target.closest('[data-a],[data-t],[data-o]');if(!t||e.target.closest('a'))return;
  var a=t.dataset.a;
  if(a==='close')return close();
  if(a==='stop'){STOP=true;status();return;}
  if(a==='sync'){if(!RUN)go(false);return;}
  if(a==='old'){if(!RUN){S.oldTxt=true;saveS();go(false);}return;}
  if(a==='full'){if(!RUN&&confirm('Перечитать списки всех папок заново? Тексты уже прочитанных писем останутся, это займёт время.'))go(true);return;}
  if(a==='re'){search();return;}
  if(a==='ai')return aiDialog();
  if(t.dataset.t){S.sel=t.dataset.t;saveS();showThread();return;}
  if(t.dataset.o){OPEN[t.dataset.o]=!OPEN[t.dataset.o];var y=TV.scrollTop;showThread();TV.scrollTop=y;}
});
async function go(full){await sync(full);if(!ERR){S.last=Date.now();saveS();}selects();search();}
selects();search();
/* opening reads nothing from VMA: the saved copy is searched; VMA is read only by ↻ Новые письма */
if(!Object.keys(M).length)TV.innerHTML='<div class="msg">Копии почты на этом ПК ещё нет. Нажмите <b>↻ Новые письма</b> вверху: закладка прочитает списки всех папок и тексты прочитанных писем за последние 6 месяцев, по одному письму, самые новые первыми. Это долго — лучше в спокойное время; можно закрыть и продолжить потом.</div>';
status();
})();
