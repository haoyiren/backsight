"""Image pairing: sequential window + global retrieval (+ reference)."""

from __future__ import annotations

from itertools import combinations

import numpy as np

from ..config import Config
from ..logging_utils import get_logger

logger = get_logger(__name__)


def build_pairs(
    names: list[str],
    global_desc: np.ndarray | None,
    ref_name: str | None,
    cfg: Config,
) -> list[tuple[str, str]]:
    order = {name: i for i, name in enumerate(names)}
    pairs: set[tuple[str, str]] = set()

    def add(a: str, b: str) -> None:
        if a == b:
            return
        if order[a] <= order[b]:
            pairs.add((a, b))
        else:
            pairs.add((b, a))

    rcfg = cfg.retrieval
    use_exhaustive = len(names) <= rcfg.exhaustive_threshold
    if use_exhaustive:
        logger.info("Using exhaustive pairing for %d images", len(names))
        for a, b in combinations(names, 2):
            add(a, b)
        return sorted(pairs, key=lambda p: (order[p[0]], order[p[1]]))

    # Temporal / capture-order window; the reference is not part of the sequence.
    window = max(0, int(rcfg.sequential_window))
    non_ref = [n for n in names if n != ref_name]
    for i, name in enumerate(non_ref):
        for gap in range(1, window + 1):
            if i + gap < len(non_ref):
                add(name, non_ref[i + gap])

    if rcfg.enabled and global_desc is not None:
        sims = global_desc @ global_desc.T
        np.fill_diagonal(sims, -np.inf)
        k = min(rcfg.frame_topk, len(names) - 1)
        if k > 0:
            top = np.argsort(-sims, axis=1)[:, :k]
            for i, name in enumerate(names):
                for j in top[i]:
                    add(name, names[int(j)])
        logger.info(
            "Retrieval pairs: top-%d per image (%d images)", k, len(names)
        )
    else:
        logger.warning("Global retrieval unavailable; using sequential pairs only")
        if ref_name is not None:
            for name in non_ref:
                add(ref_name, name)

    if ref_name is not None:
        # Reference is always paired with its strongest retrieval hits (or all
        # frames if retrieval is unavailable).
        if rcfg.enabled and global_desc is not None:
            i = order[ref_name]
            sims = global_desc @ global_desc[i]
            sims[i] = -np.inf
            k = min(rcfg.reference_topk, len(names) - 1)
            for j in np.argsort(-sims)[:k]:
                add(ref_name, names[int(j)])
        else:
            for name in non_ref:
                add(ref_name, name)

    return sorted(pairs, key=lambda p: (order[p[0]], order[p[1]]))
