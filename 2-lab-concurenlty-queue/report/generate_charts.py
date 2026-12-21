#!/usr/bin/env python3
"""Строит SVG-графики отчёта из JMH JSON."""
from __future__ import annotations

import argparse
import json
import math
import os

SURFACE = "#fcfcfb"
INK = "#0b0b0b"
INK2 = "#52514e"
MUTED = "#8a8984"
GRID = "#e7e6e2"

IMPLS = ("LOCKED", "LINKED", "RING")
GROUPS = {"p1c1": "1P1C", "p4c4": "4P4C", "p8c8": "8P8C"}
COLORS = {
    "LOCKED": "#2a78d6",
    "LINKED": "#eb6834",
    "RING": "#1b9e77",
}
FONT = "Arial, Helvetica, sans-serif"


def esc(text: str) -> str:
    return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")


class Svg:
    def __init__(self, width: int, height: int, title: str, desc: str):
        self.width = width
        self.height = height
        self.parts: list[str] = []
        self.parts.append(
            f'<svg xmlns="http://www.w3.org/2000/svg" width="{width}" height="{height}" '
            f'viewBox="0 0 {width} {height}" role="img" font-family="{FONT}">'
        )
        self.parts.append(f"<title>{esc(title)}</title><desc>{esc(desc)}</desc>")
        self.parts.append(f'<rect width="{width}" height="{height}" fill="{SURFACE}"/>')

    def text(self, x, y, s, size=12, fill=INK, anchor="start", weight="400"):
        self.parts.append(
            f'<text x="{x:.1f}" y="{y:.1f}" font-size="{size}" fill="{fill}" '
            f'text-anchor="{anchor}" font-weight="{weight}">{esc(s)}</text>'
        )

    def line(self, x1, y1, x2, y2, stroke=GRID, width=1):
        self.parts.append(
            f'<line x1="{x1:.1f}" y1="{y1:.1f}" x2="{x2:.1f}" y2="{y2:.1f}" '
            f'stroke="{stroke}" stroke-width="{width}"/>'
        )

    def circle(self, cx, cy, r, fill, ring=True):
        stroke = f' stroke="{SURFACE}" stroke-width="2"' if ring else ""
        self.parts.append(
            f'<circle cx="{cx:.1f}" cy="{cy:.1f}" r="{r}" fill="{fill}"{stroke}/>'
        )

    def path(self, d, fill):
        self.parts.append(f'<path d="{d}" fill="{fill}"/>')

    def polyline(self, points, stroke, width=2):
        pts = " ".join(f"{x:.1f},{y:.1f}" for x, y in points)
        self.parts.append(
            f'<polyline points="{pts}" fill="none" stroke="{stroke}" '
            f'stroke-width="{width}" stroke-linejoin="round" stroke-linecap="round"/>'
        )

    def save(self, path):
        self.parts.append("</svg>")
        with open(path, "w", encoding="utf-8") as fh:
            fh.write("\n".join(self.parts) + "\n")


def bar_top(x: float, y_top: float, y_base: float, w: float, r: float = 4.0) -> str:
    if y_base - y_top < r:
        r = max(0.0, y_base - y_top)
    return (
        f"M{x:.1f},{y_base:.1f} L{x:.1f},{y_top + r:.1f} "
        f"Q{x:.1f},{y_top:.1f} {x + r:.1f},{y_top:.1f} "
        f"L{x + w - r:.1f},{y_top:.1f} Q{x + w:.1f},{y_top:.1f} {x + w:.1f},{y_top + r:.1f} "
        f"L{x + w:.1f},{y_base:.1f} Z"
    )


def legend(svg: Svg, x: float, y: float, series):
    for name, color, _ in series:
        svg.circle(x + 4, y - 4, 4, color, ring=False)
        svg.text(x + 13, y, name.lower(), size=12, fill=INK2)
        x += 22 + 7 * len(name)


def nice_ticks(vmax: float, count: int = 4) -> list[float]:
    if vmax <= 0:
        return [0.0]
    raw = vmax / count
    mag = 10 ** math.floor(math.log10(raw))
    step = 10 * mag
    for mult in (1, 2, 2.5, 5, 10):
        if mult * mag >= raw:
            step = mult * mag
            break
    ticks = []
    v = 0.0
    while v < vmax:
        ticks.append(round(v, 6))
        v += step
    ticks.append(round(v, 6))
    return ticks


def fmt_num(v: float) -> str:
    if v >= 1000:
        return f"{v:,.0f}".replace(",", " ")
    if v >= 100:
        return f"{v:.0f}"
    if v >= 10:
        return f"{v:.1f}"
    return f"{v:.2f}"


def fmt_tick(v: float) -> str:
    if abs(v) < 1e-12:
        return "0"
    if abs(v - round(v)) < 1e-9:
        return f"{int(round(v)):,}".replace(",", " ")
    return f"{v:g}"


def grouped_bar_chart(path, title, desc, categories, series, unit, fmt=fmt_num,
                      width=780, height=430, label_values=True, legend_x=None):
    left, right, top, bottom = 78, 30, 66, 62
    plot_w = width - left - right
    plot_h = height - top - bottom
    y_base = top + plot_h
    vmax = max(max(values) for _, _, values in series)
    ticks = nice_ticks(vmax * 1.08 if vmax > 0 else 1.0)
    top_value = ticks[-1]

    svg = Svg(width, height, title, desc)
    svg.text(left, 28, title, size=16, fill=INK, weight="600")
    svg.text(left, 46, desc, size=12, fill=MUTED)
    legend(svg, legend_x if legend_x is not None else width - right - 320, 28, series)

    def y_of(v):
        return y_base - (v / top_value) * plot_h if top_value else y_base

    for t in ticks:
        y = y_of(t)
        svg.line(left, y, left + plot_w, y, GRID, 1)
        svg.text(left - 10, y + 4, fmt_tick(t), size=11, fill=MUTED, anchor="end")

    n_cat = len(categories)
    slot = plot_w / n_cat
    n_series = len(series)
    bar_w = min(40.0, slot * 0.72 / n_series)
    gap = 3.0
    group_w = n_series * bar_w + (n_series - 1) * gap
    for ci, cat in enumerate(categories):
        cx = left + slot * (ci + 0.5)
        start = cx - group_w / 2
        for si, (_, color, values) in enumerate(series):
            v = values[ci]
            x = start + si * (bar_w + gap)
            y = y_of(v)
            if v > 0:
                svg.path(bar_top(x, y, y_base, bar_w), color)
            else:
                svg.line(x, y_base - 1, x + bar_w, y_base - 1, color, 3)
            if label_values:
                svg.text(x + bar_w / 2, y - 6, fmt(v), size=11, fill=INK2,
                         anchor="middle")
        svg.text(cx, y_base + 22, cat, size=12, fill=INK2, anchor="middle")

    svg.text(left + plot_w / 2, height - 18, unit, size=11, fill=MUTED, anchor="middle")
    svg.save(path)


def line_chart(path, title, desc, categories, series, unit, width=780, height=430):
    left, right, top, bottom = 78, 30, 66, 62
    plot_w = width - left - right
    plot_h = height - top - bottom
    y_base = top + plot_h
    vmax = max(max(values) for _, _, values in series)
    ticks = nice_ticks(vmax * 1.1)
    top_value = ticks[-1]

    svg = Svg(width, height, title, desc)
    svg.text(left, 28, title, size=16, fill=INK, weight="600")
    svg.text(left, 46, desc, size=12, fill=MUTED)
    legend(svg, width - right - 320, 28, series)

    def y_of(v):
        return y_base - (v / top_value) * plot_h if top_value else y_base

    for t in ticks:
        y = y_of(t)
        svg.line(left, y, left + plot_w, y, GRID, 1)
        svg.text(left - 10, y + 4, fmt_tick(t), size=11, fill=MUTED, anchor="end")

    n = len(categories)
    slot = plot_w / n
    xs = [left + slot * (i + 0.5) for i in range(n)]
    for _, color, values in series:
        pts = [(xs[i], y_of(v)) for i, v in enumerate(values)]
        svg.polyline(pts, color, 2)
        for (x, y), v in zip(pts, values):
            svg.circle(x, y, 4.5, color)
            svg.text(x, y - 10, fmt_num(v), size=10, fill=INK2, anchor="middle")
    for i, cat in enumerate(categories):
        svg.text(xs[i], y_base + 22, cat, size=12, fill=INK2, anchor="middle")

    svg.text(left + plot_w / 2, height - 18, unit, size=11, fill=MUTED, anchor="middle")
    svg.save(path)


def load_jmh(path: str) -> dict:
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
    for key, value in data[(method, impl)].get("secondaryMetrics", {}).items():
        if key.split(":")[-1] == suffix:
            return value.get("score", 0.0)
    return 0.0


def main():
    here = os.path.dirname(os.path.abspath(__file__))
    lab_root = os.path.dirname(here)
    ap = argparse.ArgumentParser()
    ap.add_argument("--input", default=os.path.join(lab_root, "report", "raw", "results.json"))
    ap.add_argument("--outdir", default=os.path.join(here, "charts"))
    args = ap.parse_args()

    data = load_jmh(args.input)
    os.makedirs(args.outdir, exist_ok=True)
    groups = list(GROUPS)
    group_labels = [GROUPS[g] for g in groups]

    throughput = [(impl, COLORS[impl],
                   [primary(data, g, impl)["score"] / 1e6 for g in groups])
                  for impl in IMPLS]
    grouped_bar_chart(
        os.path.join(args.outdir, "throughput.svg"),
        "Пропускная способность JMH: группы производителей и потребителей",
        "Суммарные успешные offer + poll; очередь предзаполнена 65 536 элементами.",
        group_labels, throughput,
        "млн операций в секунду (больше — лучше)")

    line_chart(
        os.path.join(args.outdir, "scaling.svg"),
        "Как меняется пропускная способность с числом потоков",
        "JMH-группы 1P1C, 4P4C и 8P8C; prefill 65 536.",
        group_labels, throughput,
        "млн операций в секунду (больше — лучше)")

    latency = []
    for impl in IMPLS:
        metric = primary(data, "offerPoll", impl)
        p = metric.get("scorePercentiles", {})
        latency.append((impl, COLORS[impl], [p.get("50.0", 0.0), p.get("99.0", 0.0)]))
    grouped_bar_chart(
        os.path.join(args.outdir, "latency.svg"),
        "JMH SampleTime: пара offer + poll в одном потоке",
        "Батч 1024 пары, перцентили пересчитаны JMH на одну пару.",
        ["p50", "p99"], latency,
        "нс на пару (меньше — лучше)",
        fmt=lambda v: f"{v:.1f}")

    alloc = []
    for impl in IMPLS:
        alloc.append((impl, COLORS[impl], [
            secondary(data, "p4c4", impl, "gc.alloc.rate.norm"),
            secondary(data, "offerPoll", impl, "gc.alloc.rate.norm"),
        ]))
    grouped_bar_chart(
        os.path.join(args.outdir, "alloc.svg"),
        "Аллокации по GC-профайлеру JMH",
        "Байт на операцию: группа 4P4C и одиночная пара offer + poll.",
        ["4P4C", "offer + poll"], alloc,
        "байт на операцию (меньше — лучше)",
        fmt=lambda v: "0" if v < 1 else f"{v:.1f}")

    print("charts written to", args.outdir)
    for name in sorted(os.listdir(args.outdir)):
        print(" -", name)


if __name__ == "__main__":
    main()
