"""Descriptor matching + EPnP/RANSAC relocalization against ``map.bin``."""

from __future__ import annotations

from dataclasses import dataclass

import cv2
import numpy as np

from ..config import Config
from ..features.matcher import CosineMatcher
from ..geometry.camera import Camera
from ..geometry.pose import Pose
from ..logging_utils import get_logger
from ..types import Features
from .map_data import MapData

logger = get_logger(__name__)


class RelocalizationFailed(RuntimeError):
    pass


@dataclass
class PoseEstimate:
    pose: Pose
    inlier_keypoints: np.ndarray  # (N, 2) query pixels
    inlier_points3d: np.ndarray  # (N, 3) map points
    num_matches: int
    num_inliers: int
    mean_reproj_error: float


class Relocalizer:
    def __init__(self, map_data: MapData, cfg: Config):
        self.map = map_data
        self.cfg = cfg
        self.matcher = CosineMatcher(
            min_cosine=cfg.relocalization.min_cosine,
            ratio=cfg.relocalization.ratio,
            device=cfg.matching.device,
        )
        self._map_features = Features(
            keypoints=np.zeros((len(map_data), 2), dtype=np.float32),
            scores=np.zeros(len(map_data), dtype=np.float32),
            descriptors=map_data.descriptors,
            image_size=(map_data.camera.width, map_data.camera.height),
        )

    def localize(
        self,
        features: Features,
        camera: Camera,
        frame_size: tuple[int, int],
    ) -> PoseEstimate:
        rcfg = self.cfg.relocalization
        if len(features) < rcfg.min_keypoints:
            raise RelocalizationFailed(
                f"Only {len(features)} query keypoints (need {rcfg.min_keypoints})"
            )
        q_idx, m_idx, _sim = self.matcher.match(
            features, self._map_features, target_point_ids=self.map.point_ids
        )
        if len(q_idx) < rcfg.min_inliers:
            raise RelocalizationFailed(
                f"Only {len(q_idx)} descriptor matches (need {rcfg.min_inliers})"
            )

        img = features.keypoints[q_idx]
        obj = self.map.points[m_idx]
        K = camera.K(*frame_size)
        dist = camera.dist_coeffs()
        px_scale = frame_size[0] / float(rcfg.px_scale_base)

        ok, rvec, tvec, inliers = cv2.solvePnPRansac(
            obj,
            img,
            K,
            dist,
            flags=cv2.SOLVEPNP_EPNP,
            reprojectionError=rcfg.ransac_reproj_px * px_scale,
            iterationsCount=rcfg.ransac_iterations,
            confidence=rcfg.ransac_confidence,
        )
        if not ok or inliers is None or len(inliers) < rcfg.min_inliers:
            n = 0 if inliers is None else len(inliers)
            raise RelocalizationFailed(f"PnP RANSAC inliers {n} < {rcfg.min_inliers}")

        inl = inliers.ravel()
        rvec, tvec = cv2.solvePnPRefineLM(obj[inl], img[inl], K, dist, rvec, tvec)
        R, _ = cv2.Rodrigues(rvec)
        pose = Pose(R, tvec)

        proj, _ = cv2.projectPoints(obj, rvec, tvec, K, dist)
        err = np.linalg.norm(proj.reshape(-1, 2) - img, axis=1)
        depth = (obj @ pose.R.T + pose.t)[:, 2]
        final = (err < rcfg.refine_reproj_px * px_scale) & (depth > 0)
        n_final = int(final.sum())
        if n_final < rcfg.refine_min_inliers:
            raise RelocalizationFailed(
                f"Refined PnP inliers {n_final} < {rcfg.refine_min_inliers}"
            )

        return PoseEstimate(
            pose=pose,
            inlier_keypoints=img[final],
            inlier_points3d=obj[final],
            num_matches=len(q_idx),
            num_inliers=n_final,
            mean_reproj_error=float(err[final].mean()),
        )
