"""Pace the bundled sample through the streaming model and compare pause targets.

Run with the project's quality Python environment and ffmpeg on PATH.
Token timestamps are model estimates. Player seek latency is not measured.
"""
import argparse
import json
import subprocess
import time
from pathlib import Path

import numpy as np
import sherpa_onnx as sherpa

ROOT = Path(__file__).resolve().parent.parent
parser = argparse.ArgumentParser()
parser.add_argument("--output", type=Path, default=ROOT / ".tmp/caption-timing.json")
args = parser.parse_args()
model = ROOT / ".tools/giga/sherpa-onnx-streaming-zipformer-en-2023-06-21"
pcm = subprocess.check_output([
    "ffmpeg", "-v", "error", "-i", str(ROOT / "app/src/debug/assets/stream-test.mp4"),
    "-f", "f32le", "-ac", "1", "-ar", "16000", "-"
])
audio = np.frombuffer(pcm, dtype="<f4")
reports = []
for silence in (0.75, 0.50, 0.35):
    recognizer = sherpa.OnlineRecognizer.from_transducer(
        tokens=str(model / "tokens.txt"),
        encoder=str(model / "encoder-epoch-99-avg-1.int8.onnx"),
        decoder=str(model / "decoder-epoch-99-avg-1.onnx"),
        joiner=str(model / "joiner-epoch-99-avg-1.int8.onnx"),
        num_threads=2, decoding_method="modified_beam_search", max_active_paths=4,
        enable_endpoint_detection=True, rule1_min_trailing_silence=1.5,
        rule2_min_trailing_silence=silence, rule3_min_utterance_length=20)
    stream = recognizer.create_stream()
    base = 0
    segments = []
    start = time.monotonic()
    # Padding allows the final endpoint to be observed without forcing a flush.
    padded = np.concatenate((audio, np.zeros(32000, dtype=np.float32)))
    for i in range(0, len(padded), 1600):
        chunk = padded[i:i + 1600]
        end = (i + len(chunk)) / 16
        time.sleep(max(0, start + end / 1000 - time.monotonic()))
        stream.accept_waveform(16000, chunk)
        while recognizer.is_ready(stream):
            recognizer.decode_stream(stream)
            if recognizer.is_endpoint(stream):
                text = recognizer.get_result(stream).strip()
                times = recognizer.timestamps(stream)
                if text and times:
                    first = round(base + times[0] * 1000)
                    last = round(base + times[-1] * 1000)
                    estimated_end = min(last + 350, round(end))
                    confirmed = round((time.monotonic() - start) * 1000)
                    segments.append({
                        "text": text, "first_token_ms": first, "last_token_ms": last,
                        "estimated_end_ms": estimated_end, "confirmed_ms": confirmed,
                        "confirmation_after_estimated_end_ms": confirmed - estimated_end,
                    })
                recognizer.reset(stream)
                base = round(end)
    for index, segment in enumerate(segments):
        if index + 1 >= len(segments):
            continue
        next_start = segments[index + 1]["first_token_ms"]
        segment["next_first_token_ms"] = next_start
        segment["targets"] = [
            {"trim_ms": trim, "target_ms": segment["estimated_end_ms"] - trim,
             "margin_to_next_token_ms": next_start - segment["estimated_end_ms"] + trim}
            for trim in (0, 90, 180, 300)
        ]
    reports.append({"endpoint_silence_ms": round(silence * 1000), "segments": segments})
args.output.parent.mkdir(parents=True, exist_ok=True)
args.output.write_text(json.dumps(reports, ensure_ascii=False, indent=2), encoding="utf-8")
print(json.dumps(reports, ensure_ascii=False, indent=2))
