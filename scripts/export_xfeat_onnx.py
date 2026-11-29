#!/usr/bin/env python
"""Export the vendored XFeat network to ONNX (opset 17).

Usage:
    python scripts/export_xfeat_onnx.py --output models/xfeat.onnx

The exported graph takes ``image (1, 1, H, W)`` in [0, 1] and returns:

    descriptors   (1, 64, H/8, W/8)
    keypoint_logits (1, 65, H/8, W/8)
    heatmap       (1, 1,  H/8, W/8)
"""

from __future__ import annotations

import argparse
import sys
from pathlib import Path

import numpy as np

ROOT = Path(__file__).resolve().parents[1]


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--weights", type=Path, default=ROOT / "models" / "xfeat.pt")
    parser.add_argument("--output", type=Path, default=ROOT / "models" / "xfeat.onnx")
    parser.add_argument("--opset", type=int, default=17)
    parser.add_argument("--height", type=int, default=384)
    parser.add_argument("--width", type=int, default=640)
    args = parser.parse_args()

    import torch
    import torch.nn.functional as F

    sys.path.insert(0, str(ROOT / "third_party" / "accelerated_features"))
    from modules.model import XFeatModel  # type: ignore

    class ExportWrapper(torch.nn.Module):
        def __init__(self, net: XFeatModel):
            super().__init__()
            self.net = net

        @staticmethod
        def _unfold2d(x: torch.Tensor, ws: int = 8) -> torch.Tensor:
            b, c, h, w = x.shape
            x = x.reshape(b, c, h // ws, ws, w // ws, ws)
            x = x.permute(0, 1, 3, 5, 2, 4)
            return x.reshape(b, c * ws * ws, h // ws, w // ws)

        def forward(self, image: torch.Tensor):
            net = self.net
            with torch.no_grad():
                x = image.mean(dim=1, keepdim=True)
                x = net.norm(x)
            x1 = net.block1(x)
            x2 = net.block2(x1 + net.skip1(x))
            x3 = net.block3(x2)
            x4 = net.block4(x3)
            x5 = net.block5(x4)
            x4 = F.interpolate(x4, (x3.shape[-2], x3.shape[-1]), mode="bilinear")
            x5 = F.interpolate(x5, (x3.shape[-2], x3.shape[-1]), mode="bilinear")
            feats = net.block_fusion(x3 + x4 + x5)
            heatmap = net.heatmap_head(feats)
            keypoints = net.keypoint_head(self._unfold2d(x, ws=8))
            return feats, keypoints, heatmap

    net = XFeatModel().eval()
    state = torch.load(str(args.weights), map_location="cpu", weights_only=True)
    net.load_state_dict(state)
    wrapper = ExportWrapper(net).eval()

    dummy = torch.rand(1, 1, args.height, args.width)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    torch.onnx.export(
        wrapper,
        dummy,
        str(args.output),
        opset_version=args.opset,
        do_constant_folding=True,
        input_names=["image"],
        output_names=["descriptors", "keypoint_logits", "heatmap"],
        dynamic_axes={
            "image": {0: "batch", 2: "height", 3: "width"},
            "descriptors": {0: "batch", 2: "h", 3: "w"},
            "keypoint_logits": {0: "batch", 2: "h", 3: "w"},
            "heatmap": {0: "batch", 2: "h", 3: "w"},
        },
        dynamo=False,
    )

    import onnx

    model = onnx.load(str(args.output))
    model.ir_version = 8
    onnx.save(model, str(args.output))

    # Numeric sanity check against the reference wrapper.
    import onnxruntime as ort

    sess = ort.InferenceSession(str(args.output), providers=["CPUExecutionProvider"])
    probe = torch.rand(1, 1, 352, 640)
    with torch.inference_mode():
        ref = [t.cpu().numpy() for t in wrapper(probe)]
    got = sess.run(["descriptors", "keypoint_logits", "heatmap"], {"image": probe.numpy()})
    for name, a, b in zip(["descriptors", "keypoint_logits", "heatmap"], ref, got):
        diff = float(np.abs(a - b).max())
        print(f"{name:16s} shape={a.shape} max_abs_diff={diff:.3e}")
        if diff > 1e-4:
            raise SystemExit(f"ONNX parity check failed for {name}: {diff}")
    print(f"Saved {args.output} ({args.output.stat().st_size / 1e6:.1f} MB)")


if __name__ == "__main__":
    main()
