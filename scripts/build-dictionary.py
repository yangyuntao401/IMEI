"""Rebuild the bundled read-only dictionary from the pinned ECDICT CSV."""
import csv
import re
import sqlite3
from pathlib import Path

root = Path(__file__).resolve().parent.parent
source = root / ".tools/ecdict.csv"
target = root / "app/src/main/assets/dictionary.db"
target.parent.mkdir(parents=True, exist_ok=True)
if target.exists():
    target.unlink()
db = sqlite3.connect(target)
db.executescript("""
PRAGMA journal_mode=OFF;
PRAGMA synchronous=OFF;
CREATE TABLE entries(word TEXT PRIMARY KEY, phonetic TEXT, pos TEXT, definition TEXT, english TEXT, rank INTEGER);
CREATE TABLE forms(form TEXT PRIMARY KEY, word TEXT);
""")
word_pattern = re.compile(r"^[a-z][a-z' -]{0,48}$")
forms = []
with source.open(encoding="utf-8-sig", newline="") as f:
    for row in csv.DictReader(f):
        word = (row.get("word") or "").strip().lower()
        definition = (row.get("translation") or "").replace("\\n", "\n").strip()
        if not word_pattern.fullmatch(word) or not definition:
            continue
        rank = int(row.get("frq") or 0) or int(row.get("bnc") or 0) or 999999
        if rank > 150_000 and not (row.get("collins") or row.get("oxford")):
            continue
        db.execute("INSERT OR IGNORE INTO entries VALUES(?,?,?,?,?,?)",
                   (word, row.get("phonetic") or "", row.get("pos") or "",
                    definition, row.get("definition") or "", rank))
        if " " not in word:
            for item in (row.get("exchange") or "").split("/"):
                if ":" in item:
                    kind, value = item.split(":", 1)
                    if kind in ("p", "d", "i", "s", "3", "r", "t"):
                        for form in value.lower().split():
                            if word_pattern.fullmatch(form):
                                forms.append((form, word))
db.executemany("INSERT OR IGNORE INTO forms VALUES(?,?)", forms)
db.commit()
db.execute("VACUUM")
db.close()
print(target, target.stat().st_size)
