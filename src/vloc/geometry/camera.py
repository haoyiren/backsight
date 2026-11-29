"""Pinhole / SIMPLE_RADIAL camera helpers."""

from __future__ import annotations

from dataclasses import dataclass

import numpy as np


@dataclass
class Camera:
    """A COLMAP-style camera.

    Supported models:

    * ``SIMPLE_RADIAL``: ``params = [f, cx, cy, k]``
    * ``SIMPLE_PINHOLE``: ``params = [f, cx, cy]``
    * ``PINHOLE``: ``params = [fx, fy, cx, cy]``
    """

    model: str
    width: int
    height: int
    params: np.ndarray

    def __post_init__(self) -> None:
        self.params = np.asarray(self.params, dtype=np.float64).reshape(-1)

    @classmethod
    def from_pycolmap(cls, cam) -> Camera:
        return cls(
            model=str(cam.model_name),
            width=int(cam.width),
            height=int(cam.height),
            params=np.asarray(cam.params, dtype=np.float64),
        )

    @property
    def fx(self) -> float:
        if self.model == "PINHOLE":
            return float(self.params[0])
        return float(self.params[0])

    @property
    def fy(self) -> float:
        if self.model == "PINHOLE":
            return float(self.params[1])
        return self.fx

    @property
    def cx(self) -> float:
        return float(self.params[1]) if self.model in {"SIMPLE_RADIAL", "SIMPLE_PINHOLE"} else float(self.params[2])

    @property
    def cy(self) -> float:
        return float(self.params[2]) if self.model in {"SIMPLE_RADIAL", "SIMPLE_PINHOLE"} else float(self.params[3])

    @property
    def k1(self) -> float:
        if self.model == "SIMPLE_RADIAL":
            return float(self.params[3])
        if self.model == "RADIAL":
            return float(self.params[3])
        return 0.0

    @property
    def aspect(self) -> float:
        return self.width / float(self.height)

    def K(self, width: int | None = None, height: int | None = None) -> np.ndarray:
        """Camera matrix rescaled to ``(width, height)`` if provided."""
        if width is None or height is None or (width == self.width and height == self.height):
            return np.array(
                [[self.fx, 0.0, self.cx], [0.0, self.fy, self.cy], [0.0, 0.0, 1.0]],
                dtype=np.float64,
            )
        s = width / float(self.width)
        sy = height / float(self.height)
        return np.array(
            [[self.fx * s, 0.0, self.cx * s], [0.0, self.fy * sy, self.cy * sy], [0.0, 0.0, 1.0]],
            dtype=np.float64,
        )

    def dist_coeffs(self) -> np.ndarray:
        # OpenCV order: k1, k2, p1, p2, k3
        return np.array([self.k1, 0.0, 0.0, 0.0, 0.0], dtype=np.float64)

    def scaled(self, width: int, height: int, aspect_tol: float = 0.01) -> Camera:
        """Scale intrinsics to a new capture resolution.

        The aspect ratio is validated because the design relies on a single
        shared camera; ``k`` is invariant under uniform image scaling.
        """
        if abs(self.aspect - width / float(height)) > aspect_tol:
            raise ValueError(
                f"Camera aspect {self.aspect:.4f} does not match frame aspect "
                f"{width / float(height):.4f} (tol={aspect_tol})"
            )
        s = width / float(self.width)
        params = self.params.copy()
        if self.model in {"SIMPLE_RADIAL", "SIMPLE_PINHOLE"}:
            params[0] *= s
            params[1] *= s
            params[2] *= s
        elif self.model == "PINHOLE":
            params[0] *= s
            params[1] *= s
            params[2] *= s
            params[3] *= s
        else:
            raise ValueError(f"Unsupported camera model for scaling: {self.model}")
        return Camera(self.model, int(width), int(height), params)
