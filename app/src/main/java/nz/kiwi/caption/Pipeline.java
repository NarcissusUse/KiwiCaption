package nz.kiwi.caption;

import android.util.Log;

import java.util.ArrayDeque;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;

/**
 * Two-pass recognition. The capture thread feeds audio and pauses detected by the streaming
 * recognizer; a separate worker re-recognizes everything since the last committed point with
 * Parakeet and commits finished sentences through {@code onSentence}. The capture thread is never
 * blocked by the second pass, so the microphone buffer cannot overflow while it runs.
 */
final class Pipeline implements AutoCloseable {
    private static final int RATE = 16_000;
    private final Refiner refiner;
    private final VoiceGate gate;
    private final Runnable onRefined;
    private final Consumer<String> onSentence;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Audio audio = new Audio();
    private final ArrayDeque<String> waiting = new ArrayDeque<>();   // streaming text queued for refinement
    private volatile String held = "";
    private long windowStart; // retained left context, never used as evidence of new speech
    private String previous = "";
    private long committed;                                          // absolute sample index, worker only

    Pipeline(Refiner refiner, VoiceGate gate, Consumer<String> onSentence, Runnable onRefined) {
        this.gate = gate;
        this.onRefined = onRefined;
        this.refiner = refiner;
        this.onSentence = onSentence;
    }

    /** Capture thread. */
    void accept(short[] pcm, int n) { audio.append(pcm, n); }

    /** Capture thread: the streaming recognizer found a pause after {@code streamingText}. */
    void pause(String streamingText) { submit(streamingText, false); }

    /** Capture thread: stop. Everything left is committed. Returns when the worker is done. */
    Future<?> finish(String streamingText) { return submit(streamingText, true); }

    /** Text heard but not yet committed, shown in front of the live draft. */
    String pending() {
        StringBuilder b = new StringBuilder(held);
        synchronized (waiting) {
            for (String s : waiting) if (!s.isEmpty()) b.append(b.length() > 0 ? " " : "").append(s);
        }
        return b.toString();
    }

    /** Main thread, before a new session starts capturing. */
    void reset() {
        long start = audio.clear();
        synchronized (waiting) { waiting.clear(); }
        held = "";
        worker.execute(() -> { committed = windowStart = start; previous = held = ""; });
    }

    private Future<?> submit(String streamingText, boolean last) {
        String text = streamingText == null ? "" : streamingText;
        synchronized (waiting) { waiting.add(text); }
        long end = audio.end();
        return worker.submit(() -> {
            try {
                refine(end, last);
            } catch (RuntimeException | Error e) {
                Log.e("Kiwi", "Second pass", e);
                // Fall back to the streaming text rather than lose what was said.
                if (!held.isEmpty()) onSentence.accept(English.finish(held));
                if (!text.isEmpty()) onSentence.accept(English.finish(text));
                committed = windowStart = end;
                previous = "";
                audio.dropBefore(end);
                held = "";
            } finally {
                synchronized (waiting) { waiting.poll(); }
                onRefined.run();
            }
        });
    }

    private void refine(long end, boolean last) {
        float[] fresh = audio.slice(committed, end);
        if (fresh.length == 0 || (fresh.length < RATE / 4 && !(last && !held.isEmpty()))) {
            if (last) { committed = end; held = ""; }
            return;
        }
        // The second-pass decoder will produce plausible text even for silence.
        // Apply an independent speech test before biasing the beam with place names.
        if (!gate.hasSpeech(fresh) && held.isEmpty()) {
            // Preserve the onset of a quiet word crossing a forced boundary.
            committed = last ? end : Math.max(committed, end - RATE / 4);
            windowStart = committed;
            previous = "";
            audio.dropBefore(committed);
            held = "";
            return;
        }
        float[] samples = windowStart == committed ? fresh : audio.slice(windowStart, end);
        float boundary = (committed - windowStart) / (float) RATE;
        Refiner.Result result = Overlap.fresh(refiner.decode(samples), boundary, previous);
        float duration = samples.length / (float) RATE;
        Segmenter.Plan plan = Segmenter.plan(result, duration, last);
        for (String sentence : plan.commit()) {
            previous = sentence;
            onSentence.accept(sentence);
        }
        long keep = windowStart + Math.round(plan.keepFrom() * RATE);
        // The decoder sometimes omits the beginning of the next sentence at a
        // forced cut. If its last token was well before the cut, carry the
        // unaccounted tail into the next pass. The gate rejects silent tails.
        float[] times = result.starts();
        if (!last && keep >= end && times.length > 0 && duration - times[times.length - 1] > Segmenter.PAUSE_SECONDS) {
            keep = Math.max(end - RATE,
                    windowStart + Math.round((times[times.length - 1] + .16f) * RATE));
        }
        committed = Math.max(committed, Math.min(end, keep));
        // Decode the end of the previous clause again for context, without delaying the
        // current commit. Never advance the VAD cursor backwards into committed speech.
        windowStart = last || previous.isEmpty() || committed == end ? committed :
                Math.max(windowStart, committed - Math.round(Overlap.SECONDS * RATE));
        audio.dropBefore(windowStart);
        held = plan.held();
    }

    /** Waits for a running second pass so the recognizer can be released safely afterwards. */
    @Override public void close() {
        worker.shutdown();
        try { worker.awaitTermination(30, java.util.concurrent.TimeUnit.SECONDS); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        gate.close();
    }

    /** Growing PCM buffer addressed by absolute sample index. */
    private static final class Audio {
        private float[] data = new float[RATE * 40];
        private long base;      // absolute index of data[0]
        private int size;

        synchronized void append(short[] pcm, int n) {
            if (size + n > data.length) {
                float[] next = new float[Math.max(data.length * 2, size + n)];
                System.arraycopy(data, 0, next, 0, size);
                data = next;
            }
            for (int i = 0; i < n; i++) data[size + i] = pcm[i] / 32768f;
            size += n;
        }

        synchronized long end() { return base + size; }

        synchronized float[] slice(long from, long to) {
            int a = (int) Math.max(0, from - base), b = (int) Math.min(size, to - base);
            if (b <= a) return new float[0];
            float[] out = new float[b - a];
            System.arraycopy(data, a, out, 0, out.length);
            return out;
        }

        synchronized void dropBefore(long index) {
            int k = (int) Math.min(size, Math.max(0, index - base));
            if (k == 0) return;
            System.arraycopy(data, k, data, 0, size - k);
            size -= k;
            base += k;
        }

        synchronized long clear() { base += size; size = 0; return base; }
    }
}
