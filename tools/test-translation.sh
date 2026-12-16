#!/bin/bash
set -eu
cd "$(dirname "$0")/.."
mkdir -p .test/java
CP="tools/ort-desktop.jar:$ANDROID_HOME/platforms/android-36/android.jar:.test/java"
"$JAVA_HOME/bin/javac" -cp "$CP" -d .test/java app/src/main/java/nz/kiwi/caption/{MarianTokenizer,Translator,LocalPhrases}.java tools/TranslationSmoke.java
"$JAVA_HOME/bin/java" -cp "$CP" nz.kiwi.caption.TranslationSmoke "$@"
