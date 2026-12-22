package nz.kiwi.caption;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Hy-MT3 English → Simplified Chinese through llama.cpp. One generation at a time (single worker).
 * Each sentence is translated with the previous sentence as context and with glossary references
 * for the names it contains. Every number in the English must survive into the Chinese; if one
 * is missing the sentence is translated again with the number pinned as a reference.
 */
final class LlmTranslator implements AutoCloseable {
    static { System.loadLibrary("kiwi_llm"); }

    interface Callback { boolean onText(byte[] utf8); }

    private static native long nativeLoad(String path, int nCtx, int threads);
    private static native byte[] nativeGenerate(long handle, byte[] prompt, int maxTokens, Callback callback);
    private static native void nativeCancel(long handle);
    private static native void nativeFree(long handle);


    private long handle;

    LlmTranslator(File model, int threads) {
        handle = nativeLoad(model.getAbsolutePath(), 2048, threads);
        if (handle == 0) throw new IllegalStateException("翻译模型加载失败");
    }

    /** Cancellable draft on the same worker as final translations. No context, retry or history. */
    String preview(String english, Consumer<String> partial, BooleanSupplier cancel) {
        String en = english.trim();
        if (en.isEmpty() || cancel.getAsBoolean()) return "";
        String phrase = LocalPhrases.find(en);
        if (phrase != null) return phrase;
        en = TranslationPrompt.clock(Money.normalize(en), null);
        return generate(TranslationPrompt.preview(en), en, 48, partial, cancel);
    }

    /**
     * @param previous previous English sentence for context, or null
     * @param partial  receives the Chinese generated so far (on the calling thread)
     */
    String translate(String english, String previous, Consumer<String> partial, BooleanSupplier cancel) {
        String en = english.trim();
        if (en.isEmpty() || cancel.getAsBoolean()) return "";
        String phrase = LocalPhrases.find(en);
        if (phrase != null) return phrase;
        en = TranslationPrompt.clock(Money.normalize(en), previous);
        List<String[]> refs = new ArrayList<>(Glossary.find(en));
        int max = Math.min(512, 48 + en.length() * 2);
        String zh = generate(TranslationPrompt.build(en, previous, refs), en, max, partial, cancel);
        List<String> missing = TranslationPrompt.missingNumbers(en, zh);
        if (!missing.isEmpty() && !cancel.getAsBoolean()) {
            for (String n : missing) refs.add(new String[]{n, n});
            String second = generate(TranslationPrompt.build(en, previous, refs), en, max, partial, cancel);
            if (cancel.getAsBoolean()) return "";
            if (TranslationPrompt.missingNumbers(en, second).size() < missing.size()) zh = second;
            else partial.accept(zh);
        }
        return zh;
    }

    private String generate(String content, String en, int max, Consumer<String> partial, BooleanSupplier cancel) {
        // Buffer prices so a hallucinated currency never flashes on screen before correction.
        boolean price = Money.containsPrice(en);
        byte[] prompt = TranslationPrompt.wrap(content).getBytes(StandardCharsets.UTF_8);
        byte[] out = nativeGenerate(handle, prompt, max, utf8 -> {
            if (cancel.getAsBoolean()) return false;
            if (!price) partial.accept(TranslationPrompt.clean(new String(utf8, StandardCharsets.UTF_8)));
            return true;
        });
        if (cancel.getAsBoolean()) return "";
        if (out == null) throw new IllegalStateException("翻译失败");
        return Money.restore(en, TranslationPrompt.clean(new String(out, StandardCharsets.UTF_8)));
    }

    void cancel() { if (handle != 0) nativeCancel(handle); }

    @Override public void close() {
        if (handle == 0) return;
        nativeFree(handle);
        handle = 0;
    }
}
