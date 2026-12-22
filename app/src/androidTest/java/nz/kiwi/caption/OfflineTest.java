package nz.kiwi.caption;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.database.DataSetObserver;
import android.net.ConnectivityManager;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.widget.ListAdapter;

import java.io.BufferedInputStream;
import java.io.InputStream;
import java.io.FileInputStream;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Offline end-to-end check. Use only on test devices, as this writes the transcript to history.
 * Arguments: pcm=/path/on/device.pcm (16 kHz mono s16le, default asset voice.pcm),
 * realtime=true, expectEmpty=true, expectPreview=true, maxLines=N. See benchmarks/v0.3-app.
 */
public class OfflineTest extends Instrumentation {
    private Bundle args;

    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        this.args = args;
        start();
    }

    private static Object field(Object object, String name) {
        try {
            Field f = object.getClass().getDeclaredField(name);
            f.setAccessible(true);
            return f.get(object);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("Test field unavailable: " + name, e);
        }
    }

    private static boolean hasText(String s) {
        return !s.isEmpty() && !"…".equals(s);
    }

    // Capture adapter changes on the UI thread, including drafts that disappear before EOF.
    // This measures the data published to the caption list, not display hardware latency.
    private static final class Timings extends DataSetObserver {
        final ListAdapter adapter;
        long start, english = -1, preview = -1, commit = -1, chinese = -1;
        String firstDraft = "", firstPreview = "";

        Timings(MainActivity activity) {
            adapter = (ListAdapter) field(field(activity, "ui"), "adapter");
        }

        @Override public void onChanged() {
            int count = adapter.getCount();
            if (count == 0) return;
            long ms = SystemClock.elapsedRealtime() - start;
            // Only finalized rows are tappable. If present, the draft is always last.
            if (!adapter.isEnabled(count - 1)) {
                Object partial = adapter.getItem(count - 1);
                String en = (String) field(partial, "en");
                String zh = (String) field(partial, "zh");
                if (english < 0 && hasText(en)) { english = ms; firstDraft = en; }
                if (preview < 0 && hasText(zh)) { preview = ms; firstPreview = zh; }
            }
            if (adapter.isEnabled(0)) {
                if (commit < 0) commit = ms;
                if (chinese < 0 && hasText((String) field(adapter.getItem(0), "zh"))) chinese = ms;
            }
        }

        void save(Bundle report) {
            report.putLong("firstEnglishMillis", english);
            report.putLong("firstPreviewMillis", preview);
            report.putLong("firstCommitMillis", commit);
            report.putLong("firstChineseMillis", chinese);
            report.putString("firstDraft", firstDraft);
            report.putString("firstPreview", firstPreview);
        }
    }

    private boolean enabled(String key) {
        return Boolean.parseBoolean(args.getString(key));
    }

    @Override public void onStart() {
        Bundle report = new Bundle();
        try {
            Context c = getTargetContext();
            ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
            if (cm.getActiveNetwork() != null) throw new AssertionError("Turn off Wi-Fi and data first");
            String requested = args.getString("model");
            if (requested != null) {
                if (!requested.equals("v2") && !requested.equals("v3"))
                    throw new AssertionError("Expected model=v2 or v3");
                ModelStore model = new ModelStore(c, requested.equals("v3"));
                if (!model.allReady()) throw new AssertionError("Prepare " + requested + " offline first");
                model.remember(c);
            }
            long loadStart = SystemClock.elapsedRealtime();
            MainActivity activity = (MainActivity) startActivitySync(
                    new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            while (!(boolean) field(activity, "ready")) {
                if (SystemClock.elapsedRealtime() - loadStart > 180000)
                    throw new AssertionError("Loading failed or models missing");
                SystemClock.sleep(100);
                waitForIdleSync();
            }
            report.putLong("loadMillis", SystemClock.elapsedRealtime() - loadStart);
            String loaded = ((ModelStore) field(activity, "store")).version();
            report.putString("model", loaded);
            if (requested != null && !requested.equals(loaded)) throw new AssertionError("Wrong model");
            History history = (History) field(activity, "history");
            Pipeline pipeline = (Pipeline) field(activity, "pipeline");
            Timings timings = new Timings(activity);
            boolean realtime = enabled("realtime");
            String path = args.getString("pcm");
            byte[] data = new byte[2560];
            short[] block = new short[1280];
            long samples = 0;
            try (InputStream stream = new BufferedInputStream(path != null
                    ? new FileInputStream(path) : getContext().getAssets().open("voice.pcm"))) {
                runOnMainSync(() -> {
                    pipeline.reset();
                    history.begin();
                    timings.adapter.registerDataSetObserver(timings);
                    timings.start = SystemClock.elapsedRealtime();
                });
                int n;
                while ((n = stream.read(data)) > 0) {
                    if (n % 2 != 0) throw new AssertionError("Incomplete PCM sample");
                    int k = n / 2;
                    ByteBuffer.wrap(data, 0, n).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(block, 0, k);
                    samples += k;
                    // A microphone cannot deliver a block before its last sample has arrived.
                    if (realtime) {
                        long due = timings.start + samples / 16 - SystemClock.elapsedRealtime();
                        if (due > 0) SystemClock.sleep(due);
                    }
                    activity.feed(block, k);
                }
            }
            if (samples == 0) throw new AssertionError("Empty audio file");
            long audioEnd = SystemClock.elapsedRealtime();
            activity.finishFeed();
            waitForIdleSync(); // Ensure all commits have enqueued their translations.
            ExecutorService translations = (ExecutorService) field(activity, "translations");
            translations.submit(() -> {}).get(300, TimeUnit.SECONDS);
            waitForIdleSync();
            report.putLong("audioMillis", samples / 16);
            report.putLong("feedMillis", audioEnd - timings.start);
            report.putLong("tailMillis", SystemClock.elapsedRealtime() - audioEnd);
            StringBuilder result = new StringBuilder();
            runOnMainSync(() -> {
                timings.adapter.unregisterDataSetObserver(timings);
                timings.save(report);
                int i = 0;
                boolean incomplete = false;
                for (; !history.english(i).isEmpty(); i++) {
                    String zh = history.chinese(i);
                    result.append(history.english(i)).append(" | ").append(zh).append("\n");
                    if (!hasText(zh) || zh.contains("点按重试")) incomplete = true;
                }
                report.putInt("lines", i);
                report.putBoolean("incomplete", incomplete);
                history.end();
            });
            report.putString("transcript", result.toString());
            Log.i("KiwiTest", "Transcript\n" + result);
            int lines = report.getInt("lines");
            if (enabled("expectEmpty")) {
                if (lines != 0 || timings.commit >= 0 || timings.english >= 0 || timings.preview >= 0)
                    throw new AssertionError("Unexpected captions on a noise-only input");
            } else {
                if (lines == 0) throw new AssertionError("Empty transcript");
                if (report.getBoolean("incomplete") || !result.toString().matches("(?s).*?[一-龥].*"))
                    throw new AssertionError("Missing translation");
                if (enabled("expectPreview") && timings.preview < 0)
                    throw new AssertionError("No Chinese preview");
                if (lines > Integer.parseInt(args.getString("maxLines", "2147483647")))
                    throw new AssertionError("Too many caption rows");
            }
            finish(Activity.RESULT_OK, report);
        } catch (Throwable e) {
            Log.e("KiwiTest", "Failure", e);
            report.putString("failure", e.toString());
            finish(Activity.RESULT_CANCELED, report);
        }
    }
}
