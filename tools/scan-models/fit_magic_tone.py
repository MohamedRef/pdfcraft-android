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


PAGE_SURFACES = [
    ("PAGE_CHROMA", 6, 64, 16, 0, 96),
    ("PAGE_INK", 7, 64, 32, 0, 160),
    ("PAGE_EDGES", 8, 64, 32, 0, 160),
]


def basis(features, surfaces=SURFACES):
    rows = np.arange(len(features))
    terms = []
    for _, index, sy, sx, low, high in surfaces:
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


def sampled_pages(manifest):
    entries = sorted(json.loads(manifest.read_text()), key=lambda row: row["id"])
    repeats = Counter(row["document"] for row in entries)
    rng = np.random.default_rng(856229)
    for row in entries:
        with np.load(manifest.parent / row["samples"], allow_pickle=False) as archive:
            features = archive["features"].astype(np.int16)
            target, valid = archive["target"], archive["valid"]
            if features.shape != (*target.shape, 6) or target.shape[1:] != (3,) or valid.shape != target.shape[:1]:
                raise ValueError(f"Unexpected sample dimensions in {row['id']}")
            available = np.flatnonzero(valid)
            count = min(len(available), int(2100 / repeats[row["document"]] ** 0.45))
            if not count:
                raise ValueError(f"No valid reference points in {row['id']}")
            selected = rng.choice(available, count, replace=False)
            yield row["id"], archive, selected, features[selected], target[selected]


def train(manifest):
    inputs, outputs = [], []
    for _, _, _, features, target in sampled_pages(manifest):
        inputs.append(features.reshape(-1, 6))
        outputs.append(target.reshape(-1))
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


def train_aligned(manifest):
    """Fit to the enhancement-only target, with each sampled point retained in all RGB channels."""
    from scipy.sparse import csr_matrix

    previous = train(manifest)
    inputs, outputs = [], []
    for page, archive, selected, features, _ in sampled_pages(manifest):
        direct = archive["aligned_target"]
        context = archive["page_context"]
        if direct.shape != archive["target"].shape or context.shape != (3,):
            raise ValueError(f"Missing aligned pixels or whole-page context in {page}")
        columns = np.broadcast_to(context.astype(np.int16), features.shape[:2] + (3,))
        inputs.append(np.concatenate((features, columns), axis=2).reshape(-1, 9))
        outputs.append(direct[selected])
    channels = np.concatenate(inputs)
    direct = np.concatenate(outputs)
    target = direct.reshape(-1).astype(np.float32) - channels[:, 0]
    design = csr_matrix(basis(channels, SURFACES + PAGE_SURFACES))
    ink = (direct.mean(axis=1) < 160).astype(np.float32)
    colour = np.ptp(direct, axis=1) > 30
    importance = np.repeat((1 + 0.8 * (ink + 0.5 * colour)).astype(np.float32), 3)
    weights = importance
    for _ in range(5):
        gram = (design.T @ design.multiply(weights[:, None])).toarray().astype(np.float64)
        gram.flat[::len(gram) + 1] += 7
        coefficients = np.linalg.solve(gram, design.T @ (weights * target))
        residual = design @ coefficients - target
        weights = (importance * 12 / np.sqrt(12**2 + residual**2)).astype(np.float32)
    aligned = np.rint(coefficients * 8).astype(np.int16)
    baseline = np.pad(previous, (0, len(aligned) - len(previous)))
    return np.rint(0.5 * aligned + 0.5 * baseline).astype(np.int16)


def rust_source(coefficients, fast_color=False, aligned=False):
    out = [
        "//! PDF Craft tone response knots, in eighths of a channel level. Rows follow normalized",
        "//! input intensity, columns follow the context named by the table. Independently fitted",
        "//! to registered document-render pairs. No inference runtime or external model is needed.",
    ]
    if fast_color:
        out[0] = "//! PDF Craft tone response knots, in eighths of a channel level. Rows follow classic Magic Color"
    if aligned:
        out = ["//! Independently calibrated tone response from model inputs and observed outputs."]
    start = 0
    for name, _, sy, sx, low, high in SURFACES + (PAGE_SURFACES if aligned else []):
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
    filters = parser.add_mutually_exclusive_group()
    filters.add_argument("--aligned-magic-pro", action="store_true", help="Fit Magic Pro v2 to verified pre-dewarp pixels")
    filters.add_argument("--fast-color", action="store_true", help="Write the fast-device Magic Color response")
    args = parser.parse_args()
    coefficients = train_aligned(args.manifest) if args.aligned_magic_pro else train(args.manifest)
    args.output.write_text(rust_source(coefficients, fast_color=args.fast_color, aligned=args.aligned_magic_pro))
