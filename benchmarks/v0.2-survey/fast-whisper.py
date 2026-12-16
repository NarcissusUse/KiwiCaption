import sys,time,hashlib,json,re,os,difflib,types
from pathlib import Path
import numpy as np
from faster_whisper import WhisperModel, __version__
root=Path('/Users/xiaodi/Code/KiwiCaption')
sys.path.insert(0,str(root/'benchmarks'))
# Only use the original tokenizer and WER, omitting the Sherpa import in this isolated environment.
score_code=(root/'benchmarks/tour.py').read_text().split('def read(file)')[0].replace('import sherpa_onnx','')
tour=types.ModuleType('tour'); tour.__file__=str(root/'benchmarks/tour.py')
exec(score_code,tour.__dict__)
files=root/'.test/bus/all'
ref=tour.words(' '.join(tour.tour))
assert len(ref)==161
name='whisper'+sys.argv[1]
src=next((Path.home()/'.cache/huggingface/hub/models--Systran--faster-whisper-small/snapshots').glob('*'))
start=time.perf_counter()
model=WhisperModel(str(src),device='cpu',cpu_threads=2,compute_type='int8',local_files_only=True)
init=time.perf_counter()-start
report={'model':'Whisper small multilingual','engine':__version__,'settings':{'cpu_threads':2,'compute_type':'int8','beam_size':int(sys.argv[1]),'language':'en','vad_filter':False},'loading_seconds':init,'reference':tour.tour,'results':{}}
print('loaded',name,init,flush=True)
for path in sorted(files.glob('*.pcm'),key=lambda p:(p.stem.split('-')[-1]!='snr10',p.stem)):
 raw=path.read_bytes(); x=np.frombuffer(raw,dtype='<i2').astype(np.float32)/32768
 t=time.perf_counter()
 output,_=model.transcribe(x,language='en',task='transcribe',beam_size=int(sys.argv[1]),temperature=0.0,vad_filter=False)
 transcript=list(output);texts=[seg.text.strip() for seg in transcript];cuts=[(seg.start,seg.end) for seg in transcript]
 dt=time.perf_counter()-t
 hyp=tour.words(' '.join(texts));d,s,dels,ins=tour.errors(ref,hyp)
 diffs=[(' '.join(ref[a:b]),' '.join(hyp[c:e])) for typ,a,b,c,e in difflib.SequenceMatcher(None,ref,hyp,autojunk=False).get_opcodes() if typ!='equal']
 item=dict(sha256=hashlib.sha256(raw).hexdigest(),duration=len(x)/16000,elapsed=dt,rtf=dt*16000/len(x),seconds=cuts,ref=len(ref),error_count=d,S=s,D=dels,I=ins,WER=round(100*d/len(ref),2),en=texts,differences=diffs)
 print(name,path.stem,'wer',item['WER'],'time',round(dt,3),len(texts),'segments',diffs,flush=True)
 report['results'][path.stem]=item
 Path(name+'.json').write_text(json.dumps(report,ensure_ascii=False,indent=2))
print('combined',sum(x['error_count'] for x in report['results'].values()),'/',len(ref)*6,flush=True)
