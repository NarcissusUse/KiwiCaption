package nz.kiwi.caption;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/** Host-only timing fixture. A non-zero PCM sample identifies one token, not real speech. */
final class Refiner {
    record Result(String[] tokens, float[] starts) {}
    static String joinTokens(String[] tokens, int from, int to) {
        return String.join("", Arrays.copyOfRange(tokens, from, to)).trim();
    }

    int maxWindow;
    Result decode(float[] audio) {
        maxWindow = Math.max(maxWindow, audio.length);
        List<String> words = new ArrayList<>();
        List<Float> start = new ArrayList<>();
        for (int i = 0; i < audio.length; i++) {
            int id = (int) (audio[i] * 32768);
            if (id == 0) continue;
            words.add(" token" + id + (id % 4 == 0 ? "." : ""));
            start.add(i / 16000f);
        }
        float[] times = new float[start.size()];
        for (int i = 0; i < times.length; i++) times[i] = start.get(i);
        return new Result(words.toArray(new String[0]), times);
    }
}

final class VoiceGate {
    boolean hasSpeech(float[] audio) {
        for (float x : audio) if (x != 0) return true;
        return false;
    }
    void close() {}
}

public final class LongSessionCheck {
    public static void main(String[] args) throws Exception {
        List<String> rows = new ArrayList<>();
        Refiner engine = new Refiner();
        // Keep at most three refinements outstanding while exercising both threads.
        Semaphore slots = new Semaphore(3);
        try (Pipeline pipe = new Pipeline(engine, new VoiceGate(), rows::add, slots::release)) {
            pipe.reset();
            short[] block = new short[1280];
            for (int chunk = 0; chunk < 450; chunk++) {
                if (!slots.tryAcquire(5, TimeUnit.SECONDS)) throw new AssertionError("worker stalled");
                for (int i = 0; i < 100; i++) {
                    Arrays.fill(block, (short) 0);
                    // Last word starts just 80 ms before each forced cut. The last sentence
                    // must be held, re-decoded, and committed exactly once.
                    for (int t = 0; t < 8; t++) {
                        int offset = (t + 1) * 16000 - 1280 - i * 1280;
                        if (offset >= 0 && offset < block.length) block[offset] = (short) (8*chunk+t+1);
                    }
                    pipe.accept(block, block.length);
                }
                pipe.pause("");
            }
            pipe.finish("").get(10, TimeUnit.SECONDS);
            if (rows.size() != 900 || !pipe.pending().isEmpty()) throw new AssertionError(rows.size());
            for (int i = 0; i < rows.size(); i++) {
                int a = 4*i+1;
                String expected = "token" + a + " token" + (a+1) + " token" + (a+2) + " token" + (a+3) + ".";
                if (!expected.equals(rows.get(i))) throw new AssertionError(i + " " + rows.get(i));
            }
            if (engine.maxWindow > 14*16000) throw new AssertionError("Unbounded carryover");
            pipe.reset();
            pipe.accept(new short[16000], 16000);
            pipe.finish("").get(5, TimeUnit.SECONDS);
            if (rows.size() != 900) throw new AssertionError("Previous audio leaked into next session");
            System.out.println("3600 synthetic tokens, 900 exact rows, longest decode "
                    + engine.maxWindow / 16000f + " s, silent restart OK");
        }
    }
}
