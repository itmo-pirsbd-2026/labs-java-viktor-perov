#!/usr/bin/env python3
"""Строит SVG-флеймграфы из folded-стеков, снятых FlameProbe через JFR."""
from __future__ import annotations

import argparse
import hashlib
import os

SURFACE = "#fcfcfb"
INK = "#0b0b0b"
INK2 = "#52514e"
MUTED = "#8a8984"
FONT = "Arial, Helvetica, sans-serif"

ROW_HEIGHT = 16
HEADER = 74
FOOTER = 28
WIDTH = 1240


def esc(text: str) -> str:
    return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")


class Node:
    __slots__ = ("name", "count", "children", "x", "depth")

    def __init__(self, name: str):
        self.name = name
        self.count = 0
        self.children: dict[str, Node] = {}
        self.x = 0
        self.depth = 0


def iter_stacks(path: str, trim_app: bool):
    with open(path, encoding="utf-8") as fh:
        for line in fh:
            line = line.rstrip("\n")
            if not line:
                continue
            stack, _, count_text = line.rpartition(" ")
            frames = [frame.replace("/", ".") for frame in stack.split(";")]
            if trim_app:
                # async-profiler пишет весь путь от Thread.run и JMH; для
                # читаемости начинаем со первого кадра приложения.
                start = None
                for i, frame in enumerate(frames):
                    if frame.startswith("org.lab.extmem.") and ".jmh_generated." not in frame:
                        start = i
                        break
                if start is None:
                    continue
                frames = frames[start:]
            if frames:
                yield frames, int(count_text)


def load_folded(path: str, trim_app: bool = False) -> tuple[Node, int, int]:
    root = Node("all")
    stacks = 0
    for frames, count in iter_stacks(path, trim_app):
        node = root
        node.count += count
        for frame in frames:
            child = node.children.get(frame)
            if child is None:
                child = Node(frame)
                node.children[frame] = child
            node = child
            node.count += count
        stacks += 1
    return root, root.count, stacks


def assign_layout(node: Node, depth: int, x: int) -> int:
    node.depth = depth
    node.x = x
    cursor = x
    for child in sorted(node.children.values(), key=lambda n: n.name):
        cursor = assign_layout(child, depth + 1, cursor)
    return cursor


def max_depth(node: Node) -> int:
    if not node.children:
        return node.depth
    return max(max_depth(child) for child in node.children.values())


def color_for(name: str) -> str:
    digest = hashlib.md5(name.encode("utf-8")).digest()
    hue = 10 + digest[0] % 42
    saturation = 62 + digest[1] % 22
    lightness = 60 + digest[2] % 16
    return f"hsl({hue},{saturation}%,{lightness}%)"


def short_name(frame: str) -> str:
    parts = frame.split(".")
    if len(parts) >= 2:
        return parts[-2] + "." + parts[-1]
    return frame


def render(root: Node, total: int, stacks: int, path: str, title: str, desc: str,
           kind: str) -> None:
    depth = max_depth(root)
    height = HEADER + (depth + 1) * ROW_HEIGHT + FOOTER
    plot_left = 12
    plot_width = WIDTH - 2 * plot_left
    scale = plot_width / total if total else 1.0

    parts: list[str] = []
    parts.append(
        f'<svg xmlns="http://www.w3.org/2000/svg" width="{WIDTH}" height="{height}" '
        f'viewBox="0 0 {WIDTH} {height}" role="img" font-family="{FONT}">'
    )
    parts.append(f"<title>{esc(title)}</title><desc>{esc(desc)}</desc>")
    parts.append(f'<rect width="{WIDTH}" height="{height}" fill="{SURFACE}"/>')
    parts.append(
        f'<text x="{plot_left}" y="28" font-size="16" font-weight="600" fill="{INK}">'
        f"{esc(title)}</text>"
    )
    parts.append(
        f'<text x="{plot_left}" y="47" font-size="11" fill="{MUTED}">{esc(desc)}</text>'
    )
    if kind == "io":
        count_text = f"{total / (1 << 20):.0f} МБ I/O, {stacks} стеков"
    else:
        count_text = f"{total:,} сэмплов, {stacks} стеков".replace(",", " ")
    parts.append(
        f'<text x="{WIDTH - plot_left}" y="28" font-size="11" fill="{INK2}" '
        f'text-anchor="end">{count_text}</text>'
    )

    def draw(node: Node) -> None:
        if not node.children:
            return
        for child in sorted(node.children.values(), key=lambda n: n.name):
            px = plot_left + child.x * scale
            pw = child.count * scale
            y = HEADER + (depth - child.depth) * ROW_HEIGHT
            if pw >= 0.35:
                fill = color_for(child.name)
                percent = 100.0 * child.count / total if total else 0.0
                amount = (f"{child.count / (1 << 20):.1f} МБ" if kind == "io"
                          else f"{child.count} сэмплов")
                parts.append(
                    f'<rect x="{px:.2f}" y="{y}" width="{pw:.2f}" '
                    f'height="{ROW_HEIGHT - 1}" fill="{fill}">'
                    f"<title>{esc(child.name)} — {amount} "
                    f"({percent:.1f}%)</title></rect>"
                )
                if pw >= 26:
                    label = short_name(child.name)
                    max_chars = int((pw - 6) / 5.1)
                    if len(label) > max_chars:
                        label = label[: max(1, max_chars - 1)] + "…"
                    parts.append(
                        f'<text x="{px + 3:.2f}" y="{y + ROW_HEIGHT - 4}" '
                        f'font-size="9.5" fill="#241a12">{esc(label)}</text>'
                    )
            draw(child)

    draw(root)
    if kind == "io":
        footer = ("IoProfiler: стек снимается каждые 1 МБ чтения/записи; "
                  "ширина — байты файлового I/O.")
    else:
        footer = ("JMH + async-profiler, event=cpu, 5 мс: это CPU-время. "
                  "Ширина — доля сэмплов; ожидание диска не показано.")
    parts.append(
        f'<text x="{plot_left}" y="{height - 9}" font-size="10" fill="{MUTED}">'
        f"{esc(footer)}</text>"
    )
    parts.append("</svg>")
    with open(path, "w", encoding="utf-8") as fh:
        fh.write("\n".join(parts) + "\n")


def hot_methods(path: str, trim_app: bool = False) -> tuple[list[tuple[str, int]], int]:
    self_samples: dict[str, int] = {}
    total = 0
    for frames, count in iter_stacks(path, trim_app):
        total += count
        leaf = frames[-1]
        self_samples[leaf] = self_samples.get(leaf, 0) + count
    ranked = sorted(self_samples.items(), key=lambda item: -item[1])
    return ranked, total


def summary_section(path: str, label: str, kind: str, trim_app: bool = False) -> list[str]:
    ranked, total = hot_methods(path, trim_app)
    if kind == "io":
        header = f"Всего I/O: {total / (1 << 20):.1f} МБ."
        column = "Self, МБ"
        values = [f"{count / (1 << 20):.2f}" for _, count in ranked[:10]]
    else:
        header = f"Всего сэмплов: {total}."
        column = "Self, сэмплов"
        values = [str(count) for _, count in ranked[:10]]
    lines = [f"### {label}", "", header, "",
             f"| Метод (лист стека) | {column} | Self, % |",
             "|---|---:|---:|"]
    for (name, count), value in zip(ranked[:10], values):
        lines.append(f"| `{name}` | {value} | {100.0 * count / total:.1f} |")
    lines.append("")
    return lines


def main() -> None:
    here = os.path.dirname(os.path.abspath(__file__))
    root = os.path.dirname(here)
    ap = argparse.ArgumentParser()
    ap.add_argument("--naive-io", default=os.path.join(root, "report/raw/flame/naive-io.folded"))
    ap.add_argument("--optimized-io",
                    default=os.path.join(root, "report/raw/flame/optimized-io.folded"))
    ap.add_argument("--naive-async",
                    default=os.path.join(root, "report/raw/flame/async-naive.folded"))
    ap.add_argument("--optimized-async",
                    default=os.path.join(root, "report/raw/flame/async-optimized.folded"))
    ap.add_argument("--outdir", default=os.path.join(here, "charts"))
    ap.add_argument("--summary", default=os.path.join(root, "report/raw/flame/summary.md"))
    args = ap.parse_args()

    os.makedirs(args.outdir, exist_ok=True)
    cpu_desc = "1 ГБ; JMH SingleShotTime + async-profiler, cpu, 5 мс."
    profiles = [
        ("naive", "cpu", args.naive_async, "flame-naive.svg",
         "Флеймграф CPU: сырая сортировка",
         f"{cpu_desc} 2-путевое слияние, потоки с буфером 8 КБ.", True),
        ("optimized", "cpu", args.optimized_async, "flame-optimized.svg",
         "Флеймграф CPU: оптимизированная сортировка",
         f"{cpu_desc} 64-путевое слияние, буферы 1 МБ.", True),
        ("naive", "io", args.naive_io, "flame-naive-io.svg",
         "Флеймграф I/O: сырая сортировка",
         "256 МБ; ширина — байты файлового I/O, стек на каждый мегабайт.", False),
        ("optimized", "io", args.optimized_io, "flame-optimized-io.svg",
         "Флеймграф I/O: оптимизированная сортировка",
         "256 МБ; ширина — байты файлового I/O, стек на каждый мегабайт.", False),
    ]

    summary: list[str] = ["# Флеймграфы: горячие методы\n"]
    for label, kind, folded, filename, title, desc, trim_app in profiles:
        if not os.path.exists(folded):
            print("missing folded stacks:", folded)
            continue
        tree, total, stacks = load_folded(folded, trim_app)
        assign_layout(tree, 0, 0)
        engine = "async-profiler" if kind == "cpu" else "IoProfiler"
        render(tree, total, stacks, os.path.join(args.outdir, filename), title, desc, kind)
        summary.extend(summary_section(folded,
                                       f"{label}, {'I/O' if kind == 'io' else 'CPU'} ({engine})",
                                       kind, trim_app))
        if kind == "io":
            print(f"{filename}: {total / (1 << 20):.0f} MB I/O, {stacks} unique stacks")
        else:
            print(f"{filename}: {total} samples, {stacks} unique stacks")

    if len(summary) > 1:
        os.makedirs(os.path.dirname(args.summary), exist_ok=True)
        with open(args.summary, "w", encoding="utf-8") as fh:
            fh.write("\n".join(summary) + "\n")
        print("summary written to", args.summary)


if __name__ == "__main__":
    main()
