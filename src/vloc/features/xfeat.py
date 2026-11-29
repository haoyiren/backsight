"""XFeat extractor backed by the official PyTorch implementation.

The official code is vendored under ``third_party/accelerated_features``
(Apache-2.0).  We keep it as a backend instead of copying the network so that
the PC pipeline and the future ONNX phone pipeline share exactly the same
weights and preprocessing.
"""

from __future__ import annotations

import sys
from pathlib import Path

import numpy as np

from ..config import XFeatConfig
from ..image_io import resize_long_side
from ..logging_utils import get_logger
from ..types import Features

logger = get_logger(__name__)


def _import_official(third_party: str | Path):
    third_party = Path(third_party)
    modules_root = third_party
    if not (modules_root / "modules" / "xfeat.py").exists():
        raise FileNotFoundError(
            f"XFeat source not found at {modules_root}. "
            "Run scripts/setup_env.sh or clone verlab/accelerated_features."
        )
    if str(modules_root) not in sys.path:
        sys.path.insert(0, str(modules_root))
    from modules.xfeat import XFeat as OfficialXFeat  # type: ignore

    return OfficialXFeat


class XFeatExtractor:
    """Sparse XFeat keypoints + descriptors."""

    def __init__(self, cfg: XFeatConfig, third_party: str | Path, weights: str | Path):
        import torch

        self.cfg = cfg
        self.torch = torch
        self.device = torch.device(
            cfg.device if cfg.device != "cuda" or torch.cuda.is_available() else "cpu"
        )
        if cfg.device == "cuda" and self.device.type != "cuda":
            logger.warning("CUDA requested but unavailable; falling back to CPU")
        official_cls = _import_official(third_party)
        self.net = official_cls(weights=str(weights), top_k=cfg.max_keypoints_map,
                                detection_threshold=cfg.detection_threshold)
        self.net.dev = self.device
        self.net.net.to(self.device).eval()
        logger.info("XFeat loaded on %s (weights=%s)", self.device, weights)

    def extract(self, image: np.ndarray, max_keypoints: int | None = None) -> Features:
        """Extract features from a grayscale uint8 image.

        Keypoints are returned in the original image coordinate frame.
        """
        if image.ndim == 3:
            raise ValueError("XFeatExtractor expects a grayscale (H, W) image")
        max_keypoints = int(max_keypoints or self.cfg.max_keypoints_map)
        h, w = image.shape[:2]
        resized, sx, sy = resize_long_side(image, self.cfg.long_side)
        tensor = (
            self.torch.from_numpy(np.ascontiguousarray(resized))
            .to(self.device)
            .float()[None, None]
            / 255.0
        )
        with self.torch.inference_mode():
            out = self.net.detectAndCompute(
                tensor,
                top_k=max_keypoints,
                detection_threshold=self.cfg.detection_threshold,
            )[0]
        kpts = out["keypoints"].detach().cpu().numpy()
        scores = out["scores"].detach().cpu().numpy()
        descs = out["descriptors"].detach().cpu().numpy()

        kpts = kpts * np.array([sx, sy], dtype=np.float32)
        border = float(self.cfg.border)
        valid = (
            (kpts[:, 0] >= border)
            & (kpts[:, 0] <= w - 1 - border)
            & (kpts[:, 1] >= border)
            & (kpts[:, 1] <= h - 1 - border)
        )
        return Features(
            keypoints=kpts[valid],
            scores=scores[valid],
            descriptors=descs[valid],
            image_size=(w, h),
        )
