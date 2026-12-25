import subprocess, xml.etree.ElementTree as ET, os
NS={'m':'http://maven.apache.org/POM/4.0.0'}
GOOGLE='https://maven.google.com/'; CENTRAL='https://repo.maven.apache.org/maven2/'
def path(g,a,v): return g.replace('.','/')+'/'+a+'/'+v+'/'+a+'-'+v
def fetch(url):
    r=subprocess.run(['curl','-sfL','--max-time','30',url],capture_output=True)
    return r.stdout if r.returncode==0 and r.stdout else None
def pom(g,a,v):
    for base in (GOOGLE,CENTRAL):
        d=fetch(base+path(g,a,v)+'.pom')
        if d: return base,d
    return None,None
seen={}; queue=[('androidx.appcompat','appcompat','1.7.1'),('com.google.android.gms','play-services-auth','21.6.0'),('com.googlecode.libphonenumber','libphonenumber','9.0.33')]
while queue:
    g,a,v=queue.pop(0)
    if (g,a) in seen: continue
    base,data=pom(g,a,v)
    if not data: print('POM FAIL',g,a,v,flush=True); continue
    seen[(g,a)]=(v,base)
    root=ET.fromstring(data); props={}
    pel=root.find('m:properties',NS)
    if pel is not None:
        for c in pel: props[c.tag.split('}')[1]]=c.text or ''
    # parent props minimal: skip
    def sub(t):
        if t is None: return None
        t=t.strip()
        return props.get(t[2:-1],t) if t.startswith('${') else t
    deps=root.find('m:dependencies',NS)
    if deps is None: continue
    for d in deps.findall('m:dependency',NS):
        dg=sub(d.findtext('m:groupId',None,NS)); da=sub(d.findtext('m:artifactId',None,NS)); dv=sub(d.findtext('m:version',None,NS))
        scope=d.findtext('m:scope','compile',NS); opt=d.findtext('m:optional','false',NS); typ=d.findtext('m:type','jar',NS)
        if scope in ('test','provided') or opt=='true' or typ=='pom' or not dv or dv.startswith('${'): continue
        if dv[0] in '[(': dv=dv.strip('[]()').split(',')[0]
        if (dg,da) not in seen: queue.append((dg,da,dv))
print(len(seen),'deps',flush=True)
out='deps'; os.makedirs(out,exist_ok=True)
for (g,a),(v,base) in sorted(seen.items()):
    done=False
    for ext in ('aar','jar'):
        fn=f'{out}/{a}-{v}.{ext}'
        if os.path.exists(fn) and os.path.getsize(fn)>0: done=True; break
        data=fetch(base+path(g,a,v)+'.'+ext)
        if data: open(fn,'wb').write(data); print('got',fn,len(data),flush=True); done=True; break
    if not done: print('ARTIFACT FAIL',g,a,v,flush=True)
