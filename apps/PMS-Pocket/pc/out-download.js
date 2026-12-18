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
var box=document.createElement('div');
box.style.cssText='position:fixed;z-index:2147483647;top:12px;right:12px;padding:14px 18px;background:#0F1B2D;color:#fff;font:15px Arial,sans-serif;border-radius:8px;box-shadow:0 4px 16px rgba(0,0,0,.4);max-width:360px';
function say(t){box.textContent='PMS Pocket: '+t;}
document.body.appendChild(box);
try{
say('reading PMS from VMA…');
var res=await ppFetch(say);var rows=res.rows;
ppDownload(rows,res.vslid);
var al=rows.filter(function(x){return x.status==='alarm'}).length;
say(rows.length+' jobs saved to Downloads as pms_jobs.tsv ('+al+' overdue). Send it to the phone by Bluetooth.');
setTimeout(function(){box.remove();},9000);
}catch(e){
box.style.background='#B42318';say(e&&e.message?e.message:String(e));
setTimeout(function(){box.remove();},12000);
}
})();
})();