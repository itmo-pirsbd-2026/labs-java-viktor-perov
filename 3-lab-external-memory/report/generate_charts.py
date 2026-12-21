#!/usr/bin/env python3
"""Строит SVG-графики отчёта из результатов стендов и JMH."""
from __future__ import annotations

import argparse
import json
import math
import os
import statistics

SURFACE = "#fcfcfb"
INK = "#0b0b0b"
INK2 = "#52514e"
MUTED = "#8a8984"
GRID = "#e7e6e2"
FONT = "Arial, Helvetica, sans-serif"

SORT_COLORS = {
    "naive": "#eb6834",
    "k2": "#2a78d6",
    "k64": "#1b9e77",
    "selection": "#7b52ab",
    "selection_big": "#b07acb",
    "k16_small": "#b8860b",
}
INDEX_COLORS = {
    "memory": "#2a78d6",
    "naive": "#eb6834",
    "4k": "#1b9e77",
    "16k": "#8fbf3f",
    "64k": "#b8860b",
    "256k": "#7b52ab",
}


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


def legend(svg: Svg, x: float, y: float, series, size=11):
    for name, color, _ in series:
        svg.circle(x + 4, y - 4, 4, color, ring=False)
        svg.text(x + 13, y, name, size=size, fill=INK2)
        x += 26 + 6.4 * len(name)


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
    if v >= 1:
        return f"{v:g}"
    return f"{v:.2g}"


def grouped_bar_chart(path, title, desc, categories, series, unit, fmt=fmt_num,
                      width=820, height=440, label_values=True, legend_x=None,
                      log_y=False):
    left, right, top, bottom = 82, 30, 74, 64
    plot_w = width - left - right
    plot_h = height - top - bottom
    y_base = top + plot_h
    values_all = [v for _, _, values in series for v in values]
    vmax = max(values_all) if values_all else 1.0
    positive = [v for v in values_all if v > 0]

    svg = Svg(width, height, title, desc)
    svg.text(left, 28, title, size=16, fill=INK, weight="600")
    svg.text(left, 46, desc, size=12, fill=MUTED)
    legend(svg, legend_x if legend_x is not None else left, 68, series)

    if log_y and positive:
        bottom_value = 10 ** math.floor(math.log10(min(positive)))
        top_value = vmax * 1.15
        if top_value <= bottom_value:
            top_value = bottom_value * 10
        span = math.log10(top_value) - math.log10(bottom_value)
        ticks = []
        tick = bottom_value
        while tick <= top_value * 1.001:
            ticks.append(tick)
            tick *= 10

        def y_of(v):
            if v <= 0:
                return y_base
            frac = (math.log10(v) - math.log10(bottom_value)) / span
            return y_base - max(0.0, min(1.0, frac)) * plot_h
    else:
        ticks = nice_ticks(vmax * 1.08 if vmax > 0 else 1.0)
        top_value = ticks[-1]

        def y_of(v):
            return y_base - (v / top_value) * plot_h if top_value else y_base

    for t in ticks:
        y = y_of(t)
        svg.line(left, y, left + plot_w, y, GRID, 1)
        svg.text(left - 10, y + 4, fmt_tick(t), size=11, fill=MUTED, anchor="end")

    n_cat = len(categories)
    slot = plot_w / n_cat
    n_series = len(series)
    bar_w = min(46.0, slot * 0.74 / n_series)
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
                svg.text(x + bar_w / 2, y - 7, fmt(v), size=10, fill=INK2,
                         anchor="middle")
        svg.text(cx, y_base + 24, cat, size=12, fill=INK2, anchor="middle")

    svg.text(left + plot_w / 2, height - 18, unit, size=11, fill=MUTED, anchor="middle")
    svg.save(path)


def line_chart(path, title, desc, categories, series, unit, width=820, height=440,
               fmt=fmt_num):
    left, right, top, bottom = 82, 30, 74, 64
    plot_w = width - left - right
    plot_h = height - top - bottom
    y_base = top + plot_h
    vmax = max(max(values) for _, _, values in series)
    ticks = nice_ticks(vmax * 1.1)
    top_value = ticks[-1]

    svg = Svg(width, height, title, desc)
    svg.text(left, 28, title, size=16, fill=INK, weight="600")
    svg.text(left, 46, desc, size=12, fill=MUTED)
    legend(svg, left, 68, series)

    def y_of(v):
        return y_base - (v / top_value) * plot_h if top_value else y_base

    for t in ticks:
        y = y_of(t)
        svg.line(left, y, left + plot_w, y, GRID, 1)
        svg.text(left - 10, y + 4, fmt_tick(t), size=11, fill=MUTED, anchor="end")

    n = len(categories)
    slot = plot_w / n
    xs = [left + slot * (i + 0.5) for i in range(n)]
    for name, color, values in series:
        pts = [(xs[i], y_of(v)) for i, v in enumerate(values)]
        svg.polyline(pts, color, 2)
        for (x, y), v in zip(pts, values):
            svg.circle(x, y, 4.5, color)
            svg.text(x, y - 10, fmt(v), size=10, fill=INK2, anchor="middle")
    for i, cat in enumerate(categories):
        svg.text(xs[i], y_base + 24, cat, size=12, fill=INK2, anchor="middle")

    svg.text(left + plot_w / 2, height - 18, unit, size=11, fill=MUTED, anchor="middle")
    svg.save(path)


def parse_tokens(line: str) -> dict:
    row: dict[str, str] = {}
    for token in line.split()[1:]:
        key, _, value = token.partition("=")
        row[key] = value
    return row


def parse_sort(path: str) -> list[dict]:
    rows: list[dict] = []
    current: dict = {}
    if not os.path.exists(path):
        return rows
    with open(path, encoding="utf-8") as fh:
        for line in fh:
            line = line.strip()
            if line.startswith("### sort "):
                current = parse_tokens(line)
            elif line.startswith("RESULT ") and current:
                parsed = parse_tokens(line)
                if parsed.get("phase") != "measured":
                    continue
                # Поля RESULT точнее заголовка: memory_mb, fanin, strategy.
                row = dict(current)
                row.update(parsed)
                rows.append(row)
    return rows


def parse_index(path: str) -> list[dict]:
    rows: list[dict] = []
    current: dict = {}
    if not os.path.exists(path):
        return rows
    with open(path, encoding="utf-8") as fh:
        for line in fh:
            line = line.strip()
            if line.startswith("### index "):
                current = parse_tokens(line)
            elif line.startswith("RESULT ") and current:
                row = dict(current)
                row.update(parse_tokens(line))
                rows.append(row)
    return rows


def median(rows: list[dict], key: str) -> float:
    return statistics.median(float(row[key]) for row in rows)


def sort_group(rows, records, impl, fanin, strategy="in_memory_sort", memory=None):
    selected = [r for r in rows
                if int(r["records"]) == records
                and r.get("impl") == impl
                and int(r.get("fanin", -1)) == fanin
                and r.get("strategy") == strategy
                and (memory is None or abs(float(r["memory_mb"]) - memory) < 0.01)]
    return selected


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
    result = {}
    for entry in raw:
        impl = entry.get("params", {}).get("impl")
        if impl:
            result[impl] = entry["primaryMetric"]["score"]
    return result


def main():
    here = os.path.dirname(os.path.abspath(__file__))
    root = os.path.dirname(here)
    ap = argparse.ArgumentParser()
    ap.add_argument("--sort", default=os.path.join(root, "report/raw/sort-results.txt"))
    ap.add_argument("--index", default=os.path.join(root, "report/raw/index-results.txt"))
    ap.add_argument("--jmh", default=os.path.join(root, "report/raw/jmh-results.json"))
    ap.add_argument("--outdir", default=os.path.join(here, "charts"))
    args = ap.parse_args()

    sort_rows = parse_sort(args.sort)
    index_rows = parse_index(args.index)
    jmh = load_jmh(args.jmh)
    os.makedirs(args.outdir, exist_ok=True)

    m64 = 4_000_000
    m256 = 16_000_000
    m1g = 64_000_000

    # 1. Время сортировки 64 МБ по конфигурациям.
    configs = [
        ("naive", "naive", 64, "in_memory_sort", 8.0),
        ("k=2", "optimized", 2, "in_memory_sort", 8.0),
        ("k=64", "optimized", 64, "in_memory_sort", 8.0),
        ("k=16, 1 МБ", "optimized", 16, "in_memory_sort", 1.0),
        ("k=64, 1 МБ", "optimized", 64, "in_memory_sort", 1.0),
        ("selection 8 МБ", "optimized", 64, "replacement_selection", 8.0),
        ("selection 12 МБ", "optimized", 64, "replacement_selection", 12.0),
    ]
    values = [sort_value(sort_rows, m64, impl, fanin, "elapsed_ms", strategy, memory)
              for _, impl, fanin, strategy, memory in configs]
    grouped_bar_chart(
        os.path.join(args.outdir, "sort-time-64mb.svg"),
        "Время внешней сортировки 64 МБ",
        "4 млн записей по 16 байт; медиана трёх прогонов после прогрева.",
        [label for label, *_ in configs],
        [("время", SORT_COLORS["k64"], values)],
        "мс (меньше — лучше)", fmt=lambda v: f"{v:.0f}")

    # 2. Масштабирование по объёму данных.
    sizes = [("64 МБ", m64, 8.0), ("256 МБ", m256, 32.0), ("1 ГБ", m1g, 64.0)]
    series = [
        ("naive", SORT_COLORS["naive"],
         [sort_value(sort_rows, records, "naive", 64, "elapsed_ms", memory=memory)
          for _, records, memory in sizes]),
        ("k=2", SORT_COLORS["k2"],
         [sort_value(sort_rows, records, "optimized", 2, "elapsed_ms", memory=memory)
          for _, records, memory in sizes]),
        ("k=64", SORT_COLORS["k64"],
         [sort_value(sort_rows, records, "optimized", 64, "elapsed_ms", memory=memory)
          for _, records, memory in sizes]),
    ]
    line_chart(
        os.path.join(args.outdir, "sort-scaling.svg"),
        "Как растёт время сортировки с объёмом",
        "Бюджет памяти растёт вместе с файлом: 8, 32 и 64 МБ.",
        [label for label, *_ in sizes], series,
        "мс (меньше — лучше)")

    # 3. Логический ввод-вывод: сколько байт прочитано и записано.
    io_series = []
    for label, impl, fanin, color in [
        ("naive", "naive", 64, SORT_COLORS["naive"]),
        ("k=2", "optimized", 2, SORT_COLORS["k2"]),
        ("k=64", "optimized", 64, SORT_COLORS["k64"]),
    ]:
        io_series.append((label, color, [
            sort_value(sort_rows, records, impl, fanin, "read_mb", memory=memory)
            + sort_value(sort_rows, records, impl, fanin, "write_mb", memory=memory)
            for _, records, memory in sizes[:2]
        ]))
    grouped_bar_chart(
        os.path.join(args.outdir, "sort-io.svg"),
        "Сколько байт прошло через файлы",
        "Сумма чтения и записи, включая временные серии; по данным 64 и 256 МБ.",
        [label for label, *_ in sizes[:2]], io_series,
        "МБ (меньше — лучше)", fmt=lambda v: f"{v:.0f}")

    # 4. Серии и проходы слияния.
    run_configs = [
        ("naive", "naive", 64, "in_memory_sort"),
        ("k=2", "optimized", 2, "in_memory_sort"),
        ("k=64", "optimized", 64, "in_memory_sort"),
        ("selection", "optimized", 64, "replacement_selection"),
    ]
    grouped_bar_chart(
        os.path.join(args.outdir, "runs-passes.svg"),
        "Серии и проходы слияния на 256 МБ",
        "Число начальных серий и проходов k-путевого слияния при бюджете 32 МБ.",
        [label for label, *_ in run_configs],
        [
            ("серии", "#2a78d6",
             [sort_value(sort_rows, m256, impl, fanin, "runs", strategy)
              for _, impl, fanin, strategy in run_configs]),
            ("проходы", "#eb6834",
             [sort_value(sort_rows, m256, impl, fanin, "passes", strategy)
              for _, impl, fanin, strategy in run_configs]),
        ],
        "штук (меньше — лучше)", fmt=lambda v: f"{v:.0f}")

    # 5. Replacement selection: при равной памяти и при равном буфере записей.
    grouped_bar_chart(
        os.path.join(args.outdir, "selection.svg"),
        "Replacement selection против обычных серий",
        "Серии на 64 и 256 МБ; последняя колонка даёт selection +50% памяти, "
        "то есть столько же записей в буфере, сколько у обычной сортировки.",
        ["64 МБ", "256 МБ"],
        [
            ("сортировка", SORT_COLORS["k64"], [
                sort_value(sort_rows, m64, "optimized", 64, "runs", memory=8.0),
                sort_value(sort_rows, m256, "optimized", 64, "runs", memory=32.0),
            ]),
            ("selection", SORT_COLORS["selection"], [
                sort_value(sort_rows, m64, "optimized", 64, "runs",
                           "replacement_selection", 8.0),
                sort_value(sort_rows, m256, "optimized", 64, "runs",
                           "replacement_selection", 32.0),
            ]),
            ("selection +50% памяти", SORT_COLORS["selection_big"], [
                sort_value(sort_rows, m64, "optimized", 64, "runs",
                           "replacement_selection", 12.0),
                sort_value(sort_rows, m256, "optimized", 64, "runs",
                           "replacement_selection", 48.0),
            ]),
        ],
        "начальных серий (меньше — лучше)", fmt=lambda v: f"{v:.0f}")

    # 6. Латентность поиска: логарифмическая шкала.
    index_series = [
        ("в памяти", INDEX_COLORS["memory"], [
            index_value(index_rows, "4m", "memory", 64, "ns_per_op"),
            index_value(index_rows, "16m", "memory", 64, "ns_per_op"),
        ]),
        ("бинарный по файлу", INDEX_COLORS["naive"], [
            index_value(index_rows, "4m", "naive", 64, "ns_per_op"),
            index_value(index_rows, "16m", "naive", 64, "ns_per_op"),
        ]),
        ("блок 4 КБ", INDEX_COLORS["4k"], [
            index_value(index_rows, "4m", "index", 4, "ns_per_op"),
            index_value(index_rows, "16m", "index", 4, "ns_per_op"),
        ]),
        ("блок 16 КБ", INDEX_COLORS["16k"], [
            index_value(index_rows, "4m", "index", 16, "ns_per_op"),
            index_value(index_rows, "16m", "index", 16, "ns_per_op"),
        ]),
        ("блок 64 КБ", INDEX_COLORS["64k"], [
            index_value(index_rows, "4m", "index", 64, "ns_per_op"),
            index_value(index_rows, "16m", "index", 64, "ns_per_op"),
        ]),
        ("блок 256 КБ", INDEX_COLORS["256k"], [
            index_value(index_rows, "4m", "index", 256, "ns_per_op"),
            index_value(index_rows, "16m", "index", 256, "ns_per_op"),
        ]),
    ]
    grouped_bar_chart(
        os.path.join(args.outdir, "index-latency.svg"),
        "Латентность поиска по ключу",
        "Одна и та же сортированная таблица 64 и 256 МБ; 200 тыс. запросов, "
        "половина промахов. Логарифмическая шкала.",
        ["64 МБ", "256 МБ"], index_series, "нс на запрос (меньше — лучше)",
        fmt=lambda v: f"{v:.2f}" if v < 10 else f"{v:.0f}", log_y=True,
        height=470)

    # 7. Размер блока: компромисс между числом записей индекса и чтением.
    blocks = [("4 КБ", 4), ("16 КБ", 16), ("64 КБ", 64), ("256 КБ", 256)]
    line_chart(
        os.path.join(args.outdir, "index-block-size.svg"),
        "Размер блока индекса: латентность",
        "Одно чтение блока на запрос; с ростом блока растёт объём копирования.",
        [label for label, _ in blocks],
        [
            ("64 МБ", INDEX_COLORS["4k"],
             [index_value(index_rows, "4m", "index", kb, "ns_per_op")
              for _, kb in blocks]),
            ("256 МБ", INDEX_COLORS["64k"],
             [index_value(index_rows, "16m", "index", kb, "ns_per_op")
              for _, kb in blocks]),
        ],
        "нс на запрос (меньше — лучше)",
        fmt=lambda v: f"{v:.2f}" if v < 10 else f"{v:.0f}")

    # 8. Сколько обращений к файлу нужно на запрос.
    grouped_bar_chart(
        os.path.join(args.outdir, "index-reads.svg"),
        "Обращений к файлу на один запрос",
        "Бинарный поиск делает log2(N) позиционных чтений, индекс блоков — одно.",
        ["64 МБ", "256 МБ"],
        [
            ("бинарный по файлу", INDEX_COLORS["naive"], [
                index_value(index_rows, "4m", "naive", 64, "reads_per_op"),
                index_value(index_rows, "16m", "naive", 64, "reads_per_op"),
            ]),
            ("блок 4 КБ", INDEX_COLORS["4k"], [
                index_value(index_rows, "4m", "index", 4, "reads_per_op"),
                index_value(index_rows, "16m", "index", 4, "reads_per_op"),
            ]),
            ("блок 64 КБ", INDEX_COLORS["64k"], [
                index_value(index_rows, "4m", "index", 64, "reads_per_op"),
                index_value(index_rows, "16m", "index", 64, "reads_per_op"),
            ]),
        ],
        "чтений на запрос (меньше — лучше)", log_y=True, height=400)

    # 9. JMH: независимая проверка на 1 млн записей.
    if jmh:
        labels = ["в памяти", "бинарный по файлу", "блок 4 КБ"]
        keys = ["MEMORY", "NAIVE", "INDEX"]
        grouped_bar_chart(
            os.path.join(args.outdir, "jmh-search.svg"),
            "JMH: поиск по ключу, 1 млн записей",
            "Среднее время одной операции, 2 прогрева и 3 замера по секунде.",
            labels,
            [("JMH", "#2a78d6", [jmh.get(key, 0.0) for key in keys])],
            "мкс на запрос (меньше — лучше)",
            fmt=lambda v: f"{v:.3f}" if v < 1 else f"{v:.2f}",
            height=400)

    print("charts written to", args.outdir)
    for name in sorted(os.listdir(args.outdir)):
        print(" -", name)


if __name__ == "__main__":
    main()
