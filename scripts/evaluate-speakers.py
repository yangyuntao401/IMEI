"""Evaluate the app's window thresholds using local 16 kHz mono WAV samples."""
import argparse
from pathlib import Path
import wave

import numpy as np
import sherpa_onnx as sherpa

parser = argparse.ArgumentParser()
parser.add_argument("samples", type=Path, help="Directory with speaker1_a, speaker1_b, speaker2_a WAV files")
parser.add_argument("--model", default=".tools/sherpa-speaker.onnx")
args = parser.parse_args()
extractor = sherpa.SpeakerEmbeddingExtractor(
    sherpa.SpeakerEmbeddingExtractorConfig(model=args.model, num_threads=1))


def read(name):
    with wave.open(str(args.samples / (name + "_en_16k.wav"))) as wav:
        assert (wav.getnchannels(), wav.getsampwidth(), wav.getframerate()) == (1, 2, 16000)
        return np.frombuffer(wav.readframes(wav.getnframes()), np.int16).astype(np.float32) / 32768


def embedding(samples):
    stream = extractor.create_stream()
    stream.accept_waveform(16000, samples)
    stream.input_finished()
    return np.asarray(extractor.compute(stream)) if extractor.is_ready(stream) else None


def cosine(a, b):
    return float(a @ b / (np.linalg.norm(a) * np.linalg.norm(b)))


for second in ("speaker1_a", "speaker1_b", "speaker2_a"):
    audio = np.concatenate((read("speaker1_a"), read(second)))
    vectors = [embedding(audio[i:i + 24000]) for i in range(0, len(audio) - 23999, 24000)]
    changes = []
    for i in range(1, len(vectors) - 1):
        a, b, c = vectors[i - 1:i + 2]
        if any(v is None for v in (a, b, c)):
            continue
        if cosine(a, b) < .30 and cosine(b, c) > .30 and cosine(a, c) < .25:
            changes.append(round(i * 1.5, 1))
    print(second, "change candidates (seconds):", changes)
