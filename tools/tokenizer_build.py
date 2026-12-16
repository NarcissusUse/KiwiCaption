"""Generate the offline Android tokenizer. Requires sentencepiece and protobuf."""
from pathlib import Path
import json
import struct

from sentencepiece import sentencepiece_model_pb2 as pb

ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "tools/mt-source"
OUT = ROOT / "app/src/main/assets/mt/tokens.bin"
model = pb.ModelProto.FromString((SOURCE / "source.spm").read_bytes())
norm = model.normalizer_spec
assert norm.name == "nmt_nfkc" and norm.add_dummy_prefix
assert norm.remove_extra_whitespaces and norm.escape_whitespaces
assert model.trainer_spec.model_type == pb.TrainerSpec.UNIGRAM
assert {p.type for p in model.pieces} == {1, 2, 3}
vocab = json.loads((SOURCE / "vocab.json").read_text(encoding="utf-8"))
assert sorted(vocab.values()) == list(range(65001))
assert [vocab[k] for k in ("</s>", "<unk>", ">>cmn_Hans<<", "<pad>")] == [0, 1, 5, 65000]
# Marian has *two* vocabularies: segmentation scores come from source.spm,
# while the network consumes ids from the joint English/Chinese vocabulary.
pieces = [p for p in model.pieces if p.type == 1]
labels = sorted(vocab, key=vocab.get)
assert not any("\n" in t for t in labels)
OUT.parent.mkdir(parents=True, exist_ok=True)
with OUT.open("wb") as f:
    def blob(data):
        f.write(struct.pack(">I", len(data)))
        f.write(data)

    f.write(b"KMT1")
    blob(norm.precompiled_charsmap)
    blob("\n".join(labels).encode())
    f.write(struct.pack(">I", len(pieces)))
    for p in pieces:
        b = p.piece.encode()
        assert b"\x00" not in b and all(ord(c) <= 0xffff for c in p.piece)
        # This subset of UTF-8 is also compatible with DataInputStream.readUTF.
        f.write(struct.pack(">H", len(b)))
        f.write(b)
        f.write(struct.pack(">f", p.score))
print(f"{OUT.name}: {len(pieces)} source pieces, {len(labels)} output ids, {OUT.stat().st_size} bytes")
