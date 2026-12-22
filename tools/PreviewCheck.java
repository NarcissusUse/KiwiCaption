package nz.kiwi.caption;

import android.os.Handler;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

// Stand-in for JNI. The hook represents a UI callback during generation.
final class LlmTranslator {
    Runnable during;
    final List<String> inputs = new ArrayList<>();
    String preview(String en, Consumer<String> partial, BooleanSupplier cancelled) {
        inputs.add(en);
        partial.accept("partial:" + en);
        if (during != null) {
            during.run();
            during = null;
            assert cancelled.getAsBoolean();
        }
        return "complete:" + en;
    }
}

public class PreviewCheck {
    public static void main(String[] args) {
        Handler main = new Handler();
        ArrayDeque<Runnable> worker = new ArrayDeque<>();
        LlmTranslator translator = new LlmTranslator();
        List<String> shown = new ArrayList<>(), finals = new ArrayList<>();
        DraftPreview preview = new DraftPreview(main, worker::add, translator,
                (en, zh) -> { if (!zh.isEmpty()) shown.add(zh); });
        String old = "Please wait beside the library";
        String latest = "Please wait outside the bus";

        // A burst of commits must not enqueue speculative work, even if the text changes.
        preview.show(old);
        preview.submitTranslation(() -> finals.add("one"));
        preview.submitTranslation(() -> finals.add("two"));
        for (int i = 0; i < 30; i++) {
            preview.show(old + " " + i);
            main.drain();
        }
        assert worker.size() == 2;
        worker.remove().run();
        main.drain();
        assert worker.size() == 1;
        preview.show(latest);
        worker.remove().run();
        main.drain();
        assert worker.size() == 1 && finals.equals(List.of("one", "two"));
        worker.remove().run();
        main.drain();
        assert translator.inputs.equals(List.of(latest)) && shown.contains("complete:" + latest);

        // A manual edit takes priority over a running preview, including posted partial text.
        shown.clear();
        preview.show(old);
        main.drain();
        translator.during = () -> preview.submitTranslation(() -> finals.add("edit"));
        worker.remove().run();
        main.drain();
        assert shown.isEmpty() && worker.size() == 1;
        preview.stop();
        preview.start();
        preview.show(latest);
        main.drain();
        assert worker.size() == 1;
        preview.suspend(true);
        worker.remove().run();
        main.drain();
        assert worker.isEmpty() && finals.contains("edit");
        preview.suspend(false);
        main.drain();
        assert worker.size() == 1;
        preview.stop();
        int count = translator.inputs.size();
        worker.remove().run();
        main.drain();
        assert shown.isEmpty() && worker.isEmpty() && translator.inputs.size() == count;

        // Even a failure must release the gate and translate the latest unchanged English.
        preview.start();
        preview.submitTranslation(() -> { throw new IllegalStateException("expected"); });
        preview.show(latest);
        try { worker.remove().run(); throw new AssertionError(); }
        catch (IllegalStateException expected) { /* translation failure */ }
        main.drain();
        worker.remove().run();
        main.drain();
        assert shown.contains("complete:" + latest) && worker.isEmpty();
        System.out.println("Preview scheduling checks passed");
    }
}
