"""Desktop check of the bundled detector. Run after bootstrap.py and fixtures.py.

Requires numpy and sherpa-onnx==1.13.8. Optional --replies uses macOS say + ffmpeg.
Only tests the detector. Use Android OfflineTest for actual transcript checks.
"""

import argparse
from pathlib import Path
import subprocess
import tempfile

import numpy as np
import sherpa_onnx

ROOT = Path(__file__).resolve().parents[2]
RATE = 16_000


def make_detector():
    config = sherpa_onnx.VadModelConfig()
    config.silero_vad.model = str(ROOT / "app/src/main/assets/silero_vad.onnx")
    config.silero_vad.threshold = 0.85
    config.silero_vad.min_speech_duration = 0.09
    return sherpa_onnx.VoiceActivityDetector(config, buffer_size_in_seconds=30)


def has_speech(detector, samples):
    """Mirror the reset, limited gain and frame padding in VoiceGate.java."""
    detector.reset()
    peak = np.max(np.abs(samples))
    if peak == 0:
        return False
    data = samples * np.clip(0.08 / peak, 1, 32)
    data = np.pad(data, (0, (-len(samples)) % 512 + 512)).astype(np.float32)
    for frame in data.reshape(-1, 512):
        detector.accept_waveform(frame)
        if detector.is_speech_detected():
            return True
    return False


def replies():
    with tempfile.TemporaryDirectory() as td:
        path = Path(td) / "word.aiff"
        for speaker in ("Daniel", "Karen"):
            for word in ("yes", "no", "thanks", "hi"):
                subprocess.run(["say", "-v", speaker, word, "-o", path], check=True)
                raw = subprocess.check_output(["ffmpeg", "-loglevel", "error", "-i", path,
                                               "-ac", "1", "-ar", str(RATE), "-f", "s16le", "-"])
                yield np.frombuffer(raw, "<i2")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--fixtures", type=Path, default=ROOT / ".test/v03")
    parser.add_argument("--history", type=Path, default=ROOT / ".test/bus/all",
                        help="Optional full set of Karen/Daniel tour PCM files")
    parser.add_argument("--replies", action="store_true")
    args = parser.parse_args()
    detector = make_detector()
    failures = []

    def check(name, audio, expected):
        if has_speech(detector, audio) != expected:
            failures.append(name)

    for name in ("pausetrip0", "pausetrip10"):
        data = np.fromfile(args.fixtures / f"{name}.pcm", "<i2").astype(np.float32) / 32768
        check(name, data, True)
        check(name + " tail", data[-6*RATE:], False)
    for name in ("noise", "random", "silent"):
        data = np.fromfile(args.fixtures / f"{name}.pcm", "<i2").astype(np.float32) / 32768
        check(name, data, False)
        for offset in range(0, len(data), 5 * RATE):
            check(f"{name} at {offset}", data[max(0, offset - RATE//4):offset + 5*RATE], False)

    windows = []
    files = [args.history / f"{speaker}tour-{snr}.pcm"
             for speaker in ("Karen", "Daniel") for snr in ("clean", "snr0", "snr10")]
    if not all(path.is_file() for path in files):
        print("Using history.pcm because full tour recordings are unavailable")
        files = [args.fixtures / "history.pcm"]
    for path in files:
        raw = np.fromfile(path, "<i2")
        windows.extend(raw[i:i+RATE] for i in range(0, len(raw) - RATE//2, RATE))

    def measure(name, clips):
        for attenuation in (0, 40, 60):
            count = 0
            for clip in clips:
                samples = np.rint(clip.astype(np.float32) * 10**(-attenuation/20)) / 32768
                count += has_speech(detector, samples)
            print(f"{name} at {-attenuation} dB: {count}/{len(clips)} windows passed")
            # The most severe attenuation also tests 16-bit quantization limits.
            if attenuation <= 40 and (not clips or count != len(clips)):
                failures.append(f"{name} at {-attenuation} dB")

    measure("tour", windows)
    if args.replies:
        measure("short replies", list(replies()))
    if failures:
        raise SystemExit("VAD regression: " + ", ".join(failures))
    print("Speech and noise controls passed")


if __name__ == "__main__":
    main()
