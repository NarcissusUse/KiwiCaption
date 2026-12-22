#!/bin/bash
# Replay UI and worker tasks deterministically on a JDK, without loading Android or JNI.
set -euo pipefail
cd "$(dirname "$0")/.."
out=build/preview-test
mkdir -p "$out"
cat > "$out/Handler.java" <<'EOF'
package android.os;
import java.util.ArrayDeque;
public class Handler {
    public final ArrayDeque<Runnable> queue = new ArrayDeque<>();
    public boolean post(Runnable r) { return queue.add(r); }
    public void removeCallbacks(Runnable r) { queue.removeIf(item -> item == r); }
    public boolean postAtTime(Runnable r,long time) { return post(r); }
    public void drain() { while (!queue.isEmpty()) queue.remove().run(); }
}
EOF
echo 'package android.os; public class SystemClock { public static long uptimeMillis() { return 5000; } }' > "$out/SystemClock.java"
echo 'package android.util; public class Log { public static void w(String tag,String msg,Throwable ex) {} }' > "$out/Log.java"
javac --release 17 -d "$out" "$out"/{Handler,Log,SystemClock}.java \
    app/src/main/java/nz/kiwi/caption/DraftPreview.java tools/PreviewCheck.java
java -ea -cp "$out" nz.kiwi.caption.PreviewCheck
