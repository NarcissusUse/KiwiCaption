import json,time,glob,numpy as np,sherpa_onnx as so
from pathlib import Path
d='/private/tmp/kiwi-asr-extra/tdt-0.6b-v2-int8/'; S='/private/tmp/claude-501/s/638685342186/scratchpad/'
m=so.OfflineRecognizer.from_transducer(encoder=d+'encoder.int8.onnx',decoder=d+'decoder.int8.onnx',joiner=d+'joiner.int8.onnx',tokens=d+'tokens.txt',num_threads=2,decoding_method='modified_beam_search',hotwords_file=S+'hot.txt',hotwords_score=2.0,modeling_unit='bpe',bpe_vocab=S+'v2.vocab',model_type='nemo_transducer')
res={}
for p in sorted(glob.glob('/Users/xiaodi/Code/KiwiCaption/.test/bus/all/*tour-*.pcm')):
    x=np.frombuffer(open(p,'rb').read(),'<i2').astype(np.float32)/32768
    s=m.create_stream();s.accept_waveform(16000,x);t=time.time();m.decode_stream(s);dt=time.time()-t
    res[Path(p).stem]=dict(en=[s.result.text],rtf=dt*16000/len(x))
json.dump({'results':res},open(S+'v2hot.json','w'),ensure_ascii=False)
