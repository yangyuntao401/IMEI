#!/usr/bin/env python3
"""Build an IMEI dictionary pack (.db) from kaikki.org wiktextract JSONL.

Usage:
    python build_dictionary_pack.py --source ja --target zh \
        --input kaikki-ja.jsonl --output ja-zh.db

Input: one JSON object per line, as published by kaikki.org
(wiktextract extraction of a Wiktionary edition). Relevant fields:
  word, pos, lang_code, sounds[].ipa, senses[].glosses,
  senses[].translations[] / translations[] ({code/lang_code, word}),
  forms[].form

Output SQLite schema (same as the built-in ECDICT dictionary):
  entries(word, phonetic, pos, definition, english, rank)
  forms(form, word)

definition = translations into the target language when available
(otherwise the glosses); english = glosses joined. Multiple entries for
the same word (different POS/senses) are merged into one row.
"""

import argparse
import json
import sqlite3
import sys
from pathlib import Path


def collect_translations(entry, target):
    """Target-language translation words from entry/sense translations."""
    words = []
    pools = [entry.get("translations") or []]
    for sense in entry.get("senses") or []:
        pools.append(sense.get("translations") or [])
    for pool in pools:
        for item in pool:
            if not isinstance(item, dict):
                continue
            code = item.get("code") or item.get("lang_code") or ""
            # kaikki uses e.g. "zh", "cmn", "yue" for Chinese varieties.
            if code == target or (target == "zh" and code in ("cmn", "zh")):
                word = (item.get("word") or "").strip()
                if word and word not in words:
                    words.append(word)
    return words


def collect_glosses(entry):
    glosses = []
    for sense in entry.get("senses") or []:
        for gloss in sense.get("glosses") or []:
            gloss = str(gloss).strip()
            if gloss and gloss not in glosses:
                glosses.append(gloss)
    return glosses


def collect_ipa(entry):
    for sound in entry.get("sounds") or []:
        if isinstance(sound, dict) and sound.get("ipa"):
            return str(sound["ipa"]).strip()
    return ""


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", required=True, help="source language code, e.g. ja")
    parser.add_argument("--target", required=True, help="target language code, e.g. zh")
    parser.add_argument("--input", required=True, help="kaikki wiktextract JSONL file")
    parser.add_argument("--output", required=True, help="output .db path")
    parser.add_argument(
        "--keep-untranslated",
        action="store_true",
        help="keep entries without target translations (definition = glosses)",
    )
    args = parser.parse_args()

    entries = {}  # word -> dict(phonetic, pos:set, definition:list, english:list)
    forms = set()  # (form, word)
    total = kept = 0

    with open(args.input, encoding="utf-8") as fh:
        for line in fh:
            line = line.strip()
            if not line:
                continue
            total += 1
            try:
                entry = json.loads(line)
            except json.JSONDecodeError:
                continue
            lang_code = entry.get("lang_code") or ""
            if lang_code and lang_code != args.source:
                continue
            word = (entry.get("word") or "").strip()
            if not word or len(word) > 64:
                continue
            translations = collect_translations(entry, args.target)
            glosses = collect_glosses(entry)
            if not translations and not args.keep_untranslated:
                continue
            if not translations and not glosses:
                continue
            kept += 1
            slot = entries.setdefault(
                word,
                {"phonetic": "", "pos": [], "definition": [], "english": []},
            )
            if not slot["phonetic"]:
                slot["phonetic"] = collect_ipa(entry)
            pos = (entry.get("pos") or "").strip()
            if pos and pos not in slot["pos"]:
                slot["pos"].append(pos)
            for text in translations:
                if text not in slot["definition"]:
                    slot["definition"].append(text)
            for gloss in glosses:
                if gloss not in slot["english"]:
                    slot["english"].append(gloss)
            for form in entry.get("forms") or []:
                if isinstance(form, dict):
                    form_word = (form.get("form") or "").strip()
                    if form_word and form_word != word and len(form_word) <= 64:
                        forms.add((form_word, word))

    if not entries:
        print("No entries kept; check --source/--target and input file.", file=sys.stderr)
        return 1

    output = Path(args.output)
    if output.exists():
        output.unlink()
    conn = sqlite3.connect(output)
    try:
        conn.executescript(
            """
            CREATE TABLE entries (
                word TEXT PRIMARY KEY,
                phonetic TEXT NOT NULL DEFAULT '',
                pos TEXT NOT NULL DEFAULT '',
                definition TEXT NOT NULL DEFAULT '',
                english TEXT NOT NULL DEFAULT '',
                rank INTEGER NOT NULL DEFAULT 0
            );
            CREATE TABLE forms (
                form TEXT NOT NULL,
                word TEXT NOT NULL
            );
            CREATE INDEX idx_forms_form ON forms(form);
            CREATE INDEX idx_entries_word_nocase ON entries(word COLLATE NOCASE);
            """
        )
        rows = []
        for rank, (word, slot) in enumerate(sorted(entries.items())):
            definition = "；".join(slot["definition"]) or "；".join(slot["english"])
            rows.append(
                (
                    word,
                    slot["phonetic"],
                    "/".join(slot["pos"]),
                    definition,
                    "; ".join(slot["english"]),
                    rank,
                )
            )
        conn.executemany(
            "INSERT INTO entries(word,phonetic,pos,definition,english,rank) "
            "VALUES (?,?,?,?,?,?)",
            rows,
        )
        conn.executemany(
            "INSERT INTO forms(form,word) VALUES (?,?)", sorted(forms)
        )
        conn.commit()
        conn.execute("VACUUM")
    finally:
        conn.close()

    size_mb = output.stat().st_size / (1024 * 1024)
    print(
        f"Read {total} lines, kept {kept}, wrote {len(entries)} entries and "
        f"{len(forms)} forms to {output} ({size_mb:.1f} MB)"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
