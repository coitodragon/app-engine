(async function(){
  var box=document.createElement('div');
  box.style.cssText='position:fixed;z-index:2147483647;top:12px;right:12px;padding:14px 18px;background:#0F1B2D;color:#fff;font:15px Arial,sans-serif;border-radius:8px;box-shadow:0 4px 16px rgba(0,0,0,.4);max-width:360px';
  function say(t){box.textContent='PMS Pocket: '+t;}
  document.body.appendChild(box);
  try{
    say('reading PMS…');
    var res=await ppFetch(say,3*3600e3);var rows=res.rows;
    ppDownload(rows,res.vslid);
    var al=rows.filter(function(x){return x.status==='alarm'}).length;
    say(rows.length+' jobs saved to Downloads as pms_jobs.tsv ('+al+' overdue), PMS as of '+new Date(res.at).toTimeString().slice(0,5)+(res.copy?' (saved copy, under 3 h old)':'')+'. Send it to the phone by Bluetooth.');
    setTimeout(function(){box.remove();},9000);
  }catch(e){
    box.style.background='#B42318';say(e&&e.message?e.message:String(e));
    setTimeout(function(){box.remove();},12000);
  }
})();
