package nz.kiwi.caption;

import android.content.res.AssetManager;
import com.k2fsa.sherpa.onnx.SileroVadModelConfig;
import com.k2fsa.sherpa.onnx.Vad;
import com.k2fsa.sherpa.onnx.VadModelConfig;
import java.util.Arrays;

/** Independent speech check for each overlapping 16 kHz second-pass window. */
final class VoiceGate implements AutoCloseable {
    private static final int FRAME = 512; // Silero, 32 ms
    private final float[] frame = new float[FRAME];
    private final Vad detector;

    VoiceGate(AssetManager assets) {
        VadModelConfig config = new VadModelConfig();
        config.setSampleRate(16000);
        config.setNumThreads(1);
        SileroVadModelConfig silero = config.getSileroVadModelConfig();
        silero.setModel("silero_vad.onnx");
        silero.setWindowSize(FRAME);
        // Four successive positive frames reject short bursts while allowing brief replies.
        silero.setThreshold(0.85f);
        silero.setMinSpeechDuration(0.09f);
        detector = new Vad(assets, config);
    }

    synchronized boolean hasSpeech(float[] samples) {
        detector.reset(); // Do not carry speech state into an unrelated noise-only tail.
        float peak = 0f;
        for (float sample : samples) peak = Math.max(peak, Math.abs(sample));
        if (peak == 0f) return false;

        // Lift quiet speech for the detector only. Never change the ASR input.
        float gain = Math.max(1f, Math.min(32f, 0.08f / peak));
        for (int offset = 0; offset < samples.length; offset += FRAME) {
            int n = Math.min(FRAME, samples.length - offset);
            for (int i = 0; i < n; i++) frame[i] = samples[offset + i] * gain;
            Arrays.fill(frame, n, FRAME, 0f);
            detector.acceptWaveform(frame);
            if (detector.isSpeechDetected()) return true;
        }
        // sherpa-onnx keeps 64 samples of context. Flush the final partial frame.
        Arrays.fill(frame, 0f);
        detector.acceptWaveform(frame);
        return detector.isSpeechDetected();
    }

    @Override public synchronized void close() {
        detector.release();
    }
}
