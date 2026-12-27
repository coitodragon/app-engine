/* PMS search over VMA (23.12.2026): every job of every rank and period, done or not; the job card reads its VMA page for the history.
   Reads only (GET): ism/ism_pms (whole PMS, as the board) and ism/ism_pmsact?id= (one job page). Never submits. */
(async function(){
var ID='ppf',old=document.getElementById(ID);if(old){old.remove();return;}
var KEY='ppf1',S={q:'',ranks:[],st:'',per:'',sel:''};
try{var sv=JSON.parse(localStorage.getItem(KEY)||'null');if(sv)for(var k in sv)S[k]=sv[k];}catch(e){}
function save(){try{localStorage.setItem(KEY,JSON.stringify(S));}catch(e){}}
function esc(s){return String(s==null?'':s).replace(/[&<>"']/g,function(c){return {'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c];});}
function clean(s){return String(s||'').replace(/\u00a0/g,' ').replace(/\s+/g,' ').trim();}
var DAY=864e5,T0=new Date();T0.setHours(0,0,0,0);
function dmy(s){var m=/^(\d\d)\/(\d\d)\/(\d\d)$/.exec(s||'');return m?new Date(2000+ +m[3],+m[2]-1,+m[1]):null;}
function fd(d){return d?('0'+d.getDate()).slice(-2)+'.'+('0'+(d.getMonth()+1)).slice(-2)+'.'+d.getFullYear():'';}

/* ---------- cache on this PC ---------- */
var DB=await new Promise(function(ok){try{var r=indexedDB.open('ppf',1);r.onupgradeneeded=function(){r.result.createObjectStore('k');};r.onsuccess=function(){ok(r.result);};r.onerror=function(){ok(null);};}catch(e){ok(null);}});
function kGet(k){return new Promise(function(ok){if(!DB)return ok(null);var q=DB.transaction('k').objectStore('k').get(k);q.onsuccess=function(){ok(q.result||null);};q.onerror=function(){ok(null);};});}
function kPut(k,v){return new Promise(function(ok){if(!DB)return ok();var t=DB.transaction('k','readwrite');t.objectStore('k').put(v,k);t.oncomplete=ok;t.onerror=ok;});}

/* ---------- one job page (history), GET only ---------- */
async function getDoc(path){
  var u=new URL(path,location.origin+'/vma/ism/');
  if(u.origin!==location.origin||u.pathname!=='/vma/ism/ism_pmsact'||!/^\d+$/.test(u.searchParams.get('id')||''))throw new Error('unexpected request');
  var r=await fetch(u.href,{credentials:'include',cache:'no-store'});
  if(!r.ok)throw new Error('VMA ответила HTTP '+r.status);
  var b=await r.arrayBuffer(),head=new TextDecoder('iso-8859-1').decode(b.slice(0,4096));
  var cs=((r.headers.get('content-type')||'').match(/charset=["']?([\w-]+)/i)||head.match(/charset=["']?([\w-]+)/i)||[])[1]||'utf-8';
  var t;try{t=new TextDecoder(cs).decode(b);}catch(e){t=new TextDecoder('utf-8').decode(b);}
  var doc=new DOMParser().parseFromString(t,'text/html');
  if(doc.querySelector('input[type="password"]'))throw new Error('VMA просит войти заново');
  return doc;
}
var DATE=/\b(\d{1,2}[\/.\-]\d{1,2}[\/.\-](\d{4}|\d{2}))\b/;
/* rows of the job page that start with a date (done reports); the form for a new report is skipped */
function history(doc){
  var out=[],seen={};
  doc.querySelectorAll('tr').forEach(function(tr){
    if(tr.querySelector('tr')||tr.closest('form')&&tr.querySelector('input:not([type=hidden]),textarea,select'))return;
    var tds=[].filter.call(tr.children,function(e){return /^T[DH]$/.test(e.tagName);});if(tds.length<2)return;
    var cells=tds.map(function(td){return clean(td.textContent);});
    var di=-1;for(var i=0;i<Math.min(3,cells.length);i++)if(DATE.test(cells[i])&&cells[i].length<=40){di=i;break;}
    if(di<0)return;
    var txt=cells.filter(Boolean).join(' · ');if(seen[txt]||txt.length<10)return;seen[txt]=1;
    var m=cells[di].match(DATE)[1].split(/[\/.\-]/),y=+m[2];if(y<100)y+=2000;
    out.push({d:new Date(y,+m[1]-1,+m[0]),cells:cells.filter(Boolean)});
  });
  return out.sort(function(a,b){return b.d-a.d;});
}

/* ---------- search ---------- */
function norm(s){return String(s||'').toLowerCase().replace(/[^a-z0-9а-яё\/]+/g,' ').replace(/([a-zа-яё])\1+/g,'$1');}
function lev(a,b,max){
  if(Math.abs(a.length-b.length)>max)return false;var p=[],i,j;for(j=0;j<=b.length;j++)p[j]=j;
  for(i=1;i<=a.length;i++){var c=[i],mn=i;for(j=1;j<=b.length;j++){c[j]=Math.min(p[j]+1,c[j-1]+1,p[j-1]+(a[i-1]===b[j-1]?0:1));if(c[j]<mn)mn=c[j];}if(mn>max)return false;p=c;}
  return p[b.length]<=max;
}
var ROWS=[],VOC=[],READ=null;
function prep(){
  var voc={};
  ROWS.forEach(function(j){
    j.ranksArr=(j.ranks||'').split(',').map(function(x){return x.trim();}).filter(Boolean);
    var ld=dmy(j.lastDone),p=(j.periodicity||'').split('/');
    if(j.lastDone==='null')j.lastDone='';j.ld=ld;j.title=(j.name&&j.name!==j.machine?(j.machine&&j.name.indexOf(j.machine)<0&&j.name.length<40?j.machine+' · '+j.name:j.name):j.machine||j.name).replace(/,+\s*$/,'');
    if(ld&&+p[1]>0){j.due=new Date(ld.getTime()+(+p[1])*DAY);j.left=Math.round((j.due-T0)/DAY);}else{j.due=null;j.left=null;}
    j._t=' '+norm(j.title+' '+j.machine)+' ';
    j._h=' '+norm([j.title,j.machine,j.name,j.job,j.desc,j.note,j.lastReport,j.location,j.period,j.id].join(' '))+' ';
    j._h.split(' ').forEach(function(w){if(w.length>=5&&!/\d/.test(w))voc[w]=1;});
  });
  VOC=Object.keys(voc);
}
function words(q){
  return norm(String(q||'').replace(/\+/g,' ')).split(' ').filter(Boolean).map(function(w){
    var al=[w];
    if(w.length>=5&&!/\d/.test(w)){var mx=w.length>=9?2:1,seen={};seen[w]=1;VOC.forEach(function(v){if(v.indexOf(w)>=0)return;for(var L=w.length-mx;L<=w.length+mx;L++){var pf=v.slice(0,L);if(pf.length===L&&!seen[pf]&&lev(w,pf,mx)){seen[pf]=1;al.push(pf);break;}}});}
    return al.slice(0,30);
  });
}
function has(h,al){return al.some(function(w){return h.indexOf(w.length<=2?' '+w+' ':w)>=0;});}
function rx(W){var p=[];W.forEach(function(al){al.forEach(function(w){var r=w.split('').map(function(ch){return /[a-zа-яё]/.test(ch)?ch+'+':ch.replace(/[.*+?^${}()|[\]\\\/]/g,'\\$&');}).join(w.length<=2?'':'[^a-z0-9а-яё]?');p.push(w.length<=2?'(?<![a-z0-9])'+r+'(?![a-z0-9])':r);});});return p.length?new RegExp('('+p.join('|')+')','gi'):null;}
function mk(s,r){var t=esc(s);return r?t.replace(r,'<mark>$1</mark>'):t;}
function stOf(j){
  if(j.queue==='1')return ['IN QUEUE','#E9F2FF','#0055CC'];
  if(j.status==='alarm'||j.rhStatus==='alarm')return ['Просрочено','#FFECEB','#AE2E24'];
  if(j.status==='warn'||j.rhStatus==='warn')return ['Скоро','#FFF7D6','#7F5F01'];
  if(j.lastDone==='N/A'||!j.ld)return ['По моточасам','#F1F2F4','#44546F'];
  return ['В норме','#DCFFF1','#216E4E'];
}
var ST={'':'Все','alarm':'Просрочено','warn':'Скоро','q':'IN QUEUE','d30':'Сделано за 30 дн','d365':'Сделано за год','rh':'Моточасы'};
function stOk(j){
  if(!S.st)return true;
  if(S.st==='alarm')return j.status==='alarm'||j.rhStatus==='alarm';
  if(S.st==='warn')return j.status==='warn'||j.rhStatus==='warn';
  if(S.st==='q')return j.queue==='1';
  if(S.st==='rh')return !j.ld;
  var n=S.st==='d30'?30:365;return j.ld&&(T0-j.ld)/DAY<=n;
}

/* ---------- UI ---------- */
var R=document.createElement('div');R.id=ID;
var css='#ppf{position:fixed;inset:0;z-index:2147483646;background:#F4F6F8;color:#172B4D;font:14px/1.4 Arial,Helvetica,sans-serif;display:flex;flex-direction:column;text-align:left}'+
'#ppf *{box-sizing:border-box;font-family:inherit}'+
'#ppf .hd{display:flex;flex-wrap:wrap;gap:8px;align-items:center;padding:10px 14px;background:#0B1422;color:#fff}'+
'#ppf .hd b.t{font-size:18px;margin-right:4px}'+
'#ppf input.q{flex:1;min-width:260px;height:38px;border:0;border-radius:7px;padding:0 12px;font-size:16px;color:#172B4D}'+
'#ppf select{height:36px;border:0;border-radius:6px;padding:0 6px;font-size:14px;max-width:200px}'+
'#ppf button{cursor:pointer;font-size:14px;border-radius:6px}'+
'#ppf .bt{height:36px;padding:0 12px;border:0;background:#fff;color:#172B4D}'+
'#ppf .fl{display:flex;flex-wrap:wrap;gap:6px;align-items:center;padding:8px 14px;background:#E9EEF4;border-bottom:1px solid #DCE3EA;font-size:13px}'+
'#ppf .ch{border:1px solid #B7C2D0;background:#fff;color:#172B4D;border-radius:14px;padding:4px 10px;font-size:13px}'+
'#ppf .ch.on{background:#0C66E4;border-color:#0C66E4;color:#fff;font-weight:bold}'+
'#ppf .bd{flex:1;display:flex;gap:14px;padding:12px 14px;min-height:0}'+
'#ppf .ls{width:46%;max-width:640px;overflow-y:auto;display:flex;flex-direction:column;gap:6px;padding-right:4px}'+
'#ppf .it{background:#fff;border:1px solid #DCE3EA;border-radius:9px;padding:9px 12px;cursor:pointer}'+
'#ppf .it.on{border-color:#0C66E4;box-shadow:inset 0 0 0 2px #0C66E4}'+
'#ppf .it .n{font-weight:bold}'+
'#ppf .m{color:#44546F;font-size:12.5px}'+
'#ppf .lb{display:inline-block;border-radius:4px;padding:1px 7px;font-size:11px;font-weight:bold;margin-right:6px}'+
'#ppf .cd{flex:1;min-width:0;background:#fff;border:1px solid #DCE3EA;border-radius:9px;overflow-y:auto;padding:14px 16px}'+
'#ppf .cd h2{margin:0 0 6px;font-size:17px}'+
'#ppf .gr{display:grid;grid-template-columns:150px 1fr;gap:4px 12px;margin:10px 0;font-size:13.5px}'+
'#ppf .gr b{color:#44546F;font-weight:normal}'+
'#ppf .tx{white-space:pre-wrap;font-size:13.5px;background:#F7F8FA;border-radius:8px;padding:8px 10px;margin:4px 0 10px}'+
'#ppf .op{display:inline-block;background:#0C66E4;color:#fff;text-decoration:none;border-radius:6px;padding:8px 14px;font-weight:bold;margin:4px 0 10px}'+
'#ppf table{border-collapse:collapse;width:100%;font-size:13px}#ppf td{border-top:1px solid #EEF1F4;padding:5px 6px;vertical-align:top}'+
'#ppf mark{background:#FFE58F;color:inherit;border-radius:2px}'+
'#ppf .msg{padding:24px;color:#44546F;font-size:15px}';
R.innerHTML='<style>'+css+'</style><div class="hd"><b class="t">PMS поиск</b><input class="q" placeholder="Что ищем: brake holding test, windlass, 1861606… (опечатка не страшна)">'+
  '<select data-per aria-label="Периодичность"></select><button class="bt" data-a="reload" title="Прочитать PMS из VMA заново">↻ Из VMA</button><button class="bt" data-a="close">Закрыть ✕</button></div>'+
  '<div class="fl"></div><div class="bd"><div class="ls"></div><div class="cd"></div></div>';
document.body.appendChild(R);
var Q=R.querySelector('input.q'),FL=R.querySelector('.fl'),LS=R.querySelector('.ls'),CD=R.querySelector('.cd'),PER=R.querySelector('[data-per]');
Q.value=S.q||'';setTimeout(function(){Q.focus();Q.select();},50);
var MSG='',RES=[],W=[],RX=null,HIST={};
function ranks(){var c={};ROWS.forEach(function(j){j.ranksArr.forEach(function(r){c[r]=(c[r]||0)+1;});});return Object.keys(c).sort(function(a,b){return c[b]-c[a];});}
function filters(){
  var h='';
  Object.keys(ST).forEach(function(k){h+='<button class="ch'+(S.st===k?' on':'')+'" data-st="'+k+'">'+ST[k]+'</button>';});
  h+='<span class="m" style="margin:0 4px">Ранги:</span><button class="ch'+(!S.ranks.length?' on':'')+'" data-rank="">Все</button>';
  ranks().forEach(function(r){h+='<button class="ch'+(S.ranks.indexOf(r)>=0?' on':'')+'" data-rank="'+esc(r)+'">'+esc(r)+'</button>';});
  h+='<span class="m" style="margin-left:auto">'+(MSG?esc(MSG)+' · ':'')+(READ?'PMS прочитан '+fd(READ)+' '+('0'+READ.getHours()).slice(-2)+':'+('0'+READ.getMinutes()).slice(-2)+' · '+ROWS.length+' работ':'')+'</span>';
  FL.innerHTML=h;
  var ps={};ROWS.forEach(function(j){if(j.period)ps[j.period]=1;});
  PER.innerHTML='<option value="">Любая периодичность</option>'+Object.keys(ps).sort().map(function(p){return '<option'+(S.per===p?' selected':'')+'>'+esc(p)+'</option>';}).join('');
}
function search(){
  S.q=Q.value;save();W=words(Q.value);RX=rx(W);
  RES=ROWS.filter(function(j){
    if(S.ranks.length&&!j.ranksArr.some(function(r){return S.ranks.indexOf(r)>=0;}))return false;
    if(S.per&&j.period!==S.per)return false;if(!stOk(j))return false;
    return W.every(function(al){return has(j._h,al);});
  });
  /* the name first, then the soonest due */
  RES.forEach(function(j){j._s=W.length?W.filter(function(al){return has(j._t,al);}).length:0;});
  RES.sort(function(a,b){return b._s-a._s||(a.left==null?1e9:a.left)-(b.left==null?1e9:b.left);});
  var max=200,h='';
  if(!ROWS.length){LS.innerHTML='<div class="msg">'+(MSG||'Читаю PMS из VMA…')+'</div>';return;}
  if(!W.length&&!S.st&&!S.per&&!S.ranks.length){LS.innerHTML='<div class="msg">Напишите, что ищем. Ищу по всем '+ROWS.length+' работам PMS любого ранга и срока — и сделанным, и просроченным: название, механизм, что делать, район, последний отчёт, номер.</div>';CD.innerHTML='';return;}
  RES.slice(0,max).forEach(function(j){
    var s=stOf(j);
    h+='<div class="it'+(S.sel===j.id?' on':'')+'" data-id="'+esc(j.id)+'"><div><span class="lb" style="background:'+s[1]+';color:'+s[2]+'">'+s[0]+'</span><span class="m">'+esc(j.period)+' · '+esc(j.ranks)+'</span></div>'+
      '<div class="n">'+mk(j.title,RX)+'</div><div class="m">Сделано: <b>'+esc(j.lastDone||'—')+'</b>'+(j.due?' · срок '+fd(j.due)+(j.left<0?' ('+(-j.left)+' дн назад)':' (через '+j.left+' дн)'):'')+(j.location?' · '+mk(j.location,RX):'')+'</div></div>';
  });
  if(RES.length>max)h+='<div class="msg">Показаны '+max+' из '+RES.length+' — уточните поиск.</div>';
  LS.innerHTML=h||'<div class="msg">Ничего не нашлось. Проверьте фильтры сверху (ранги, «Сделано за…»).</div>';
  if(!RES.some(function(j){return j.id===S.sel;}))S.sel=RES.length?RES[0].id:'';
  card();
}
function card(){
  LS.querySelectorAll('.it').forEach(function(e){e.classList.toggle('on',e.dataset.id===S.sel);});
  var j=ROWS.find(function(x){return x.id===S.sel;});if(!j){CD.innerHTML='';return;}
  var s=stOf(j),u=location.origin+'/vma/ism/'+j.href,fl=[j.flags.indexOf('C')>=0?'Critical':'',j.flags.indexOf('N')>=0?'Navigational':'',j.flags.indexOf('K')>=0?'Class':''].filter(Boolean).join(', ');
  var h='<span class="lb" style="background:'+s[1]+';color:'+s[2]+'">'+s[0]+'</span><h2>'+mk(j.title,RX)+'</h2>'+
    '<a class="op" href="'+esc(u)+'" target="_blank" rel="noopener">Открыть в VMA ↗</a>'+
    '<div class="gr"><b>Механизм</b><span>'+mk(j.machine,RX)+'</span><b>Район</b><span>'+mk(j.location||'—',RX)+'</span><b>Периодичность</b><span>'+esc(j.period)+' ('+esc(j.periodicity)+' дн)</span>'+
    '<b>Последний раз</b><span>'+esc(j.lastDone||'—')+'</span><b>Следующий срок</b><span>'+(j.due?fd(j.due):'—')+'</span>'+
    (j.rh&&j.rh!=='N/A'?'<b>Моточасы</b><span>'+esc(j.rh)+' / '+esc(j.rhLimits)+'</span>':'')+
    '<b>Ранги</b><span>'+esc(j.ranks||'—')+'</span>'+(fl?'<b>Отметки</b><span>'+fl+'</span>':'')+'<b>Номер VMA</b><span>'+esc(j.id)+'</span></div>'+
    (j.job?'<b>Что делать</b><div class="tx">'+mk(j.job,RX)+'</div>':'')+(j.desc?'<div class="tx">'+mk(j.desc,RX)+'</div>':'')+
    (j.lastReport?'<b>Последний отчёт</b><div class="tx">'+mk(j.lastReport,RX)+'</div>':'')+
    '<b>История выполнения</b><div data-h>'+histHtml(j)+'</div>';
  CD.innerHTML=h;CD.scrollTop=0;
  if(HIST[j.id]===undefined)loadHist(j);
}
function histHtml(j){
  var H=HIST[j.id];
  if(H===undefined)return '<div class="m">читаю страницу работы в VMA…</div>';
  if(typeof H==='string')return '<div class="m">'+esc(H)+'</div>';
  if(!H.length)return '<div class="m">На странице работы VMA строк с датами не нашлось — откройте её кнопкой выше.</div>';
  return '<table>'+H.slice(0,60).map(function(r){return '<tr><td style="white-space:nowrap"><b>'+fd(r.d)+'</b></td><td>'+mk(r.cells.join(' · '),RX)+'</td></tr>';}).join('')+'</table>'+
    '<div class="m" style="margin-top:6px">Строки с датами со страницы работы VMA, новые сверху.</div>';
}
async function loadHist(j){
  try{var d=await getDoc(j.href);HIST[j.id]=history(d).map(function(r){return {d:r.d,cells:r.cells};});}
  catch(e){HIST[j.id]='Не удалось прочитать страницу работы: '+e.message;}
  if(S.sel===j.id){var el=CD.querySelector('[data-h]');if(el)el.innerHTML=histHtml(j);}
}
async function read(){
  MSG='читаю PMS из VMA… (≈4000 работ, до минуты)';filters();if(!ROWS.length)search();
  try{
    var res=await ppFetch(function(t){MSG=t;filters();},0);
    ROWS=res.rows;READ=new Date();prep();MSG='';
    await kPut('rows',{at:READ.getTime(),rows:res.rows});
  }catch(e){MSG='Не прочитал VMA: '+e.message+(ROWS.length?' — показываю сохранённое':'');}
  if(!document.getElementById(ID))return;
  filters();search();
}

/* ---------- events ---------- */
var tm;Q.addEventListener('input',function(){clearTimeout(tm);tm=setTimeout(search,200);});
PER.addEventListener('change',function(){S.per=PER.value;save();search();});
function onKey(e){if(!document.getElementById(ID)){document.removeEventListener('keydown',onKey,true);return;}if(R.contains(e.target))e.stopPropagation();if(e.key==='Escape'){e.preventDefault();if(Q.value){Q.value='';search();}else close();}}
document.addEventListener('keydown',onKey,true);
function close(){R.remove();document.removeEventListener('keydown',onKey,true);}
R.addEventListener('click',function(e){
  if(e.target.closest('a'))return;
  var t=e.target.closest('[data-a],[data-st],[data-rank],[data-id]');if(!t)return;var d=t.dataset;
  if(d.a==='close')return close();
  if(d.a==='reload'){read();return;}
  if(d.st!==undefined){S.st=d.st;save();filters();search();return;}
  if(d.rank!==undefined){if(!d.rank)S.ranks=[];else{var i=S.ranks.indexOf(d.rank);if(i<0)S.ranks.push(d.rank);else S.ranks.splice(i,1);}save();filters();search();return;}
  if(d.id){S.sel=d.id;save();card();}
});

/* saved copy first (instant), then a fresh read from VMA */
var C=await kGet('rows');
if(C&&C.rows&&C.rows.length){ROWS=C.rows;READ=new Date(C.at);prep();}
S.ranks=S.ranks.filter(function(r){return ranks().indexOf(r)>=0;});
filters();search();
if(!C||Date.now()-C.at>12*3600e3)read();
})();
