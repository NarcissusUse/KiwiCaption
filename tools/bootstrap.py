#!/usr/bin/env python3
"""Restore pinned, checksum-verified Android libraries and model assets.

First build from the project root (Python 3.10+, curl, JDK 21, Android SDK 36):

    python3 -m venv tools/.venv
    . tools/.venv/bin/activate
    python -m pip install sentencepiece==0.2.3 protobuf==7.37.0
    python tools/bootstrap.py
    export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
    export ANDROID_HOME="$HOME/Library/Android/sdk"
    ./gradlew :app:assembleDebug

Adjust JAVA_HOME and ANDROID_HOME on non-macOS systems. The debug APK is in
app/build/outputs/apk/debug/. For an independently signed local APK, install
Android Build Tools 36.1.0 and run bash tools/release.sh. Keep .signing private.
Optional desktop tests:

    python tools/bootstrap.py --desktop
    python tools/tokenizer_test.py
    bash tools/test-translation.sh "Where is the nearest bus stop?"

Existing valid assets are reused. The Android app itself needs no network.
"""
import argparse
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
import shutil
import subprocess
import sys
from tempfile import TemporaryDirectory

from asr_restore import valid

TOOLS = Path(__file__).resolve().parent
ROOT = TOOLS.parent
MT = ROOT / "app/src/main/assets/mt"
VOCAB = TOOLS / "mt-source"
HF = "https://huggingface.co/Xenova/opus-mt-en-zh/resolve/046f55aec303cdee3e0318604406d4df20f1e8ea"
MS = "https://modelscope.cn/models/Xenova/opus-mt-en-zh/resolve/563922a09e0e294a0f5785bffdaa758732da3714"
MT_FILES = {
    "onnx/encoder_model_quantized.onnx": "d3b7912bf6a9bd27e4c074c2df91d4ff3d5b4bc5f7f6c8d7cc9c805c98fbafee",
    "onnx/decoder_model_merged_quantized.onnx": "023be4f841f4c47cd65fffcbaa81c0d99d7f7e0138f7ba0e03fa220a4e688aff",
    "source.spm": "5775ddc9e3ff2fae91554da56468ad35ff56edaba870fea74447bc7234bfdaa8",
    "vocab.json": "22c957348eed495ee925afc40a36da3e387c8a34a734c8486967c2dca271613e",
}
TOKENS_SHA = "bd2352f3ef13f23c489ee67d18b361c2c71e66a3cb1da7f93e4a227c1d31153c"
ORT_VERSION = "1.22.0"
ANDROID_SHA = "04a4617a9c797cf49225595e45b5546081cb34c86ac817581141577d3b7dbfe2"
DESKTOP_SHA = "41bb3b51b6a2e489cd39f538d5a1c74e4333845ab1ccad63e752b6f19ebeee45"


def restore(dest, checksum, urls):
    if valid(dest, checksum):
        print(f"Verified {dest.name}", flush=True)
        return
    dest.parent.mkdir(parents=True, exist_ok=True)
    with TemporaryDirectory(dir=dest.parent) as work:
        temp = Path(work) / dest.name
        for url in urls:
            print(f"Downloading {url}", flush=True)
            result = subprocess.run([
                "curl", "--fail", "--silent", "--show-error", "--location",
                "--proto", "=https", "--connect-timeout", "15", "--max-time", "600",
                "--speed-limit", "1024", "--speed-time", "30", "--retry", "1",
                "--output", str(temp), url,
            ])
            if result.returncode:
                continue
            if valid(temp, checksum):
                temp.replace(dest)
                return
            print(f"SHA-256 mismatch from {url}", file=sys.stderr)
    raise RuntimeError(f"Cannot restore {dest}. Expected SHA-256 {checksum}.")


def ort_artifact(desktop):
    name, ext = ("onnxruntime", "jar") if desktop else ("onnxruntime-android", "aar")
    filename = f"{name}-{ORT_VERSION}.{ext}"
    path = f"com/microsoft/onnxruntime/{name}/{ORT_VERSION}/{filename}"
    urls = [f"https://{host}/maven2/{path}" for host in ("repo.maven.apache.org", "repo1.maven.org")]
    if desktop:
        return TOOLS / "ort-desktop.jar", DESKTOP_SHA, urls
    return ROOT / "app/libs" / filename, ANDROID_SHA, urls


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--desktop", action="store_true", help="also restore ONNX Runtime for desktop tests")
    args = parser.parse_args()
    if not shutil.which("curl"):
        parser.error("Install curl before bootstrapping.")
    try:
        from sentencepiece import sentencepiece_model_pb2  # noqa: F401
    except ImportError:
        parser.error("Install the tokenizer dependencies with python -m pip install sentencepiece protobuf")

    # Keep the ASR release checksums and archive extraction in a single place.
    subprocess.run([sys.executable, TOOLS / "asr_restore.py"], check=True)
    jobs = [ort_artifact(False)]
    if args.desktop:
        jobs.append(ort_artifact(True))
    for path, checksum in MT_FILES.items():
        directory = MT if path.startswith("onnx/") else VOCAB
        jobs.append((directory / Path(path).name, checksum, [f"{base}/{path}" for base in (HF, MS)]))
    with ThreadPoolExecutor(max_workers=3) as pool:
        futures = [pool.submit(restore, *job) for job in jobs]
        for future in futures:
            future.result()
    tokens = MT / "tokens.bin"
    if not valid(tokens, TOKENS_SHA):
        subprocess.run([sys.executable, TOOLS / "tokenizer_build.py"], check=True)
    if not valid(tokens, TOKENS_SHA):
        raise RuntimeError("Rebuilt tokens.bin failed SHA-256 verification.")
    print("Verified all runtime assets. Build with ./gradlew :app:assembleDebug.")


if __name__ == "__main__":
    main()
