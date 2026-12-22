"""Compare both Parakeet recognizers. Models/audio stay under .test/."""
import argparse
import hashlib
import json
from pathlib import Path
import re
from statistics import median
from time import perf_counter
import unicodedata


HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
WORK = ROOT / ".test/v04"
RATE = 16000
SPEECH = ("history", "trip10", "trip0", "new10", "new0")
VERSIONS = ("v2", "v3")


def read_audio():
    import numpy as np

    def pcm(path):
        return np.fromfile(path, dtype="<i2").astype("f") / 32768

    audio = {k: pcm(ROOT / ".test/v03" / (k + ".pcm")) for k in (*SPEECH[:3], "noise")}
    voice = pcm(WORK / "daniel.pcm")
    noise = np.resize(audio["noise"], voice.size)
    for db in (10, 0):
        mix = voice + noise * np.linalg.norm(voice) / np.linalg.norm(noise) * 10 ** (-db / 20)
        mix = (mix * .92 / np.max(np.abs(mix))).astype("f")
        name = f"new{db}"
        # The desktop benchmark uses float32. Export signed PCM for the Android harness.
        audio[name] = mix
        np.rint(mix * 32768).astype("<i2").tofile(WORK / f"{name}.pcm")
    return audio


def cuts(x):
    import numpy as np

    frames = len(x) // 320
    energy = (x[:frames * 320].reshape(frames, 320) ** 2).mean(axis=1)
    energy = np.convolve(energy, np.ones(10), "same")
    v = [0]
    while frames - v[-1] > 1000:
        i = v[-1] + 600
        v.append(i + int(energy[i:i + 300].argmin()))
    return [k * 320 for k in v] + [len(x)]


def model(version):
    import sherpa_onnx as so

    directory = WORK / version
    tokens = directory / "tokens.txt"
    vocab = WORK / f"{version}.generated.vocab"
    # Match Refiner.writeVocab in the Android implementation.
    with vocab.open("w", encoding="utf8") as out:
        i = 0
        for line in tokens.read_text(encoding="utf8").split("\n"):
            pos = line.rfind(" ")
            if pos > 0:
                i += 1
                out.write(f"{line[:pos]}\t-{i / 1000}\n")
    return so.OfflineRecognizer.from_transducer(
        encoder=str(directory / "encoder.int8.onnx"),
        decoder=str(directory / "decoder.int8.onnx"),
        joiner=str(directory / "joiner.int8.onnx"),
        tokens=str(tokens), num_threads=2, model_type="nemo_transducer",
        decoding_method="modified_beam_search", max_active_paths=4, modeling_unit="bpe",
        bpe_vocab=str(vocab), hotwords_file=str(HERE / "hotwords.txt"), hotwords_score=2.0,
    )


def decode(recognizer, x):
    s = recognizer.create_stream()
    s.accept_waveform(RATE, x)
    recognizer.decode_stream(s)
    return s.result.text.strip()


def evaluate(rounds):
    import numpy as np
    import sherpa_onnx as so

    audio = read_audio()
    cases = (*SPEECH, "noise")
    bounds = {k: cuts(audio[{"trip0": "trip10", "new0": "new10"}.get(k, k)]) for k in cases}
    metadata = {
        k: dict(seconds=len(audio[k]) / RATE, cuts=[i / RATE for i in bounds[k]],
                sha256_float32=hashlib.sha256(audio[k].tobytes()).hexdigest()) for k in cases
    }
    engines = {v: model(v) for v in VERSIONS}
    for engine in engines.values():
        decode(engine, audio["history"][:8 * RATE])
    data = {v: {k: dict(seconds=[]) for k in cases} for v in VERSIONS}
    for n in range(rounds):
        for i, k in enumerate(cases):
            for v in VERSIONS[::1 if (i + n) % 2 == 0 else -1]:
                start = perf_counter()
                text = [decode(engines[v], audio[k][a:b]) for a, b in zip(bounds[k], bounds[k][1:])]
                elapsed = round(perf_counter() - start, 4)
                row = data[v][k]
                if row.setdefault("segments", text) != text:
                    raise RuntimeError(f"{v}/{k} varied across runs")
                row["seconds"].append(elapsed)
                print(n, v, k, elapsed, " ".join(text)[:100], flush=True)
        result = dict(numpy=np.__version__, sherpa_onnx=so.__version__, inputs=metadata, outputs=data)
        (WORK / "asr-results.json").write_text(json.dumps(result, indent=2, ensure_ascii=False) + "\n")


EXPAND = {
    "1840": "eighteen forty", "1975": "nineteen seventy five", "40": "forty",
    "6th": "sixth", "6": "sixth", "10": "ten", "15": "fifteen", "5": "five",
    "3": "three", "14": "fourteenth", "14th": "fourteenth", "2016": "twenty sixteen",
    "11": "eleven", "center": "centre", "harbor": "harbour",
}


def words(text):
    text = unicodedata.normalize("NFD", text.replace("’", "'").lower()).encode("ascii", "ignore").decode()
    text = re.sub(r"\$?12\.50\b", " twelve dollars fifty ", text)
    text = re.sub(r"(?<=[a-z])(?=\d)", " ", text)
    text = " ".join(EXPAND.get(w, w) for w in re.findall(r"[a-z]+(?:'[a-z]+)?|\d+(?:th)?", text))
    for day, month in (("sixth", "february"), ("fourteenth", "november")):
        text = re.sub(rf"on (?:the )?{day} (?:of )?{month}", f"on the {day} of {month}", text)
    return text.split()


def distance(a, b):
    costs = list(range(len(b) + 1))
    for i, x in enumerate(a):
        row = [i + 1]
        for j, y in enumerate(b):
            row.append(min(costs[j + 1] + 1, row[j] + 1, costs[j] + (x != y)))
        costs = row
    return costs[-1]


def score(data):
    history = words((HERE.parent / "new-zealand-history.txt").read_text())
    ferry = words((HERE.parent / "v0.3-app/ferry.txt").read_text())
    new = words((HERE / "unseen.txt").read_text())
    refs = dict(zip(SPEECH, (history, ferry, ferry, new, new)))
    count = sum(map(len, refs.values()))
    seconds = sum(data["inputs"][k]["seconds"] for k in SPEECH)
    for v in VERSIONS:
        results = data["outputs"][v]
        errors = {k: distance(ref, words(" ".join(results[k]["segments"]))) for k, ref in refs.items()}
        totals = [sum(x) for x in zip(*(results[k]["seconds"] for k in SPEECH))]
        mistakes = sum(errors.values())
        print(f"{v} {errors}: {mistakes}/{count}, {100 * mistakes / count:.2f}%")
        print(f"  seconds/min: {[round(t * 60 / seconds, 2) for t in totals]}, "
              f"median {median(totals) * 60 / seconds:.2f}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--run", action="store_true", help="run both models; default scores saved results")
    mode.add_argument("--prepare", action="store_true", help="export the two new Android PCM files only")
    parser.add_argument("--rounds", type=int, default=4)
    args = parser.parse_args()
    if args.prepare:
        read_audio()
        raise SystemExit
    if args.run:
        if args.rounds < 1:
            parser.error("rounds must be positive")
        evaluate(args.rounds)
    file = WORK / "asr-results.json" if args.run else HERE / "results.json"
    score(json.loads(file.read_text()))
