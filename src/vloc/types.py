"""Shared lightweight data types."""

from __future__ import annotations

from dataclasses import dataclass

import numpy as np


@dataclass
class Features:
    """Sparse XFeat features for one image.

    ``keypoints`` are ``(N, 2)`` pixel coordinates ``(x, y)`` in the original
    image resolution.  ``descriptors`` are L2-normalised ``(N, D)``.
    """

    keypoints: np.ndarray
    scores: np.ndarray
    descriptors: np.ndarray
    image_size: tuple[int, int]  # (width, height)

    def __post_init__(self) -> None:
        self.keypoints = np.asarray(self.keypoints, dtype=np.float32).reshape(-1, 2)
        self.scores = np.asarray(self.scores, dtype=np.float32).reshape(-1)
        self.descriptors = np.asarray(self.descriptors, dtype=np.float32).reshape(
            len(self.keypoints), -1
        )
        if not (len(self.keypoints) == len(self.scores) == len(self.descriptors)):
            raise ValueError("Features arrays have inconsistent lengths")

    def __len__(self) -> int:
        return len(self.keypoints)

    def subset(self, indices: np.ndarray) -> Features:
        indices = np.asarray(indices, dtype=np.int64)
        return Features(
            keypoints=self.keypoints[indices],
            scores=self.scores[indices],
            descriptors=self.descriptors[indices],
            image_size=self.image_size,
        )
