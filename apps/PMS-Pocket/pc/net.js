/* Requests to VMA (27.12.2026): one at a time for the whole bookmark, with a pause after each one —
   at least 0.25 s, half as long as VMA took to answer when it is slow, doubled after a server error (5xx/429).
   So a bookmark loads the server like one person clicking, never like several users at once.
   The 60 s timeout starts when a request really goes out, so a request waiting its turn is not cut off
   (the callers' own timers and signals are not passed on). Same signature as window.fetch. */
var fetch=(function(F){
  var tail=Promise.resolve(),next=0,bad=0;
  function wait(ms){return new Promise(function(r){setTimeout(r,ms);});}
  return function(url,opt){
    opt=opt||{};
    var job=tail.then(async function(){
      var w=next-Date.now();if(w>0)await wait(w);
      var o={};for(var k in opt)if(k!=='signal')o[k]=opt[k];
      var ac=new AbortController(),tm=setTimeout(function(){ac.abort();},60000);o.signal=ac.signal;
      var t0=Date.now(),r=null;
      try{r=await F(url,o);}
      finally{
        clearTimeout(tm);
        if(r&&(r.status===429||r.status>=500))bad=Math.min(bad+1,5);else if(r)bad=0;
        next=Date.now()+Math.min(10000,Math.max(250,(Date.now()-t0)/2)*Math.pow(2,bad));
      }
      return r;
    });
    tail=job.catch(function(){});
    return job;
  };
})(window.fetch.bind(window));
