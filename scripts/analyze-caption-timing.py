"""Compare paced endpoint events to a continuous-pass token-time reference.

Both sets of timestamps are ASR estimates. No player or device is controlled.
"""
import difflib
import json
import re
import subprocess
from pathlib import Path

import numpy as np
import sherpa_onnx as sherpa

root = Path(__file__).resolve().parent.parent
model = root / ".tools/giga/sherpa-onnx-streaming-zipformer-en-2023-06-21"
recognizer = sherpa.OnlineRecognizer.from_transducer(
    tokens=str(model / "tokens.txt"),
    encoder=str(model / "encoder-epoch-99-avg-1.int8.onnx"),
    decoder=str(model / "decoder-epoch-99-avg-1.onnx"),
    joiner=str(model / "joiner-epoch-99-avg-1.int8.onnx"),
    num_threads=2, decoding_method="modified_beam_search", max_active_paths=4)
audio = np.frombuffer(subprocess.check_output([
    "ffmpeg", "-v", "error", "-i", str(root / "app/src/debug/assets/stream-test.mp4"),
    "-f", "f32le", "-ac", "1", "-ar", "16000", "-"
]), dtype="<f4")
stream = recognizer.create_stream()
stream.accept_waveform(16000, np.concatenate((audio, np.zeros(16000, dtype=np.float32))))
stream.input_finished()
while recognizer.is_ready(stream):
    recognizer.decode_stream(stream)
words = []
for token, timestamp in zip(recognizer.tokens(stream), recognizer.timestamps(stream)):
    if token.startswith((" ", "▁")) or not words:
        words.append([token.strip(" ▁").lower(), round(timestamp * 1000)])
    else:
        words[-1][0] += token.lower()
reports = json.loads((root / ".tmp/caption-timing.json").read_text(encoding="utf-8"))
for report in reports:
    cursor = 0
    for segment in report["segments"]:
        text = re.findall(r"[a-z]+", segment["text"].lower())
        reference = [word[0] for word in words]
        matches = difflib.SequenceMatcher(None, text, reference[cursor:], autojunk=False).find_longest_match()
        if matches.size != len(text) or not text:
            continue
        begin = cursor + matches.b
        cursor = begin + matches.size
        segment["reference_last_word_ms"] = words[cursor - 1][1]
        if cursor < len(words):
            next_ms = words[cursor][1]
            segment["reference_next_word_ms"] = next_ms
            segment["confirmation_minus_next_word_ms"] = segment["confirmed_ms"] - next_ms
            for target in segment.get("targets", []):
                target["margin_to_reference_next_word_ms"] = next_ms - target["target_ms"]
output = root / ".tmp/caption-timing-analysis.json"
output.write_text(json.dumps({"reference_words": words, "runs": reports},
                             ensure_ascii=False, indent=2), encoding="utf-8")
for report in reports:
    print("endpoint", report["endpoint_silence_ms"], "ms")
    for segment in report["segments"]:
        print(segment["text"], "confirmed", segment["confirmed_ms"],
              "relative to next word", segment.get("confirmation_minus_next_word_ms"),
              "trim 90 margin", next((t.get("margin_to_reference_next_word_ms")
                                      for t in segment.get("targets", []) if t["trim_ms"] == 90), None))
