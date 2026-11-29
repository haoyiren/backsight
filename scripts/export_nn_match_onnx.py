#!/usr/bin/env python
"""Export the 64-d cosine top-2 matcher to ONNX.

Inputs:
    q   (N, 64) float32  query descriptors
    mT  (64, M) float32  map descriptors transposed (D x M)
Outputs:
    top_vals (N, 2) float32  top-2 cosine similarities
    top_idx  (N, 2) int64    corresponding map descriptor indices
"""

from __future__ import annotations

import argparse
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--output", type=Path, default=ROOT / "models" / "nn_match.onnx")
    parser.add_argument("--dim", type=int, default=64)
    parser.add_argument("--opset", type=int, default=17)
    args = parser.parse_args()

    import numpy as np
    import torch
    import torch.nn.functional as F
    from torch import nn

    class NNMatch(nn.Module):
        def forward(self, q: torch.Tensor, mT: torch.Tensor):
            qn = F.normalize(q, dim=1)
            mn = F.normalize(mT, dim=0)
            sim = qn @ mn
            vals, idx = torch.topk(sim, k=2, dim=1)
            return vals, idx

    model = NNMatch().eval()
    q = torch.rand(10, args.dim)
    mT = torch.rand(args.dim, 100)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    torch.onnx.export(
        model,
        (q, mT),
        str(args.output),
        opset_version=args.opset,
        do_constant_folding=True,
        input_names=["q", "mT"],
        output_names=["top_vals", "top_idx"],
        dynamic_axes={
            "q": {0: "num_query"},
            "mT": {1: "num_map"},
            "top_vals": {0: "num_query"},
            "top_idx": {0: "num_query"},
        },
        dynamo=False,
    )

    import onnx
    import onnxruntime as ort

    m = onnx.load(str(args.output))
    m.ir_version = 8
    onnx.save(m, str(args.output))

    sess = ort.InferenceSession(str(args.output), providers=["CPUExecutionProvider"])
    with torch.inference_mode():
        ref_vals, ref_idx = model(q, mT)
    got_vals, got_idx = sess.run(["top_vals", "top_idx"], {"q": q.numpy(), "mT": mT.numpy()})
    print("top_vals max diff", float(np.abs(ref_vals.numpy() - got_vals).max()))
    print("top_idx equal", bool(np.array_equal(ref_idx.numpy(), got_idx)))
    if not np.array_equal(ref_idx.numpy(), got_idx):
        raise SystemExit("ONNX parity check failed for top_idx")
    print(f"Saved {args.output} ({args.output.stat().st_size / 1e3:.1f} KB)")


if __name__ == "__main__":
    main()
