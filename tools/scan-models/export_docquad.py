"""Write fine-tuned DocQuadNet weights back into the pinned scan-edges.onnx graph.

The fine-tuning ran the network's own ONNX graph in PyTorch, one parameter per floating-point
initializer with at least one dimension, saved as `params.p<i>` where i is the initializer's
index in the graph. This script puts each one back in place, in the dtype the graph stores
(float16), so the nodes, inputs and outputs stay exactly those of the original file.

usage: python3 export_docquad.py ORIGINAL.onnx CHECKPOINT.pt OUT.onnx
"""
import sys

import numpy as np
import onnx
import onnxruntime as ort
import torch
from onnx import numpy_helper


def main(original, checkpoint, out):
    model = onnx.load(original)
    weights = torch.load(checkpoint, map_location="cpu")
    inits = model.graph.initializer
    done = 0
    for key, tensor in weights.items():
        if not key.startswith("params.p"):
            continue
        init = inits[int(key[len("params.p"):])]
        old = numpy_helper.to_array(init)
        new = tensor.numpy().astype(old.dtype)
        assert new.shape == old.shape, (init.name, new.shape, old.shape)
        init.CopyFrom(numpy_helper.from_array(new, init.name))
        done += 1
    onnx.checker.check_model(model)
    onnx.save(model, out)
    x = np.random.default_rng(0).random((1, 3, 256, 256), np.float32)
    before = ort.InferenceSession(original, providers=["CPUExecutionProvider"]).run(None, {"input": x})
    after = ort.InferenceSession(out, providers=["CPUExecutionProvider"]).run(None, {"input": x})
    print(f"{done} weights replaced; outputs moved by {[float(np.abs(a - b).max()) for a, b in zip(before, after)]}")


if __name__ == "__main__":
    main(*sys.argv[1:4])
