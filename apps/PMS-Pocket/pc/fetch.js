/* One copy of the whole PMS for every bookmark (board, phone, PMS search, photos): IndexedDB 'ppf', key 'rows'
   = {at, rows, vslid} — the same record «PMS поиск» always kept. The whole PMS is the heaviest page of VMA,
   so it is read again only when the copy is older than maxAge (ms) or maxAge is 0 (↻ Refresh). */
function ppDb(){return new Promise(function(ok){try{var r=indexedDB.open('ppf',1);r.onupgradeneeded=function(){r.result.createObjectStore('k');};r.onsuccess=function(){ok(r.result);};r.onerror=function(){ok(null);};}catch(e){ok(null);}});}
async function ppCopy(){var db=await ppDb();if(!db)return null;return new Promise(function(ok){try{var q=db.transaction('k').objectStore('k').get('rows');q.onsuccess=function(){ok(q.result||null);};q.onerror=function(){ok(null);};}catch(e){ok(null);}});}
async function ppKeep(v){var db=await ppDb();if(!db)return;return new Promise(function(ok){try{var t=db.transaction('k','readwrite');t.objectStore('k').put(v,'rows');t.oncomplete=ok;t.onerror=ok;t.onabort=ok;}catch(e){ok();}});}
async function ppFetch(say,maxAge){
  if(maxAge==null)maxAge=12*3600e3;
  var q=/[?&]vslid=(\d+)/.exec(location.search);var vslid=q?q[1]:'622';
  if(maxAge>0){var c=await ppCopy();if(c&&c.rows&&c.rows.length&&Date.now()-c.at<maxAge)return {rows:c.rows,vslid:c.vslid||vslid,at:c.at,copy:true};}
  var res=await ppRead(say,vslid);res.at=Date.now();
  await ppKeep({at:res.at,rows:res.rows,vslid:vslid});
  return res;
}
/* Read the whole ISM PMS (view by time, expand all) from the open VMA tab. */
async function ppRead(say,vslid){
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
