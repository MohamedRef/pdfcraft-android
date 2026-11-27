# Local scanner data pack

Build the offline data-only ZIP from the approved local 50012 APK:

```sh
python3 tools/scan-models/make_local_scan_pack.py \
  /path/to/PDF-Craft-50012-full-unsigned.apk \
  /path/to/scanner-data-50012.zip
```

The generator reads the 24 exact path/size/SHA-256 pins from `LocalScanPack.java`, verifies the APK SHA-256, writes a deterministic ZIP, and verifies every member again. It includes the 11 ONNX graphs, their paired MNN graph data, and the two no-shadow parameter files. It does not include DEX, native libraries, or other APK contents. A JSON manifest is written beside the ZIP.
