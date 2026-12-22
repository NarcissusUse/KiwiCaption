import nz.kiwi.caption.DesktopBridge;

import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Desktop check of the app's translation step: same prompt, glossary and number check as
 * LlmTranslator, but generation runs on a local llama-server with the same GGUF and greedy decoding.
 * Input: one English sentence per line (UTF-8). Output: English, Chinese, retries, seconds.
 *   java -cp build/desktop TranslateCheck http://127.0.0.1:18931 < sentences.txt
 */
public class TranslateCheck {
    public static void main(String[] args) throws Exception {
        String server = args[0];
        HttpClient http = HttpClient.newHttpClient();
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        String line, previous = null;
        while ((line = in.readLine()) != null) {
            if (line.isBlank()) { previous = null; System.out.println(); continue; }
            String original = DesktopBridge.display(line.trim());
            String en = DesktopBridge.normalize(original, previous);
            long t = System.nanoTime();
            List<String[]> refs = new ArrayList<>(DesktopBridge.glossary(en));
            String zh = DesktopBridge.restore(en, complete(http, server, DesktopBridge.prompt(en, previous, refs)));
            List<String> missing = DesktopBridge.missing(en, zh);
            int retries = 0;
            if (!missing.isEmpty()) {
                retries = 1;
                for (String n : missing) refs.add(new String[]{n, n});
                String second = DesktopBridge.restore(en, complete(http, server, DesktopBridge.prompt(en, previous, refs)));
                if (DesktopBridge.missing(en, second).size() < missing.size()) zh = second;
            }
            System.out.printf("%s\n  => %s   [retry=%d missing=%s %.1fs]%n", original, zh, retries,
                    DesktopBridge.missing(en, zh), (System.nanoTime() - t) / 1e9);
            previous = original;
        }
    }

    static String complete(HttpClient http, String server, String prompt) throws Exception {
        String body = "{\"prompt\":" + json(prompt) + ",\"n_predict\":400,\"temperature\":0,\"top_k\":1,"
                + "\"repeat_penalty\":1.05,\"repeat_last_n\":64,\"cache_prompt\":false}";
        HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create(server + "/completion"))
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        String s = r.body();
        int k = s.indexOf("\"content\":\"") + 11;
        StringBuilder out = new StringBuilder();
        for (int i = k; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"') break;
            if (c == '\\') {
                char n = s.charAt(++i);
                if (n == 'n') out.append('\n');
                else if (n == 'u') { out.append((char) Integer.parseInt(s.substring(i + 1, i + 5), 16)); i += 4; }
                else out.append(n);
            } else out.append(c);
        }
        return DesktopBridge.clean(out.toString());
    }

    static String json(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            if (c == '"' || c == '\\') b.append('\\').append(c);
            else if (c == '\n') b.append("\\n");
            else if (c < 0x20) b.append(String.format("\\u%04x", (int) c));
            else b.append(c);
        }
        return b.append('"').toString();
    }
}
