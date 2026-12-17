/* Work/Rest hours over VMA, v1: the whole crew for one day, read only (nothing is written to VMA).
   Requests and page fields as in VMA Lover (WORK_REST_VMA.JS); checked on saved VMA pages 17.12.2026. */
(async function(){
var ID='wrz',old=document.getElementById(ID);if(old){old.remove();return;}
var ROOT='/'+(location.pathname.split('/')[1]||'vma'),BASE=location.origin+ROOT+'/wrktme/';
var KEY='wrz1',S={mode:'s',filter:'all'};
try{var sv=JSON.parse(localStorage.getItem(KEY)||'null');if(sv)for(var k in sv)S[k]=sv[k];}catch(e){}
function save(){try{localStorage.setItem(KEY,JSON.stringify({mode:S.mode,filter:S.filter}));}catch(e){}}
var COL={0:'#FFFFFF',1:'#008000',2:'#808080',4:'#FFFF00',8:'#FFA500'},NAME={0:'Rest',1:'Regular work',2:'Watch keeping',4:'UMS alarm',8:'Drills / SCM'};
function esc(s){return String(s==null?'':s).replace(/[&<>"']/g,function(c){return {'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c];});}
function pad(n){return (n<10?'0':'')+n;}
function ymd(d){return d.getFullYear()+pad(d.getMonth()+1)+pad(d.getDate());}
function fromYmd(s){return new Date(+s.slice(0,4),+s.slice(4,6)-1,+s.slice(6,8));}
function addDays(s,n){var d=fromYmd(s);d.setDate(d.getDate()+n);return ymd(d);}
function nice(s){return s.slice(6,8)+'.'+s.slice(4,6)+'.'+s.slice(0,4);}
function slot(i){return pad(Math.floor(i/2))+':'+(i%2?'30':'00');}
function num(x){return String(Math.round(x*10)/10).replace('.',',');}
var DAY=ymd(new Date()),DATA=null,BUSY=false,STOP=0;

/* ---------- VMA requests (read only: GET crew_work_entries / work_entry) ---------- */
async function get(path){
  var u=new URL(path,BASE);
  if(u.origin!==location.origin||!/\/wrktme\/(crew_work_entries|work_entry)$/.test(u.pathname))throw new Error('unexpected request');
  for(var attempt=1;attempt<=2;attempt++){
    var ac=new AbortController(),t=setTimeout(function(){ac.abort();},45000);
    try{
      var r=await fetch(u.href,{credentials:'same-origin',cache:'no-store',signal:ac.signal});
      if(!r.ok)throw new Error('VMA ответила HTTP '+r.status);
      var b=await r.arrayBuffer(),head=new TextDecoder('iso-8859-1').decode(b.slice(0,4096));
      var cs=((r.headers.get('content-type')||'').match(/charset=["']?([\w-]+)/i)||head.match(/charset=["']?([\w-]+)/i)||[])[1]||'utf-8';
      var doc=new DOMParser().parseFromString(new TextDecoder(cs).decode(b),'text/html');
      if(doc.querySelector('input[type="password"]'))throw new Error('VMA просит войти заново — войдите и нажмите ↻');
      return doc;
    }catch(e){
      if(attempt===2||/войти/.test(e.message))throw new Error(e.name==='AbortError'?'VMA не ответила за 45 с':e.message);
      await new Promise(function(r){setTimeout(r,1500);});
    }finally{clearTimeout(t);}
  }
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
async function readDay(id,day){
  var lastErr;
  for(var attempt=1;attempt<=2;attempt++){
    var doc=await get('work_entry?showMessage=false&date_entry='+day+'&marinerid='+encodeURIComponent(id)+'&work_type='+S.mode);
    var src=[].map.call(doc.scripts,function(s){return s.textContent;}).join('\n'),h=new Array(48),m,re=/workhour\[(\d+)\]\s*=\s*(\d+)\s*;/g;
    while((m=re.exec(src))){var n=+m[1];if(n>=0&&n<48)h[n]=+m[2];}
    var txt=function(x){var e=doc.getElementById(x);return e?clean(e.textContent):'';},val=function(x){var e=doc.getElementById(x);return e?e.value:'';};
    if(val('marinerid')!==String(id)||txt('date_entry')!==day){lastErr=new Error('VMA вернула другого человека или день');continue;}
    for(var i=0;i<48;i++)if([0,1,2,4,8].indexOf(h[i])<0){lastErr=new Error('нет сетки 48 клеток');h=null;break;}
    if(!h)continue;
    var numv=function(x){var mm=src.match(new RegExp('\\bvar\\s+'+x+'\\s*=\\s*(\\d+(?:\\.\\d+)?)'));return mm?+mm[1]:null;};
    return {h:h,has:txt('hasData')==='true',type:val('work_type'),comment:val('comment')||'',holiday:!!doc.getElementById('isHoliday'),
      month:numv('workTypeSelection'),lim:{lo:numv('lowerLimitOfNormalWorkingHours'),mid:numv('middleLimitOfNormalWorkingHours'),max:numv('maximumNormalWorkingHours')}};
  }
  throw lastErr;
}
async function pool(items,fn,par){
  var next=0,run=STOP;
  async function w(){while(next<items.length&&run===STOP){var it=items[next++];await fn(it);}}
  var ws=[];for(var i=0;i<Math.min(par,items.length);i++)ws.push(w());await Promise.all(ws);
  return run===STOP;
}

/* ---------- rules (MLC/STCW, OPA 90) ---------- */
function stats(p){
  var d=p.day;if(!d)return null;
  var h=d.h,rest=0,runs=[],cur=0;
  h.forEach(function(v){if(v===0){rest++;cur++;}else if(cur){runs.push(cur);cur=0;}});
  if(cur)runs.push(cur);
  if(h[0]===0&&h[47]===0&&runs.length>1)runs[0]+=runs.pop();
  rest/=2;var work=24-rest,longest=Math.max.apply(null,[0].concat(runs))/2,flags=[];
  var month=d.month==null?null:d.month+h.filter(function(v){return v===1||v===2;}).length/2;
  if(d.has){
    if(rest<10)flags.push('отдых '+num(rest)+' ч < 10');
    if(runs.length>2)flags.push(runs.length+' периода отдыха');
    if(longest<6)flags.push('нет отдыха 6 ч подряд');
    if(work>15)flags.push('работа '+num(work)+' ч > 15 (OPA 90)');
  }
  var rest7=null;
  if(p.prev&&p.prev.length===6&&p.prev.every(function(x){return x!=null;}))rest7=p.prev.reduce(function(a,b){return a+b;},0)+rest;
  if(d.has&&rest7!=null&&rest7<77)flags.push('7 дней: '+num(rest7)+' ч < 77');
  if(month!=null&&d.lim.lo!=null&&month>=d.lim.lo)flags.push('месяц '+num(month)+' ч'+(month>d.lim.max?' — ALARM':month>d.lim.mid?' — нужна подпись':' — warning'));
  if(d.holiday&&h.some(function(v){return v===1||v===4||v===8;})&&!/holiday/i.test(d.comment))flags.push('праздник: нужен «Holiday OT:»');
  return {rest:rest,work:work,runs:runs.length,longest:longest,rest7:rest7,month:month,flags:flags};
}

/* ---------- UI ---------- */
var R=document.createElement('div');R.id=ID;
var css='#wrz{position:fixed;inset:0;z-index:2147483646;background:#F4F6F8;color:#16202B;font:14px/1.35 Arial,Helvetica,sans-serif;display:flex;flex-direction:column;text-align:left}'+
'#wrz *{box-sizing:border-box;font-family:inherit}'+
'#wrz .hd{display:flex;flex-wrap:wrap;gap:8px;align-items:center;padding:10px 16px;background:#00007F;color:#fff}'+
'#wrz .hd b.t{font-size:18px;margin-right:8px}'+
'#wrz button,#wrz input{font-size:14px}'+
'#wrz .b{height:34px;padding:0 12px;border-radius:6px;border:1px solid #C9D2DC;background:#fff;color:#16202B;cursor:pointer}'+
'#wrz .hd .b{border:0}'+
'#wrz .b.on{background:#16202B;color:#fff;border-color:#16202B}'+
'#wrz .b:disabled{opacity:.5;cursor:default}'+
'#wrz .x{margin-left:auto;font-weight:bold}'+
'#wrz input.d{height:34px;border-radius:6px;border:0;padding:0 8px}'+
'#wrz .tb{display:flex;flex-wrap:wrap;gap:8px;align-items:center;padding:10px 16px;background:#fff;border-bottom:1px solid #DCE3EA}'+
'#wrz .msg{padding:8px 16px;font-size:14px;background:#EEF3FA;color:#22324A;border-bottom:1px solid #DCE3EA}'+
'#wrz .msg.err{background:#FDE7E5;color:#8C1D13}'+
'#wrz .bd{flex:1;overflow:auto;padding:0 16px 16px}'+
'#wrz table{border-collapse:separate;border-spacing:0;margin-top:10px;background:#fff;border:1px solid #DCE3EA;border-radius:10px}'+
'#wrz th{position:sticky;top:0;background:#fff;z-index:1;font-size:12px;color:#4A5868;font-weight:bold;padding:8px 6px;border-bottom:1px solid #DCE3EA;text-align:left;white-space:nowrap}'+
'#wrz td{padding:5px 6px;border-bottom:1px solid #EEF1F4;vertical-align:middle;white-space:nowrap}'+
'#wrz td.r{text-align:right}'+
'#wrz .g{display:flex;gap:1px}'+
'#wrz .g i{display:block;width:14px;height:24px;border:1px solid #9AA6B2;border-radius:2px}'+
'#wrz .g.em i{opacity:.35}'+
'#wrz .hr{display:flex;gap:1px}#wrz .hr span{width:29px;font-size:11px;color:#4A5868}'+
'#wrz .nm a{color:#16202B;text-decoration:none}#wrz .nm a:hover{text-decoration:underline}'+
'#wrz .fl{font-size:12px;color:#B42318;font-weight:bold;white-space:normal;max-width:260px}'+
'#wrz .pl{display:inline-block;font-size:12px;font-weight:bold;border-radius:999px;padding:3px 9px}'+
'#wrz .ok{background:#E3F4E8;color:#1D6B36}#wrz .em2{background:#FCE4EC;color:#9C1F4A}#wrz .er{background:#FDE7E5;color:#B42318}'+
'#wrz .red{color:#B42318;font-weight:bold}'+
'#wrz .lg{display:flex;flex-wrap:wrap;gap:14px;align-items:center;font-size:12px;color:#4A5868;padding:10px 0}'+
'#wrz .lg i{display:inline-block;width:12px;height:12px;border:1px solid #9AA6B2;vertical-align:-2px;margin-right:5px}';
R.innerHTML='<style>'+css+'</style>'+
'<div class="hd"><b class="t">Work/Rest hours</b>'+
'<button class="b" data-a="prev" aria-label="Предыдущий день">‹</button><input class="d" type="date" data-a="date" aria-label="Дата"><button class="b" data-a="next" aria-label="Следующий день">›</button>'+
'<button class="b" data-a="mode" title="Тип дня для чтения пустых дней">Sea</button>'+
'<button class="b" data-a="reload">↻ Обновить</button><button class="b" data-a="week">7 дней</button>'+
'<button class="b x" data-a="close">Закрыть ✕</button></div>'+
'<div class="tb"><span style="font-weight:bold">Показать:</span><span data-f="1"></span><span style="margin-left:auto;color:#4A5868;font-size:13px">Только просмотр — в VMA ничего не записывается</span></div>'+
'<div class="msg" data-m="1">Загружаю…</div><div class="bd" data-b="1"></div>';
document.body.appendChild(R);
var $=function(s){return R.querySelector(s);};
function say(t,err){var m=$('[data-m]');m.textContent=t;m.className='msg'+(err?' err':'');}

function render(){
  $('[data-a=date]').value=DAY.slice(0,4)+'-'+DAY.slice(4,6)+'-'+DAY.slice(6,8);
  $('[data-a=mode]').textContent=S.mode==='s'?'Sea':'Port';
  R.querySelectorAll('.hd .b,.tb .b').forEach(function(b){if(b.dataset.a!=='close')b.disabled=BUSY;});
  var P=DATA?DATA.people:[],st=P.map(stats);
  var nEmpty=P.filter(function(p){return p.day&&!p.day.has;}).length,nFlag=st.filter(function(s){return s&&s.flags.length;}).length,nErr=P.filter(function(p){return p.err;}).length;
  var F=[['all','Все '+P.length],['empty','Не заполнены '+nEmpty],['flag','С замечаниями '+nFlag]];if(nErr)F.push(['err','Ошибки '+nErr]);
  $('[data-f]').innerHTML=F.map(function(f){return '<button class="b'+(S.filter===f[0]?' on':'')+'" data-flt="'+f[0]+'">'+esc(f[1])+'</button>';}).join(' ');
  if(!DATA){$('[data-b]').innerHTML='';return;}
  var hr='';for(var i=0;i<24;i++)hr+='<span>'+pad(i)+'</span>';
  var rows=P.map(function(p,ix){
    var s=st[ix];
    if(S.filter==='empty'&&!(p.day&&!p.day.has))return '';
    if(S.filter==='flag'&&!(s&&s.flags.length))return '';
    if(S.filter==='err'&&!p.err)return '';
    var link=BASE+'work_entry?marinerid='+encodeURIComponent(p.id)+'&date_entry='+DAY;
    var nm='<td class="nm"><a href="'+esc(link)+'" target="_blank" title="Открыть в VMA"><b>'+esc(p.rank)+'</b> '+esc(p.name)+'</a>'+(s&&s.flags.length?'<div class="fl">'+esc(s.flags.join(' · '))+'</div>':'')+'</td>';
    if(p.err)return '<tr>'+nm+'<td colspan="6"><span class="pl er">✗ '+esc(p.err)+'</span></td></tr>';
    if(!p.day)return '<tr>'+nm+'<td colspan="6" style="color:#4A5868">читаю…</td></tr>';
    var g='<div class="g'+(p.day.has?'':' em')+'">'+p.day.h.map(function(v,i){return '<i style="background:'+COL[v]+'" title="'+slot(i)+' '+NAME[v]+'"></i>';}).join('')+'</div>';
    var stt=p.day.has?'<span class="pl ok">записано</span>':'<span class="pl em2">не заполнено</span>';
    return '<tr>'+nm+'<td>'+g+'</td><td class="r">'+(p.day.has?num(s.work):'—')+'</td><td class="r'+(p.day.has&&s.rest<10?' red':'')+'">'+(p.day.has?num(s.rest):'—')+'</td>'+
      '<td class="r'+(p.day.has&&s.rest7!=null&&s.rest7<77?' red':'')+'">'+(!p.day.has||s.rest7==null?'—':num(s.rest7))+'</td><td class="r">'+(s.month==null?'—':num(s.month))+'</td><td>'+stt+'</td></tr>';
  }).join('');
  $('[data-b]').innerHTML='<table><thead><tr><th>Ранг · имя</th><th><div class="hr">'+hr+'</div></th><th>Работа</th><th>Отдых 24 ч</th><th>Отдых 7 дн</th><th>Месяц</th><th>В VMA</th></tr></thead><tbody>'+
    (rows||'<tr><td colspan="7" style="padding:16px;color:#4A5868">Никого по этому фильтру.</td></tr>')+'</tbody></table>'+
    '<div class="lg">'+[0,1,2,4,8].map(function(k){return '<span><i style="background:'+COL[k]+'"></i>'+NAME[k]+'</span>';}).join('')+
    '<span>Бледная строка — день в VMA не заполнен (показано, что VMA подставит).</span><span>Правила: отдых ≥ 10 ч / 24 ч · ≥ 77 ч / 7 дн · ≤ 2 периодов, один ≥ 6 ч · OPA 90: работа ≤ 15 ч.</span></div>';
}

async function load(){
  STOP++;BUSY=true;DATA=null;render();
  try{
    say('Читаю список экипажа за '+nice(DAY)+'…');
    var people=await readRoster(DAY);
    if(!people.length)throw new Error('В списке VMA за '+nice(DAY)+' никого нет');
    DATA={day:DAY,people:people};render();
    var done=0,t0=Date.now();
    var full=await pool(people,async function(p){
      try{p.day=await readDay(p.id,DAY);}catch(e){p.err=e.message;}
      done++;say('Читаю часы: '+done+' из '+people.length+'…');render();
    },3);
    if(!full)return;
    var bad=people.filter(function(p){return p.err;}).length,empty=people.filter(function(p){return p.day&&!p.day.has;}).length;
    say(nice(DAY)+': '+people.length+' чел., не заполнено '+empty+(bad?', ошибок чтения '+bad+' (↻ — прочитать снова)':'')+' · '+Math.round((Date.now()-t0)/1000)+' с',!!bad);
  }catch(e){say(e.message,true);}
  BUSY=false;render();
}
async function week(){
  if(!DATA||BUSY)return;BUSY=true;render();var my=STOP;
  var jobs=[];DATA.people.forEach(function(p){if(p.err)return;p.prev=[null,null,null,null,null,null];for(var i=1;i<=6;i++)jobs.push([p,i]);});
  var done=0,fail=0;
  await pool(jobs,async function(j){
    try{var d=await readDay(j[0].id,addDays(DAY,-j[1]));j[0].prev[j[1]-1]=d.h.filter(function(v){return v===0;}).length/2;}catch(e){fail++;}
    done++;if(done%6===0||done===jobs.length){say('Читаю прошлые 6 дней: '+done+' из '+jobs.length+'…');render();}
  },3);
  if(my!==STOP)return;
  BUSY=false;say('Отдых за 7 дней посчитан'+(fail?' (не прочитано дней: '+fail+')':''),!!fail);render();
}
R.addEventListener('click',function(e){
  var b=e.target.closest('[data-a],[data-flt]');if(!b||b.disabled)return;
  if(b.dataset.flt){S.filter=b.dataset.flt;save();render();return;}
  var a=b.dataset.a;
  if(a==='close'){STOP++;R.remove();}
  else if(a==='prev'){DAY=addDays(DAY,-1);load();}
  else if(a==='next'){DAY=addDays(DAY,1);load();}
  else if(a==='mode'){S.mode=S.mode==='s'?'p':'s';save();load();}
  else if(a==='reload')load();
  else if(a==='week')week();
});
$('[data-a=date]').addEventListener('change',function(e){var v=e.target.value.replace(/-/g,'');if(/^\d{8}$/.test(v)){DAY=v;load();}});
R.addEventListener('keydown',function(e){e.stopPropagation();if(e.key==='Escape'&&e.target.tagName!=='INPUT'){STOP++;R.remove();}},true);
load();
})();
