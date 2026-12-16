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

    /**
     * @param previous previous English sentence for context, or null
     * @param partial  receives the Chinese generated so far (on the calling thread)
     */
    String translate(String english, String previous, Consumer<String> partial, BooleanSupplier cancel) {
        String en = english.trim();
        if (en.isEmpty() || cancel.getAsBoolean()) return "";
        String phrase = LocalPhrases.find(en);
        if (phrase != null) return phrase;
        List<String[]> refs = new ArrayList<>(Glossary.find(en));
        String zh = generate(TranslationPrompt.build(en, previous, refs), en, partial, cancel);
        List<String> missing = TranslationPrompt.missingNumbers(en, zh);
        if (!missing.isEmpty() && !cancel.getAsBoolean()) {
            for (String n : missing) refs.add(new String[]{n, n});
            String second = generate(TranslationPrompt.build(en, previous, refs), en, partial, cancel);
            if (TranslationPrompt.missingNumbers(en, second).size() < missing.size()) zh = second;
            else partial.accept(zh);
        }
        return zh;
    }

    private String generate(String content, String en, Consumer<String> partial, BooleanSupplier cancel) {
        byte[] prompt = TranslationPrompt.wrap(content).getBytes(StandardCharsets.UTF_8);
        int max = Math.min(512, 48 + en.length() * 2);
        byte[] out = nativeGenerate(handle, prompt, max, utf8 -> {
            if (cancel.getAsBoolean()) return false;
            partial.accept(TranslationPrompt.clean(new String(utf8, StandardCharsets.UTF_8)));
            return true;
        });
        if (out == null) throw new IllegalStateException("翻译失败");
        return TranslationPrompt.clean(new String(out, StandardCharsets.UTF_8));
    }

    void cancel() { if (handle != 0) nativeCancel(handle); }

    @Override public void close() {
        if (handle == 0) return;
        nativeFree(handle);
        handle = 0;
    }
}
