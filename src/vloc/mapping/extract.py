"""Feature extraction for the mapping images."""

from __future__ import annotations

import time
from pathlib import Path

import numpy as np

from ..features.hloc_io import save_features
from ..image_io import read_image
from ..logging_utils import get_logger
from ..types import Features

logger = get_logger(__name__)


def extract_features(
    image_dir: str | Path,
    names: list[str],
    extractor,
    features_path: str | Path,
    max_keypoints: int,
) -> dict[str, Features]:
    image_dir = Path(image_dir)
    features: dict[str, Features] = {}
    t0 = time.time()
    for i, name in enumerate(names):
        image = read_image(image_dir / name, grayscale=True)
        feat = extractor.extract(image, max_keypoints=max_keypoints)
        features[name] = feat
        save_features(features_path, name, feat)
        if (i + 1) % 10 == 0 or i + 1 == len(names):
            logger.info(
                "Extracted features %d/%d (%.1fs)", i + 1, len(names), time.time() - t0
            )
    counts = [len(f) for f in features.values()]
    logger.info(
        "Feature extraction done: %d images, mean %.0f keypoints (min %d, max %d)",
        len(features), float(np.mean(counts)) if counts else 0,
        min(counts) if counts else 0, max(counts) if counts else 0,
    )
    return features
