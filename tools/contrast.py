#!/usr/bin/env python3
"""WCAG 2.x contrast, measured from a screenshot's pixels.

`docs/14 §4` judges readability from the device's own pixels, not from the token values: a colour
pair can be fine on paper and fail on a glass pane, because what a glyph sits on is the sampled
backdrop, not the surface the designer had in mind. So this reads a PNG and reports the ratio between
the glyph core and the background it lands on.

No third-party dependency: the PNG is decoded here (8-bit RGB/RGBA, non-interlaced), because the point
of an independent check is that it does not share a library with the thing being checked.

How the two colours are picked, stated because any choice here is a judgement:

  * **background** = the most frequent exact colour in the box. Text covers a minority of a text box,
    so the mode is the surface, not a glyph.
  * **glyph core** = among colours covering at least `--min-share` of the box, the one whose relative
    luminance is furthest from the background. Antialiased edges are excluded by that floor: they are
    mixtures, and a mixture never reaches the intended colour.

A box that is all one colour has no glyph in it and is reported as `NO_TEXT`, exit 2 — "no contrast
measured" must never be printed as a pass.

Usage:
    contrast.py --png shot.png --box 40,2100,1140,240 [--min-share 0.002] [--min 4.5] [--self-test]

Exit: 0 when the ratio meets `--min`, 1 when it does not, 2 when there is nothing to measure.
"""

from __future__ import annotations

import argparse
import sys
import zlib
from collections import Counter

PNG_SIGNATURE = b"\x89PNG\r\n\x1a\n"


def decode_png(path: str) -> tuple[int, int, bytes]:
    """Return (width, height, pixels) for an 8-bit RGB/RGBA non-interlaced PNG."""
    with open(path, "rb") as handle:
        blob = handle.read()
    if blob[:8] != PNG_SIGNATURE:
        raise SystemExit(f"not a PNG: {path}")

    pos, idat = 8, bytearray()
    width = height = depth = colour_type = interlace = None
    while pos < len(blob):
        length = int.from_bytes(blob[pos:pos + 4], "big")
        kind = blob[pos + 4:pos + 8]
        body = blob[pos + 8:pos + 8 + length]
        pos += 12 + length
        if kind == b"IHDR":
            width = int.from_bytes(body[0:4], "big")
            height = int.from_bytes(body[4:8], "big")
            depth, colour_type, interlace = body[8], body[9], body[12]
        elif kind == b"IDAT":
            idat += body
        elif kind == b"IEND":
            break

    if depth != 8 or colour_type not in (2, 6):
        raise SystemExit(f"unsupported PNG: depth={depth} colour_type={colour_type}")
    if interlace:
        raise SystemExit("interlaced PNG is not supported")

    channels = 4 if colour_type == 6 else 3
    stride = width * channels
    raw = zlib.decompress(bytes(idat))
    out = bytearray(height * stride)
    previous = bytearray(stride)
    offset = 0

    for row in range(height):
        filter_type = raw[offset]
        offset += 1
        line = bytearray(raw[offset:offset + stride])
        offset += stride
        if filter_type == 1:
            for i in range(channels, stride):
                line[i] = (line[i] + line[i - channels]) & 0xFF
        elif filter_type == 2:
            for i in range(stride):
                line[i] = (line[i] + previous[i]) & 0xFF
        elif filter_type == 3:
            for i in range(stride):
                left = line[i - channels] if i >= channels else 0
                line[i] = (line[i] + ((left + previous[i]) >> 1)) & 0xFF
        elif filter_type == 4:
            for i in range(stride):
                left = line[i - channels] if i >= channels else 0
                up = previous[i]
                upleft = previous[i - channels] if i >= channels else 0
                estimate = left + up - upleft
                to_left = abs(estimate - left)
                to_up = abs(estimate - up)
                to_upleft = abs(estimate - upleft)
                if to_left <= to_up and to_left <= to_upleft:
                    predictor = left
                elif to_up <= to_upleft:
                    predictor = up
                else:
                    predictor = upleft
                line[i] = (line[i] + predictor) & 0xFF
        elif filter_type != 0:
            raise SystemExit(f"bad PNG filter {filter_type} on row {row}")
        out[row * stride:(row + 1) * stride] = line
        previous = line

    return width, height, bytes(out)


def relative_luminance(rgb: tuple[int, int, int]) -> float:
    def channel(value: int) -> float:
        srgb = value / 255.0
        return srgb / 12.92 if srgb <= 0.04045 else ((srgb + 0.055) / 1.055) ** 2.4

    red, green, blue = (channel(component) for component in rgb)
    return 0.2126 * red + 0.7152 * green + 0.0722 * blue


def contrast_ratio(a: tuple[int, int, int], b: tuple[int, int, int]) -> float:
    first, second = relative_luminance(a), relative_luminance(b)
    lighter, darker = max(first, second), min(first, second)
    return (lighter + 0.05) / (darker + 0.05)


def hex_of(rgb: tuple[int, int, int]) -> str:
    return "#{:02X}{:02X}{:02X}".format(*rgb)


def analyse(
    width: int,
    height: int,
    pixels: bytes,
    channels: int,
    box: tuple[int, int, int, int],
    min_share: float,
) -> tuple[tuple[int, int, int], tuple[int, int, int], float, int] | None:
    x, y, w, h = box
    if x < 0 or y < 0 or x + w > width or y + h > height or w <= 0 or h <= 0:
        raise SystemExit(f"box {box} does not fit inside {width}x{height}")

    counts: Counter[tuple[int, int, int]] = Counter()
    stride = width * channels
    for row in range(y, y + h):
        base = row * stride
        for column in range(x, x + w):
            start = base + column * channels
            counts[(pixels[start], pixels[start + 1], pixels[start + 2])] += 1

    total = w * h
    background = counts.most_common(1)[0][0]
    background_luminance = relative_luminance(background)

    glyph, glyph_gap = None, 0.0
    for colour, count in counts.items():
        if count / total < min_share:
            continue
        gap = abs(relative_luminance(colour) - background_luminance)
        if gap > glyph_gap:
            glyph, glyph_gap = colour, gap

    if glyph is None or glyph == background:
        return None

    return background, glyph, contrast_ratio(background, glyph), total


def self_test() -> int:
    known = [
        ((0, 0, 0), (255, 255, 255), 21.0),
        ((0x76, 0x76, 0x76), (255, 255, 255), 4.54),
        ((0x1D, 0x4E, 0xD8), (255, 255, 255), 6.70),
    ]
    failures = 0
    for first, second, expected in known:
        actual = contrast_ratio(first, second)
        verdict = "ok" if abs(actual - expected) <= 0.01 else "MISMATCH"
        if verdict != "ok":
            failures += 1
        print(f"CONTRAST_SELFTEST {hex_of(first)}/{hex_of(second)} expected={expected:.2f} "
              f"actual={actual:.2f} {verdict}")
    return 1 if failures else 0


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--png")
    parser.add_argument("--box", help="x,y,width,height in pixels")
    parser.add_argument("--min-share", type=float, default=0.002,
                        help="minimum share of the box a colour needs to count as the glyph core")
    parser.add_argument("--min", type=float, default=4.5, help="WCAG AA threshold for body text")
    parser.add_argument("--self-test", action="store_true")
    args = parser.parse_args()

    if args.self_test:
        return self_test()
    if not args.png or not args.box:
        parser.error("--png and --box are required unless --self-test")

    box = tuple(int(part) for part in args.box.split(","))
    if len(box) != 4:
        parser.error("--box wants x,y,width,height")

    width, height, pixels = decode_png(args.png)
    channels = 4 if len(pixels) == width * height * 4 else 3
    outcome = analyse(width, height, pixels, channels, box, args.min_share)
    if outcome is None:
        print(f"CONTRAST box={args.box} NO_TEXT  —— the box holds one colour, no glyph to measure")
        return 2

    background, glyph, ratio, total = outcome
    verdict = "pass" if ratio >= args.min else "fail"
    print(
        f"CONTRAST box={args.box} bg={hex_of(background)} fg={hex_of(glyph)} "
        f"ratio={ratio:.2f} min={args.min:.2f} pixels={total} verdict={verdict}"
    )
    return 0 if verdict == "pass" else 1


if __name__ == "__main__":
    sys.exit(main())
