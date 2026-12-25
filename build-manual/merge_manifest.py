import xml.etree.ElementTree as ET, glob, os
NS='http://schemas.android.com/apk/res/android'
ET.register_namespace('android',NS)
tree=ET.parse('app/src/main/AndroidManifest.xml'); root=tree.getroot()
app=root.find('application')
seen={(c.tag,c.get(f'{{{NS}}}name')) for c in app}
perms={c.get(f'{{{NS}}}name') for c in root.findall('uses-permission')}
for mf in sorted(glob.glob('build-manual/work/aar/*/AndroidManifest.xml')):
    try: r=ET.parse(mf).getroot()
    except Exception: continue
    for p in r.findall('uses-permission'):
        n=p.get(f'{{{NS}}}name')
        if n and n not in perms and 'C2D_MESSAGE' not in n:
            perms.add(n); root.insert(0,p)
    a=r.find('application')
    if a is None: continue
    for c in list(a):
        n=c.get(f'{{{NS}}}name')
        if (c.tag,n) in seen: continue
        # pula activities de bibliotecas que exigem temas próprios? mantém (gms etc.)
        seen.add((c.tag,n)); app.append(c)
# package no manifest (aapt2 exige)
root.set('package','br.com.droidboaoferta')
for el in root.iter():
    for k,v in list(el.attrib.items()):
        if '${applicationId}' in v: el.set(k, v.replace('${applicationId}','br.com.droidboaoferta'))
tree.write('build-manual/work/AndroidManifest.xml',xml_declaration=True,encoding='utf-8')
print('manifest ok')
