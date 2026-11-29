"""Reference-view pose lookup and the multi-frame-vote + PnP fallback."""

from __future__ import annotations

from collections import Counter

import cv2
import numpy as np

from ..config import Config
from ..features.matcher import CosineMatcher
from ..geometry.camera import Camera
from ..geometry.pose import Pose
from ..logging_utils import get_logger
from ..types import Features

logger = get_logger(__name__)


def find_image(rec, name: str):
    for image in rec.images.values():
        if image.name == name:
            return image
    return None


def image_pose(image) -> Pose:
    cfw = image.cam_from_world
    if callable(cfw):
        cfw = cfw()
    R = np.asarray(cfw.rotation.matrix(), dtype=np.float64)
    t = np.asarray(cfw.translation, dtype=np.float64)
    return Pose(R, t)


def registered_images(rec) -> dict[str, object]:
    out = {}
    for image_id in rec.reg_image_ids():
        image = rec.images[image_id]
        out[image.name] = image
    return out


def reference_pose(
    rec,
    ref_name: str,
    ref_features: Features,
    features: dict[str, Features],
    camera: Camera,
    cfg: Config,
) -> tuple[Pose, bool]:
    """Return ``(pose, registered)``.

    Prefers the SfM pose.  If the reference was not registered, falls back to
    matching the reference to all registered frames, voting per 3D point and
    solving PnP.
    """
    image = find_image(rec, ref_name)
    if image is not None and image.has_pose:
        logger.info("Reference image registered by SfM")
        return image_pose(image), True

    logger.warning("Reference image not registered; falling back to vote + PnP")
    pose = fallback_reference_pose(rec, ref_name, ref_features, features, camera, cfg)
    return pose, False


def fallback_reference_pose(
    rec,
    ref_name: str,
    ref_features: Features,
    features: dict[str, Features],
    camera: Camera,
    cfg: Config,
) -> Pose:
    matcher = CosineMatcher(
        min_cosine=cfg.relocalization.min_cosine,
        ratio=cfg.relocalization.ratio,
        device=cfg.matching.device,
    )
    votes: dict[int, Counter] = {}
    points3d: dict[int, np.ndarray] = {}
    reg = registered_images(rec)
    for name, image in reg.items():
        if name not in features:
            continue
        q_idx, m_idx, _ = matcher.match(ref_features, features[name], mutual=True)
        for qi, mi in zip(q_idx, m_idx):
            if mi >= len(image.points2D):
                continue
            p2d = image.points2D[int(mi)]
            if not p2d.has_point3D():
                continue
            pid = int(p2d.point3D_id)
            if pid not in rec.points3D:
                continue
            votes.setdefault(int(qi), Counter())[pid] += 1
            points3d[pid] = np.asarray(rec.points3D[pid].xyz, dtype=np.float64)

    min_votes = 2 if len(reg) >= 2 else 1
    obj, img = [], []
    for qi, counter in votes.items():
        pid, count = counter.most_common(1)[0]
        if count >= min_votes:
            obj.append(points3d[pid])
            img.append(ref_features.keypoints[qi])
    logger.info(
        "Reference vote: %d ref keypoints, %d correspondences (min_votes=%d)",
        len(votes), len(obj), min_votes,
    )
    if len(obj) < max(12, cfg.relocalization.min_inliers):
        raise RuntimeError(
            f"Reference fallback has only {len(obj)} reliable 2D-3D correspondences"
        )

    K = camera.K(ref_features.image_size[0], ref_features.image_size[1])
    dist = camera.dist_coeffs()
    px_scale = ref_features.image_size[0] / float(cfg.relocalization.px_scale_base)
    obj_arr = np.asarray(obj, dtype=np.float64)
    img_arr = np.asarray(img, dtype=np.float64)
    ok, rvec, tvec, inliers = cv2.solvePnPRansac(
        obj_arr,
        img_arr,
        K,
        dist,
        flags=cv2.SOLVEPNP_EPNP,
        reprojectionError=cfg.relocalization.ransac_reproj_px * px_scale,
        iterationsCount=10_000,
        confidence=0.999,
    )
    if not ok or inliers is None or len(inliers) < cfg.relocalization.min_inliers:
        raise RuntimeError("Reference fallback PnP failed")
    rvec, tvec = cv2.solvePnPRefineLM(obj_arr[inliers.ravel()], img_arr[inliers.ravel()], K, dist, rvec, tvec)
    pose = Pose.from_rvec_tvec(rvec, tvec)
    projected, _ = cv2.projectPoints(obj_arr, rvec, tvec, K, dist)
    err = np.linalg.norm(projected.reshape(-1, 2) - img_arr, axis=1)
    depth = (obj_arr @ pose.R.T + pose.t)[:, 2]
    final = (err < cfg.relocalization.refine_reproj_px * px_scale) & (depth > 0)
    if int(final.sum()) < cfg.relocalization.min_inliers:
        raise RuntimeError(f"Reference fallback refined to only {int(final.sum())} inliers")
    logger.info("Reference fallback pose accepted with %d inliers", int(final.sum()))
    return pose
