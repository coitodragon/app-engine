/* PMS Pocket — VMA ISM PMS Reports page → pms_jobs.tsv (same format as VMA Lover). */
function ppParse(doc){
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
