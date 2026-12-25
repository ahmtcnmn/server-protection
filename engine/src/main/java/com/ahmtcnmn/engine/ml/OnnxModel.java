package com.ahmtcnmn.engine.ml;

import java.nio.FloatBuffer;
import java.util.Map;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;

/**
 * ONNX'e aktarılmış Isolation Forest (Madde 11): HttpFeatures vektörü → skor. Skor sklearn decision_function ile
 * aynıdır: NEGATİF = anormal. Girdi float32 [N, 20], çıktı 'scores' [N, 1]. OrtSession.run thread-safe.
 *
 * onnxruntime engine'de isteğe bağlı bağımlılıktır: bu sınıfı yalnız modeli çalıştıran taraf (Agent, Replay) kullanır,
 * Manager yüklemez.
 */
public final class OnnxModel implements AutoCloseable {

    private static final String SCORES = "scores";

    private final OrtEnvironment env;
    private final OrtSession session;
    private final String input;

    private OnnxModel(OrtEnvironment env, OrtSession session) {
        this.env = env;
        this.session = session;
        this.input = session.getInputNames().iterator().next();
    }

    /** Model baytlarından yükler; ONNX geçersizse ya da 'scores' çıktısı yoksa IllegalArgumentException. */
    public static OnnxModel load(byte[] onnx) {
        try {
            OrtEnvironment env = OrtEnvironment.getEnvironment();
            OrtSession.SessionOptions opts = new OrtSession.SessionOptions();
            opts.setIntraOpNumThreads(1); // Agent küçük; tek iş parçacığı yeterli ve öngörülebilir
            OrtSession session = env.createSession(onnx, opts);
            if (!session.getOutputNames().contains(SCORES)) {
                session.close();
                throw new IllegalArgumentException("ONNX modelinde '" + SCORES + "' çıktısı yok: " + session.getOutputNames());
            }
            return new OnnxModel(env, session);
        } catch (OrtException e) {
            throw new IllegalArgumentException("ONNX modeli yüklenemedi: " + e.getMessage(), e);
        }
    }

    public float score(float[] features) {
        return score(new float[][] {features})[0];
    }

    /** Toplu skor (Replay için hızlı yol). */
    public float[] score(float[][] batch) {
        if (batch.length == 0) return new float[0];
        int width = batch[0].length;
        FloatBuffer buf = FloatBuffer.allocate(batch.length * width);
        for (float[] row : batch) {
            if (row.length != width) throw new IllegalArgumentException("satır genişlikleri farklı");
            buf.put(row);
        }
        buf.flip();
        try (OnnxTensor t = OnnxTensor.createTensor(env, buf, new long[] {batch.length, width});
             OrtSession.Result r = session.run(Map.of(input, t))) {
            float[][] out = (float[][]) r.get(SCORES).orElseThrow().getValue();
            float[] s = new float[out.length];
            for (int i = 0; i < out.length; i++) s[i] = out[i][0];
            return s;
        } catch (OrtException e) {
            throw new IllegalStateException("ONNX skoru hesaplanamadı: " + e.getMessage(), e);
        }
    }

    @Override
    public void close() {
        try {
            session.close();
        } catch (OrtException e) {
            // kapatma hatası yok sayılır
        }
    }
}
