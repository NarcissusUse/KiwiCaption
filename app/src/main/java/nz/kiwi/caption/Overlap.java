package nz.kiwi.caption;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.Locale;

/** Remove left context at word boundaries. Times stay relative to the original decode window. */
final class Overlap {
    static final float SECONDS = 1f;

    static Refiner.Result fresh(Refiner.Result r, float boundary, String previous) {
        if (boundary <= 0 || previous.isEmpty()) return r;
        String[] words = r.tokens();
        float[] times = r.starts();
        String tail = " " + normalize(previous);
        int drop = 0;
        for (int i = 0; i < words.length; ) {
            int end = i + 1;
            while (end < words.length && !words[end].startsWith(" ")) end++;
            // Never match a word that starts on the new side. Speakers really can repeat words.
            if (times[i] >= boundary) break;
            if (times[i] < boundary - .14f) drop = end;
            else {
                // Allow small timing shifts only if the old subtitle confirms the word.
                String word = normalize(Refiner.joinTokens(words, i, end));
                if (word.isEmpty() || tail.endsWith(" " + word)) drop = end;
                else break;
            }
            i = end;
        }
        if (drop == 0) return r;
        return new Refiner.Result(Arrays.copyOfRange(words, drop, words.length),
                Arrays.copyOfRange(times, drop, times.length));
    }

    private static String normalize(String text) {
        return Normalizer.normalize(text.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("[^a-z0-9 ]", "").trim();
    }

    private Overlap() {}
}
