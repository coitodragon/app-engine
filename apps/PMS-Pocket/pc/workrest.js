/* Work/Rest hours over VMA, v2: the whole crew for one day + filling for a group and writing to VMA.
   Requests and page fields as in VMA Lover (WORK_REST_VMA.JS) and the saved VMA work_entry page (17.12.2026):
   read  GET  wrktme/crew_work_entries, wrktme/work_entry
   write POST /vma/worktime/handle_work_time.jsp (action=check → save), only after the user presses the buttons.
   After save the day is read back; ✓ only when cells and comment match. A save is never repeated blindly. */
(async function(){
var ID='wrz',old=document.getElementById(ID);if(old){old.remove();return;}
/* two bookmarks from this file: «Work/Rest» (hours of the day) and «Шаблоны» (admin templates) — build.py sets ONLYADM */
var ONLYADM=false;
var FIRST=true;
var ROOT='/'+(location.pathname.split('/')[1]||'vma'),BASE=location.origin+ROOT+'/wrktme/',POST=ROOT+'/worktime/handle_work_time.jsp';
var KEY='wrz1',DKEY='wrz1d',S={mode:'s',filter:'all',opa:false,cmc:false,dept:{deck:1,eng:1,gal:1}};
try{var sv=JSON.parse(localStorage.getItem(KEY)||'null');if(sv)for(var k in sv)S[k]=sv[k];}catch(e){}
function save(){try{localStorage.setItem(KEY,JSON.stringify({mode:S.mode,filter:S.filter,opa:S.opa,cmc:S.cmc,dept:S.dept}));}catch(e){}}
var COL={0:'#FFFFFF',1:'#008000',2:'#808080',4:'#FFFF00',8:'#FFA500'},NAME={0:'Rest',1:'Regular work',2:'Watch keeping',4:'UMS alarm',8:'Drills / SCM'},CODES=[0,1,2,4,8];
var RU={0:'Отдых',1:'Работа',2:'Вахта',4:'UMS-вызов',8:'Учения'};
function esc(s){return String(s==null?'':s).replace(/[&<>"']/g,function(c){return {'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c];});}
function pad(n){return (n<10?'0':'')+n;}
function ymd(d){return d.getFullYear()+pad(d.getMonth()+1)+pad(d.getDate());}
function fromYmd(s){return new Date(+s.slice(0,4),+s.slice(4,6)-1,+s.slice(6,8));}
function addDays(s,n){var d=fromYmd(s);d.setDate(d.getDate()+n);return ymd(d);}
function nice(s){return s.slice(6,8)+'.'+s.slice(4,6)+'.'+s.slice(0,4);}
function slot(i){return pad(Math.floor(i/2))+':'+(i%2?'30':'00');}
function num(x){return String(Math.round(x*10)/10).replace('.',',');}
function same(a,b){if(!a||!b||a.length!==b.length)return false;for(var i=0;i<a.length;i++)if(a[i]!==b[i])return false;return true;}
function normC(s){return String(s||'').replace(/\r\n?/g,'\n').split('\n').map(function(l){return l.replace(/[ \t]+/g,' ').trim();}).filter(Boolean).join('\n');}
var DAY=ymd(new Date()),DATA=null,BUSY=false,STOP=0,TOOL={code:1,from:16,to:24},UNDO=[],PAINT=null,DLG=false,ONLY=null,CM=false,CMAUTO=false,CMR=[],CMPASTE=false;

/* ---------- VMA requests ---------- */
function decode(r,b){
  var head=new TextDecoder('iso-8859-1').decode(b.slice(0,4096));
  var cs=((r.headers.get('content-type')||'').match(/charset=["']?([\w-]+)/i)||head.match(/charset=["']?([\w-]+)/i)||[])[1]||'utf-8';
  try{return new TextDecoder(cs).decode(b);}catch(e){return new TextDecoder('utf-8').decode(b);}
}
async function get(path){
  var u=new URL(path,BASE);
  if(u.origin!==location.origin||!/\/wrktme\/(crew_work_entries|work_entry|work_schedule)$/.test(u.pathname))throw new Error('unexpected request');
  for(var attempt=1;attempt<=2;attempt++){
    var ac=new AbortController(),t=setTimeout(function(){ac.abort();},45000);
    try{
      var r=await fetch(u.href,{credentials:'same-origin',cache:'no-store',signal:ac.signal});
      if(!r.ok)throw new Error('VMA ответила HTTP '+r.status);
      var doc=new DOMParser().parseFromString(decode(r,await r.arrayBuffer()),'text/html');
      if(doc.querySelector('input[type="password"]'))throw new Error('VMA просит войти заново — войдите и нажмите ↻');
      return doc;
    }catch(e){
      if(attempt===2||/войти/.test(e.message))throw new Error(e.name==='AbortError'?'VMA не ответила за 45 с':e.message);
      await new Promise(function(r){setTimeout(r,1500);});
    }finally{clearTimeout(t);}
  }
}
/* one POST, never retried here (a lost answer to save is resolved by reading the day back) */
async function post(vars){
  var body=Object.keys(vars).map(function(k){return encodeURIComponent(k)+'='+encodeURIComponent(vars[k]);}).join('&');
  var ac=new AbortController(),t=setTimeout(function(){ac.abort();},45000);
  try{
    var r=await fetch(location.origin+POST,{method:'POST',credentials:'same-origin',cache:'no-store',signal:ac.signal,
      headers:{'Content-Type':'application/x-www-form-urlencoded'},body:body});
    if(!r.ok)throw new Error('VMA ответила HTTP '+r.status);
    var html=decode(r,await r.arrayBuffer());
    var doc=new DOMParser().parseFromString('<div id="ra">'+html.replace(/<br\s*\/?>/gi,'\n')+'</div>','text/html');
    if(doc.querySelector('input[type="password"]'))throw new Error('VMA просит войти заново');
    var m=doc.getElementById('mlc_violations'),state=m&&m.getAttribute('data-has-violations');
    doc.querySelectorAll('[style*="display:none"],[style*="display: none"],script,style').forEach(function(e){e.remove();});
    var lines=(doc.getElementById('ra').textContent||'').split('\n').map(clean).filter(Boolean),all=lines.join(' ');
    if(/\b(exception|session expired|login failed|sql error)\b/i.test(all))throw new Error('VMA: ошибка ('+all.slice(0,120)+')');
    var viol;
    if(state==='true'||state==='false')viol=state==='true';
    else if(/Hours of rest may be divided into no more|shall not be less than|continuous rest period|adjacent rest periods/i.test(all))viol=true;
    else if(!all||/^Please select the worktype/i.test(all))viol=false;
    else throw new Error('VMA ответила непонятно: '+all.slice(0,120));
    return {viol:viol,lines:viol?lines:[]};
  }catch(e){throw new Error(e.name==='AbortError'?'VMA не ответила за 45 с':e.message);}
  finally{clearTimeout(t);}
}
function clean(s){return String(s||'').replace(/\s+/g,' ').trim();}
async function readRoster(day){
  var doc=await get('crew_work_entries?when='+day+'&restrict_to=ok&restrict_to=notok&restrict_to=notcompleted');
  var w=doc.querySelector('input[name="when"]');
  if(!w||w.value!==day)throw new Error('VMA не вернула список экипажа за '+nice(day));
  var seen={},people=[];
  doc.querySelectorAll('a[href*="work_entry?"]').forEach(function(a){
    var id=new URL(a.getAttribute('href'),BASE).searchParams.get('marinerid');
    if(!id||seen[id])return;seen[id]=1;
    var tr=a.closest('tr'),rank=clean(tr&&tr.querySelector('td')&&tr.querySelector('td').textContent);
    people.push({id:id,rank:rank,name:clean(a.textContent),pink:/pink/i.test(a.getAttribute('style')||'')});
  });
  return people;
}
async function readDay(id,day,wt){
  var lastErr;
  for(var attempt=1;attempt<=2;attempt++){
    var doc=await get('work_entry?showMessage=false&date_entry='+day+'&marinerid='+encodeURIComponent(id)+'&work_type='+(wt||S.mode));
    var src=[].map.call(doc.scripts,function(s){return s.textContent;}).join('\n'),h=new Array(48),m,re=/workhour\[(\d+)\]\s*=\s*(\d+)\s*;/g;
    while((m=re.exec(src))){var n=+m[1];if(n>=0&&n<48)h[n]=+m[2];}
    var txt=function(x){var e=doc.getElementById(x);return e?clean(e.textContent):'';},val=function(x){var e=doc.getElementById(x);return e?e.value:'';};
    if(val('marinerid')!==String(id)||txt('date_entry')!==day){lastErr=new Error('VMA вернула другого человека или день');continue;}
    for(var i=0;i<48;i++)if(CODES.indexOf(h[i])<0){lastErr=new Error('нет сетки 48 клеток');h=null;break;}
    if(!h)continue;
    var numv=function(x){var mm=src.match(new RegExp('\\bvar\\s+'+x+'\\s*=\\s*(\\d+(?:\\.\\d+)?)'));return mm?+mm[1]:null;};
    var cm=doc.getElementById('comment');
    return {h:h,has:txt('hasData')==='true',type:val('work_type'),comment:cm?(cm.value||cm.textContent||''):'',holiday:!!doc.getElementById('isHoliday'),
      msid:val('msid'),vslid:val('vslid'),min:txt('minimumDateStr'),max:txt('maximumDateStr'),
      month:numv('workTypeSelection'),lim:{lo:numv('lowerLimitOfNormalWorkingHours'),mid:numv('middleLimitOfNormalWorkingHours'),max:numv('maximumNormalWorkingHours')}};
  }
  throw lastErr;
}
/* copy of days read (28.12.2026): every day read is kept for 6 h (localStorage wrd1, last 7 days only). The day shown is always
   read fresh; «yesterday» (needed for the 24 h rest check) comes from the copy if under 6 h old, so a second opening the same
   day reads about half as many pages. ↻ reads everything fresh. Writes are checked by a fresh read, which also updates the copy. */
var DCK='wrd1',FRESH=false;
function dcGet(){try{return JSON.parse(localStorage.getItem(DCK)||'{}')||{};}catch(e){return {};}}
function dcPut(id,day,wt,d){try{var c=dcGet(),now=Date.now(),lim=addDays(DAY,-7);for(var k in c)if(now-c[k].at>6*3600e3||k.split('|')[1]<lim)delete c[k];c[id+'|'+day+'|'+wt]={at:now,d:d};localStorage.setItem(DCK,JSON.stringify(c));}catch(e){}}
async function readDayC(id,day,wt){
  var k=id+'|'+day+'|'+(wt||S.mode),c=FRESH?null:dcGet()[k];
  if(c&&Date.now()-c.at<6*3600e3){c.d.copy=true;return c.d;}
  var d=await readDay(id,day,wt);dcPut(id,day,wt||S.mode,d);return d;
}
async function pool(items,fn,par){
  var next=0,run=STOP;
  async function w(){while(next<items.length&&run===STOP){var it=items[next++];await fn(it);}}
  var ws=[];for(var i=0;i<Math.min(par,items.length);i++)ws.push(w());await Promise.all(ws);
  return run===STOP;
}

/* ---------- drafts (kept in localStorage of VMA after every change) ---------- */
function loadDrafts(){try{return JSON.parse(localStorage.getItem(DKEY)||'{}')||{};}catch(e){return {};}}
function storeDrafts(){
  if(!DATA)return;var all=loadDrafts(),d={};
  DATA.people.forEach(function(p){if(p.draft||p.dwt||p.cmd!=null)d[p.id]={h:p.draft||null,t:p.dwt||null,c:p.cmd!=null?p.cmd:null};});
  if(Object.keys(d).length)all[DATA.day]=d;else delete all[DATA.day];
  Object.keys(all).sort().slice(0,-14).forEach(function(k){delete all[k];});
  try{localStorage.setItem(DKEY,JSON.stringify(all));}catch(e){}
}
function cur(p){return p.draft||(p.day&&p.day.h);}
function editable(p){return !!(p.day&&!p.err&&(!p.day.max||DAY<=p.day.max)&&(!p.day.min||DAY>=p.day.min));}
/* day type (Sea/Port) of a person's day: written day — what VMA has; empty day — yesterday's written type, else the Sea/Port button.
   p.dwt — type chosen here (draft): only the "+ Port / + Sea" buttons or the person's Sea/Port chip set it. */
function keepType(p){if(!p.day)return S.mode;if(p.day.has&&p.day.type)return p.day.type;if(p.prevDay&&p.prevDay.has&&p.prevDay.type)return p.prevDay.type;return p.day.type||S.mode;}
function wtOf(p){return p.dwt||keepType(p);}
function wtName(t){return t==='p'?'Port':'Sea';}
function typeChanged(p){return !!(p.dwt&&p.day&&p.day.has&&p.dwt!==p.day.type);}
function cmChanged(p){return !!(p.day&&p.cmd!=null&&(p.day.has||p.draft)&&normC(p.cmd)!==normC(p.day.has?p.day.comment:''));}
function changed(p){return !!(p.day&&((p.draft&&(!p.day.has||!same(p.draft,p.day.h)))||typeChanged(p)||cmChanged(p)));}
function setDraft(p,h){p.draft=h;if(p.day&&p.day.has&&same(h,p.day.h))p.draft=null;p.res=null;}
function pushUndo(){if(!DATA)return;if(ADM){AUNDO.push({m:AM,l:DATA.people.map(function(p){return p.tplD&&p.tplD[AM]?p.tplD[AM].slice():null;})});if(AUNDO.length>60)AUNDO.shift();return;}UNDO.push(DATA.people.map(function(p){return {d:p.draft?p.draft.slice():null,t:p.dwt||null,c:p.cmd!=null?p.cmd:null};}));if(UNDO.length>60)UNDO.shift();}

/* ---------- rules, as VMA checks them (photos of VMA check 17.12.2026):
   every 24-hour window that ends at a half-hour mark of the day (00:30 … 24:00), with yesterday's tail,
   1) rest ≥ 10 h  2) the 10 h fit into ≤ 2 periods  3) one rest period ≥ 6 h  4) ≤ 14 h between rest periods ---------- */
function vmaRules(prev,h){
  var seq=prev.concat(h),first={};
  for(var k=1;k<=48;k++){
    var w=seq.slice(k,k+48),runs=[],gaps=[],cur=0,work=0,seenRest=false,rest=0;
    /* a rest that began before the window counts whole (VMA: ACO 17.12, rest 18:00→05:30 over midnight, no "6 h" remark) */
    if(w[0]===0)for(var j=k-1;j>=0&&seq[j]===0;j--)cur++;
    for(var i=0;i<48;i++){
      if(w[i]===0){rest++;if(work&&seenRest)gaps.push(work);work=0;cur++;seenRest=true;}
      else{if(cur)runs.push(cur);cur=0;work++;}
    }
    /* a rest still going on at the end of the window is not over yet: count it to its end (in this day) */
    if(cur){for(var j=k+48;j<96&&seq[j]===0;j++)cur++;runs.push(cur);}
    runs.sort(function(a,b){return b-a;});
    var two=(runs[0]||0)+(runs[1]||0);
    if(rest<20&&!first.r10)first.r10=k;
    if(rest>=20&&two<20&&!first.r2)first.r2=k;
    if((runs[0]||0)<12&&!first.r6)first.r6=k;
    if(gaps.some(function(g){return g>28;})&&!first.r14)first.r14=k;
  }
  var at=function(k){return ' (до '+(k===48?'24:00':slot(k))+')';},f=[];
  if(first.r10)f.push('отдых < 10 ч за 24 ч'+at(first.r10));
  if(first.r2)f.push('10 ч отдыха не в 2 периода'+at(first.r2));
  if(first.r6)f.push('нет 6 ч отдыха подряд'+at(first.r6));
  if(first.r14)f.push('между отдыхами > 14 ч'+at(first.r14));
  return f;
}
var ZERO=[];for(var z=0;z<48;z++)ZERO.push(0);
function stats(p){
  var d=p.day;if(!d)return null;
  var h=cur(p),show=!!(p.draft||d.has),rest=h.filter(function(v){return v===0;}).length/2,work=24-rest,flags=[];
  var month=d.month==null?null:d.month+h.filter(function(v){return v===1||v===2;}).length/2;
  if(show){
    var prev=p.prevDay&&p.prevDay.has?p.prevDay.h:ZERO;
    flags=vmaRules(prev,h);
    if(S.opa&&work>15)flags.push('работа '+num(work)+' ч > 15 (OPA 90)');
  }
  var rest7=null;
  if(p.prev&&p.prev.length===6&&p.prev.every(function(x){return x!=null;}))rest7=p.prev.reduce(function(a,b){return a+b;},0)+rest;
  if(show&&rest7!=null&&rest7<77)flags.push('7 дней: '+num(rest7)+' ч < 77');
  var ot=month!=null&&d.lim.lo!=null&&month>=d.lim.lo;
  if(ot)flags.push('месяц '+num(month)+' ч'+(month>d.lim.max?' — ALARM':month>d.lim.mid?' — нужна подпись':' — warning'));
  var hol=d.holiday&&h.some(function(v){return v===1||v===4||v===8;});
  if(hol&&!/holiday/i.test(p.draft?'':d.comment))flags.push('праздник: нужен «Holiday OT:»');
  return {rest:rest,work:work,rest7:rest7,month:month,flags:flags,ot:ot,hol:hol,watch:(d.h.indexOf(2)>=0)};
}

/* ---------- UI ---------- */
var R=document.createElement('div');R.id=ID;
var css='#wrz{position:fixed;inset:0;z-index:2147483646;background:#F4F6F8;color:#16202B;font:14px/1.35 Arial,Helvetica,sans-serif;display:flex;flex-direction:column;text-align:left}'+
'#wrz *{box-sizing:border-box;font-family:inherit}'+
'#wrz .hd{display:flex;flex-wrap:wrap;gap:8px;align-items:center;padding:10px 16px;background:#00007F;color:#fff}'+
'#wrz .hd b.t{font-size:18px;margin-right:8px}'+
'#wrz button,#wrz input,#wrz select,#wrz textarea{font-size:14px}'+
'#wrz .b{height:34px;padding:0 12px;border-radius:6px;border:1px solid #C9D2DC;background:#fff;color:#16202B;cursor:pointer;white-space:nowrap}'+
'#wrz .hd .b{border:0}'+
'#wrz .b.on{background:#16202B;color:#fff;border-color:#16202B}'+
'#wrz .b.go{background:#00007F;color:#fff;border-color:#00007F;font-weight:bold}'+
'#wrz .b:disabled{opacity:.45;cursor:default}'+
'#wrz .tp{height:24px;padding:0 7px;font-size:12px;margin-right:4px}'+
'#wrz .x{margin-left:auto;font-weight:bold}'+
'#wrz input.d{height:34px;border-radius:6px;border:0;padding:0 8px}'+
'#wrz select{height:34px;border-radius:6px;border:1px solid #C9D2DC;padding:0 6px;background:#fff}'+
'#wrz .tb{display:flex;flex-wrap:wrap;gap:8px;align-items:center;padding:8px 16px;background:#fff;border-bottom:1px solid #DCE3EA}'+
'#wrz .tb .lb{font-weight:bold;margin-left:6px}#wrz .tb .lb:first-child{margin-left:0}'+
'#wrz .sw{display:inline-block;width:12px;height:12px;border:1px solid #9AA6B2;margin-right:6px;vertical-align:-1px}'+
'#wrz .msg{padding:8px 16px;font-size:14px;background:#EEF3FA;color:#22324A;border-bottom:1px solid #DCE3EA}'+
'#wrz .msg.err{background:#FDE7E5;color:#8C1D13}'+
'#wrz .bd{flex:1;overflow:auto;padding:0 16px 16px}'+
'#wrz table{border-collapse:separate;border-spacing:0;margin-top:10px;background:#fff;border:1px solid #DCE3EA;border-radius:10px}'+
'#wrz th{position:sticky;top:0;background:#fff;z-index:1;font-size:12px;color:#4A5868;font-weight:bold;padding:8px 6px;border-bottom:1px solid #DCE3EA;text-align:left;white-space:nowrap}'+
'#wrz td{padding:5px 6px;border-bottom:1px solid #EEF1F4;vertical-align:middle;white-space:nowrap}'+
'#wrz tr.sel td{background:#EEF3FA}'+
'#wrz td.r{text-align:right}'+
'#wrz input.ck{width:18px;height:18px;cursor:pointer}'+
'#wrz .g{display:flex;gap:1px;user-select:none}'+
'#wrz .g i{display:block;flex:none;width:14px;height:24px;border:1px solid #9AA6B2;border-radius:2px}'+
'#wrz .g.ed i{cursor:crosshair}'+
'#wrz .g.em i{opacity:.35}'+
'#wrz .g.dr i{border-color:#B54708}'+
/* one hour label = two cells + the gap between them (14+1+14), labels 1px apart like the cells: the scale matches the grid to the end */
'#wrz .hr{display:flex;gap:1px}#wrz .hr span{width:29px;flex:none;font-size:11px;color:#4A5868;text-align:left;border-radius:3px;overflow:visible;white-space:nowrap}'+
'#wrz .hr span.on{background:#00007F;color:#fff;font-weight:bold;text-align:center}'+
'#wrz .g i.hv{box-shadow:inset 0 0 0 2px #00007F}'+
'#wrz .nm a{color:#16202B;text-decoration:none}#wrz .nm a:hover{text-decoration:underline}'+
'#wrz .fl{font-size:12px;color:#B42318;font-weight:bold;white-space:normal;max-width:280px}'+
'#wrz .pl{display:inline-block;font-size:12px;font-weight:bold;border-radius:999px;padding:3px 9px}'+
'#wrz .ok{background:#E3F4E8;color:#1D6B36}#wrz .em2{background:#FCE4EC;color:#9C1F4A}#wrz .er{background:#FDE7E5;color:#B42318}#wrz .ch{background:#FEF0C7;color:#93370D}'+
'#wrz .red{color:#B42318;font-weight:bold}'+
'#wrz .lg{display:flex;flex-wrap:wrap;gap:14px;align-items:center;font-size:12px;color:#4A5868;padding:10px 0}'+
'#wrz .lg i{display:inline-block;width:12px;height:12px;border:1px solid #9AA6B2;vertical-align:-2px;margin-right:5px}'+
'#wrz .dlg{position:absolute;inset:0;z-index:10;background:rgba(22,32,43,.45);display:flex;align-items:flex-start;justify-content:center;padding:24px;overflow:auto}'+
'#wrz .dlg>div{background:#fff;border-radius:12px;padding:18px 20px;max-width:1300px;width:100%}'+
'#wrz .dlg h3{margin:0 0 6px;font-size:18px}'+
'#wrz .dlg td{vertical-align:top;white-space:normal}'+
'#wrz .dlg textarea{width:260px;height:54px;border:1px solid #C9D2DC;border-radius:6px;padding:4px 6px;resize:vertical}'+
'#wrz .dlg .vl{font-size:12px;color:#B42318;max-width:420px}'+
'#wrz .dlg .ft{display:flex;gap:8px;align-items:center;margin-top:12px;flex-wrap:wrap}'+
'#wrz textarea.rc{width:190px;min-height:26px;font-size:12px;border:1px solid #C9D2DC;border-radius:6px;padding:3px 5px;resize:vertical;line-height:1.3}#wrz textarea.rc.dr{border-color:#B54708;background:#FEF6EC}'+
'#wrz .dlg label{display:block;font-size:13px;margin-top:4px;cursor:pointer}';
var opt='';for(var i=0;i<=48;i++)opt+='<option value="'+i+'">'+(i===48?'24:00':slot(i))+'</option>';
R.innerHTML='<style>'+css+'</style>'+
'<div class="hd"><b class="t">Work/Rest hours</b>'+
'<button class="b" data-a="prev" aria-label="Предыдущий день">‹</button><input class="d" type="date" data-a="date" aria-label="Дата"><button class="b" data-a="next" aria-label="Следующий день">›</button>'+
'<button class="b" data-a="mode" title="Sea/Port для пустых дней: что VMA подставит, если тип человеку не выбран">Sea</button>'+
'<button class="b" data-a="reload">↻ Обновить</button><button class="b" data-a="week">7 дней</button>'+
'<button class="b" data-a="opa" title="Воды США: работа ≤ 15 ч за 24 ч">OPA 90</button>'+
'<button class="b" data-a="cmcol" title="Показать / скрыть колонку комментариев в таблице">Комментарии в таблице</button>'+
'<button class="b" data-a="adm" title="Шаблоны расписаний моряков (admin в VMA): создать или поправить">Администратор: шаблоны</button>'+
'<button class="b x" data-a="close">Закрыть ✕</button></div>'+
'<div class="tb"><span class="lb">Отделы:</span><span data-dp="1"></span><span class="lb">Ранги:</span><span data-rk="1" style="display:flex;flex-wrap:wrap;gap:6px"></span></div>'+
'<div class="tb"><span class="lb">1. Кому:</span><button class="b" data-s="all">Все</button><button class="b" data-s="watch">Вахтенные</button><button class="b" data-s="day">Дейворкеры</button><button class="b" data-s="empty">Не заполненные</button><button class="b" data-s="none">Снять</button><span data-n="1" style="color:#4A5868"></span>'+
'<span class="lb">2. Что:</span><span data-w="1"></span></div>'+
'<div class="tb"><span class="lb">3. Когда:</span>с <select data-t="from">'+opt+'</select> до <select data-t="to">'+opt+'</select><button class="b" data-a="fill">Протянуть отмеченным</button><input data-fc="1" style="height:34px;width:230px;border:1px solid #C9D2DC;border-radius:6px;padding:0 8px" placeholder="комментарий (пусто — из таблицы учений)" title="Что дописать в комментарий тем, кому протягиваете. Пусто и «Учения» — запись из таблицы учений по этому времени"><button class="b" data-a="cmsel" title="Дописать комментарий отмеченным, часы не трогать. Поле пустое — записи из таблицы учений по их оранжевым клеткам">Комментарий отмеченным</button>'+
'<span data-dx="1" style="display:contents"><span class="lb">Расписание VMA:</span><button class="b" data-a="schS" title="Расписание «в море»; тип дня Sea/Port у людей не меняется">Как в море</button><button class="b" data-a="schP" title="Расписание «в порту»; тип дня Sea/Port у людей не меняется">Как в порту</button>'+
'<button class="b" data-a="schP2" title="Расписание «в порту» и тип дня Port">В порту + Port</button><button class="b" data-a="schS2" title="Расписание «в море» и тип дня Sea">В море + Sea</button>'+
'<span class="lb">Или:</span><button class="b" data-a="yday">Как вчера</button><button class="b" data-a="allrest">Весь день отдых</button><button class="b" data-a="undo">↶ Отменить</button><button class="b" data-a="drop">Сбросить черновик</button>'+
'<button class="b" data-a="cm" title="Комментарии к учениям по оранжевым клеткам и таблице учений. VMA дополнительно не читает">Комментарии</button><button class="b go" data-a="check" style="margin-left:auto">Проверить и записать…</button></span>'+
'<span data-ax="1" style="display:none"><span class="lb">Шаблон:</span><button class="b" data-a="amS">Sea</button> <button class="b" data-a="amP">Port</button>'+
'<span class="lb">Или:</span><button class="b" data-a="aday" title="Часы выбранного дня (UMS-вызовы и учения — как отдых)">Взять часы дня</button> <button class="b" data-a="acopy">Port → Sea</button> '+
'<select data-al="1" title="Шаблон как у другого человека" style="max-width:230px"><option value="">Как у…</option></select> <button class="b" data-a="aclear">Всё Rest</button> <button class="b" data-a="aundo">↶ Отменить</button> '+
'<button class="b" data-a="aretry">Повторить для ✗</button></span>'+
'<button class="b go" data-a="awrite" style="margin-left:auto;display:none">Записать шаблоны…</button></div>'+
'<div class="msg" data-m="1">Загружаю…</div><div class="bd" data-b="1"></div><div data-d="1"></div>';
document.body.appendChild(R);
var $=function(s){return R.querySelector(s);};
$('[data-a=adm]').style.display='none';
if(ONLYADM){R.querySelector('b.t').textContent='Шаблоны расписаний (админ)';['prev','next','date','mode','week','opa'].forEach(function(a){$('[data-a='+a+']').style.display='none';});}
function say(t,err){var m=$('[data-m]');m.textContent=t;m.className='msg'+(err?' err':'');}
$('[data-t=from]').value=TOOL.from;$('[data-t=to]').value=TOOL.to;

function render(){
  $('[data-a=date]').value=DAY.slice(0,4)+'-'+DAY.slice(4,6)+'-'+DAY.slice(6,8);
  $('[data-a=mode]').textContent=S.mode==='s'?'Sea':'Port';
  $('[data-a=opa]').className='b'+(S.opa?' on':'');$('[data-a=cmcol]').className='b'+(S.cmc?' on':'');$('[data-a=cmcol]').style.display=ADM?'none':'';
  var P=DATA?DATA.people:[],st=P.map(stats);
  R.querySelectorAll('.hd .b,.tb .b,.tb select,.tb input[data-fc]').forEach(function(b){if(b.dataset.a!=='close')b.disabled=BUSY||(!DATA&&!b.dataset.a)||(ADM&&/^(prev|next|mode|week|opa)$/.test(b.dataset.a||''));});
  $('[data-a=date]').disabled=BUSY||ADM;
  $('[data-a=adm]').textContent=ADM?'← Часы за день':'Администратор: шаблоны';$('[data-a=adm]').disabled=BUSY||!DATA;
  $('[data-dx]').style.display=ADM?'none':'contents';$('[data-ax]').style.display=ADM?'contents':'none';$('[data-a=awrite]').style.display=ADM?'':'none';
  $('[data-s=empty]').textContent=ADM?'Без шаблона':'Не заполненные';
  var nSel=P.filter(function(p){return p.sel&&shown(p);}).length,nCh=P.filter(changed).length;
  $('[data-n]').textContent='отмечено '+nSel;
  $('[data-a=check]').textContent='Проверить и записать ('+nCh+')…';$('[data-a=check]').disabled=BUSY||!nCh;
  $('[data-a=undo]').disabled=BUSY||!UNDO.length;
  $('[data-w]').innerHTML=(ADM?[0,1,2]:CODES).map(function(c){return '<button class="b'+(TOOL.code===c?' on':'')+'" data-c="'+c+'"><i class="sw" style="background:'+COL[c]+'"></i>'+RU[c]+'</button>';}).join(' ');
  var all=P;P=P.filter(shown);st=P.map(stats);
  $('[data-dp]').innerHTML=DEPTS.map(function(d){var n=all.filter(function(p){return dept(p)===d[0];}).length;
    return '<label style="margin-right:12px;cursor:pointer;white-space:nowrap"><input type="checkbox" class="ck" data-dept="'+d[0]+'"'+(S.dept[d[0]]?' checked':'')+' style="vertical-align:-4px"> '+d[1]+' '+n+'</label>';}).join('');
  var ranks=[],rn={};P.forEach(function(p){if(!rowEd(p))return;if(!rn[p.rank]){rn[p.rank]=[];ranks.push(p.rank);}rn[p.rank].push(p);});
  $('[data-rk]').innerHTML=ranks.map(function(r){var on=rn[r].every(function(p){return p.sel;});
    return '<button class="b'+(on?' on':'')+'" data-rank="'+esc(r)+'" style="height:28px;padding:0 9px;font-size:13px" title="Отметить / снять всех '+esc(r)+'">'+esc(r)+' '+rn[r].length+'</button>';}).join('')||'<span style="color:#4A5868">—</span>';
  if(ADM){if(DATA)renderAdm(P);else $('[data-b]').innerHTML='';if(HV!=null)hvApply();return;}
  var nEmpty=P.filter(function(p){return p.day&&!p.day.has;}).length,nFlag=st.filter(function(s){return s&&s.flags.length;}).length,nErr=P.filter(function(p){return p.err;}).length;
  var F=[['all','Все '+P.length],['empty','Не заполнены '+nEmpty],['flag','С замечаниями '+nFlag],['changed','Изменено '+nCh]];if(nErr)F.push(['err','Ошибки '+nErr]);
  var fl='<div class="lg" style="padding:10px 0 0"><b>Показать:</b>'+F.map(function(f){return '<button class="b'+(S.filter===f[0]?' on':'')+'" data-flt="'+f[0]+'">'+esc(f[1])+'</button>';}).join(' ')+'</div>';
  if(!DATA){$('[data-b]').innerHTML='';return;}
  var hr='';for(var i=0;i<24;i++)hr+='<span data-h="'+pad(i)+'">'+pad(i)+'</span>';
  var rows=P.map(function(p,ix){
    var s=st[ix];if(!shown(p))return '';
    if(S.filter==='empty'&&!(p.day&&!p.day.has))return '';
    if(S.filter==='flag'&&!(s&&s.flags.length))return '';
    if(S.filter==='changed'&&!changed(p))return '';
    if(S.filter==='err'&&!p.err)return '';
    var link=BASE+'work_entry?marinerid='+encodeURIComponent(p.id)+'&date_entry='+DAY;
    var ck='<td><input class="ck" type="checkbox" data-ck="'+esc(p.id)+'"'+(p.sel?' checked':'')+(editable(p)?'':' disabled')+' aria-label="Отметить"></td>';
    var nm='<td class="nm"><a href="'+esc(link)+'" target="_blank" title="Открыть в VMA"><b>'+esc(p.rank)+'</b> '+esc(p.name)+'</a>'+(s&&s.flags.length?'<div class="fl">'+esc(s.flags.join(' · '))+'</div>':'')+'</td>';
    if(p.err)return '<tr>'+ck+nm+'<td colspan="'+(S.cmc?7:6)+'"><span class="pl er">✗ '+esc(p.err)+'</span></td></tr>';
    if(!p.day)return '<tr>'+ck+nm+'<td colspan="'+(S.cmc?7:6)+'" style="color:#4A5868">читаю…</td></tr>';
    var h=cur(p),ed=editable(p),ch=changed(p);
    var g='<div class="g'+(ed?' ed':'')+(p.day.has||p.draft?'':' em')+(ch?' dr':'')+'" data-g="'+esc(p.id)+'">'+h.map(function(v,i){return '<i data-i="'+i+'" style="background:'+COL[v]+'" title="'+slot(i)+' '+NAME[v]+'"></i>';}).join('')+'</div>';
    var stt=p.res&&p.res.ok?'<span class="pl ok">✓ записано и сверено</span>':p.res&&p.res.bad?'<span class="pl er">✗ '+esc(p.res.bad)+'</span>':ch?'<span class="pl ch">изменено</span>':p.day.has?'<span class="pl ok">записано</span>':'<span class="pl em2">не заполнено</span>';
    var show=p.day.has||p.draft,tc=typeChanged(p)||(p.dwt&&!p.day.has);
    var tp='<button class="b tp'+(tc?' on':'')+'" data-wt="'+esc(p.id)+'"'+(ed&&!BUSY?'':' disabled')+' title="Тип дня в VMA (Sea/Port). Нажмите — сменить у этого человека">'+(typeChanged(p)?wtName(p.day.type)+' → ':'')+wtName(wtOf(p))+'</button> ';
    stt=tp+stt;
    return '<tr class="'+(p.sel?'sel':'')+'">'+ck+nm+'<td>'+g+'</td><td class="r">'+(show?num(s.work):'—')+'</td><td class="r'+(show&&s.rest<10?' red':'')+'">'+(show?num(s.rest):'—')+'</td>'+
      '<td class="r'+(show&&s.rest7!=null&&s.rest7<77?' red':'')+'">'+(!show||s.rest7==null?'—':num(s.rest7))+'</td><td class="r">'+(s.month==null?'—':num(s.month))+'</td>'+(S.cmc?'<td>'+rowCm(p,ed&&show)+'</td>':'')+'<td>'+stt+'</td></tr>';
  }).join('');
  $('[data-b]').innerHTML=fl+'<table><thead><tr><th></th><th>Ранг · имя</th><th><div class="hr">'+hr+'</div></th><th>Работа</th><th>Отдых 24 ч</th><th>Отдых 7 дн</th><th>Месяц</th>'+(S.cmc?'<th>Комментарий</th>':'')+'<th>В VMA</th></tr></thead><tbody>'+
    (rows||'<tr><td colspan="'+(S.cmc?9:8)+'" style="padding:16px;color:#4A5868">Никого по этому фильтру.</td></tr>')+'</tbody></table>'+
    '<div class="lg">'+CODES.map(function(k){return '<span><i style="background:'+COL[k]+'"></i>'+NAME[k]+'</span>';}).join('')+
    '<span>Бледная строка — день в VMA не заполнен (что VMA подставит). Оранжевая рамка — черновик, в VMA ещё не записан.</span>'+
    '<span>Замечания — как проверяет VMA: в каждых 24 ч (со вчерашним днём) отдых ≥ 10 ч, 10 ч в ≤ 2 периода, один ≥ 6 ч, между отдыхами ≤ 14 ч; 7 дней ≥ 77 ч. Окончательно решает проверка VMA перед записью.</span></div>';
  if(DLG)renderDlg();else if(CM)renderCm();
  if(HV!=null)hvApply();
}

async function load(){
  STOP++;BUSY=true;DATA=null;UNDO=[];AUNDO=[];DLG=false;ONLY=null;CM=false;ADM=ONLYADM;ADLG=false;$('[data-d]').innerHTML='';render();
  try{
    say('Читаю список экипажа за '+nice(DAY)+'…');
    var people=await readRoster(DAY),asked=DAY;
    /* the PC clock can be a day ahead of VMA (VMA is on GMT; 21.12 21:35 ship time was already 22.12): on the first
       opening go back up to 2 days to the last day VMA has a crew list for (templates do not depend on the day at all) */
    for(var back=1;!people.length&&FIRST&&back<=2;back++){DAY=addDays(asked,-back);render();say('За '+nice(asked)+' в VMA никого — читаю '+nice(DAY)+'…');people=await readRoster(DAY);}
    if(!people.length){DAY=asked;throw new Error('В списке VMA за '+nice(DAY)+' никого нет');}
    FIRST=false;
    var dr=loadDrafts()[DAY]||{};
    DATA={day:DAY,people:people};render();
    var done=0,t0=Date.now(),yd=addDays(DAY,-1);
    var full=await pool(people,async function(p){
      try{p.day=await readDay(p.id,DAY);dcPut(p.id,DAY,p.day.type||S.mode,p.day);}catch(e){p.err=e.message;}
      try{if(!p.err&&!ONLYADM)p.prevDay=await readDayC(p.id,yd,p.day.type||S.mode);}catch(e){p.prevErr=e.message;}
      if(p.day&&dr[p.id]&&editable(p)){if(dr[p.id].h&&dr[p.id].h.length===48)setDraft(p,dr[p.id].h);if(dr[p.id].t==='s'||dr[p.id].t==='p')p.dwt=dr[p.id].t;if(typeof dr[p.id].c==='string'&&(p.day.has||p.draft))p.cmd=dr[p.id].c;}
      done++;say('Читаю часы (день и вчера): '+done+' из '+people.length+'…');render();
    },3);
    FRESH=false;
    if(!full)return;
    var bad=people.filter(function(p){return p.err;}).length,empty=people.filter(function(p){return p.day&&!p.day.has;}).length,pe=people.filter(function(p){return p.prevErr;}).length,cp=people.filter(function(p){return p.prevDay&&p.prevDay.copy;}).length,nd=people.filter(changed).length;
    say(nice(DAY)+': '+people.length+' чел., не заполнено '+empty+(nd?', черновик у '+nd:'')+(bad?', ошибок чтения '+bad+' (↻ — прочитать снова)':'')+(pe?', вчерашний день не прочитан у '+pe:'')+(cp?', вчера из копии у '+cp+' (↻ — всё заново)':'')+' · '+Math.round((Date.now()-t0)/1000)+' с',!!bad);
  }catch(e){say(e.message,true);}
  BUSY=false;render();
  if(CMAUTO){CMAUTO=false;if(DATA&&!ADM)cmOpen();}
  if(ONLYADM&&DATA&&!BUSY){ADM=true;if([0,1,2].indexOf(TOOL.code)<0)TOOL.code=1;render();aLoadAll(AM);}
}
async function week(){
  if(!DATA||BUSY)return;BUSY=true;render();var my=STOP;
  var jobs=[];DATA.people.forEach(function(p){if(p.err)return;p.prev=[p.prevDay?p.prevDay.h.filter(function(v){return v===0;}).length/2:null,null,null,null,null,null];for(var i=p.prevDay?2:1;i<=6;i++)jobs.push([p,i]);});
  var done=0,fail=0;
  await pool(jobs,async function(j){
    try{var d=await readDay(j[0].id,addDays(DAY,-j[1]),j[0].day.type||S.mode);j[0].prev[j[1]-1]=d.h.filter(function(v){return v===0;}).length/2;}catch(e){fail++;}
    done++;if(done%6===0||done===jobs.length){say('Читаю прошлые дни: '+done+' из '+jobs.length+'…');render();}
  },3);
  if(my!==STOP)return;
  BUSY=false;say('Отдых за 7 дней посчитан'+(fail?' (не прочитано дней: '+fail+')':''),!!fail);render();
}

/* ---------- filling ---------- */
/* department by VMA rank: galley (C/S, cook, MSM, CAT…), engine (C/E, x/E, TME, ETO, Gas Eng, ASE/OLR, EWR/WPR, FTR…), the rest — deck */
function dept(p){
  var r=String(p.rank||'').toUpperCase();
  if(/C\/S|COOK|\bCK\b|MSM|\bCAT\b|STW|STEWARD|MESS|GALLEY/.test(r))return 'gal';
  if(/C\/E|\b\d\/E\b|\bTME\b|\bETO\b|GAS ?ENG|\bENG|\bASE\b|OLR|OILER|\bEWR\b|WPR|WIPER|\bFTR\b|FITTER|ELECTR|E\/C|\bMOTORM/.test(r))return 'eng';
  return 'deck';
}
var DEPTS=[['deck','Палуба'],['eng','Машина'],['gal','Камбуз']];
function shown(p){return !!S.dept[dept(p)];}
function targets(){return DATA?DATA.people.filter(function(p){return p.sel&&shown(p)&&rowEd(p);}):[];}
function apply(fn,what){
  var T=targets();if(!T.length){say('Сначала отметьте людей (1. Кому)',true);return;}
  pushUndo();var n=0,skip=0;
  T.forEach(function(p){var h=fn(p);if(h){rowSet(p,h);n++;}else skip++;});
  keep();say(what+': '+n+' чел.'+(skip?', пропущено '+skip:'')+'. Черновик сохранён — в VMA ещё не записано.');render();
}
function paintCell(p,i){var h=rowCur(p).slice();if(h[i]===TOOL.code)return;h[i]=TOOL.code;rowSet(p,h);}
R.addEventListener('mousedown',function(e){
  var c=e.target.closest('.g.ed i');if(!c||BUSY)return;
  e.preventDefault();
  var p=DATA.people.find(function(x){return x.id===c.parentNode.dataset.g;});if(!p)return;
  pushUndo();PAINT={list:p.sel?targets():[p]};
  var i=+c.dataset.i;PAINT.list.forEach(function(x){paintCell(x,i);});render();
});
R.addEventListener('mouseover',function(e){
  if(!PAINT)return;var c=e.target.closest('.g.ed i');if(!c)return;
  var i=+c.dataset.i;PAINT.list.forEach(function(x){paintCell(x,i);});render();
});
document.addEventListener('mouseup',function(){if(PAINT){PAINT=null;keep();render();}});
/* hover over a cell: its half hour lights up in the hour scale (e.g. «15:30») and in every row */
var HV=null;
function hvApply(){
  R.querySelectorAll('.g i.hv').forEach(function(x){x.classList.remove('hv');});
  R.querySelectorAll('.hr span.on').forEach(function(x){x.classList.remove('on');x.textContent=x.dataset.h;});
  if(HV==null)return;
  R.querySelectorAll('.g i[data-i="'+HV+'"]').forEach(function(x){x.classList.add('hv');});
  R.querySelectorAll('.hr span[data-h="'+pad(Math.floor(HV/2))+'"]').forEach(function(x){x.classList.add('on');x.textContent=slot(HV);});
}
R.addEventListener('mouseover',function(e){
  var c=e.target.closest('.g i'),i=c?+c.dataset.i:null;
  if(!c&&e.target.closest('.hr'))return;
  if(i!==HV){HV=i;hvApply();}
});
R.addEventListener('mouseleave',function(){if(HV!=null){HV=null;hvApply();}});

/* VMA fills a day from the schedule only while the day is empty (Sea/Port → postWorkType); after CLEAR on a day
   already written it does not. So the schedule is read directly, as VMA Lover does: wrktme/work_schedule?msid=&work_type=
   (same page fields, grid of 0/1/2). Fallback: an empty later day of the same person (drills/UMS of that day removed). */
async function schedOf(p,wt){
  p.sched=p.sched||{};if(p.sched[wt])return p.sched[wt].slice();
  if(!p.day.has){
    if(p.day.type===wt)return p.day.h.slice();
    var e=await readDay(p.id,DAY,wt);if(!e.has){p.sched[wt]=e.h;return e.h.slice();}
  }
  try{
    var doc=await get('work_schedule?msid='+encodeURIComponent(p.day.msid)+'&work_type='+wt);
    var src=[].map.call(doc.scripts,function(s){return s.textContent;}).join('\n'),h=new Array(48),m,re=/workhour\[(\d+)\]\s*=\s*(\d+)\s*;/g;
    while((m=re.exec(src))){var n=+m[1];if(n>=0&&n<48)h[n]=+m[2];}
    var mid=doc.getElementById('marinerid');
    if((!mid||!mid.value||mid.value===String(p.id))&&h.every(function(v){return v===0||v===1||v===2;})){p.sched[wt]=h;return h.slice();}
  }catch(e){}
  var max=p.day.max||addDays(DAY,1);
  for(var d=addDays(DAY,1),k=0;d<=max&&k<3;d=addDays(d,1),k++){
    var x=await readDay(p.id,d,wt);
    if(!x.has&&x.msid===p.day.msid){var y=x.h.map(function(v){return v===4||v===8?0:v;});p.sched[wt]=y;return y.slice();}
  }
  return null;
}
/* wt — whose schedule (s/p); setT — also set the day type to wt; otherwise each person keeps his Sea/Port */
async function schedule(wt,setT){
  var T=targets();if(!T.length){say('Сначала отметьте людей (1. Кому)',true);return;}
  BUSY=true;render();var got={},n=0;
  await pool(T,async function(p){try{got[p.id]=await schedOf(p,wt);}catch(e){got[p.id]=null;}n++;say('Беру расписание VMA ('+wtName(wt)+'): '+n+' из '+T.length+'…');},3);
  BUSY=false;
  var miss=T.filter(function(p){return !got[p.id];}).map(function(p){return p.rank;});
  apply(function(p){return got[p.id];},(wt==='p'?'Как в порту':'Как в море')+(setT?' + тип '+wtName(wt):' (тип дня Sea/Port не менялся)')+(miss.length?' (нет расписания: '+miss.join(', ')+')':''));
  if(setT){T.forEach(function(p){if(got[p.id])p.dwt=wt===keepType(p)&&p.day.has?null:wt;});storeDrafts();render();}
}

/* ---------- check → save → read back ---------- */
function needs(p){
  var s=stats(p),r=p.chk||{};
  var miss=[];
  if(!r.done)miss.push(r.err?'проверка не прошла':'нет проверки VMA');
  if(r.viol){if(!normC(p.cm))miss.push('комментарий');if(!p.consent)miss.push('галочка «компенсирующий отдых»');}
  if(s.hol&&!/holiday/i.test(p.cm||''))miss.push('в комментарии «Holiday OT: …»');
  if(s.ot&&!p.otok)miss.push('подтвердить overtime');
  return miss;
}
function list(){return DATA?DATA.people.filter(function(p){return (ONLY?ONLY[p.id]&&(changed(p)||p.res):changed(p))||(p.res&&p.dlg);}):[];}
function renderDlg(){
  var L=list(),busy=BUSY;
  var rows=L.map(function(p){
    var s=stats(p),r=p.chk||{},miss=needs(p),st;
    if(p.res&&p.res.ok)st='<span class="pl ok">✓ записано и сверено</span>';
    else if(p.res&&p.res.bad)st='<span class="pl er">✗ '+esc(p.res.bad)+'</span>';
    else if(p.res&&p.res.busy)st='<span class="pl ch">'+esc(p.res.busy)+'</span>';
    else st=miss.length?'<span class="pl em2">нужно: '+esc(miss.join(', '))+'</span>':'<span class="pl ok">готово к записи</span>';
    var vm=r.err?'<span class="red">'+esc(r.err)+'</span>':!r.done?'<span style="color:#4A5868">…</span>':r.viol?'<div class="vl">'+esc(r.lines.join(' · ')||'нарушение MLC')+'</div>':'<span class="pl ok">без нарушений</span>';
    var done=p.res&&p.res.ok;
    var f='<textarea data-cm="'+esc(p.id)+'" placeholder="'+(r.viol||s.hol?'Комментарий для VMA (обязателен)':'Комментарий (не обязателен)')+'"'+(done||busy?' disabled':'')+'>'+esc(p.cm||'')+'</textarea>';
    if(r.viol)f+='<label><input type="checkbox" data-cs="'+esc(p.id)+'"'+(p.consent?' checked':'')+(done||busy?' disabled':'')+'> I consent that I have received compensatory rest hours</label>';
    if(s.ot)f+='<label><input type="checkbox" data-ot="'+esc(p.id)+'"'+(p.otok?' checked':'')+(done||busy?' disabled':'')+'> Overtime за месяц '+num(s.month)+' ч — проверено'+(s.month>p.day.lim.mid?', подпись dept head и master':'')+'</label>';
    return '<tr><td><b>'+esc(p.rank)+'</b> '+esc(p.name)+'<div style="font-size:12px;color:#4A5868">работа '+num(s.work)+' ч · отдых '+num(s.rest)+' ч · <b>'+wtName(wtOf(p))+'</b>'+(typeChanged(p)?' (было '+wtName(p.day.type)+')':'')+(p.day.has?' · было записано':'')+'</div></td><td>'+vm+'</td><td>'+f+'</td><td>'+st+'</td></tr>';
  }).join('');
  var ready=L.filter(function(p){return !(p.res&&p.res.ok)&&!needs(p).length;}).length,bad=L.filter(function(p){return p.res&&p.res.bad;}).length;
  $('[data-d]').innerHTML='<div class="dlg"><div><h3>Проверка перед записью — '+nice(DAY)+'</h3>'+
    '<div style="color:#4A5868;font-size:13px">VMA проверила каждого (action=check, ничего не записано). Запишутся только «готово к записи»; уже записанные без изменений не трогаем. После записи каждый день перечитывается: ✓ — только если клетки и комментарий совпали.</div>'+
    '<table style="width:100%"><thead><tr><th>Кто</th><th>Проверка VMA</th><th>Комментарий / подтверждения</th><th>Статус</th></tr></thead><tbody>'+(rows||'<tr><td colspan="4">Нет изменений.</td></tr>')+'</tbody></table>'+
    '<div class="ft"><button class="b go" data-a="write"'+(busy||!ready?' disabled':'')+'>Записать в VMA ('+ready+')</button>'+
    '<button class="b" data-a="retry"'+(busy||!bad?' disabled':'')+'>Повторить для ✗ ('+bad+')</button>'+
    '<button class="b" data-a="recheck"'+(busy?' disabled':'')+'>Проверить снова</button>'+
    '<button class="b" data-a="dlgclose" style="margin-left:auto"'+(busy?' disabled':'')+'>Закрыть</button></div></div></div>';
}
function vars(p,action){
  return {hours:cur(p).join(','),action:action,type:'entry',date_entry:DAY,work_type:wtOf(p),comment:p.cm||'',
    marinerid:p.id,msid:p.day.msid,vslid:p.day.vslid,hasMLCViolations:String(!!(p.chk&&p.chk.viol)),rndval:String(Date.now())};
}
async function checkOne(p){
  p.chk={};
  try{var r=await post(vars(p,'check'));p.chk={done:true,viol:r.viol,lines:r.lines};}catch(e){p.chk={err:e.message};}
}
async function openCheck(only){
  var L=only||DATA.people.filter(changed);if(!L.length)return;
  ONLY=null;if(only){ONLY={};only.forEach(function(p){ONLY[p.id]=1;});}
  L.forEach(function(p){p.dlg=true;p.res=null;if(p.cmd!=null)p.cm=p.cmd;else if(p.cm==null)p.cm=p.day.has?p.day.comment:'';});
  DLG=true;BUSY=true;render();
  var n=0;await pool(L,async function(p){await checkOne(p);n++;say('Проверка VMA: '+n+' из '+L.length+'…');render();},2);
  BUSY=false;say('Проверено '+L.length+'. Заполните, что просит VMA, и нажмите «Записать в VMA».');render();
}
function match(p,d){return d.has&&same(d.h,p.want)&&normC(d.comment)===normC(p.cm)&&(!d.type||!p.wantT||d.type===p.wantT);}
async function verify(p){
  var d=await readDay(p.id,DAY,p.wantT||wtOf(p));dcPut(p.id,DAY,p.wantT||wtOf(p),d);
  if(match(p,d)){p.day=d;p.draft=null;p.dwt=null;p.cmd=null;p.res={ok:true};return true;}
  return d;
}
async function writeOne(p){
  p.want=cur(p).slice();p.wantT=wtOf(p);p.res={busy:'записываю…'};render();
  var sent=null;
  try{await post(vars(p,'save'));}catch(e){sent=e.message;}
  p.res={busy:'перечитываю…'};render();
  try{
    var d=await verify(p);
    if(d!==true)p.res={bad:sent?('VMA: '+sent+'; в VMA не то, что отправили'):'в VMA не то, что отправили — откройте день в VMA'};
  }catch(e){p.res={bad:'не удалось перечитать ('+e.message+') — состояние неизвестно, нажмите «Повторить для ✗»'};}
}
async function writeAll(retry){
  var L=list().filter(function(p){return retry?(p.res&&p.res.bad):(!(p.res&&p.res.ok)&&!needs(p).length);});
  if(!L.length)return;BUSY=true;render();var ok=0,n=0;
  for(var i=0;i<L.length;i++){
    var p=L[i];n++;say((retry?'Повтор: ':'Запись: ')+n+' из '+L.length+' — '+p.rank+' '+p.name);
    if(retry){
      /* never repeat a save blindly: read the day first */
      p.want=p.want||cur(p).slice();p.wantT=p.wantT||wtOf(p);
      try{if((await verify(p))===true){ok++;render();continue;}}catch(e){p.res={bad:'не удалось перечитать ('+e.message+')'};render();continue;}
      await checkOne(p);
      if(needs(p).length){p.res={bad:'VMA просит: '+needs(p).join(', ')};render();continue;}
    }
    await writeOne(p);if(p.res&&p.res.ok)ok++;render();
  }
  storeDrafts();BUSY=false;
  var bad=list().filter(function(p){return p.res&&p.res.bad;}).length;
  say('Записано и сверено: '+ok+' из '+L.length+(bad?'. ✗ '+bad+' — «Повторить для ✗» сначала перечитает день, вслепую не пишет':''),!!bad);render();
}


/* ---------- comments for drills (02.01.2027) ----------
   Drill table (Drill Timings xls) is pasted once: column «ENTRY TO BE MADE IN COMMENTS BOX» gives the exact comment line
   (e.g. «1500-1530 TS»), the date column carries down (merged cells), «All crew» and «Debriefed on dd/mm/yyyy hh:mm-hh:mm»
   are noted. Kept in localStorage 'wrcm1'. Nothing extra is read from VMA: the orange cells (Drills/SCM) of the day already
   shown are matched to the table of that date. An entry counts when ≥ half of its time is orange; orange left over is a
   debriefing: «hhmm-hhmm Debrief» with the orange time. Lines already in the comment (same time) are not added twice.
   Writing goes through the usual check → save → read back, only for the people ticked here. */
var CMK='wrcm1';
function cmAll(){try{return JSON.parse(localStorage.getItem(CMK)||'{}')||{};}catch(e){return {};}}
function cmDays(){return cmAll().days||{};}
function hm(m){return pad(Math.floor(m/60))+pad(m%60);}
function tsv(s){
  var rows=[],row=[],f='',q=false;s=String(s||'');
  for(var i=0;i<s.length;i++){var c=s[i];
    if(q){if(c==='"'){if(s[i+1]==='"'){f+='"';i++;}else q=false;}else f+=c;}
    else if(c==='"'&&f==='')q=true;
    else if(c==='\t'){row.push(f);f='';}
    else if(c==='\n'){row.push(f);rows.push(row);row=[];f='';}
    else if(c!=='\r')f+=c;}
  row.push(f);rows.push(row);return rows;
}
var MON={jan:1,feb:2,mar:3,apr:4,may:5,jun:6,jul:7,aug:8,sep:9,oct:10,nov:11,dec:12};
function cellDate(v){
  v=clean(v);var m,d,mo,y;
  if((m=v.match(/^(\d{1,2})[.\/-](\d{1,2})[.\/-](\d{2,4})$/))){d=+m[1];mo=+m[2];y=+m[3];}
  else if((m=v.match(/^(\d{1,2})[-\s]([A-Za-z]{3})[a-z]*[-\s,]+(\d{2,4})$/))&&MON[m[2].toLowerCase()]){d=+m[1];mo=MON[m[2].toLowerCase()];y=+m[3];}
  else if((m=v.match(/^(\d{4})-(\d{2})-(\d{2})$/))){y=+m[1];mo=+m[2];d=+m[3];}
  else if((m=v.match(/^(4\d{4})(?:[.,]0+)?$/))){var x=new Date(1899,11,30+(+m[1]));return ymd(x);}
  else return null;
  if(y<100)y+=2000;if(mo<1||mo>12||d<1||d>31||y<2020||y>2100)return null;
  return ''+y+pad(mo)+pad(d);
}
var TRX=/^(\d{2})[:.]?(\d{2})\s*-\s*(\d{2})[:.]?(\d{2})(?!\d)/;
function toMin(a,b){return +a*60+(+b);}
function cmParse(text){
  var out={},day=null,last=null,skip=0,n=0;
  tsv(text).forEach(function(row){
    var ei=-1;
    for(var i=0;i<row.length;i++){var c=clean(row[i]);if(!c)continue;
      if(ei<0&&!/^debrief/i.test(c)&&TRX.test(c)){ei=i;break;}}
    for(var j=0;j<(ei<0?row.length:ei);j++){var dd=cellDate(row[j]);if(dd){day=dd;break;}}
    if(ei>=0){
      var c2=clean(row[ei]),m=c2.match(TRX),a=toMin(m[1],m[2]),b=toMin(m[3],m[4]);
      if(b<=a)b=1440;
      if(!day||a>=1440||(+m[2])>59||(+m[4])>59){skip++;return;}
      last={a:a,b:Math.min(b,1440),t:c2,all:false,db:[],who:''};(out[day]=out[day]||[]).push(last);n++;
    }
    if(!last)return;
    row.forEach(function(c){
      c=String(c||'');if(/all\s*crew/i.test(c))last.all=true;
      var re=/debrief\w*\s+on\s+[\d\/.\-]+\s+(\d{1,2})[:.]?(\d{2})\s*-\s*(\d{1,2})[:.]?(\d{2})/gi,x;
      while((x=re.exec(c)))last.db.push([toMin(x[1],x[2]),toMin(x[3],x[4])]);
      if(/debrief/i.test(c))last.who+=' '+clean(c);
    });
  });
  return {days:out,n:n,skip:skip};
}
function cmSave(){
  var ta=R.querySelector('[data-cmtext]'),r=cmParse(ta?ta.value:''),k=Object.keys(r.days).sort();
  if(!k.length){say('В вставленном не нашёл ни одной строки «время + запись» с датой. Скопируйте лист целиком (Ctrl+A, Ctrl+C) и вставьте сюда',true);return;}
  var all=cmAll(),d=all.days||{};k.forEach(function(x){d[x]=r.days[x];});
  var lim=addDays(ymd(new Date()),-400);Object.keys(d).forEach(function(x){if(x<lim)delete d[x];});
  try{localStorage.setItem(CMK,JSON.stringify({days:d,at:Date.now()}));}catch(e){say('Не удалось сохранить таблицу: '+e.message,true);return;}
  CMPASTE=false;cmBuild();
  say('Таблица учений: '+k.length+' дн. ('+nice(k[0])+' – '+nice(k[k.length-1])+'), записей '+r.n+(r.skip?', без даты пропущено '+r.skip:'')+'. Хранится на этом ПК.');render();
}
function cmNav(dir){
  var k=Object.keys(cmDays()).sort();
  if(dir>0){for(var i=0;i<k.length;i++)if(k[i]>DAY)return k[i];}
  else{for(var j=k.length-1;j>=0;j--)if(k[j]<DAY)return k[j];}
  return null;
}
function orMin(h,a,b){var m=0;for(var i=Math.floor(a/30);i<48&&i*30<b;i++)if(h[i]===8)m+=Math.max(0,Math.min(b,i*30+30)-Math.max(a,i*30));return m;}
/* lines for one person: [{a, t, db, far}] */
function cmLines(h,E){
  if(h.indexOf(8)<0)return null;
  var inc=E.filter(function(e){return orMin(h,e.a,e.b)*2>=(e.b-e.a);}),cov={};
  inc.forEach(function(e){for(var i=Math.floor(e.a/30);i<48&&i*30<e.b;i++)cov[i]=1;});
  var L=inc.map(function(e){return {a:e.a,t:e.t};}),i=0;
  while(i<48){
    if(h[i]===8&&!cov[i]){var s=i;while(i<48&&h[i]===8&&!cov[i])i++;
      var a=s*30,b=i*30,far=!E.some(function(e){return e.db.some(function(d){return d[0]<b&&d[1]>a;});});
      L.push({a:a,t:hm(a)+'-'+hm(b)+' Debrief',tm:hm(a)+'-'+hm(b),db:true,far:far});}
    else i++;
  }
  L.sort(function(x,y){return x.a-y.a;});return L;
}
function lineKey(l){var m=clean(l).match(TRX);return m?m[1]+m[2]+'-'+m[3]+m[4]:clean(l).toUpperCase();}
/* base comment + lines not yet there (same time = already there) */
function cmMerge(base,lines){
  var have={};normC(base).split('\n').forEach(function(l){if(l)have[lineKey(l)]=1;});
  var add=lines.filter(function(l){var k=lineKey(l);if(have[k])return false;have[k]=1;return true;});
  return {add:add,txt:normC(base)?normC(base)+(add.length?'\n'+add.join('\n'):''):add.join('\n')};
}
/* debriefing only for people named in the «briefing for crew who didn't attend» column of that date:
   a name word of ≥ 4 letters from VMA (surname or first name) found as a whole word there */
var NOTNAME={DEBRIEF:1,DEBRIEFED:1,CREW:1,BRIDGE:1,TEAM:1,ENGINEER:1,CHIEF:1,OFFICER:1,OFFICERS:1};
function named(p,E){
  var txt=' '+E.map(function(e){return e.who||'';}).join(' ').toUpperCase().replace(/[^A-Z\u00C0-\u024F]+/g,' ')+' ';
  return String(p.name||'').toUpperCase().replace(/[^A-Z\u00C0-\u024F]+/g,' ').split(' ').some(function(w){return w.length>=4&&!NOTNAME[w]&&txt.indexOf(' '+w+' ')>=0;});
}
function baseC(p){return p.cmd!=null?p.cmd:(p.day&&p.day.has?p.day.comment:'');}
function cmBuild(){
  var E=cmDays()[DAY]||[];CMR=[];
  DATA.people.forEach(function(p){
    if(!shown(p)||!p.day||p.err||(!p.day.has&&!p.draft))return;
    var L=cmLines(cur(p),E);if(!L)return;
    var nm=named(p,E),unk=[];
    if(!nm&&E.length)L=L.filter(function(l){if(l.db){unk.push(l.tm);return false;}return true;});
    var grp=!E.length?'none':L.some(function(l){return l.db;})?'db':L.length?'sch':'unk';
    var lines=grp==='none'?L.map(function(l){return l.tm;}):L.map(function(l){return l.t;});
    var mg=cmMerge(baseC(p),lines);
    var ed=editable(p);
    CMR.push({p:p,grp:grp,unk:unk,add:mg.add,txt:mg.txt,on:ed&&grp!=='none'&&grp!=='unk'&&mg.add.length>0,ed:false,far:L.some(function(l){return l.far;}),ro:!ed,
      orange:L.map(function(l){return l.tm||lineKey(l.t);}).concat(unk).join(', ')});
  });
  var W=[];E.forEach(function(e){if(!e.all)return;
    var miss=DATA.people.filter(function(p){return shown(p)&&p.day&&!p.err&&(p.day.has||p.draft)&&!orMin(cur(p),e.a,e.b);});
    if(miss.length)W.push(e.t+' (All crew): нет оранжевого у '+miss.map(function(p){return p.rank+' '+p.name;}).join(', '));});
  CMR.warn=W;
}
function cmOpen(){if(!DATA||BUSY)return;CM=true;if(!Object.keys(cmDays()).length)CMPASTE=true;cmBuild();render();}
function cmPick(){return CMR.filter(function(r){return r.on&&!r.ro&&normC(r.txt)!==normC(r.p.day.has?r.p.day.comment:'');});}
function cmGoLabel(){return 'Проставить отмеченным ('+cmPick().length+')';}
async function cmGo(){
  var L=cmPick();if(!L.length){say('Отметьте, кому проставить',true);return;}
  var P=L.map(function(r){r.p.cmd=normC(r.txt);r.p.cm=r.p.cmd;return r.p;}).filter(changed);
  storeDrafts();CM=false;CMPASTE=false;$('[data-d]').innerHTML='';
  if(!P.length){say('Комментарии уже такие — записывать нечего');render();return;}
  DLG=true;await openCheck(P);
  if(!DLG)return;
  var ready=list().filter(function(p){return !(p.res&&p.res.ok)&&!needs(p).length;}).length;
  if(ready)await writeAll(false);
  var left=list().filter(function(p){return !(p.res&&p.res.ok);}).length;
  if(left)say('Записано не всем: у '+left+' VMA просит подтверждение или была ошибка — смотрите в окне',true);
}
function renderCm(){
  var E=cmDays()[DAY]||[],k=Object.keys(cmDays()).sort(),pv=cmNav(-1),nx=cmNav(1);
  var G={sch:'По расписанию',db:'Debriefing (имя есть в таблице в колонке debrief)',unk:'Оранжевое вне расписания, в debrief имени нет — проверьте часы',none:'Дня нет в таблице — впишите сами'};
  var sec=['sch','db','unk','none'].map(function(g){
    var rs=CMR.filter(function(r){return r.grp===g;});if(!rs.length)return '';
    return '<tr><td colspan="4" style="background:#F4F6F8"><b>'+G[g]+' — '+rs.length+'</b></td></tr>'+rs.map(function(r){
      var p=r.p,note=[];
      if(r.ro)note.push('день закрыт в VMA');
      if(!r.add.length&&g!=='unk')note.push('уже есть');
      if(p.draft)note.push('есть черновик часов — запишутся и часы');
      if(g==='db'&&r.far)note.push('в таблице debrief в другое время');
      if(r.unk.length)note.push('вне расписания '+r.unk.join(', ')+' — не вписано: в debrief этого имени нет');
      return '<tr><td><input type="checkbox" class="ck" data-cx="'+esc(p.id)+'"'+(r.on?' checked':'')+(r.ro||BUSY?' disabled':'')+'></td>'+
        '<td><b>'+esc(p.rank)+'</b> '+esc(p.name)+'<div style="font-size:12px;color:#B54708">оранжевое: '+esc(r.orange)+'</div></td>'+
        '<td><textarea data-cp="'+esc(p.id)+'" style="width:300px;height:'+(36+16*Math.min(6,r.txt.split('\n').length))+'px"'+(r.ro||BUSY?' disabled':'')+'>'+esc(r.txt)+'</textarea></td>'+
        '<td style="font-size:12px;color:#4A5868">'+(r.add.length?'<span class="pl ch">+ '+esc(r.add.join(' · '))+'</span><br>':'')+esc(note.join(' · '))+'</td></tr>';
    }).join('');
  }).join('');
  var paste=CMPASTE?'<div style="margin:8px 0;padding:10px;border:1px solid #DCE3EA;border-radius:8px;background:#F9FAFB">'+
    '<b>Таблица учений.</b> В Excel откройте лист месяца, Ctrl+A, Ctrl+C, вставьте сюда и нажмите «Сохранить». Берётся колонка «ENTRY TO BE MADE IN COMMENTS BOX» и дата. Вставить заново можно в любой момент — дни заменятся.'+
    '<textarea data-cmtext="1" style="width:100%;height:120px;margin-top:6px"></textarea><div class="ft"><button class="b go" data-a="cmsave">Сохранить таблицу</button></div></div>':'';
  $('[data-d]').innerHTML='<div class="dlg"><div><h3>Комментарии к учениям — '+nice(DAY)+'</h3>'+
    '<div style="color:#4A5868;font-size:13px">Из оранжевых клеток (Учения) этого дня и таблицы учений. VMA дополнительно не читается. Что уже написано — остаётся, новое дописывается с новой строки. Текст можно поправить.</div>'+
    '<div style="margin-top:6px;font-size:13px"><b>В таблице на '+nice(DAY)+':</b> '+(E.length?esc(E.map(function(e){return e.t+(e.all?' (All crew)':'');}).join(' · ')):'<span class="red">нет записей</span>')+
    ' <span style="color:#4A5868">· в таблице '+k.length+' дн.</span> <button class="b" data-a="cmp" style="height:26px">'+(CMPASTE?'Скрыть':'Вставить таблицу')+'</button></div>'+paste+
    (CMR.warn&&CMR.warn.length?'<div class="vl" style="max-width:none;margin-top:6px">'+CMR.warn.map(esc).join('<br>')+'</div>':'')+
    '<table style="width:100%"><tbody>'+(sec||'<tr><td style="padding:14px;color:#4A5868">Ни у кого нет оранжевых клеток в этот день.</td></tr>')+'</tbody></table>'+
    '<div class="ft"><button class="b go" data-a="cmgo"'+(BUSY?' disabled':'')+'>'+cmGoLabel()+'</button>'+
    '<button class="b" data-a="cmprev"'+(pv&&!BUSY?'':' disabled')+'>‹ '+(pv?nice(pv).slice(0,5):'')+' день учений</button>'+
    '<button class="b" data-a="cmnext"'+(nx&&!BUSY?'':' disabled')+'>день учений '+(nx?nice(nx).slice(0,5):'')+' ›</button>'+
    '<span style="font-size:12px;color:#4A5868">«Проставить»: VMA проверяет и записывает только отмеченных, потом день перечитывается ✓/✗</span>'+
    '<button class="b" data-a="cmclose" style="margin-left:auto">Закрыть</button></div></div></div>';
}
/* comment of a row, from the day already read (or the draft): editable right in the table */
function rowCm(p,ed){
  var v=baseC(p)||'',n=Math.min(5,Math.max(1,normC(v).split('\n').length)),was=p.day.has?normC(p.day.comment):'';
  return '<textarea class="rc'+(cmChanged(p)?' dr':'')+'" data-rc="'+esc(p.id)+'" rows="'+n+'"'+(ed&&!BUSY?'':' disabled')+(cmChanged(p)?' title="В VMA сейчас: '+esc(was||'пусто')+'"':'')+' placeholder="—">'+esc(v)+'</textarea>';
}
/* «Комментарий отмеченным»: typed text to all ticked; empty field — the drill table lines by each one's orange cells */
function cmSel(){
  var T=targets();if(!T.length){say('Сначала отметьте людей (1. Кому)',true);return;}
  var txt=clean(($('[data-fc]')||{}).value||''),n=0,same=0,skip=[];
  if(!txt&&!(cmDays()[DAY]||[]).length){say('Поле комментария пустое, а в таблице учений на '+nice(DAY)+' ничего нет — впишите текст или вставьте таблицу («Комментарии»)',true);return;}
  pushUndo();if(!txt)cmBuild();
  T.forEach(function(p){
    if(!p.day||(!p.day.has&&!p.draft)){skip.push(p.rank+' (день пуст)');return;}
    var t2;
    if(txt){var mg=cmMerge(baseC(p),[txt]);if(!mg.add.length){same++;return;}t2=mg.txt;}
    else{var r=CMR.find(function(x){return x.p===p;});
      if(!r){skip.push(p.rank+' (нет оранжевого)');return;}
      if(r.grp==='unk'){skip.push(p.rank+' (оранжевое вне расписания)');return;}
      if(!r.add.length){same++;return;}t2=normC(r.txt);}
    p.cmd=t2;p.cm=null;p.res=null;n++;
  });
  storeDrafts();
  say('Комментарий '+(txt?'«'+txt+'»':'из таблицы учений')+': '+n+' чел.'+(same?', уже было у '+same:'')+(skip.length?', пропущено: '+skip.join(', '):'')+'. '+(S.cmc?'Видно в колонке «Комментарий»;':'Колонка — кнопка «Комментарии в таблице»;')+' в VMA — через «Проверить и записать».',!!skip.length&&!n);
  render();
}
/* «Протянуть отмеченным» + comment: typed text, or for Drills the table entries inside the filled time */
function fillComment(T,f,t){
  var txt=clean(($('[data-fc]')||{}).value||''),lines=[];
  if(txt)lines=[txt];
  else if(TOOL.code===8){var E=cmDays()[DAY]||[];lines=E.filter(function(e){var o=Math.max(0,Math.min(e.b,t*30)-Math.max(e.a,f*30));return o*2>=(e.b-e.a);}).map(function(e){return e.t;});}
  if(!lines.length)return;
  var n=0;T.forEach(function(p){if(!p.day||(!p.day.has&&!p.draft))return;var mg=cmMerge(baseC(p),lines);if(mg.add.length){p.cmd=mg.txt;p.cm=null;n++;}});
  storeDrafts();
  if(n)say($('[data-m]').textContent+' Комментарий «'+lines.join(' / ')+'» добавлен у '+n+' — запишется через «Проверить и записать».');
  render();
}

/* ---------- Администратор: шаблоны расписаний моряков (admin в VMA) ----------
   Page: wrktme/work_schedule?msid=&work_type=s|p (#marinerid, #msid, #vslid, #work_type, workhour[0..47] = 0/1/2).
   Save (page's own handle()): POST handle_work_time.jsp hours, action=save, type=schedule, work_type, marinerid, msid, vslid — no check step.
   After each save the template is read back; ✓ only if VMA has exactly what was sent. A retry reads first, never saves blindly.
   msid of each person comes from his day page. Drafts per person and type: localStorage 'wrz1a'. Written days are not touched. */
var ADM=false,AM='s',AUNDO=[],ADLG=false,AF='all',AKEY='wrz1a';
function aLoadD(){try{return JSON.parse(localStorage.getItem(AKEY)||'{}')||{};}catch(e){return {};}}
function aStore(){
  if(!DATA)return;var all=aLoadD();
  DATA.people.forEach(function(p){var d=p.tplD||{};if(d.s||d.p)all[p.id]={s:d.s||null,p:d.p||null};else delete all[p.id];});
  try{localStorage.setItem(AKEY,JSON.stringify(all));}catch(e){}
}
function keep(){if(ADM)aStore();else storeDrafts();}
function aCur(p){return (p.tplD&&p.tplD[AM])||(p.tpl&&p.tpl[AM]&&p.tpl[AM].h)||null;}
function aEd(p){return !!(p.day&&p.day.msid&&p.tpl&&p.tpl[AM]&&p.tpl[AM].h);}
function aChanged(p,wt){return !!(p.tplD&&p.tplD[wt]&&p.tpl&&p.tpl[wt]&&p.tpl[wt].h&&!same(p.tplD[wt],p.tpl[wt].h));}
function aSet(p,h){p.tplD=p.tplD||{};p.tplD[AM]=same(h,p.tpl[AM].h)?null:h;if(p.tplR)p.tplR[AM]=null;}
function rowCur(p){return ADM?aCur(p):cur(p);}
function rowSet(p,h){if(ADM)aSet(p,h);else setDraft(p,h);}
function rowEd(p){return ADM?aEd(p):editable(p);}
async function readTpl(p,wt){
  var doc=await get('work_schedule?msid='+encodeURIComponent(p.day.msid)+'&work_type='+wt);
  var src=[].map.call(doc.scripts,function(s){return s.textContent;}).join('\n'),h=new Array(48),m,re=/workhour\[(\d+)\]\s*=\s*(\d+)\s*;/g;
  while((m=re.exec(src))){var n=+m[1];if(n>=0&&n<48)h[n]=+m[2];}
  var v=function(x){var e=doc.getElementById(x);return e?e.value:'';};
  if(v('msid')!==String(p.day.msid)||(v('marinerid')&&v('marinerid')!==String(p.id)))throw new Error('VMA вернула чужое расписание');
  var sel=doc.getElementById('work_type');if(sel&&sel.value&&sel.value!==wt)throw new Error('VMA вернула '+wtName(sel.value)+' вместо '+wtName(wt));
  var none=false;
  for(var i=0;i<48;i++){if(h[i]==null){h[i]=0;none=true;}else if(h[i]!==0&&h[i]!==1&&h[i]!==2)throw new Error('в шаблоне неизвестный код '+h[i]);}
  if(h.every(function(x){return x===0;}))none=true;
  return {h:h,none:none};
}
async function aLoadAll(wt){
  if(!DATA)return;var my=STOP,dr=aLoadD();
  /* this type for everyone; the other type only where a saved draft of it waits (so «Записать» counts it) */
  var J=[];DATA.people.forEach(function(p){if(!p.day||!p.day.msid)return;['s','p'].forEach(function(x){
    if(p.tpl&&p.tpl[x]&&p.tpl[x].h)return;if(x===wt||(dr[p.id]&&dr[p.id][x]))J.push([p,x]);});});
  if(!J.length){aSay();render();return;}
  BUSY=true;render();var n=0;
  await pool(J,async function(j){
    var p=j[0],x=j[1];p.tpl=p.tpl||{};
    try{p.tpl[x]=await readTpl(p,x);var d=dr[p.id];if(d&&d[x]&&d[x].length===48&&!same(d[x],p.tpl[x].h)){p.tplD=p.tplD||{};p.tplD[x]=d[x];}}
    catch(e){p.tpl[x]={err:e.message};}
    n++;say('Читаю шаблоны: '+n+' из '+J.length+'…');render();
  },3);
  if(my!==STOP)return;BUSY=false;aSay();render();
}
function aSay(){
  var P=DATA.people,t=function(p){return p.tpl&&p.tpl[AM];};
  var none=P.filter(function(p){return t(p)&&t(p).none;}).length,er=P.filter(function(p){return !p.day||!p.day.msid||(t(p)&&t(p).err);}).length,ch=P.filter(function(p){return aChanged(p,AM);}).length;
  say('Шаблоны '+wtName(AM)+': '+P.length+' чел., без шаблона '+none+(ch?', черновик у '+ch:'')+(er?', не прочитано '+er:'')+'. Записанные дни не меняются — новый шаблон подставят «Как в море / Как в порту».',!!er);
}
async function aCopy(){
  var other=AM==='s'?'p':'s',T=targets();if(!T.length){say('Сначала отметьте людей (1. Кому)',true);return;}
  var need=T.filter(function(p){return !(p.tpl[other]&&p.tpl[other].h);});
  if(need.length){BUSY=true;render();await pool(need,async function(p){try{p.tpl[other]=await readTpl(p,other);}catch(e){p.tpl[other]={err:e.message};}},3);BUSY=false;}
  apply(function(p){var o=p.tpl[other];return (p.tplD&&p.tplD[other])||(o&&o.h)||null;},'Шаблон '+wtName(other)+' → '+wtName(AM));
}
async function postRaw(vars){
  var body=Object.keys(vars).map(function(k){return encodeURIComponent(k)+'='+encodeURIComponent(vars[k]);}).join('&');
  var ac=new AbortController(),t=setTimeout(function(){ac.abort();},45000);
  try{
    var r=await fetch(location.origin+POST,{method:'POST',credentials:'same-origin',cache:'no-store',signal:ac.signal,headers:{'Content-Type':'application/x-www-form-urlencoded'},body:body});
    if(!r.ok)throw new Error('VMA ответила HTTP '+r.status);
    var html=decode(r,await r.arrayBuffer()),doc=new DOMParser().parseFromString('<div id="ra">'+html+'</div>','text/html');
    if(doc.querySelector('input[type="password"]'))throw new Error('VMA просит войти заново');
    var all=clean(doc.getElementById('ra').textContent);
    if(/\b(exception|session expired|login failed|sql error)\b/i.test(all))throw new Error('VMA: ошибка ('+all.slice(0,120)+')');
    return all;
  }catch(e){throw new Error(e.name==='AbortError'?'VMA не ответила за 45 с':e.message);}
  finally{clearTimeout(t);}
}
function aJobs(retry){
  var J=[];DATA.people.forEach(function(p){['s','p'].forEach(function(wt){
    if(retry?(p.tplR&&p.tplR[wt]&&p.tplR[wt].bad):aChanged(p,wt))J.push([p,wt]);});});
  return J;
}
async function aWriteOne(p,wt,retry){
  p.tplR=p.tplR||{};p.tplW=p.tplW||{};
  var want=retry&&p.tplW[wt]?p.tplW[wt]:p.tplD[wt].slice();p.tplW[wt]=want;
  if(retry){
    try{var r0=await readTpl(p,wt);if(same(r0.h,want)){p.tpl[wt]=r0;p.tplD[wt]=null;p.tplR[wt]={ok:true};if(p.sched)delete p.sched[wt];return;}}
    catch(e){p.tplR[wt]={bad:'не удалось перечитать ('+e.message+')'};return;}
  }
  p.tplR[wt]={busy:'записываю…'};render();
  var sent=null;
  try{await postRaw({hours:want.join(','),action:'save',type:'schedule',work_type:wt,marinerid:p.id,msid:p.day.msid,vslid:p.day.vslid,rndval:String(Date.now())});}catch(e){sent=e.message;}
  p.tplR[wt]={busy:'перечитываю…'};render();
  try{
    var r=await readTpl(p,wt);
    if(same(r.h,want)){p.tpl[wt]=r;p.tplD[wt]=null;p.tplR[wt]={ok:true};if(p.sched)delete p.sched[wt];}
    else p.tplR[wt]={bad:sent?('VMA: '+sent+'; в VMA не то, что отправили'):'в VMA не то, что отправили — откройте расписание в VMA'};
  }catch(e){p.tplR[wt]={bad:'не удалось перечитать ('+e.message+') — состояние неизвестно, «Повторить для ✗»'};}
}
async function aWriteAll(retry){
  var J=aJobs(retry);if(!J.length)return;BUSY=true;render();var ok=0;
  for(var i=0;i<J.length;i++){
    var p=J[i][0],wt=J[i][1];say((retry?'Повтор: ':'Запись шаблона: ')+(i+1)+' из '+J.length+' — '+p.rank+' '+p.name+' ('+wtName(wt)+')');
    await aWriteOne(p,wt,retry);if(p.tplR[wt].ok)ok++;render();
  }
  aStore();BUSY=false;var bad=aJobs(true).length;
  say('Шаблонов записано и сверено: '+ok+' из '+J.length+(bad?'. ✗ '+bad+' — «Повторить для ✗» сначала перечитает, вслепую не пишет':'')+'. Записанные дни не менялись.',!!bad);render();
}
function renderAdm(P){
  var J=aJobs(false),bad=aJobs(true).length;
  $('[data-a=awrite]').textContent='Записать шаблоны ('+J.length+')…';$('[data-a=awrite]').disabled=BUSY||!J.length;
  $('[data-a=aretry]').disabled=BUSY||!bad;$('[data-a=aundo]').disabled=BUSY||!AUNDO.length;
  $('[data-a=amS]').className='b'+(AM==='s'?' on':'');$('[data-a=amP]').className='b'+(AM==='p'?' on':'');
  $('[data-a=acopy]').textContent=(AM==='s'?'Port → Sea':'Sea → Port');
  $('[data-a=aday]').textContent='Взять часы дня '+nice(DAY).slice(0,5);
  $('[data-al]').innerHTML='<option value="">Как у…</option>'+P.filter(function(p){var c=aCur(p);return c&&c.some(function(v){return v;});}).map(function(p){return '<option value="'+esc(p.id)+'">'+esc(p.rank+' '+p.name)+'</option>';}).join('');
  var t=function(p){return p.tpl&&p.tpl[AM];};
  var F=[['all','Все '+P.length],['none','Без шаблона '+P.filter(function(p){return t(p)&&t(p).none;}).length],['changed','Изменено '+P.filter(function(p){return aChanged(p,AM);}).length]];
  if(!F.some(function(f){return f[0]===AF;}))AF='all';
  var fl='<div class="lg" style="padding:10px 0 0"><b>Показать:</b>'+F.map(function(f){return '<button class="b'+(AF===f[0]?' on':'')+'" data-flt="'+f[0]+'">'+esc(f[1])+'</button>';}).join(' ')+'</div>';
  var hr='';for(var i=0;i<24;i++)hr+='<span data-h="'+pad(i)+'">'+pad(i)+'</span>';
  var rows=P.map(function(p){
    var T=t(p),ch=aChanged(p,AM),res=p.tplR&&p.tplR[AM];
    if(AF==='none'&&!(T&&T.none))return '';if(AF==='changed'&&!ch)return '';
    var ed=aEd(p);
    var ck='<td><input class="ck" type="checkbox" data-ck="'+esc(p.id)+'"'+(p.sel?' checked':'')+(ed?'':' disabled')+' aria-label="Отметить"></td>';
    var link=BASE+'work_schedule?msid='+encodeURIComponent(p.day&&p.day.msid||'')+'&work_type='+AM;
    var nm='<td class="nm">'+(p.day&&p.day.msid?'<a href="'+esc(link)+'" target="_blank" title="Открыть шаблон в VMA">':'')+'<b>'+esc(p.rank)+'</b> '+esc(p.name)+(p.day&&p.day.msid?'</a>':'')+'</td>';
    if(!p.day||!p.day.msid)return '<tr>'+ck+nm+'<td colspan="4"><span class="pl er">✗ '+esc(p.err||'нет данных дня — нажмите «← Часы за день» и ↻')+'</span></td></tr>';
    if(!T)return '<tr>'+ck+nm+'<td colspan="4" style="color:#4A5868">читаю…</td></tr>';
    if(T.err)return '<tr>'+ck+nm+'<td colspan="4"><span class="pl er">✗ '+esc(T.err)+'</span></td></tr>';
    var h=aCur(p),w=h.filter(function(v){return v;}).length/2;
    var g='<div class="g ed'+(ch?' dr':'')+(T.none&&!ch?' em':'')+'" data-g="'+esc(p.id)+'">'+h.map(function(v,i){return '<i data-i="'+i+'" style="background:'+COL[v]+'" title="'+slot(i)+' '+NAME[v]+'"></i>';}).join('')+'</div>';
    var st=res&&res.ok?'<span class="pl ok">✓ записано и сверено</span>':res&&res.bad?'<span class="pl er">✗ '+esc(res.bad)+'</span>':res&&res.busy?'<span class="pl ch">'+esc(res.busy)+'</span>':ch?'<span class="pl ch">изменено</span>':T.none?'<span class="pl em2">нет шаблона</span>':'<span class="pl ok">как в VMA</span>';
    var other=AM==='s'?'p':'s',oc=aChanged(p,other)?' <span class="pl ch" title="Черновик другого шаблона">'+wtName(other)+': изменено</span>':'';
    return '<tr class="'+(p.sel?'sel':'')+'">'+ck+nm+'<td>'+g+'</td><td class="r">'+num(w)+'</td><td class="r">'+num(24-w)+'</td><td>'+st+oc+'</td></tr>';
  }).join('');
  $('[data-b]').innerHTML=fl+'<table><thead><tr><th></th><th>Ранг · имя</th><th><div class="hr">'+hr+'</div></th><th>Работа</th><th>Отдых</th><th>Шаблон '+wtName(AM)+' в VMA</th></tr></thead><tbody>'+
    (rows||'<tr><td colspan="6" style="padding:16px;color:#4A5868">Никого по этому фильтру.</td></tr>')+'</tbody></table>'+
    '<div class="lg">'+[0,1,2].map(function(k){return '<span><i style="background:'+COL[k]+'"></i>'+NAME[k]+'</span>';}).join('')+
    '<span>Шаблон — это то, что VMA подставит в пустой день (Sea или Port). Оранжевая рамка — черновик, в VMA ещё не записан. Бледная строка — шаблона нет. Записанные дни не меняются.</span></div>';
  if(ADLG){
    var li=J.map(function(j){return '<li><b>'+esc(j[0].rank)+'</b> '+esc(j[0].name)+' — '+wtName(j[1])+'</li>';}).join('');
    $('[data-d]').innerHTML='<div class="dlg"><div style="max-width:640px"><h3>Записать шаблоны в VMA</h3>'+
      '<div style="font-size:14px;color:#22324A">Шаблон подставляется во все будущие пустые дни этих людей. Уже записанные дни не меняются. После записи каждый шаблон перечитывается: ✓ только если в VMA ровно то, что отправили.</div>'+
      '<ul style="margin:10px 0 0;padding-left:20px;font-size:14px;line-height:1.6">'+li+'</ul>'+
      '<div class="ft"><button class="b go" data-a="awgo">Записать ('+J.length+')</button><button class="b" data-a="awcancel" style="margin-left:auto">Отмена</button></div></div></div>';
  }
}

/* ---------- events ---------- */
R.addEventListener('click',function(e){
  var b=e.target.closest('[data-a],[data-flt],[data-s],[data-c],[data-rank],[data-wt]');if(!b||b.disabled)return;
  if(b.dataset.wt){
    var q=DATA&&DATA.people.find(function(x){return x.id===b.dataset.wt;});if(!q||!editable(q)||BUSY)return;
    pushUndo();var nt=wtOf(q)==='s'?'p':'s';q.dwt=nt===keepType(q)?null:nt;if(!q.day.has&&!q.draft)q.draft=cur(q).slice();q.res=null;
    storeDrafts();say(q.rank+' '+q.name+': тип дня '+wtName(wtOf(q))+' (черновик, часы не менялись)');render();return;
  }
  if(b.dataset.rank!=null){
    if(!DATA)return;var L=DATA.people.filter(function(p){return shown(p)&&rowEd(p)&&p.rank===b.dataset.rank;});
    var on=L.every(function(p){return p.sel;});L.forEach(function(p){p.sel=!on;});render();return;
  }
  if(b.dataset.flt){if(ADM)AF=b.dataset.flt;else{S.filter=b.dataset.flt;save();}render();return;}
  if(b.dataset.c!=null&&!b.dataset.a){TOOL.code=+b.dataset.c;render();return;}
  if(b.dataset.s){
    if(!DATA)return;var w=b.dataset.s;
    DATA.people.forEach(function(p){var s=stats(p);p.sel=shown(p)&&rowEd(p)&&(w==='all'||(w==='watch'&&s.watch)||(w==='day'&&!s.watch)||(w==='empty'&&(ADM?p.tpl[AM].none:!p.day.has)));});
    render();return;
  }
  var a=b.dataset.a;
  if(a==='close'){if(BUSY&&(DLG||ADM))return;STOP++;R.remove();}
  else if(a==='prev'){DAY=addDays(DAY,-1);load();}
  else if(a==='next'){DAY=addDays(DAY,1);load();}
  else if(a==='mode'){S.mode=S.mode==='s'?'p':'s';save();load();}
  else if(a==='opa'){S.opa=!S.opa;save();render();}
  else if(a==='cmcol'){S.cmc=!S.cmc;save();render();}
  else if(a==='reload'){if(ADM){DATA.people.forEach(function(p){p.tpl=null;});aLoadAll(AM);}else{FRESH=true;load();}}
  else if(a==='week')week();
  else if(a==='fill'){
    var f=+$('[data-t=from]').value,t=+$('[data-t=to]').value;TOOL.from=f;TOOL.to=t;
    if(t<=f){say('«до» должно быть позже «с»',true);return;}
    var T0=ADM?[]:targets();
    apply(function(p){var h=rowCur(p).slice();for(var i=f;i<t;i++)h[i]=TOOL.code;return h;},RU[TOOL.code]+' '+slot(f)+'–'+(t===48?'24:00':slot(t)));
    if(T0.length)fillComment(T0,f,t);
  }
  else if(a==='schS')schedule('s',false);
  else if(a==='schP')schedule('p',false);
  else if(a==='schP2')schedule('p',true);
  else if(a==='schS2')schedule('s',true);
  else if(a==='yday')apply(function(p){return p.prevDay&&p.prevDay.has?p.prevDay.h.slice():null;},'Как вчера (без записанного вчера — пропуск)');
  else if(a==='allrest')apply(function(){return ZERO.slice();},'Весь день отдых');
  else if(a==='undo'){var u=UNDO.pop();if(u&&DATA){DATA.people.forEach(function(p,i){p.draft=u[i].d;p.dwt=u[i].t;p.cmd=u[i].c==null?null:u[i].c;p.res=null;});storeDrafts();say('Отменено');render();}}
  else if(a==='drop'){var T=targets();if(!T.length){say('Отметьте, у кого сбросить черновик',true);return;}pushUndo();T.forEach(function(p){p.draft=null;p.dwt=null;p.cmd=null;p.cm=null;p.res=null;});storeDrafts();say('Черновик сброшен у '+T.length+' чел.');render();}
  else if(a==='check')openCheck();
  else if(a==='cm')cmOpen();
  else if(a==='cmsel')cmSel();
  else if(a==='cmclose'){CM=false;CMPASTE=false;$('[data-d]').innerHTML='';render();}
  else if(a==='cmp'){CMPASTE=!CMPASTE;render();}
  else if(a==='cmsave')cmSave();
  else if(a==='cmprev'||a==='cmnext'){var dd=cmNav(a==='cmnext'?1:-1);if(dd){CMAUTO=true;DAY=dd;load();}}
  else if(a==='cmgo')cmGo();
  else if(a==='adm'){if(ADM){ADM=false;ADLG=false;$('[data-d]').innerHTML='';say('Часы за '+nice(DAY));render();}else{ADM=true;if([0,1,2].indexOf(TOOL.code)<0)TOOL.code=1;render();aLoadAll(AM);}}
  else if(a==='amS'||a==='amP'){AM=a==='amS'?'s':'p';render();aLoadAll(AM);}
  else if(a==='aday')apply(function(p){return p.day?cur(p).map(function(v){return v===1||v===2?v:0;}):null;},'Шаблон '+wtName(AM)+' из часов дня '+nice(DAY));
  else if(a==='acopy')aCopy();
  else if(a==='aclear')apply(function(){return ZERO.slice();},'Шаблон '+wtName(AM)+': всё Rest');
  else if(a==='aundo'){var au=AUNDO.pop();if(au&&DATA){DATA.people.forEach(function(p,i){p.tplD=p.tplD||{};p.tplD[au.m]=au.l[i];if(p.tplR)p.tplR[au.m]=null;});aStore();say('Отменено');render();}}
  else if(a==='awrite'){ADLG=true;render();}
  else if(a==='awgo'){ADLG=false;$('[data-d]').innerHTML='';aWriteAll(false);}
  else if(a==='awcancel'){ADLG=false;$('[data-d]').innerHTML='';render();}
  else if(a==='aretry')aWriteAll(true);
  else if(a==='recheck'){var L=list().filter(function(p){return !(p.res&&p.res.ok);});BUSY=true;render();pool(L,checkOne,2).then(function(){BUSY=false;say('Проверено снова');render();});}
  else if(a==='write')writeAll(false);
  else if(a==='retry')writeAll(true);
  else if(a==='dlgclose'){DLG=false;ONLY=null;$('[data-d]').innerHTML='';DATA.people.forEach(function(p){if(p.res&&p.res.ok){p.dlg=false;}});render();}
});
R.addEventListener('change',function(e){
  var t=e.target,P=DATA?DATA.people:[],f=function(id){return P.find(function(p){return p.id===id;});};
  if(t.dataset.dept){S.dept[t.dataset.dept]=t.checked?1:0;save();P.forEach(function(p){if(!shown(p))p.sel=false;});render();return;}
  if(t.dataset.rc){storeDrafts();render();return;}
  if(t.dataset.cx){var rr=CMR.find(function(r){return r.p.id===t.dataset.cx;});if(rr){rr.on=t.checked;render();}return;}
  if(t.dataset.ck){var p=f(t.dataset.ck);if(p){p.sel=t.checked;render();}}
  else if(t.dataset.cs){var q=f(t.dataset.cs);if(q){q.consent=t.checked;render();}}
  else if(t.dataset.ot){var o=f(t.dataset.ot);if(o){o.otok=t.checked;render();}}
  else if(t.dataset.t){TOOL[t.dataset.t]=+t.value;}
  else if(t.dataset.al){var src=f(t.value);t.value='';if(src&&aCur(src)){var hh=aCur(src).slice();apply(function(p){return p===src?null:hh.slice();},'Шаблон '+wtName(AM)+' как у '+src.rank+' '+src.name);}}
  else if(t.dataset.a==='date'){var v=t.value.replace(/-/g,'');if(/^\d{8}$/.test(v)){DAY=v;load();}}
});
R.addEventListener('input',function(e){
  var t=e.target;
  if(t.dataset.rc){var rp=DATA&&DATA.people.find(function(x){return x.id===t.dataset.rc;});if(rp){rp.cmd=normC(t.value)===normC(rp.day.has?rp.day.comment:'')?null:t.value;rp.cm=null;rp.res=null;t.className='rc'+(cmChanged(rp)?' dr':'');}return;}
  if(t.dataset.cp){var rr=CMR.find(function(r){return r.p.id===t.dataset.cp;});if(rr){rr.txt=t.value;rr.ed=true;var c=R.querySelector('[data-a=cmgo]');if(c)c.textContent=cmGoLabel();}return;}
  if(!t.dataset.cm||!DATA)return;
  var p=DATA.people.find(function(x){return x.id===t.dataset.cm;});if(!p)return;p.cm=t.value;
  /* refresh only buttons/statuses, keep the cursor in the textarea */
  var pos=t.selectionStart,id=t.dataset.cm;renderDlg();var n=R.querySelector('[data-cm="'+id.replace(/"/g,'')+'"]');if(n){n.focus();n.setSelectionRange(pos,pos);}
});
R.addEventListener('keydown',function(e){e.stopPropagation();if(e.key==='Escape'&&!/INPUT|TEXTAREA|SELECT/.test(e.target.tagName)){if(ADLG){ADLG=false;$('[data-d]').innerHTML='';render();}else if(CM&&!DLG){CM=false;$('[data-d]').innerHTML='';render();}else if(DLG){if(!BUSY){DLG=false;$('[data-d]').innerHTML='';render();}}else{STOP++;R.remove();}}},true);
load();
})();
