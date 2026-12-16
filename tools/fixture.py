"""Extract 16 kHz raw speech for the separate instrumentation test APK only."""
import wave,sys
from pathlib import Path
dest = Path(__file__).resolve().parent.parent / '.test/fixtures'
dest.mkdir(parents=True,exist_ok=True)
with wave.open(sys.argv[1],'rb') as w:
    assert (w.getnchannels(),w.getsampwidth(),w.getframerate())==(1,2,16000)
    (dest/'voice.pcm').write_bytes(w.readframes(w.getnframes())+bytes(48000))
