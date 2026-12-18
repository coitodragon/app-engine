(function(){function ppParse(doc){
const T=s=>(s||'').replace(/\s+/g,' ').trim();
const clean=s=>T(s).replace(/[\t\r\n]/g,' ');
const st=td=>{const b=((td&&td.getAttribute('bgcolor'))||'').toLowerCase();return b==='#ff0000'?'alarm':b==='#fe9c00'?'warn':'ok'};
const out=[];let period='',machine='',location='',ranks='';
for(const tr of doc.querySelectorAll('tr')){
const per=tr.querySelector('a[href^="ism_pmsper"]');
if(per&&!tr.querySelector('a[href^="ism_pmsact"]')){period=T(per.textContent);continue}
const bg=(tr.getAttribute('bgcolor')||'').toLowerCase();
const tds=[...tr.children].filter(e=>e.tagName==='TD');
if(bg==='lightgrey'&&tds[0]&&tds[0].querySelector('font')){
machine=clean(tds[0].textContent);location=tds[7]?clean(tds[7].textContent):'';
ranks=tds[8]?[...tds[8].querySelectorAll('span')].map(s=>T(s.textContent)).filter(Boolean).join(', '):'';
continue;
}
if(bg!=='white'||tds.length<7)continue;
const a=tds[0].querySelector('a[href^="ism_pmsact"]');if(!a)continue;
const href=a.getAttribute('href');const m=/[?&]id=(\d+)/.exec(href);if(!m)continue;
const imgs=[...tds[0].querySelectorAll('img')].map(i=>i.getAttribute('src')||'');
const flags=(imgs.some(s=>/critical/i.test(s))?'C':'')+(imgs.some(s=>/navigational/i.test(s))?'N':'')+(imgs.some(s=>/class_stamp/i.test(s))?'K':'');
const it=tds[0].querySelector('i');
const div=tds[1].querySelector('div');
const rest=tds[1].cloneNode(true);rest.querySelectorAll('div,img').forEach(e=>e.remove());
if(it)it.querySelectorAll('br').forEach(b=>b.replaceWith(' '));
out.push({id:m[1],period,machine,location,name:clean(a.textContent),desc:it?clean(it.textContent).slice(0,300):'',
job:clean(div?div.textContent:tds[1].textContent),note:clean(rest.textContent),
lastReport:T(tds[2].textContent),lastDone:T(tds[3].textContent),periodicity:T(tds[4].textContent),
rh:T(tds[5].textContent),rhLimits:T(tds[6].textContent),status:st(tds[3]),flags,
queue:tds[1].querySelector('img[title="IN QUEUE"]')?'1':'',ranks,href,rhStatus:st(tds[5])});
}
return out;
}
const PP_COLS=['id','period','machine','location','name','desc','job','note','lastReport','lastDone','periodicity','rh','rhLimits','status','flags','queue','ranks','href','rhStatus'];
function ppTsv(rows,url,vslid,readIso){
const L=['__VMA_PMS_JOBS__\t1\t'+url+'\t'+vslid+'\t'+rows.length+'\t'+readIso+'\tPMS Pocket bookmark 1',PP_COLS.join('\t')];
rows.forEach(r=>L.push(PP_COLS.map(k=>r[k]).join('\t')));
return '\uFEFF'+L.join('\r\n')+'\r\n';
}
async function ppFetch(say){
var q=/[?&]vslid=(\d+)/.exec(location.search);var vslid=q?q[1]:'622';
var path='/vma/ism/ism_pms?vslid='+vslid+'&expandall=yes&viewby=time&pms_importance_critical=0&pms_importance_navigational=0&pms_importance_class=0&onlystatus=no&onlystatus_warn=no&onlystatus_alarm=no&donestartdate=&doneenddate=&pmsapplication=&future_status_date=&onlyrh=no&onlyExtBody=';
var r;
try{r=await fetch(location.origin+path,{credentials:'include'});}
catch(e){throw new Error('open VMA in this tab first (the button works only on a VMA page).');}
if(!r.ok)throw new Error('VMA answered '+r.status);
var doc=new DOMParser().parseFromString(await r.text(),'text/html');
var rows=ppParse(doc);
var exp={};
doc.querySelectorAll('a[href*="explist="]').forEach(function(a){var m,re=/explist=(time\d+)/g,h=a.getAttribute('href');while((m=re.exec(h)))exp[m[1]]=1;});
var keys=Object.keys(exp);
if(keys.length&&doc.querySelector('img[src$="/expand.gif"]')){
say('opening '+keys.length+' collapsed periods…');
var r2=await fetch(location.origin+path.replace('&expandall=yes','')+keys.map(function(k){return '&explist='+k}).join(''),{credentials:'include'});
if(r2.ok){var rows2=ppParse(new DOMParser().parseFromString(await r2.text(),'text/html'));if(rows2.length>rows.length)rows=rows2;}
}
if(!rows.length)throw new Error('No PMS jobs found. Log in to VMA in this tab and press the button again.');
return {rows:rows,vslid:vslid};
}
function ppDownload(rows,vslid){
var tsv=ppTsv(rows,location.origin+'/vma/ism/ism_pms',vslid,new Date().toISOString());
var a=document.createElement('a');a.href=URL.createObjectURL(new Blob([tsv],{type:'text/tab-separated-values'}));a.download='pms_jobs.tsv';
document.body.appendChild(a);a.click();setTimeout(function(){URL.revokeObjectURL(a.href);a.remove();},4000);
}
(async function(){
var old=document.getElementById('ppb');if(old){old.remove();return;}
var KEY='ppBoard1',S={ranks:['C/O','2/O','ACO'],days:30,q:'',queue:false,opened:{},view:'week',wk:0};
try{var sv=JSON.parse(localStorage.getItem(KEY)||'null');if(sv)for(var k in sv)S[k]=sv[k];}catch(e){}
function save(){try{localStorage.setItem(KEY,JSON.stringify(S));}catch(e){}}
var R=document.createElement('div');R.id='ppb';
var css='#ppb{position:fixed;inset:0;z-index:2147483646;background:#0F1B2D;color:#172B4D;font:14px/1.35 Arial,Helvetica,sans-serif;display:flex;flex-direction:column;text-align:left}'+
'#ppb *{box-sizing:border-box;font-family:inherit}'+
'#ppb .hd{display:flex;flex-wrap:wrap;gap:8px;align-items:center;padding:10px 14px;background:#0B1422;color:#fff}'+
'#ppb .hd b.t{font-size:18px;margin-right:6px}'+
'#ppb .ch{border:1px solid #5B6B80;background:transparent;color:#DDE6F0;border-radius:14px;padding:4px 10px;cursor:pointer;font-size:13px}'+
'#ppb .ch.on{background:#579DFF;border-color:#579DFF;color:#0B1422;font-weight:bold}'+
'#ppb input.q{padding:6px 10px;border-radius:6px;border:0;width:200px;font-size:14px}'+
'#ppb .x{margin-left:auto;background:#fff;color:#0B1422;border:0;border-radius:6px;padding:6px 12px;font-weight:bold;cursor:pointer}'+
'#ppb .bt{background:#22324A;color:#fff;border:0;border-radius:6px;padding:6px 10px;cursor:pointer;font-size:13px}'+
'#ppb .sep{width:1px;height:22px;background:#33445C}'+
'#ppb .bd{flex:1;display:flex;gap:12px;overflow-x:auto;padding:12px 14px;align-items:flex-start}'+
'#ppb .col{background:#F1F2F4;border-radius:12px;min-width:290px;width:290px;max-height:100%;display:flex;flex-direction:column}'+
'#ppb .col.dy{min-width:250px;width:250px}'+
'#ppb .col h3{margin:0;padding:10px 12px 6px;font-size:14px;font-weight:bold;color:#172B4D;display:flex;justify-content:space-between}'+
'#ppb .col h3 span{font-weight:normal;color:#626F86}'+
'#ppb .cs{overflow-y:auto;padding:4px 8px 10px}'+
'#ppb .cd{display:block;background:#fff;border-radius:8px;box-shadow:0 1px 1px rgba(9,30,66,.25);padding:8px 10px;margin:0 0 8px;cursor:pointer;color:#172B4D;text-decoration:none}'+
'#ppb .cd:hover{outline:2px solid #579DFF}'+
'#ppb .cd.op{opacity:.55}'+
'#ppb .cd .n{font-weight:bold;font-size:14px}'+
'#ppb .cd .m{color:#626F86;font-size:12px;margin-top:2px}'+
'#ppb .lb{display:inline-block;border-radius:4px;padding:1px 6px;font-size:11px;font-weight:bold;margin:0 4px 4px 0}'+
'#ppb .msg{color:#fff;padding:40px;font-size:16px}';
R.innerHTML='<style>'+css+'</style><div class="hd"><b class="t">PMS board</b><span class="msg" style="padding:0;font-size:14px">reading PMS from VMA…</span><button class="x" data-a="close">Close ✕</button></div><div class="bd"></div>';
document.body.appendChild(R);
var HD=R.querySelector('.hd'),BD=R.querySelector('.bd');
function say(t){var m=HD.querySelector('.msg');if(m)m.textContent=t;}
var ROWS=[],VSL='622',READ=new Date();
function esc(s){return String(s==null?'':s).replace(/[&<>"]/g,function(c){return {'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;'}[c];});}
var DAY=864e5,T0=new Date();T0.setHours(0,0,0,0);
function dmy(s){var m=/^(\d\d)\/(\d\d)\/(\d\d)$/.exec(s||'');return m?new Date(2000+ +m[3],+m[2]-1,+m[1]):null;}
function fd(d){return ('0'+d.getDate()).slice(-2)+'.'+('0'+(d.getMonth()+1)).slice(-2);}
var WD=['Sun','Mon','Tue','Wed','Thu','Fri','Sat'];
function prep(){
ROWS.forEach(function(j){
j.ranksArr=(j.ranks||'').split(',').map(function(x){return x.trim();}).filter(Boolean);
var ld=dmy(j.lastDone),p=(j.periodicity||'').split('/');
j.title=(j.name&&j.name!==j.machine?(j.machine&&j.name.indexOf(j.machine)<0&&j.name.length<40?j.machine+' · '+j.name:j.name):j.machine||j.name).replace(/,+\s*$/,'');
j.weekly=/^weekly$/i.test(j.period)||(p[0]==='5'&&p[1]==='7');
if(ld&&+p[1]>0){j.due=new Date(ld.getTime()+(+p[1])*DAY);j.left=Math.round((j.due-T0)/DAY);}else{j.due=null;j.left=null;}
});
}
function rankList(){var c={};ROWS.forEach(function(j){j.ranksArr.forEach(function(r){c[r]=(c[r]||0)+1;});});return Object.keys(c).sort(function(a,b){return c[b]-c[a];});}
function mine(j){if(!S.ranks.length)return true;for(var i=0;i<j.ranksArr.length;i++)if(S.ranks.indexOf(j.ranksArr[i])>=0)return true;return false;}
function match(j){if(!S.q)return true;var t=(j.title+' '+j.machine+' '+j.job+' '+j.location+' '+j.desc+' '+j.id).toLowerCase();return S.q.toLowerCase().split(/\s+/).every(function(w){return t.indexOf(w)>=0;});}
function header(){
var h='<b class="t">PMS board</b>';
rankList().forEach(function(r){h+='<button class="ch'+(S.ranks.indexOf(r)>=0?' on':'')+'" data-rank="'+esc(r)+'">'+esc(r)+'</button>';});
h+='<span class="sep"></span>';
[7,14,30,60,90].forEach(function(d){h+='<button class="ch'+(S.days===d?' on':'')+'" data-days="'+d+'">'+d+' d</button>';});
h+='<span class="sep"></span><button class="ch'+(S.view==='week'?' on':'')+'" data-view="week">By week</button><button class="ch'+(S.view==='day'?' on':'')+'" data-view="day">By day</button>';
if(S.view==='day'){var nw=Math.ceil(S.days/7);h+='<span class="sep"></span>';for(var w=0;w<nw;w++){h+='<button class="ch'+(S.wk===w?' on':'')+'" data-wk="'+w+'">'+(w===0?'This week':w===1?'Next week':'Week '+(w+1))+'</button>';}h+='<button class="ch'+(S.wk===-1?' on':'')+'" data-wk="-1">All '+S.days+' d</button>';}
h+='<span class="sep"></span><button class="ch'+(S.queue?' on':'')+'" data-a="queue">IN QUEUE</button>';
h+='<input class="q" placeholder="Search: pump, ballast, 1861606…" value="'+esc(S.q)+'">';
h+='<button class="bt" data-a="reload" title="Read VMA again after you submitted jobs">↻ Refresh</button><button class="bt" data-a="tsv" title="pms_jobs.tsv for PMS Pocket">⬇ For phone</button>';
h+='<span style="color:#9FB0C3;font-size:12px">read '+fd(READ)+' '+('0'+READ.getHours()).slice(-2)+':'+('0'+READ.getMinutes()).slice(-2)+'</span><button class="x" data-a="close">Close ✕</button>';
HD.innerHTML=h;
var q=HD.querySelector('input.q');var tm;q.oninput=function(){clearTimeout(tm);tm=setTimeout(function(){S.q=q.value.trim();save();draw();},200);};
}
function lbl(t,bg,fg){return '<span class="lb" style="background:'+bg+';color:'+fg+'">'+esc(t)+'</span>';}
function card(j){
var u=location.origin+'/vma/ism/'+j.href;
var b='';
if(j.left!=null){if(j.left<0)b+=lbl('overdue '+(-j.left)+' d','#FFD5D2','#AE2E24');else b+=lbl('due '+fd(j.due)+(j.left===0?' · today':''),j.status==='warn'?'#F8E6A0':'#DCFFF1',j.status==='warn'?'#7F5F01':'#216E4E');}
else if(j.rhStatus==='alarm'||j.rhStatus==='warn')b+=lbl('running hours '+j.rhStatus,'#FFD5D2','#AE2E24');
if(j.flags.indexOf('C')>=0)b+=lbl('Critical','#AE2E24','#fff');
if(j.flags.indexOf('N')>=0)b+=lbl('Nav','#0055CC','#fff');
if(j.flags.indexOf('K')>=0)b+=lbl('Class','#5E4DB2','#fff');
if(j.queue)b+=lbl('IN QUEUE','#DFE1E6','#44546F');
if(S.opened[j.id])b+=lbl('opened '+S.opened[j.id],'#E9F2FF','#0C66E4');
return '<a class="cd'+(S.opened[j.id]?' op':'')+'" href="'+esc(u)+'" target="_blank" data-id="'+esc(j.id)+'">'+b+'<div class="n">'+esc(j.title)+'</div><div class="m">'+esc([j.job,j.location,j.period,j.ranks].filter(Boolean).join(' · '))+'</div></a>';
}
function draw(){
header();
var L=ROWS.filter(function(j){return mine(j)&&match(j)&&(S.queue||!j.queue);});
var W=L.filter(function(j){return j.weekly&&j.left!=null;}),O=L.filter(function(j){return !j.weekly;});
var cols=[];
if(S.view==='day'){
var nw=Math.ceil(S.days/7);if(S.wk>=nw)S.wk=0;
var a0=S.wk>=0?S.wk*7:0,a1=S.wk>=0?Math.min(S.days-1,S.wk*7+6):S.days-1;
if(a0===0)cols.push({t:'Overdue',items:[]});
for(var dd=a0;dd<=a1;dd++){var dt=new Date(T0.getTime()+dd*DAY);cols.push({t:(dd===0?'Today':dd===1?'Tomorrow':WD[dt.getDay()])+' '+fd(dt),a:dd,b:dd,items:[],day:1});}
}else{
cols.push({t:'Overdue',items:[]});
var n=Math.ceil(S.days/7);
for(var w=0;w<n;w++){var a=w*7,b2=Math.min(S.days-1,w*7+6);var d1=new Date(T0.getTime()+a*DAY),d2=new Date(T0.getTime()+b2*DAY);
cols.push({t:(w===0?'This week':w===1?'Next week':'Week '+(w+1))+' · '+fd(d1)+'–'+fd(d2),a:a,b:b2,items:[],wk:w});}
}
var rh={t:'Running hours',items:[]};
O.forEach(function(j){
if(j.left==null){if(j.rhStatus==='alarm'||j.rhStatus==='warn')rh.items.push(j);return;}
if(j.left<0){if(cols[0].t==='Overdue')cols[0].items.push(j);return;}
for(var i=1;i<cols.length;i++)if(j.left>=cols[i].a&&j.left<=cols[i].b){cols[i].items.push(j);return;}
});
if(rh.items.length)cols.push(rh);
var h='';
cols.forEach(function(c,ci){
c.items.sort(function(x,y){return (x.left==null?1e9:x.left)-(y.left==null?1e9:y.left);});
h+='<div class="col'+(c.day?' dy':'')+'"><h3'+(c.wk!=null?' data-zoom="'+c.wk+'" title="Show this week by day" style="cursor:pointer"':'')+'>'+esc(c.t)+(c.wk!=null?' ›':'')+'<span>'+c.items.length+'</span></h3><div class="cs">';
if(true){var wk=W.filter(function(j){return c.t==='Overdue'?j.left<0:(c.a!=null&&j.left>=c.a&&j.left<=c.b);});
if(wk.length){var wd=wk[0].due;h+='<a class="cd" style="background:#172B4D;color:#fff" href="'+esc(location.origin+'/vma/ism/batchweekly?vslid='+VSL)+'" target="_blank"><span class="lb" style="background:#F8E6A0;color:#7F5F01">due '+fd(wd)+'</span><div class="n">Weekly · '+wk.length+' jobs</div><div class="m" style="color:#C9D3DE">Close as ONE batch: Batch Reporting of Weekly Jobs</div></a>';}}
c.items.slice(0,300).forEach(function(j){h+=card(j);});
if(c.items.length>300)h+='<div class="m" style="color:#626F86">+'+(c.items.length-300)+' more — use search</div>';
if(!c.items.length)h+='<div style="color:#626F86;font-size:12px;padding:4px">empty</div>';
h+='</div></div>';
});
BD.innerHTML=h;
}
async function load(){
BD.innerHTML='';say('reading PMS from VMA…');
try{var res=await ppFetch(say);ROWS=res.rows;VSL=res.vslid;READ=new Date();prep();
var rl=rankList();S.ranks=S.ranks.filter(function(r){return rl.indexOf(r)>=0;});draw();}
catch(e){HD.innerHTML='<b class="t">PMS board</b><span class="msg" style="padding:0;font-size:14px;color:#FFB3AB">'+esc(e.message||e)+'</span><button class="x" data-a="close">Close ✕</button>';}
}
R.addEventListener('click',function(e){
var z=e.target.closest('h3[data-zoom]');if(z){S.view='day';S.wk=+z.getAttribute('data-zoom');save();draw();BD.scrollLeft=0;return;}
var b=e.target.closest('button,a.cd');if(!b)return;
if(b.tagName==='A'){var id=b.getAttribute('data-id');if(id){S.opened[id]=fd(new Date());save();b.classList.add('op');}return;}
var d=b.dataset;
if(d.a==='close'){R.remove();return;}
if(d.a==='reload'){load();return;}
if(d.a==='tsv'){ppDownload(ROWS,VSL);return;}
if(d.a==='queue'){S.queue=!S.queue;save();draw();return;}
if(d.rank){var i=S.ranks.indexOf(d.rank);if(i<0)S.ranks.push(d.rank);else S.ranks.splice(i,1);save();draw();return;}
if(d.days){S.days=+d.days;save();draw();return;}
if(d.view){S.view=d.view;save();draw();return;}
if(d.wk!=null){S.wk=+d.wk;save();draw();return;}
});
document.addEventListener('keydown',function k(e){if(e.key==='Escape'&&document.getElementById('ppb')){R.remove();document.removeEventListener('keydown',k);}});
load();
})();
})();