# Scan model files

How the model files in `assets/models/` that the scanner uses were made from what their authors
published. These scripts run on a developer machine; nothing here runs in CI or in the app. The
app checks each file's size and SHA-256 before loading it
(`apps/pdfcraft-android/scan/src/models.rs`), so a file made differently is refused.

## `scan-edges.onnx`: the document detector (#290)

DocQuadNet-256, the corner detection model of [MakeACopy](https://github.com/egdels/makeacopy)
(Apache-2.0, Copyright 2026 Christian Kierdorf). Its README states that the exported model is
Apache-2.0 like the rest of the project.

The project publishes the current model only in ONNX Runtime's own `.ort` format, which `rten`
does not read. The same network and weights are written back as plain ONNX, then the weights are
stored as 16-bit floats to halve the file (`rten` turns them back into 32-bit floats when it loads
the file, so nothing runs in half precision).

```sh
git clone https://github.com/egdels/makeacopy && cd makeacopy
git checkout 7f2edaca025944194309328d9c6f69b7337e0533
sha256sum app/src/main/assets/docquad/docquadnet256_trained_opset17.ort
# f0f2f52d7d79ff02d346c8f9d0c9e903407366aeea1747cdcff160c401e3e72a   (13,404,960 bytes)

python3 ort_to_onnx.py docquadnet256_trained_opset17.ort docquad.onnx
# 173 nodes, largest difference from the .ort file: 2.29e-05
python3 to_fp16.py docquad.onnx scan-edges.onnx
# f5bf500c0ab7482ebd9e949c7cfcd3c9f43dcef619baa8e41e0f83e88a3f9880   (6,700,744 bytes)
```

Made with onnx 1.23.2, onnxruntime 1.29.0 and onnxconverter-common 1.16.0. Other versions may
order or name things differently and give another SHA-256 for the same network; the pinned file is
the one in `assets/models/`.

- `ort_to_onnx.py` reads the `.ort` FlatBuffer with the bindings that ship inside the
  `onnxruntime` package, writes standard operators as they are, and splits ONNX Runtime's
  `FusedConv` (a convolution with its activation folded in) back into `Conv` and the activation.
  It checks the result against the `.ort` file on random inputs.
- `to_fp16.py` prints the largest output difference when ONNX Runtime runs the 16-bit file in
  half precision (0.05 in the logits). In `rten` only the stored weights are rounded.

Input: one 256 × 256 RGB picture, values 0–1, planar (`[1, 3, 256, 256]`), the photo letterboxed
on black. Outputs, both logits: `corner_heatmaps` `[1, 4, 64, 64]` (top-left, top-right,
bottom-right, bottom-left) and `mask_logits` `[1, 1, 64, 64]` (the page).

## `scan-flatten.onnx`: the page flattener (#302)

[UVDoc](https://github.com/tanguymagne/UVDoc) ("UVDoc: Neural Grid-based Document Unwarping",
Verhoeven, Magne and Sorkine-Hornung, SIGGRAPH Asia 2023; MIT, Copyright 2023 Tanguy Magne). The
repository carries the trained checkpoint, `model/best_model.pkl`, under the same licence file.

The checkpoint is a PyTorch file. `export_uvdoc.py` reads its tensors with the standard library
(a checkpoint is a zip of raw numbers and a pickle of their names; the pickle is read with an
unpickler that only builds tensors and dictionaries, so nothing in the file is run) and writes the
same network as plain ONNX without PyTorch. Each batch normalisation is folded into the
convolution before it, and only the head that predicts the 2D grid is kept (the 3D head is used
in training alone). The weights are then stored as 16-bit floats, as for the detector.

```sh
git clone https://github.com/tanguymagne/UVDoc && cd UVDoc
git checkout 4c9b82b537057aff2526e6dd118a847cdd072e82
sha256sum model/best_model.pkl
# 7e90861b8a516eb4bc51f84bd889cb77275743d2d1d3ca8091951ec9f2b7da23

python3 export_uvdoc.py model/best_model.pkl uvdoc.onnx
# largest difference between the ONNX graph and the NumPy forward pass: 2.93e-07
# uvdoc.onnx: 104 nodes, grid (1, 2, 45, 31)                             (31,582,764 bytes)
python3 to_fp16.py uvdoc.onnx scan-flatten.onnx
# 13fc4e8322de53f2d8b74ed43d996ba8e70e3b875fc5e88766c30943ada2fb1b   (15,803,619 bytes)
```

Made with numpy 2.5.3, onnx 1.23.2, onnxruntime 1.29.0 and onnxconverter-common 1.16.0.

- `export_uvdoc.py` checks its own work: the graph, built the same way at a small input size, is
  run by ONNX Runtime and compared with a NumPy forward pass written from UVDoc's `model.py`
  (batch normalisation not folded). The difference must be under 1e-4; it is 3e-7.
- `to_fp16.py` prints the largest output difference when ONNX Runtime runs the 16-bit file in
  half precision: 3.5e-4 in grid units, where the grid spans -1 to 1 (0.02 % of the picture).

Input: one RGB picture 488 wide and 712 high, values 0–1, planar (`[1, 3, 712, 488]`). Output:
`grid` `[1, 2, 45, 31]`, for each of 45 × 31 points of the flat page (rows top to bottom, columns
left to right) where that point is in the picture: x then y, from -1 (left, top) to 1 (right,
bottom). `apps/pdfcraft-android/scan/src/flatten.rs` says what picture the network is shown.

## `scan-upright.onnx`: which way up a page is (#339)

PP-LCNet x1.0 as PaddleClas trained it to tell the orientation of an image with text in it
(["PULC" text image orientation](https://github.com/PaddlePaddle/PaddleClas/blob/177e4be74639c0960efeae2c5166d3226c9a02eb/docs/zh_CN/models/PULC/PULC_text_image_orientation.md),
Apache-2.0, the PaddlePaddle Authors). Issue #339 names PaddlePaddle's own ONNX export on
Hugging Face; that host could not be reached from the machine this was built on. The file used
is the ONNX conversion of the same PaddleClas model that RapidAI ships inside the
`rapid-orientation` package on PyPI (Apache-2.0), which names that model as its source. Whether
the two ONNX files hold the same weights was not checked.

```sh
pip download --no-deps rapid-orientation==0.0.4
sha256sum rapid_orientation-0.0.4-py3-none-any.whl
# a46b22f90090bd70d11f8a24124f64e182683c0b36c62f5e1e3d7bcd6ab41eea
unzip rapid_orientation-0.0.4-py3-none-any.whl rapid_orientation/models/rapid_orientation.onnx
sha256sum rapid_orientation/models/rapid_orientation.onnx
# 9c84a1041b98fc74132d11edada7f5afc8c911fae355cde7d04c628d34af1d8a   (6,792,721 bytes)

python3 to_fp16.py rapid_orientation/models/rapid_orientation.onnx scan-upright.onnx
# largest difference: 3.27e-02 (of a likelihood, when ONNX Runtime runs it in half precision)
# 96b65002cc0388d4c0e0c07ac6f3aea045ce8d46c1e3fb9e0242624ad75033fd   (3,439,151 bytes)
```

Only the model file is taken from the package; none of its code is used or copied. Made with
onnx 1.23.2, onnxruntime 1.29.0 and onnxconverter-common 1.16.0.

Input `x`: any number of RGB pictures 224 × 224, each value over 255, less the mean
`[0.485, 0.456, 0.406]`, over `[0.229, 0.224, 0.225]`, planar (`[n, 3, 224, 224]`); this is the
package's `config.yaml`, which is PaddleClas's inference configuration for the model. The package
itself hands the network OpenCV's blue-green-red order; PaddleClas decodes to red-green-blue, and
that is what the scanner uses. Output: `[n, 4]` likelihoods of `0`, `90`, `180`, `270` (the
file's `character` entry): how far the picture is turned clockwise.
`apps/pdfcraft-android/scan/src/upright.rs` says what the network is shown and how its answers
are put together.

The pages the scanner's orientation tests use are drawn by `tools/scan-eval/text_pages.py`.

## `scan-corners.onnx`: the second page finder (#1055)

DocAligner's small heat map model `lcnet100_h_e_bifpn_256`
([DocsaidLab/DocAligner](https://github.com/DocsaidLab/DocAligner), Apache-2.0, Ze Yuan). The
scanner asks it only for a still photo, and only when `scan-edges.onnx` finds nothing or is
unsure (`apps/pdfcraft-android/scan/src/detect.rs`, `with_second_network`). The package on PyPI
names the file and the Google Drive file it downloads it from
(`docaligner/heatmap_reg/infer.py`, `configs['lcnet100']`).

```sh
pip download --no-deps docaligner-docsaid==1.1.1
sha256sum docaligner_docsaid-1.1.1-py3-none-any.whl
# 2565818411a5fb57f854e8e204a460baac936896ddd47a8245581d5a2622877c
curl -L -o lcnet100_h_e_bifpn_256_fp32.onnx \
  'https://drive.usercontent.google.com/download?id=1IlbLPkCv-TdaBLOPh_4J97P1_KHYYJ7a&confirm=t'
sha256sum lcnet100_h_e_bifpn_256_fp32.onnx
# f4117b786e3a18470f3865c93f3c2bd69d9b998edd60f385574a5c665e79594e   (4,767,987 bytes)

python3 to_fp16.py lcnet100_h_e_bifpn_256_fp32.onnx scan-corners.onnx
# largest difference: 4.09e-03 (of a heat map value, when ONNX Runtime runs it in half precision)
# 2986407066e95f87eca37b442b5b2a06fbac62957507e555eb81fb8a503bfbc2   (2,474,761 bytes)
```

Only the model file is taken; none of the package's code is used or copied. Made with onnx 1.23.2,
onnxruntime 1.32.0 and onnxconverter-common 1.16.0.

Input `img`: one RGB picture, the photo stretched to 256 × 256, values 0–1, planar
(`[1, 3, 256, 256]`). Output `heatmap` `[1, 4, 128, 128]`: for each corner (top-left, top-right,
bottom-right, bottom-left) a likelihood 0–1 per cell. `apps/pdfcraft-android/scan/src/aligner.rs`
says how the maps are read.

Host check on 160 drawn photos of white paper on a light desk (`scan-eval --finder network
--no-refine`): within IoU 0.9 78 % without it, 88 % with it, pages missed 16 to 2; on the 897
SmartDoc 2015 frames two pages changed, both closer to the truth (IoU 0.966 to 0.983 and 0.949
to 0.987), and no page got worse.

## DocRes prompts (#304): fixtures only, no model

`docres_prompts.py` makes the fixtures that `scan/src/enhance/learned.rs` is checked against:
three drawn pages under a drawn shadow, and DocRes's own deshadowing and appearance prompts for
them, computed by the two functions copied from DocRes's `inference.py` (MIT). No model file is
made or shipped; `docs/ANDROID_SCAN_MAX_QUALITY.md` says why.

```sh
pip install opencv-python-headless numpy     # OpenCV 5.0.0, NumPy 2.5.4 when the fixtures were made
python3 tools/scan-models/docres_prompts.py apps/pdfcraft-android/scan/tests/data
```

## `export_docres.py`: DocRes, for timing on a phone only (#304)

Not a file in `assets/models/` and never one: DocRes's weights have no licence from their
authors. The script writes the network at a fixed 1 × 6 × 512 × 384 so it can be picked in
ScanLab's **Time a document model from a file** on the developer's own phone; see
`docs/ANDROID_SCAN_MAX_QUALITY.md`. It checks the weights' SHA-256 before exporting.

## Reproducing the portable Magic Pro tone tables

Use a JSON manifest containing only training pages. Each row supplies `id`, `document`, and the path to its `samples` NPZ relative to the manifest. Keep different views of one source document together. The measured split used 56 training views, seven tuning views and 37 test views.

Each archive contains `features` (int16, N×3×6), the prior registered `target` (RGB8, N×3), a boolean `valid` registration mask (N), the enhancement-only `aligned_target` (RGB8, N×3), and a `page_context` vector of three integers. Both targets use the same input sample coordinates. The enhancement-only target is observed before the final geometric deformation. The script docstring specifies the six per-channel features. The three page features come from the 48×48 pixel-centre sample grid in `magic_pro.rs`. In order, they are mean RGB range, the fraction of pixels below luma 110 scaled to 255, and mean horizontal/vertical absolute luma difference. They use integer rounding to nearest.

With NumPy and SciPy installed, run the calibration locally.

```sh
python3 tools/scan-models/fit_magic_tone.py TRAINING.json magic_pro_tone.rs --aligned-magic-pro
```

The script fits the earlier five-surface response to the registered outputs and an eight-surface response to the aligned outputs, with extra weight for ink and colour. It averages the two quantized fits using the blend selected on the tuning documents. The release contains 330 fitted coefficients and computes the three page-dependent corrections once per signal level.
