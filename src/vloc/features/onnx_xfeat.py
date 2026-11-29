"""ONNX Runtime XFeat backend.

The exported graph intentionally returns the raw dense outputs
(``descriptors``, ``keypoint_logits``, ``heatmap``).  Sparse keypoint selection
(NMS + top-k + bicubic sampling) is done here in torch so it is bit-for-bit
comparable with the PyTorch reference.  The same post-processing is what the
phone port must implement.
"""

from __future__ import annotations

from pathlib import Path

import cv2
import numpy as np

from ..config import XFeatConfig
from ..image_io import resize_long_side
from ..types import Features


class OnnxXFeatExtractor:
    def __init__(self, cfg: XFeatConfig, onnx_path: str | Path, device: str = "cpu"):
        import onnxruntime as ort
        import torch

        self.cfg = cfg
        self.torch = torch
        self.device = torch.device(device if device != "cuda" or torch.cuda.is_available() else "cpu")
        so = ort.SessionOptions()
        so.graph_optimization_level = ort.GraphOptimizationLevel.ORT_ENABLE_ALL
        self.session = ort.InferenceSession(
            str(onnx_path), sess_options=so, providers=["CPUExecutionProvider"]
        )
        self.input_name = self.session.get_inputs()[0].name
        self.output_names = [o.name for o in self.session.get_outputs()]

    def _preprocess(self, image: np.ndarray):
        resized, sx, sy = resize_long_side(image, self.cfg.long_side)
        rh_img, rw_img = resized.shape[:2]
        step = int(self.cfg.require_divisible_by)
        _h = max(step, (rh_img // step) * step)
        _w = max(step, (rw_img // step) * step)
        if (_h, _w) != (rh_img, rw_img):
            resized = cv2.resize(resized, (_w, _h), interpolation=cv2.INTER_LINEAR)
        rh = rh_img / float(_h)
        rw = rw_img / float(_w)
        inp = resized.astype(np.float32)[None, None] / 255.0
        return inp, (sx, sy), (rh, rw)

    def extract(self, image: np.ndarray, max_keypoints: int | None = None) -> Features:
        import torch
        import torch.nn.functional as F

        if image.ndim == 3:
            raise ValueError("OnnxXFeatExtractor expects a grayscale (H, W) image")
        max_keypoints = int(max_keypoints or self.cfg.max_keypoints_map)
        h, w = image.shape[:2]
        inp, (sx, sy), (rh, rw) = self._preprocess(image)
        outs = self.session.run(self.output_names, {self.input_name: inp})
        named = dict(zip(self.output_names, outs))
        dense = torch.from_numpy(named["descriptors"]).to(self.device).float()
        logits = torch.from_numpy(named["keypoint_logits"]).to(self.device).float()
        heat = torch.from_numpy(named["heatmap"]).to(self.device).float()

        B, _, fh, fw = logits.shape
        # 65 logits -> softmax -> drop dustbin -> fold 8x8 cells to full resolution
        hm = torch.softmax(logits, dim=1)[:, :64]
        hm = (
            hm.permute(0, 2, 3, 1)
            .reshape(B, fh, fw, 8, 8)
            .permute(0, 1, 3, 2, 4)
            .reshape(B, 1, fh * 8, fw * 8)
        )
        k = int(self.cfg.nms_kernel)
        pad = k // 2
        local_max = F.max_pool2d(hm, kernel_size=k, stride=1, padding=pad)
        pos = (hm == local_max) & (hm > self.cfg.detection_threshold)
        kp = pos[0, 0].nonzero()[:, [1, 0]]  # (x, y) full-res of the resized image
        if len(kp) == 0:
            return Features(np.zeros((0, 2)), np.zeros(0), np.zeros((0, 64)), (w, h))

        H2, W2 = hm.shape[-2:]
        x = kp[:, 0].float()
        y = kp[:, 1].float()
        nearest = hm[0, 0, y.long(), x.long()]
        grid = torch.stack(
            [2.0 * x / max(W2 - 1, 1) - 1.0, 2.0 * y / max(H2 - 1, 1) - 1.0], dim=-1
        )[None, None]
        reliability = F.grid_sample(
            heat, grid, mode="bilinear", align_corners=False
        ).reshape(-1)
        scores = nearest * reliability
        valid = scores > 0
        kp, scores = kp[valid], scores[valid]

        order = torch.argsort(-scores)[:max_keypoints]
        kp, scores = kp[order], scores[order]

        dense = F.normalize(dense, dim=1)
        grid = torch.stack(
            [2.0 * kp[:, 0].float() / max(W2 - 1, 1) - 1.0,
             2.0 * kp[:, 1].float() / max(H2 - 1, 1) - 1.0],
            dim=-1,
        )[None, None]
        descs = F.grid_sample(dense, grid, mode="bicubic", align_corners=False)
        descs = F.normalize(descs.permute(0, 2, 3, 1).reshape(-1, 64), dim=-1)

        kp = kp.detach().cpu().numpy().astype(np.float32)
        kp *= np.array([rw * sx, rh * sy], dtype=np.float32)
        scores = scores.detach().cpu().numpy().astype(np.float32)
        descs = descs.detach().cpu().numpy().astype(np.float32)

        border = float(self.cfg.border)
        keep = (
            (kp[:, 0] >= border)
            & (kp[:, 0] <= w - 1 - border)
            & (kp[:, 1] >= border)
            & (kp[:, 1] <= h - 1 - border)
        )
        return Features(kp[keep], scores[keep], descs[keep], (w, h))
