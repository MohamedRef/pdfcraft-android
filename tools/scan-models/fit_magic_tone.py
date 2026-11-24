#!/usr/bin/env python3
"""Refit the portable document colour response from operator-supplied aligned samples.

Pass a JSON list of {"id": ..., "document": ..., "samples": "file.npz"} for the training
partition only. Keep all other photographs of a document in that same partition. Each archive
contains features[N,3,6], target[N,3] RGB8 and valid[N] bool. Features are signed integers in
this order: normalized signal, fine paper white, fine white minus fine mean, channel minus
luma, channel minus four-neighbour mean, global white minus fine white. See magic_pro.rs for
the sampling and rounding conventions. Only input/render observations are used. A reference
with a final geometric warp requires prior pixel registration and a validity mask. Runtime
does not require Python or NumPy. For fast-device Magic Color, the first two
features are the classic Magic Color channel and normalized input respectively.
The runtime mixes three parts corrected classic with five parts classic.
"""
import argparse
import json
from collections import Counter
from pathlib import Path

import numpy as np

# Context index, normalized-signal step, context step and bounds. Rows follow signal.
SURFACES = [
    ("WHITE", 1, 32, 32, 0, 256),
    ("DENSITY", 2, 32, 32, 0, 160),
    ("COLOUR", 3, 64, 32, -96, 96),
    ("STROKE", 4, 64, 32, -96, 96),
    ("SHADOW", 5, 64, 32, -64, 96),
]


def basis(features):
    rows = np.arange(len(features))
    terms = []
    for _, index, sy, sx, low, high in SURFACES:
        height = 256 // sy + 1
        width = (high - low) // sx + 1
        u = np.clip(features[:, 0] / sy, 0, height - 1)
        v = np.clip((features[:, index] - low) / sx, 0, width - 1)
        y = np.minimum(u.astype(int), height - 2)
        x = np.minimum(v.astype(int), width - 2)
        fy, fx = u - y, v - x
        values = np.zeros((len(features), height * width), dtype=np.float32)
        for dy, wy in [(0, 1 - fy), (1, fy)]:
            for dx, wx in [(0, 1 - fx), (1, fx)]:
                values[rows, (y + dy) * width + x + dx] = wy * wx
        terms.append(values)
    return np.column_stack(terms)


def train(manifest):
    entries = sorted(json.loads(manifest.read_text()), key=lambda row: row["id"])
    repeats = Counter(row["document"] for row in entries)
    rng = np.random.default_rng(856229)
    inputs, outputs = [], []
    for row in entries:
        with np.load(manifest.parent / row["samples"], allow_pickle=False) as archive:
            features = archive["features"].astype(np.int16)
            target = archive["target"]
            valid = archive["valid"]
        if features.shape != (*target.shape, 6) or target.shape[1:] != (3,) or valid.shape != target.shape[:1]:
            raise ValueError(f"Unexpected sample dimensions in {row['id']}")
        available = np.flatnonzero(valid)
        count = min(len(available), int(2100 / repeats[row["document"]] ** 0.45))
        if not count:
            raise ValueError(f"No valid reference points in {row['id']}")
        selected = rng.choice(available, count, replace=False)
        inputs.append(features[selected].reshape(-1, 6))
        outputs.append(target[selected].reshape(-1))
    channels = np.concatenate(inputs)
    target = np.concatenate(outputs).astype(np.float32) - channels[:, 0]
    design = basis(channels)
    weights = np.ones(len(target), dtype=np.float32)
    ridge = np.eye(design.shape[1]) * 7
    for _ in range(5):
        coefficients = np.linalg.solve(design.T @ (weights[:, None] * design) + ridge, design.T @ (weights * target))
        residual = design @ coefficients - target
        weights = (12 / np.sqrt(12**2 + residual**2)).astype(np.float32)
    return np.rint(coefficients * 8).astype(np.int16)


def rust_source(coefficients, fast_color=False):
    out = [
        "//! PDF Craft tone response knots, in eighths of a channel level. Rows follow normalized",
        "//! input intensity, columns follow the context named by the table. Independently fitted",
        "//! to registered document-render pairs. No inference runtime or external model is needed.",
    ]
    if fast_color:
        out[0] = "//! PDF Craft tone response knots, in eighths of a channel level. Rows follow classic Magic Color"
    start = 0
    for name, _, sy, sx, low, high in SURFACES:
        if fast_color and name == "WHITE":
            name = "NORMALIZED"
        width = (high - low) // sx + 1
        count = (256 // sy + 1) * width
        out.extend(["#[rustfmt::skip]", f"pub(super) const {name}: [i16; {count}] = ["])
        for offset in range(start, start + count, width):
            out.append("    " + ", ".join(f"{k:4}" for k in coefficients[offset:offset + width]) + ",")
        out.append("];")
        start += count
    return "\n".join(out) + "\n"


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("manifest", type=Path)
    parser.add_argument("output", type=Path, help="Destination for magic_pro_tone.rs")
    parser.add_argument("--fast-color", action="store_true", help="Write the fast-device Magic Color response")
    args = parser.parse_args()
    args.output.write_text(rust_source(train(args.manifest), fast_color=args.fast_color))
