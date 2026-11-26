# Radar classifier migration notes

This patch moves the document-classification graph from the comparison-only MNN/JNI path to
the Rust `pdfcraft_engine::scan_radar` path. It keeps the existing MNN path as a fallback when a
debug build has no converted graph. It does not change the filter graph execution or its output.

## Pins and preparation

- Rust runtime: `rten 0.26.0`, `default-features = false`, feature `onnx_format`; the crate version
  and transitive versions are recorded in `Cargo.lock`. CI builds with `--locked`.
- Source comparison APK: SHA-256
  `bbca2404195646e4f069a1c7596d9abdd16179fca14da3e20c6125049c92ad0e`.
- The staged source graph is checked by `compile_scan_graph.py` against SHA-256
  `4bc39e3f8f857eb876f37a01aaae14a7a66ce6fda491d311100bfaceda43eefe`; its converted ONNX must
  match `fc469c350bf4736c884a691279517cb258c9aca86eadf8de0dcb9c6ec6d78d5f`.
- The converter uses Python 3 and NumPy. It reads the graph from the supplied local APK; no graph,
  tensor, fixture, or model asset is checked into this source change.

To reproduce the local comparison preparation, provide the archived comparison APK locally:

```sh
python3 apps/pdfcraft-android/android/build-scan-comparison.py /path/to/reference.apk --prepare-only
```

The script stages the existing private runtime under the fingerprinted `local-scan-runtime`
directory and writes `radar.onnx` to that directory's `debug-assets/pro-graphs`. Android Gradle
adds the latter to the debug variant only. A normal clean CI checkout has no staged runtime, so
it neither needs the private APK nor packages the converted graph. Run its ordinary locked Rust
checks without preparing that optional local pack.

## Input and Java fallback

`RustRadar` accepts upright `ARGB_8888` bitmap rows with their actual Android row stride. The Rust
preparer validates dimensions, extracts the B, G, and R channels, applies the same 8-bit
`INTER_LINEAR` resize used by the scanner, and places the resized image on a neutral 448 × 448
canvas. Alpha and row padding are ignored. The classifier expects planar `[1, 3, 448, 448]`
float32 values normalized as `(channel - 128) / 128`.

When the debug graph is absent, `ProPipeline` continues to call the previous MNN/JNI Radar path.
The Rust side checks that the ONNX has one input and one output and returns exactly nine scores.
The Android wrapper checks the graph digest and refuses an unknown graph rather than silently
classifying with changed weights.

## Evidence boundary

The host score replay compared the Rust ONNX network and category decisions on 100 archived,
already prepared input tensors. That establishes inference and routing for those tensors. It did
not establish that Rust pixel preparation produces those tensors bit-for-bit, did not run this
UniFFI path on Android, and did not compare enhanced filter pixels. Keep those as separate checks.
