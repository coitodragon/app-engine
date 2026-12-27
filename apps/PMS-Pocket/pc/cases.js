/* Cases search over VMA: reads every Supply case (suppl/supcadmin) and Spare case (spcs/scadmin) with its items,
   keeps them in IndexedDB of the VMA site, and searches all of them at once. Read-only: only GET of list and details pages. */
(async function(){
var old=document.getElementById('csx');if(old){old.remove();return;}
var ROOT='/'+(location.pathname.split('/')[1]||'vma');
var VSL=(/[?&]vslid=(\d+)/.exec(location.search)||[])[1]||'622';
var KEY='csx1',S={q:'',src:{supply:true,spare:true},st:'all',lists:{}};
try{var sv=JSON.parse(localStorage.getItem(KEY)||'null');if(sv)for(var k in sv)S[k]=sv[k];}catch(e){}
function save(){try{localStorage.setItem(KEY,JSON.stringify(S));}catch(e){}}
var SRC={supply:{name:'Supply',path:'/suppl/supcadmin'},spare:{name:'Spare',path:'/spcs/scadmin'}};
function srcOf(path){for(var k in SRC)if(path.indexOf(SRC[k].path)>=0)return k;return null;}
/* the case list open right now is remembered as that source's list address */
var here=srcOf(location.pathname);
if(here&&/action=view/.test(location.search))S.lists[here]=location.pathname+location.search;
if(!here&&document.querySelectorAll('a[href*="action=dets"]').length>5){here='spare';S.lists.spare=location.pathname+location.search;SRC.spare.path=location.pathname;}
var ONLIST=document.querySelectorAll('a[href*="action=dets"]').length>0;
save();
function listUrl(k){return S.lists[k]||(ROOT+SRC[k].path+'?action=view&vslid='+VSL);}

/* ---------- IndexedDB ---------- */
var DB=await new Promise(function(ok){try{var r=indexedDB.open('csx',1);r.onupgradeneeded=function(){r.result.createObjectStore('c');};r.onsuccess=function(){ok(r.result);};r.onerror=function(){ok(null);};}catch(e){ok(null);}});
function dbGet(k){return new Promise(function(ok){if(!DB)return ok(null);var q=DB.transaction('c').objectStore('c').get(k);q.onsuccess=function(){ok(q.result||null);};q.onerror=function(){ok(null);};});}
function dbPut(k,v){return new Promise(function(ok){if(!DB)return ok();var t=DB.transaction('c','readwrite');t.objectStore('c').put(v,k);t.oncomplete=ok;t.onerror=ok;});}

/* ---------- reading VMA ---------- */
function decode(r,b){
  var head=new TextDecoder('iso-8859-1').decode(b.slice(0,4096));
  var cs=((r.headers.get('content-type')||'').match(/charset=["']?([\w-]+)/i)||head.match(/charset=["']?([\w-]+)/i)||[])[1]||'utf-8';
  try{return new TextDecoder(cs).decode(b);}catch(e){return new TextDecoder('utf-8').decode(b);}
}
function safe(u){
  if(u.origin!==location.origin)return false;
  if(!srcOf(u.pathname)&&u.pathname!==SRC.spare.path)return false;
  var a=(u.searchParams.get('action')||'').toLowerCase();
  if(/del|upd|save|add|edit|submit|approve|close/.test(a))return false;
  return true;
}
async function get(href){
  var u=new URL(href,location.href);
  if(!safe(u))throw new Error('unexpected request '+u.pathname);
  for(var at=1;at<=2;at++){
    var ac=new AbortController(),t=setTimeout(function(){ac.abort();},45000);
    try{
      var r=await fetch(u.href,{credentials:'same-origin',cache:'no-store',signal:ac.signal});
      if(!r.ok)throw new Error('VMA ответила HTTP '+r.status);
      var doc=new DOMParser().parseFromString(decode(r,await r.arrayBuffer()),'text/html');
      if(doc.querySelector('input[type="password"]'))throw new Error('VMA просит войти заново');
      return doc;
    }catch(e){if(at===2||/войти/.test(e.message))throw new Error(e.name==='AbortError'?'VMA не ответила за 45 с':e.message);}
    finally{clearTimeout(t);}
  }
}
function tx(el){return (el?el.textContent:'').replace(/\u00a0/g,' ').replace(/\s+/g,' ').trim();}
/* list page: one row per case, the case number is a link with action=dets */
function parseList(doc,base,src){
  var out=[],seen={};
  doc.querySelectorAll('a[href*="action=dets"]').forEach(function(a){
    var no=tx(a);if(!/\d+\s*\/\s*\d\d/.test(no))return;
    var h=new URL(a.getAttribute('href'),base);var key=src+':'+(h.searchParams.get('supcid')||h.searchParams.get('scid')||h.searchParams.get('spcid')||h.searchParams.get('id')||no);
    if(seen[key])return;seen[key]=1;
    var tr=a.closest('tr'),td=[].slice.call(tr?tr.querySelectorAll('td'):[]);
    var c=td.map(function(x){return tx(x);});
    /* status cell: Supply has title="Closed", Spare has onmouseover displayActiveLabel('foo','Closed') */
    function full(x){var t=x.getAttribute('title');if(t)return t;var m=/displayActiveLabel\([^,]*,\s*'([^']*)'/.exec(x.getAttribute('onmouseover')||'');return m?m[1]:'';}
    var si=td.findIndex(function(x,i){return i>1&&full(x);});
    var st=si>=0?c[si]:(c[2]||''),stFull=si>=0?full(td[si]):'';
    var rest=c.filter(function(x,i){return i>1&&i!==si;});
    var who='',port='';
    if(rest.length>=2){who=rest[0];port=rest[1];}else port=rest[0]||'';
    var extra=[h.searchParams.get('reason'),h.searchParams.get('descr')].filter(function(x){return x&&x!==st;}).join(' · ');
    var crit=tr&&tr.querySelector('img[title="Critical case"]');
    out.push({key:key,src:src,no:no,href:h.href,date:c[1]||'',st:st,stFull:stFull,
      who:who.replace(/^-\s*/,''),port:port+(extra?' · '+extra:'')+(crit?' · CRITICAL':''),comment:(h.searchParams.get('comment')||'').trim(),color:tr?(tr.getAttribute('bgcolor')||''):''});
  });
  return out;
}
var META=/^(items with parts|machinery type|or description|reason$|description$|plt\/drg|part no|filename|add new image|images for|category\b|no\b|item\b|reqsn no|priority|date\b|comment|system date|delivery|current status|supply cases of|spare cases of|vessel management|user:|expand all|items$|update |delete |continue with|qty\b)/i;
/* details page: every innermost table row = one line (items with qty, categories, attached info) */
function parseDets(doc){
  var lines=[],seen={};
  doc.querySelectorAll('tr').forEach(function(tr){
    if(tr.querySelector('tr'))return;
    var cells=[].map.call(tr.querySelectorAll('td,th'),function(x){return tx(x);}).filter(Boolean);
    var s=cells.join(' · ');
    if(!s||s.length<2||META.test(s)||seen[s]||/ · Del$/.test(s))return;
    seen[s]=1;lines.push(s);
  });
  var want=0;lines.forEach(function(l){var m=/\((\d+)\s*items?\)/i.exec(l);if(m)want+= +m[1];});
  return {lines:lines,want:want,got:lines.filter(function(l){return !/\(\d+\s*items?\)/i.test(l);}).length};
}
/* how to open all items of a case: decided on the first case that has hidden items */
var MODE=S.mode||'';
function variants(c,doc){
  var v=[];
  var ea=[].find.call(doc.querySelectorAll('a'),function(a){return /expand/i.test(tx(a)+' '+(a.querySelector('img')?a.querySelector('img').getAttribute('src'):''));});
  var eh=ea&&ea.getAttribute('href');
  if(eh&&!/^(#|javascript:)/i.test(eh))v.push(['link',new URL(eh,c.href).href]);
  v.push(['expandall',c.href+'&expandall=yes']);
  return v;
}
async function readCase(c){
  var url=c.href;
  if(MODE==='expandall')url+='&expandall=yes';
  var doc=await get(url),p=parseDets(doc);
  if(p.want>p.got&&MODE!=='none'){
    var vs=variants(c,doc);
    for(var i=0;i<vs.length;i++){
      if(MODE&&MODE!==vs[i][0])continue;
      try{var d2=await get(vs[i][1]),p2=parseDets(d2);if(p2.got>p.got){p=p2;if(!MODE){MODE=S.mode=vs[i][0];save();}break;}}catch(e){}
    }
    if(!MODE&&p.want>p.got){MODE=S.mode='none';save();}
  }
  return {lines:p.lines,want:p.want,got:p.got,at:Date.now(),st:c.st};
}

/* ---------- UI ---------- */
var R=document.createElement('div');R.id='csx';
var css='#csx{position:fixed;inset:0;z-index:2147483646;background:#F4F6F9;color:#172B4D;font:14px/1.4 Arial,Helvetica,sans-serif;display:flex;flex-direction:column;text-align:left}'+
'#csx *{box-sizing:border-box;font-family:inherit}'+
'#csx .hd{display:flex;flex-wrap:wrap;gap:8px;align-items:center;padding:10px 14px;background:#0B1422;color:#fff}'+
'#csx .hd b.t{font-size:18px;margin-right:6px}'+
'#csx input.q{padding:8px 12px;border-radius:6px;border:0;width:360px;font-size:16px}'+
'#csx .ch{border:1px solid #5B6B80;background:transparent;color:#DDE6F0;border-radius:14px;padding:4px 10px;cursor:pointer;font-size:13px}'+
'#csx .ch.on{background:#579DFF;border-color:#579DFF;color:#0B1422;font-weight:bold}'+
'#csx .bt{background:#22324A;color:#fff;border:0;border-radius:6px;padding:6px 10px;cursor:pointer;font-size:13px}'+
'#csx .x{margin-left:auto;background:#fff;color:#0B1422;border:0;border-radius:6px;padding:6px 12px;font-weight:bold;cursor:pointer}'+
'#csx .st{padding:6px 14px;background:#DFE5EC;font-size:13px;color:#44546F}'+
'#csx .st .bar{display:inline-block;width:160px;height:8px;background:#fff;border-radius:4px;vertical-align:middle;margin:0 8px;overflow:hidden}'+
'#csx .st .bar i{display:block;height:100%;background:#0C66E4}'+
'#csx .bd{flex:1;overflow-y:auto;padding:12px 14px}'+
'#csx .cd{background:#fff;border-radius:8px;box-shadow:0 1px 2px rgba(9,30,66,.2);padding:9px 12px;margin:0 0 8px;max-width:1100px}'+
'#csx .cd .h{display:flex;flex-wrap:wrap;gap:6px 12px;align-items:baseline;cursor:pointer}'+
'#csx .cd a.no{font-weight:bold;font-size:15px;color:#0C66E4;text-decoration:none}'+
'#csx .cd a.no:hover{text-decoration:underline}'+
'#csx .lb{display:inline-block;border-radius:4px;padding:1px 6px;font-size:12px;font-weight:bold}'+
'#csx .m{color:#626F86;font-size:13px}'+
'#csx .ln{font-size:13px;padding:2px 0 2px 10px;border-left:3px solid #DCDFE4;margin:3px 0 0}'+
'#csx .ln.hit{border-left-color:#E2B203}'+
'#csx mark{background:#F8E6A0;color:inherit;padding:0 1px}'+
'#csx .more{color:#0C66E4;cursor:pointer;font-size:13px;margin-top:3px;display:inline-block}'+
'#csx .msg{padding:30px;font-size:15px;color:#44546F}';
R.innerHTML='<style>'+css+'</style><div class="hd"><b class="t">Cases</b><input class="q" placeholder="Что ищем: filter, gasket, V-81, Bilbao… (несколько слов = все сразу)"><span class="chips"></span>'+
'<button class="bt" data-a="upd" title="Перечитать открытые кейсы и новые">↻ Обновить</button><button class="bt" data-a="all" title="Перечитать все кейсы заново">↻ Всё заново</button><button class="x" data-a="close">Закрыть ✕</button></div>'+
'<div class="st"></div><div class="bd"><div class="msg">Читаю списки кейсов из VMA…</div></div>';
document.body.appendChild(R);
var Q=R.querySelector('input.q'),CH=R.querySelector('.chips'),ST=R.querySelector('.st'),BD=R.querySelector('.bd');
Q.value=S.q||'';setTimeout(function(){Q.focus();Q.select();},50);
function esc(s){return String(s==null?'':s).replace(/[&<>"]/g,function(c){return {'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;'}[c];});}
var CASES=[],ITEMS={},ERR={},OPEN={},busy=false,stop=false,done=0,todo=0,LAST=0;
function isClosed(c){return /^CLO|^CAN|clos|cancel/i.test(c.st+' '+c.stFull);}
function chips(){
  var h='';
  ['supply','spare'].forEach(function(k){var n=CASES.filter(function(c){return c.src===k;}).length;h+='<button class="ch'+(S.src[k]?' on':'')+'" data-src="'+k+'">'+SRC[k].name+' '+n+(ERR[k]?' ⚠':'')+'</button> ';});
  [['all','Все'],['open','Открытые'],['closed','Закрытые']].forEach(function(o){h+='<button class="ch'+(S.st===o[0]?' on':'')+'" data-st="'+o[0]+'">'+o[1]+'</button> ';});
  CH.innerHTML=h;
}
function status(){
  var h='';
  if(busy)h+='Читаю позиции кейсов <span class="bar"><i style="width:'+(todo?Math.round(done*100/todo):0)+'%"></i></span>'+done+' из '+todo+' · поиск уже работает по прочитанным · <a href="#" data-a="stop">стоп</a>';
  else if(!CASES.length)h+='Копии кейсов на этом ПК нет — нажмите <b>↻ Обновить</b>: закладка прочитает их из VMA по одному (первый раз — несколько минут).';
  else{var n=CASES.filter(function(c){return ITEMS[c.key];}).length,od=LAST&&Date.now()-LAST>864e5,dt=LAST?new Date(LAST):null;
    h+='Кейсов: '+CASES.length+', с позициями: '+n+'.'+(dt?' <span style="'+(od?'background:#FFE2BD;color:#7F3D00;padding:1px 6px;border-radius:4px':'color:#626F86')+'">копия от '+('0'+dt.getDate()).slice(-2)+'.'+('0'+(dt.getMonth()+1)).slice(-2)+' '+('0'+dt.getHours()).slice(-2)+':'+('0'+dt.getMinutes()).slice(-2)+(od?' — старше суток, нажмите ↻ Обновить':'')+'</span>':'');}
  for(var k in ERR)if(k.indexOf(':')<0)h+=' <b style="color:#AE2E24">'+SRC[k].name+': '+esc(ERR[k])+'</b>';
  if(S.mode==='none')h+=' <b style="color:#A54800">Позиции внутри категорий VMA не раскрыла — ищу по названиям категорий, комментариям и шапке.</b>';
  ST.innerHTML=h;
}
function words(q){return q.toLowerCase().split(/\s+/).filter(Boolean);}
function mark(s,ws){
  var t=esc(s);if(!ws.length)return t;
  var re=new RegExp('('+ws.map(function(w){return esc(w).replace(/[.*+?^${}()|[\]\\]/g,'\\$&');}).join('|')+')','gi');
  return t.replace(re,'<mark>$1</mark>');
}
function stColor(c){if(isClosed(c))return ['#DCDFE4','#44546F'];if(/^WFD|^WFI|deliver/i.test(c.st))return ['#BAF3DB','#164B35'];return ['#FFE2BD','#7F3D00'];}
function render(){
  chips();status();S.q=Q.value;save();
  var ws=words(Q.value),list=[];
  CASES.forEach(function(c){
    if(!S.src[c.src])return;
    if(S.st==='open'&&isClosed(c))return;if(S.st==='closed'&&!isClosed(c))return;
    var it=ITEMS[c.key],lines=it?it.lines:[];
    var head=(c.no+' '+c.date+' '+c.st+' '+c.stFull+' '+c.who+' '+c.port+' '+c.comment).toLowerCase();
    var all=head+' '+lines.join(' ').toLowerCase();
    if(ws.some(function(w){return all.indexOf(w)<0;}))return;
    var hits=ws.length?lines.filter(function(l){var x=l.toLowerCase();return ws.some(function(w){return x.indexOf(w)>=0;});}):[];
    list.push({c:c,lines:lines,hits:hits});
  });
  if(!CASES.length){return;}
  if(!list.length){BD.innerHTML='<div class="msg">Ничего не нашлось'+(busy?' (ещё читаю кейсы — подождите)':'')+'.</div>';return;}
  var h='',max=300;
  list.slice(0,max).forEach(function(r){
    var c=r.c,col=stColor(c),op=OPEN[c.key],it=ITEMS[c.key];
    h+='<div class="cd"><div class="h" data-k="'+esc(c.key)+'"><a class="no" href="'+esc(c.href)+'" target="_blank" rel="noopener">'+mark(c.no,ws)+'</a>'+
      '<span class="lb" style="background:'+col[0]+';color:'+col[1]+'" title="'+esc(c.stFull)+'">'+esc(c.st)+(c.stFull?' · '+esc(c.stFull):'')+'</span>'+
      '<span class="m">'+SRC[c.src].name+' · '+esc(c.date)+'</span><span>'+mark(c.port,ws)+'</span>'+(c.who?'<span class="m">'+mark(c.who,ws)+'</span>':'')+
      '<span class="m">'+(it?r.lines.length+' строк':(ERR[c.key]?'⚠ не прочитан':'…'))+'</span></div>';
    if(c.comment&&(op||ws.some(function(w){return c.comment.toLowerCase().indexOf(w)>=0;})))h+='<div class="ln'+(ws.length?' hit':'')+'"><i>'+mark(c.comment,ws)+'</i></div>';
    var show=op?r.lines:r.hits.slice(0,6);
    show.forEach(function(l){h+='<div class="ln'+(r.hits.indexOf(l)>=0?' hit':'')+'">'+mark(l,ws)+'</div>';});
    if(!op&&r.lines.length>show.length)h+='<span class="more" data-k="'+esc(c.key)+'">показать все строки ('+r.lines.length+')</span>';
    if(op)h+='<span class="more" data-k="'+esc(c.key)+'">свернуть</span>';
    h+='</div>';
  });
  if(list.length>max)h+='<div class="msg">Показаны первые '+max+' из '+list.length+'. Уточните поиск.</div>';
  BD.innerHTML=h;
}
var tmr;Q.addEventListener('input',function(){clearTimeout(tmr);tmr=setTimeout(render,150);});
function onKey(e){
  if(!document.getElementById('csx')){document.removeEventListener('keydown',onKey,true);return;}
  if(R.contains(e.target))e.stopPropagation();
  if(e.key==='Escape'){e.preventDefault();if(Q.value){Q.value='';render();}else{stop=true;R.remove();document.removeEventListener('keydown',onKey,true);}}
}
document.addEventListener('keydown',onKey,true);
R.addEventListener('click',function(e){
  var t=e.target.closest('[data-a],[data-src],[data-st],.more,.h');if(!t)return;
  if(e.target.closest('a.no'))return;
  if(t.dataset.a==='close'){stop=true;R.remove();return;}
  if(t.dataset.a==='stop'){e.preventDefault();stop=true;return;}
  if(t.dataset.a==='upd'){if(!busy)load(false);return;}
  if(t.dataset.a==='all'){if(!busy&&confirm('Перечитать все кейсы заново? Это займёт несколько минут.'))load(true);return;}
  if(t.dataset.src){S.src[t.dataset.src]=!S.src[t.dataset.src];render();return;}
  if(t.dataset.st){S.st=t.dataset.st;render();return;}
  var k=t.dataset.k;if(k){OPEN[k]=!OPEN[k];render();}
});

async function load(full){
  if(full){MODE='';S.mode='';save();}
  busy=true;stop=false;ERR={};
  var cases=[];
  for(var k in SRC){
    try{
      var doc=(k===here&&ONLIST&&!full&&!CASES.length)?document:await get(listUrl(k));
      var got=parseList(doc,doc===document?location.href:new URL(listUrl(k),location.href).href,k);
      if(!got.length)ERR[k]='список пуст — откройте '+SRC[k].name+' Cases в VMA и нажмите закладку там';
      cases=cases.concat(got);
    }catch(e){ERR[k]=k==='spare'&&!S.lists.spare?'не нашёл список — откройте Spare Cases в VMA и нажмите закладку там':e.message;}
  }
  CASES=cases;LAST=Date.now();await dbPut('_list',{at:LAST,cases:CASES});
  for(var i=0;i<CASES.length;i++){var v=await dbGet(CASES[i].key);if(v)ITEMS[CASES[i].key]=v;}
  render();
  /* what to read: never read, status changed, or still open and read more than 12 h ago (closed cases do not change) */
  var need=CASES.filter(function(c){var v=ITEMS[c.key];return full||!v||v.st!==c.st||(!isClosed(c)&&Date.now()-v.at>12*3600e3);});
  /* open cases first, then newest (list order) */
  need=need.filter(function(c){return !isClosed(c);}).concat(need.filter(isClosed));
  todo=need.length;done=0;status();
  var idx=0,last=0;
  async function worker(){
    while(idx<need.length&&!stop&&document.getElementById('csx')){
      var c=need[idx++];
      try{var v=await readCase(c);ITEMS[c.key]=v;delete ERR[c.key];await dbPut(c.key,v);}catch(e){ERR[c.key]=e.message;if(/войти/.test(e.message)){stop=true;ERR.supply=e.message;}}
      done++;if(Date.now()-last>700){last=Date.now();render();}
    }
  }
  /* first case alone, so the way to open items is decided once */
  if(need.length&&!MODE){await (async function(){var c=need[idx++];try{var v=await readCase(c);ITEMS[c.key]=v;await dbPut(c.key,v);}catch(e){ERR[c.key]=e.message;}done++;})();}
  await Promise.all([worker(),worker(),worker(),worker()]);
  busy=false;
  Object.keys(ERR).forEach(function(k){if(k.indexOf(':')>0)delete ERR[k];});
  render();
}
/* opening reads nothing from VMA: the saved copy (list + items) is shown; VMA is read only by ↻ Обновить / ↻ Всё */
async function openCopy(){
  var L=await dbGet('_list');
  if(L&&L.cases&&L.cases.length){CASES=L.cases;LAST=L.at||0;for(var i=0;i<CASES.length;i++){var v=await dbGet(CASES[i].key);if(v)ITEMS[CASES[i].key]=v;}}
  render();
}
openCopy();
})();
