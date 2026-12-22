#!/bin/bash
# Replay 45,000 blocks through the actual Pipeline, with deterministic ASR and VAD substitutes.
set -euo pipefail
cd "$(dirname "$0")/.."
out=build/session-test
mkdir -p "$out"
echo 'package android.util; public class Log { public static int e(String tag, String msg, Throwable t) {throw new AssertionError(msg, t);} }' > "$out/Log.java"
javac --release 17 -d "$out" "$out/Log.java" tools/LongSessionCheck.java \
    app/src/main/java/nz/kiwi/caption/{Pipeline,Segmenter,Overlap,English}.java
java -Xmx96m -cp "$out" nz.kiwi.caption.LongSessionCheck
