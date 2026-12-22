package nz.kiwi.caption;

import com.k2fsa.sherpa.onnx.*;

import java.io.*;
import java.nio.charset.StandardCharsets;

/**
 * Second pass: Parakeet-TDT-0.6B v2/v3 re-recognizes a whole stretch of audio with punctuation,
 * casing and digits, biased towards New Zealand names. Returns tokens with start times so the
 * caller can keep an unfinished sentence and decode it again with the next stretch.
 */
final class Refiner implements AutoCloseable {
    record Result(String[] tokens, float[] starts) {
        String text() { return joinTokens(tokens, 0, tokens.length); }
    }

    static String joinTokens(String[] tokens, int from, int to) {
        StringBuilder b = new StringBuilder();
        for (int i = from; i < to; i++) b.append(tokens[i].replace('\u2581', ' '));
        return b.toString().trim().replaceAll("\\s+", " ");
    }

    private final OfflineRecognizer recognizer;

    Refiner(File dir, int threads) throws IOException {
        File vocab = new File(dir, "bpe.vocab");
        File hot = new File(dir, "hotwords.txt");
        writeVocab(new File(dir, "tokens.txt"), vocab);
        try (Writer w = new OutputStreamWriter(new FileOutputStream(hot), StandardCharsets.UTF_8)) {
            for (String h : Glossary.HOTWORDS) w.write(h + "\n");
        }
        OfflineRecognizerConfig config = new OfflineRecognizerConfig();
        config.getFeatConfig().setSampleRate(16_000);
        OfflineModelConfig model = config.getModelConfig();
        model.getTransducer().setEncoder(new File(dir, "encoder.int8.onnx").getPath());
        model.getTransducer().setDecoder(new File(dir, "decoder.int8.onnx").getPath());
        model.getTransducer().setJoiner(new File(dir, "joiner.int8.onnx").getPath());
        model.setTokens(new File(dir, "tokens.txt").getPath());
        model.setModelType("nemo_transducer");
        model.setNumThreads(threads);
        model.setModelingUnit("bpe");
        model.setBpeVocab(vocab.getPath());
        config.setDecodingMethod("modified_beam_search");
        config.setMaxActivePaths(4);
        config.setHotwordsFile(hot.getPath());
        config.setHotwordsScore(2.0f);
        recognizer = new OfflineRecognizer(null, config);
    }

    /** sherpa-onnx encodes hotwords with a SentencePiece-style vocabulary; scores only order ties. */
    private static void writeVocab(File tokens, File vocab) throws IOException {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(tokens), StandardCharsets.UTF_8));
             Writer w = new OutputStreamWriter(new FileOutputStream(vocab), StandardCharsets.UTF_8)) {
            String line;
            int i = 0;
            while ((line = r.readLine()) != null) {
                int space = line.lastIndexOf(' ');
                if (space <= 0) continue;
                w.write(line.substring(0, space) + "\t-" + (++i / 1000f) + "\n");
            }
        }
    }

    Result decode(float[] samples) {
        OfflineStream stream = recognizer.createStream();
        try {
            stream.acceptWaveform(samples, 16_000);
            recognizer.decode(stream);
            OfflineRecognizerResult r = recognizer.getResult(stream);
            String[] tokens = r.getTokens();
            float[] starts = r.getTimestamps();
            if (tokens != null) for (int i = 0; i < tokens.length; i++) tokens[i] = tokens[i].replace('\u2581', ' ');
            if (tokens == null || starts == null || starts.length != tokens.length) {
                // No timing available: treat the text as one token at time 0.
                return new Result(new String[]{" " + r.getText()}, new float[]{0f});
            }
            return new Result(tokens, starts);
        } finally {
            stream.release();
        }
    }

    @Override public void close() { recognizer.release(); }
}
