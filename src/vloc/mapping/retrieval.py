"""ResNet50-GeM global descriptor retrieval."""

from __future__ import annotations

from pathlib import Path

import cv2
import numpy as np

from ..config import RetrievalConfig
from ..image_io import read_image, resize_long_side
from ..logging_utils import get_logger

logger = get_logger(__name__)


class GeMRetriever:
    def __init__(self, cfg: RetrievalConfig):
        import torch
        from torchvision.models import ResNet50_Weights, resnet50

        self.cfg = cfg
        self.torch = torch
        self.device = torch.device(cfg.device if cfg.device != "cuda" or torch.cuda.is_available() else "cpu")
        try:
            model = resnet50(weights=ResNet50_Weights.IMAGENET1K_V2)
        except Exception as exc:
            logger.warning("Could not load ResNet50 weights (%s); retrieval disabled", exc)
            raise
        self.backbone = torch.nn.Sequential(*list(model.children())[:-2]).to(self.device).eval()
        self.mean = torch.tensor([0.485, 0.456, 0.406], device=self.device).view(1, 3, 1, 1)
        self.std = torch.tensor([0.229, 0.224, 0.225], device=self.device).view(1, 3, 1, 1)
        self.p = float(cfg.gem_p)

    def _preprocess(self, path: Path):
        img = read_image(path, grayscale=False)  # BGR
        img = cv2.cvtColor(img, cv2.COLOR_BGR2RGB)
        img, _, _ = resize_long_side(img, self.cfg.input_long_side)
        x = self.torch.from_numpy(np.ascontiguousarray(img)).to(self.device).float() / 255.0
        return x.permute(2, 0, 1)[None]

    def embed(self, paths: list[Path]) -> np.ndarray:
        vectors = []
        with self.torch.inference_mode():
            for path in paths:
                batch = (self._preprocess(path) - self.mean) / self.std
                feats = self.backbone(batch)
                gem = feats.clamp(min=1e-6).pow(self.p).mean(dim=(2, 3)).pow(1.0 / self.p)
                gem = self.torch.nn.functional.normalize(gem, dim=1)
                vectors.append(gem.detach().cpu().numpy())
        return np.concatenate(vectors, axis=0).astype(np.float32)

    def retrieve(self, paths: list[Path], names: list[str], topk: int) -> dict[str, list[str]]:
        desc = self.embed(paths)
        sims = desc @ desc.T
        np.fill_diagonal(sims, -np.inf)
        out: dict[str, list[str]] = {}
        k = min(topk, len(names) - 1)
        if k <= 0:
            return out
        top = np.argsort(-sims, axis=1)[:, :k]
        for i, name in enumerate(names):
            out[name] = [names[j] for j in top[i]]
        return out
