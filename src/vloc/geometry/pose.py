"""Rigid pose utilities.

Convention: a pose maps world points into the camera frame

    X_cam = R @ X_world + t

which is exactly COLMAP's ``cam_from_world`` convention.  The camera centre is
``c = -R.T @ t``.
"""

from __future__ import annotations

from dataclasses import dataclass

import cv2
import numpy as np


@dataclass
class Pose:
    R: np.ndarray  # (3, 3) world -> camera
    t: np.ndarray  # (3,)

    def __post_init__(self) -> None:
        self.R = np.asarray(self.R, dtype=np.float64).reshape(3, 3)
        self.t = np.asarray(self.t, dtype=np.float64).reshape(3)

    @classmethod
    def from_rvec_tvec(cls, rvec: np.ndarray, tvec: np.ndarray) -> Pose:
        R, _ = cv2.Rodrigues(np.asarray(rvec, dtype=np.float64))
        return cls(R, tvec)

    @classmethod
    def identity(cls) -> Pose:
        return cls(np.eye(3), np.zeros(3))

    @property
    def center(self) -> np.ndarray:
        return -self.R.T @ self.t

    def rvec_tvec(self) -> tuple[np.ndarray, np.ndarray]:
        rvec, _ = cv2.Rodrigues(self.R)
        return rvec, self.t.copy()

    def qvec(self) -> np.ndarray:
        """Quaternion ``(w, x, y, z)`` (COLMAP order)."""
        return rotation_matrix_to_quaternion(self.R)

    def inverse(self) -> Pose:
        Rt = self.R.T
        return Pose(Rt, -Rt @ self.t)

    def transform(self, points: np.ndarray) -> np.ndarray:
        pts = np.asarray(points, dtype=np.float64).reshape(-1, 3)
        return pts @ self.R.T + self.t

    def as_dict(self) -> dict:
        q = self.qvec()
        return {
            "R": self.R.tolist(),
            "t": self.t.tolist(),
            "qvec_wxyz": q.tolist(),
            "center": self.center.tolist(),
        }


def rotation_matrix_to_quaternion(R: np.ndarray) -> np.ndarray:
    """Return ``(w, x, y, z)``."""
    R = np.asarray(R, dtype=np.float64)
    m00, m01, m02 = R[0]
    m10, m11, m12 = R[1]
    m20, m21, m22 = R[2]
    trace = m00 + m11 + m22
    if trace > 0:
        s = 0.5 / np.sqrt(trace + 1.0)
        w = 0.25 / s
        x = (m21 - m12) * s
        y = (m02 - m20) * s
        z = (m10 - m01) * s
    elif m00 > m11 and m00 > m22:
        s = 2.0 * np.sqrt(1.0 + m00 - m11 - m22)
        w = (m21 - m12) / s
        x = 0.25 * s
        y = (m01 + m10) / s
        z = (m02 + m20) / s
    elif m11 > m22:
        s = 2.0 * np.sqrt(1.0 + m11 - m00 - m22)
        w = (m02 - m20) / s
        x = (m01 + m10) / s
        y = 0.25 * s
        z = (m12 + m21) / s
    else:
        s = 2.0 * np.sqrt(1.0 + m22 - m00 - m11)
        w = (m10 - m01) / s
        x = (m02 + m20) / s
        y = (m12 + m21) / s
        z = 0.25 * s
    q = np.array([w, x, y, z], dtype=np.float64)
    return q / np.linalg.norm(q)


def rotation_angle_deg(R: np.ndarray) -> float:
    cos = (np.trace(R) - 1.0) / 2.0
    return float(np.degrees(np.arccos(np.clip(cos, -1.0, 1.0))))


def smooth_pose(
    pose_old: Pose | None,
    pose_new: Pose,
    alpha_old: float = 0.7,
) -> Pose:
    """EMA smoothing with a re-orthonormalised rotation."""
    if pose_old is None:
        return pose_new
    alpha_new = 1.0 - alpha_old
    R = alpha_old * pose_old.R + alpha_new * pose_new.R
    u, _, vt = np.linalg.svd(R)
    R = u @ vt
    if np.linalg.det(R) < 0:
        u[:, -1] *= -1.0
        R = u @ vt
    t = alpha_old * pose_old.t + alpha_new * pose_new.t
    return Pose(R, t)
