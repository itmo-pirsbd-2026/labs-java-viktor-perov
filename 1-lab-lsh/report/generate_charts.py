#!/usr/bin/env python3
"""Строит SVG-графики отчёта из JMH JSON и нагрузочных результатов."""
from __future__ import annotations

import argparse
import json
import math
import os

# Палитра проверена на различимость и контраст (light surface #fcfcfb).
SURFACE = "#fcfcfb"
INK = "#0b0b0b"
INK2 = "#52514e"
MUTED = "#8a8984"
GRID = "#e7e6e2"
BASELINE = "#2a78d6"   # синий
OPTIMIZED = "#eb6834"  # оранжевый

FONT = "Arial, Helvetica, sans-serif"


def esc(text: str) -> str:
    return (text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;"))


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
    """Скругляет только верхний конец столбца."""
    if y_base - y_top < r:
        r = max(0.0, y_base - y_top)
    return (
        f"M{x:.1f},{y_base:.1f} L{x:.1f},{y_top + r:.1f} "
        f"Q{x:.1f},{y_top:.1f} {x + r:.1f},{y_top:.1f} "
        f"L{x + w - r:.1f},{y_top:.1f} Q{x + w:.1f},{y_top:.1f} {x + w:.1f},{y_top + r:.1f} "
        f"L{x + w:.1f},{y_base:.1f} Z"
    )


def bar_right(x_left: float, y_top: float, w: float, h: float, r: float = 4.0) -> str:
    """Скругляет только правый конец горизонтального столбца."""
    if w < r:
        r = max(0.0, w)
    return (
        f"M{x_left:.1f},{y_top:.1f} L{x_left + w - r:.1f},{y_top:.1f} "
        f"Q{x_left + w:.1f},{y_top:.1f} {x_left + w:.1f},{y_top + r:.1f} "
        f"L{x_left + w:.1f},{y_top + h - r:.1f} Q{x_left + w:.1f},{y_top + h:.1f} "
        f"{x_left + w - r:.1f},{y_top + h:.1f} L{x_left:.1f},{y_top + h:.1f} Z"
    )


def legend(svg: Svg, x: float, y: float, items: list[tuple[str, str]]):
    for label, color in items:
        svg.circle(x + 4, y - 4, 4, color, ring=False)
        svg.text(x + 13, y, label, size=12, fill=INK2)
        x += 22 + 7 * len(label)


def nice_ticks(vmax: float, count: int = 4) -> list[float]:
    if vmax <= 0:
        return [0.0]
    raw = vmax / count
    mag = 10 ** math.floor(math.log10(raw))
    for mult in (1, 2, 2.5, 5, 10):
        step = mult * mag
        if step >= raw:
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
    if v >= 1:
        return f"{v:.1f}"
    return f"{v:.2f}"


def fmt_tick(v: float) -> str:
    if abs(v) < 1e-12:
        return "0"
    if abs(v - round(v)) < 1e-9:
        return f"{int(round(v)):,}".replace(",", " ")
    return f"{v:g}"


def grouped_bar_chart(path, title, desc, categories, values, unit, fmt=fmt_num,
                      y_label=None, width=760, height=420, label_values=False):
    """Значения по сериям и категориям в единицах графика."""
    left, right, top, bottom = 72, 28, 66, 62
    plot_w = width - left - right
    plot_h = height - top - bottom
    y_base = top + plot_h
    vmax = max(max(v) for v in values)
    ticks = nice_ticks(vmax * 1.08)
    top_value = ticks[-1]

    svg = Svg(width, height, title, desc)
    svg.text(left, 28, title, size=16, fill=INK, weight="600")
    if y_label:
        svg.text(left, 46, y_label, size=12, fill=MUTED)
    legend(svg, width - right - 210, 28,
           [("baseline", BASELINE), ("optimized", OPTIMIZED)])

    def y_of(v):
        return y_base - (v / top_value) * plot_h if top_value else y_base

    for t in ticks:
        y = y_of(t)
        svg.line(left, y, left + plot_w, y, GRID, 1)
        svg.text(left - 10, y + 4, fmt_tick(t), size=11, fill=MUTED, anchor="end")

    n_cat = len(categories)
    slot = plot_w / n_cat
    bar_w = min(46.0, slot * 0.28)
    gap = 2.0
    group_w = 2 * bar_w + gap
    for ci, cat in enumerate(categories):
        cx = left + slot * (ci + 0.5)
        start = cx - group_w / 2
        for si, series_vals in enumerate(values):
            v = series_vals[ci]
            x = start + si * (bar_w + gap)
            y = y_of(v)
            color = BASELINE if si == 0 else OPTIMIZED
            if v > 0:
                svg.path(bar_top(x, y, y_base, bar_w), color)
            else:
                # Нулевое значение не видно; отмечаем его чертой у оси.
                svg.line(x, y_base - 1, x + bar_w, y_base - 1, color, 3)
            if label_values:
                svg.text(x + bar_w / 2, y - 6, fmt(v), size=11, fill=INK2,
                         anchor="middle")
        svg.text(cx, y_base + 22, cat, size=12, fill=INK2, anchor="middle")

    svg.text(left + plot_w / 2, height - 18, unit, size=11, fill=MUTED, anchor="middle")
    svg.save(path)


def speedup_chart(path, rows):
    """Строки (подпись, baseline, optimized) для горизонтальных полос."""
    width, height = 760, 300
    left, right, top, bottom = 210, 74, 66, 34
    plot_w = width - left - right
    plot_h = height - top - bottom
    svg = Svg(width, height, "Ускорение оптимизированной версии",
              "Во сколько раз оптимизированный индекс быстрее базового.")
    svg.text(left - 190, 28, "Ускорение оптимизированной версии", size=16,
             fill=INK, weight="600")
    svg.text(left - 190, 46, "отношение «базовая / оптимизированная», больше — лучше",
             size=12, fill=MUTED)

    speedups = [b / o for _, b, o in rows]
    vmax = max(speedups)
    ticks = nice_ticks(vmax * 1.12, 5)
    top_value = ticks[-1]
    row_h = plot_h / len(rows)

    for t in ticks:
        x = left + (t / top_value) * plot_w
        svg.line(x, top - 4, x, top + plot_h, GRID, 1)
        tick_label = "0" if t == 0 else f"×{fmt_tick(t)}"
        svg.text(x, top + plot_h + 18, tick_label, size=11, fill=MUTED,
                 anchor="middle")

    for i, ((label, b, o), sp) in enumerate(zip(rows, speedups)):
        cy = top + row_h * (i + 0.5)
        h = min(26.0, row_h * 0.5)
        svg.text(left - 14, cy + 4, label, size=12, fill=INK2, anchor="end")
        w = (sp / top_value) * plot_w
        svg.path(bar_right(left, cy - h / 2, w, h), BASELINE)
        svg.text(left + w + 10, cy + 4, f"×{fmt_num(sp)}", size=13, fill=INK,
                 weight="600")
    svg.save(path)


def log_dot_plot(path, title, desc, categories, series, unit, width=760, height=420,
                 x_offsets=(-8, 8), y_label=None, endpoint_labels=False):
    """Серии (имя, цвет, значения); логарифмическая ось Y."""
    left, right, top, bottom = 78, 96, 66, 62
    plot_w = width - left - right
    plot_h = height - top - bottom
    y_base = top + plot_h
    all_vals = [v for _, _, vals in series for v in vals if v > 0]
    vmin = min(all_vals)
    vmax = max(all_vals)
    lo = 10 ** math.floor(math.log10(vmin / 1.15))
    hi = 10 ** math.ceil(math.log10(vmax * 1.15))
    if hi == lo:
        hi = lo * 10

    svg = Svg(width, height, title, desc)
    svg.text(left, 28, title, size=16, fill=INK, weight="600")
    if y_label:
        svg.text(left, 46, y_label, size=12, fill=MUTED)
    legend(svg, width - right - 230, 50, [(name, color) for name, color, _ in series])

    def y_of(v):
        frac = (math.log10(v) - math.log10(lo)) / (math.log10(hi) - math.log10(lo))
        return y_base - frac * plot_h

    exponent = math.floor(math.log10(lo))
    while 10 ** exponent <= hi * 1.0001:
        v = 10 ** exponent
        y = y_of(v)
        svg.line(left, y, left + plot_w, y, GRID, 1)
        svg.text(left - 10, y + 4, fmt_tick(v), size=11, fill=MUTED, anchor="end")
        exponent += 1

    n = len(categories)
    slot = plot_w / n
    xs = [left + slot * (i + 0.5) for i in range(n)]
    for si, (name, color, vals) in enumerate(series):
        pts = [(xs[i] + x_offsets[si], y_of(v)) for i, v in enumerate(vals)]
        svg.polyline(pts, color, 2)
        for (x, y), v in zip(pts, vals):
            svg.circle(x, y, 4.5, color)
        if endpoint_labels:
            x, y = pts[-1]
            svg.text(x + 12, y + 4, fmt_num(vals[-1]), size=11, fill=INK2)
    for i, cat in enumerate(categories):
        svg.text(xs[i], y_base + 22, cat, size=12, fill=INK2, anchor="middle")
    svg.text(left + plot_w / 2, height - 18, unit, size=11, fill=MUTED, anchor="middle")
    svg.save(path)


def heatmap_chart(path, title, desc, row_labels, col_labels, values,
                  width=760, height=440):
    """Тепловая карта; цвет — логарифм значения."""
    left, right, top, bottom = 118, 30, 96, 96
    plot_w = width - left - right
    plot_h = height - top - bottom
    nrows, ncols = len(values), len(values[0])
    cw, ch = plot_w / ncols, plot_h / nrows
    flat = [v for row in values for v in row]
    vmin, vmax = min(flat), max(flat)

    def t_of(v):
        if vmax == vmin:
            return 0.5
        return (math.log10(v) - math.log10(vmin)) / (
            math.log10(vmax) - math.log10(vmin))

    ramp = ["#cde2fb", "#86b6ef", "#3987e5", "#1c5cab", "#0d366b"]
    svg = Svg(width, height, title, desc)
    svg.text(left, 28, title, size=16, fill=INK, weight="600")
    svg.text(left, 46, desc, size=12, fill=MUTED)

    for ci, col in enumerate(col_labels):
        svg.text(left + cw * (ci + 0.5), top - 12, col, size=12,
                 fill=INK2, anchor="middle")
    svg.text(left + plot_w / 2, top - 34, "число гиперплоскостей k", size=11,
             fill=MUTED, anchor="middle")

    for ri, row in enumerate(row_labels):
        svg.text(left - 12, top + ch * (ri + 0.5) + 4, row, size=12,
                 fill=INK2, anchor="end")
        for ci in range(ncols):
            v = values[ri][ci]
            t = t_of(v)
            idx = min(len(ramp) - 1, int(t * len(ramp)))
            x = left + cw * ci
            y = top + ch * ri
            svg.parts.append(
                f'<rect x="{x + 1:.1f}" y="{y + 1:.1f}" width="{cw - 2:.1f}" '
                f'height="{ch - 2:.1f}" rx="4" fill="{ramp[idx]}"/>')
            ink = SURFACE if idx >= 3 else INK
            svg.text(x + cw / 2, y + ch / 2 + 5, "×" + fmt_num(v), size=14,
                     fill=ink, anchor="middle", weight="600")

    # Подпись оси Y и легенда шкалы.
    svg.parts.append(
        f'<text x="22" y="{top + plot_h / 2:.1f}" font-size="11" fill="{MUTED}" '
        f'text-anchor="middle" transform="rotate(-90 22 {top + plot_h / 2:.1f})">'
        f'размер датасета N</text>')

    lx, ly = left, height - 40
    svg.text(lx, ly + 9, "ускорение:", size=11, fill=INK2)
    lx += 70
    for i, color in enumerate(ramp):
        svg.parts.append(
            f'<rect x="{lx + i * 26:.1f}" y="{ly:.1f}" width="24" height="12" '
            f'rx="2" fill="{color}"/>')
    svg.text(lx + 5 * 26 + 8, ly + 10,
             f"×{fmt_num(vmin)} … ×{fmt_num(vmax)}", size=11, fill=INK2)
    svg.save(path)


def parse_load_results(path):
    """Разбирает строки RESULT key=value от LoadTest."""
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


def fmt_rate(v: float) -> str:
    """Форматирует малые значения: 1.2, 5.2, 143, 879."""
    if v >= 100:
        return f"{v:.0f}"
    if v >= 10:
        return f"{v:.1f}"
    return f"{v:.2f}"


def main():
    here = os.path.dirname(os.path.abspath(__file__))
    lab_root = os.path.dirname(here)
    default_input = os.path.join(lab_root, "build", "results", "jmh", "results.json")
    ap = argparse.ArgumentParser()
    ap.add_argument("--input", default=default_input)
    ap.add_argument("--outdir", default=os.path.join(here, "charts"))
    ap.add_argument("--load", default=os.path.join(here, "raw", "load-tests.txt"))
    args = ap.parse_args()

    with open(args.input, encoding="utf-8") as fh:
        raw = json.load(fh)

    results = {}
    for entry in raw:
        method = entry["benchmark"].rsplit(".", 1)[-1]
        cls = entry["benchmark"].rsplit(".", 2)[-2]
        params = entry.get("params", {})
        key = (cls, method, params.get("impl"), params.get("k"),
               params.get("datasetSize"))
        results[key] = entry

    def score(cls, method, impl, k="12", size="50000"):
        e = results[(cls, method, impl, k, size)]
        return e["primaryMetric"]["score"]

    def alloc(cls, method, impl, k="12", size="50000"):
        e = results[(cls, method, impl, k, size)]
        metrics = e.get("secondaryMetrics", {})
        for key in ("gc.alloc.rate.norm", "·gc.alloc.rate.norm"):
            if key in metrics:
                return metrics[key].get("score", 0.0)
        return 0.0

    os.makedirs(args.outdir, exist_ok=True)
    k_values = ["4", "8", "12", "16", "20", "24", "32"]
    ks = [f"k={k}" for k in k_values]

    # 1. Ускорение при k=12, 50k.
    rows = []
    for label, method, scale in [
        ("Построение индекса", "buildIndex", 1e6),
        ("Поиск, 1 поток", "findDuplicatesSingleThread", 1.0),
        ("Поиск, 4 потока", "findDuplicatesFourThreads", 1.0),
    ]:
        b = score("LshBenchmark", method, "BASELINE") / scale
        o = score("LshBenchmark", method, "OPTIMIZED") / scale
        rows.append((label, b, o))
    speedup_chart(os.path.join(args.outdir, "speedup.svg"), rows)

    # 2. Время построения от k.
    grouped_bar_chart(
        os.path.join(args.outdir, "build-vs-k.svg"),
        "Построение индекса: 50 000 векторов",
        "Время построения индекса в зависимости от числа гиперплоскостей k.",
        ks,
        [
            [score("LshBenchmark", "buildIndex", "BASELINE", k) / 1e6 for k in k_values],
            [score("LshBenchmark", "buildIndex", "OPTIMIZED", k) / 1e6 for k in k_values],
        ],
        "мс на построение индекса (меньше — лучше)",
        fmt=lambda v: "0" if v == 0 else f"{v:.2f}",
    )

    # 3. Латентность поиска от k (лог. шкала).
    log_dot_plot(
        os.path.join(args.outdir, "query-vs-k.svg"),
        "Поиск в одном потоке: 50 000 векторов",
        "Среднее время одного запроса findDuplicates; логарифмическая шкала.",
        ks,
        [
            ("baseline", BASELINE,
             [score("LshBenchmark", "findDuplicatesSingleThread", "BASELINE", k)
              for k in k_values]),
            ("optimized", OPTIMIZED,
             [score("LshBenchmark", "findDuplicatesSingleThread", "OPTIMIZED", k)
              for k in k_values]),
        ],
        "нс на запрос (логарифмическая шкала, меньше — лучше)",
        endpoint_labels=True,
    )

    # 4. Масштабирование по размеру датасета.
    sizes = ["10000", "50000", "200000"]
    size_labels = ["10 000", "50 000", "200 000"]
    log_dot_plot(
        os.path.join(args.outdir, "scaling-query.svg"),
        "Масштабирование по размеру данных (k=12, один поток)",
        "Время запроса при росте датасета; бакеты растут пропорционально N.",
        size_labels,
        [
            ("baseline", BASELINE,
             [score("DatasetScalingBenchmark", "findDuplicatesSingleThread", "BASELINE",
                    "12", s) for s in sizes]),
            ("optimized", OPTIMIZED,
             [score("DatasetScalingBenchmark", "findDuplicatesSingleThread", "OPTIMIZED",
                    "12", s) for s in sizes]),
        ],
        "нс на запрос (логарифмическая шкала, меньше — лучше)",
        endpoint_labels=True,
    )

    # 4b. Тепловая карта ускорения k × N.
    grid_ks = ["8", "16", "20", "32"]
    grid_sizes = ["10000", "50000", "200000"]
    grid_rows = ["10 000", "50 000", "200 000"]
    grid_speedups = []
    for size in grid_sizes:
        row = []
        for k in grid_ks:
            b = score("GridBenchmark", "findDuplicatesSingleThread", "BASELINE", k, size)
            o = score("GridBenchmark", "findDuplicatesSingleThread", "OPTIMIZED", k, size)
            row.append(b / o)
        grid_speedups.append(row)
    heatmap_chart(
        os.path.join(args.outdir, "speedup-grid.svg"),
        "Ускорение поиска: k × N",
        "Отношение baseline / optimized; цвет — логарифмическая шкала.",
        grid_rows, [f"k={k}" for k in grid_ks], grid_speedups,
    )

    # 5. Аллокации на запрос.
    alloc_base = alloc("LshBenchmark", "findDuplicatesSingleThread", "BASELINE") / 1024.0
    alloc_opt = alloc("LshBenchmark", "findDuplicatesSingleThread", "OPTIMIZED") / 1024.0
    grouped_bar_chart(
        os.path.join(args.outdir, "alloc-query.svg"),
        "Аллокации на один запрос (k=12, 50 000 векторов)",
        "Нормализованный объём аллокаций на операцию поиска.",
        ["findDuplicates"],
        [[alloc_base], [alloc_opt]],
        "КБ на запрос (меньше — лучше)",
        fmt=lambda v: "0" if v == 0 else f"{v:.1f}",
        label_values=True,
    )

    # 6. Пропускная способность JMH.
    def throughput(method, impl):
        entry = results[("ThroughputBenchmark", method, impl, "12", "50000")]
        return entry["primaryMetric"]["score"]

    grouped_bar_chart(
        os.path.join(args.outdir, "throughput.svg"),
        "Пропускная способность: 50 000 векторов, k=12",
        "Сколько запросов в секунду обслуживает индекс в режиме чтения.",
        ["1 поток", "8 потоков"],
        [
            [throughput("querySingleThread", "BASELINE") / 1e6,
             throughput("queryEightThreads", "BASELINE") / 1e6],
            [throughput("querySingleThread", "OPTIMIZED") / 1e6,
             throughput("queryEightThreads", "OPTIMIZED") / 1e6],
        ],
        "млн запросов в секунду (больше — лучше)",
        fmt=fmt_rate,
        label_values=True,
    )

    # 7. Ресурсы под нагрузкой.
    load_rows = parse_load_results(args.load)
    read_rows = [r for r in load_rows
                 if r.get("mode") == "read" and r.get("k") == "12"
                 and r.get("dataset") == "200000"]
    if read_rows:
        thread_labels = ["1", "4", "8"]

        def load_value(impl, threads, field, scale=1.0):
            for row in read_rows:
                if row.get("impl") == impl and row.get("threads") == threads:
                    return float(row[field]) / scale
            return 0.0

        def load_series(field, scale=1.0):
            return [
                [load_value("BASELINE", t, field, scale) for t in thread_labels],
                [load_value("OPTIMIZED", t, field, scale) for t in thread_labels],
            ]

        grouped_bar_chart(
            os.path.join(args.outdir, "load-qps.svg"),
            "Нагрузка: запросов в секунду, k=12, 200 000 векторов",
            "Пропускная способность под нагрузкой в режиме чтения.",
            [f"{t} поток" for t in thread_labels],
            load_series("qps", 1e6),
            "млн запросов в секунду (больше — лучше)",
            fmt=fmt_rate,
            label_values=True,
        )

        grouped_bar_chart(
            os.path.join(args.outdir, "load-cpu.svg"),
            "Нагрузка: занятые ядра CPU, k=12, 200 000 векторов",
            "Среднее число полностью занятых ядер за время замера.",
            [f"{t} поток" for t in thread_labels],
            load_series("process_cpu_cores_avg"),
            "ядра CPU (меньше — лучше)",
            fmt=lambda v: f"{v:.2f}",
            label_values=True,
        )

        grouped_bar_chart(
            os.path.join(args.outdir, "load-heap.svg"),
            "Нагрузка: пиковая занятая куча, k=12, 200 000 векторов",
            "Максимум занятой heap во время замера, включая буферы стенда.",
            [f"{t} поток" for t in thread_labels],
            load_series("heap_peak_mb"),
            "МБ (меньше — лучше)",
            fmt=lambda v: f"{v:.0f}",
            label_values=True,
        )

    print("charts written to", args.outdir)
    for name in sorted(os.listdir(args.outdir)):
        print(" -", name)


if __name__ == "__main__":
    main()
