/* PMS photo reports (Mooring Fittings), 25.12.2026 — the same work as VMA Lover → Planner → PMS → Photo reports (S. Tkachenko, pms_photo_runner v1.2):
   pick the photo folder (or many photos at once) → photos are sorted to the PMS jobs by the key in the file name (S/N of the job, e.g. MF-A02,
   or a key set by hand) → for each ticked job, in a frame inside this VMA tab, like by hand:
   job page (ism_pmsact) → Manage Attachments → upload its photos one by one (each checked in the list) → Back →
   Done/Report Date, Done = Yes, comment → Submit → job page again to check. «Тест»: first job, everything but Submit. */
(async function(){
var ID='wph',old=document.getElementById(ID);if(old){old.remove();return;}
function esc(s){return String(s==null?'':s).replace(/[&<>"']/g,function(c){return {'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c];});}
function clean(s){return String(s||'').replace(/\u00a0/g,' ').replace(/\s+/g,' ').trim();}
function lsGet(k){try{return JSON.parse(localStorage.getItem(k)||'null');}catch(e){return null;}}
function lsSet(k,v){try{localStorage.setItem(k,JSON.stringify(v));}catch(e){}}
function pad(n){return (n<10?'0':'')+n;}
var NOW=new Date(),S=lsGet('wph1')||{group:'Mooring Fittings',comment:'',keys:{}};S.keys=S.keys||{};
function save(){lsSet('wph1',S);}
S.date=S.date&&S.dateSet===NOW.toDateString()?S.date:NOW.getFullYear()+'-'+pad(NOW.getMonth()+1)+'-'+pad(NOW.getDate());

/* ---------- PMS jobs: the copy of «PMS поиск» if fresh, else read VMA ---------- */
var ROWS=[],READ=null,MSG='';
async function cached(){return new Promise(function(ok){try{var r=indexedDB.open('ppf',1);r.onupgradeneeded=function(){r.result.createObjectStore('k');};r.onsuccess=function(){try{var q=r.result.transaction('k').objectStore('k').get('rows');q.onsuccess=function(){ok(q.result||null);};q.onerror=function(){ok(null);};}catch(e){ok(null);}};r.onerror=function(){ok(null);};}catch(e){ok(null);}});}
async function loadJobs(force){
  var c=force?null:await cached();
  if(c&&c.rows&&Date.now()-c.at<3*3600e3){ROWS=c.rows;READ=new Date(c.at);return;}
  MSG='читаю PMS из VMA…';draw();
  var res=await ppFetch(function(t){MSG=t;draw();});ROWS=res.rows;READ=new Date();MSG='';
}

/* ---------- key of a job and matching of files (as VMA Lover) ---------- */
function serial(j){var m=/s\/n\s*[:.]?\s*([A-Z0-9][A-Z0-9-]*[A-Z0-9])/i.exec(j.name||'');return m?m[1]:'';}
function keyOf(j){return S.keys['j'+j.id]!=null?S.keys['j'+j.id]:serial(j);}
function reEsc(s){return s.replace(/[.*+?^${}()|[\]\\]/g,'\\$&');}
function fileHas(key,name){key=clean(key);if(!key)return false;return new RegExp('(^|[^A-Za-z0-9])'+reEsc(key)+'($|[^A-Za-z0-9])','i').test(name);}
function isPhoto(n){return !/^_/.test(n)&&/\.(jpe?g|png|gif|bmp|heic|pdf)$/i.test(n);}
/* "12. Fwd Horizontal rollers (3).jpg" -> "Fwd Horizontal rollers" (for jobs without S/N in the name) */
function label(n){return clean(n.replace(/\.[^.]+$/,'').replace(/^\s*\d+\s*[.)-]\s*/,'').replace(/\(\d+\)\s*$/,'').replace(/\s+(P|S|C|PORT|STBD|CTR)\s*$/i,''));}
function title(j){var m=clean(j.machine).replace(/^>+\s*/,''),n=clean(j.name).replace(/^>+\s*/,'');return !n||n===m?m:!m||n.indexOf(m)===0?n:m+' - '+n;}
/* how many photos a job needs: «…, 2 pieces» → 2, otherwise 1 */
function need(j){var m=/(\d+)\s*(pieces|pcs|pc|sets?|nos)\b/i.exec(j.name||'');return m?Math.max(1,+m[1]):1;}
function lack(p){return need(p.j)-p.files.length;}
var FILES=[],EX={},FILTER='';   /* File objects chosen; EX: photos taken off a job by hand; FILTER: only jobs with a wrong count */
function groups(){return String(S.group||'').split(';').map(clean).filter(Boolean);}
function jobs(){var g=groups();return ROWS.filter(function(j){return g.some(function(x){return (j.machine||'').toLowerCase().indexOf(x.toLowerCase())>=0||(j.name||'').toLowerCase().indexOf(x.toLowerCase())>=0;});});}
var PLAN=[],LOOSE=[],TICK={};
function match(){
  var J=jobs(),used={};
  PLAN=J.map(function(j){
    var k=keyOf(j),mine=FILES.filter(function(f){return isPhoto(f.name)&&fileHas(k,f.name);});
    mine.forEach(function(f){used[f.name]=1;});
    return {j:j,key:k,files:mine,out:[]};
  });
  /* files without an S/N key: by the text of the file name against the job name */
  FILES.forEach(function(f){
    if(used[f.name]||!isPhoto(f.name))return;
    var l=label(f.name).toLowerCase();if(l.length<4)return;
    var hit=PLAN.filter(function(p){var t=title(p.j).toLowerCase();return !p.key&&(t.indexOf(l)>=0);});
    if(hit.length===1){hit[0].files.push(f);used[f.name]=1;}
  });
  LOOSE=FILES.filter(function(f){return isPhoto(f.name)&&!used[f.name];});
  /* photos taken off a job by ✕ stay off (crossed out, ↩ puts them back) */
  PLAN.forEach(function(p){p.out=p.files.filter(function(f){return EX[p.j.id+'|'+f.name];});p.files=p.files.filter(function(f){return !EX[p.j.id+'|'+f.name];});});
  PLAN.forEach(function(p){var id=p.j.id;if(TICK[id]===undefined||!p.files.length)TICK[id]=!!p.files.length&&p.j.queue!=='1';});
}

/* ---------- the run in a frame (port of pms_photo_runner v1.2) ---------- */
var RUN=false,STOP=false,ST={};
var sleep=function(ms){return new Promise(function(r){setTimeout(r,ms);});};
var frame;
function doc(){try{return frame.contentDocument;}catch(e){return null;}}
function byText(d,sel,re){return [].find.call(d.querySelectorAll(sel),function(e){return re.test(e.textContent||e.value||'');});}
function loginPage(d){return !!d.querySelector('#j_username, form[action*="j_security_check"], input[type="password"]');}
function attCount(d){var b=byText(d,'button',/Manage Attachments/i),m=b&&b.textContent.match(/\((\d+)\)/);return m?+m[1]:-1;}
async function settle(check,what,ms,from){
  var t0=Date.now(),last='';ms=ms||120000;
  while(Date.now()-t0<ms){
    if(STOP&&!RUN)throw new Error('остановлено');
    var d=doc();
    if(d&&d!==from&&d.readyState==='complete'&&d.body&&d.location.href!=='about:blank'){
      if(loginPage(d))throw new Error('VMA просит войти заново — войдите и запустите снова');
      try{if(check(d)){await sleep(400);return doc();}}catch(e){last=e.message;}
    }
    await sleep(400);
  }
  throw new Error('VMA не показала '+what+' за '+Math.round(ms/1000)+' с'+(last?' ('+last+')':''));
}
function isAtts(d){return !!d.querySelector('input[type="file"][name="fileupload"]');}
var fileRe=/([^\\/:*?"<>|\t\n]+?\.(?:jpe?g|png|gif|bmp|tiff?|heic|webp|pdf))\b/i;
function attList(d){
  var out=[];
  d.querySelectorAll('a, button, input[type="button"], input[type="submit"]').forEach(function(del){
    if(!/^\s*delete\s*$/i.test(del.textContent||del.value||''))return;
    var row=del.closest('tr')||del.parentElement,name='';
    var cells=row.children.length?[].slice.call(row.children):[row];
    for(var i=0;i<cells.length;i++){var m=clean(cells[i].textContent).match(fileRe);if(m){name=m[1].trim();break;}}
    if(name)out.push({name:name,del:del});
  });
  return out;
}
function same(listed,file){var a=listed.toLowerCase(),b=file.toLowerCase();return a===b||a.endsWith(' '+b)||a.endsWith('.'+b);}
function countOf(d,name){return attList(d).filter(function(a){return same(a.name,name);}).length;}
async function attachments(p,d){
  for(var i=0;i<p.files.length;i++){
    var name=p.files[i].name,n=countOf(d,name);
    while(n>1){
      say(p,'убираю дубль '+name+' ('+n+' в VMA)…');
      var extra=attList(d).filter(function(a){return same(a.name,name);}).pop();
      try{frame.contentWindow.confirm=function(){return true;};frame.contentWindow.alert=function(){};}catch(e){}
      var want=n-1;extra.del.click();
      d=await settle(function(x){return isAtts(x)&&countOf(x,name)===want;},'список вложений без дубля '+name,60000);n=want;
    }
  }
  for(var k=0;k<p.files.length;k++){
    var f=p.files[k];
    if(countOf(d,f.name)>=1){say(p,f.name+' уже приложено');continue;}
    var input=d.querySelector('input[type="file"][name="fileupload"]');
    say(p,'гружу '+f.name+' ('+Math.round(f.size/1024)+' КБ)…');
    var dt=new DataTransfer();dt.items.add(new File([f],f.name,{type:f.type||'image/jpeg',lastModified:f.lastModified}));
    input.files=dt.files;
    var form=input.form||d.forms.ismuploadform||d.forms[0];
    try{form.submit();}catch(e){throw new Error('форма загрузки: '+e.message);}
    d=await settle(function(x){if(!isAtts(x))return false;if(countOf(x,f.name)>=1)return true;throw new Error('в списке: '+(attList(x).map(function(a){return a.name;}).join(', ')||'ничего'));},f.name+' в списке вложений',180000);
  }
  var bad=p.files.map(function(f){return f.name;}).filter(function(n){return countOf(d,n)!==1;});
  if(bad.length)throw new Error('проверка вложений не прошла: '+bad.join(', ')+' — не отправлено');
  var extra2=attList(d).filter(function(a){return !p.files.some(function(f){return same(a.name,f.name);});}).map(function(a){return a.name;});
  return {d:d,extra:extra2};
}
async function runJob(p,test){
  var url=new URL(p.j.href,location.origin+'/vma/ism/').href,d=doc();
  say(p,'открываю работу…');frame.src=url;
  d=await settle(function(x){return !!x.querySelector('input[name="action"][value="perjobupd"], button');},'страницу работы',90000,d);
  if(!d.querySelector('input[name="action"][value="perjobupd"]'))throw new Error('на странице нет формы отчёта (работа закрыта для отчёта?)');
  var att=byText(d,'button',/Manage Attachments/i);if(!att)throw new Error('нет кнопки Manage Attachments');
  say(p,'вложения…');att.click();
  d=await settle(isAtts,'страницу вложений',90000);
  var res=await attachments(p,d);d=res.d;
  say(p,'назад к отчёту…');
  var back=byText(d,'button',/^\s*Back to/i);if(back)back.click();else frame.src=url;
  d=await settle(function(x){return !!x.querySelector('[name="plastinspdateY"]');},'форму отчёта после Back',90000);
  var now=attCount(d);
  if(now>=0&&now<p.files.length)throw new Error('VMA показывает '+now+' вложений, нужно '+p.files.length+' — не отправлено');
  var ymd=S.date.split('-');
  function set(n,v){var e=d.querySelector('[name="'+n+'"]');if(!e)throw new Error('нет поля '+n);e.value=v;e.dispatchEvent(new Event('change',{bubbles:true}));}
  set('plastinspdateY',ymd[0]);set('plastinspdateM',ymd[1]);set('plastinspdateD',ymd[2]);
  var yes=d.querySelector('input[name="done"][value="yes"]');if(yes&&!yes.checked)yes.click();
  var um=d.querySelector('input[name="um"][value="no"]');if(um&&!um.checked)um.click();
  if(S.comment){var c=d.querySelector('textarea[name="comment"]');if(c)c.value=S.comment;}
  if(test){frame.style.height='60vh';say(p,'ТЕСТ: '+p.files.length+' фото приложено'+(res.extra.length?' + уже были в VMA: '+res.extra.join(', '):'')+', дата '+S.date+'. Отчёт — в окне VMA под таблицей, там Submit. Или «Отправить …» — эта работа пойдёт первой, фото второй раз не грузятся.','y');return 'test';}
  var submit=d.querySelector('input[type="submit"][value="Submit"]')||byText(d,'input[type="submit"],button',/Submit/i);
  if(!submit)throw new Error('нет кнопки Submit');
  say(p,'отправляю…');submit.click();
  d=await settle(function(){return true;},'ответ на Submit',120000,d);
  for(var t0=Date.now(),last=d,quiet=Date.now();Date.now()-t0<60000;){
    await sleep(500);var x=doc();
    if(x!==last||!x||x.readyState!=='complete'){last=x;quiet=Date.now();continue;}
    if(Date.now()-quiet>=3000){d=x;break;}
  }
  var err=d.querySelector('[id$="_errorMsgDiv"], .error, .fbError');
  if(err&&err.textContent.trim())throw new Error('VMA: '+err.textContent.trim().slice(0,200));
  frame.src=url;
  d=await settle(function(x){return !!x.querySelector('button');},'страницу работы после Submit',90000,d);
  var txt=d.body?d.body.textContent:'',dmy=ymd[2]+'/'+ymd[1]+'/'+ymd[0].slice(2),ok=txt.indexOf(S.date)>=0||txt.indexOf(dmy)>=0||/in queue/i.test(txt);
  say(p,ok?'✓ отправлено — '+p.files.length+' фото'+(res.extra.length?' (+ '+res.extra.join(', ')+')':'')+', '+S.date:'отправлено, но на странице работы не подтвердилось — проверьте',ok?'g':'y');
  return ok?'ok':'check';
}
function say(p,t,c){ST[p.j.id]={t:t,c:c||''};var el=R.querySelector('[data-st="'+p.j.id+'"]');if(el){el.textContent=t;el.className='st2 '+(c||'');}}
async function run(test){
  var go=PLAN.filter(function(p){return TICK[p.j.id]&&p.files.length;});
  if(!go.length){alert('Нет отмеченных работ с фото.');return;}
  if(test)go=go.slice(0,1);
  else if(!confirm('Отправить '+go.length+' отчётов PMS с фото в VMA, дата выполнения '+S.date+'?\n\nДержите вкладку открытой до конца.'))return;
  RUN=true;STOP=false;draw();frame.style.display='block';
  var r={ok:0,check:0,failed:0,skipped:0};
  for(var i=0;i<go.length;i++){
    var p=go[i];
    if(STOP){say(p,'не сделано (стоп)');r.skipped++;continue;}
    try{var x=await runJob(p,test);if(x==='test'){r.ok++;break;}r[x]++;}
    catch(e){say(p,'✗ '+(e&&e.message||e),'r');r.failed++;if(/войти/.test(String(e&&e.message)))STOP=true;}
    await sleep(300);
  }
  RUN=false;
  MSG=(test?'Тест окончен (ничего не отправлено). ':'Готово. Отправлено: '+r.ok+', проверить: '+r.check+', ')+'ошибок: '+r.failed+(r.skipped?', не сделано: '+r.skipped:'');
  if(!test)frame.style.height='120px';
  drawTop();
}

/* ---------- UI ---------- */
var R=document.createElement('div');R.id=ID;
var css='#wph{position:fixed;inset:0;z-index:2147483646;background:#F4F6F8;color:#16202B;font:14px/1.4 Arial,Helvetica,sans-serif;display:flex;flex-direction:column;text-align:left}'+
'#wph *{box-sizing:border-box;font-family:inherit}'+
'#wph .hd{display:flex;flex-wrap:wrap;gap:8px;align-items:center;padding:10px 14px;background:#12355B;color:#fff}'+
'#wph .hd b.t{font-size:18px;margin-right:6px}'+
'#wph button{cursor:pointer;font-size:14px;border-radius:6px}'+
'#wph .bt{height:36px;padding:0 12px;border:0;background:#fff;color:#16202B}'+
'#wph .pb{height:40px;padding:0 16px;border:0;background:#107C10;color:#fff;font-weight:bold}'+
'#wph .pb:disabled,#wph .bt:disabled{opacity:.5;cursor:default}'+
'#wph .bar{display:flex;flex-wrap:wrap;gap:10px;align-items:center;padding:10px 14px;background:#E9EEF4;border-bottom:1px solid #DCE3EA;font-size:13px}'+
'#wph .bar input[type=text],#wph .bar input[type=date]{height:34px;border:1px solid #C9D2DC;border-radius:6px;padding:0 8px;font-size:14px}'+
'#wph .bd{flex:1;overflow:auto;padding:10px 14px}'+
'#wph table{border-collapse:collapse;width:100%;background:#fff;border:1px solid #DCE3EA;font-size:13px}'+
'#wph td,#wph th{padding:6px 8px;border-top:1px solid #EEF1F4;vertical-align:top;text-align:left}#wph th{font-size:12px;color:#44546F;font-weight:normal}'+
'#wph td input.k{width:110px;height:28px;border:1px solid #C9D2DC;border-radius:5px;padding:0 5px}'+
'#wph .m{color:#44546F;font-size:12px}'+
'#wph .st2.g{color:#107C10;font-weight:bold}#wph .st2.r{color:#B00020;font-weight:bold}#wph .st2.y{color:#8A6100;font-weight:bold}'+
'#wph .lb{display:inline-block;font-size:11px;font-weight:bold;border-radius:999px;padding:1px 7px;background:#E9F2FF;color:#0055CC}'+
'#wph tr.row-r td{background:#FFF1F0}#wph tr.row-o td{background:#FFF7E0}#wph tr.row-v td{background:#F3EEFF}#wph tr.row-g td:first-child{box-shadow:inset 4px 0 #2E9E4F}'+
'#wph tr.row-r td:first-child{box-shadow:inset 4px 0 #D93025}#wph tr.row-o td:first-child{box-shadow:inset 4px 0 #E8A100}#wph tr.row-v td:first-child{box-shadow:inset 4px 0 #7B4FD6}'+
'#wph .cnt{display:inline-block;font-size:12px;font-weight:bold;border-radius:999px;padding:1px 8px;margin:0 6px 3px 0}#wph .cnt.g{background:#E3F4E8;color:#1D6B36}#wph .cnt.o{background:#FEF0C7;color:#93370D}#wph .cnt.r{background:#FDE7E5;color:#8C1D13}#wph .cnt.v{background:#EDE6FF;color:#4B2A9E}'+
'#wph .ph{display:inline-flex;align-items:center;border:1px solid #C9D2DC;border-radius:14px;padding:1px 2px 1px 9px;margin:2px 4px 2px 0;background:#fff}'+
'#wph .ph a{color:#16202B;text-decoration:none;cursor:pointer}#wph .ph a:hover{text-decoration:underline}'+
'#wph .ph button{border:0;background:none;color:#B00020;font-weight:bold;padding:0 6px;font-size:14px;min-height:24px}'+
'#wph .ph.off{opacity:.55}#wph .ph.off a{text-decoration:line-through}#wph .ph.off button{color:#0055CC}'+
'#wph iframe{width:100%;height:300px;border:1px solid #CBD5E1;margin-top:10px;display:none;background:#fff}';
R.innerHTML='<style>'+css+'</style><div class="hd"></div><div class="bar"></div><div class="bd"><div data-tb></div><iframe name="wphFrame" title="VMA"></iframe></div>'+
  '<input type="file" data-dir webkitdirectory multiple style="display:none"><input type="file" data-many multiple accept="image/*,.pdf" style="display:none">';
document.body.appendChild(R);
frame=R.querySelector('iframe');
var HD=R.querySelector('.hd'),BAR=R.querySelector('.bar'),TB=R.querySelector('[data-tb]');
function drawTop(){
  var go=PLAN.filter(function(p){return TICK[p.j.id]&&p.files.length;}).length;
  HD.innerHTML='<b class="t">Фото в PMS</b><span class="m" style="color:#DDE6F0">'+(MSG?esc(MSG):READ?'PMS прочитан '+pad(READ.getDate())+'.'+pad(READ.getMonth()+1)+' '+pad(READ.getHours())+':'+pad(READ.getMinutes())+' · работ «'+esc(S.group)+'»: '+PLAN.length:'')+'</span>'+
    '<button class="bt" data-a="dir" style="margin-left:auto"'+(RUN?' disabled':'')+'>Выбрать папку с фото</button><button class="bt" data-a="many"'+(RUN?' disabled':'')+'>…или фото пачкой</button>'+
    '<button class="bt" data-a="reload"'+(RUN?' disabled':'')+'>↻ PMS</button>'+(RUN?'<button class="bt" data-a="stop">Стоп после этой работы</button>':'')+'<button class="bt" data-a="close">Закрыть ✕</button>';
  BAR.innerHTML='<label>Работы, где в названии <input type="text" data-k="group" value="'+esc(S.group)+'" style="width:180px"></label>'+
    '<label>Дата выполнения <input type="date" data-k="date" value="'+esc(S.date)+'"></label>'+
    '<label>Комментарий <input type="text" data-k="comment" value="'+esc(S.comment)+'" style="width:220px"></label>'+
    '<span class="m">Фото: <b>'+FILES.length+'</b> · разложено по работам: <b>'+PLAN.reduce(function(s,p){return s+p.files.length;},0)+'</b> · не нашли работу: <b>'+LOOSE.length+'</b></span>'+
    (FILES.length?'<span class="m">'+[['r','без фото',PLAN.filter(function(p){return !p.files.length;}).length],['o','не хватает',PLAN.filter(function(p){return p.files.length&&lack(p)>0;}).length],['v','лишние',PLAN.filter(function(p){return lack(p)<0;}).length],['g','ровно',PLAN.filter(function(p){return p.files.length&&!lack(p);}).length]].map(function(x){return '<span class="cnt '+x[0]+'">'+x[1]+': '+x[2]+'</span>';}).join(' ')+'</span>':'')+
    (FILES.length?'<button class="bt" data-a="ff" style="border:1px solid '+(FILTER?'#12355B':'#C9D2DC')+'">'+(FILTER?'Показать все':'Только с проблемами')+'</button>':'')+
    '<button class="bt" data-a="test" style="border:1px solid #C9D2DC"'+(RUN||!go?' disabled':'')+'>Тест: первая работа без Submit</button>'+
    '<button class="pb" data-a="go"'+(RUN||!go?' disabled':'')+'>Отправить '+go+' отчётов</button>';
}
function draw(){
  if(!document.getElementById(ID))return;
  drawTop();
  if(ROWS.length&&!FILES.length){TB.innerHTML='<div style="margin:30px auto;max-width:640px;border:3px dashed #9FB0C3;border-radius:14px;padding:40px;text-align:center;font-size:17px;color:#33404F">Перетащите сюда фото с обхода (все сразу)<br><span class="m">или нажмите «Выбрать папку с фото» сверху.<br>Переименовывать ничего не нужно: фото «16. MF-A02 P.jpg» само встанет к работе с s/n MF-A02.</span></div>';return;}
  if(!ROWS.length){TB.innerHTML='<div class="m" style="padding:20px">'+esc(MSG||'Читаю PMS…')+'</div>';return;}
  var h='<table><tr><th></th><th>Работа PMS</th><th>Фитинг (из VMA)</th><th>Фото</th><th>Последний раз</th><th>Статус</th></tr>';
  PLAN.forEach(function(p){
    var j=p.j,s=ST[j.id];
    if(FILTER&&FILES.length&&p.files.length&&!lack(p))return;
    var L=lack(p),cl=!FILES.length?'':!p.files.length?'r':L>0?'o':L<0?'v':'g',
      cnt=!FILES.length?'':'<div class="cnt '+cl+'">'+p.files.length+' из '+need(j)+(cl==='r'?' — нет фото':L>0?' — не хватает '+L:L<0?' — лишних '+(-L):' ✓')+'</div>';
    h+='<tr class="row-'+cl+'"><td><input type="checkbox" data-tick="'+j.id+'"'+(TICK[j.id]?' checked':'')+(!p.files.length||RUN?' disabled':'')+' aria-label="Отправить" style="width:18px;height:18px"></td>'+
      '<td><b>'+esc(title(j))+'</b>'+(j.queue==='1'?' <span class="lb">IN QUEUE</span>':'')+'<div class="m">'+esc(j.period)+(j.location?' · '+esc(j.location):'')+'</div></td>'+
      '<td>'+(p.key&&!S.keys['j'+j.id]&&serial(j)?'<b>'+esc(p.key)+'</b>':'<input class="k" data-key="'+j.id+'" value="'+esc(p.key)+'" placeholder="нет S/N" aria-label="Ключ"'+(RUN?' disabled':'')+'>')+'</td>'+
      '<td>'+cnt+(p.files.length||p.out.length?p.files.map(function(f){return '<span class="ph"><a data-view="'+esc(f.name)+'" title="Открыть фото">'+esc(f.name)+'</a>'+(RUN?'':'<button data-x="'+esc(j.id+'|'+f.name)+'" title="Убрать из этой работы" aria-label="Убрать '+esc(f.name)+'">✕</button>')+'</span>';}).join('')+
        p.out.map(function(f){return '<span class="ph off"><a data-view="'+esc(f.name)+'">'+esc(f.name)+'</a>'+(RUN?'':'<button data-x="'+esc(j.id+'|'+f.name)+'" title="Вернуть" aria-label="Вернуть '+esc(f.name)+'">↩</button>')+'</span>';}).join(''):'<span class="m">—</span>')+'</td>'+
      '<td>'+esc(j.lastDone||'')+'</td><td><span class="st2 '+(s?s.c:'')+'" data-st="'+j.id+'">'+esc(s?s.t:(p.files.length?'готово':''))+'</span></td></tr>';
  });
  h+='</table>';
  if(LOOSE.length)h+='<div style="margin-top:10px;background:#FEF0C7;border-radius:8px;padding:8px 10px;font-size:13px"><b>Фото без работы ('+LOOSE.length+'):</b> '+esc(LOOSE.map(function(f){return f.name;}).join(', '))+'<div class="m">Впишите ключ у нужной работы (часть имени фото, например «Fwd Horizontal rollers»), и фото встанут туда.</div></div>';
  if(!PLAN.length)h='<div class="m" style="padding:20px">В PMS нет работ, где в названии есть «'+esc(S.group)+'». Поправьте слово сверху.</div>';
  TB.innerHTML=h;
}
R.addEventListener('click',function(e){
  var x=e.target.closest('[data-x],[data-view]');
  if(x&&x.dataset.x!==undefined){if(RUN)return;EX[x.dataset.x]=!EX[x.dataset.x];var tb=R.querySelector('.bd'),y=tb.scrollTop;match();draw();tb.scrollTop=y;return;}
  if(x&&x.dataset.view!==undefined){var f=FILES.find(function(z){return z.name===x.dataset.view;});if(f){var u=URL.createObjectURL(f),w=window.open(u,'_blank');setTimeout(function(){URL.revokeObjectURL(u);},120000);if(!w)alert('Firefox не дал открыть окно — разрешите всплывающие окна для vma.');}return;}
  var t=e.target.closest('[data-a]');if(!t||t.disabled)return;var a=t.dataset.a;
  if(a==='ff'){FILTER=FILTER?'':'bad';draw();return;}
  if(a==='close'){if(RUN&&!confirm('Остановить и закрыть?'))return;STOP=true;R.remove();return;}
  if(a==='dir')R.querySelector('[data-dir]').click();
  if(a==='many')R.querySelector('[data-many]').click();
  if(a==='reload')loadJobs(true).then(function(){match();draw();}).catch(function(x){MSG='Не прочитал PMS: '+x.message;draw();});
  if(a==='stop'){STOP=true;t.textContent='Останавливаю после этой работы…';}
  if(a==='test')run(true);
  if(a==='go')run(false);
});
R.addEventListener('change',function(e){
  var d=e.target.dataset;
  if(d.dir!==undefined||d.many!==undefined){FILES=[];take(e.target.files);e.target.value='';return;}
  if(d.tick){TICK[d.tick]=e.target.checked;drawTop();return;}
  if(d.key){S.keys['j'+d.key]=clean(e.target.value);save();match();draw();return;}
  if(d.k){S[d.k]=e.target.value;if(d.k==='date')S.dateSet=NOW.toDateString();save();if(d.k==='group')match();draw();}
});
function take(list){FILES=FILES.concat([].slice.call(list).filter(function(f){return isPhoto(f.name)&&!FILES.some(function(x){return x.name===f.name&&x.size===f.size;});}));TICK={};ST={};match();draw();}
R.addEventListener('dragover',function(e){e.preventDefault();R.style.outline='4px dashed #107C10';});
R.addEventListener('dragleave',function(e){if(e.target===R)R.style.outline='';});
R.addEventListener('drop',function(e){e.preventDefault();R.style.outline='';if(!RUN&&e.dataTransfer&&e.dataTransfer.files.length)take(e.dataTransfer.files);});
document.addEventListener('keydown',function onKey(e){if(!document.getElementById(ID)){document.removeEventListener('keydown',onKey,true);return;}if(R.contains(e.target))e.stopPropagation();},true);
draw();
try{await loadJobs(false);}catch(e){MSG='Не прочитал PMS: '+e.message;}
match();draw();
})();
