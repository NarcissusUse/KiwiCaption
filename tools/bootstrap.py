#!/usr/bin/env python3
"""Restore pinned, checksum-verified build inputs: sherpa-onnx, Silero VAD and llama.cpp.

First build from the project root (Python 3.10+, curl, JDK 21, Android SDK 36,
NDK 29.0.14206865 and CMake 4.1.2 from the SDK manager):

    python3 tools/bootstrap.py
    export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
    export ANDROID_HOME="$HOME/Library/Android/sdk"
    ./gradlew :app:assembleDebug

Adjust JAVA_HOME and ANDROID_HOME on non-macOS systems. The APK includes a 1.25 MB speech
detector. The app downloads about 2.16 GB of ASR and translation models on first launch.
"""
import argparse
from pathlib import Path
import shutil
import subprocess
import sys
import tarfile
from tempfile import TemporaryDirectory
from zipfile import ZipFile

from asr_restore import download, valid

TOOLS = Path(__file__).resolve().parent
LLAMA = TOOLS / "llama.cpp"
LLAMA_TAG = "b13368"
LLAMA_SHA = "81e1232e7d10e175aeb1fcde4457c8f560475883c227639f18e7a7d995039f19"

VAD = TOOLS.parent / "app" / "src" / "main" / "assets" / "silero_vad.onnx"
VAD_SHA = "59892301a48e373121ff29ef512598b4e5ff7ebba1a461e05d490fb3c21b354b"
VAD_WHEEL = ("https://files.pythonhosted.org/packages/45/e4/"
             "5b8e7edbd7dd64c56a5f2b6794cef3479a9cf6953cd369386a94e5a45f21/"
             "silero_vad-6.3-py3-none-any.whl")
VAD_WHEEL_SHA = "4ac390372ab796e13051684f3f61bb87e2ee49ed947626285f4d55a19e6a3b90"


def restore_vad():
    # Read one ONNX file directly from the official distribution. No Python ML dependencies.
    if not valid(VAD, VAD_SHA):
        VAD.parent.mkdir(parents=True, exist_ok=True)
        with TemporaryDirectory(dir=TOOLS) as work:
            wheel = Path(work) / "silero.whl"
            model = Path(work) / VAD.name
            download(VAD_WHEEL, wheel, VAD_WHEEL_SHA)
            with ZipFile(wheel) as archive:
                model.write_bytes(archive.read("silero_vad/data/silero_vad_16k_op15.onnx"))
            if not valid(model, VAD_SHA):
                raise RuntimeError("SHA-256 mismatch for Silero VAD")
            model.replace(VAD)
    print("Verified Silero VAD 6.3", flush=True)


def restore_llama():
    stamp = LLAMA / ".kiwi-source"
    if stamp.is_file() and stamp.read_text().strip() == LLAMA_SHA:
        print(f"Verified llama.cpp {LLAMA_TAG}", flush=True)
        return
    with TemporaryDirectory(dir=TOOLS) as work:
        archive = Path(work) / "llama.tar.gz"
        url = f"https://github.com/ggml-org/llama.cpp/archive/refs/tags/{LLAMA_TAG}.tar.gz"
        print(f"Downloading {url}", flush=True)
        subprocess.run(["curl", "--fail", "--silent", "--show-error", "--location", "--proto", "=https",
                        "--retry", "2", "--output", str(archive), url], check=True)
        if not valid(archive, LLAMA_SHA):
            raise RuntimeError(f"SHA-256 mismatch for {url}")
        with tarfile.open(archive) as bundle:
            bundle.extractall(work, filter="data")
        if LLAMA.exists():
            shutil.rmtree(LLAMA)
        (Path(work) / f"llama.cpp-{LLAMA_TAG}").replace(LLAMA)
    stamp.write_text(LLAMA_SHA + "\n")
    print(f"Extracted llama.cpp {LLAMA_TAG}", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.parse_args()
    if not shutil.which("curl"):
        parser.error("Install curl before bootstrapping.")
    subprocess.run([sys.executable, TOOLS / "asr_restore.py"], check=True)
    restore_vad()
    restore_llama()
    print("Verified all build inputs. Build with ./gradlew :app:assembleDebug.")


if __name__ == "__main__":
    main()
