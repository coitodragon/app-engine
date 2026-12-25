/* Order supplies with Claude (25.12.2026).
   1) Reads every Supply case of the vessel (list + each case, GET) into IndexedDB 'wor' and gives a compact base to paste into Claude.
   2) Takes Claude's answer (block "ЗАКАЗ v1"), finds each item in the VMA catalog (GET supplies/ajax-list-items.jsp),
      checks what the open case already has, and on the user's button adds the lines to the case open in this tab
      (POST supplies/inqadditem.jsp — the same call as VMA's own "Add" button). Nothing else is ever written:
      no Send, no case header, no change or removal of existing lines. */
(async function(){
var ID='wor',old=document.getElementById(ID);if(old){old.remove();return;}
var ROOT='/'+(location.pathname.split('/')[1]||'vma'),O=location.origin;
function esc(s){return String(s==null?'':s).replace(/[&<>"']/g,function(c){return {'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c];});}
function clean(s){return String(s||'').replace(/\u00a0/g,' ').replace(/\s+/g,' ').trim();}
function pad(n){return (n<10?'0':'')+n;}
function lsGet(k){try{return JSON.parse(localStorage.getItem(k)||'null');}catch(e){return null;}}
function lsSet(k,v){try{localStorage.setItem(k,JSON.stringify(v));}catch(e){}}
var S=lsGet('wor1')||{cats:[],years:2,paste:''};
function save(){lsSet('wor1',S);}

/* ---------- VMA access: allow-listed ---------- */
function decode(r,b){
  var head=new TextDecoder('iso-8859-1').decode(b.slice(0,4096));
  var cs=((r.headers.get('content-type')||'').match(/charset=["']?([\w-]+)/i)||head.match(/charset=["']?([\w-]+)/i)||[])[1]||'iso-8859-1';
  try{return new TextDecoder(cs).decode(b);}catch(e){return new TextDecoder('iso-8859-1').decode(b);}
}
function okGet(u){
  if(u.origin!==O)return false;var a=u.searchParams.get('action')||'',p=u.pathname;
  if(p===ROOT+'/suppl/supcadmin')return a==='view'||a==='dets';
  if(p===ROOT+'/supplies/ajax-list-items.jsp')return u.searchParams.get('getItems')==='1';
  if(p===ROOT+'/supplies/inqgetNewNoForCat.jsp')return true;
  return false;
}
async function req(url,body){
  var u=new URL(url,location.href);
  if(body){
    var keys=Object.keys(body).sort().join(',');
    if(u.origin!==O||u.pathname!==ROOT+'/supplies/inqadditem.jsp'||keys!=='catid,comment,itemid,no,qty_obd,qty_req,rndval,supcid,xid'||!T||String(body.supcid)!==T.supcid||String(body.xid)!==T.xid)throw new Error('unexpected write');
  }else if(!okGet(u))throw new Error('unexpected request');
  var ac=new AbortController(),t=setTimeout(function(){ac.abort();},45000);
  try{
    var r=await fetch(u.href,body?{method:'POST',credentials:'same-origin',cache:'no-store',signal:ac.signal,headers:{'Content-Type':'application/x-www-form-urlencoded'},
      body:Object.keys(body).map(function(k){return encodeURIComponent(k)+'='+encodeURIComponent(body[k]);}).join('&')}:{credentials:'same-origin',cache:'no-store',signal:ac.signal});
    if(!r.ok)throw new Error('VMA ответила HTTP '+r.status);
    var txt=decode(r,await r.arrayBuffer());
    if(/<input[^>]+type=["']?password/i.test(txt))throw new Error('VMA просит войти заново');
    return txt;
  }catch(e){throw new Error(e.name==='AbortError'?'VMA не ответила за 45 с':e.message);}finally{clearTimeout(t);}
}
function html(t){return new DOMParser().parseFromString(t,'text/html');}

/* ---------- parsing supply cases ---------- */
/* "150602, 15 - Cloth & Linen Products/BATH TOWEL COTTON 700 X 1300MM, SHT" -> code, group, name, unit */
function parseItem(s){
  s=clean(s);var m=/^([^,\/]*),\s*([^\/]*)\/(.*)$/.exec(s),code='',group='',rest=s;
  if(m){code=m[1].trim();group=m[2].trim();rest=m[3].trim();}
  var u=/^(.*),\s*([A-Za-z][A-Za-z\/'.]{0,5})$/.exec(rest);
  return {code:code,group:group,name:u?u[1].trim():rest,unit:u?u[2]:''};
}
function norm(s){return String(s||'').toUpperCase().replace(/[^A-Z0-9]+/g,' ').trim();}
function keyOf(it){return norm(it.name)+'|'+norm(it.unit);}
function num(s){var v=parseFloat(String(s||'').replace(',','.'));return isNaN(v)?null:v;}
/* item rows of a case page (view or update): tbody id="TB<catid>", header "<b>Category</b> (N items)" */
function parseLines(doc){
  var out=[];
  doc.querySelectorAll('tbody[id^="TB"]').forEach(function(tb){
    var catid=tb.id.slice(2);if(!/^\d+$/.test(catid))return;
    var hb=tb.previousElementSibling&&tb.previousElementSibling.querySelector('b'),cat=hb?clean(hb.textContent):'';
    if(cat)CATN[catid]=CATN[catid]||cat;
    [].forEach.call(tb.children,function(tr){
      var td=[].filter.call(tr.children,function(e){return e.tagName==='TD';});if(td.length<5)return;
      var c=td[2].cloneNode(true),com='';
      c.querySelectorAll('i').forEach(function(i){var t=clean(i.textContent);if(/^comment:/i.test(t))com=t.replace(/^comment:\s*/i,'');i.remove();});
      c.querySelectorAll('div').forEach(function(d){d.remove();});
      var it=parseItem(c.textContent);if(!it.name)return;
      it.catid=catid;it.no=clean(td[1].textContent);it.comment=com;
      it.obd=num(td[3].textContent);it.req=num(td[4].textContent);it.sanc=td[5]&&/\d/.test(td[5].textContent)?num(td[5].textContent):null;
      out.push(it);
    });
  });
  return out;
}
function parseCaseList(doc,base){
  var out=[],seen={};
  doc.querySelectorAll('a[href*="action=dets"]').forEach(function(a){
    var no=clean(a.textContent);if(!/\d+\s*\/\s*\d\d/.test(no))return;
    var h=new URL(a.getAttribute('href'),base),id=h.searchParams.get('supcid');if(!id||seen[id])return;seen[id]=1;
    var tr=a.closest('tr'),cells=[].map.call(tr?tr.querySelectorAll('td'):[],function(x){return clean(x.textContent);});
    var d=(cells.join(' ').match(/(\d{4})-(\d{2})-(\d{2})/)||cells.join(' ').match(/(\d{2})[.\/-](\d{2})[.\/-](\d{4})/));
    var date=d?(d[1].length===4?d[1]+d[2]+d[3]:d[3]+d[2]+d[1]):'';
    var stc=tr&&[].find.call(tr.querySelectorAll('td'),function(x,i){return i>1&&x.getAttribute('title');});
    out.push({id:id,no:no,href:h.href,date:date,st:stc?stc.getAttribute('title'):(cells[2]||'')});
  });
  return out;
}
function caseDate(doc){var m=clean(doc.body?doc.body.textContent:'').match(/Date\s+(\d{4})-(\d{2})-(\d{2})/);return m?m[1]+m[2]+m[3]:'';}

/* ---------- cache ---------- */
var DB=await new Promise(function(ok){try{var r=indexedDB.open('wor',1);r.onupgradeneeded=function(){r.result.createObjectStore('c');};r.onsuccess=function(){ok(r.result);};r.onerror=function(){ok(null);};}catch(e){ok(null);}});
function dbAll(){return new Promise(function(ok){if(!DB)return ok({});var o={},q=DB.transaction('c').objectStore('c').openCursor();q.onsuccess=function(){var c=q.result;if(c){o[c.key]=c.value;c.continue();}else ok(o);};q.onerror=function(){ok(o);};});}
function dbPut(k,v){return new Promise(function(ok){if(!DB)return ok();var t=DB.transaction('c','readwrite');t.objectStore('c').put(v,k);t.oncomplete=ok;t.onerror=ok;});}
var CATN={},CASES=await dbAll(),LIST=(CASES._list&&CASES._list.v)||[];delete CASES._list;
if(CASES._cat){CATN=CASES._cat;delete CASES._cat;}
document.querySelectorAll('select#item_catid option').forEach(function(o){CATN[o.value]=clean(o.textContent);});

/* ---------- the case open in this tab (new case after "insert", or IN QUEUE case → Update) ---------- */
var T=null;
(function(){
  var js=[].map.call(document.scripts,function(s){return s.textContent;}).join('\n');
  if(!/inqadditem\.jsp/.test(js)||!document.getElementById('itemform'))return;
  var a=/ajax_form\.setVar\(\s*"supcid"\s*,\s*(-?\d+)\s*\)/.exec(js),x=/ajax_form\.setVar\(\s*"xid"\s*,\s*(\d+)\s*\)/.exec(js);if(!a||!x)return;
  var rn=document.querySelector('input[name="reqsnno"]'),tx=clean(document.body.textContent),m=/Supply Case\s+(\S+)\s+inserted/i.exec(tx);
  T={supcid:a[1],xid:x[1],no:(rn&&rn.value)||(m&&m[1])||'кейс в этой вкладке',inq:/IN QUEUE/i.test(tx)};
})();
function targetLines(){return T?parseLines(document):[];}

/* ---------- reading the base ---------- */
var RUN=false,MSG='',ERR='';
function vsl(){var i=document.querySelector('input[name="vslid"]');return (i&&i.value)||new URL(location.href).searchParams.get('vslid')||lsGet('wmr1vsl')||'622';}
async function readBase(all){
  if(RUN)return;RUN=true;ERR='';draw();
  try{
    var lu=((lsGet('csx1')||{}).lists||{}).supply||ROOT+'/suppl/supcadmin?action=view&vslid='+vsl();
    MSG='читаю список supply cases…';draw();
    LIST=parseCaseList(html(await req(lu)),new URL(lu,location.href).href);
    if(!LIST.length)throw new Error('В списке Supply Cases нет кейсов — откройте список Supply Cases в VMA и нажмите закладку ещё раз');
    await dbPut('_list',{v:LIST});
    var cut=yearsCut(),todo=LIST.filter(function(c){var have=CASES[c.id];if(all||!have)return true;if(have.st!==c.st)return true;return !/clos/i.test(c.st)&&Date.now()-have.at>864e5;})
      .filter(function(c){return !c.date||c.date>=cut;}).sort(function(a,b){return b.date.localeCompare(a.date);});
    var done=0,next=0;
    async function w(){while(next<todo.length&&document.getElementById(ID)){var c=todo[next++];
      try{var d=html(await req(c.href));CASES[c.id]={no:c.no,st:c.st,date:c.date||caseDate(d),lines:parseLines(d),at:Date.now()};await dbPut(c.id,CASES[c.id]);}
      catch(e){if(/войти/.test(e.message))throw e;}
      done++;MSG='читаю кейсы: '+done+' из '+todo.length;draw();}}
    await Promise.all([w(),w(),w()]);
    await dbPut('_cat',CATN);MSG='';
  }catch(e){ERR=e.message;MSG='';}
  RUN=false;draw();
}
function yearsCut(){var d=new Date();return String((d.getFullYear()-(+S.years||2))*10000+(d.getMonth()+1)*100+d.getDate());}

/* ---------- the base for Claude ---------- */
function agg(){
  var cut=yearsCut(),I={};
  for(var id in CASES){var c=CASES[id];if(!c||!c.lines||(c.date&&c.date<cut))continue;
    c.lines.forEach(function(l){var k=keyOf(l),a=I[k];
      if(!a)a=I[k]={name:l.name,unit:l.unit,code:l.code,catid:l.catid,orders:0,req:0,sanc:0,sancN:0,last:'',obd:null,zero:0,open:[]};
      if(isOpen(c))a.open.push({no:c.no,st:c.st,q:l.sanc!=null&&l.sanc>0?l.sanc:(l.req||0)});
      a.orders++;a.req+=l.req||0;if(l.sanc!=null){a.sanc+=l.sanc;a.sancN++;if(l.sanc===0&&l.req>0)a.zero++;}
      if(c.date>=a.last){a.last=c.date;a.obd=l.obd;a.catid=l.catid;}});}
  return I;
}
/* a case not closed yet: the items are still coming (Waiting for Delivery, Pending…) */
/* «Waiting for Invoice» = delivered, the office waits for the bill; only these statuses mean the items are still coming */
function isOpen(c){var st=c.st||'';if(/invoice|clos|cancel|reject|receiv|delivered|complete/i.test(st))return false;return /waiting for delivery|pending|not processed|process|quot|order|approv|sent|new/i.test(st);}
function catsAvail(I){var n={};for(var k in I){n[I[k].catid]=(n[I[k].catid]||0)+1;}return n;}
function mmyy(d){return d?d.slice(4,6)+'.'+d.slice(0,4):'?';}
function baseText(){
  var I=agg(),cs=S.cats.length?S.cats:Object.keys(catsAvail(I)),n=0,lines=[];
  var dates=Object.keys(CASES).map(function(k){return CASES[k].date;}).filter(Boolean).sort();
  lines.push('БАЗА v1 · supply cases судна за '+S.years+' г. ('+Object.keys(CASES).length+' кейсов, '+mmyy(dates[0])+'–'+mmyy(dates[dates.length-1])+')');
  lines.push('Строка: НАЗВАНИЕ, ЕД | код каталога | сколько раз заказывали | запрошено всего → одобрено офисом всего | последний заказ | на борту при последнем заказе');
  cs.forEach(function(cid){
    var its=Object.keys(I).map(function(k){return I[k];}).filter(function(a){return a.catid===cid;}).sort(function(a,b){return b.orders-a.orders||b.last.localeCompare(a.last);});
    if(!its.length)return;
    lines.push('');lines.push('## '+(CATN[cid]||'Категория')+' (catid '+cid+') · '+its.length+' позиций');
    its.forEach(function(a){n++;lines.push(a.name+(a.unit?', '+a.unit:'')+' | '+(a.code||'-')+' | '+a.orders+' | '+fmt(a.req)+' → '+(a.sancN?fmt(a.sanc):'?')+(a.zero?' (офис давал 0: '+a.zero+' раз)':'')+' | '+mmyy(a.last)+' | '+(a.obd==null?'-':fmt(a.obd))+(a.open.length?' | УЖЕ ЗАКАЗАНО, ЕЩЁ НЕ ПРИШЛО: '+a.open.map(function(o){return fmt(o.q)+' в '+o.no;}).join(', '):''));});
  });
  lines.push('');
  lines.push('ОТВЕТЬ, ПОЖАЛУЙСТА, БЛОКОМ (каждая строка — одна позиция, комментарий по-английски или пусто):');
  lines.push('ЗАКАЗ v1');
  lines.push('<catid> | <НАЗВАНИЕ, ЕД точно как в базе> | <количество> | <comment для VMA или пусто>');
  lines.push('Позицию не из базы начинай со слова НОВОЕ: — её подберут в каталоге VMA вручную.');
  lines.push('То, что «УЖЕ ЗАКАЗАНО, ЕЩЁ НЕ ПРИШЛО», вычти из заказа.');
  return {text:lines.join('\n'),n:n};
}
function fmt(v){return Math.round(v*10)/10;}

/* ---------- Claude's answer ---------- */
function parseOrder(t){
  var L=String(t||'').split(/\r?\n/),out=[];
  /* the header line is optional: without «ЗАКАЗ v1» every line «категория | позиция | кол-во | …» counts */
  var on=!L.some(function(l){return /^\W*ЗАКАЗ\s*v1/i.test(l);});
  L.forEach(function(l){
    l=l.replace(/^\s*[-*•]\s*/,'').replace(/`/g,'').trim();
    if(/^\W*ЗАКАЗ\s*v1/i.test(l)){on=true;return;}
    if(!on||!l||/^</.test(l))return;
    var p=l.split('|').map(function(x){return x.trim();});if(p.length<3)return;
    var q=num(p[2]);if(q==null||q<=0)return;
    var cat=p[0],catid=/^\d+$/.test(cat)?cat:(Object.keys(CATN).find(function(k){return norm(CATN[k])===norm(cat);})||'');
    /* the name is copied from the base (already without code and group), so only the unit is split off: names may hold "/" and "," */
    var nw=/^НОВОЕ:?/i.test(p[1]),raw=p[1].replace(/^НОВОЕ:?\s*/i,'').trim(),cm=/^(\d{6})\s+(.+)$/.exec(raw),code='';
    if(cm){code=cm[1];raw=cm[2];}   /* "510166 BRUSH RADIATOR ANGLE 40MM, PCS": catalog code first (from a delivery note) */
    var u=/^(.*),\s*([A-Za-z][A-Za-z\/'.]{0,5})$/.exec(raw),it={name:u?u[1].trim():raw,unit:u?u[2]:'',code:code};
    out.push({catid:catid,code:it.code,name:it.name,unit:it.unit,qty:q,comment:(p[3]||'').replace(/[^\x20-\x7E]/g,'').slice(0,200),isNew:nw});
  });
  return out;
}
var CAT={};
async function catalog(letters){
  letters=clean(letters).slice(0,40);if(letters.length<3)return [];
  if(CAT[letters])return CAT[letters];
  var t=await req(ROOT+'/supplies/ajax-list-items.jsp?getItems=1&letters='+encodeURIComponent(letters));
  var r=t.split('||||').map(function(e){var f=e.replace(/\n/g,'').split('####');return f.length>=4&&/^\d+$/.test(f[0].trim())?{id:f[0].trim(),item:clean(f[2]),unit:clean(f[3])}:null;}).filter(Boolean);
  CAT[letters]=r;return r;
}
/* catalog match: exact name = 1; otherwise word overlap, and sizes/numbers (A4, 18MM, 500) must all be the same */
/* catalog text is "<code>, <group>/<name>" (code may be empty); the unit comes separately */
function nameOf(c){return norm(String(c.item).replace(/^\s*\d*\s*,[^\/]*\//,''));}
function score(row,c){
  if(row.code&&new RegExp('^\\s*'+row.code+'\\b').test(c.item))return 1.5;   /* same catalog code */
  var a=norm(row.name),b=nameOf(c),bu=norm(c.unit)===norm(row.unit);
  var au=norm(row.name+' '+row.unit),bu2=norm(b+' '+c.unit);
  if(a===b||a===norm(c.item)||au===bu2||au===b)return bu||au===bu2||au===b?1.5:1.2;
  var A=a.split(' '),B=b.split(' '),inter=0;A.forEach(function(w){if(B.indexOf(w)>=0)inter++;});
  var uni=A.length+B.length-inter,sc=inter/uni+(bu?0.05:0);
  var na=A.filter(function(w){return /\d/.test(w);}),nb=B.filter(function(w){return /\d/.test(w);});
  if(na.some(function(w){return nb.indexOf(w)<0;})||nb.some(function(w){return na.indexOf(w)<0;}))sc=Math.min(sc,0.4);
  return sc;
}
async function findItem(row){
  var words=norm(row.name).split(' ').filter(function(w){return w.length>=2;}),all=[],seen={};
  var tries=[row.code&&/^\d{6}$/.test(row.code)?row.code:'',row.name,words.slice(0,4).join(' '),words.slice(0,3).join(' ')];
  for(var i=0;i<tries.length;i++){
    if(!tries[i]||tries[i].length<3)continue;
    (await catalog(tries[i])).forEach(function(c){if(!seen[c.id]){seen[c.id]=1;all.push(c);}});
    if(all.some(function(c){return score(row,c)>=1;}))break;
  }
  /* nothing at all: shorter searches, only to offer a choice (never picked by itself) */
  var more=[words.slice(0,2).join(' '),words[0]&&words[0].length>=4?words[0]:''];
  for(var k=0;k<more.length&&!all.length;k++){if(more[k]&&more[k].length>=3)(await catalog(more[k])).forEach(function(c){if(!seen[c.id]){seen[c.id]=1;all.push(c);}});}
  all.forEach(function(c){c.s=score(row,c);});all.sort(function(a,b){return b.s-a.s;});
  row.cands=all.filter(function(c){return c.s>=0.25;}).slice(0,12);
  var top=row.cands[0];
  row.exact=!!(top&&top.s>=1);
  row.pick=top&&top.s>=0.75?top.id:'';   /* not sure → nothing picked, the user chooses */
}

/* ---------- writing to the case in this tab ---------- */
var ROWS=[],WRITING=false;
async function nextNo(catid){
  try{var t=await req(ROOT+'/supplies/inqgetNewNoForCat.jsp?supcid='+T.supcid+'&catid='+catid+'&xid='+T.xid);var n=t.replace(/\s/g,'');if(/^\d+$/.test(n))return n;}catch(e){}
  var mx=0;targetLines().forEach(function(l){if(l.catid===catid)mx=Math.max(mx,+l.no||0);});return String(mx+1);
}
async function write(){
  var go=ROWS.filter(function(r){return r.on&&r.pick&&r.catid&&!r.ok;});
  if(!go.length||WRITING)return;
  if(!confirm('Добавить '+go.length+' строк в '+T.no+'?\n\nСуществующие строки не меняются. Отправку кейса в офис делаете сами в VMA.'))return;
  WRITING=true;draw();var last='';
  for(var i=0;i<go.length&&document.getElementById(ID);i++){
    var r=go[i];r.st='пишу…';draw();
    try{
      var no=await nextNo(r.catid),c=r.cands.find(function(x){return x.id===r.pick;})||{};
      var t=await req(ROOT+'/supplies/inqadditem.jsp',{supcid:T.supcid,catid:r.catid,no:no,itemid:r.pick,qty_obd:r.obd==null?'0':String(r.obd),qty_req:String(r.qty),comment:r.comment||'',xid:T.xid,rndval:String(Date.now())});
      var d=html(t),er=d.getElementById('errorpage');
      if(er)throw new Error(clean(er.textContent).slice(0,160)||'VMA вернула ошибку');
      var want=c.item?nameOf(c):norm(r.name),got=parseLines(d).some(function(l){return norm(l.name)===want&&l.catid===r.catid&&Math.abs((l.req||0)-r.qty)<1e-6;});
      r.ok=got;r.st=got?'✓ добавлено':'✗ VMA не показала строку — проверьте кейс';last=t;
    }catch(e){r.ok=false;r.st='✗ '+e.message;}
    draw();
  }
  /* the same as VMA's own Add: the case table on the page gets VMA's answer */
  var oi=document.getElementById('olditems');if(oi&&last)oi.innerHTML=last;
  WRITING=false;draw();
}

/* ---------- UI ---------- */
var R=document.createElement('div');R.id=ID;
var css='#wor{position:fixed;inset:0;z-index:2147483646;background:#F4F6F8;color:#16202B;font:14px/1.4 Arial,Helvetica,sans-serif;display:flex;flex-direction:column;text-align:left}'+
'#wor *{box-sizing:border-box;font-family:inherit}'+
'#wor .hd{display:flex;flex-wrap:wrap;gap:10px;align-items:center;padding:10px 16px;background:#1B3A2F;color:#fff}'+
'#wor .hd b.t{font-size:18px}'+
'#wor button{cursor:pointer;font-size:14px;border-radius:6px}'+
'#wor .bt{height:36px;padding:0 12px;border:0;background:#fff;color:#16202B}'+
'#wor .pb{height:42px;padding:0 16px;border:0;background:#1B3A2F;color:#fff;font-weight:bold;font-size:15px}'+
'#wor .pb:disabled{opacity:.5;cursor:default}'+
'#wor .yb{height:42px;padding:0 16px;border:0;background:#F2B705;color:#16202B;font-weight:bold;font-size:15px}'+
'#wor .bd{flex:1;display:flex;gap:14px;padding:14px 16px;min-height:0}'+
'#wor .pn{background:#fff;border:1px solid #DCE3EA;border-radius:12px;padding:14px;display:flex;flex-direction:column;gap:10px;min-height:0}'+
'#wor .h{font-size:12px;font-weight:bold;color:#1B3A2F;letter-spacing:.04em}'+
'#wor .m{color:#44546F;font-size:13px}'+
'#wor .ch{height:32px;padding:0 12px;border-radius:16px;border:1px solid #B7C2D0;background:#fff;font-size:13px}'+
'#wor .ch.on{background:#1B3A2F;border-color:#1B3A2F;color:#fff;font-weight:bold}'+
'#wor textarea{width:100%;flex:1;min-height:120px;border:1px solid #C9D2DC;border-radius:8px;padding:8px 10px;font:12px/1.5 Consolas,monospace;resize:none}'+
'#wor table{border-collapse:collapse;width:100%;font-size:13px}#wor td,#wor th{padding:6px 6px;border-top:1px solid #EEF1F4;vertical-align:top;text-align:left}'+
'#wor th{color:#44546F;font-size:12px;font-weight:normal}'+
'#wor td input[type=number]{width:70px;height:30px;border:1px solid #C9D2DC;border-radius:5px;padding:0 5px}'+
'#wor td select{max-width:360px;height:30px;border:1px solid #C9D2DC;border-radius:5px}'+
'#wor .lb{display:inline-block;font-size:11px;font-weight:bold;border-radius:999px;padding:2px 8px}'+
'#wor .g{background:#E3F4E8;color:#1D6B36}#wor .y{background:#FEF0C7;color:#93370D}#wor .r{background:#FDE7E5;color:#8C1D13}';
R.innerHTML='<style>'+css+'</style><div class="hd"></div><div class="bd"><div class="pn" style="width:40%"></div><div class="pn" style="flex:1"></div></div>';
document.body.appendChild(R);
var HD=R.querySelector('.hd'),P1=R.querySelectorAll('.pn')[0],P2=R.querySelectorAll('.pn')[1];
var VIEW=ROWS.length?'check':'paste';
var LD=0;
function draw(){
  if(!document.getElementById(ID))return;
  var lite=RUN&&Date.now()-LD<1500;if(!lite)LD=Date.now();
  var n=Object.keys(CASES).length,ln=0;for(var k in CASES)ln+=(CASES[k].lines||[]).length;
  HD.innerHTML='<b class="t">Заказ</b><span class="m" style="color:#DDE6F0">база: '+n+' supply cases · '+ln+' строк'+(MSG?' · '+esc(MSG):'')+'</span>'+
    (ERR?'<b style="color:#FFB4A9">'+esc(ERR)+'</b>':'')+
    '<button class="bt" data-a="read" style="margin-left:auto"'+(RUN?' disabled':'')+'>↻ Обновить базу</button><button class="bt" data-a="close">Закрыть ✕</button>';
  if(lite)return;
  /* panel 1: base */
  var I=agg(),ca=catsAvail(I),keys=Object.keys(ca).sort(function(a,b){return (CATN[a]||'').localeCompare(CATN[b]||'');});
  var h='<div class="h">ШАГ 1 · БАЗА ДЛЯ CLAUDE</div><div class="m">Категории (пусто = все):</div><div style="display:flex;flex-wrap:wrap;gap:6px">';
  keys.forEach(function(k){h+='<button class="ch'+(S.cats.indexOf(k)>=0?' on':'')+'" data-cat="'+k+'">'+esc(CATN[k]||k)+' · '+ca[k]+'</button>';});
  h+='</div><label class="m">Смотреть заказы за <select data-y>'+[1,2,3,5].map(function(y){return '<option'+(+S.years===y?' selected':'')+'>'+y+'</option>';}).join('')+'</select> г.</label>';
  var bt=baseText();
  h+='<textarea readonly data-base>'+esc(n?bt.text:'Базы ещё нет — нажмите «↻ Обновить базу». Первый раз VMA читается несколько минут.')+'</textarea>'+
    '<div style="display:flex;gap:10px;align-items:center"><button class="pb" data-a="copy"'+(bt.n?'':' disabled')+'>Копировать для Claude</button><span class="m">'+bt.n+' позиций · '+bt.text.length.toLocaleString('ru')+' символов · без имён людей</span></div>'+
    '<div class="m">В Claude: вставить базу и написать, например, «stationary на 6 месяцев» или «PPE на 6 месяцев». Ответ с блоком ЗАКАЗ v1 — вставить справа.</div>';
  P1.innerHTML=h;
  /* panel 2: order */
  var tg=T?'В кейс <b>'+esc(T.no)+'</b>'+(T.inq?' (IN QUEUE)':'')+' — открыт в этой вкладке':'<span class="r lb">Кейс не открыт</span> Чтобы записать: откройте в VMA общий кейс → Update (или создайте новый) и нажмите закладку там.';
  if(VIEW==='paste'){
    P2.innerHTML='<div class="h">ШАГ 2 · ЗАКАЗ ОТ CLAUDE</div><div class="m">'+tg+'</div><textarea data-paste placeholder="Вставьте ответ Claude с блоком ЗАКАЗ v1">'+esc(S.paste||'')+'</textarea>'+
      '<div><button class="yb" data-a="check">Проверить заказ →</button></div>';
  }else{
    var G={ok:[],check:[],dup:[],miss:[],look:[],done:[]};ROWS.forEach(function(r,i){G[stateOf(r)].push(i);});
    var TT={ok:['Готово к добавлению','g'],check:['Сверить позицию — выберите из каталога','y'],dup:['Уже есть в этом кейсе или уже заказано (не беру)','y'],miss:['Нет в каталоге','r'],look:['Ищу в каталоге…',''],done:['Добавлено','g']};
    function row(i){
      var r=ROWS[i],c=r.cands||[],st=stateOf(r),b=r.base,oq=openQ(r);
      var info=[];
      if(b)info.push('брали '+b.orders+' раз, одобрено '+fmt(b.sanc)+(b.zero?', офис давал 0: '+b.zero:''));
      if(r.inCase)info.push('<b>в этом кейсе уже '+fmt(r.inCase.req||0)+'</b> (строка '+esc(r.inCase.no)+')');
      if(oq)info.push('<b>уже заказано: '+b.open.map(function(o){return fmt(o.q)+' в '+esc(o.no)+' ('+esc(o.st)+')';}).join(', ')+'</b>');
      if(r.st)info.push(esc(r.st));
      var sel=c.length&&!r.ok?'<select data-pick="'+i+'"><option value="">— не добавлять —</option>'+c.map(function(x){return '<option value="'+x.id+'"'+(x.id===r.pick?' selected':'')+'>'+esc(x.item+', '+x.unit)+'</option>';}).join('')+'</select>':'';
      var cats=!r.catid?'<select data-catid="'+i+'"><option value="">категория?</option>'+Object.keys(CATN).map(function(k){return '<option value="'+k+'">'+esc(CATN[k])+'</option>';}).join('')+'</select> ':'';
      return '<tr class="s-'+st+'"><td><input type="checkbox" data-on="'+i+'"'+(r.on?' checked':'')+(r.ok||!r.pick?' disabled':'')+' aria-label="Взять строку" style="width:18px;height:18px"></td>'+
        '<td><b>'+esc(r.name)+(r.unit?', '+esc(r.unit):'')+'</b>'+(r.isNew?' <span class="lb y">новое</span>':'')+'<div class="m">'+cats+info.join(' · ')+'</div>'+sel+'</td>'+
        '<td><input type="number" min="0" step="any" data-q="'+i+'" value="'+r.qty+'" aria-label="Количество"'+(r.ok?' disabled':'')+'></td></tr>';
    }
    var body='';
    ['ok','check','dup','miss','look','done'].forEach(function(k){if(!G[k].length)return;body+='<tr><th colspan="3" style="background:#F4F6F8;padding:8px 6px"><span class="lb '+TT[k][1]+'">'+TT[k][0]+' · '+G[k].length+'</span></th></tr>'+G[k].map(row).join('');});
    var on=ROWS.filter(function(r){return r.on&&r.pick&&r.catid&&!r.ok;}).length;
    var tw=P2.querySelector('.tw'),y=tw?tw.scrollTop:0;
    P2.innerHTML='<div class="h">ПРОВЕРКА ПЕРЕД ЗАПИСЬЮ</div><div class="m">'+tg+'</div>'+
      '<div class="m">Отмечены только точные совпадения с каталогом, которых нет в кейсе и нет в незакрытых заказах. Остальное — по группам ниже. Чужие строки кейса не трогаю.</div>'+
      '<div class="tw" style="flex:1;overflow:auto"><table>'+body+'</table></div>'+
      '<div style="display:flex;gap:10px;align-items:center;flex-wrap:wrap"><button class="bt" data-a="back" style="border:1px solid #C9D2DC">← Изменить текст</button>'+
      '<button class="pb" data-a="write"'+(T&&on&&!WRITING?'':' disabled')+'>'+(WRITING?'Пишу…':'Добавить '+on+' строк в '+esc(T?T.no:'кейс'))+'</button>'+
      '<span class="m">После записи закладка проверяет каждую строку по ответу VMA. Send в офис — вы сами.</span></div>';
    var tw2=P2.querySelector('.tw');if(tw2)tw2.scrollTop=y;
  }
}
function openQ(r){return r.base&&r.base.open.length?r.base.open.reduce(function(s,o){return s+o.q;},0):0;}
function stateOf(r){if(r.ok)return 'done';if(r.look)return 'look';if(!r.cands||!r.cands.length)return 'miss';if(r.inCase||openQ(r))return 'dup';if(!r.pick||!r.exact)return 'check';return 'ok';}
async function check(){
  var ta=R.querySelector('[data-paste]');S.paste=ta?ta.value:S.paste;save();
  var p=parseOrder(S.paste);
  if(!p.length){alert('Не нашёл строк заказа вида: категория | НАЗВАНИЕ, ЕД | количество | comment');return;}
  var I=agg(),ex=targetLines(),exK={};ex.forEach(function(l){exK[keyOf(l)]=l;});
  ROWS=p.map(function(r){var b=I[keyOf(r)];if(b){if(!r.catid)r.catid=b.catid;r.obd=b.obd;r.code=r.code||b.code;r.base=b;}r.inCase=exK[keyOf(r)]||null;r.on=false;r.look=true;return r;});
  VIEW='check';draw();
  for(var i=0;i<ROWS.length&&document.getElementById(ID);i++){
    var r=ROWS[i];try{await findItem(r);}catch(e){r.cands=[];if(/войти/.test(e.message)){ERR=e.message;}}
    r.look=false;r.on=!!(r.exact&&r.pick&&!r.inCase&&!openQ(r));draw();
  }
}
R.addEventListener('click',function(e){
  var t=e.target.closest('[data-a],[data-cat]');if(!t||t.disabled)return;var a=t.dataset.a;
  if(t.dataset.cat){var i=S.cats.indexOf(t.dataset.cat);if(i<0)S.cats.push(t.dataset.cat);else S.cats.splice(i,1);save();draw();return;}
  if(a==='close'){R.remove();document.removeEventListener('keydown',onKey,true);return;}
  if(a==='read'){readBase(false);return;}
  if(a==='copy'){var ta=R.querySelector('[data-base]');ta.focus();ta.select();var ok=false;try{ok=document.execCommand('copy');}catch(x){}t.textContent=ok?'Скопировано ✓':'Выделено — Ctrl+C';setTimeout(function(){t.textContent='Копировать для Claude';},1800);return;}
  if(a==='check'){check();return;}
  if(a==='back'){VIEW='paste';draw();return;}
  if(a==='write'){write();return;}
});
R.addEventListener('change',function(e){
  var d=e.target.dataset;
  if(d.y!==undefined){S.years=+e.target.value;save();draw();return;}
  if(d.on!==undefined){ROWS[+d.on].on=e.target.checked;draw();return;}
  if(d.q!==undefined){var v=num(e.target.value);if(v!=null&&v>0)ROWS[+d.q].qty=v;draw();return;}
  if(d.pick!==undefined){var r=ROWS[+d.pick];r.pick=e.target.value;r.exact=!!r.pick;r.on=!!r.pick;draw();return;}
  if(d.catid!==undefined){ROWS[+d.catid].catid=e.target.value;draw();return;}
});
R.addEventListener('input',function(e){if(e.target.dataset.paste!==undefined){S.paste=e.target.value;save();}});
function onKey(e){if(!document.getElementById(ID)){document.removeEventListener('keydown',onKey,true);return;}if(R.contains(e.target))e.stopPropagation();if(e.key==='Escape'&&!R.querySelector(':focus'))R.remove();}
document.addEventListener('keydown',onKey,true);
draw();
if(!Object.keys(CASES).length)readBase(false);
})();
