#!/usr/bin/env python3
"""Turn a Perfetto trace into the M3 P group numbers.

`dumpsys gfxinfo <pkg>` renders nothing on this ROM (it reports `Total frames rendered: 0` for
`com.android.settings` as well, so the instrument is blind rather than the app being idle), and
`dumpsys SurfaceFlinger --latency <layer>` answers with a single line - the vsync period - and never
grows. Neither can carry the P group.

What does carry it is `android.surfaceflinger.frametimeline`. The events are the out-of-tree
extension `perfetto.protos.TracePacket.frame_timeline_event`, field 76, decoded here straight from
the wire format:

    1 expected_display_frame_start      4 actual_surface_frame_start
    2 actual_display_frame_start        5 frame_end
    3 expected_surface_frame_start

Frame intervals are measured on `actual_display_frame_start` (what the display actually presented)
and, separately, on `actual_surface_frame_start` filtered to our own layer (what our app handed to
SurfaceFlinger). The packet timestamp of an `actual_*` event is the moment that work finished.

The refresh period is an input, never a guess: pass the value `dumpsys display` declares for the
active mode. Deriving it from these intervals would turn "the UI only managed 60fps" into "the
panel is 60Hz" - the measurement quietly becoming its own premise.

    python3 tools/perf-from-trace.py trace.pftrace --refresh-hz 120 --package io.aoyuon.dsh.engine

One `PERF_* key=value` line per fact on stdout, so a log transcript can be diffed between runs.
"""

import argparse
import hashlib
import sys

FIELD_TIMESTAMP = 8
FIELD_FRAME_TIMELINE_EVENT = 76

EXPECTED_DISPLAY = 1
ACTUAL_DISPLAY = 2
EXPECTED_SURFACE = 3
ACTUAL_SURFACE = 4
FRAME_END = 5

PRESENT_TYPES = {0: "UNSPECIFIED", 1: "ON_TIME", 2: "LATE", 3: "EARLY", 4: "DROPPED", 5: "UNKNOWN"}


def varint(buf, index):
    value = shift = 0
    while True:
        byte = buf[index]
        index += 1
        value |= (byte & 0x7F) << shift
        shift += 7
        if not byte & 0x80:
            return value, index


def fields(buf):
    index, size = 0, len(buf)
    while index < size:
        key, index = varint(buf, index)
        number, wire = key >> 3, key & 7
        if wire == 0:
            value, index = varint(buf, index)
            yield number, value
        elif wire == 1:
            index += 8
        elif wire == 2:
            length, index = varint(buf, index)
            yield number, buf[index:index + length]
            index += length
        elif wire == 5:
            index += 4
        else:
            return


def percentile(sorted_values, fraction):
    if not sorted_values:
        return None
    position = fraction * (len(sorted_values) - 1)
    low = int(position)
    high = min(low + 1, len(sorted_values) - 1)
    return sorted_values[low] + (sorted_values[high] - sorted_values[low]) * (position - low)


def intervals(timestamps):
    ordered = sorted(timestamps)
    return [(ordered[i] - ordered[i - 1]) / 1e6 for i in range(1, len(ordered))]


def summarise(label, timestamps, period_ms):
    deltas = intervals(timestamps)
    if not deltas:
        print(f"PERF_{label}_FRAMES n=0 note=no_two_presented_frames")
        return None
    ordered = sorted(deltas)
    frozen = sum(1 for d in deltas if d > 1.5 * period_ms)
    p50 = percentile(ordered, 0.50)
    p95 = percentile(ordered, 0.95)
    print(f"PERF_{label}_FRAMES n={len(deltas) + 1} intervals={len(deltas)}")
    print(f"PERF_{label}_P50 ms={p50:.2f}")
    print(f"PERF_{label}_P95 ms={p95:.2f}")
    print(f"PERF_{label}_MIN ms={ordered[0]:.2f}")
    print(f"PERF_{label}_MAX ms={ordered[-1]:.2f}")
    print(f"PERF_{label}_DROPPED frames={frozen} of={len(deltas)} "
          f"pct={100.0 * frozen / len(deltas):.1f} over_ms={1.5 * period_ms:.2f}")
    return deltas


def main(argv):
    parser = argparse.ArgumentParser(description="P group numbers out of a Perfetto trace.")
    parser.add_argument("trace")
    parser.add_argument("--refresh-hz", type=float, required=True,
                        help="the rate `dumpsys display` declares for the active mode")
    parser.add_argument("--package", default="io.aoyuon.dsh.engine",
                        help="layer_name substring that marks this app's surface frames")
    options = parser.parse_args(argv)

    raw = open(options.trace, "rb").read()
    period_ms = 1000.0 / options.refresh_hz
    print(f"PERF_TRACE file={options.trace} bytes={len(raw)} sha256={hashlib.sha256(raw).hexdigest()}")
    print(f"PERF_REFRESH hz={options.refresh_hz:g} period_ms={period_ms:.3f} source=dumpsys-display")

    seen = {EXPECTED_DISPLAY: 0, ACTUAL_DISPLAY: 0, EXPECTED_SURFACE: 0, ACTUAL_SURFACE: 0,
            FRAME_END: 0}
    display_tokens = set()
    display_timestamps = []
    app_keys = set()
    app_timestamps = []
    layers = {}
    present = {}

    for number, packet in fields(raw):
        if number != 1 or not isinstance(packet, bytes):
            continue
        timestamp = None
        event = None
        for inner_number, inner in fields(packet):
            if inner_number == FIELD_TIMESTAMP and not isinstance(inner, bytes):
                timestamp = inner
            elif inner_number == FIELD_FRAME_TIMELINE_EVENT and isinstance(inner, bytes):
                event = inner
        if event is None:
            continue

        kind = None
        payload = None
        for inner_number, inner in fields(event):
            kind, payload = inner_number, inner
        if kind is None or not isinstance(payload, bytes):
            continue
        seen[kind] = seen.get(kind, 0) + 1

        parts = dict(fields(payload))
        if kind == ACTUAL_DISPLAY and timestamp is not None:
            token = parts.get(2)
            if token in display_tokens:
                continue
            display_tokens.add(token)
            display_timestamps.append(timestamp)
        elif kind == ACTUAL_SURFACE and timestamp is not None:
            name = parts.get(5)
            name = name.decode("utf-8", "replace") if isinstance(name, bytes) else ""
            if options.package in name:
                key = (parts.get(2), parts.get(3))
                if key in app_keys:
                    continue
                app_keys.add(key)
                app_timestamps.append(timestamp)
                layers[name] = layers.get(name, 0) + 1
            present_type = parts.get(6, 0)
            present[present_type] = present.get(present_type, 0) + 1

    for kind, count in sorted(seen.items()):
        print(f"PERF_EVENT kind={kind} count={count}")
    print(f"PERF_LAYER matches={len(layers)}")
    for name, count in sorted(layers.items(), key=lambda item: -item[1]):
        print(f"PERF_LAYER_NAME frames={count} name={name}")
    for value, count in sorted(present.items()):
        print(f"PERF_PRESENT type={PRESENT_TYPES.get(value, value)} frames={count}")

    summarise("DISPLAY", display_timestamps, period_ms)
    summarise("APP", app_timestamps, period_ms)

    blind = seen.get(ACTUAL_DISPLAY, 0) == 0
    print(f"PERF_INSTRUMENT frames={seen.get(ACTUAL_DISPLAY, 0)} "
          f"verdict={'BLIND' if blind else 'LIVE'}")
    return 1 if blind else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
