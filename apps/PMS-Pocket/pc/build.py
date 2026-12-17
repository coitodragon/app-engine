import re,urllib.parse
src=open('parse.js').read()+'\n'+open('main.js').read()
src=re.sub(r'/\*.*?\*/','',src,flags=re.S)
lines=[l.strip() for l in src.split('\n') if l.strip()]
code='(function(){'+'\n'.join(lines)+'\n})();'
open('bookmarklet.js','w').write(code)
bm='javascript:'+urllib.parse.quote(code,safe="()'*!~-_.,;:=+/?&@$[]{}")
open('bookmarklet.url','w').write(bm)
print(len(bm))
