#!/usr/bin/env python3
"""Generate an isolated, reproducible DACS demonstration dataset using only the standard library."""
import argparse
import collections
import datetime as dt
import hashlib
import io
import json
import os
from pathlib import Path
import random
import zipfile
from xml.sax.saxutils import escape

def office(text, extension):
    word = extension == "docx"
    content_type = ("application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"
                    if word else "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml")
    main = "word/document.xml" if word else "xl/workbook.xml"
    parts = {
        "[Content_Types].xml": f'<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/{main}" ContentType="{content_type}"/>' + ('' if word else '<Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>') + '</Types>',
        "_rels/.rels": f'<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="{main}"/></Relationships>',
    }
    if word:
        parts[main] = '<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>' + ''.join('<w:p><w:r><w:t xml:space="preserve">' + escape(line) + '</w:t></w:r></w:p>' for line in text.splitlines()) + '</w:body></w:document>'
    else:
        parts[main] = '<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="Demo" sheetId="1" r:id="rId1"/></sheets></workbook>'
        parts["xl/_rels/workbook.xml.rels"] = '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/></Relationships>'
        parts["xl/worksheets/sheet1.xml"] = '<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>' + ''.join(f'<row r="{n}"><c r="A{n}" t="inlineStr"><is><t>{escape(line)}</t></is></c></row>' for n, line in enumerate(text.splitlines(), 1)) + '</sheetData></worksheet>'
    output = io.BytesIO()
    with zipfile.ZipFile(output, "w") as archive:
        for name, value in parts.items():
            info = zipfile.ZipInfo(name, (2020, 1, 1, 0, 0, 0))
            archive.writestr(info, value.encode(), compress_type=zipfile.ZIP_DEFLATED)
    return output.getvalue()

def pdf(text):
    # ASCII fixture content keeps the embedded standard Helvetica font portable.
    text = text.encode("ascii", "replace").decode().replace("\\", "\\\\").replace("(", "\\(").replace(")", "\\)")
    stream = ("BT /F1 11 Tf 40 780 Td (" + text[:2000] + ") Tj ET").encode()
    objects = [b"<< /Type /Catalog /Pages 2 0 R >>",
               b"<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
               b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>",
               b"<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>",
               b"<< /Length " + str(len(stream)).encode() + b" >>\nstream\n" + stream + b"\nendstream"]
    output = bytearray(b"%PDF-1.4\n")
    offsets = [0]
    for n, obj in enumerate(objects, 1):
        offsets.append(len(output))
        output.extend(f"{n} 0 obj\n".encode() + obj + b"\nendobj\n")
    xref = len(output)
    output.extend(f"xref\n0 {len(offsets)}\n0000000000 65535 f \n".encode())
    for offset in offsets[1:]:
        output.extend(f"{offset:010d} 00000 n \n".encode())
    output.extend(f"trailer\n<< /Size {len(offsets)} /Root 1 0 R >>\nstartxref\n{xref}\n%%EOF\n".encode())
    return bytes(output)

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, default=Path("testdata/DACS_Demo_10000"))
    parser.add_argument("--reference-date", default="2026-11-28")
    args = parser.parse_args()
    reference = dt.datetime.fromisoformat(args.reference_date).replace(tzinfo=dt.timezone.utc)
    root = args.output
    root.mkdir(parents=True, exist_ok=False)  # Refuse to overwrite any existing dataset.
    data = root / "data"
    data.mkdir()
    rng = random.Random(20261128)
    records = []

    def add(path, content, scenario, days, **facts):
        target = data / path
        target.parent.mkdir(parents=True, exist_ok=True)
        payload = content.encode() if isinstance(content, str) else content
        target.write_bytes(payload)
        modified = reference - dt.timedelta(days=days)
        os.utime(target, (modified.timestamp(), modified.timestamp()))
        records.append(dict(path=path, scenario=scenario, bytes=len(payload),
                            sha256=hashlib.sha256(payload).hexdigest(), modified=modified.isoformat(), **facts))

    def document(text, extension):
        if extension in ("docx", "xlsx"):
            return office(text, extension)
        if extension == "pdf":
            return pdf(text)
        if extension == "json":
            return json.dumps({"synthetic": True, "report": text}, ensure_ascii=False)
        if extension == "html":
            return "<!doctype html><html><body><p>" + escape(text) + "</p></body></html>"
        return text

    extensions = ["txt", "md", "csv", "json", "html", "docx", "xlsx", "pdf"]
    departments = ["Finance", "Operations", "Engineering", "Sales", "Legal", "HR", "Research", "Support"]
    for i in range(3400):
        ext = extensions[i % len(extensions)]
        text = f"SYNTHETIC DEMO report {i}. Department {departments[i % 8]}.\n" + " ".join(f"metric-{rng.randrange(1000000)}" for _ in range(70))
        add(f"01_Working/{departments[i % 8]}/report_{i:04}.{ext}", document(text, ext), "working", i % 120)
    for group in range(500):
        # Identical bytes across paths. Unique, incompressible content for each group.
        payload = rng.randbytes(32768)
        for copy in range(4):
            add(f"02_Duplicates/team_{copy}/export_{group:03}_copy.bin", payload, "exact_duplicates", 400 + group,
                duplicate_group=group, role="choose_one_copy")
    for group in range(250):
        common = f"SYNTHETIC project #{group:05}. " + " ".join(f"section-{rng.randrange(1000000)}" for _ in range(180))
        for version in range(4):
            ext = ["txt", "md", "docx", "html"][version]
            text = common + f"\nRevision {version}. " + " ".join(f"change-{rng.randrange(1000000)}" for _ in range(15))
            add(f"03_Versions/project_{group:03}/proposal_v{version}.{ext}", document(text, ext), "similar_versions", 100 + version * 80,
                similarity_group=group)
    for i in range(800):
        ext = extensions[i % 8]
        text = f"SYNTHETIC DEMO PERSON {i}. Email person{i:04}@example.invalid\nGenerated fixture for detection only."
        add(f"04_Personal/record_{i:04}.{ext}", document(text, ext), "synthetic_pii", 20 + i % 300, expected_category="EMAIL")
    for i in range(600):
        area = "active" if i < 300 else "expired"
        add(f"05_Retention/{area}/contract_{i:04}.docx", office(f"SYNTHETIC contract #{i:06}\nRetention demonstration document.", "docx"),
            "retention_" + area, 60 if area == "active" else 2500, requires_template=True)
    for i in range(800):
        # Only one empty file, so empty fixtures do not collapse into a single duplicate group.
        text = "" if i == 0 else f"tmp {i}"
        add(f"06_Temporary/temp/job_{i:04}.txt", text, "temporary", 720 + i, expected_small=True)
    for i in range(600):
        add(f"07_Archive/backup/archive_{i:04}.log",
            f"SYNTHETIC backup {i}\n" + rng.randbytes(16000).hex(), "old_archive", 1500 + i)
    for i in range(200):
        add(f"08_Dependencies/project_{i:03}/spec_{i:03}.txt", f"SYNTHETIC specification #{i:05}\nReferenced project information.",
            "dependency_target", 900)
        add(f"08_Dependencies/project_{i:03}/index_{i:03}.md", f"SYNTHETIC protected project #{i:05}\nSee [specification](spec_{i:03}.txt).",
            "dependency_source", 20, reference=f"spec_{i:03}.txt", requires_template=True)
    for i in range(400):
        add(f"09_Unsupported/opaque_{i:04}.dat", rng.randbytes(1024 + i), "unsupported_binary", i + 30)

    counts = collections.Counter(row["scenario"] for row in records)
    hashes = collections.defaultdict(list)
    for row in records:
        hashes[row["sha256"]].append(row)
    duplicate_groups = [group for group in hashes.values() if len(group) > 1]
    summary = dict(files=len(records), bytes=sum(row["bytes"] for row in records), referenceDate=args.reference_date,
                   scenarios=dict(counts), extensions=dict(collections.Counter(Path(row["path"]).suffix for row in records)),
                   exactDuplicateGroups=len(duplicate_groups),
                   theoreticalDuplicateSavingsBytes=sum((len(group)-1)*group[0]["bytes"] for group in duplicate_groups),
                   expectedSyntheticEmailFiles=800, expectedReferencePairs=200, similarityScenarioGroups=250,
                   limitations=["Filesystem atime is not confirmed usage history.",
                                "Retention scenarios require importing retention-templates.json before scanning.",
                                "Binary duplicate files intentionally cannot be checked for PII.",
                                "Aging thresholds depend on scan date. Similarity and action eligibility depend on DACS rules."])
    assert len(records) == 10000 and len(duplicate_groups) == 500
    templates = [dict(name="DEMO "+name, pathContains=path, nameContains=name_part, contentContains="", retentionDays=None, retentionYears=years)
                 for name, path, name_part, years in [
                     ("Active retention", "05_Retention/active/", "", 5),
                     ("Expired retention", "05_Retention/expired/", "", 1),
                     ("Protected dependency sources", "08_Dependencies/", "index_", 5)]]
    for name, value in [("manifest.json", records), ("summary.json", summary), ("retention-templates.json", templates)]:
        (root / name).write_text(json.dumps(value, ensure_ascii=False, indent=2), encoding="utf-8")
    (root / "HOW_TO_USE.txt").write_text(
        "DACS DEMO — 10 000 синтетических файлов\n\n"
        "Сканировать только каталог data. Manifest, summary и шаблоны лежат снаружи.\n"
        "500 групп по 4 одинаковых бинарных файла: условная экономия 46.875 MiB.\n"
        "250 групп похожих версий, 800 файлов с синтетической почтой, 200 пар ссылок.\n"
        "Шаблоны из retention-templates.json нужно создать до сбора.\n"
        "Файловые даты не подтверждают использование. Высокий возраст не означает разрешение удаления.\n"
        "Сроки отсчитываются от даты изменения файла по правилам текущего DACS.\n"
        "Файлы .bin и .dat намеренно демонстрируют ограничения анализа содержимого.\n"
        "Вопросы агенту: Какие группы дублей дадут наибольшую экономию? Какие документы связаны?\n"
        "Какие файлы содержат ПДн? Какие ограничения хранения найдены? Что требует проверки?\n",
        encoding="utf-8")
    print(json.dumps(summary, ensure_ascii=False, indent=2))

if __name__ == "__main__":
    main()
