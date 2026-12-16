package nz.kiwi.caption;

import android.content.Context;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/** OPUS-MT English to Simplified Chinese. All data comes from the bundled model. */
public final class MarianTokenizer {
    private static final int END = 0, UNKNOWN = 1, HANS = 5, PAD = 65000;
    private final Map<String, Integer> ids = new HashMap<>(90000);
    private final Map<String, Float> scores = new HashMap<>(44000);
    private final String[] tokens;
    private final ByteBuffer normalizationTrie;
    private final byte[] normalization;
    private final int replacementsStart;
    private final float unknownScore;
    private final int maxChars;

    public MarianTokenizer(Context context) throws IOException {
        this(context.getAssets().open("mt/tokens.bin"));
    }

    // Also used by the desktop parity check, using exactly the same asset as Android.
    MarianTokenizer(InputStream stream) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(stream))) {
            if (in.readInt() != 0x4b4d5431) throw new IOException("Invalid tokenizer version");
            normalization = readBlock(in);
            normalizationTrie = ByteBuffer.wrap(normalization).order(ByteOrder.LITTLE_ENDIAN);
            replacementsStart = 4 + normalizationTrie.getInt(0);
            tokens = new String(readBlock(in), StandardCharsets.UTF_8).split("\n", -1);
            if (tokens.length != PAD + 1 || !">>cmn_Hans<<".equals(tokens[HANS]))
                throw new IOException("Invalid Marian vocabulary");
            for (int i = 0; i < tokens.length; i++) ids.put(tokens[i], i);
            int count = in.readInt();
            float min = 0;
            int longest = 0;
            for (int i = 0; i < count; i++) {
                String text = in.readUTF();
                float score = in.readFloat();
                scores.put(text, score);
                min = Math.min(min, score);
                longest = Math.max(longest, text.length());
            }
            unknownScore = min - 10f;
            maxChars = longest;
        }
    }

    private static byte[] readBlock(DataInputStream in) throws IOException {
        int size = in.readInt();
        if (size <= 0 || size > 4 * 1024 * 1024) throw new IOException("Invalid token data");
        byte[] block = new byte[size];
        in.readFully(block);
        return block;
    }

    // The source.spm precompiled NMT-NFKC map is a little-endian Darts double-array
    // trie over UTF-8. Its leaves point into a table of zero-terminated replacements.
    private static int offset(int unit) {
        return (unit >>> 10) << ((unit & 0x200) >>> 6);
    }

    private String normalize(String input) {
        byte[] raw = input.getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream out = new ByteArrayOutputStream(raw.length);
        int root = offset(normalizationTrie.getInt(4));
        for (int start = 0; start < raw.length;) {
            int base = root, found = -1, end = start;
            for (int j = start; j < raw.length; j++) {
                int label = raw[j] & 255;
                if (label == 0) break;
                int node = base ^ label;
                int unit = normalizationTrie.getInt(4 + 4 * node);
                if ((unit & 0x800000ff) != label) break;
                base = node ^ offset(unit);
                if ((unit & 0x100) != 0) {
                    found = replacementsStart + (normalizationTrie.getInt(4 + 4 * base) & 0x7fffffff);
                    end = j + 1;
                }
            }
            if (found < 0) {
                out.write(raw[start++]);
            } else {
                for (int i = found; normalization[i] != 0; i++) out.write(normalization[i]);
                start = end;
            }
        }
        String canonical = new String(out.toByteArray(), StandardCharsets.UTF_8);
        StringBuilder text = new StringBuilder(canonical.length() + 1);
        boolean space = true;
        for (int i = 0; i < canonical.length(); i++) {
            char c = canonical.charAt(i);
            if (c == ' ') {
                space = true;
            } else {
                if (space) text.append('▁');
                text.append(c);
                space = false;
            }
        }
        return text.toString();
    }

    /** Unigram Viterbi segmentation with the target-language prefix and final EOS. */
    public long[] encode(String english) {
        String text = normalize(english);
        int n = text.length();
        float[] best = new float[n + 1];
        int[] previous = new int[n + 1];
        boolean[] unknown = new boolean[n + 1];
        Arrays.fill(best, Float.NEGATIVE_INFINITY);
        best[0] = 0;
        for (int i = 0; i < n;) {
            int next = i + Character.charCount(text.codePointAt(i));
            boolean single = false;
            int limit = Math.min(i + maxChars, n);
            for (int j = next; j <= limit; j++) {
                Float score = scores.get(text.substring(i, j));
                if (score == null) continue;
                if (j == next) single = true;
                float candidate = best[i] + score;
                if (candidate > best[j]) {
                    best[j] = candidate;
                    previous[j] = i;
                    unknown[j] = false;
                }
            }
            if (!single && best[i] + unknownScore > best[next]) {
                best[next] = best[i] + unknownScore;
                previous[next] = i;
                unknown[next] = true;
            }
            i = next;
        }

        long[] sequence = new long[n + 2];
        int cursor = sequence.length;
        sequence[--cursor] = END;
        for (int j = n; j > 0;) {
            int i = previous[j];
            // SentencePiece returns a single surface form for adjoining unknowns.
            if (unknown[j]) while (i > 0 && unknown[i]) i = previous[i];
            sequence[--cursor] = ids.getOrDefault(text.substring(i, j), UNKNOWN);
            j = i;
        }
        sequence[--cursor] = HANS;
        return Arrays.copyOfRange(sequence, cursor, sequence.length);
    }

    public String decode(long[] output) {
        StringBuilder result = new StringBuilder();
        for (long token : output) {
            if (token <= UNKNOWN || token >= PAD) continue;
            String piece = tokens[(int) token];
            if (piece.startsWith(">>") && piece.endsWith("<<")) continue;
            result.append(piece);
        }
        return result.toString().replace('▁', ' ').trim();
    }
}
