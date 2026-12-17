(function(){var NAME=__NAME__,S=__SALT__,C=__CHK__,T=__CT__,IT=__IT__;
var o=document.createElement('div');o.style.cssText='position:fixed;top:0;left:0;right:0;bottom:0;z-index:2147483647;background:rgba(11,20,34,.85);display:flex;align-items:center;justify-content:center;font:16px Arial,sans-serif';
o.innerHTML='<form style="background:#fff;color:#172B4D;padding:22px 24px;border-radius:12px;width:320px;box-shadow:0 10px 30px rgba(0,0,0,.4);text-align:left"><div style="font-weight:bold;font-size:18px;margin-bottom:12px">&#128274; '+NAME+'</div><input type="password" placeholder="Password" autocomplete="off" style="width:100%;padding:10px;font-size:16px;border:1px solid #8590A2;border-radius:6px;box-sizing:border-box"><div data-e="1" style="color:#AE2E24;font-size:14px;min-height:20px;margin:6px 0"></div><div style="text-align:right"><button type="button" data-x="1" style="padding:8px 14px;margin-right:8px;font-size:14px">Cancel</button><button type="submit" style="padding:8px 16px;background:#0C66E4;color:#fff;border:0;border-radius:6px;font-weight:bold;font-size:14px">Open</button></div></form>';
document.body.appendChild(o);var f=o.querySelector('form'),inp=o.querySelector('input'),er=o.querySelector('[data-e]');setTimeout(function(){inp.focus();},30);
o.querySelector('[data-x]').onclick=function(){o.remove();};
o.addEventListener('keydown',function(e){e.stopPropagation();if(e.key==='Escape')o.remove();},true);
f.onsubmit=function(e){e.preventDefault();er.style.color='#626F86';er.textContent='Checking…';
setTimeout(function(){var k=ppKey(inp.value,ppUnB64(S),IT),c=ppChk(k),cc=ppUnB64(C);
for(var i=0;i<16;i++)if(c[i]!==cc[i]){er.style.color='#AE2E24';er.textContent='Wrong password';inp.value='';inp.focus();return;}
o.remove();(0,eval)(new TextDecoder().decode(ppXor(k,ppUnB64(T))));},30);};
})();
