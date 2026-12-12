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
python3 to_fp16.py docquad.onnx docquad-fp16.onnx
# f5bf500c0ab7482ebd9e949c7cfcd3c9f43dcef619baa8e41e0f83e88a3f9880   (6,700,744 bytes; the
# upstream weights, before the fine-tuning below)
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

### Fine-tuned for close-ups

The upstream network was taught on pages seen whole. On close-ups, where the frame cuts the page,
it often took a table, a picture or a coloured panel printed on the page for the page itself. On
the owner's 24 validation close-ups (corners tapped on a phone, or conservative crops of the paper
reviewed by eye) its pages scored a mean IoU of 0.855, against 0.964 for the whole photo.

PdfCraft fine-tuned the same network, every weight, from the upstream weights, on 39,000 drawn
photos with exact corners: 32,000 of a page and 7,000 with none. The pages are clean DocLayNet
v1.2 pages (CDLA-Permissive-1.0) and IRS prior-year forms, some with coloured panels, frames and
pictures printed on them, about 3,000 made long and narrow (1.8 to 3.6 times as tall as wide,
like a receipt: squeezed across, or one column with blank paper either side), placed in
perspective on drawn desks, cloth, wood, other papers and clutter, then lit unevenly, shadowed,
blurred, noised and JPEG-compressed. Most stand nearly upright; about one in five is turned by up
to 45°, and one in eight by a further quarter turn. Half are close-ups cut by the frame, 15 %
pages that cover the whole frame and 35 % whole pages, so it does not forget what it knew. A
corner outside the frame is taught at the nearest point of the page's visible outline. The
photos with no page are desks, cloth, wood and clutter, and frames of one colour (plain, finely
patterned or grainy), of two halves or of a gradient: there the maps must stay empty. Three
photos in ten are shown as `detect.rs`'s turned looks show them (turned by ±30°, ±60° or ±90°
about the centre, shrunk to fit, on black), since the app turns a photo when its first look is
unsure: taught without them, the network took a plain frame turned on black for a page. Loss:
binary cross-entropy against Gaussian corner maps (σ 1.5 cells, peaks weighted 21 times) plus
half the page map's; AdamW, learning rate 2e-4 with a cosine decay, batch 32, 2,000 steps,
photos flipped left to right half the time. Of the checkpoints kept every 250 steps from step
1,000 on, step 1,750 scored best on the 24 validation close-ups and was kept; it finds a page in
some turned look of 3 of 150 drawn check photos with no page (the upstream network: 2).
`export_docquad.py` writes it into the pinned file.

```sh
python3 export_docquad.py docquad-fp16.onnx step-1750.pt scan-edges.onnx
# 8b5488425f8ab6ccc0186abcbe9492967afb64c1c20a08d6c6f40cd9a4e9c1e7   (6,700,744 bytes)
```

`detect.rs` also puts a corner within 3 % of the photo's border on the border (`ONTO_BORDER`):
when the page runs past the frame the network sets its corners about 1 % inside it. And a turned
look whose page is the whole photo finds nothing (`whole_photo`): turned, the photo is a rectangle
on black whose outline is a sheet's, and on one drawn receipt of the gate the fine-tuned network
took it at confidence 0.71, ending the search before the look that found the receipt.

| Mean IoU (share ≥ 0.9) | upstream | fine-tuned | a reference scanner's finder | the whole photo |
| --- | --- | --- | --- | --- |
| 24 validation close-ups | 0.855 (58 %) | 0.964 (83 %) | 0.961 (88 %) | 0.964 (88 %) |
| 24 test close-ups | 0.853 (58 %) | 0.972 (92 %) | 0.949 (88 %) | 0.945 (75 %) |
| 12 test photos of open books | 0.805 (17 %) | 0.809 (25 %) | 0.811 (25 %) | 0.864 (25 %) |
| 67 SmartDoc 2015 frames | 0.958 | 0.956 | 0.874 | |
| `scan-eval --synthetic 200 --size 800x1066 --second-look` | 0.987 | 0.991 | | |

The whole photo is what the app keeps when nothing is found. The close-ups' corners were tapped on
a phone or are conservative crops of the paper reviewed by eye. On the 200 drawn photos 15 pages
came out better by more than 0.01 and 7 worse, one of them a receipt (IoU 1.0 to 0.38); by kind,
receipts 0.987 to 0.978, light 1.000 to 0.998, shadows 0.973 to 0.987, books 0.975 to
0.987, desks 0.988 to 0.999.

Test photos were never used for training or for choosing; the pages drawn for training are kept
apart, by file hash, from those of the 600 drawn check photos with a page.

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

The bundled file is that network fine-tuned: 4,000 steps on pairs of phone photos and flat scans
of the same pages (the Real5 set), each pair's target grid fitted to the original network's
frame, with the original network kept as a teacher (L1 weight 0.1). The fine-tuned checkpoint is
written by the same two scripts:

```sh
python3 export_uvdoc.py uvdoc-real5-last.pkl uvdoc.onnx
# largest difference between the ONNX graph and the NumPy forward pass: 4.76e-07
python3 to_fp16.py uvdoc.onnx scan-flatten.onnx
# 19ce8e512df220c948295c4f1b3aa3d144ed4486ec3fb6452fce7f46139416f6   (15,803,619 bytes)
```

On 77 held-out photos (never trained on), with the page found by its true corners and every
result lined up with the real flat scan: text-line bend 1.76 px (the original network 1.94),
leftover curl after alignment 9.35 px (9.61) and MS-SSIM 0.716 (0.706).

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

## Reproducing the portable Pro Scan tone tables

Use a JSON manifest containing only training pages. Each row supplies `id`, `document`, and the path to its `samples` NPZ relative to the manifest. Keep different views of one source document together. The measured split used 56 training views, seven tuning views and 37 test views.

Each archive contains `features` (int16, N×3×6), the prior registered `target` (RGB8, N×3), a boolean `valid` registration mask (N), the enhancement-only `aligned_target` (RGB8, N×3), and a `page_context` vector of three integers. Both targets use the same input sample coordinates. The enhancement-only target is observed before the final geometric deformation. The script docstring specifies the six per-channel features. The three page features come from the 48×48 pixel-centre sample grid in `pro_scan.rs`. In order, they are mean RGB range, the fraction of pixels below luma 110 scaled to 255, and mean horizontal/vertical absolute luma difference. They use integer rounding to nearest.

With NumPy and SciPy installed, run the calibration locally.

```sh
python3 tools/scan-models/fit_pro_scan_tone.py TRAINING.json pro_scan_tone.rs --aligned-pro-scan
```

The script fits the earlier five-surface response to the registered outputs and an eight-surface response to the aligned outputs, with extra weight for ink and colour. It averages the two quantized fits using the blend selected on the tuning documents. The release contains 330 fitted coefficients and computes the three page-dependent corrections once per signal level.


## `scan-pro-grid.onnx`, `scan-pro-edge.onnx`: Pro Scan's own network

PdfCraft's own model (MIT OR Apache-2.0), trained on pairs of phone photos and flat-bed scans of
the same pages; the goal of every pair is the flat scan, never another scanner app's output. The
page's light is evened out first (`scan/src/pro_light.rs`); the grid network then reads a
256 × 256 copy and answers with a bilateral grid (`grid` `[1, 96, 16, 16]`: 12 matrix entries ×
8 brightness levels, 16 × 16 places), and the edge network (`luma` `[1, 1, H, W]` → `residual`
of the same size; H and W multiples of 4) sharpens stroke edges: three 3 × 3 layers on the
lightness, beside a branch that also reads a 4 × 4 averaged copy (three 3 × 3 layers there, about
20 pixels of view), upsampled and added. `scan/src/pro_model.rs` runs both, in bands of 256 rows
with 24 rows of margin, padded to multiples of 4, and holds the guide's constants, which belong
to these two files. Both are stored as 16-bit floats and were checked in rten 0.26 against the
32-bit network (largest difference 0.0026).

A phone photo's own pixels. The app runs the edge network on the photo at full size, where every
pixel carries the camera's grain and the paper's relief; the training pages are 512 pixels, where
both were averaged away, and the steep tone curve turned them into dots (1,033 dark marks that are
not on the page for every 1,000 marks of print, on the test pages made like a phone's full-size
photos). So the last round of training put them back on the input only, the scan staying the goal:
on 70 % of the pairs, grain at the network's own pixels (luma and colour noise, larger on light
areas, then JPEG), and on half of those paper fibres and a soft ripple, more on paper than on ink.
A rule after the network (a small mark stays only if the photo shows it clearly darker than the
paper) took the dots away too, but also dots of real writing in small faint print, and fewer words
were read; the network tells them apart. Through the app's own Rust: dots not on the page 43 → 30
for every 1,000 marks of print on the test photos, 1,033 → 290 on the phone-like ones, 30 → 14 on
chat-compressed ones; small dots of writing (periods, i-dots, Arabic zeros) kept 99.7 % → 99.6 %
(one 6-pixel dot lost on one page); character errors over all the text 0.323 → 0.306.

Raking light. Paper lit from the side shows many thin parallel ridges, each a bright edge beside a
dark one; the edge network saw 7 × 7 pixels and had only learnt from whole pages at 384 pixels,
where that relief is averaged away, so on such pages it still turned the dark sides into streaks
of dots. The present network has the wider branch above and was trained on 384-pixel crops of the
photos at their own size (3,321 crops of Real5 pages, every capture of each page; the grid still
reads the whole page), with paired ridges and troughs, the camera's grain, its sharpening and JPEG
put on the input only, the scan's black level measured at the crop's own size, and a share of the
old whole-page pairs kept. On a raking-lit test page's textured patch, dark pixels 5.42 % → 0.35 %
(a reference scanner's matching filter: 5.89 %); on test pages made like a phone's sharpened
full-size photos, dots not on the page 2,585 → 524 for every 1,000 marks of print; faint print
kept on the weakest pages 0.70 → 0.81; character errors on the 13 pages the OCR reads (English
text) 0.056 → 0.059 on the photos and 0.078 → 0.077 on the phone-like copies. It costs time: the
edge network on a 4000 × 3000 page takes 0.83 s instead of 0.40 s on four cores of an M-series
Mac, and the whole Pro Scan 1.2 s instead of 0.8 s.

Coloured ink. The goal darkens ink but keeps its hue. The training above only punished ink that
came out lighter than the goal, so coloured pens learnt to go nearly black: median lightness 15.5
on the test pages' coloured ink, where the scan has 44.5. The present network was trained further
with a two-sided term on the goal's coloured ink, a fifth of the crops picked on coloured ink,
crops on light the flattening left on plain paper, and a term against colour on the goal's
neutral black ink. On the 18 test pages with coloured ink, median lightness 15.5 → 23.1 (a
reference scanner's matching filter: 2.9) and colour kept 0.60 → 0.63 of the scan's; black ink
that comes out coloured stays at 0.3 %; character errors on the 13 readable pages 0.059 → 0.057
on the photos and 0.077 → 0.071 on the phone-like copies; page 4's textured patch 0.35 % → 0.11 %.
Plain paper left grey goes 0.50 % → 0.59 % of its area (0.87 % before these networks).

Printed fills. The light step closes away anything narrower than 15 pixels of its 512 × 512 copy;
a grey band or a shaded table column wider than that stayed in the light as a dim patch, was taken
for shadow and lifted to white, or to a white blotch inside a grey box. For Pro Scan the light step
now also keeps out of the light every patch enclosed all round by sharp steps in the text-free
light, darker than the light just outside it (under 93 %), clear of the page's edge and no larger
than 3 % of the page, and fills it from the paper around it, as it does pictures. A shadow's edge
is soft and a beam of light runs to the page's edge, so neither is enclosed. On the test pages it
changes four pages, on the fills only (characters, dots and faint print unchanged): colour
difference from the scan there 33.7 → 23.7 (a drawing's pale shirt), 30.2 → 24.6 (grey boxes),
25.1 → 18.3 and 25.0 → 29.6 (a grey square, phone-like and photo). Larger patches are left as they
were: nothing inside one says how the light falls across it, and a picture's background covering a
third of a page came out darker than the scan. Color Boost and Remove Shadows keep the light step
without it (Color Boost's network turned the kept fills darker than the scan).

Flash spots. The light step darkens by 0.6 at most, and a flash spot is lit up to three times the
paper: the spot stayed brighter than the paper around it, the network took the spot for the paper
and turned the paper around it grey, a ring. A flash's glare lies on top of the page, on the ink
as on the paper, so Pro Scan now takes it away where the light passes 1 / 0.6 of the paper's level
(wholly from 1 / 0.45): each channel's light over the paper outside the spot and its halo (paper
lit over 1 / 0.95 of the level, and 31 pixels of the 512 × 512 copy around it) is carried in under
the spot, the difference is subtracted and the rest evened. That takes the flash's colour too (a
bluish flash on yellowish paper, darkened by a gain alone, came out a blue-grey blob). On the test
pages paper left grey goes 0.62 % → 0.45 % (phone-like 0.54 % → 0.37 %; the reference scanner
4.59 %), ink spilling onto paper 14.3 → 12.2 (19.3 → 16.3), dark specks on phone-like pages 83.7 →
67.0, characters equal (weighted error 0.0572 → 0.0580, phone-like 0.0715 → 0.0706). Faint print
under a flash comes out lighter than the ring version drew it (page 22: 0.81 → 0.69 of its faint
strokes kept): the glare had washed it out in the photo, and the earlier network darkened it only
because the spot was brighter than its paper. Pages without a flash are unchanged; a 12 MP page
with one takes about 0.1 s longer. Color Boost and Remove Shadows keep the light step as it was.

On the 40 held-out test pages (`benchmark/score.py`), against a reference scanner's matching filter
in brackets: character errors 0.172 (0.237), stroke match with the scan 0.759 ink F1 (0.657), paper
noise 0.013 (0.830). No finish runs after the network (`ScanFilters`): its curve cost 0.05 ink F1
and greyed coloured marks (colour kept 0.73 → 0.45).

The training repository trains it with `qa/native/native_train.py` (from `magic-pro-grain-v1`, then
`magic-pro-native-v2`, then `--lite`: `magic-pro-native-lite-v1`, then `--colour-weight 3
--colour-picks 0.2` and, from that, `--residue-picks 0.15 --black-weight 3`: checkpoint
`magic-pro-native-r2-v1`, step 1250) and exports
it with `qa/native/export_native.py CKPT OUT_DIR`, which writes both ONNX files and a
`manifest.json` with the guide.

## `scan-color-grid.onnx`: Color Boost's own network

PdfCraft's own model (MIT OR Apache-2.0), the same design as Pro Scan's grid network and trained
the same way, on phone photos paired with flat-bed scans of the same pages (Real5), never on
another scanner app's output. It keeps colour where Pro Scan makes print black. There is no edge
network: the light-evened page (`pro_light.rs`) is read at 256 × 256, the grid
(`[1, 96, 16, 16]`) is sliced with the colour guide held in `pro_model.rs` (`COLOR_GUIDE`), and the
result is rounded half to even, as the training render does. Stored as 16-bit floats (713,973
bytes) and checked in rten against the 32-bit network; the Rust page differs from the training
render by 0.12 of a level on average.

The training repository exports it with `qa/export_color.py CKPT OUT_DIR` (checkpoint
`color-boost-hot-v3`, step 1000), which writes the ONNX file and a `manifest.json` with the guide.

Flash spots. A strong flash spot (light over 1.6 × the paper level, fully from 1.8 ×) flattens the
print under it, and the network turns much of that print into paper. Inside such a spot only,
`keep_flash_ink` reads each stroke back from the light-evened photo: a pixel's place between the
darkest and lightest light within 0.4 % of the page's long side sets how dark it should be, where
the light there spans more than a fifth of the lightest. A grain guard stops a glittering spot's
grain from turning into grey blobs round the print: the pixel must be darker than the paper next
to it by over twice the photo's grain (what a 3 × 3 median takes away, measured over twice that
reach). That paper is found as a closing over three times the reach (the lightest near, then the
darkest near that): a stroke has paper on both sides, but the dark side of a beam of light's sharp
edge does not, so no dark line is drawn along it. Every setting was chosen on held-out Real5 pages
the network never trained on, 38 with strong flash spots and 39 brightly lit, never the test pages
(the closing also on 40 with shadows, with Remove Shadows).

On the 40 held-out test pages, against a reference scanner's matching filter in brackets:
character errors 0.143 (0.231), ink F1 0.732 (0.736), paper noise 0.067 (0.788), colour
difference 32.9 dE (42.1). Inside flash spots (8 pages) ink F1 0.643 (0.649), recall 0.878
(0.804); on light streaks (5 pages) 0.715 (0.694); outside the spots 0.685 (0.499). About 400 ms
a page on an M-series Mac.

## `scan-book-ready.onnx`: the book scene's page-ready networks

PdfCraft's own model (MIT OR Apache-2.0, 690,517 bytes, 32-bit floats). In the book scene the
camera takes a 16 × 16 grey sample of the view's middle three quarters (12.5 % to 87.5 % each way) every 100 ms (`BookTurn.java`), and
`scan/src/book_ready.rs` asks two small networks, once per sample, how sure they are that a turned
page lies ready:

- the frame network sees one sample as four maps (the sample less its mean, and how much each
  cell changed from 1, 3 and 10 samples back), so it knows where the view moves, not only how
  much: a hand at the edge holding a still page is not a turn;
- the sequence network (two seeds, averaged) sees the same and remembers the last 30 samples
  (3 s), so it knows the turn's sweep from the settling after it. Its memories go in and out of
  the file (`past` `[2, 48, 30]`, `memory` `[2, 48]`); Rust keeps them.

Both also get 25 motion numbers (mean, median and 90th percentile step from 1, 2, 3, 5, 10 and
20 samples back, the largest and mean step over the last 3, 5 and 8 samples, how much print the
view shows; each as log(1 + x)), normalised inside the file. The shutter fires when the mean of
the two chances, smoothed (half the newest), has stayed at 0.7 or more for 4 samples, the view
differs from the last photo by more than 4, and the chance has dropped under 0.2 since that photo
(the networks saw a turn), so a hand moving over the same page does not take it twice.

Trained on 27 of the 37 videos of PUCIT Page Turns (people turning the pages of books with a phone
over them; each video's still spans marked by hand); the other 10 were never trained or tuned on.
The shutter's settings were chosen on the 27 (each video's chances from networks that did not
train on it). Run one sample at a time as in the app, on the 10 held-out videos (208 pages):

| | pages caught | photos outside a still span | second photos of one page |
|---|---|---|---|
| these networks | 195 (93.8 %) | 7 | 2 |
| the stillness rule before (0.6 s still) | 155 (74.5 %) | 22 | 5 |
| a reference scanner's page-turn network, same pace | 97 (46.6 %) | 19 | 1 |

On the 27 training videos, with networks that had not seen each video: 516 of 555 (93.0 %), 12
outside, 4 second photos. Most photos outside a span are flat pages taken up to half a second
before or after its marked edge. The median photo comes 0.7 s after a page comes to rest.
`book_ready.rs` gives the same chances as the training code to within float rounding. Without the
file the shutter keeps the stillness rule.

The training repository writes the file with `qa/export_book_ready.py FRAME.pt SEQ.pt OUT.onnx`.

## Remove Shadows: PdfCraft's own, no model file

Remove Shadows (`scan/src/remove_shadows.rs`) needs no network and no learned file. The page's light is
found as Pro Scan's light removal finds it (`pro_light.rs`, on a 512 × 512 copy): from the
brightest channel for its brightness, and from each of red, green and blue over the same paper
for its colour, read only at a coarse scale (a 128 × 128 copy blurred by 10 pixels) so that a
coloured box on the page is not taken for a coloured light. Each channel is divided by its light
(lifted up to 10 times, a channel's lift within 30 % of the brightness's), and paper at 75 % of its
level or lighter comes out white where a shadow was lifted twice or more (the lift raises the
paper's grain with it), at 90 % where the page was lit (a firm white there eats the grey edges of
thin print, and small text reads broken), in proportion between.

A photo's print is greyer than a scan's (the lens's blur and stray light), unevenly over the page.
So last, in each square of 1/16 of the page's longer side, the darkest print (the mean of red,
green and blue, blurred by one pixel) is taken towards 15 % of white by scaling every pixel's
distance from white, at most 3 times. That distance is the brightest channel's, so a strong colour
(a red bar, dark by its mean) keeps its colour.

Where a flash lit the page (its light over 1.6 times the paper's), dividing the light out fades
the print inside the spot. There the print is kept as Color Boost keeps it
(`pro_model::keep_flash_ink`), with the light already found: on 38 held-out flash photos the
print's F1 inside the spot goes from 0.43 to 0.63, the rest of the page unchanged.

Every setting was chosen on 40 held-out Real5 photos with shadows and 38 with a flash spot (one
page per document, none that any of our models trained on, never the test pages), against
flat-bed scans of the same pages. Keeping photographs on the page out of the white point and of
the print's darkening (`photo_mask`) was tried and made the words read worse, so it is not used.
The white point's two ends were chosen on those 40 shadowed photos and on 60 more held-out Real5
photos without a shadow (also one page per document), reading words with tesseract against the
scan's: one white of 75 % read 0.530 and 0.438 word F1 there, 90 % where lit and 75 % in a deep
shadow 0.563 and 0.515. A white of 90 % everywhere showed the grain of a lifted shadow, 95 % where
lit read no better and left more grain, and a soft white only beside print read worse.
The reference scanner's shadow removal, and an earlier one that followed it step by step
(`shadow_features.rs`, removed), no longer take part.

On the 40 held-out test pages, against a reference scanner's matching filter in brackets:
ink F1 0.787 (0.751), paper noise 0.015 (0.662), grey paper's colour 0.82 (1.20), colour
difference 26.5 dE (37.0); inside flash spots (8 pages) ink F1 0.675 (0.648), on light streaks
(5 pages) 0.694 (0.690); words read 0.646 word F1 (0.641). About 230 ms a page of 1.8 megapixels on an M-series
Mac; the light's blurs and medians were made faster for it (the same results to the bit, Pro
Scan's light removal included).
