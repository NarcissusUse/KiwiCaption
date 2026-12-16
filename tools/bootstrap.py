#!/usr/bin/env python3
"""Restore pinned, checksum-verified build inputs: the sherpa-onnx Android SDK and llama.cpp source.

First build from the project root (Python 3.10+, curl, JDK 21, Android SDK 36,
NDK 29.0.14206865 and CMake 4.1.2 from the SDK manager):

    python3 tools/bootstrap.py
    export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
    export ANDROID_HOME="$HOME/Library/Android/sdk"
    ./gradlew :app:assembleDebug

Adjust JAVA_HOME and ANDROID_HOME on non-macOS systems. The APK holds no model
weights; the app downloads about 2.15 GB of models on first launch (see ModelStore.java).
"""
import argparse
from pathlib import Path
import shutil
import subprocess
import sys
import tarfile
from tempfile import TemporaryDirectory

from asr_restore import valid

TOOLS = Path(__file__).resolve().parent
LLAMA = TOOLS / "llama.cpp"
LLAMA_TAG = "b13368"
LLAMA_SHA = "81e1232e7d10e175aeb1fcde4457c8f560475883c227639f18e7a7d995039f19"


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
    restore_llama()
    print("Verified all build inputs. Build with ./gradlew :app:assembleDebug.")


if __name__ == "__main__":
    main()
