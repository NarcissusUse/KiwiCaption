package nz.kiwi.caption;

import android.content.Context;

import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.List;
import java.util.ArrayList;
import java.util.function.BooleanSupplier;

/**
 * Model files live in app-specific storage, are downloaded once over HTTPS with resume,
 * and are only used after their SHA-256 matches the pinned value. Recognition and
 * translation never touch the network; this class is the app's only network code.
 */
final class ModelStore {
    record Item(String path, long size, String sha256, List<String> urls) {}

    interface Progress { void update(long done, long total, String file); }

    private static final String STREAM_REPO = "csukuangfj/sherpa-onnx-nemo-streaming-fast-conformer-transducer-en-480ms-int8";
    private static final String STREAM_REV = "df8ed95e44a70924450381e610770f9d656d1e15";
    private static final String PARAKEET_REPO = "csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8";
    private static final String PARAKEET_REV = "84b478d541cdbf0c296a7ab5f1e20a6f8f998114";
    private static final String V3_REPO = "csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8";
    private static final String V3_REV = "47ae16ffe8296c615b38407145d645adf5f9e8c0";
    private static final String MT_REPO = "tencent/Hy-MT3-1.8B-GGUF";
    private static final String MT_REV = "02969629feae5b30a9c084179517a5de188f8862";
    static final String MT_FILE = "mt/Hy-MT3-1.8B-Q4_K_M.gguf";

    private static final List<Item> V2 = List.of(
            hf("parakeet/encoder.int8.onnx", 652_282_309L, "92a10bd9c23936ea0566c29f963bc57c2a5df4261b6a8921c39abea66557ca8b", PARAKEET_REPO, PARAKEET_REV, "encoder.int8.onnx"),
            hf("parakeet/decoder.int8.onnx", 7_257_753L, "4d097bae3bac5c96018d5293ba39f1b657296102b142affda40378f38b020f41", PARAKEET_REPO, PARAKEET_REV, "decoder.int8.onnx"),
            hf("parakeet/joiner.int8.onnx", 1_739_080L, "77a29f3e5ac7d37074e0af465391b80f314015d5b97f0f90c6c7767f1d56f428", PARAKEET_REPO, PARAKEET_REV, "joiner.int8.onnx"),
            hf("parakeet/tokens.txt", 9_384L, "ec182b70dd42113aff6c5372c75cac58c952443eb22322f57bbd7f53977d497d", PARAKEET_REPO, PARAKEET_REV, "tokens.txt"));
    private static final List<Item> V3 = List.of(
            hf("parakeet-v3/encoder.int8.onnx", 653_312_901L, "269c3819b33395c9a85b68afa6378d76cb52ccb2f38cb9e657285c23e0a1ebe8", V3_REPO, V3_REV, "encoder.int8.onnx"),
            hf("parakeet-v3/decoder.int8.onnx", 11_845_274L, "0222a86147299d4dee90edf95b6d13827edb42ad8b7c9cf0b2582f030937c0b5", V3_REPO, V3_REV, "decoder.int8.onnx"),
            hf("parakeet-v3/joiner.int8.onnx", 6_355_277L, "cbd02f3696e9944970111fb439d9c3fd365a80374565f13f2b9c7007d253fc98", V3_REPO, V3_REV, "joiner.int8.onnx"),
            hf("parakeet-v3/tokens.txt", 93_939L, "d58544679ea4bc6ac563d1f545eb7d474bd6cfa467f0a6e2c1dc1c7d37e3c35d", V3_REPO, V3_REV, "tokens.txt"));

    private static final List<Item> SHARED = List.of(
            hf("stream/encoder.int8.onnx", 131_507_603L, "100c5616929a131b5b3c8c8ab0d83aaba2cdcae163acd8d190b4e5ffa5f7d051", STREAM_REPO, STREAM_REV, "encoder.int8.onnx"),
            hf("stream/decoder.int8.onnx", 3_955_864L, "4f04431988472f8c7b815f942aa6901976929c9e22353029681fcdb262da0164", STREAM_REPO, STREAM_REV, "decoder.int8.onnx"),
            hf("stream/joiner.int8.onnx", 1_408_182L, "d2d8e7290a6a8245a83ed211aa0dd8cdf8effb8a7c64fe392399561111b52f30", STREAM_REPO, STREAM_REV, "joiner.int8.onnx"),
            hf("stream/tokens.txt", 11_896L, "618dc110fc2213886b52e063ff42329bbdf37a266ca7705184090fa5f39f3131", STREAM_REPO, STREAM_REV, "tokens.txt"),
            new Item(MT_FILE, 1_348_432_160L, "bae6e591103654ff43ef0de7d1492f6e6df1f955505f6bb2cc52e86fc399a942", List.of(
                    "https://huggingface.co/" + MT_REPO + "/resolve/" + MT_REV + "/Hy-MT3-1.8B-Q4_K_M.gguf",
                    "https://modelscope.cn/models/Tencent-Hunyuan/Hy-MT3-1.8B-GGUF/resolve/master/Hy-MT3-1.8B-Q4_K_M.gguf",
                    "https://hf-mirror.com/" + MT_REPO + "/resolve/" + MT_REV + "/Hy-MT3-1.8B-Q4_K_M.gguf")));

    private static Item hf(String path, long size, String sha, String repo, String rev, String name) {
        return new Item(path, size, sha, List.of(
                "https://huggingface.co/" + repo + "/resolve/" + rev + "/" + name,
                "https://hf-mirror.com/" + repo + "/resolve/" + rev + "/" + name));
    }

    long totalBytes() {
        long sum = 0;
        for (Item item : items) sum += item.size();
        return sum;
    }

    final File root;

    final boolean v3;
    private final List<Item> items = new ArrayList<>(SHARED);

    static ModelStore preferred(Context context) {
        ModelStore legacy = new ModelStore(context, false);
        boolean useV3 = context.getSharedPreferences("models", Context.MODE_PRIVATE)
                .getBoolean("v3", !legacy.allReady());
        return useV3 ? new ModelStore(context, true) : legacy;
    }

    ModelStore(Context context, boolean v3) {
        this.v3 = v3;
        items.addAll(v3 ? V3 : V2);
        File external = context.getExternalFilesDir("models");
        root = external != null ? external : new File(context.getFilesDir(), "models");
    }

    void remember(Context context) {
        context.getSharedPreferences("models", Context.MODE_PRIVATE).edit().putBoolean("v3", v3).apply();
    }

    String version() { return v3 ? "v3" : "v2"; }
    File refinerDir() { return file(v3 ? "parakeet-v3" : "parakeet"); }

    File file(String path) { return new File(root, path); }

    /** Cheap check used at every launch: size plus a marker written after the hash matched. */
    boolean ready(Item item) {
        File f = file(item.path());
        File ok = new File(f.getPath() + ".ok");
        if (f.length() != item.size() || !ok.isFile()) return false;
        try (BufferedReader r = new BufferedReader(new FileReader(ok))) {
            return item.sha256().equals(r.readLine());
        } catch (IOException e) {
            return false;
        }
    }

    boolean allReady() {
        for (Item item : items) if (!ready(item)) return false;
        return true;
    }

    long missingBytes() {
        long sum = 0;
        for (Item item : items) if (!ready(item)) sum += item.size() - partial(item);
        return sum;
    }

    private long partial(Item item) {
        File part = new File(file(item.path()).getPath() + ".part");
        return Math.min(part.length(), item.size());
    }

    /** Downloads everything missing. Throws on failure; a later call resumes from the .part files. */
    void download(Progress progress, BooleanSupplier cancel) throws IOException, InterruptedException {
        long total = totalBytes();
        long done = 0;
        for (Item item : items) if (ready(item)) done += item.size();
        for (Item item : items) {
            if (ready(item)) continue;
            done = fetch(item, done, total, progress, cancel);
        }
    }

    private long fetch(Item item, long base, long total, Progress progress, BooleanSupplier cancel)
            throws IOException, InterruptedException {
        File dest = file(item.path());
        File part = new File(dest.getPath() + ".part");
        File parent = dest.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) throw new IOException("无法创建目录 " + parent);
        if (dest.isFile() && dest.length() == item.size() && sha256(dest, cancel).equals(item.sha256())) {
            mark(dest, item);
            return base + item.size();
        }
        IOException last = null;
        for (String url : item.urls()) {
            for (int attempt = 0; attempt < 3; attempt++) {
                if (cancel.getAsBoolean()) throw new InterruptedException();
                try {
                    stream(url, part, item.size(), base, total, item.path(), progress, cancel);
                    progress.update(base + item.size(), total, item.path() + " 校验中");
                    if (!sha256(part, cancel).equals(item.sha256())) {
                        part.delete();
                        throw new IOException("校验失败 " + item.path());
                    }
                    if (dest.exists()) dest.delete();
                    if (!part.renameTo(dest)) throw new IOException("无法保存 " + dest);
                    mark(dest, item);
                    return base + item.size();
                } catch (InterruptedException e) {
                    throw e;
                } catch (IOException e) {
                    last = e;
                    Thread.sleep(1500L * (attempt + 1));
                }
            }
        }
        throw last != null ? last : new IOException("下载失败 " + item.path());
    }

    private static void stream(String url, File part, long size, long base, long total, String name,
                               Progress progress, BooleanSupplier cancel) throws IOException, InterruptedException {
        long have = part.length();
        if (have > size) { part.delete(); have = 0; }
        if (have == size) return;
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15_000);
        c.setReadTimeout(30_000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", "KiwiCaption/0.4");
        if (have > 0) c.setRequestProperty("Range", "bytes=" + have + "-");
        try {
            int code = c.getResponseCode();
            if (code == 200 && have > 0) have = 0;          // server ignored the range: restart
            else if (code != 200 && code != 206) throw new IOException("HTTP " + code + " " + url);
            long last = 0;
            try (InputStream in = c.getInputStream();
                 FileOutputStream out = new FileOutputStream(part, have > 0)) {
                byte[] buf = new byte[1 << 16];
                int n;
                while ((n = in.read(buf)) > 0) {
                    if (cancel.getAsBoolean()) throw new InterruptedException();
                    out.write(buf, 0, n);
                    have += n;
                    long now = System.nanoTime();
                    if (now - last > 250_000_000L) {
                        last = now;
                        progress.update(base + have, total, name);
                    }
                }
            }
            if (have != size) throw new IOException("连接中断 " + name + " " + have + "/" + size);
        } finally {
            c.disconnect();
        }
    }

    private static void mark(File dest, Item item) throws IOException {
        try (FileWriter w = new FileWriter(dest.getPath() + ".ok")) {
            w.write(item.sha256());
            w.write('\n');
        }
    }

    static String sha256(File f, BooleanSupplier cancel) throws IOException, InterruptedException {
        try (InputStream in = new FileInputStream(f)) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[1 << 20];
            int n;
            while ((n = in.read(buf)) > 0) {
                if (cancel.getAsBoolean()) throw new InterruptedException();
                md.update(buf, 0, n);
            }
            StringBuilder hex = new StringBuilder();
            for (byte b : md.digest()) hex.append(String.format("%02x", b));
            return hex.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }
}
