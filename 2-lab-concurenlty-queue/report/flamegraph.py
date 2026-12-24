#!/usr/bin/env python3
"""Строит флеймграф SVG из JFR-записи jdk.ExecutionSample.

JFR уже есть в JDK 21. Скрипт вызывает `jfr print --json`, оставляет только
потоки producer-* и consumer-*, складывает стеки и рисует SVG. Рядом кладёт
collapsed-стеки и таблицу самых горячих leaf-кадров.
"""
from __future__ import annotations

import argparse
import collections
import json
import os
import shutil
import subprocess
import sys

SURFACE = "#fcfcfb"
INK = "#0b0b0b"
INK2 = "#52514e"
MUTED = "#8a8984"
FONT = "Arial, Helvetica, sans-serif"


def esc(text: str) -> str:
    return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")


def find_jfr() -> str:
    if os.environ.get("JFR"):
        return os.environ["JFR"]
    found = shutil.which("jfr")
    if found:
        return found
    java_home = os.environ.get("JAVA_HOME")
    if java_home:
        candidate = os.path.join(java_home, "bin", "jfr")
        if os.path.exists(candidate):
            return candidate
    raise SystemExit("jfr not found: set JFR or JAVA_HOME")


def frame_name(frame: dict) -> str:
    method = frame.get("method") or {}
    owner = (method.get("type") or {}).get("name") or "native"
    name = method.get("name") or "?"
    return f"{owner.replace('/', '.')}.{name}"


def short_name(name: str) -> str:
    parts = name.split(".")
    if len(parts) >= 2:
        return ".".join(parts[-2:])
    return name


def load_stacks(jfr_path: str, thread_prefixes: tuple[str, ...]) -> collections.Counter:
    proc = subprocess.run(
        [find_jfr(), "print", "--json", "--events", "jdk.ExecutionSample", jfr_path],
        check=True, capture_output=True, text=True)
    data = json.loads(proc.stdout)
    stacks: collections.Counter = collections.Counter()
    for event in data["recording"]["events"]:
        values = event["values"]
        thread = values.get("sampledThread") or {}
        thread_name = thread.get("javaName") or thread.get("osName") or ""
        if not thread_name.startswith(thread_prefixes):
            continue
        frames = values.get("stackTrace", {}).get("frames", [])
        if not frames:
            continue
        # JFR отдаёт кадры от листа к корню; для дерева переворачиваем.
        stacks[tuple(frame_name(f) for f in reversed(frames))] += 1
    return stacks


class Node:
    __slots__ = ("name", "count", "children", "x", "depth")

    def __init__(self, name: str):
        self.name = name
        self.count = 0
        self.children: dict[str, "Node"] = {}
        self.x = 0
        self.depth = 0


def build_tree(stacks: collections.Counter) -> Node:
    root = Node("все сэмплы")
    for stack, count in stacks.items():
        root.count += count
        node = root
        for name in stack:
            child = node.children.get(name)
            if child is None:
                child = Node(name)
                node.children[name] = child
            child.count += count
            node = child
    return root


def layout(node: Node, depth: int, x: int) -> int:
    node.depth = depth
    node.x = x
    cursor = x
    for child in sorted(node.children.values(), key=lambda n: (-n.count, n.name)):
        cursor = layout(child, depth + 1, cursor)
    return cursor


def tree_depth(node: Node) -> int:
    if not node.children:
        return node.depth
    return max(tree_depth(child) for child in node.children.values())


def render(root: Node, path: str, title: str, subtitle: str, color: str):
    total = root.count
    layout(root, 0, 0)
    depth = tree_depth(root)
    width, left, right, top, bottom, row = 1200, 28, 28, 86, 44, 22
    plot_w = width - left - right
    height = top + (depth + 1) * row + bottom

    parts = [
        f'<svg xmlns="http://www.w3.org/2000/svg" width="{width}" height="{height}" '
        f'viewBox="0 0 {width} {height}" role="img" font-family="{FONT}">',
        f"<title>{esc(title)}</title><desc>{esc(subtitle)}</desc>",
        f'<rect width="{width}" height="{height}" fill="{SURFACE}"/>',
        f'<text x="{left}" y="30" font-size="16" fill="{INK}" font-weight="600">'
        f"{esc(title)}</text>",
        f'<text x="{left}" y="50" font-size="12" fill="{MUTED}">{esc(subtitle)}</text>',
    ]

    def draw(node: Node):
        x = left + node.x / total * plot_w
        w = node.count / total * plot_w
        y = top + (depth - node.depth) * row
        opacity = min(0.9, 0.32 + 0.11 * (node.depth % 6))
        parts.append(
            f'<rect x="{x:.1f}" y="{y:.1f}" width="{max(w, 0.4):.1f}" '
            f'height="{row - 2}" fill="{color}" fill-opacity="{opacity:.2f}" '
            f'stroke="{SURFACE}" stroke-width="1">'
            f"<title>{esc(node.name)} — {node.count} сэмплов "
            f"({node.count / total * 100:.1f}%)</title></rect>")
        if w >= 52:
            ink = SURFACE if opacity >= 0.62 else INK
            label = short_name(node.name)
            if len(label) * 6.2 > w - 8:
                label = label[:max(4, int((w - 8) / 6.2))] + "…"
            parts.append(
                f'<text x="{x + w / 2:.1f}" y="{y + row / 2 + 4:.1f}" '
                f'font-size="10.5" fill="{ink}" text-anchor="middle">'
                f"{esc(label)}</text>")
        for child in sorted(node.children.values(), key=lambda n: (-n.count, n.name)):
            draw(child)

    draw(root)
    parts.append(
        f'<text x="{left}" y="{height - 16}" font-size="11" fill="{MUTED}">'
        f"Ширина — доля сэмплов, снизу вверх — стек вызовов. "
        f"JFR jdk.ExecutionSample, только потоки producer-*/consumer-*."
        f"</text>")
    parts.append("</svg>")
    with open(path, "w", encoding="utf-8") as fh:
        fh.write("\n".join(parts) + "\n")


def write_collapsed(stacks: collections.Counter, path: str):
    with open(path, "w", encoding="utf-8") as fh:
        for stack, count in stacks.most_common():
            fh.write(";".join(stack) + f" {count}\n")


def write_top(stacks: collections.Counter, path: str):
    total = sum(stacks.values())
    leaves: collections.Counter = collections.Counter()
    for stack, count in stacks.items():
        leaves[stack[-1]] += count
    with open(path, "w", encoding="utf-8") as fh:
        fh.write(f"# всего сэмплов: {total}\n")
        fh.write("# листовые сэмплы: сколько раз кадр оказался листом стека\n")
        for name, count in leaves.most_common(15):
            fh.write(f"{count:6d}  {count / total * 100:5.1f}%  {name}\n")
    return total, leaves


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--jfr", required=True)
    ap.add_argument("--out", required=True, help="путь к SVG")
    ap.add_argument("--title", required=True)
    ap.add_argument("--color", default="#2a78d6")
    ap.add_argument("--thread-prefix", default="producer-,consumer-")
    args = ap.parse_args()

    prefixes = tuple(x for x in args.thread_prefix.split(",") if x)
    stacks = load_stacks(args.jfr, prefixes)
    if not stacks:
        raise SystemExit(f"no worker samples in {args.jfr}")

    root = build_tree(stacks)
    base = os.path.splitext(args.out)[0]
    subtitle = (f"{sum(stacks.values())} сэмплов; "
                f"источник {os.path.basename(args.jfr)}")
    render(root, args.out, args.title, subtitle, args.color)
    write_collapsed(stacks, base + ".collapsed.txt")
    total, leaves = write_top(stacks, base + ".top.txt")

    print(f"{args.title}: {total} сэмплов, вариантов стека: {len(stacks)}")
    for name, count in leaves.most_common(5):
        print(f"  {count:6d}  {count / total * 100:5.1f}%  {name}")


if __name__ == "__main__":
    main()
