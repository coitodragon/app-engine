(async function(){
  var box=document.createElement('div');
  box.style.cssText='position:fixed;z-index:2147483647;top:12px;right:12px;padding:14px 18px;background:#0F1B2D;color:#fff;font:15px Arial,sans-serif;border-radius:8px;box-shadow:0 4px 16px rgba(0,0,0,.4);max-width:360px';
  function say(t){box.textContent=t;}
  document.body.appendChild(box);
  try{
    say('PMS Pocket: reading PMS from VMA…');
    var q=/[?&]vslid=(\d+)/.exec(location.search);var vslid=q?q[1]:'622';
    var path='/vma/ism/ism_pms?vslid='+vslid+'&expandall=yes&viewby=time&pms_importance_critical=0&pms_importance_navigational=0&pms_importance_class=0&onlystatus=no&onlystatus_warn=no&onlystatus_alarm=no&donestartdate=&doneenddate=&pmsapplication=&future_status_date=&onlyrh=no&onlyExtBody=';
    var url=location.origin+path;
    var r=await fetch(url,{credentials:'include'});
    if(!r.ok)throw new Error('VMA answered '+r.status);
    var html=await r.text();
    say('PMS Pocket: sorting jobs…');
    var rows=ppParse(new DOMParser().parseFromString(html,'text/html'));
    if(!rows.length)throw new Error('No PMS jobs found. Log in to VMA in this tab and press the button again.');
    var tsv=ppTsv(rows,location.origin+'/vma/ism/ism_pms',vslid,new Date().toISOString());
    var a=document.createElement('a');a.href=URL.createObjectURL(new Blob([tsv],{type:'text/tab-separated-values'}));a.download='pms_jobs.tsv';
    document.body.appendChild(a);a.click();
    setTimeout(function(){URL.revokeObjectURL(a.href);a.remove();},4000);
    var al=rows.filter(function(x){return x.status==='alarm'}).length;
    say('PMS Pocket: '+rows.length+' jobs saved to Downloads as pms_jobs.tsv ('+al+' overdue). Send it to the phone by Bluetooth.');
    setTimeout(function(){box.remove();},9000);
  }catch(e){
    box.style.background='#B42318';say('PMS Pocket: '+(e&&e.message?e.message:e)+(location.origin.indexOf('http')!==0?'':''));
    if(String(e).indexOf('Failed to fetch')>=0||String(e).indexOf('NetworkError')>=0)say('PMS Pocket: open VMA in this tab first (the button works only on a VMA page).');
    setTimeout(function(){box.remove();},12000);
  }
})();
