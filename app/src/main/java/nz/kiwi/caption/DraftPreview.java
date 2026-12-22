package nz.kiwi.caption;

import android.os.Handler;
import android.os.SystemClock;
import android.util.Log;

import java.util.concurrent.Executor;
import java.util.function.BiConsumer;

/**
 * A single replaceable subtitle. The UI thread owns the text and timers. Generation runs
 * on the same executor as final translation, so we never load a second GGUF or run two
 * decodes at once. A commit invalidates queued work and interrupts generation at a token.
 */
final class DraftPreview {
    private static final long INTERVAL_MS = 2800;
    private final Handler main;
    private final Executor worker;
    private final LlmTranslator translator;
    private final BiConsumer<String, String> display;
    private final Runnable request = this::launch;
    private volatile long revision;
    private boolean enabled = true, busy, suspended;
    // Includes history edits. These can outlive a listening session, so clear/start must not reset it.
    private int pendingTranslations;
    private String english = "", chinese = "", requested = "";
    private long nextTime;

    DraftPreview(Handler main, Executor worker, LlmTranslator translator,
                 BiConsumer<String, String> display) {
        this.main = main;
        this.worker = worker;
        this.translator = translator;
        this.display = display;
    }

    void start() { clear(); enabled = true; suspended = false; }

    /** Called on the UI thread for both final captions and manual retranslations. */
    void submitTranslation(Runnable translate) {
        pendingTranslations++;
        main.removeCallbacks(request);
        if (busy) {
            // A manual edit can preempt a preview without committing the live English.
            String current = english;
            clear();
            show(current);
        }
        worker.execute(() -> {
            try {
                translate.run();
            } finally {
                main.post(() -> {
                    // While blocked, show() only updates the current English. Translate that
                    // latest version even if the speaker has paused and no update follows.
                    if (--pendingTranslations == 0) schedule();
                });
            }
        });
    }

    // Thermal throttling affects only speculative translation, never English or final text.
    void suspend(boolean value) {
        if (suspended == value) return;
        suspended = value;
        String current = english;
        clear();
        show(current);
    }
    void stop() { enabled = false; clear(); display.accept("", ""); }

    void clear() {
        ++revision;
        main.removeCallbacks(request);
        busy = false;
        nextTime = 0;
        english = chinese = requested = "";
    }

    void show(String text) {
        if (!enabled || text.equals(english)) return;
        // A revised recognition can replace words already translated. Do not display
        // an unrelated translation under that revision while waiting for a new one.
        if (text.isEmpty() || (!requested.isEmpty() && !text.regionMatches(true, 0, requested, 0, requested.length())))
            clear();
        english = text;
        display.accept(english, chinese);
        schedule();
    }

    private void schedule() {
        if (!enabled || suspended || busy || pendingTranslations != 0 || english.equals(requested)) return;
        main.removeCallbacks(request);
        // Wait for a short phrase. Don't invoke the model for every extra word.
        int added = english.substring(requested.length()).trim().split("\\s+").length;
        if (added < 4) return;
        main.postAtTime(request, Math.max(nextTime, SystemClock.uptimeMillis()));
    }

    private void launch() {
        if (!enabled || suspended || busy || pendingTranslations != 0 || english.isEmpty()) return;
        busy = true;
        requested = english;
        nextTime = SystemClock.uptimeMillis() + INTERVAL_MS;
        final long id = revision;
        final boolean stream = chinese.isEmpty();
        final String input = english;
        worker.execute(() -> {
            if (id != revision) return;
            String result = "";
            try {
                long[] last = {0};
                result = translator.preview(input, text -> {
                    long now = SystemClock.uptimeMillis();
                    if (!stream || text.isEmpty() || now - last[0] < 120) return;
                    last[0] = now;
                    main.post(() -> render(id, text));
                }, () -> id != revision);
            } catch (RuntimeException error) {
                // Final translation still runs when the recognizer commits the sentence.
                Log.w("Kiwi", "Preview unavailable", error);
            }
            String completed = result;
            main.post(() -> {
                if (id != revision) return;
                busy = false;
                render(id, completed);
                schedule();
            });
        });
    }

    private void render(long id, String text) {
        if (id != revision || text.isEmpty()) return;
        chinese = text;
        display.accept(english, chinese);
    }
}
