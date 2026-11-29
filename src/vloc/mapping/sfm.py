"""COLMAP incremental SfM via HLoc's reconstruction helpers."""

from __future__ import annotations

from pathlib import Path

import pycolmap

from ..config import Config
from ..logging_utils import get_logger

logger = get_logger(__name__)


class SfMFailedError(RuntimeError):
    pass


def run_sfm(
    run_dir: str | Path,
    image_dir: str | Path,
    pairs_path: str | Path,
    features_path: str | Path,
    matches_path: str | Path,
    cfg: Config,
) -> pycolmap.Reconstruction:
    from hloc import reconstruction

    run_dir = Path(run_dir)
    sfm_dir = run_dir / "sfm"
    sfm_dir.mkdir(parents=True, exist_ok=True)
    logger.info("Running COLMAP incremental mapping (camera=%s, SINGLE)", cfg.sfm.camera_model)
    try:
        rec = reconstruction.main(
            sfm_dir=sfm_dir,
            image_dir=Path(image_dir),
            pairs=Path(pairs_path),
            features=Path(features_path),
            matches=Path(matches_path),
            camera_mode=pycolmap.CameraMode.SINGLE,
            image_options={"camera_model": cfg.sfm.camera_model},
            mapper_options={"num_threads": int(cfg.sfm.num_threads)},
            skip_geometric_verification=cfg.sfm.skip_geometric_verification,
        )
    except Exception as exc:
        raise SfMFailedError(f"COLMAP reconstruction failed: {exc}") from exc

    if rec is None:
        raise SfMFailedError("COLMAP produced no reconstruction")
    n = rec.num_reg_images()
    logger.info(
        "SfM registered %d/%d images, %d points, mean track %.2f",
        n, rec.num_images(), rec.num_points3D(),
        rec.compute_mean_track_length() if n else 0.0,
    )
    if n < cfg.sfm.min_registered_images:
        raise SfMFailedError(
            f"Only {n} images registered; at least {cfg.sfm.min_registered_images} required"
        )
    return rec
