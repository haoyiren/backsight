"""Query-side localization: relocalization, KLT tracking and guidance."""

from __future__ import annotations

import time
from dataclasses import dataclass, field
from pathlib import Path

import numpy as np

from ..config import Config
from ..features.onnx_xfeat import OnnxXFeatExtractor
from ..features.xfeat import XFeatExtractor
from ..geometry.camera import Camera
from ..geometry.guidance import GuidanceResult, compute_guidance
from ..geometry.pose import Pose, smooth_pose
from ..image_io import read_image
from ..logging_utils import get_logger
from .map_data import MapData
from .relocalize import PoseEstimate, RelocalizationFailed, Relocalizer
from .tracker import KltTracker

logger = get_logger(__name__)


@dataclass
class LocalizationResult:
    frame: str
    status: str  # "ok" | "lost" | "error"
    pose: dict | None = None
    guidance: dict | None = None
    tracking: bool = False
    num_matches: int = 0
    num_inliers: int = 0
    mean_reproj_error: float = 0.0
    elapsed_ms: float = 0.0
    error: str | None = None
    extra: dict = field(default_factory=dict)

    def as_dict(self) -> dict:
        return {
            "frame": self.frame,
            "status": self.status,
            "pose": self.pose,
            "guidance": self.guidance,
            "tracking": self.tracking,
            "num_matches": self.num_matches,
            "num_inliers": self.num_inliers,
            "mean_reproj_error": self.mean_reproj_error,
            "elapsed_ms": self.elapsed_ms,
            "error": self.error,
            **self.extra,
        }


class LocalizationPipeline:
    def __init__(
        self,
        map_path: str | Path,
        cfg: Config,
        backend: str | None = None,
    ):
        self.cfg = cfg
        self.map = MapData.load(map_path)
        logger.info("Loaded map %s: %s", map_path, self.map.summary())
        backend = backend or cfg.xfeat.backend
        if backend == "onnx":
            self.extractor = OnnxXFeatExtractor(cfg.xfeat, cfg.paths.xfeat_onnx)
        else:
            self.extractor = XFeatExtractor(
                cfg.xfeat, cfg.paths.third_party, cfg.paths.xfeat_weights
            )
        self.relocalizer = Relocalizer(self.map, cfg)
        self.tracker = KltTracker(cfg)
        rw, rh = self.map.ref_image_size
        self.ref_size = (rw, rh) if rw > 0 and rh > 0 else (self.map.camera.width, self.map.camera.height)
        self.K_ref = self.map.camera.K(*self.ref_size)

    # ------------------------------------------------------------------ utils
    def _camera(self, frame_size: tuple[int, int]) -> Camera:
        return self.map.camera.scaled(
            frame_size[0], frame_size[1], self.cfg.relocalization.aspect_tol
        )

    def _guidance(self, pose: Pose, camera: Camera, frame_size: tuple[int, int]) -> GuidanceResult:
        return compute_guidance(
            pose,
            self.map.ref_pose,
            self.map.ref_depth,
            self.cfg.guidance,
            K_cur=camera.K(*frame_size),
            K_ref=self.K_ref,
            ref_size=self.ref_size,
        )

    def _result(
        self,
        name: str,
        estimate: PoseEstimate | None,
        camera: Camera,
        frame_size: tuple[int, int],
        elapsed_ms: float,
        tracking: bool,
        error: str | None = None,
    ) -> LocalizationResult:
        if estimate is None:
            return LocalizationResult(
                frame=name, status="lost" if error is None else "error",
                elapsed_ms=elapsed_ms, tracking=tracking, error=error,
            )
        g = self._guidance(estimate.pose, camera, frame_size)
        return LocalizationResult(
            frame=name,
            status="ok",
            pose=estimate.pose.as_dict(),
            guidance=g.as_dict(),
            tracking=tracking,
            num_matches=estimate.num_matches,
            num_inliers=estimate.num_inliers,
            mean_reproj_error=estimate.mean_reproj_error,
            elapsed_ms=elapsed_ms,
        )

    def relocalize_with_inliers(self, path: str | Path):
        """Like :meth:`localize_image`, but also returns the inlier pixels.

        Used by the visualisation tools to draw the actual 2D-3D inliers.
        """
        path = Path(path)
        image = read_image(path, grayscale=True)
        h, w = image.shape[:2]
        camera = self._camera((w, h))
        features = self.extractor.extract(
            image, max_keypoints=self.cfg.xfeat.max_keypoints_query
        )
        estimate = self.relocalizer.localize(features, camera, (w, h))
        guidance = self._guidance(estimate.pose, camera, (w, h))
        return estimate, guidance, camera, (w, h)

    # -------------------------------------------------------------- single image
    def localize_image(self, path: str | Path) -> LocalizationResult:
        path = Path(path)
        t0 = time.time()
        image = read_image(path, grayscale=True)
        h, w = image.shape[:2]
        try:
            camera = self._camera((w, h))
        except ValueError as exc:
            return LocalizationResult(frame=str(path), status="error", error=str(exc))
        features = self.extractor.extract(image, max_keypoints=self.cfg.xfeat.max_keypoints_query)
        try:
            estimate = self.relocalizer.localize(features, camera, (w, h))
        except RelocalizationFailed as exc:
            return self._result(
                str(path), None, camera, (w, h),
                (time.time() - t0) * 1000, tracking=False, error=str(exc),
            )
        return self._result(str(path), estimate, camera, (w, h), (time.time() - t0) * 1000, tracking=False)

    # ---------------------------------------------------------------- sequence
    def localize_sequence(self, paths: list[str | Path]) -> list[LocalizationResult]:
        cfg = self.cfg
        results: list[LocalizationResult] = []
        pose_smoothed: Pose | None = None
        prev_gray: np.ndarray | None = None
        prev_kps: np.ndarray | None = None
        prev_p3d: np.ndarray | None = None
        frames_since_reloc = cfg.tracking.force_reloc_every
        lost_streak = 0
        arrived_streak = 0
        last_tips: list[str] = []

        for path in paths:
            path = Path(path)
            t0 = time.time()
            image = read_image(path, grayscale=True)
            h, w = image.shape[:2]
            frame_size = (w, h)
            try:
                camera = self._camera(frame_size)
            except ValueError as exc:
                results.append(LocalizationResult(str(path), "error", error=str(exc)))
                continue

            features = self.extractor.extract(
                image, max_keypoints=cfg.xfeat.max_keypoints_query
            )
            estimate: PoseEstimate | None = None
            used_tracking = False

            can_track = (
                prev_gray is not None
                and prev_kps is not None
                and prev_p3d is not None
                and len(prev_kps) >= cfg.tracking.min_seed_inliers
                and frames_since_reloc < cfg.tracking.force_reloc_every
                and pose_smoothed is not None
            )
            if can_track:
                estimate = self.tracker.track(
                    prev_gray, image, prev_kps, prev_p3d,
                    pose_smoothed, camera, frame_size,
                    ref_depth=self.map.ref_depth,
                )
                if estimate is not None:
                    used_tracking = True

            if estimate is None:
                try:
                    estimate = self.relocalizer.localize(features, camera, frame_size)
                    frames_since_reloc = 0
                except RelocalizationFailed as exc:
                    lost_streak += 1
                    result = self._result(
                        str(path), None, camera, frame_size,
                        (time.time() - t0) * 1000, used_tracking, str(exc),
                    )
                    if lost_streak > cfg.guidance.lost_tolerance:
                        last_tips = []
                    if result.guidance is None and last_tips:
                        result.guidance = {"tips": last_tips, "stale": True}
                    results.append(result)
                    continue
            else:
                frames_since_reloc += 1
                if estimate.num_inliers < cfg.tracking.degrade_inliers:
                    frames_since_reloc = cfg.tracking.force_reloc_every

            lost_streak = 0
            if used_tracking:
                pose_smoothed = smooth_pose(pose_smoothed, estimate.pose, cfg.tracking.ema_old)
            else:
                pose_smoothed = estimate.pose

            prev_gray = image
            prev_kps = estimate.inlier_keypoints
            prev_p3d = estimate.inlier_points3d

            guidance = self._guidance(pose_smoothed, camera, frame_size)
            raw_arrived = guidance.arrived
            if raw_arrived and arrived_streak + 1 < cfg.guidance.arrive_debounce:
                guidance = compute_guidance(
                    pose_smoothed,
                    self.map.ref_pose,
                    self.map.ref_depth,
                    cfg.guidance,
                    K_cur=camera.K(*frame_size),
                    K_ref=self.K_ref,
                    ref_size=self.ref_size,
                    suppress_arrived=True,
                )
            arrived_streak = arrived_streak + 1 if raw_arrived else 0
            if arrived_streak >= cfg.guidance.arrive_debounce:
                guidance.arrived = True
                guidance.tips = ["已到位"]
            else:
                guidance.arrived = False
            last_tips = guidance.tips

            results.append(
                LocalizationResult(
                    frame=str(path),
                    status="ok",
                    pose=pose_smoothed.as_dict(),
                    guidance=guidance.as_dict(),
                    tracking=used_tracking,
                    num_matches=estimate.num_matches,
                    num_inliers=estimate.num_inliers,
                    mean_reproj_error=estimate.mean_reproj_error,
                    elapsed_ms=(time.time() - t0) * 1000,
                )
            )
        return results
