"""Restore the pinned sherpa-onnx Android SDK from the k2-fsa release.

Run from any directory using Python 3. An existing valid file is reused.
The app downloads its two ASR models on first launch. bootstrap.py restores the bundled VAD.
"""
from hashlib import sha256
from pathlib import Path
from subprocess import run
from tempfile import TemporaryDirectory

ROOT = Path(__file__).resolve().parents[1] / "app"
LIBRARY = ROOT / "libs" / "sherpa-onnx-static-link-onnxruntime-1.13.8.aar"
SDK_HASH = "b22c3fc1b6a45666d28892bb2f7694beeb77a8362d7ebd77c1a5431ec9435471"


def valid(path, checksum):
    if not path.is_file():
        return False
    digest = sha256()
    with path.open("rb") as file:
        for chunk in iter(lambda: file.read(1024**2), b""):
            digest.update(chunk)
    return digest.hexdigest() == checksum


def download(url, dest, checksum):
    run(["curl", "--fail", "--location", "--proto", "=https", "--retry", "3", "--output", str(dest), url], check=True)
    if not valid(dest, checksum):
        raise ValueError(f"SHA-256 mismatch: {url}")


if __name__ == "__main__":
    LIBRARY.parent.mkdir(parents=True, exist_ok=True)
    if not valid(LIBRARY, SDK_HASH):
        with TemporaryDirectory(dir=ROOT) as work:
            temp = Path(work) / LIBRARY.name
            download(f"https://github.com/k2-fsa/sherpa-onnx/releases/download/v1.13.8/{LIBRARY.name}", temp, SDK_HASH)
            temp.replace(LIBRARY)
    print("Verified Android sherpa-onnx SDK.")
