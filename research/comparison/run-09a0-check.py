"""Private offline check of retained synthetic checkpoints. Run from repository root."""
from pathlib import Path
import hashlib, json
if not __debug__:
 raise RuntimeError("Enable assertions")
def sha(f):return hashlib.sha256(Path(f).read_bytes()).hexdigest()
def load(f):return json.loads(Path(f).read_text())
out=Path('research/comparison/run-09a0-evidence.json')
report=load(out)
apps=[report['originalSHA256'], report['imeSHA256']]
tests=report['testSHA256']
count=0;pids={};modes=set()
for path in sorted(Path('research/comparison/results').glob('run-09a0-*/results.json')):
 name=path.parent.name; r=load(path);stat=load(path.parent/'status.json')
 assert stat['complete'] and not stat['recoveries']
 g=name.split('-')[2];test='b' if g=='ref' or name=='run-09a0-c-en' else g
 assert r['environment']['api']==37
 if g!='ref':
  dev=load(path.parent/'device.json');assert dev['installedApkSha256']==dict(ime=apps[1],imeTest=tests[test])
  assert dev['pageSize']==4096 and dev['serial']=='emulator-5556'
 rec=dict(resultsSHA256=sha(path),test=test,ime='original' if g=='ref' else 'app',scenarios=[])
 expected=report['runs'][name]
 for s in r['results']:
  count+=1;idx=s['id'];c={x['name']:x for x in s['checkpoints']};a=s['definition']['actions']
  trace=s.get('inputTrace',[]);ev=[x for x in trace if x['boundary']=='dictionary.notification']
  kinds=[x['values'][0] for x in ev]
  def probe(n):return next(p['values'][1:] for p in c[n]['dictionaryProbes'] if p['values'][0]==2)
  def text(n):return c[n]['editor']['text']
  item={'id':idx,'imePid':s.get('imePid'),'notifications':kinds if g!='ref' else None}
  rec['scenarios'].append(item)
  if a[0]['type']=='settings':
   m=a[0]['manualWordAdds'];l=a[0]['wordLearning'];item.update(manual=m,learning=l)
   assert 'wordLearning='+str(l).lower() in s['persistedSettings'] and 'manualWordAdds='+str(m).lower() in s['persistedSettings']
   if 'secondUp' in c:
    modes.add((m,l));assert kinds==[0] and c['firstUp']['uptimeMs']<ev[0]['uptimeMs']<=c['secondUp']['uptimeMs']
    assert text('secondUp')==text('firstUp')=='Жавпуксент ' and text('afterSpace')==text('firstDown')=='Давай умеет '
    assert probe('firstUp')==[0,0,3,0] and probe('secondUp')==[m,1,1,1] and probe('afterReopen')==[m,m,1 if m else 3,m]
   elif idx.startswith('restore'):
    assert probe('before')==[l,l,1 if l else 3,l] and text('boundary0')==('Жавпуксент ' if l else 'Давай умеет ')
    pids[l,'restore']=(s['imePid'],r['environment']['isolatedWords'])
   else:
    assert text('boundary0')=='Давай умеет ' and text('raw0')=='Жавпуксент ' and text('raw1')=='Жавпуксент жавпуксент '
    assert probe('raw1')==[0,0,3,0] and probe('boundary2')==[l,l,1 if l else 3,l]
    assert text('boundary2')==text('raw1')+('жавпуксент ' if l else 'давай умеет ')
    assert kinds==(([2,1] if 'raw2' in c else [2]) if l else [])
    if l:
     tap=next(x for x in trace if x['boundary']=='native.sendTap.begin' and x['uptimeMs']>c['raw1']['uptimeMs'])
     end=next(x for x in trace if x['boundary']=='native.sendTap.end' and x['uptimeMs']>=tap['uptimeMs'])
     assert tap['uptimeMs']<=ev[0]['uptimeMs']<=end['uptimeMs']
     item['autoLearnDuringFirstTapOfThirdWord']=True
    if 'raw2' in c:assert probe('raw2')==[0,0,3,0]
    else:
     assert probe('recreated')==probe('boundary2')
     pids[l,'retain']=(s['imePid'],r['environment']['isolatedWords'])
  if idx.startswith('point-'):
   v=next(x['values'] for x in trace if x['boundary']=='native.sendTap.begin')
   assert text('literal')==('H' if v[0]<v[2] else 'J')
   item.update(tap=v,literal=text('literal'))
  if idx.startswith('audit-en'):
   item['sequence']=[x['editor']['text'] for x in s['checkpoints'][2:-1]]
   if name.endswith('c-en'):assert item['sequence'][:5]==['Hello ','Helol ','Hello ','Helol ','Helol '] and kinds==[0]
 assert rec==expected, name
assert len(report['runs'])==14
assert len(modes)==4 and count==21
for l in (False,True):
 a,b=pids[l,'retain'],pids[l,'restore'];assert a[0]!=b[0] and a[1]==b[1]
print('validated',count,len(report['runs']),pids)
def visible_rows(scenario):
 return {c['name']:[i['text'] for i in c['imeAccessibility'] if ',1508]' in i['bounds']] for c in scenario['checkpoints']}
reverse,direct,shared=map(visible_rows,load(out.parent/'results/run-09a0-b-en/results.json')['results'])
assert reverse['entered'][:3]==['Helol','Hello',"He'll"]
assert reverse['boundary'][:2]==['to','there'] and reverse['boundary']==reverse['up1']
assert reverse['down0'][:2]==['be','get'] and not reverse['up2']
assert direct['down2']==direct['punct']==direct['continued']==direct['boundary']
assert shared['entered']==shared['boundary']
print('EN accessibility checkpoints verified')
