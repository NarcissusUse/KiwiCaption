"""Restore the pinned Android SDK and English ASR assets from k2-fsa releases.

Run from any directory using Python 3. Existing valid files are reused.
The application itself never downloads models.
"""
from hashlib import sha256
from pathlib import Path
from shutil import copyfileobj
from subprocess import run
from tarfile import open as open_tar
from tempfile import TemporaryDirectory

ROOT = Path(__file__).resolve().parents[1] / "app"
ASSETS = ROOT / "src" / "main" / "assets" / "asr"
LIBRARY = ROOT / "libs" / "sherpa-onnx-static-link-onnxruntime-1.13.8.aar"
SDK_HASH = "b22c3fc1b6a45666d28892bb2f7694beeb77a8362d7ebd77c1a5431ec9435471"
MODEL = "sherpa-onnx-nemo-streaming-fast-conformer-transducer-en-480ms-int8"
ARCHIVE_HASH = "da93061cbf7b708b6b65976f70b29f519be29df750d8cdcabf98c65645930f13"
FILES = {
    "encoder.int8.onnx": ("encoder.int8.onnx", "100c5616929a131b5b3c8c8ab0d83aaba2cdcae163acd8d190b4e5ffa5f7d051"),
    "decoder.onnx": ("decoder.int8.onnx", "4f04431988472f8c7b815f942aa6901976929c9e22353029681fcdb262da0164"),
    "joiner.onnx": ("joiner.int8.onnx", "d2d8e7290a6a8245a83ed211aa0dd8cdf8effb8a7c64fe392399561111b52f30"),
    "tokens.txt": ("tokens.txt", "618dc110fc2213886b52e063ff42329bbdf37a266ca7705184090fa5f39f3131"),
}


def valid(path, checksum):
    if not path.is_file():
        return False
    digest = sha256()
    with path.open("rb") as file:
        for chunk in iter(lambda: file.read(1024**2), b""):
            digest.update(chunk)
    return digest.hexdigest() == checksum


def download(release, dest, checksum):
    url = f"https://github.com/k2-fsa/sherpa-onnx/releases/download/{release}/{dest.name}"
    run(["curl", "--fail", "--location", "--retry", "3", "--output", str(dest), url], check=True)
    if not valid(dest, checksum):
        raise ValueError(f"SHA-256 mismatch: {url}")


if __name__ == "__main__":
    LIBRARY.parent.mkdir(parents=True, exist_ok=True)
    ASSETS.mkdir(parents=True, exist_ok=True)
    with TemporaryDirectory(dir=ROOT) as work:
        temp = Path(work)
        if not valid(LIBRARY, SDK_HASH):
            download("v1.13.8", temp / LIBRARY.name, SDK_HASH)
            (temp / LIBRARY.name).replace(LIBRARY)
        if not all(valid(ASSETS / dest, digest) for dest, (_, digest) in FILES.items()):
            archive = temp / f"{MODEL}.tar.bz2"
            download("asr-models", archive, ARCHIVE_HASH)
            with open_tar(archive, "r:bz2") as bundle:
                for dest, (src, digest) in FILES.items():
                    with bundle.extractfile(f"{MODEL}/{src}") as source, (temp / dest).open("wb") as out:
                        copyfileobj(source, out)
                    if not valid(temp / dest, digest):
                        raise ValueError(f"SHA-256 mismatch: {src}")
            for dest in FILES:
                (temp / dest).replace(ASSETS / dest)
    print("Verified Android sherpa-onnx SDK and all four FastConformer assets.")
