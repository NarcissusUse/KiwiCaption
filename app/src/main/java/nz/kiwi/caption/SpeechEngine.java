package nz.kiwi.caption;

import java.io.File;

import com.k2fsa.sherpa.onnx.OnlineModelConfig;
import com.k2fsa.sherpa.onnx.OnlineRecognizer;
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OnlineStream;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** One 16 kHz mono session. Native decoder, stream, and methods belong to the audio worker. */
public final class SpeechEngine implements AutoCloseable {
    private static final int RATE = 16_000;
    // Supply one left-context frame if the microphone starts mid-utterance.
    private static final float[] PRE_ROLL = new float[RATE * 80 / 1000];
    private static final float[] FLUSH = new float[RATE * 3 / 5];
    private static final Pattern CAPITALS = Pattern.compile(
            "\\b(?:i|new zealand|auckland|wellington|christchurch|queenstown|dunedin|hamilton|"
            + "rotorua|tauranga|maori|english|monday|tuesday|wednesday|thursday|friday|saturday|sunday)\\b");
    private final OnlineRecognizer recognizer;
    private OnlineStream stream;
    private float[] samples = new float[0];
    private String draft = "";
    private boolean hasAudio;

    public SpeechEngine(File dir) {
        OnlineRecognizerConfig config = new OnlineRecognizerConfig();
        config.getFeatConfig().setSampleRate(RATE);
        config.getFeatConfig().setFeatureDim(80);
        OnlineModelConfig model = config.getModelConfig();
        model.getTransducer().setEncoder(new File(dir, "encoder.int8.onnx").getPath());
        model.getTransducer().setDecoder(new File(dir, "decoder.int8.onnx").getPath());
        model.getTransducer().setJoiner(new File(dir, "joiner.int8.onnx").getPath());
        model.setTokens(new File(dir, "tokens.txt").getPath());
        model.setNumThreads(2);
        config.setDecodingMethod("greedy_search");
        config.setEnableEndpoint(true);
        config.getEndpointConfig().getRule2().setMinTrailingSilence(0.68f);
        config.getEndpointConfig().getRule3().setMinUtteranceLength(8f);  // bound the wait for punctuation in continuous speech
        recognizer = new OnlineRecognizer(null, config);
        try {
            stream = newStream();
        } catch (RuntimeException | Error e) {
            recognizer.release();
            throw e;
        }
    }

    private OnlineStream newStream() {
        OnlineStream next = recognizer.createStream("");
        try {
            next.acceptWaveform(PRE_ROLL, RATE);
            return next;
        } catch (RuntimeException | Error e) {
            next.release();
            throw e;
        }
    }

    public String accept(short[] pcm, int n) {
        checkOpen();
        if (n < 0 || n > pcm.length) throw new IllegalArgumentException("Invalid PCM length");
        if (n == 0) return draft;
        if (samples.length != n) samples = new float[n];
        for (int i = 0; i < n; i++) samples[i] = pcm[i] / 32768f;
        stream.acceptWaveform(samples, RATE);
        hasAudio = true;
        decodeReady();
        return draft;
    }

    private void decodeReady() {
        if (!recognizer.isReady(stream)) return;
        do {
            recognizer.decode(stream);
        } while (recognizer.isReady(stream));
        draft = sentenceCase(recognizer.getResult(stream).getText());
    }

    public boolean isEndpoint() {
        checkOpen();
        return hasAudio && recognizer.isEndpoint(stream);
    }

    public String finishSegment() {
        checkOpen();
        if (!hasAudio) return "";
        if (isEndpoint()) {
            // Keep the native feature buffer for any samples beyond the endpoint.
            recognizer.reset(stream);
        } else {
            // User pressed Stop before the recognizer saw enough right context.
            stream.acceptWaveform(FLUSH, RATE);
            stream.inputFinished();
            decodeReady();
            OnlineStream next = newStream();
            stream.release();
            stream = next;
        }
        String result = draft;
        hasAudio = false;
        draft = "";
        return result;
    }

    // FastConformer emits lowercase. Change only casing, never guess missing words.
    private static String sentenceCase(String raw) {
        String lower = raw.trim().toLowerCase(Locale.ROOT);
        if (lower.isEmpty()) return "";
        StringBuilder text = new StringBuilder(lower);
        text.setCharAt(0, Character.toUpperCase(text.charAt(0)));
        Matcher m = CAPITALS.matcher(lower);
        while (m.find()) {
            text.setCharAt(m.start(), Character.toUpperCase(text.charAt(m.start())));
            if (m.group().equals("new zealand")) text.setCharAt(m.start() + 4, 'Z');
        }
        return text.toString();
    }

    private void checkOpen() {
        if (stream == null) throw new IllegalStateException("Speech engine closed");
    }

    @Override public void close() {
        if (stream == null) return;
        stream.release();
        stream = null;
        recognizer.release();
    }
}
