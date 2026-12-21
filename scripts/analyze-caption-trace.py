"""Compare device-local caption events. Pass a UTF-8 JSONL file from collect-caption-trace.ps1."""
import argparse
import json
from collections import Counter
from pathlib import Path

parser = argparse.ArgumentParser()
parser.add_argument("trace", type=Path)
parser.add_argument("--output", type=Path)
args = parser.parse_args()
events = [json.loads(line) for line in args.trace.read_text(encoding="utf-8-sig").splitlines() if line.strip()]
starts = [i for i, e in enumerate(events) if e["stage"] == "capture.start"]
if starts:
    events = events[starts[-1]:]
lines = ["# 字幕诊断", "", "事件数 " + str(len(events)),
         "", "## 阶段统计", str(dict(Counter(e["stage"] for e in events)))]
renders = [e for e in events if e["stage"] == "overlay.render" and e.get("english")
           and e["english"] not in ("点击开始学习", "等待音频接入")]
durations = [(b["elapsed_ms"] - a["elapsed_ms"], a) for a, b in zip(renders, renders[1:])]
lines += ["", "## 实际渲染",
          f"字幕更新 {len(renders)} 次，间隔小于 500ms {sum(ms < 500 for ms, _ in durations)} 次，"
          f"确认字幕间隔小于 1200ms {sum(ms < 1200 and not e.get('provisional') for ms, e in durations)} 次。"]
lines += ["", "## 确认句与显示时间", "音频时间来自识别流，延迟为捕获开始后经过时间减去句末音频时间。"]
start = next((e["elapsed_ms"] for e in events if e["stage"] == "capture.start"), None)
for e in events:
    if e["stage"] == "asr.sentence" and e.get("final") and e.get("source") == "capture":
        delay = e["elapsed_ms"] - start - e["end_ms"] if start is not None else 0
        lines.append(f"- {e['start_ms']}–{e['end_ms']}ms，确认延迟约 {delay}ms，{e['text']}")
report = "\n".join(lines) + "\n"
if args.output:
    args.output.write_text(report, encoding="utf-8")
else:
    print(report)
