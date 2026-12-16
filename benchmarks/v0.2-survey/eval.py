import sys,time,hashlib,json,re,os,difflib
from pathlib import Path
import numpy as np
import sherpa_onnx as so
root=Path('/Users/xiaodi/Code/KiwiCaption')
sys.path.insert(0,str(root/'benchmarks'))
import tour
files=root/'.test/bus/all'
ref=tour.words(' '.join(tour.tour))
assert len(ref)==161
name=sys.argv[1]
models={'base':root/'app/src/main/assets/asr','v2':Path('tdt-0.6b-v2-int8'),'unified':Path('unified-en-0.6b-int8-streaming-240ms')}
src=models[name.split('-')[0]]
def paths(kind):
 all_paths=list(src.glob(kind+'*.onnx'))
 if not all_paths:raise ValueError((kind,list(src.iterdir())))
 return str(next((p for p in all_paths if 'int8' in p.name),all_paths[0]))
params=dict(encoder=paths('encoder'),decoder=paths('decoder'),joiner=paths('joiner'),tokens=str(src/'tokens.txt'),num_threads=2,decoding_method='greedy_search',provider='cpu')
start=time.perf_counter()
if name.startswith('v2'):
 model=so.OfflineRecognizer.from_transducer(**params,model_type='nemo_transducer')
else:
 model=so.OnlineRecognizer.from_transducer(**params,enable_endpoint_detection=True,rule2_min_trailing_silence=.68,rule3_min_utterance_length=14.)
init=time.perf_counter()-start
print('loaded',name,init,params,flush=True)
def stream_decode(samples):
 stream=model.create_stream()
 stream.accept_waveform(16000,np.zeros(1280,np.float32))
 outputs=[];cuts=[];first=None;increments=[]
 for i in range(0,len(samples),1280):
  t=time.perf_counter()
  stream.accept_waveform(16000,samples[i:i+1280])
  while model.is_ready(stream):model.decode_stream(stream)
  if first is None and model.get_result(stream).strip():first=(i+1280)/16000
  if model.is_endpoint(stream):
   text=model.get_result(stream).strip()
   if text:outputs.append(text);cuts.append(min(len(samples),i+1280))
   model.reset(stream)
  increments.append(time.perf_counter()-t)
 stream.accept_waveform(16000,np.zeros(9600,np.float32))
 stream.input_finished()
 while model.is_ready(stream):model.decode_stream(stream)
 text=model.get_result(stream).strip()
 if text:outputs.append(text);cuts.append(len(samples))
 return outputs,cuts,dict(first=first,peak_tick=max(increments),p95_tick=float(np.quantile(increments,.95)))
def offline_decode(samples,path):
 cuts=[len(samples)]
 if name=='v2-segments':
  cuts=json.load(open('base.json'))['results'][path.stem]['cuts']
  if cuts[-1]!=len(samples):cuts.append(len(samples))
 outputs=[];durations=[]
 for a,b in zip([0]+cuts,cuts):
  t=time.perf_counter()
  s=model.create_stream()
  s.accept_waveform(16000,samples[a:b])
  model.decode_stream(s)
  outputs.append(s.result.text)
  durations.append(time.perf_counter()-t)
 return outputs,cuts,dict(chunk_times=durations)
report={'model':name,'engine':so.__version__,'settings':params,'loading_seconds':init,'reference':tour.tour,'results':{}}
for path in sorted(files.glob('*.pcm'),key=lambda p:(p.stem.split('-')[-1]!='snr10',p.stem)):
 raw=path.read_bytes(); x=np.frombuffer(raw,dtype='<i2').astype(np.float32)/32768
 t=time.perf_counter()
 if name.startswith('v2'):texts,cuts,extra=offline_decode(x,path)
 else:texts,cuts,extra=stream_decode(x)
 dt=time.perf_counter()-t
 hyp=tour.words(' '.join(texts));d,s,dels,ins=tour.errors(ref,hyp)
 diffs=[(' '.join(ref[a:b]),' '.join(hyp[c:e])) for typ,a,b,c,e in difflib.SequenceMatcher(None,ref,hyp,autojunk=False).get_opcodes() if typ!='equal']
 item=dict(sha256=hashlib.sha256(raw).hexdigest(),duration=len(x)/16000,elapsed=dt,rtf=dt*16000/len(x),cuts=cuts,seconds=[k/16000 for k in cuts],ref=len(ref),error_count=d,S=s,D=dels,I=ins,WER=round(100*d/len(ref),2),en=texts,differences=diffs,**extra)
 print(name,path.stem,'wer',item['WER'],'time',round(dt,3),len(texts),'segments',diffs,flush=True)
 report['results'][path.stem]=item
 Path(name+'.json').write_text(json.dumps(report,ensure_ascii=False,indent=2))
print('combined',sum(x['error_count'] for x in report['results'].values()),'/',len(ref)*6,flush=True)
