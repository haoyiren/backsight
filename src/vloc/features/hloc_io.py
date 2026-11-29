"""Read/write HLoc-compatible HDF5 features and matches.

We only use HLoc's COLMAP database creation and reconstruction entry points, so
the on-disk contract is the standard HLoc one:

* one ``features.h5`` file, one group per image (``keypoints``, ``scores``,
  ``descriptors``, ``image_size``);
* one ``matches.h5`` file, one group per image pair (``matches0``,
  ``matching_scores0``).
"""

from __future__ import annotations

from pathlib import Path

import h5py
import numpy as np

from ..types import Features


def names_to_pair(name0: str, name1: str) -> str:
    # Matches hloc.utils.parsers.names_to_pair
    return "/".join((name0.replace("/", "-"), name1.replace("/", "-")))


def save_features(path: str | Path, name: str, features: Features) -> None:
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    with h5py.File(str(path), "a", libver="latest") as fd:
        if name in fd:
            del fd[name]
        grp = fd.create_group(name)
        grp.create_dataset("keypoints", data=features.keypoints.astype(np.float32))
        grp.create_dataset("scores", data=features.scores.astype(np.float32))
        grp.create_dataset("descriptors", data=features.descriptors.astype(np.float32))
        grp.create_dataset("image_size", data=np.asarray(features.image_size, dtype=np.int32))


def load_features(path: str | Path, name: str) -> Features:
    with h5py.File(str(path), "r", libver="latest") as fd:
        grp = fd[name]
        keypoints = grp["keypoints"][:]
        scores = grp["scores"][:]
        descriptors = grp["descriptors"][:]
        image_size = tuple(int(v) for v in grp["image_size"][:])
    return Features(keypoints, scores, descriptors, image_size)


def list_feature_names(path: str | Path) -> list[str]:
    with h5py.File(str(path), "r", libver="latest") as fd:
        return sorted(fd.keys())


def save_matches(
    path: str | Path,
    name0: str,
    name1: str,
    matches0: np.ndarray,
    scores0: np.ndarray,
) -> None:
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    pair = names_to_pair(name0, name1)
    with h5py.File(str(path), "a", libver="latest") as fd:
        if pair in fd:
            del fd[pair]
        grp = fd.create_group(pair)
        grp.create_dataset("matches0", data=np.asarray(matches0, dtype=np.int32))
        grp.create_dataset(
            "matching_scores0", data=np.asarray(scores0, dtype=np.float32)
        )


def load_matches(path: str | Path, name0: str, name1: str):
    pair = names_to_pair(name0, name1)
    with h5py.File(str(path), "r", libver="latest") as fd:
        if pair not in fd:
            pair = names_to_pair(name1, name0)
            reverse = True
        else:
            reverse = False
        matches0 = fd[pair]["matches0"][:]
        scores0 = fd[pair]["matching_scores0"][:]
    if reverse:
        # This helper is only used for inspection; matches0 is indexed by name0.
        matches0 = np.full_like(matches0, -1)
    return matches0, scores0


def write_pairs(path: str | Path, pairs: list[tuple[str, str]]) -> None:
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    with open(path, "w", encoding="utf-8") as f:
        f.writelines(f"{a} {b}\n" for a, b in pairs)


def read_pairs(path: str | Path) -> list[tuple[str, str]]:
    pairs = []
    with open(path, "r", encoding="utf-8") as f:
        for line in f:
            line = line.strip()
            if line:
                a, b = line.split()
                pairs.append((a, b))
    return pairs
