"""Extract the reference wordmark outline as SVG path data.

Image processing only: prints path data and does not write or edit assets.
Pillow reads the selected reference image; all asset edits use apply_patch.
"""
from pathlib import Path
from PIL import Image
import numpy as np


def simplify(points, epsilon):
    if len(points) <= 2:
        return points
    start, end = np.array(points[0]), np.array(points[-1])
    segment = end - start
    samples = np.asarray(points[1:-1])
    if not len(samples):
        return [points[0], points[-1]]
    if np.dot(segment, segment):
        distances = np.abs(segment[0] * (start[1] - samples[:, 1]) -
                           (start[0] - samples[:, 0]) * segment[1]) / np.linalg.norm(segment)
    else:
        distances = np.linalg.norm(samples - start, axis=1)
    index = int(np.argmax(distances)) + 1
    if distances[index - 1] > epsilon:
        return simplify(points[:index + 1], epsilon)[:-1] + simplify(points[index:], epsilon)
    return [points[0], points[-1]]


def trace_wordmark():
    source = Path(__file__).resolve().parents[1] / "images/careerpilot-brand-concept-v1.png"
    image = Image.open(source).convert("RGB")
    sx, sy = image.width / 1672, image.height / 941
    crop = image.crop(tuple(round(v * scale) for v, scale in
                            zip((76, 442, 803, 569), (sx, sy, sx, sy))))
    # Raster normalization permits stable extraction independent of source size.
    pixels = np.asarray(crop.resize((727, 127), Image.Resampling.LANCZOS))
    mask = np.max(pixels, axis=2) < 130
    height, width = mask.shape
    edges = {}
    def edge(start, end):
        edges.setdefault(start, []).append(end)
    for y, x in zip(*np.nonzero(mask)):
        x, y = int(x), int(y)
        if y == 0 or not mask[y - 1, x]:
            edge((x, y), (x + 1, y))
        if x == width - 1 or not mask[y, x + 1]:
            edge((x + 1, y), (x + 1, y + 1))
        if y == height - 1 or not mask[y + 1, x]:
            edge((x + 1, y + 1), (x, y + 1))
        if x == 0 or not mask[y, x - 1]:
            edge((x, y + 1), (x, y))
    loops = []
    while edges:
        start = next(iter(edges))
        current = start
        points = [start]
        while True:
            choices = edges.get(current)
            if not choices:
                break
            next_point = choices.pop()
            if not choices:
                del edges[current]
            points.append(next_point)
            current = next_point
            if current == start:
                break
        if len(points) > 20:
            # Split the ring before RDP so a closed start/end does not flatten it.
            midpoint = len(points) // 2
            outline = simplify(points[:midpoint + 1], 1.25)[:-1] + simplify(points[midpoint:], 1.25)
            loops.append(outline)
    paths = []
    for outline in loops:
        vertices = np.asarray(outline[:-1], dtype=float)
        segments = []
        def xy(point):
            return f"{point[0]:.1f},{point[1]:.1f}"
        for index, point in enumerate(vertices):
            before, after = vertices[index - 1], vertices[(index + 1) % len(vertices)]
            incoming, outgoing = point - before, after - point
            lengths = np.linalg.norm(incoming), np.linalg.norm(outgoing)
            orthogonal = abs(np.dot(incoming, outgoing)) < .2 * lengths[0] * lengths[1]
            straight_corner = orthogonal and min(lengths) > 5 and min(abs(incoming)) < 1.5 and min(abs(outgoing)) < 1.5
            if straight_corner:
                segments.append("L" + xy(point))
            else:
                entry = point + (before - point) * .32
                exit_point = point + (after - point) * .32
                segments.append("L" + xy(entry) + "Q" + xy(point) + " " + xy(exit_point))
        # Starting on the first segment's endpoint preserves closure.
        first = vertices[0]
        paths.append("M" + xy(first) + "".join(segments[1:] + segments[:1]) + "Z")
    print("SOURCE:", image.size)
    print("VIEWBOX: 0 0 727 127")
    print("PATH:", " ".join(paths))


if __name__ == "__main__":
    trace_wordmark()
