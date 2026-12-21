"""Export resolved Gradle coordinates with licenses from cached Maven POMs."""
from pathlib import Path
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parent.parent
CACHE = ROOT / ".cache/gradle/caches/modules-2/files-2.1"
REPORTS = [ROOT / "build/reports/dependencies/build-coordinates.txt",
           ROOT / "app/build/reports/dependencies/runtime-coordinates.txt"]
DOC = ROOT / "docs/dependencies.tsv"

def pom(g, a, v):
    folder = CACHE / g / a / v
    paths = list(folder.glob(f"*/{a}-{v}.pom"))
    return paths[0] if paths else None

def licenses(g, a, v, seen=None):
    seen = seen or set()
    if (g, a, v) in seen:
        return ""
    seen.add((g, a, v))
    path = pom(g, a, v)
    if not path:
        return ""
    try:
        root = ET.parse(path).getroot()
        for el in root.iter():
            el.tag = el.tag.rsplit("}", 1)[-1]
        names = [x.findtext("name", "") for x in root.findall("licenses/license")]
        if any(names):
            return " | ".join(n for n in names if n)
        parent = root.find("parent")
        if parent is not None:
            return licenses(parent.findtext("groupId", ""), parent.findtext("artifactId", ""),
                            parent.findtext("version", ""), seen)
    except ET.ParseError:
        pass
    return ""

rows = ["scope\tcoordinate\tlicense (Maven POM)\tsource POM"]
for report in REPORTS:
    for line in report.read_text(encoding="utf-8").splitlines():
        g, a, v = line.split(":")
        google = g.startswith(("androidx.", "com.android", "com.google.testing.platform",
                               "com.google.mlkit", "com.google.android.gms", "com.google.android.odml"))
        base = "https://dl.google.com/dl/android/maven2" if google else "https://repo.maven.apache.org/maven2"
        url = f"{base}/{g.replace('.', '/')}/{a}/{v}/{a}-{v}.pom"
        license_name = licenses(g, a, v) or "See source POM"
        rows.append(f"{'build' if report == REPORTS[0] else 'runtime'}\t{line}\t{license_name}\t{url}")
DOC.parent.mkdir(exist_ok=True)
DOC.write_text("\n".join(rows) + "\n", encoding="utf-8")
print(f"Wrote {len(rows)-1} dependencies to {DOC}")
