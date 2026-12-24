#!/usr/bin/env python3
"""Собирает markdown-таблицы из JMH JSON."""
from __future__ import annotations

import json
import os
import sys

LAB_ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
IMPLS = ("LOCKED", "LINKED", "RING")
GROUPS = {"p1c1": "1P1C", "p4c4": "4P4C", "p8c8": "8P8C"}


def fmt(v: float, digits: int = 2) -> str:
    if v >= 1000:
        return f"{v:,.0f}".replace(",", " ")
    if v >= 10:
        return f"{v:.1f}"
    return f"{v:,.{digits}f}".replace(",", " ")


def load(path: str) -> dict:
    with open(path, encoding="utf-8") as fh:
        raw = json.load(fh)
    result = {}
    for entry in raw:
        method = entry["benchmark"].rsplit(".", 1)[-1]
        impl = entry.get("params", {}).get("impl")
        if impl:
            result[(method, impl)] = entry
    return result


def primary(data, method, impl):
    return data[(method, impl)]["primaryMetric"]


def secondary(data, method, impl, suffix):
    entry = data[(method, impl)]
    for key, value in entry.get("secondaryMetrics", {}).items():
        if key.split(":")[-1] == suffix:
            return value.get("score", 0.0)
    return 0.0


def main():
    path = sys.argv[1] if len(sys.argv) > 1 else os.path.join(
        LAB_ROOT, "report", "raw", "results.json")
    data = load(path)

    print("### Пропускная способность JMH, группы производителей и потребителей\n")
    print("| impl | 1P1C | 4P4C | 8P8C | Аллокации на 4P4C |")
    print("|---|---:|---:|---:|---:|")
    for impl in IMPLS:
        cells = []
        for group in GROUPS:
            cells.append(f"{fmt(primary(data, group, impl)['score'] / 1e6)} млн/с")
        alloc = secondary(data, "p4c4", impl, "gc.alloc.rate.norm")
        print(f"| {impl.lower()} | " + " | ".join(cells) + f" | {fmt(alloc)} Б/оп |")

    print("\n### JMH SampleTime: пара offer + poll в одном потоке (батч 1024)\n")
    print("| impl | среднее | p50 | p99 | Аллокации | GC на прогон |")
    print("|---|---:|---:|---:|---:|---:|")
    for impl in IMPLS:
        metric = primary(data, "offerPoll", impl)
        p = metric.get("scorePercentiles", {})
        alloc = secondary(data, "offerPoll", impl, "gc.alloc.rate.norm")
        gc_count = secondary(data, "offerPoll", impl, "gc.count")
        print(f"| {impl.lower()} | {fmt(metric['score'])} нс "
              f"| {fmt(p.get('50.0', 0.0))} нс | {fmt(p.get('99.0', 0.0))} нс "
              f"| {fmt(alloc)} Б | {gc_count:.0f} |")

    print("\n### GC-профайлер JMH: группы\n")
    print("| impl | группа | Аллокации, Б/оп | GC, шт | GC, мс |")
    print("|---|---|---:|---:|---:|")
    for group in GROUPS:
        for impl in IMPLS:
            alloc = secondary(data, group, impl, "gc.alloc.rate.norm")
            gc_count = secondary(data, group, impl, "gc.count")
            gc_ms = secondary(data, group, impl, "gc.time")
            print(f"| {impl.lower()} | {GROUPS[group]} | {fmt(alloc)} "
                  f"| {gc_count:.0f} | {fmt(gc_ms, 1)} |")


if __name__ == "__main__":
    main()
