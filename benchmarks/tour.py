"""Reproduce the offline long-form test with the production model, 80 ms chunks and endpoints."""
import argparse, json, math, re, subprocess, unicodedata, wave
from pathlib import Path
import numpy as np
import sherpa_onnx

root = Path(__file__).resolve().parents[1]
asr = root / "app/src/main/assets/asr"
tour = Path(__file__).with_name("new-zealand-history.txt").read_text().strip().splitlines()


def words(s):
    ascii_text = unicodedata.normalize('NFD',s.lower()).encode('ascii','ignore').decode()
    return re.findall(r"[a-z0-9]+",ascii_text.replace("'", ""))


def errors(ref, hyp):
    # Each cell keeps the edit distance, substitutions, deletions and insertions.
    row = [(i,0,0,i) for i in range(len(hyp)+1)]
    for i, a in enumerate(ref, 1):
        nex = [(i,0,i,0)]
        for j,b in enumerate(hyp,1):
            p, up, left = row[j-1], row[j], nex[-1]
            nex.append(p if a == b else min((p[0]+1,p[1]+1,p[2],p[3]),
                        (up[0]+1,up[1],up[2]+1,up[3]), (left[0]+1,left[1],left[2],left[3]+1)))
        row = nex
    return row[-1]


def read(file):
    with wave.open(str(file),'rb') as w:
        assert (w.getframerate(),w.getsampwidth(),w.getnchannels()) == (16000,2,1)
        s = np.frombuffer(w.readframes(w.getnframes()),dtype='<i2').astype(np.float64)
    return s-s.mean()


def mix(speech, noise, db):
    n = np.resize(noise,len(speech))
    n = n - n.mean()
    if not np.any(n): raise ValueError("empty noise")
    factor = np.linalg.norm(speech)/np.linalg.norm(n) * 10**(-db/20)
    x = speech + factor*n
    return np.rint(x * (30000/np.abs(x).max())).astype('<i2')


def recognize(model, data):
    stream = model.create_stream()
    stream.accept_waveform(16000,np.zeros(1280,np.float32))
    lines=[]
    def flush():
        text=model.get_result(stream).strip().lower()
        if text:
            text=re.sub(r'\b(i|new zealand|auckland|wellington|christchurch|queenstown|dunedin|hamilton|rotorua|tauranga|maori|english|monday|tuesday|wednesday|thursday|friday|saturday|sunday)\b',
                        lambda m:m.group().title(),text)
            question=re.match(r'^(?:(?:excuse me|please|sorry) )?(?:what|where|when|why|who|which|how|do|does|did|is|are|can|could|would|will|have|has|should|may|am|was|were)\b',text.lower())
            lines.append(text[0].upper()+text[1:]+('?' if question else '.'))
    for i in range(0,len(data),1280):
        stream.accept_waveform(16000,data[i:i+1280].astype(np.float32)/32768)
        while model.is_ready(stream): model.decode_stream(stream)
        if model.is_endpoint(stream):
            flush()
            model.reset(stream)
    stream.accept_waveform(16000,np.zeros(9600,np.float32))
    stream.input_finished()
    while model.is_ready(stream): model.decode_stream(stream)
    flush()
    return lines


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('speech', type=Path, nargs='+')
    parser.add_argument('--noise',type=Path)
    parser.add_argument('--out',type=Path,required=True)
    parser.add_argument('--skip-clean',action='store_true')
    parser.add_argument('--asr-only',action='store_true')
    args=parser.parse_args()
    args.out.mkdir(exist_ok=True,parents=True)
    model=sherpa_onnx.OnlineRecognizer.from_transducer(
        tokens=str(asr/'tokens.txt'),encoder=str(asr/'encoder.int8.onnx'),
        decoder=str(asr/'decoder.onnx'),joiner=str(asr/'joiner.onnx'),
        num_threads=2,decoding_method='greedy_search',enable_endpoint_detection=True,
        rule2_min_trailing_silence=0.68,rule3_min_utterance_length=14.0)
    reference=words(' '.join(tour))
    results={'reference': {'en':tour}}
    for path in args.speech:
        s=read(path)
        variants={} if args.skip_clean else {'clean':np.rint(s).clip(-32768,32767).astype('<i2')}
        if args.noise:
            for db in (10,0): variants[f'snr{db}']=mix(s,read(args.noise),db)
        for label,pcm in variants.items():
            name=f'{path.stem}-{label}'
            (args.out/f'{name}.pcm').write_bytes(pcm.tobytes())
            en=recognize(model,pcm)
            d,subs,deletions,insertions=errors(reference,words(' '.join(en)))
            results[name]=dict(seconds=round(len(s)/16000,2),ref=len(reference),S=subs,D=deletions,I=insertions,
                               WER=round(100*d/len(reference),2),en=en)
            print(name,results[name],flush=True)
            (args.out/'asr.json').write_text(json.dumps(results,ensure_ascii=False,indent=2))
    if not args.asr_only:
        sentences=list(dict.fromkeys(s for r in results.values() for s in r['en']))
        out=subprocess.check_output(['bash','tools/test-translation.sh',*sentences],cwd=root,text=True)
        lines=out.splitlines()
        assert len(lines)==len(sentences)
        translations={s:line[len(s)+2:].rsplit('  ',1)[0] for s,line in zip(sentences,lines)}
        for r in results.values(): r['zh']=[translations[s] for s in r['en']]
    (args.out/'results.json').write_text(json.dumps(results,ensure_ascii=False,indent=2)+'\n')

if __name__=='__main__': main()
