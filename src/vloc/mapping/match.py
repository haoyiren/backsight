"""Pairwise matching for map building (LighterGlue, with cosine fallback)."""

from __future__ import annotations

import time

import numpy as np

from ..features.hloc_io import save_matches
from ..features.matcher import CosineMatcher, LighterGlueMatcher
from ..logging_utils import get_logger
from ..types import Features

logger = get_logger(__name__)


def _pack_lighterglue(n0: int, idx: np.ndarray, scores: np.ndarray):
    matches0 = np.full((n0,), -1, dtype=np.int32)
    scores0 = np.zeros((n0,), dtype=np.float32)
    for (i, j), score in zip(idx, scores):
        if matches0[i] == -1 or score > scores0[i]:
            matches0[i] = int(j)
            scores0[i] = float(score)
    return matches0, scores0


def _pack_cosine(n0: int, q_idx: np.ndarray, m_idx: np.ndarray, sim: np.ndarray):
    matches0 = np.full((n0,), -1, dtype=np.int32)
    scores0 = np.zeros((n0,), dtype=np.float32)
    matches0[q_idx] = m_idx.astype(np.int32)
    scores0[q_idx] = sim.astype(np.float32)
    return matches0, scores0


def match_features(
    features: dict[str, Features],
    pairs: list[tuple[str, str]],
    matcher,
    matches_path: str,
    min_matches: int = 15,
) -> dict[str, int]:
    stats = {"pairs": len(pairs), "kept": 0, "matches": 0}
    t0 = time.time()
    for i, (a, b) in enumerate(pairs):
        fa, fb = features[a], features[b]
        if isinstance(matcher, LighterGlueMatcher):
            idx, scores = matcher.match(fa, fb)
            matches0, scores0 = _pack_lighterglue(len(fa), idx, scores)
            n = len(idx)
        elif isinstance(matcher, CosineMatcher):
            q_idx, m_idx, sim = matcher.match(fa, fb, mutual=True)
            matches0, scores0 = _pack_cosine(len(fa), q_idx, m_idx, sim)
            n = len(q_idx)
        else:
            raise TypeError(f"Unknown matcher: {matcher!r}")
        save_matches(matches_path, a, b, matches0, scores0)
        if n >= min_matches:
            stats["kept"] += 1
        stats["matches"] += n
        if (i + 1) % 25 == 0 or i + 1 == len(pairs):
            logger.info(
                "Matched %d/%d pairs (%.1fs, mean %.0f matches, kept %d)",
                i + 1, len(pairs), time.time() - t0,
                stats["matches"] / max(i + 1, 1), stats["kept"],
            )
    logger.info(
        "Matching done: %d pairs, %d with >=%d matches, mean %.0f matches/pair",
        stats["pairs"], stats["kept"], min_matches,
        stats["matches"] / max(stats["pairs"], 1),
    )
    return stats
