#!/usr/bin/env python3
"""Add deterministic aging scenarios to an existing DACS demo without changing its other files."""
import argparse
import collections
import datetime as dt
import hashlib
import json
import os
from pathlib import Path

from generate_demo_dataset import office

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--dataset", type=Path, default=Path("testdata/DACS_Demo_10000"))
    args = parser.parse_args()
    root = args.dataset
    original = json.loads((root / "manifest.json").read_text(encoding="utf-8"))
    summary = json.loads((root / "summary.json").read_text(encoding="utf-8"))
    reference = dt.datetime(2026, 11, 28, tzinfo=dt.timezone.utc)
    prefix = "10_Aging_Demo/"
    additions = []

    def add(path, payload, days, scenario, signals, explanation):
        path = prefix + path
        if isinstance(payload, str):
            payload = payload.encode("utf-8")
        target = root / "data" / path
        # Refuse to replace a manually edited example.
        if target.exists() and target.read_bytes() != payload:
            raise ValueError(f"Existing file has different content: {target}")
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_bytes(payload)
        modified = reference - dt.timedelta(days=days)
        os.utime(target, (modified.timestamp(), modified.timestamp()))
        additions.append(dict(path=path, bytes=len(payload), sha256=hashlib.sha256(payload).hexdigest(),
                              modified=modified.isoformat(), scenario=scenario,
                              expectedSignals=signals, explanation=explanation,
                              expectedUsage="NO_AUDIT", expectedAgingStatus="INSUFFICIENT_DATA"))

    for i in range(8):
        add(f"01_OldDate/report_{i:02}.txt",
            f"SYNTHETIC historical department report {i}.\n" + f"Record {i}: historical operational metrics.\n" * 30,
            3650 + i, "aging_old_date", ["OLD_MODIFICATION"],
            "Давно изменялся. Других признаков ROT и подтверждённой истории обращений нет.")
        text = f"SYNTHETIC superseded planning document {i}.\n" + f"Historical revision {i} contains planning indicators.\n" * 30
        ext = "docx" if i % 2 else "csv"
        payload = office(text, "docx") if ext == "docx" else text
        add(f"02_Combined/old/plan_copy_{i:02}.{ext}", payload, 3650 + i,
            "aging_combined", ["NAME_MARKER", "FOLDER_MARKER", "OLD_MODIFICATION"],
            "Одновременно давнее изменение, copy в имени и папка old. Кандидат на проверку назначения.")
        add(f"03_Temporary/old/temp/cache_{i:02}.tmp", f"demo cache {i}", 2200 + i,
            "aging_temporary", ["NAME_MARKER", "FOLDER_MARKER", "OLD_MODIFICATION", "SMALL_FILE"],
            "Маленький старый временный файл. Отсутствие аудита ограничивает вывод о допустимости удаления.")
        add(f"04_Recent/control_{i:02}.txt",
            f"SYNTHETIC recent control report {i}.\n" + f"Fresh unique control section {i}.\n" * 30,
            3 + i, "aging_recent_control", [],
            "Свежий контрольный файл без признаков ROT. Дата изменения сама по себе не подтверждает чтение.")
    for i in range(4):
        payload = (f"SYNTHETIC identical snapshot pair {i}.\n" + f"Exact duplicate document {i} data row.\n" * 60).encode()
        add(f"05_DuplicatePair/old/snapshot_copy_{i:02}.txt", payload, 3650 + i,
            "aging_old_duplicate", ["NEWER_EXACT_DUPLICATE", "NAME_MARKER", "FOLDER_MARKER", "OLD_MODIFICATION"],
            "Старая точная копия при наличии более свежего экземпляра с тем же SHA-256.")
        add(f"05_DuplicatePair/current/snapshot_{i:02}.txt", payload, 7 + i,
            "aging_current_duplicate", [],
            "Свежий экземпляр пары. Предварительный выбор сохраняемой копии зависит также от сроков и связей.")

    records = [row for row in original if not row["path"].startswith(prefix)] + additions
    hashes = collections.defaultdict(list)
    for row in records:
        hashes[row["sha256"]].append(row)
    duplicate_groups = [group for group in hashes.values() if len(group) > 1]
    summary.update(
        files=len(records), bytes=sum(row["bytes"] for row in records),
        scenarios=dict(collections.Counter(row["scenario"] for row in records)),
        extensions=dict(collections.Counter(Path(row["path"]).suffix for row in records)),
        exactDuplicateGroups=len(duplicate_groups),
        theoreticalDuplicateSavingsBytes=sum((len(group)-1)*group[0]["bytes"] for group in duplicate_groups),
        agingExamples=40,
    )
    (root / "manifest.json").write_text(json.dumps(records, ensure_ascii=False, indent=2), encoding="utf-8")
    (root / "summary.json").write_text(json.dumps(summary, ensure_ascii=False, indent=2), encoding="utf-8")
    (root / "aging-examples.json").write_text(json.dumps(additions, ensure_ascii=False, indent=2), encoding="utf-8")
    (root / "AGING_EXAMPLES.txt").write_text(
        "Демонстрация признаков старения — 40 добавленных файлов\n\n"
        "Весь набор теперь содержит 10 040 файлов. Сканировать каталог data.\n"
        "01_OldDate — 8 давно изменявшихся отчётов.\n"
        "02_Combined — 8 файлов с сочетанием давнего изменения, copy в имени и папки old.\n"
        "03_Temporary — 8 старых маленьких файлов в old/temp.\n"
        "04_Recent — 8 свежих контрольных документов без ROT-признаков.\n"
        "05_DuplicatePair — 4 пары старой и свежей копий с идентичным SHA-256.\n\n"
        "Ожидаемые сигналы по каждому файлу приведены в aging-examples.json.\n"
        "Даты отсчитываются от 28.11.2026. Чтение агентом может обновить atime.\n"
        "У файлового источника нет подтверждённого журнала чтений. Поэтому общий скор S\n"
        "останется неопределённым, хотя признаки ROT и рекомендации на проверку будут видны.\n"
        "OBSOLETE/COOLING требуют подтверждённой истории доступа из S3-аудита.\n\n"
        "Вопрос агенту: Проанализируй файлы из 10_Aging_Demo: какие признаки старения\n"
        "найдены, чем отличаются старые копии от свежих и чего не хватает для решения?\n",
        encoding="utf-8")
    print(json.dumps(dict(added=len(additions), total=len(records), duplicateGroups=len(duplicate_groups)), ensure_ascii=False))

if __name__ == "__main__":
    main()
