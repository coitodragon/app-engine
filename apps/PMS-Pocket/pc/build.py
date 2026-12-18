import re,urllib.parse
def make(parts,out):
    src='\n'.join(open(p).read() for p in parts)
    src=re.sub(r'/\*.*?\*/','',src,flags=re.S)
    lines=[l.strip() for l in src.split('\n') if l.strip()]
    code='(function(){'+'\n'.join(lines)+'\n})();'
    open(out+'.js','w').write(code)
    bm='javascript:'+urllib.parse.quote(code,safe="()'*!~-_.,;:=+/?&@$[]{}")
    open(out+'.url','w').write(bm)
    print(out,len(bm))
make(['parse.js','fetch.js','main.js'],'out-download')
make(['parse.js','fetch.js','board.js'],'out-board')
make(['workrest.js'],'out-workrest')
make(['cases.js'],'out-cases')
