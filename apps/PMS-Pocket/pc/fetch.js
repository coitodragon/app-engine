/* Read the whole ISM PMS (view by time, expand all) from the open VMA tab. */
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
