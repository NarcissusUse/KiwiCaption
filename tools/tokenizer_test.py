"""Compare the production Java encoder with the official SentencePiece implementation."""
import base64
import json
import os
from pathlib import Path
import random
import subprocess
import tempfile
import sentencepiece as spm

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "tools/mt-source"
ASSETS = ROOT / "app/src/main/assets/mt"
JAVA = ROOT / "app/src/main/java/nz/kiwi/caption/MarianTokenizer.java"
SP = spm.SentencePieceProcessor(model_file=str(SRC / "source.spm"))
vocab = json.loads((SRC / "vocab.json").read_text())
docs = [
    "", "Can I have two flat whites, please?", "Where's the nearest bus stop?",
    "I’d love some fish & chips, cheers mate!", "₦😃☕ Hello \t  1235",
    "中文", "āēīōū", "What’s the price for 3½㎏ of kūmara?",
    "I\u00a0\u00a0just\u200bwent over...", "Hello\nworld\t  ni\r\nhāo",
    "Jacinda Ardern was born in Hamilton, New Zealand.",
    "Is it $15 or $50? I don't want to pay twice.", "cheap as chips",
    "How much for a one-way ticket from Tāmaki Makaurau to Ōtautahi?",
    "Hi, I'm from Whangārei. Kia ora, can you please help me out?",
    "It's not thirteen. It's thirty.", "ＡＢＣ１２３…", "e\u0301 māori Ⅲ ⅔ ＆ oﬃce",
]
rng = random.Random(4564)
words = [SP.id_to_piece(i) for i in range(3, SP.get_piece_size())]
for _ in range(1200):
    docs.append("".join(rng.choices(words, k=14)).replace("▁", " "))
for i in range(0, len(words), 30):
    docs.append(" ".join(words[i:i + 30]).replace("▁", " "))
specials = [65000, 5, 21, 1, vocab["中"], vocab["文"], vocab["▁the"], 0]
with tempfile.TemporaryDirectory() as td:
    d = Path(td)
    (d / "Check.java").write_text("""
package nz.kiwi.caption;
import java.io.*;
import java.util.*;
import java.nio.charset.StandardCharsets;
class Check {
    public static void main(String[] args) throws Exception {
        MarianTokenizer t = new MarianTokenizer(new FileInputStream(args[0]));
        System.out.println(t.decode(new long[]{""" + ",".join(map(str,specials)) + """}));
        BufferedReader reader = new BufferedReader(new InputStreamReader(System.in));
        String doc;
        while ((doc = reader.readLine()) != null)
            System.out.println(Arrays.toString(t.encode(new String(
                Base64.getDecoder().decode(doc), StandardCharsets.UTF_8))));
    }
}
""")
    (d / "Context.java").write_text("""
package android.content;
public abstract class Context {
    public abstract Context getAssets();
    public abstract java.io.InputStream open(String name);
}
""")
    java = Path(os.environ["JAVA_HOME"]) / "bin"
    subprocess.run([java / "javac", "-d", d, JAVA, d / "Context.java", d / "Check.java"], check=True)
    proc = subprocess.run([java / "java", "-cp", d, "nz.kiwi.caption.Check", ASSETS / "tokens.bin"],
                          input="".join(base64.b64encode(x.encode()).decode() + "\n" for x in docs),
                          text=True, stdout=subprocess.PIPE, check=True)
    result = proc.stdout.splitlines()
    assert result[0] == "中文 the", result[0]
    assert len(result) == len(docs) + 1
    failures = []
    for doc, row in zip(docs, result[1:]):
        expected = [5, *(vocab.get(p, 1) for p in SP.encode(doc, out_type=str)), 0]
        if expected != json.loads(row):
            failures.append((doc, expected, row))
    print(f"{len(docs)-len(failures)}/{len(docs)} parity cases passed plus Chinese decoding")
    for error in failures[:3]:
        print(error)
    assert not failures
