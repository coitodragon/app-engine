/* Weekly Maintenance Report over VMA (F.MAR.1 style mail, the user's own format, 21.12.2026).
   Reads only (GET): defects  dfct/dfmgmt?action=view (list) and ?action=update&id= (Remarks with progress blocks);
                     work plan servlet/FormBuilder?action=listAllFBForms&FBDefId=20 (F.SAF.2 list) and showFBForm&FBReportId= (tasks).
   Writes nothing to VMA: a defect status is copied as a block and pasted into Remarks in VMA by the user.
   The mail is assembled from blocks (defects, work plan of the week, last mail, typed) and copied as text. */
(async function(){
var ID='wmr',old=document.getElementById(ID);if(old){old.remove();return;}
var ROOT='/'+(location.pathname.split('/')[1]||'vma'),DF=location.origin+ROOT+'/dfct/dfmgmt',FB=location.origin+ROOT+'/servlet/FormBuilder';
var KEY='wmr1',LKEY='wmr1last';
var MON=['January','February','March','April','May','June','July','August','September','October','November','December'];
function esc(s){return String(s==null?'':s).replace(/[&<>"']/g,function(c){return {'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c];});}
function pad(n){return (n<10?'0':'')+n;}
function clean(s){return String(s||'').replace(/\s+/g,' ').trim();}
function dmy(d){return pad(d.getDate())+'/'+pad(d.getMonth()+1)+'/'+d.getFullYear();}
function parseDmy(s){var m=String(s||'').match(/(\d{1,2})[\/.](\d{1,2})[\/.](\d{4})/);return m?new Date(+m[3],+m[2]-1,+m[1]):null;}
function isoWeek(d){var t=new Date(d.getFullYear(),d.getMonth(),d.getDate());t.setDate(t.getDate()+3-((t.getDay()+6)%7));var w1=new Date(t.getFullYear(),0,4);return {w:1+Math.round(((t-w1)/864e5-3+((w1.getDay()+6)%7))/7),y:t.getFullYear()};}
function friday(d){var t=new Date(d.getFullYear(),d.getMonth(),d.getDate());t.setDate(t.getDate()+(4-((t.getDay()+6)%7)));return t;}
function lsGet(k){try{return JSON.parse(localStorage.getItem(k)||'null');}catch(e){return null;}}
function lsSet(k,v){try{localStorage.setItem(k,JSON.stringify(v));}catch(e){}}

/* ---------- VMA reads ---------- */
function decode(r,b){
  var head=new TextDecoder('iso-8859-1').decode(b.slice(0,4096));
  var cs=((r.headers.get('content-type')||'').match(/charset=["']?([\w-]+)/i)||head.match(/charset=["']?([\w-]+)/i)||[])[1]||'utf-8';
  try{return new TextDecoder(cs).decode(b);}catch(e){return new TextDecoder('utf-8').decode(b);}
}
async function get(url){
  var u=new URL(url,location.href);
  if(u.origin!==location.origin||!/\/(dfct\/dfmgmt|servlet\/FormBuilder)$/.test(u.pathname))throw new Error('unexpected request');
  if(/dfmgmt$/.test(u.pathname)&&!/^(view|update)$/.test(u.searchParams.get('action')||''))throw new Error('unexpected request');
  if(/FormBuilder$/.test(u.pathname)&&!/^(listAllFBForms|showFBForm)$/.test(u.searchParams.get('action')||''))throw new Error('unexpected request');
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
async function pool(items,fn,par){var next=0;async function w(){while(next<items.length){var it=items[next++];await fn(it);}}var ws=[];for(var i=0;i<Math.min(par,items.length);i++)ws.push(w());await Promise.all(ws);}
var VSL=null,VKEY='wmr1vsl';
/* vessel id (vslid): the page open now, then the saved one, then Defect Management, then the F.SAF.2 list
   (report ids start with it: 622x34025), last — ask once. 22.12: live VMA gave no vslid on dfmgmt?action=view */
async function findVessel(){
  var pick=function(t){var m=String(t||'').match(/vslid(?:=|"\s*value="|'\s*value=')(\d{1,6})/i);return m?m[1]:null;};
  var v=new URL(location.href).searchParams.get('vslid');
  if(!v){var i=document.querySelector('input[name="vslid"],input#vslid');v=i&&/^\d+$/.test(i.value)?i.value:null;}
  if(!v)v=lsGet(VKEY);
  if(!v){try{var d0=await get(DF+'?action=view');var i0=d0.querySelector('input[name="vslid"]');v=(i0&&/^\d+$/.test(i0.value)&&i0.value)||pick(d0.documentElement.innerHTML);}catch(e){}}
  if(!v){try{var d1=await get(FB+'?action=listAllFBForms&FBDefId=20&FBApp=SAFETY&isLib=false');var m=d1.documentElement.innerHTML.match(/FBReportId=(\d{1,6})x\d+/);v=m?m[1]:null;}catch(e){}}
  if(!v){var a=prompt('Номер судна в VMA (vslid) — его видно в адресе страницы Defect Management, например vslid=622:','');v=a&&a.trim().match(/^\d{1,6}$/)?a.trim():null;}
  if(!v)throw new Error('Не нашёл номер судна (vslid) — откройте в VMA Defect Management и нажмите ↻');
  lsSet(VKEY,v);return v;
}
async function readDefects(){
  if(!VSL)VSL=await findVessel();
  var doc=await get(DF+'?action=view&vslid='+encodeURIComponent(VSL)+'&sortby=report_date&sortdir=desc&handled_by=&reported_by_type=&reported_by_id=&reported_by_text=&pstatus=P&pstatus=U&pstatus=R&type=');
  var out=[],seen={};
  doc.querySelectorAll('tr').forEach(function(tr){
    var td=tr.querySelectorAll(':scope>td');if(td.length<8)return;
    var no=clean(td[0].textContent);if(!/^[A-Z]{1,3}-\d+\/\d{2}$/.test(no)||seen[no])return;
    var a=tr.querySelector('a[href*="action=update"]');var id=a?new URL(a.getAttribute('href'),DF).searchParams.get('id'):null;if(!id)return;
    seen[no]=1;out.push({no:no,id:id,date:clean(td[1].textContent),by:clean(td[2].textContent),handled:clean(td[3].textContent),desc:clean(td[4].textContent),due:clean(td[5].textContent),status:clean(td[6].textContent),type:clean(td[7].textContent)});
  });
  return out;
}
/* Remarks: description, "++++", blocks "- Progress of Work: …" separated by a line of "=" (newest last) */
function parseRemarks(txt){
  var t=String(txt||'').replace(/\r\n?/g,'\n'),i=t.indexOf('++++'),head=i<0?'':t.slice(0,i).trim(),rest=i<0?t:t.slice(i+4);
  var blocks=rest.split(/\n\s*={6,}\s*\n?/).map(function(b){
    var f={},key=null;
    b.split('\n').forEach(function(l){
      var m=l.match(/^\s*-\s*(Progress of Work|Reason for Delay[^:]*|Planning of Job|Expected Completion|Extension required)\s*:\s*(.*)$/i);
      if(m){key=/^progress/i.test(m[1])?'pr':/^reason/i.test(m[1])?'reason':/^planning/i.test(m[1])?'plan':/^expected/i.test(m[1])?'exp':'ext';f[key]=m[2].trim();}
      else if(key&&l.trim())f[key]+='\n'+l.trim();
    });
    return f;
  }).filter(function(f){return f.pr!=null||f.plan!=null;});
  return {head:head,blocks:blocks};
}
async function readDefect(d){
  var doc=await get(DF+'?vslid='+encodeURIComponent(VSL)+'&action=update&id='+encodeURIComponent(d.id));
  var de=doc.querySelector('input[name="description"]'),rm=doc.querySelector('textarea[name="remarks"]');
  if(!rm)throw new Error('нет Remarks');
  d.full=clean(de&&de.value)||d.desc;d.remarks=rm.value||rm.textContent||'';var p=parseRemarks(d.remarks);d.blocks=p.blocks;d.last=p.blocks[p.blocks.length-1]||null;
}
async function readWorkPlans(from,to){
  var doc=await get(FB+'?action=listAllFBForms&FBDefId=20&FBApp=SAFETY&isLib=false'),reps=[],seen={};
  doc.querySelectorAll('tr').forEach(function(tr){
    var a=tr.querySelector('a[href*="FBReportId="]');if(!a)return;
    var m=(a.getAttribute('href')||'').match(/FBReportId=([\w]+)/);if(!m||seen[m[1]])return;
    var td=[].map.call(tr.querySelectorAll(':scope>td'),function(x){return clean(x.textContent);});
    var dt=null;td.some(function(x){dt=parseDmy(x);return !!dt;});if(!dt||dt<from||dt>to)return;
    seen[m[1]]=1;reps.push({id:m[1],date:dt});
  });
  var tasks={},n=0;
  await pool(reps,async function(r){
    try{
      var f=await get(FB+'?action=showFBForm&FBReportId='+encodeURIComponent(r.id)+'&crud=update');
      f.querySelectorAll('textarea[id^="wtask_loop"]').forEach(function(ta){
        var k=ta.id.replace('wtask_loop',''),cn=f.getElementById('wcn_loop'+k),dp=f.getElementById('wdept_loop'+k);
        var num=clean(cn&&cn.value),text=clean(ta.value||ta.textContent);if(!text||!/^1\./.test(num))return;
        var depts=dp?[].filter.call(dp.options,function(o){return o.selected;}).map(function(o){return clean(o.textContent);}):[];
        /* group 1 = deck side; the user: everything except accommodation cleaning and galley routine */
        if(depts.length&&depts.every(function(x){return /^(galley|accommodation)$/i.test(x);}))return;
        if(/galley.*routine|routine.*galley|cleaning of accommodation|accommodation cleaning/i.test(text))return;
        var key=text.toLowerCase();var t=tasks[key]||(tasks[key]={text:text,days:{},num:num});t.days[dmy(r.date)]=1;
      });
    }catch(e){n++;}
  },3);
  var L=Object.keys(tasks).map(function(k){var t=tasks[k];t.dates=Object.keys(t.days).sort(function(a,b){return parseDmy(a)-parseDmy(b);});return t;});
  L.sort(function(a,b){return parseDmy(b.dates[b.dates.length-1])-parseDmy(a.dates[a.dates.length-1])||a.text.localeCompare(b.text);});
  return {tasks:L,forms:reps.length,failed:n};
}

/* ---------- the mail: parse the last one, compose this one ---------- */
var SECS=[['bb','BB. Deck works done this Week','========================'],['cc','CC. Deck Works Planned for next Week','=============================='],['dd','DD. Defects Progress','================']];
function parseMail(txt){
  var t=String(txt||'').replace(/\r\n?/g,'\n');if(!/BB\.\s*Deck works done/i.test(t))return null;
  var m={intro:'',vessel:'',aa:{name:'',date:'',dept:''},bb:[],cc:[],dd:[],remarks:'',sign:''};
  var iv=t.search(/^\s*Vessel\s*:/im);m.intro=iv>0?t.slice(0,iv).replace(/\s+$/,''):'';
  var v=t.match(/^\s*Vessel\s*:\s*(.+)$/im);m.vessel=v?v[1].trim():'';
  var aa=t.match(/AA\.[^\n]*\n[=\s]*\n?([\s\S]*?)(?=\n\s*BB\.)/i);
  if(aa){var g=function(k){var x=aa[1].match(new RegExp('^\\s*'+k+'\\s*:\\s*(.*)$','im'));return x?x[1].trim():'';};m.aa={name:g('Name'),date:g('Date'),dept:g('Department')};}
  function items(re,stop){
    var s=t.match(re);if(!s)return [];var body=t.slice(s.index+s[0].length),e=body.search(stop);body=(e<0?body:body.slice(0,e)).replace(/^\s*=+\s*$/m,'');
    var out=[],cur=null;
    body.split('\n').forEach(function(l){
      var x=l.match(/^\s*(?:\d+\s*[.)]|[-•])\s*(.*)$/);
      if(x){if(cur)out.push(cur);cur=x[1].trim();}
      else if(l.trim()&&!/^=+$/.test(l.trim())){cur=cur==null?l.trim():cur+' '+l.trim();}
    });
    if(cur)out.push(cur);
    return out.map(function(s){return s.replace(/\s+/g,' ').trim();}).filter(Boolean);
  }
  m.bb=items(/BB\.[^\n]*\n/i,/\n\s*CC\./i);m.cc=items(/CC\.[^\n]*\n/i,/\n\s*DD\./i);m.dd=items(/DD\.[^\n]*\n/i,/\n\s*REMARKS\s*:/i);
  var r=t.match(/REMARKS\s*:\s*\n([\s\S]*?)(?=\n\s*Thank you|$)/i);m.remarks=r?r[1].trim():'';
  var si=t.search(/^\s*Thank you/im);m.sign=si>=0?t.slice(si).trim():'';
  return m;
}
function subject(){var d=parseDmy(M.date)||new Date(),w=M.week||isoWeek(d).w;return (M.prefix||M.vessel||'VESSEL')+' / Weekly Maintenance Report_WK '+w+'-'+d.getFullYear()+' / '+pad(d.getDate())+'-'+MON[d.getMonth()]+'-'+d.getFullYear();}
function compose(){
  var L=[];
  L.push((M.intro||'Dear all,\n\nGood day,\n\nPlease find attached weekly maintenance report for your perusal.').replace(/\s+$/,''),'','');
  L.push('Vessel: '+(M.vessel||''),'Date: '+M.date,'Week No.: '+M.week,'');
  L.push('AA. Last Superintendent Visit','======================','Name: '+M.aa.name,'Date: '+M.aa.date,'Department: '+M.aa.dept,'');
  SECS.forEach(function(s){L.push(s[1],s[2]);var it=M[s[0]].map(function(x){return x.t.trim();}).filter(Boolean);it.forEach(function(x,i){L.push((i+1)+'. '+x);});if(!it.length)L.push('Nil');L.push('','');});
  L.pop();L.push('REMARKS:',(M.remarks||'').trim()||'Nil','','');
  L.push((M.sign||'Thank you and Best Regards.').trim());
  return L.join('\n');
}

/* ---------- state ---------- */
var NOW=new Date(),FRI=friday(NOW);
function fresh(last){
  var p=last?parseMail(last):null,d=FRI;
  return {date:dmy(d),week:isoWeek(d).w,prefix:'',vessel:p?p.vessel:'',intro:p?p.intro:'',aa:p?p.aa:{name:'',date:'',dept:''},
    bb:[],cc:[],dd:[],remarks:'Nil',sign:p?p.sign:'',from:p?{bb:p.bb,cc:p.cc,dd:p.dd}:null,dd_ids:{}};
}
var M=lsGet(KEY);
if(!M||!M.aa){M=fresh(lsGet(LKEY));}
function save(){lsSet(KEY,M);}
function item(t,src){return {t:t,src:src};}
var DEFS=null,WP=null,TAB='def',DLG=null,BUSY=false,STF={P:1,U:1,R:1},ONLYDD=false,Q='';
/* defects with Remarks are kept as a copy (wmr1defs): opening reads nothing from VMA, ↻ reads them again */
var DKEY='wmr1defs',DAT=0,DLOAD=false;
/* search: every word must be found (number, description, type, whole Remarks for defects) */
function hit(text){var w=Q.toLowerCase().split(/\s+/).filter(Boolean);if(!w.length)return true;var t=String(text||'').toLowerCase();return w.every(function(x){return t.indexOf(x)>=0;});}

/* defect → text for each section */
function prText(f){if(!f||f.pr==null)return '';var p=clean(f.pr);if(/^100\s*%$|^completed$/i.test(p))return 'Completed.';var n=p.match(/(\d+)\s*%/);return n?(n[1]+' % Completed.'):p;}
function defLine(d,kind){
  var desc=(d.full||d.desc).replace(/\s*\.$/,'')+'.',f=d.last,pt=prText(f),plan=f&&f.plan?clean(f.plan):'';
  if(kind==='cc')return d.no+' - '+desc+(pt&&!/^Completed/.test(pt)?' - '+pt:'')+' - '+(plan||'To be continued.');
  if(kind==='bb')return d.no+' - '+desc+(pt?' - '+pt:'');
  return d.no+' - '+desc+(pt?' - '+pt:'')+(plan?' - '+plan:'');
}
/* unfinished = a progress under 100 %, or Pending / in progress / continue; a line without any progress is left alone */
function unfinished(t){var n=t.match(/(\d+)\s*%/);if(n)return +n[1]<100;if(/^(defect\s+)?[A-Z]{1,3}-\d+\/\d{2}/i.test(t.trim()))return !/completed\.?\s*$/i.test(t);return /\b(pending|in progress|to be continued|continue)\b/i.test(t);}

/* ---------- UI ---------- */
var R=document.createElement('div');R.id=ID;
var css='#wmr{position:fixed;inset:0;z-index:2147483646;background:#F4F6F8;color:#16202B;font:14px/1.35 Arial,Helvetica,sans-serif;display:flex;flex-direction:column;text-align:left}'+
'#wmr *{box-sizing:border-box;font-family:inherit}'+
'#wmr .hd{display:flex;flex-wrap:wrap;gap:8px;align-items:center;padding:10px 16px;background:#00007F;color:#fff}'+
'#wmr .hd b.t{font-size:18px;margin-right:6px}'+
'#wmr .hd input{height:32px;border:0;border-radius:6px;padding:0 8px;font-size:14px;color:#16202B}'+
'#wmr .b{height:32px;padding:0 11px;border-radius:6px;border:1px solid #C9D2DC;background:#fff;color:#16202B;cursor:pointer;white-space:nowrap;font-size:13px}'+
'#wmr .hd .b{border:0;height:34px;font-size:14px}#wmr .b.go{background:#FFD54F;font-weight:bold}#wmr .b.on{background:#00007F;color:#fff;border-color:#00007F}#wmr .b:disabled{opacity:.45;cursor:default}'+
'#wmr .msg{padding:7px 16px;font-size:13px;background:#EEF3FA;color:#22324A;border-bottom:1px solid #DCE3EA}#wmr .msg.err{background:#FDE7E5;color:#8C1D13}'+
'#wmr .bd{flex:1;overflow:auto;display:flex;gap:14px;padding:14px 16px;align-items:flex-start}'+
'#wmr .lc{flex:1;min-width:0;display:flex;flex-direction:column;gap:10px}#wmr .rc{width:520px;flex:none;display:flex;flex-direction:column;gap:10px}'+
'#wmr .cd{background:#fff;border:1px solid #DCE3EA;border-radius:10px;padding:10px 12px;display:flex;flex-direction:column;gap:7px}'+
'#wmr .sh{display:flex;align-items:center;gap:8px;flex-wrap:wrap}#wmr .sh b{font-size:15px}#wmr .sh .hn{flex:1;min-width:120px;font-size:12px;color:#4A5868}'+
'#wmr .it{display:flex;gap:6px;align-items:flex-start}#wmr .it .n{width:22px;text-align:right;color:#4A5868;padding-top:7px;font-size:13px}'+
'#wmr textarea{flex:1;min-height:46px;border:1px solid #C9D2DC;border-radius:6px;padding:6px 8px;font-size:13px;line-height:1.35;resize:vertical}'+
'#wmr .tg{font-size:11px;font-weight:bold;border-radius:999px;padding:3px 8px;margin-top:6px;white-space:nowrap}'+
'#wmr .t-dd{background:#E8EDFB;color:#1F3A8A}#wmr .t-wp{background:#E3F4E8;color:#1D6B36}#wmr .t-last{background:#FEF0C7;color:#93370D}#wmr .t-man{background:#EEF1F4;color:#4A5868}'+
'#wmr .x{width:30px;height:30px;padding:0;margin-top:3px}'+
'#wmr .g3{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:8px}#wmr label.f{display:flex;flex-direction:column;gap:3px;font-size:12px;color:#4A5868}'+
'#wmr label.f input,#wmr .in{height:32px;border:1px solid #C9D2DC;border-radius:6px;padding:0 8px;font-size:13px;color:#16202B}'+
'#wmr .tabs{display:flex;gap:2px;border-bottom:1px solid #DCE3EA;margin:-10px -12px 0;padding:6px 6px 0}#wmr .tabs button{height:34px;padding:0 10px;border:0;background:#fff;cursor:pointer;font-size:13px;color:#4A5868;border-bottom:3px solid transparent}#wmr .tabs button.on{color:#16202B;font-weight:bold;border-bottom-color:#00007F}'+
'#wmr .row{border-top:1px solid #EEF1F4;padding:8px 0;display:flex;flex-direction:column;gap:5px}#wmr .row .l1{display:flex;gap:8px;align-items:center;font-size:13px;flex-wrap:wrap}'+
'#wmr .pl{font-size:11px;font-weight:bold;border-radius:999px;padding:2px 8px}#wmr .sP{background:#FCE4EC;color:#9C1F4A}#wmr .sU{background:#FEF0C7;color:#93370D}#wmr .sR{background:#E8EDFB;color:#1F3A8A}'+
'#wmr .bt{display:flex;gap:6px;flex-wrap:wrap}#wmr .bt .b{height:28px;font-size:12px;padding:0 9px}#wmr .mut{color:#4A5868;font-size:12px}'+
'#wmr .dlg{position:absolute;inset:0;z-index:10;background:rgba(22,32,43,.45);display:flex;align-items:flex-start;justify-content:center;padding:24px;overflow:auto}'+
'#wmr .dlg>div{background:#fff;border-radius:12px;padding:16px 18px;max-width:900px;width:100%;display:flex;flex-direction:column;gap:10px}'+
'#wmr pre{white-space:pre-wrap;font:12px/1.5 Consolas,monospace;background:#F7F8FA;border-radius:8px;padding:8px 10px;margin:0}'+
'#wmr .kv{display:grid;grid-template-columns:170px minmax(0,1fr);gap:7px 10px;align-items:center;font-size:13px}';
R.innerHTML='<style>'+css+'</style>'+
'<div class="hd"><b class="t">Weekly Maintenance Report</b>'+
'<label style="font-size:13px">Неделя <input data-h="week" style="width:52px;font-weight:bold"></label><label style="font-size:13px">Дата <input data-h="date" style="width:110px"></label>'+
'<input data-h="subj" readonly aria-label="Тема" style="flex:1;min-width:300px;font-size:13px">'+
'<button class="b" data-a="csubj">Копировать тему</button><button class="b go" data-a="cmail">Копировать письмо</button><button class="b" data-a="close">Закрыть ✕</button></div>'+
'<div class="msg" data-m="1">Загружаю…</div><div class="bd" data-b="1"></div><div data-d="1"></div>';
document.body.appendChild(R);
var $=function(s){return R.querySelector(s);};
function say(t,err){var m=$('[data-m]');m.textContent=t;m.className='msg'+(err?' err':'');}
function copy(text,what){
  var ta=document.createElement('textarea');ta.value=text;ta.style.cssText='position:fixed;left:-9999px;top:0';R.appendChild(ta);ta.focus();ta.select();
  var ok=false;try{ok=document.execCommand('copy');}catch(e){}ta.remove();
  if(!ok&&navigator.clipboard&&window.isSecureContext){navigator.clipboard.writeText(text);ok=true;}
  say(ok?(what+' скопировано — вставьте Ctrl+V'):'Не удалось скопировать — выделите текст в окне и Ctrl+C',!ok);return ok;
}
var SRC={dd:'из DD',wp:'Work plan',last:'из прошлого',man:'вручную'};
function secHtml(k,title,hint,btn){
  var it=M[k].map(function(x,i){return '<div class="it"><span class="n">'+(i+1)+'.</span><textarea data-e="'+k+'" data-i="'+i+'" aria-label="Пункт '+(i+1)+'">'+esc(x.t)+'</textarea><span class="tg t-'+x.src+'">'+SRC[x.src]+'</span><button class="b x" data-del="'+k+'" data-i="'+i+'" aria-label="Убрать">✕</button></div>';}).join('');
  return '<div class="cd"><div class="sh"><b>'+title+'</b><span class="hn">'+hint+'</span>'+btn+'<button class="b" data-add="'+k+'">+ Вручную</button></div>'+(it||'<span class="mut">Пусто — в письме будет «Nil».</span>')+'</div>';
}
function render(){
  $('[data-h=week]').value=M.week;$('[data-h=date]').value=M.date;$('[data-h=subj]').value=subject();
  var F=M.from;
  var left='<div class="cd"><div class="sh"><b>AA. Last Superintendent Visit</b><span class="hn">из прошлого письма — поправьте, если был новый визит</span></div><div class="g3">'+
    '<label class="f">Name<input data-aa="name" value="'+esc(M.aa.name)+'"></label><label class="f">Date<input data-aa="date" value="'+esc(M.aa.date)+'"></label><label class="f">Department<input data-aa="dept" value="'+esc(M.aa.dept)+'"></label></div></div>'+
    secHtml('bb','BB. Deck works done this Week','из дефектов, Work plan, прошлого письма или своими словами','<button class="b" data-a="lastcc"'+(F&&F.cc.length?'':' disabled')+' title="Пункты CC прошлого письма — то, что планировали на эту неделю">Взять CC из прошлого письма</button>')+
    secHtml('cc','CC. Deck Works Planned for next Week','незавершённое — с «- To be continued.»','<button class="b" data-a="carry">Перенести незавершённое из BB</button>')+
    secHtml('dd','DD. Defects Progress','строки из VMA: описание + последний Progress и Planning','<button class="b" data-a="ddsync"'+(DEFS?'':' disabled')+' title="Пересобрать строки DD у отмеченных дефектов из VMA">Обновить из VMA</button>')+
    '<div class="cd"><div class="sh"><b>REMARKS</b><span class="hn">события недели (якорь, порт…) или Nil</span></div><textarea data-r="1" style="min-height:60px">'+esc(M.remarks)+'</textarea></div>'+
    '<div class="cd"><div class="sh"><b>Шапка и подпись</b><span class="hn">из прошлого письма; Vessel — '+esc(M.vessel||'—')+'</span><button class="b" data-a="paste">Вставить прошлое письмо…</button><button class="b" data-a="preview">Посмотреть письмо</button><button class="b" data-a="newweek" title="Начать письмо следующей недели: это письмо станет «прошлым»">Новая неделя</button></div></div>';
  var tabs='<div class="tabs"><button class="'+(TAB==='def'?'on':'')+'" data-tab="def">Дефекты VMA'+(DEFS?' · '+DEFS.length:'')+'</button><button class="'+(TAB==='wp'?'on':'')+'" data-tab="wp">Work plan за неделю'+(WP?' · '+WP.tasks.length:'')+'</button><button class="'+(TAB==='last'?'on':'')+'" data-tab="last">Прошлое письмо</button></div>';
  var right='<input data-q="1" class="in" type="search" placeholder="Поиск по работам: слова, номер дефекта…" aria-label="Поиск" value="'+esc(Q)+'" style="margin-top:8px">',cnt=0;
  if(TAB==='def'){
    right+='<div class="bt" style="padding-top:8px">'+[['P','Pending'],['U','Underway'],['R','Reopen']].map(function(s){return '<button class="b'+(STF[s[0]]?' on':'')+'" data-stf="'+s[0]+'">'+s[1]+'</button>';}).join('')+
      '<button class="b'+(ONLYDD?' on':'')+'" data-a="onlydd">Только в DD</button><button class="b" data-a="rdef">↻</button><a class="b" style="display:inline-flex;align-items:center;text-decoration:none" target="_blank" href="'+esc(location.origin+ROOT+'/dfct/dfmgmt?action=add&vslid='+encodeURIComponent(VSL||''))+'">+ Новый дефект в VMA ↗</a></div>';
    if(DAT&&!DLOAD){var dd=new Date(DAT),old=Date.now()-DAT>864e5;right+='<div class="mut" style="padding:4px 0;'+(old?'color:#7F3D00;background:#FFE2BD;border-radius:4px;padding:2px 6px':'')+'">дефекты: копия от '+pad(dd.getDate())+'.'+pad(dd.getMonth()+1)+' '+pad(dd.getHours())+':'+pad(dd.getMinutes())+(old?' — старше суток, нажмите ↻':'')+'</div>';}
    if(!DEFS)right+='<div class="mut" style="padding:10px 0">'+(DLOAD?'читаю…':'Копии дефектов на этом ПК нет — нажмите <b>↻</b>: прочитаю дефекты и их Remarks из VMA, по одному.')+'</div>';
    else right+=DEFS.filter(function(d){var s=d.status[0];return STF[s]&&(!ONLYDD||M.dd_ids[d.no])&&hit([d.no,d.full,d.desc,d.type,d.status,d.remarks].join(' '))&&++cnt;}).map(function(d){
      var p=d.last&&d.last.pr!=null?esc(clean(d.last.pr)):'—',inDD=!!M.dd_ids[d.no];
      return '<div class="row"><div class="l1"><b>'+esc(d.no)+'</b><span class="pl s'+esc(d.status[0])+'">'+esc(d.status)+'</span><span class="mut">'+esc(d.type)+' · до '+esc(d.due)+'</span><b style="margin-left:auto">'+p+'</b></div>'+
        '<div style="font-size:13px">'+esc(d.full||d.desc)+(d.err?' <span class="mut" style="color:#B42318">(нет Remarks: '+esc(d.err)+')</span>':'')+'</div>'+
        '<div class="bt"><button class="b" data-dbb="'+esc(d.no)+'">+ BB</button><button class="b" data-dcc="'+esc(d.no)+'">+ CC</button><button class="b'+(inDD?' on':'')+'" data-ddd="'+esc(d.no)+'">'+(inDD?'✓ в DD':'+ DD')+'</button>'+
        '<button class="b" data-st="'+esc(d.no)+'" style="margin-left:auto">Статус для VMA →</button></div></div>';
    }).join('');
  }else if(TAB==='wp'){
    if(!WP)right+='<div class="mut" style="padding:10px 0">читаю Work plan…</div>';
    else right+='<div class="mut" style="padding-top:8px">F.SAF.2 '+esc(WP.range)+': форм '+WP.forms+(WP.failed?', не прочитано '+WP.failed:'')+'. Работы 1.x без уборки жилых помещений и рутины камбуза; одинаковые склеены.</div>'+
      WP.tasks.map(function(t,i){if(!hit(t.text))return '';cnt++;return '<div class="row"><div class="l1"><span style="flex:1">'+esc(t.text)+'</span><span class="mut">'+t.dates.map(function(x){return x.slice(0,5);}).join(', ')+'</span></div><div class="bt"><button class="b" data-wbb="'+i+'">+ BB</button><button class="b" data-wcc="'+i+'">+ CC</button></div></div>';}).join('')||'<div class="mut">Работ нет.</div>';
  }else{
    if(!F)right+='<div class="mut" style="padding:10px 0">Прошлого письма нет. Нажмите «Вставить прошлое письмо…» и вставьте текст письма за прошлую неделю.</div>';
    else right+=[['bb','BB'],['cc','CC'],['dd','DD']].map(function(s){return '<div style="padding-top:8px"><b>'+s[1]+'</b></div>'+(F[s[0]].map(function(t,i){if(!hit(t))return '';cnt++;return '<div class="row"><div style="font-size:13px">'+esc(t)+'</div><div class="bt"><button class="b" data-lbb="'+s[0]+':'+i+'">+ BB</button><button class="b" data-lcc="'+s[0]+':'+i+'">+ CC</button>'+(s[0]==='dd'?'':'')+'</div></div>';}).join('')||'<div class="mut">—</div>');}).join('');
  }
  if(Q&&(TAB!=='def'||DEFS)&&(TAB!=='wp'||WP)&&!cnt)right+='<div class="mut" style="padding:10px 0">По «'+esc(Q)+'» ничего не найдено.</div>';
  $('[data-b]').innerHTML='<div class="lc">'+left+'</div><div class="rc"><div class="cd">'+tabs+right+'</div></div>';
  if(DLG)renderDlg();else $('[data-d]').innerHTML='';
}
function renderDlg(){
  var h='';
  if(DLG.kind==='status'){
    var d=DEFS.find(function(x){return x.no===DLG.no;}),f=DLG.f;
    var block='==============================\n- Progress of Work: '+f.pr+'\n- Reason for Delay or not done as planned: '+f.reason+'\n- Planning of Job: '+f.plan+'\n- Expected Completion: '+f.exp+'\n- Extension required: '+f.ext;
    DLG.block=block;
    var hist=(d.blocks||[]).map(function(b,i){return '<pre>'+esc((i===d.blocks.length-1?'Последний\n':'')+'Progress: '+(b.pr||'')+'\nReason: '+(b.reason||'')+'\nPlanning: '+(b.plan||'')+'\nExpected: '+(b.exp||'')+' · Extension: '+(b.ext||''))+'</pre>';}).join('')||'<span class="mut">В Remarks ещё нет блоков статуса.</span>';
    var inp=function(k,l){return '<label for="wmr-'+k+'" style="color:#4A5868">'+l+'</label><input id="wmr-'+k+'" class="in" data-sf="'+k+'" value="'+esc(f[k])+'">';};
    h='<h3 style="margin:0;font-size:18px">'+esc(d.no)+' · статус для VMA <span class="mut">'+esc(d.status)+' · до '+esc(d.due)+'</span></h3><div>'+esc(d.full||d.desc)+'</div>'+
      '<b>Уже в VMA (Remarks)</b><div style="display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:8px">'+hist+'</div>'+
      '<b>Новый блок</b><div class="bt">'+['25%','50%','75%','90%','100%'].map(function(p){return '<button class="b'+(f.pr===p?' on':'')+'" data-pr="'+p+'">'+(p==='100%'?'Completed':p)+'</button>';}).join('')+'</div>'+
      '<div class="kv">'+inp('pr','Progress of Work')+inp('reason','Reason for Delay')+inp('plan','Planning of Job')+inp('exp','Expected Completion')+inp('ext','Extension required')+'</div>'+
      '<pre data-blk="1">'+esc(block)+'</pre>'+
      '<div class="bt"><button class="b go" data-a="cblock" style="height:36px">Копировать блок</button><a class="b" style="height:36px;display:inline-flex;align-items:center;text-decoration:none" target="_blank" href="'+esc(DF+'?vslid='+encodeURIComponent(VSL)+'&action=update&id='+encodeURIComponent(d.id))+'">Открыть дефект в VMA ↗</a>'+
      '<button class="b" data-a="reread" style="height:36px">↻ Перечитать из VMA</button><button class="b" data-a="dclose" style="height:36px;margin-left:auto">Закрыть</button></div>'+
      '<div class="mut">В VMA: вставьте блок в конец Remarks → Update. Потом «↻ Перечитать» — и строка DD возьмёт новый процент.</div>';
  }else if(DLG.kind==='paste'){
    h='<h3 style="margin:0;font-size:18px">Прошлое письмо</h3><div class="mut">Вставьте текст письма за прошлую неделю целиком (Dear all … подпись). Из него возьмутся шапка, AA, подпись и пункты BB / CC / DD для подсказок.</div>'+
      '<textarea data-pastebox="1" style="min-height:320px;font:12px/1.4 Consolas,monospace"></textarea><div class="bt"><button class="b go" data-a="pasteok" style="height:36px">Взять</button><button class="b" data-a="dclose" style="height:36px;margin-left:auto">Отмена</button></div>';
  }else if(DLG.kind==='preview'){
    h='<h3 style="margin:0;font-size:18px">Письмо</h3><div class="mut">Тема: '+esc(subject())+'</div><pre>'+esc(compose())+'</pre><div class="bt"><button class="b go" data-a="cmail" style="height:36px">Копировать письмо</button><button class="b" data-a="dclose" style="height:36px;margin-left:auto">Закрыть</button></div>';
  }
  $('[data-d]').innerHTML='<div class="dlg"><div>'+h+'</div></div>';
}
function findDef(no){return DEFS&&DEFS.find(function(d){return d.no===no;});}
function add(k,t,src){
  var key=t.replace(/\s+/g,' ').trim().toLowerCase();
  if(M[k].some(function(x){return x.t.replace(/\s+/g,' ').trim().toLowerCase()===key;})){say('Этот пункт уже есть в '+k.toUpperCase());return;}
  M[k].push(item(t,src));save();say('Добавлено в '+k.toUpperCase());render();
}

async function loadDefects(){
  if(DLOAD)return;DLOAD=true;DEFS=null;render();
  try{
    var L=await readDefects();say('Дефектов в VMA: '+L.length+' — читаю Remarks…');
    var n=0;await pool(L,async function(d){try{await readDefect(d);}catch(e){d.err=e.message;}n++;if(n%4===0)say('Читаю Remarks: '+n+' из '+L.length+'…');},3);
    DEFS=L;var bad=L.filter(function(d){return d.err;}).length;
    say('Дефектов: '+L.length+(bad?', Remarks не прочитаны у '+bad:'')+'. Неделя '+M.week+', письмо от '+M.date+'.',!!bad);
    DAT=Date.now();lsSet(DKEY,{at:DAT,vsl:VSL,list:L});
  }catch(e){var c=lsGet(DKEY);DEFS=c&&c.list?c.list:[];say('Дефекты: '+e.message+(c&&c.list?' — показываю копию':''),true);}
  DLOAD=false;render();
}
async function loadWP(){
  WP=null;var to=parseDmy(M.date)||FRI,from=new Date(to.getFullYear(),to.getMonth(),to.getDate()-6);
  try{WP=await readWorkPlans(from,new Date(to.getFullYear(),to.getMonth(),to.getDate(),23,59));WP.range=dmy(from).slice(0,5)+'–'+dmy(to).slice(0,5);}
  catch(e){WP={tasks:[],forms:0,failed:0,range:''};say('Work plan: '+e.message,true);}
  render();
}

/* ---------- events ---------- */
R.addEventListener('click',function(e){
  var b=e.target.closest('button');if(!b||b.disabled)return;var ds=b.dataset,a=ds.a;
  if(ds.tab){TAB=ds.tab;if(TAB==='wp'&&!WP)loadWP();render();return;}
  if(ds.stf){STF[ds.stf]=STF[ds.stf]?0:1;render();return;}
  if(ds.del){M[ds.del].splice(+ds.i,1);if(ds.del==='dd')M.dd_ids={};M.dd.forEach(function(x){var m=x.t.match(/^([A-Z]{1,3}-\d+\/\d{2})/);if(m)M.dd_ids[m[1]]=1;});save();render();return;}
  if(ds.add){M[ds.add].push(item('','man'));save();render();var t=R.querySelectorAll('[data-e="'+ds.add+'"]');if(t.length)t[t.length-1].focus();return;}
  if(ds.dbb){add('bb',defLine(findDef(ds.dbb),'bb'),'dd');return;}
  if(ds.dcc){add('cc',defLine(findDef(ds.dcc),'cc'),'dd');return;}
  if(ds.ddd){var d=findDef(ds.ddd);if(M.dd_ids[d.no]){delete M.dd_ids[d.no];M.dd=M.dd.filter(function(x){return x.t.indexOf(d.no)!==0;});save();render();}else{M.dd_ids[d.no]=1;add('dd',defLine(d,'dd'),'dd');}return;}
  if(ds.st){var q=findDef(ds.st),l=q.last||{};DLG={kind:'status',no:q.no,f:{pr:l.pr||'',reason:l.reason||'',plan:l.plan||'',exp:l.exp||'',ext:l.ext||'N/A'}};render();return;}
  if(ds.pr&&DLG){DLG.f.pr=ds.pr;if(ds.pr==='100%')DLG.f.reason=DLG.f.reason||'N/A';render();return;}
  if(ds.wbb!=null){add('bb',WP.tasks[+ds.wbb].text,'wp');return;}
  if(ds.wcc!=null){add('cc',WP.tasks[+ds.wcc].text,'wp');return;}
  if(ds.lbb||ds.lcc){var p=(ds.lbb||ds.lcc).split(':');add(ds.lbb?'bb':'cc',M.from[p[0]][+p[1]].replace(/\s*-\s*(To be continued|Continue)\.?\s*$/i,''),'last');return;}
  if(a==='close'){R.remove();}
  else if(a==='csubj')copy(subject(),'Тема');
  else if(a==='cmail'){if(copy(compose(),'Письмо')){lsSet(LKEY,compose());}}
  else if(a==='lastcc'){var n=0;M.from.cc.forEach(function(t){var x=t.replace(/\s*-\s*(To be continued|Continue)\.?\s*$/i,'');if(!M.bb.some(function(y){return y.t===x;})){M.bb.push(item(x,'last'));n++;}});save();say('В BB взято из прошлого CC: '+n+'. Поправьте проценты.');render();}
  else if(a==='carry'){var c=0;M.bb.forEach(function(x){if(!x.t.trim()||!unfinished(x.t))return;var t=x.t.replace(/\s*-\s*To be continued\.?\s*$/i,'')+' - To be continued.';if(!M.cc.some(function(y){return y.t===t;})){M.cc.push(item(t,x.src));c++;}});save();say('Перенесено в CC: '+c);render();}
  else if(a==='ddsync'){M.dd=M.dd.map(function(x){var m=x.t.match(/^([A-Z]{1,3}-\d+\/\d{2})/),d=m&&findDef(m[1]);return d?item(defLine(d,'dd'),'dd'):x;});save();say('Строки DD пересобраны из VMA');render();}
  else if(a==='onlydd'){ONLYDD=!ONLYDD;render();}
  else if(a==='rdef')loadDefects();
  else if(a==='paste'){DLG={kind:'paste'};render();setTimeout(function(){var t=$('[data-pastebox]');if(t)t.focus();},30);}
  else if(a==='pasteok'){var p=parseMail($('[data-pastebox]').value);if(!p){say('Не похоже на письмо: не нашёл раздел «BB. Deck works done this Week»',true);return;}
    lsSet(LKEY,$('[data-pastebox]').value);M.from={bb:p.bb,cc:p.cc,dd:p.dd};M.vessel=p.vessel;M.intro=p.intro;M.sign=p.sign;if(!M.aa.name)M.aa=p.aa;save();DLG=null;TAB='last';say('Прошлое письмо взято: BB '+p.bb.length+', CC '+p.cc.length+', DD '+p.dd.length);render();}
  else if(a==='preview'){DLG={kind:'preview'};render();}
  else if(a==='newweek'){if(!confirm('Начать письмо новой недели? Текущее письмо станет «прошлым», пункты очистятся.'))return;var last=compose();lsSet(LKEY,last);var keep={aa:M.aa,prefix:M.prefix};M=fresh(last);M.aa=keep.aa;M.prefix=keep.prefix;var lastD=parseDmy((last.match(/^Date:\s*(.+)$/m)||[])[1]),nf=friday(new Date());if(lastD&&nf<=lastD)nf.setDate(nf.getDate()+7);M.date=dmy(nf);M.week=isoWeek(nf).w;save();WP=null;say('Новая неделя '+M.week+'. Прошлое письмо — во вкладке справа.');render();}
  else if(a==='cblock')copy(DLG.block,'Блок статуса');
  else if(a==='reread'){var dd=findDef(DLG.no);BUSY=true;say('Перечитываю '+dd.no+'…');readDefect(dd).then(function(){M.dd=M.dd.map(function(x){return x.t.indexOf(dd.no)===0?item(defLine(dd,'dd'),'dd'):x;});save();say(dd.no+': '+(dd.last&&dd.last.pr?'последний Progress '+dd.last.pr:'статусов нет')+(M.dd_ids[dd.no]?' — строка DD обновлена':''));DLG=null;render();},function(er){say(er.message,true);});}
  else if(a==='dclose'){DLG=null;render();}
});
R.addEventListener('input',function(e){
  var t=e.target,ds=t.dataset;
  if(ds.q){Q=t.value;var pos=t.selectionStart;render();var n=$('[data-q]');if(n){n.focus();try{n.setSelectionRange(pos,pos);}catch(x){}}return;}
  if(ds.e){M[ds.e][+ds.i].t=t.value;if(M[ds.e][+ds.i].src!=='man'&&!M[ds.e][+ds.i].edited)M[ds.e][+ds.i].edited=1;save();return;}
  if(ds.aa){M.aa[ds.aa]=t.value;save();return;}
  if(ds.r){M.remarks=t.value;save();return;}
  if(ds.h==='week'){M.week=t.value.replace(/\D/g,'');save();$('[data-h=subj]').value=subject();return;}
  if(ds.h==='date'){M.date=t.value;var d=parseDmy(t.value);if(d){M.week=isoWeek(d).w;$('[data-h=week]').value=M.week;WP=null;}save();$('[data-h=subj]').value=subject();return;}
  if(ds.sf&&DLG){DLG.f[ds.sf]=t.value;var pb=$('[data-blk]');DLG.block='==============================\n- Progress of Work: '+DLG.f.pr+'\n- Reason for Delay or not done as planned: '+DLG.f.reason+'\n- Planning of Job: '+DLG.f.plan+'\n- Expected Completion: '+DLG.f.exp+'\n- Extension required: '+DLG.f.ext;if(pb)pb.textContent=DLG.block;}
});
R.addEventListener('keydown',function(e){e.stopPropagation();if(e.key==='Escape'&&!/INPUT|TEXTAREA/.test(e.target.tagName)){if(DLG){DLG=null;render();}else R.remove();}},true);
var DC=lsGet(DKEY);if(DC&&DC.list){DEFS=DC.list;DAT=DC.at||0;if(!VSL&&DC.vsl)VSL=DC.vsl;}
render();
if(!M.from)say('Нет прошлого письма — нажмите «Вставить прошлое письмо…» внизу слева (один раз).'+(DEFS?'':' Дефекты — кнопкой ↻ справа.'));
})();
