"""KLT forward-backward tracking with a PnP refinement step."""

from __future__ import annotations

import cv2
import numpy as np

from ..config import Config
from ..geometry.camera import Camera
from ..geometry.pose import Pose, rotation_angle_deg
from ..logging_utils import get_logger
from .relocalize import PoseEstimate

logger = get_logger(__name__)


class KltTracker:
    def __init__(self, cfg: Config):
        self.cfg = cfg

    def track(
        self,
        prev_gray: np.ndarray,
        cur_gray: np.ndarray,
        prev_keypoints: np.ndarray,
        prev_points3d: np.ndarray,
        prev_pose: Pose,
        camera: Camera,
        frame_size: tuple[int, int],
        ref_depth: float = 1.0,
    ) -> PoseEstimate | None:
        tcfg = self.cfg.tracking
        if len(prev_keypoints) < tcfg.min_seed_inliers:
            return None
        lk = {
            "winSize": (tcfg.kl_x21, tcfg.kl_x21),
            "maxLevel": tcfg.kl_pyr_levels,
            "criteria": (
                cv2.TERM_CRITERIA_EPS | cv2.TERM_CRITERIA_COUNT,
                tcfg.kl_term_count,
                tcfg.kl_term_eps,
            ),
        }
        kp0 = prev_keypoints.reshape(-1, 1, 2).astype(np.float32)
        kp1, st1, _ = cv2.calcOpticalFlowPyrLK(prev_gray, cur_gray, kp0, None, **lk)
        if kp1 is None:
            return None
        kp0_back, st2, _ = cv2.calcOpticalFlowPyrLK(cur_gray, prev_gray, kp1, None, **lk)
        if kp0_back is None:
            return None

        px_scale = frame_size[0] / float(self.cfg.relocalization.px_scale_base)
        fb = np.linalg.norm(kp0_back.reshape(-1, 2) - kp0.reshape(-1, 2), axis=1)
        valid = (
            (st1.ravel() == 1)
            & (st2.ravel() == 1)
            & (fb < max(tcfg.fb_check_px, px_scale))
        )
        if int(valid.sum()) < tcfg.min_inliers:
            return None

        obj = prev_points3d[valid]
        img = kp1.reshape(-1, 2)[valid]
        K = camera.K(*frame_size)
        dist = camera.dist_coeffs()

        # NOTE: OpenCV's solvePnPRansac + SOLVEPNP_ITERATIVE + useExtrinsicGuess
        # can return the initial guess unchanged (observed on OpenCV 5).  EPnP
        # is reliable and fast enough for the small inter-frame motions of the
        # tracking path; the previous pose is used for the sanity check below.
        ok, rvec, tvec, inliers = cv2.solvePnPRansac(
            obj,
            img,
            K,
            dist,
            flags=cv2.SOLVEPNP_EPNP,
            reprojectionError=tcfg.ransac_reproj_px * px_scale,
            iterationsCount=tcfg.ransac_iterations,
            confidence=tcfg.ransac_confidence,
        )
        if not ok or inliers is None or len(inliers) < tcfg.min_inliers:
            return None

        inl = inliers.ravel()
        rvec, tvec = cv2.solvePnPRefineLM(obj[inl], img[inl], K, dist, rvec, tvec)
        R, _ = cv2.Rodrigues(rvec)
        pose = Pose(R, tvec)

        proj, _ = cv2.projectPoints(obj, rvec, tvec, K, dist)
        err = np.linalg.norm(proj.reshape(-1, 2) - img, axis=1)
        depth = (obj @ pose.R.T + pose.t)[:, 2]
        final = (err < tcfg.ransac_reproj_px * px_scale) & (depth > 0)
        n_final = int(final.sum())
        if n_final < tcfg.min_inliers:
            return None

        # Reject implausible jumps: tracking is supposed to be a short-baseline
        # path, so a large delta means the KLT correspondences were wrong.
        delta_t = np.linalg.norm(pose.center - prev_pose.center) / max(ref_depth, 1e-9)
        delta_r = rotation_angle_deg(pose.R @ prev_pose.R.T)
        if delta_t > tcfg.max_translation or delta_r > tcfg.max_rotation_deg:
            logger.debug(
                "Tracking rejected: delta_t=%.3f (max %.2f), delta_r=%.1f deg (max %.1f)",
                delta_t, tcfg.max_translation, delta_r, tcfg.max_rotation_deg,
            )
            return None

        return PoseEstimate(
            pose=pose,
            inlier_keypoints=img[final],
            inlier_points3d=obj[final],
            num_matches=int(valid.sum()),
            num_inliers=n_final,
            mean_reproj_error=float(err[final].mean()),
        )
