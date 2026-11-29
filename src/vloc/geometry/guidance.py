"""Pure-geometry guidance for the AR overlay.

All translation quantities are normalised by ``ref_depth`` so the thresholds are
independent of the arbitrary SfM scale.
"""

from __future__ import annotations

from dataclasses import dataclass, field

import numpy as np

from ..config import GuidanceConfig
from .pose import Pose


@dataclass
class GuidanceResult:
    dist: float
    yaw_deg: float
    pitch_deg: float
    roll_deg: float
    angle_deg: float
    arrived: bool
    tips: list[str] = field(default_factory=list)
    score: float = 0.0
    displacement: np.ndarray = field(default_factory=lambda: np.zeros(3))
    ref_quad: np.ndarray | None = None

    def as_dict(self) -> dict:
        return {
            "dist": self.dist,
            "yaw_deg": self.yaw_deg,
            "pitch_deg": self.pitch_deg,
            "roll_deg": self.roll_deg,
            "angle_deg": self.angle_deg,
            "arrived": self.arrived,
            "tips": self.tips,
            "score": self.score,
            "displacement": self.displacement.tolist(),
            "ref_quad": None if self.ref_quad is None else self.ref_quad.tolist(),
        }


def compute_guidance(
    pose_cur: Pose,
    pose_ref: Pose,
    ref_depth: float,
    cfg: GuidanceConfig,
    K_cur: np.ndarray | None = None,
    K_ref: np.ndarray | None = None,
    ref_size: tuple[int, int] | None = None,
    suppress_arrived: bool = False,
) -> GuidanceResult:
    R_cur = pose_cur.R
    R_ref = pose_ref.R
    c_cur = pose_cur.center
    c_ref = pose_ref.center

    depth = float(ref_depth) if ref_depth and np.isfinite(ref_depth) else 1.0
    disp = R_cur @ (c_ref - c_cur) / max(depth, 1e-9)
    dist = float(np.linalg.norm(disp))

    R_cr = R_cur @ R_ref.T
    a = R_cr[:, 2]  # reference optical axis expressed in the current camera
    b = R_cr[:, 0]  # reference x-axis expressed in the current camera

    yaw = float(np.degrees(np.arctan2(a[0], a[2])))
    pitch = float(np.degrees(np.arctan2(-a[1], np.hypot(a[0], a[2]))))
    roll = float(np.degrees(np.arctan2(b[1], b[0])))
    angle = float(np.degrees(np.arccos(np.clip(a[2], -1.0, 1.0))))

    arrived = (dist < cfg.arrive_dist and angle < cfg.ang_tol_deg) and not suppress_arrived
    tips = _build_tips(disp, yaw, pitch, roll, arrived, cfg)

    score = float(max(0.0, (1.0 - min(dist, 1.0)) * (1.0 - min(angle, 45.0) / 45.0)))
    if arrived:
        score = 1.0

    quad = None
    if cfg.draw_reference_quad and K_cur is not None and K_ref is not None and ref_size is not None:
        quad = project_reference_quad(
            K_cur, K_ref, pose_cur, pose_ref, ref_size, depth
        )

    return GuidanceResult(
        dist=dist,
        yaw_deg=yaw,
        pitch_deg=pitch,
        roll_deg=roll,
        angle_deg=angle,
        arrived=arrived,
        tips=tips,
        score=score,
        displacement=disp,
        ref_quad=quad,
    )


def _build_tips(
    disp: np.ndarray,
    yaw: float,
    pitch: float,
    roll: float,
    arrived: bool,
    cfg: GuidanceConfig,
) -> list[str]:
    if arrived:
        return ["已到位"]

    translation: list[tuple[float, str]] = []
    if disp[0] > cfg.pos_tol:
        translation.append((abs(disp[0]), "向右移动"))
    elif disp[0] < -cfg.pos_tol:
        translation.append((abs(disp[0]), "向左移动"))
    if disp[1] > cfg.pos_tol:
        translation.append((abs(disp[1]), "向下移动"))
    elif disp[1] < -cfg.pos_tol:
        translation.append((abs(disp[1]), "向上移动"))
    if disp[2] > cfg.pos_tol:
        translation.append((abs(disp[2]), "向前移动"))
    elif disp[2] < -cfg.pos_tol:
        translation.append((abs(disp[2]), "向后移动"))

    rotation: list[tuple[float, str]] = []
    if abs(yaw) > cfg.ang_tol_deg:
        rotation.append((abs(yaw), "向右转" if yaw > 0 else "向左转"))
    if abs(pitch) > cfg.ang_tol_deg:
        rotation.append((abs(pitch), "抬头" if pitch > 0 else "低头"))
    if abs(roll) > cfg.ang_tol_deg:
        rotation.append((abs(roll), "顺时针旋转" if roll > 0 else "逆时针旋转"))

    translation.sort(key=lambda x: -x[0])
    rotation.sort(key=lambda x: -x[0])

    max_trans = translation[0][0] if translation else 0.0
    tips: list[str] = []
    if max_trans > cfg.priority_translation:
        ordered = [t for _, t in translation] + [t for _, t in rotation]
    else:
        ordered = [t for _, t in rotation] + [t for _, t in translation]

    for tip in ordered:
        if tip not in tips:
            tips.append(tip)
        if len(tips) >= cfg.max_tips:
            break
    return tips or ["微调对齐"]


def project_reference_quad(
    K_cur: np.ndarray,
    K_ref: np.ndarray,
    pose_cur: Pose,
    pose_ref: Pose,
    ref_size: tuple[int, int],
    depth: float,
) -> np.ndarray | None:
    """Project the reference image rectangle at ``depth`` into the current view."""
    w, h = ref_size
    corners = np.array(
        [[0.0, 0.0], [w - 1.0, 0.0], [w - 1.0, h - 1.0], [0.0, h - 1.0]],
        dtype=np.float64,
    )
    R_cr = pose_cur.R @ pose_ref.R.T
    t_cr = pose_cur.t - R_cr @ pose_ref.t
    K_ref_inv = np.linalg.inv(K_ref)
    out = []
    for u, v in corners:
        ray = K_ref_inv @ np.array([u, v, 1.0])
        X_ref = ray * depth
        X_cur = R_cr @ X_ref + t_cr
        if X_cur[2] <= 1e-6:
            return None
        uv = K_cur @ (X_cur / X_cur[2])
        out.append(uv[:2])
    return np.asarray(out, dtype=np.float64)
