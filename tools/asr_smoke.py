"""Run with sherpa-onnx==1.13.8 and numpy. Takes a 16 kHz, PCM16 mono WAV path and the
streaming model folder (the app's models/stream, e.g. pulled with adb)."""
import argparse
import sys
import time
import wave
from pathlib import Path

import numpy as np
import sherpa_onnx

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("path")
parser.add_argument("--models", default="models/stream", help="folder with encoder/decoder/joiner.int8.onnx and tokens.txt")
parser.add_argument("--expected", help="optional expected English text, case insensitive")
args = parser.parse_args()
assets = Path(args.models)

with wave.open(args.path, "rb") as wav:
    if not wav.getnframes():
        sys.exit("Empty WAV")
    if (wav.getnchannels(), wav.getsampwidth(), wav.getframerate()) != (1, 2, 16000):
        sys.exit("Expected a mono PCM16 WAV at 16000 Hz")
    samples = np.frombuffer(wav.readframes(wav.getnframes()), dtype="<i2").astype(np.float32) / 32768.0

model = sherpa_onnx.OnlineRecognizer.from_transducer(
    tokens=str(assets / "tokens.txt"), encoder=str(assets / "encoder.int8.onnx"),
    decoder=str(assets / "decoder.int8.onnx"), joiner=str(assets / "joiner.int8.onnx"),
    num_threads=2, model_type="", decoding_method="greedy_search",
    max_active_paths=4, enable_endpoint_detection=True, rule2_min_trailing_silence=0.68,
    rule3_min_utterance_length=10.0,
)
stream = model.create_stream()
stream.accept_waveform(16000, np.zeros(1280, dtype=np.float32))
segments = []
draft = ""
start = time.perf_counter()
for offset in range(0, len(samples), 1280):
    stream.accept_waveform(16000, samples[offset:offset+1280])
    while model.is_ready(stream):
        model.decode_stream(stream)
    text = model.get_result(stream).strip()
    if text != draft:
        print(f"{min(offset + 1280, len(samples))/16000:.2f} s  {text}")
        draft = text
    if model.is_endpoint(stream):
        if draft:
            segments.append(draft)
        model.reset(stream)
        draft = ""
stream.accept_waveform(16000, np.zeros(9600, dtype=np.float32))
stream.input_finished()
while model.is_ready(stream):
    model.decode_stream(stream)
tail = model.get_result(stream).strip()
if tail:
    segments.append(tail)
result = " ".join(segments)
print("Final:", result)
print(f"Audio {len(samples)/16000:.2f}s, inference {time.perf_counter() - start:.3f}s on this host")
if args.expected and result.casefold() != args.expected.casefold():
    sys.exit("English transcript mismatch")
