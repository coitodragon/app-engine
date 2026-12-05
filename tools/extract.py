import re,sys,os
src,out=sys.argv[1],sys.argv[2]
lines=open(src,encoding='utf-8').read().split('\n')
i=0;n=0
while i<len(lines):
    m=re.match(r"^(\s*)cat > (\S+) <<'(\w+)'\s*$",lines[i])
    if m:
        ind,path,tag=m.groups();i+=1;buf=[]
        while lines[i].strip()!=tag:
            l=lines[i]; buf.append(l[len(ind):] if l.startswith(ind) else l.lstrip()); i+=1
        p=os.path.join(out,path);os.makedirs(os.path.dirname(p) or out,exist_ok=True)
        open(p,'w',encoding='utf-8').write('\n'.join(buf)+'\n');n+=1
    i+=1
print(n,'files')
