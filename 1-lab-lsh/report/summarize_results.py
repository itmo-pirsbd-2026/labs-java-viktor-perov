#!/usr/bin/env python3
"""Собирает markdown-таблицы из результатов JMH и нагрузочных прогонов."""
from __future__ import annotations

import json
import os
import sys


def load(path):
    with open(path, encoding="utf-8") as fh:
        raw = json.load(fh)
    index = {}
    for entry in raw:
        method = entry["benchmark"].rsplit(".", 1)[-1]
        cls = entry["benchmark"].rsplit(".", 2)[-2]
        p = entry.get("params", {})
        index[(cls, method, p.get("impl"), p.get("k"), p.get("datasetSize"))] = entry
    return index


def score(index, cls, method, impl, k="12", size="50000"):
    e = index[(cls, method, impl, k, size)]
    m = e["primaryMetric"]
    return m["score"], m.get("scoreError", 0.0)


def alloc(index, cls, method, impl, k="12", size="50000"):
    e = index[(cls, method, impl, k, size)]
    return secondary(e, "gc.alloc.rate.norm")


def secondary(entry, name):
    """В некоторых версиях плагина JMH добавляет к метрикам префикс '·'."""
    metrics = entry.get("secondaryMetrics", {})
    for key in (name, "·" + name):
        if key in metrics:
            return metrics[key].get("score", 0.0)
    return 0.0


def fmt(v, digits=1):
    if v >= 1000:
        return f"{v:,.0f}".replace(",", " ")
    if v >= 100:
        return f"{v:.0f}"
    return f"{v:,.{digits}f}".replace(",", " ")


def fmt_bytes(nbytes):
    if nbytes <= 0:
        return "0 Б"
    if nbytes >= 1024 * 1024:
        return f"{fmt(nbytes / (1024 * 1024), 1)} МБ"
    if nbytes >= 1024:
        return f"{fmt(nbytes / 1024, 1)} КБ"
    return f"{fmt(nbytes, 0)} Б"


def main():
    lab_root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
    path = sys.argv[1] if len(sys.argv) > 1 else os.path.join(
        lab_root, "build", "results", "jmh", "results.json")
    idx = load(path)

    print("### Основные замеры (k=12, N=50 000)\n")
    print("| Операция | baseline | optimized | Ускорение | Аллокации baseline | Аллокации optimized |")
    print("|---|---:|---:|---:|---:|---:|")
    rows = [
        ("Построение индекса", "buildIndex", 1e6, "мс"),
        ("Поиск, 1 поток", "findDuplicatesSingleThread", 1.0, "нс"),
        ("Поиск, 4 потока", "findDuplicatesFourThreads", 1.0, "нс"),
    ]
    for label, method, scale, unit in rows:
        b, be = score(idx, "LshBenchmark", method, "BASELINE")
        o, oe = score(idx, "LshBenchmark", method, "OPTIMIZED")
        ab = alloc(idx, "LshBenchmark", method, "BASELINE")
        ao = alloc(idx, "LshBenchmark", method, "OPTIMIZED")
        print(f"| {label} | {fmt(b/scale)} ± {fmt(be/scale)} {unit} "
              f"| {fmt(o/scale, 2)} ± {fmt(oe/scale, 2)} {unit} "
              f"| ×{fmt(b/o, 1)} | {fmt_bytes(ab)} | {fmt_bytes(ao)} |")

    print("\n### Влияние k (N=50 000)\n")
    print("| k | baseline, 1 поток | optimized, 1 поток | Ускорение "
          "| baseline, 4 потока | optimized, 4 потока | Ускорение |")
    print("|---:|---:|---:|---:|---:|---:|---:|")
    for k in ("4", "8", "12", "16", "20", "24", "32"):
        b1, _ = score(idx, "LshBenchmark", "findDuplicatesSingleThread", "BASELINE", k)
        o1, _ = score(idx, "LshBenchmark", "findDuplicatesSingleThread", "OPTIMIZED", k)
        b4, _ = score(idx, "LshBenchmark", "findDuplicatesFourThreads", "BASELINE", k)
        o4, _ = score(idx, "LshBenchmark", "findDuplicatesFourThreads", "OPTIMIZED", k)
        print(f"| {k} | {fmt(b1)} нс | {fmt(o1, 1)} нс | ×{fmt(b1/o1, 1)} "
              f"| {fmt(b4)} нс | {fmt(o4, 1)} нс | ×{fmt(b4/o4, 1)} |")

    print("\n### Масштабирование по размеру датасета (k=12, 1 поток)\n")
    print("| Векторов | baseline | optimized | Ускорение |")
    print("|---:|---:|---:|---:|")
    for size in ("10000", "50000", "200000"):
        b, _ = score(idx, "DatasetScalingBenchmark", "findDuplicatesSingleThread",
                     "BASELINE", "12", size)
        o, _ = score(idx, "DatasetScalingBenchmark", "findDuplicatesSingleThread",
                     "OPTIMIZED", "12", size)
        print(f"| {int(size):,}".replace(",", " ") +
              f" | {fmt(b)} нс | {fmt(o, 1)} нс | ×{fmt(b/o, 1)} |")

    print("\n### Сетка k × N (поиск, 1 поток)\n")
    print("| k | N | baseline | optimized | Ускорение |")
    print("|---:|---:|---:|---:|---:|")
    for k in ("8", "16", "20", "32"):
        for size in ("10000", "50000", "200000"):
            b, _ = score(idx, "GridBenchmark", "findDuplicatesSingleThread",
                         "BASELINE", k, size)
            o, _ = score(idx, "GridBenchmark", "findDuplicatesSingleThread",
                         "OPTIMIZED", k, size)
            print(f"| {k} | {int(size):,}".replace(",", " ") +
                  f" | {fmt(b)} нс | {fmt(o, 1)} нс | ×{fmt(b/o, 1)} |")

    print("\n### Пропускная способность (k=12, N=50 000)\n")
    print("| Потоков | baseline | optimized | Ускорение |")
    print("|---:|---:|---:|---:|")
    for label, method in (("1", "querySingleThread"), ("8", "queryEightThreads")):
        b, _ = score(idx, "ThroughputBenchmark", method, "BASELINE")
        o, _ = score(idx, "ThroughputBenchmark", method, "OPTIMIZED")
        print(f"| {label} | {fmt(b / 1e6)} млн/с | {fmt(o / 1e6)} млн/с "
              f"| ×{fmt(o / b, 1)} |")

    print_load_tables(lab_root)


def parse_load(path):
    rows = []
    if not os.path.exists(path):
        return rows
    with open(path, encoding="utf-8") as fh:
        for line in fh:
            if not line.startswith("RESULT "):
                continue
            row = {}
            for token in line.split()[1:]:
                key, _, value = token.partition("=")
                row[key] = value
            rows.append(row)
    return rows


def print_load_tables(lab_root):
    rows = parse_load(os.path.join(lab_root, "report", "raw", "load-tests.txt"))
    if not rows:
        return

    print("\n### Нагрузка: чтение, k=12, 200 000 векторов\n")
    print("| Потоков | impl | QPS, млн | p50 | p99 | CPU, ядер | Пик heap, МБ |")
    print("|---:|---|---:|---:|---:|---:|---:|")
    for threads in ("1", "4", "8"):
        for impl in ("BASELINE", "OPTIMIZED"):
            for row in rows:
                if (row.get("mode") == "read" and row.get("k") == "12"
                        and row.get("dataset") == "200000"
                        and row.get("threads") == threads
                        and row.get("impl") == impl):
                    print(f"| {threads} | {impl.lower()} "
                          f"| {float(row['qps']) / 1e6:.2f} "
                          f"| {float(row['p50_ns']):.1f} нс "
                          f"| {float(row['p99_ns']):.1f} нс "
                          f"| {float(row['process_cpu_cores_avg']):.2f} "
                          f"| {float(row['heap_peak_mb']):.0f} |")

    print("\n### Нагрузка: k=32, 8 потоков, чтение\n")
    print("| impl | QPS, млн | p50 | p99 | CPU, ядер | Пик heap, МБ |")
    print("|---|---:|---:|---:|---:|---:|")
    for impl in ("BASELINE", "OPTIMIZED"):
        for row in rows:
            if (row.get("mode") == "read" and row.get("k") == "32"
                    and row.get("threads") == "8" and row.get("impl") == impl):
                print(f"| {impl.lower()} | {float(row['qps']) / 1e6:.2f} "
                      f"| {float(row['p50_ns']):.1f} нс | {float(row['p99_ns']):.1f} нс "
                      f"| {float(row['process_cpu_cores_avg']):.2f} "
                      f"| {float(row['heap_peak_mb']):.0f} |")

    print("\n### Нагрузка: 8 потоков, k=12, 5% записей\n")
    print("| impl | QPS, млн | p50 | p99 | CPU, ядер | Пик heap, МБ | GC, шт | GC, мс |")
    print("|---|---:|---:|---:|---:|---:|---:|---:|")
    for impl in ("BASELINE", "OPTIMIZED"):
        for row in rows:
            if (row.get("mode") == "mixed" and row.get("k") == "12"
                    and row.get("threads") == "8" and row.get("impl") == impl):
                print(f"| {impl.lower()} | {float(row['qps']) / 1e6:.2f} "
                      f"| {float(row['p50_ns']):.1f} нс | {float(row['p99_ns']):.1f} нс "
                      f"| {float(row['process_cpu_cores_avg']):.2f} "
                      f"| {float(row['heap_peak_mb']):.0f} "
                      f"| {row['gc_count']} | {row['gc_ms']} |")


if __name__ == "__main__":
    main()
