import re,urllib.parse
def make(parts,out,sub=None):
    src='\n'.join(open(p).read() for p in parts)
    if sub:
        assert src.count(sub[0])==1,sub[0]
        src=src.replace(*sub)
    src=re.sub(r'/\*.*?\*/','',src,flags=re.S)
    lines=[l.strip() for l in src.split('\n') if l.strip()]
    code='(function(){'+'\n'.join(lines)+'\n})();'
    open(out+'.js','w').write(code)
    bm='javascript:'+urllib.parse.quote(code,safe="()'*!~-_.,;:=+/?&@$[]{}")
    open(out+'.url','w').write(bm)
    print(out,len(bm))
make(['net.js','parse.js','fetch.js','main.js'],'out-download')
make(['net.js','parse.js','fetch.js','board.js'],'out-board')
make(['net.js','workrest.js'],'out-workrest')
make(['net.js','workrest.js'],'out-admin',('var ONLYADM=false;','var ONLYADM=true;'))
make(['net.js','cases.js'],'out-cases')
make(['net.js','maint.js'],'out-maint')
make(['net.js','mail.js'],'out-mail')
make(['net.js','parse.js','fetch.js','pmsfind.js'],'out-pmsfind')
make(['net.js','order.js'],'out-order')
make(['net.js','parse.js','fetch.js','photos.js'],'out-photos')
