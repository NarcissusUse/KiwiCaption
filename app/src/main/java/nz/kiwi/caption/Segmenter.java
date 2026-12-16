package nz.kiwi.caption;

import java.util.*;

/**
 * Decides which part of a refined transcript to commit. Complete sentences are committed;
 * an unfinished sentence is held back (its audio is decoded again together with the next
 * stretch, so words cut at a pause get their right context). A long unfinished sentence is
 * committed up to a clause boundary so the Chinese does not lag far behind the speaker.
 */
final class Segmenter {
    record Plan(List<String> commit, float keepFrom, String held) {}

    static final float CLAUSE_SECONDS = 6f;     // hold at most this long before splitting at a comma
    static final float MAX_HOLD_SECONDS = 20f;  // never hold more than this, punctuation or not
    private static final float MARGIN = 0.08f;
    /** A real pause leaves at least this much audio after the last token; less means the stretch was cut mid-speech. */
    static final float PAUSE_SECONDS = 0.6f;
    private static final Set<String> DANGLING = Set.of(
            "and", "but", "or", "so", "because", "that", "which", "who", "whose", "while", "the", "a", "an",
            "of", "to", "in", "on", "at", "for", "with", "from", "by", "as", "if", "when", "than", "could",
            "would", "should", "can", "will", "its", "their", "his", "her", "our", "your", "my", "is", "are",
            "was", "were", "has", "have", "had", "been", "being", "very", "more", "most", "although", "though");

    static Plan plan(Refiner.Result r, float duration, boolean last) {
        String[] tok = r.tokens();
        float[] at = r.starts();
        List<String> commit = new ArrayList<>();
        int start = 0;
        for (int i = 0; i < tok.length; i++) {
            if (!endsSentence(tok[i])) continue;
            boolean atEnd = i == tok.length - 1;
            String sentence = Refiner.joinTokens(tok, start, i + 1);
            // The recognizer ends every stretch with a full stop. If the stretch was cut while the
            // speaker kept talking (forced endpoint), that stop is not real: keep the sentence.
            if (!last && atEnd && (dangling(sentence) || duration - at[i] < PAUSE_SECONDS)) break;
            if (!sentence.isEmpty()) commit.add(sentence);
            start = i + 1;
        }
        if (start >= tok.length) return new Plan(commit, duration, "");
        String rest = Refiner.joinTokens(tok, start, tok.length);
        float restStart = Math.max(0f, at[start] - MARGIN);
        float restLength = duration - restStart;
        if (last || restLength >= MAX_HOLD_SECONDS) {
            if (!rest.isEmpty()) commit.add(rest);
            return new Plan(commit, duration, "");
        }
        if (restLength >= CLAUSE_SECONDS) {
            int cut = clause(tok, start);
            if (cut > 0) {
                commit.add(Refiner.joinTokens(tok, start, cut));
                if (cut >= tok.length) return new Plan(commit, duration, "");
                return new Plan(commit, Math.max(0f, at[cut] - MARGIN), Refiner.joinTokens(tok, cut, tok.length));
            }
        }
        return new Plan(commit, restStart, rest);
    }

    /** Index after the last comma that leaves at least 4 words before it and 2 after; -1 if none. */
    private static int clause(String[] tok, int from) {
        int best = -1;
        int words = 0;
        for (int i = from; i < tok.length; i++) {
            if (tok[i].startsWith(" ")) words++;
            if (tok[i].trim().endsWith(",") && words >= 4 && wordsAfter(tok, i + 1) >= 2) best = i + 1;
        }
        return best;
    }

    private static int wordsAfter(String[] tok, int from) {
        int n = 0;
        for (int i = from; i < tok.length; i++) if (tok[i].startsWith(" ")) n++;
        return n;
    }

    static boolean endsSentence(String token) {
        String t = token.trim();
        if (t.isEmpty()) return false;
        char c = t.charAt(t.length() - 1);
        return c == '.' || c == '?' || c == '!' || c == '…';
    }

    /** "…so that it could." — the recognizer adds a full stop where the audio was cut. */
    static boolean dangling(String sentence) {
        String[] words = sentence.toLowerCase(Locale.ROOT).replaceAll("[^a-z' ]", " ").trim().split("\\s+");
        return words.length > 0 && DANGLING.contains(words[words.length - 1]);
    }

    private Segmenter() {}
}
