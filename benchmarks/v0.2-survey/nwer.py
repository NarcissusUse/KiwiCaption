import json,re,sys,glob,time,types,unicodedata
from pathlib import Path
sys.path.insert(0,'/Users/xiaodi/Code/KiwiCaption/benchmarks')
code=Path('/Users/xiaodi/Code/KiwiCaption/benchmarks/tour.py').read_text().split('def read(file)')[0].replace('import sherpa_onnx','')
tour=types.ModuleType('t');tour.__file__='/Users/xiaodi/Code/KiwiCaption/benchmarks/tour.py';exec(code,tour.__dict__)
NUM={'1840':'eighteen forty','1975':'nineteen seventy five','40':'forty','6th':'sixth','6':'sixth','10':'ten'}
def norm(t):
    t=unicodedata.normalize('NFD',t.lower()).encode('ascii','ignore').decode()
    t=re.sub(r'\b(\d+(?:th)?)\b',lambda m:NUM.get(m.group(1),m.group(1)),t)
    t=re.sub(r'\bon sixth february\b','on the sixth of february',t)
    return tour.words(t)
ref=norm(' '.join(tour.tour))
KEY=['maori','waitangi','eighteen forty','nineteen seventy five','ten years later','forty','coach','sovereignty','government','tribunal']
def score(texts):
    h=norm(' '.join(texts)); d=tour.errors(ref,h)[0]; j=' '.join(h)
    miss=[k for k in KEY if j.count(k)<' '.join(ref).count(k)]
    return d,miss
rows={}
for f in ['base','whisper5','v2','v2-segments','unified','v2hot']:
    p=f'/private/tmp/kiwi-asr-extra/{f}.json' if f!='v2hot' else '/private/tmp/claude-501/s/638685342186/scratchpad/v2hot.json'
    try: d=json.load(open(p))['results']
    except Exception as e: print(f,'missing',e);continue
    tot=0;allmiss={};times=[]
    for k,v in sorted(d.items()):
        e,m=score(v['en']);tot+=e;allmiss[k]=m;times.append(v.get('rtf',0))
    print(f'{f:12s} normWER {100*tot/(len(ref)*len(d)):.2f}%  n={len(d)} rtf_avg={sum(times)/len(times):.3f}  keyword-miss:',{k:m for k,m in allmiss.items() if m})
