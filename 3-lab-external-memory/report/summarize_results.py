#!/usr/bin/env python3
"""Собирает markdown-таблицы из результатов стендов и JMH."""
from __future__ import annotations

import argparse
import json
import os
import statistics


def fmt(v: float, digits: int = 1) -> str:
    if v >= 1000:
        return f"{v:,.0f}".replace(",", " ")
    if v >= 100:
        return f"{v:.0f}"
    return f"{v:,.{digits}f}".replace(",", " ")


def parse_tokens(line: str) -> dict:
    row: dict[str, str] = {}
    for token in line.split()[1:]:
        key, _, value = token.partition("=")
        row[key] = value
    return row


def parse_sections(path: str, prefix: str) -> list[dict]:
    rows: list[dict] = []
    current: dict = {}
    if not os.path.exists(path):
        return rows
    with open(path, encoding="utf-8") as fh:
        for line in fh:
            line = line.strip()
            if line.startswith(prefix):
                current = parse_tokens(line)
            elif line.startswith("RESULT ") and current:
                parsed = parse_tokens(line)
                if parsed.get("phase") == "warmup":
                    continue
                # Поля RESULT точнее заголовка: memory_mb, fanin, strategy.
                row = dict(current)
                row.update(parsed)
                rows.append(row)
    return rows


def median(rows, key: str) -> float:
    return statistics.median(float(row[key]) for row in rows)


def sort_group(rows, records, impl, fanin, strategy="in_memory_sort", memory=None):
    return [r for r in rows
            if int(r["records"]) == records
            and r.get("impl") == impl
            and int(r.get("fanin", -1)) == fanin
            and r.get("strategy") == strategy
            and (memory is None or abs(float(r["memory_mb"]) - memory) < 0.01)]


def sort_value(rows, records, impl, fanin, key, strategy="in_memory_sort", memory=None):
    group = sort_group(rows, records, impl, fanin, strategy, memory)
    if not group:
        return 0.0
    if key in ("runs", "passes"):
        return float(group[0][key])
    return median(group, key)


def index_value(rows, file_part, impl, block_kb, key):
    selected = [r for r in rows
                if file_part in r.get("file", "")
                and r.get("impl") == impl
                and int(r.get("block_kb", -1)) == block_kb]
    if not selected:
        return 0.0
    return median(selected, key)


def load_jmh(path: str) -> dict:
    if not os.path.exists(path):
        return {}
    with open(path, encoding="utf-8") as fh:
        raw = json.load(fh)
    return {entry["params"]["impl"]: entry["primaryMetric"]["score"]
            for entry in raw if "impl" in entry.get("params", {})}


def sort_table(rows, records, label, configs) -> str:
    lines = [
        f"### {label}",
        "",
        "| Конфигурация | Серии | Проходы | Время, мс | МБ/с | Чтение+запись, МБ | Пик temp, МБ |",
        "|---|---:|---:|---:|---:|---:|---:|",
    ]
    for name, impl, fanin, strategy, memory in configs:
        group = sort_group(rows, records, impl, fanin, strategy, memory)
        if not group:
            continue
        runs = float(group[0]["runs"])
        passes = float(group[0]["passes"])
        elapsed = median(group, "elapsed_ms")
        throughput = median(group, "mb_per_s")
        io = median(group, "read_mb") + median(group, "write_mb")
        temp = median(group, "temp_peak_mb")
        lines.append(f"| {name} | {runs:.0f} | {passes:.0f} | {fmt(elapsed)} | "
                     f"{fmt(throughput)} | {fmt(io)} | {fmt(temp)} |")
    return "\n".join(lines) + "\n"


def main() -> None:
    here = os.path.dirname(os.path.abspath(__file__))
    root = os.path.dirname(here)
    ap = argparse.ArgumentParser()
    ap.add_argument("--sort", default=os.path.join(root, "report/raw/sort-results.txt"))
    ap.add_argument("--index", default=os.path.join(root, "report/raw/index-results.txt"))
    ap.add_argument("--jmh", default=os.path.join(root, "report/raw/jmh-results.json"))
    ap.add_argument("--out", default=os.path.join(root, "report/raw/summary.md"))
    args = ap.parse_args()

    sort_rows = parse_sections(args.sort, "### sort ")
    index_rows = parse_sections(args.index, "### index ")
    jmh = load_jmh(args.jmh)

    m64, m256, m1g = 4_000_000, 16_000_000, 64_000_000
    common = [
        ("naive", "naive", 64, "in_memory_sort", None),
        ("k=2", "optimized", 2, "in_memory_sort", None),
        ("k=64", "optimized", 64, "in_memory_sort", None),
        ("selection", "optimized", 64, "replacement_selection", None),
    ]
    configs_64 = [
        ("naive, 8 МБ", "naive", 64, "in_memory_sort", 8.0),
        ("k=2, 8 МБ", "optimized", 2, "in_memory_sort", 8.0),
        ("k=64, 8 МБ", "optimized", 64, "in_memory_sort", 8.0),
        ("selection, 8 МБ", "optimized", 64, "replacement_selection", 8.0),
        ("selection, 12 МБ", "optimized", 64, "replacement_selection", 12.0),
        ("k=16, 1 МБ", "optimized", 16, "in_memory_sort", 1.0),
        ("k=64, 1 МБ", "optimized", 64, "in_memory_sort", 1.0),
    ]
    configs_256 = [
        ("naive, 32 МБ", "naive", 64, "in_memory_sort", 32.0),
        ("k=2, 32 МБ", "optimized", 2, "in_memory_sort", 32.0),
        ("k=64, 32 МБ", "optimized", 64, "in_memory_sort", 32.0),
        ("selection, 32 МБ", "optimized", 64, "replacement_selection", 32.0),
        ("selection, 48 МБ", "optimized", 64, "replacement_selection", 48.0),
        ("k=8, 8 МБ", "optimized", 8, "in_memory_sort", 8.0),
        ("k=64, 8 МБ", "optimized", 64, "in_memory_sort", 8.0),
    ]
    configs_1g = [
        ("k=2, 64 МБ", "optimized", 2, "in_memory_sort", 64.0),
        ("k=64, 64 МБ", "optimized", 64, "in_memory_sort", 64.0),
        ("selection, 64 МБ", "optimized", 64, "replacement_selection", 64.0),
        ("naive, 64 МБ", "naive", 64, "in_memory_sort", 64.0),
    ]

    parts = ["# Сводные таблицы\n"]
    parts.append(sort_table(sort_rows, m64, "Сортировка 64 МБ (4 млн записей)", configs_64))
    parts.append(sort_table(sort_rows, m256, "Сортировка 256 МБ (16 млн записей)", configs_256))
    parts.append(sort_table(sort_rows, m1g, "Сортировка 1 ГБ (64 млн записей)", configs_1g))

    # Ускорение по цепочке оптимизаций.
    parts.append("### Цепочка оптимизаций\n")
    parts.append("| Данные | naive, мс | k=2, мс | k=64, мс | naive→k=64 | I/O naive→k=64 |")
    parts.append("|---|---:|---:|---:|---:|---:|")
    for label, records, memory in [("64 МБ", m64, 8.0), ("256 МБ", m256, 32.0)]:
        naive = sort_value(sort_rows, records, "naive", 64, "elapsed_ms", memory=memory)
        k2 = sort_value(sort_rows, records, "optimized", 2, "elapsed_ms", memory=memory)
        k64 = sort_value(sort_rows, records, "optimized", 64, "elapsed_ms", memory=memory)
        io_naive = (sort_value(sort_rows, records, "naive", 64, "read_mb", memory=memory)
                    + sort_value(sort_rows, records, "naive", 64, "write_mb", memory=memory))
        io_k64 = (sort_value(sort_rows, records, "optimized", 64, "read_mb", memory=memory)
                  + sort_value(sort_rows, records, "optimized", 64, "write_mb", memory=memory))
        ratio = naive / k64 if k64 else 0
        io_ratio = io_naive / io_k64 if io_k64 else 0
        parts.append(f"| {label} | {fmt(naive)} | {fmt(k2)} | {fmt(k64)} | "
                     f"×{ratio:.2f} | {io_ratio:.2f}× меньше |")
    parts.append("")

    # Replacement selection.
    parts.append("### Replacement selection\n")
    parts.append("| Данные | Серий: сортировка | Серий: selection | "
                 "Серий: selection +50% памяти | Средняя серия selection |")
    parts.append("|---|---:|---:|---:|---:|")
    for label, records, memory, big_memory in [
        ("64 МБ", m64, 8.0, 12.0),
        ("256 МБ", m256, 32.0, 48.0),
        ("1 ГБ", m1g, 64.0, None),
    ]:
        runs_sort = sort_value(sort_rows, records, "optimized", 64, "runs", memory=memory)
        runs_sel = sort_value(sort_rows, records, "optimized", 64, "runs",
                              "replacement_selection", memory)
        runs_big = (sort_value(sort_rows, records, "optimized", 64, "runs",
                               "replacement_selection", big_memory)
                    if big_memory else 0)
        avg = records / runs_sel if runs_sel else 0
        big_text = f"{runs_big:.0f}" if big_memory else "—"
        parts.append(f"| {label} | {runs_sort:.0f} | {runs_sel:.0f} | {big_text} | "
                     f"{avg / 1e6:.2f} млн |")
    parts.append("")

    # Поиск.
    parts.append("### Поиск по отсортированному файлу\n")
    parts.append("| Данные | Реализация | Блок | нс/запрос | p50, нс | p99, нс | "
                 "Чтений/запрос | Байт/запрос |")
    parts.append("|---|---|---:|---:|---:|---:|---:|---:|")
    index_configs = []
    for file_part, label in [("4m", "64 МБ"), ("16m", "256 МБ")]:
        index_configs += [
            (file_part, label, "в памяти", "memory", 64),
            (file_part, label, "бинарный по файлу", "naive", 64),
            (file_part, label, "индекс 4 КБ", "index", 4),
            (file_part, label, "индекс 16 КБ", "index", 16),
            (file_part, label, "индекс 64 КБ", "index", 64),
            (file_part, label, "индекс 256 КБ", "index", 256),
        ]
    for file_part, label, name, impl, block in index_configs:
        ns = index_value(index_rows, file_part, impl, block, "ns_per_op")
        if ns == 0:
            continue
        p50 = index_value(index_rows, file_part, impl, block, "p50_ns")
        p99 = index_value(index_rows, file_part, impl, block, "p99_ns")
        reads = index_value(index_rows, file_part, impl, block, "reads_per_op")
        nbytes = index_value(index_rows, file_part, impl, block, "bytes_per_op")
        parts.append(f"| {label} | {name} | {block} КБ | {ns:.0f} | {p50:.0f} | "
                     f"{p99:.0f} | {reads:.2f} | {nbytes:.0f} |")
    parts.append("")

    if jmh:
        parts.append("### JMH: поиск, 1 млн записей\n")
        parts.append("| Реализация | мкс/запрос |")
        parts.append("|---|---:|")
        for key, label in [("MEMORY", "в памяти"), ("NAIVE", "бинарный по файлу"),
                           ("INDEX", "индекс блоков 4 КБ")]:
            parts.append(f"| {label} | {jmh.get(key, 0.0):.3f} |")
        parts.append("")

    text = "\n".join(parts)
    with open(args.out, "w", encoding="utf-8") as fh:
        fh.write(text + "\n")
    print(text)
    print("summary written to", args.out)


if __name__ == "__main__":
    main()
