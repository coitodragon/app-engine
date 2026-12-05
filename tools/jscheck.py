import re,sys,subprocess,os
html=open(sys.argv[1],encoding='utf-8').read()
ok=True
for i,m in enumerate(re.finditer(r'<script(?![^>]*src)[^>]*>(.*?)</script>',html,re.S)):
    p=os.path.join(os.environ.get('TMPDIR','/tmp'),'s%d.js')%i; open(p,'w').write(m.group(1))
    r=subprocess.run(['node','--check',p],capture_output=True,text=True)
    if r.returncode: ok=False; print(r.stderr[:500])
print('node --check', 'OK' if ok else 'FAIL', sys.argv[1])
