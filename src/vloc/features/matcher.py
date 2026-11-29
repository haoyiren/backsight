"""Descriptor matching used on the PC and mirrored by the phone.

Two backends are provided:

* :class:`CosineMatcher` - top-2 cosine nearest neighbours with a Lowe ratio
  test.  This is the exact algorithm the phone runs against ``map.bin``.
* :class:`LighterGlueMatcher` - XFeat-specific LightGlue used for the slower
  but more reliable server-side map building.
"""

from __future__ import annotations

import sys
from pathlib import Path

import numpy as np

from ..logging_utils import get_logger
from ..types import Features

logger = get_logger(__name__)


def _to_torch(descriptors: np.ndarray, device: str):
    import torch

    dev = torch.device(device if device != "cuda" or torch.cuda.is_available() else "cpu")
    return torch.from_numpy(np.ascontiguousarray(descriptors, dtype=np.float32)).to(dev), dev


def cosine_top2(
    query: np.ndarray,
    database: np.ndarray,
    device: str = "cuda",
    chunk_size: int = 8192,
) -> tuple[np.ndarray, np.ndarray, np.ndarray, np.ndarray]:
    """Return ``best_idx, second_idx, best_sim, second_sim`` per query row."""
    query = np.asarray(query, dtype=np.float32)
    database = np.asarray(database, dtype=np.float32)
    n = len(query)
    if n == 0 or len(database) == 0:
        zeros = np.zeros(n, dtype=np.int64)
        neg = np.full(n, -2.0, dtype=np.float32)
        return zeros, zeros, neg, neg

    import torch

    q, dev = _to_torch(query, device)
    q = torch.nn.functional.normalize(q, dim=1)
    best_sim = torch.full((n,), -2.0, device=dev)
    second_sim = torch.full((n,), -2.0, device=dev)
    best_idx = torch.zeros((n,), dtype=torch.long, device=dev)
    second_idx = torch.zeros((n,), dtype=torch.long, device=dev)

    for start in range(0, len(database), chunk_size):
        chunk = database[start : start + chunk_size]
        m, _ = _to_torch(chunk, device)
        m = torch.nn.functional.normalize(m, dim=1)
        sims = q @ m.T
        k = min(2, sims.shape[1])
        c1, i1 = torch.topk(sims, k=k, dim=1)
        if k == 1:
            c2 = c1
            i2 = i1
        else:
            c2 = c1[:, 1]
            i2 = i1[:, 1]
            c1 = c1[:, 0]
            i1 = i1[:, 0]
        cand_vals = torch.stack([best_sim, second_sim, c1, c2], dim=1)
        cand_idx = torch.stack(
            [best_idx, second_idx, i1 + start, i2 + start], dim=1
        )
        vals, sel = torch.topk(cand_vals, k=2, dim=1)
        best_sim, second_sim = vals[:, 0], vals[:, 1]
        best_idx = torch.gather(cand_idx, 1, sel[:, :1]).squeeze(1)
        second_idx = torch.gather(cand_idx, 1, sel[:, 1:2]).squeeze(1)

    return (
        best_idx.detach().cpu().numpy().astype(np.int64),
        second_idx.detach().cpu().numpy().astype(np.int64),
        best_sim.detach().cpu().numpy().astype(np.float32),
        second_sim.detach().cpu().numpy().astype(np.float32),
    )


class CosineMatcher:
    """Top-2 cosine matcher with the design's ratio test.

    ``d = sqrt(2 - 2 cos)`` makes the ratio test equivalent to a distance
    ratio, independent of descriptor dimension.
    """

    def __init__(self, min_cosine: float = 0.70, ratio: float = 0.90, device: str = "cuda"):
        self.min_cosine = float(min_cosine)
        self.ratio = float(ratio)
        self.device = device

    def match(
        self,
        query: Features,
        target: Features,
        target_point_ids: np.ndarray | None = None,
        mutual: bool = False,
    ) -> tuple[np.ndarray, np.ndarray, np.ndarray]:
        idx, idx2, sim, sim2 = cosine_top2(
            query.descriptors, target.descriptors, self.device
        )
        if len(idx) == 0:
            return (
                np.zeros(0, dtype=np.int64),
                np.zeros(0, dtype=np.int64),
                np.zeros(0, dtype=np.float32),
            )

        d1 = np.sqrt(np.maximum(0.0, 2.0 - 2.0 * sim))
        d2 = np.sqrt(np.maximum(0.0, 2.0 - 2.0 * sim2))
        keep = sim >= self.min_cosine

        same_point = np.zeros(len(idx), dtype=bool)
        if target_point_ids is not None:
            tids = np.asarray(target_point_ids)
            same_point = tids[idx] == tids[idx2]
        with np.errstate(divide="ignore", invalid="ignore"):
            ratio_ok = (d2 > 1e-9) & (d1 < self.ratio * d2)
        keep &= same_point | ratio_ok

        if mutual:
            rev_idx, _, _, _ = cosine_top2(
                target.descriptors, query.descriptors, self.device
            )
            q_index = np.arange(len(idx))
            keep &= rev_idx[idx] == q_index

        q_idx = np.nonzero(keep)[0]
        m_idx = idx[q_idx]
        if len(q_idx) == 0:
            return (
                np.zeros(0, dtype=np.int64),
                np.zeros(0, dtype=np.int64),
                np.zeros(0, dtype=np.float32),
            )
        order = np.argsort(-sim[q_idx])
        return (
            q_idx[order].astype(np.int64),
            m_idx[order].astype(np.int64),
            sim[q_idx][order].astype(np.float32),
        )


class LighterGlueMatcher:
    """XFeat + LighterGlue (LightGlue trained on 64-d XFeat descriptors)."""

    def __init__(
        self,
        third_party: str | Path,
        weights: str | Path,
        device: str = "cuda",
        min_conf: float = 0.1,
    ):
        import torch

        root = Path(third_party)
        if str(root) not in sys.path:
            sys.path.insert(0, str(root))
        try:
            from modules.lighterglue import LighterGlue  # type: ignore
        except Exception as exc:  # pragma: no cover - depends on optional kornia
            raise RuntimeError(
                "LighterGlue requires kornia. Install it with `pip install kornia==0.7.2`."
            ) from exc
        self.torch = torch
        self.device = torch.device(
            device if device != "cuda" or torch.cuda.is_available() else "cpu"
        )
        self.net = LighterGlue(weights=str(weights)).to(self.device).eval()
        self.min_conf = float(min_conf)

    def match(self, features0: Features, features1: Features):
        torch = self.torch
        k0 = torch.from_numpy(features0.keypoints).to(self.device).float()[None]
        k1 = torch.from_numpy(features1.keypoints).to(self.device).float()[None]
        d0 = torch.from_numpy(features0.descriptors).to(self.device).float()[None]
        d1 = torch.from_numpy(features1.descriptors).to(self.device).float()[None]
        s0 = torch.tensor(features0.image_size, device=self.device).float()[None]
        s1 = torch.tensor(features1.image_size, device=self.device).float()[None]
        data = {
            "keypoints0": k0,
            "keypoints1": k1,
            "descriptors0": d0,
            "descriptors1": d1,
            "image_size0": s0,
            "image_size1": s1,
        }
        with torch.inference_mode():
            out = self.net(data, min_conf=self.min_conf)
        idx = out["matches"][0].detach().cpu().numpy().astype(np.int64)
        if "scores" in out and len(out["scores"]) > 0:
            scores = out["scores"][0].detach().cpu().numpy().astype(np.float32)
        else:
            scores = np.ones(len(idx), dtype=np.float32)
        return idx, scores
