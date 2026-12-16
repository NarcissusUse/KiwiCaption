import json,re,sys,time,urllib.request
port=sys.argv[1]; tag=sys.argv[2]; out=sys.argv[3]
GLOSS=[("Māori","毛利"),("Maori","毛利"),("Waitangi","怀唐伊"),("Waitangi Tribunal","怀唐伊法庭"),("coach","大巴"),("the Crown","英国王室"),("Bay of Islands","岛屿湾"),("sovereignty","主权")]
def ask(prompt):
    body=json.dumps({"messages":[{"role":"user","content":prompt}],"temperature":0,"top_k":1,"repeat_penalty":1.05,"max_tokens":400}).encode()
    t=time.time()
    r=json.load(urllib.request.urlopen(urllib.request.Request(f"http://127.0.0.1:{port}/v1/chat/completions",body,{"Content-Type":"application/json"})))
    return r["choices"][0]["message"]["content"].strip(),time.time()-t,r.get("timings",{})
def plain(s): return f"将以下文本翻译为中文，注意只需要输出翻译后的结果，不要额外解释：\n\n{s}"
def gloss(s):
    g="".join(f"{a} 翻译成 {b}\n" for a,b in GLOSS if a.lower() in s.lower())
    return (f"参考下面的翻译：\n{g}" if g else "")+plain(s)
def ctx(s,prev):
    g="".join(f"{a} 翻译成 {b}\n" for a,b in GLOSS if a.lower() in s.lower())
    bg="新西兰旅游大巴上的导游历史讲解。"+(f"上一句：{prev}" if prev else "")
    return f"【背景信息】\n{bg}\n"+(f"\n参考下面的翻译：\n{g}" if g else "")+f"\n请结合背景信息将以下文本翻译为中文，只输出译文。\n\n【待翻译文本】\n{s}"
def sents(t): return [x.strip() for x in re.split(r'(?<=[.?!])\s+',t) if x.strip()]
ref=open('/Users/xiaodi/Code/KiwiCaption/benchmarks/new-zealand-history.txt').read().strip().splitlines()
asr=json.load(open('/private/tmp/kiwi-asr-extra/v2.json'))['results']
inputs={"ref":ref,"v2-Karen-snr0":sents(' '.join(asr['Karentour-snr0']['en'])),"v2-Daniel-snr0":sents(' '.join(asr['Danieltour-snr0']['en']))}
res={}
for name,ss in inputs.items():
  for mode in (["plain","gloss","ctx"] if name=="ref" else ["ctx"]):
    rows=[];prev=None
    for s in ss:
        p={"plain":plain(s),"gloss":gloss(s),"ctx":ctx(s,prev)}[mode]
        zh,dt,tm=ask(p);rows.append(dict(en=s,zh=zh,sec=round(dt,2),tok_s=round(tm.get("predicted_per_second",0),1),prompt_ms=round(tm.get("prompt_ms",0))));prev=s
        print(tag,name,mode,round(dt,2),'|',zh,flush=True)
    res[f"{name}/{mode}"]=rows
json.dump(res,open(out,'w'),ensure_ascii=False,indent=1)
