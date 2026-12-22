"""Generate local-only 16 kHz signed little-endian mono audio for OfflineTest."""

import argparse
import hashlib
from pathlib import Path
import subprocess
import tempfile
import wave

import numpy as np

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
RATE = 16_000


def extract_noise(clean, loud, mild):
    """Solve for the clean signal's scale in the two peak-normalized bus mixes."""
    if len(clean) < RATE * 30 or not len(clean) == len(loud) == len(mild):
        raise ValueError("Expected three aligned history recordings at least 30 s long")
    # loud = k*clean + n, mild = c*(k*clean + n/sqrt(10)) = a*clean + b*loud.
    a, b = np.linalg.lstsq(np.column_stack((clean, loud)), mild, rcond=None)[0]
    if b <= 0 or np.std(mild - a * clean - b * loud) > 2:
        raise ValueError("History recordings must be mixes of the same signal and noise")
    noise = loud - clean * (a / (b * (10**.5 - 1)))
    if not np.isclose(np.linalg.norm(loud - noise), np.linalg.norm(noise), rtol=.001):
        raise ValueError("The snr0 signal and noise levels do not match")
    return noise


def synthesize(script):
    with tempfile.TemporaryDirectory() as tmp:
        audio = Path(tmp) / "ferry.aiff"
        subprocess.run(["say", "-v", "Karen", "-r", "154", "-f", script,
                        "-o", audio], check=True)
        return subprocess.check_output(["ffmpeg", "-loglevel", "error", "-i", audio,
                                        "-ac", "1", "-ar", str(RATE), "-f", "s16le", "-"])


def from_wav(path):
    """Rebuild the history mixes on a clean checkout, without installing the v0.1 models."""
    clean = np.frombuffer(synthesize(HERE.parent / "new-zealand-history.txt"), "<i2").astype(float)
    clean -= clean.mean()
    with wave.open(str(path), "rb") as wav:
        if (wav.getframerate(), wav.getnchannels(), wav.getsampwidth()) != (RATE, 1, 2):
            raise ValueError("Use the 16 kHz mono 16-bit DEMAND bus recording")
        noise = np.frombuffer(wav.readframes(len(clean)), "<i2").astype(float)
    if len(noise) != len(clean) or noise.std() == 0:
        raise ValueError("Bus recording is silent or too short")
    noise -= noise.mean()

    def mix(db):
        x = clean + noise * (np.linalg.norm(clean) / np.linalg.norm(noise) * 10**(-db / 20))
        return np.rint(x * (30_000 / np.abs(x).max()))

    return np.rint(clean), mix(0), mix(10)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    source = parser.add_mutually_exclusive_group()
    source.add_argument("--source", type=Path, default=ROOT / ".test/bus/all")
    source.add_argument("--noise", type=Path, help="Build history inputs with Karen and a DEMAND WAV")
    parser.add_argument("--out", type=Path, default=ROOT / ".test/v03")
    parser.add_argument("--speech", type=Path, help="Existing clean ferry s16le PCM instead of macOS say")
    args = parser.parse_args()
    clean, loud, mild = from_wav(args.noise) if args.noise else (
        np.fromfile(args.source / f"Karentour-{label}.pcm", dtype="<i2").astype(float)
        for label in ("clean", "snr0", "snr10")
    )
    noise = extract_noise(clean, loud, mild)
    raw = args.speech.read_bytes() if args.speech else synthesize(HERE / "ferry.txt")
    speech = np.frombuffer(raw, "<i2").astype(float)
    cut = round(4.68 * RATE)
    if not cut + 6 * RATE <= len(speech) <= len(noise):
        raise ValueError("Check the clean ferry audio length")
    speech -= speech.mean()
    background = noise[:len(speech)].copy()
    background -= background.mean()
    args.out.mkdir(parents=True, exist_ok=True)

    def save(name, data):
        pcm = np.rint(data).clip(-32768, 32767).astype("<i2").tobytes()
        (args.out / f"{name}.pcm").write_bytes(pcm)
        print(f"{name:14} {len(data) / RATE:7.3f}s  {hashlib.sha256(pcm).hexdigest()}")

    save("history", mild)
    for db in (0, 10):
        n = background * np.linalg.norm(speech) / np.linalg.norm(background) * 10**(-db/20)
        mix = speech + n
        gain = 30_000 / np.abs(mix).max()
        save(f"trip{db}", gain * mix)
        # Identical first sentence followed by six seconds of just the same background.
        save(f"pausetrip{db}", gain * np.concatenate([mix[:cut], n[cut:cut+RATE*6]]))
    save("silent", np.zeros(RATE * 10))
    random = np.random.default_rng(30).normal(size=RATE * 12)
    save("random", np.convolve(random, np.ones(40)/40, "same") * 15_000)
    noise = noise[:RATE*30]
    save("noise", 30_000 * noise / np.abs(noise).max())


if __name__ == "__main__":
    main()
