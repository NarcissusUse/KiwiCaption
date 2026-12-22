#!/bin/bash
# No JNI, emulator, internet or speech models required. Run tools/bootstrap.py for the AAR.
set -euo pipefail
cd "$(dirname "$0")/.."
out=build/numbers-test
mkdir -p "$out"
unzip -p app/libs/sherpa-onnx-static-link-onnxruntime-*.aar classes.jar > "$out/sherpa.jar"
jar="$ANDROID_HOME/platforms/android-36/android.jar"
javac --release 17 -cp "$out/sherpa.jar:$jar" -d "$out" \
    app/src/main/java/nz/kiwi/caption/{Segmenter,Overlap,Refiner,TranslationPrompt,LlmTranslator,Money,LocalPhrases,Glossary}.java \
    tools/NumbersCheck.java
java -cp "$out:$out/sherpa.jar" nz.kiwi.caption.NumbersCheck
