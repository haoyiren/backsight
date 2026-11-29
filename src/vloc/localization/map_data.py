"""``VLOCMAP1`` binary map reader/writer.

Layout (little endian)::

    magic          8 bytes  b"VLOCMAP1"
    header_len     uint32
    header         header_len bytes of UTF-8 JSON
    padding        zero bytes until 4-byte alignment
    points         float32 [N, 3]
    descriptors    float16 [N, 64]
    point_ids      uint32  [N]      # duplicate reference entries share an id
    ref_image      JPEG bytes

The header stores camera intrinsics, reference pose, reference depth and image
metadata.  Duplicate descriptors for a 3D point (the averaged map descriptor and
the reference-view descriptor) share the same ``point_id`` so the localization
ratio test can skip the same-3D-point special case.
"""

from __future__ import annotations

import json
import struct
from dataclasses import dataclass, field
from pathlib import Path

import numpy as np

from ..geometry.camera import Camera
from ..geometry.pose import Pose

MAGIC = b"VLOCMAP1"
DESC_DIM = 64


@dataclass
class MapData:
    camera: Camera
    points: np.ndarray
    descriptors: np.ndarray
    point_ids: np.ndarray
    ref_pose: Pose
    ref_depth: float
    ref_image: bytes = b""
    ref_image_size: tuple[int, int] = (0, 0)
    colors: np.ndarray | None = None
    name: str = ""
    rotation: int | None = None
    version: int = 1
    metadata: dict = field(default_factory=dict)

    def __post_init__(self) -> None:
        self.points = np.asarray(self.points, dtype=np.float32).reshape(-1, 3)
        self.descriptors = np.asarray(self.descriptors, dtype=np.float32).reshape(
            len(self.points), -1
        )
        self.point_ids = np.asarray(self.point_ids, dtype=np.uint32).reshape(-1)
        if not (len(self.points) == len(self.descriptors) == len(self.point_ids)):
            raise ValueError("Map arrays have inconsistent lengths")
        if self.colors is not None:
            self.colors = np.asarray(self.colors, dtype=np.uint8).reshape(len(self.points), 3)
        self.ref_depth = float(self.ref_depth)

    def __len__(self) -> int:
        return len(self.points)

    @property
    def num_unique_points(self) -> int:
        return int(self.point_ids.max()) + 1 if len(self.point_ids) else 0

    def save(self, path: str | Path) -> None:
        path = Path(path)
        path.parent.mkdir(parents=True, exist_ok=True)
        desc = self.descriptors.astype(np.float16)
        has_colors = self.colors is not None
        version = max(self.version, 2) if has_colors else self.version
        header = {
            "version": version,
            "num_points": len(self.points),
            "desc_dim": int(self.descriptors.shape[1]),
            "desc_dtype": "float16",
            "num_unique_points": self.num_unique_points,
            "name": self.name,
            "rotation": self.rotation,
            "camera": {
                "model": self.camera.model,
                "width": int(self.camera.width),
                "height": int(self.camera.height),
                "params": [float(v) for v in self.camera.params],
            },
            "ref_depth": float(self.ref_depth),
            "ref_pose": {"R": np.asarray(self.ref_pose.R, dtype=float).reshape(-1).tolist(), "t": self.ref_pose.t.tolist()},
            "ref_image_size": [int(self.ref_image_size[0]), int(self.ref_image_size[1])],
            "ref_image_bytes": len(self.ref_image),
            "has_colors": has_colors,
            "metadata": self.metadata,
        }
        header_bytes = json.dumps(header, separators=(",", ":"), ensure_ascii=False).encode("utf-8")
        with open(path, "wb") as f:
            f.write(MAGIC)
            f.write(struct.pack("<I", len(header_bytes)))
            f.write(header_bytes)
            pos = f.tell()
            pad = (-pos) % 4
            if pad:
                f.write(b"\x00" * pad)
            f.write(np.ascontiguousarray(self.points, dtype="<f4").tobytes())
            f.write(np.ascontiguousarray(desc, dtype="<f2").tobytes())
            f.write(np.ascontiguousarray(self.point_ids, dtype="<u4").tobytes())
            if has_colors:
                f.write(np.ascontiguousarray(self.colors, dtype=np.uint8).tobytes())
            f.write(self.ref_image)

    @classmethod
    def load(cls, path: str | Path) -> MapData:
        path = Path(path)
        with open(path, "rb") as f:
            magic = f.read(8)
            if magic != MAGIC:
                raise ValueError(f"Not a VLOCMAP1 map: {path}")
            (header_len,) = struct.unpack("<I", f.read(4))
            header = json.loads(f.read(header_len).decode("utf-8"))
            pos = f.tell()
            pad = (-pos) % 4
            if pad:
                f.read(pad)
            n = int(header["num_points"])
            d = int(header.get("desc_dim", DESC_DIM))
            points = np.frombuffer(f.read(n * 3 * 4), dtype="<f4").reshape(n, 3).copy()
            descriptors = np.frombuffer(f.read(n * d * 2), dtype="<f2").reshape(n, d).copy()
            point_ids = np.frombuffer(f.read(n * 4), dtype="<u4").copy()
            has_colors = bool(header.get("has_colors", False)) or int(header.get("version", 1)) >= 2
            colors = None
            if has_colors:
                colors = np.frombuffer(f.read(n * 3), dtype=np.uint8).reshape(n, 3).copy()
            image_bytes = int(header.get("ref_image_bytes", 0))
            ref_image = f.read(image_bytes) if image_bytes else b""

        descriptors = descriptors.astype(np.float32)
        norms = np.linalg.norm(descriptors, axis=1, keepdims=True)
        descriptors = descriptors / np.maximum(norms, 1e-12)
        cam = header["camera"]
        camera = Camera(
            model=cam["model"],
            width=int(cam["width"]),
            height=int(cam["height"]),
            params=np.asarray(cam["params"], dtype=np.float64),
        )
        ref_pose = Pose(
            np.asarray(header["ref_pose"]["R"], dtype=np.float64),
            np.asarray(header["ref_pose"]["t"], dtype=np.float64),
        )
        size = tuple(int(v) for v in header.get("ref_image_size", (0, 0)))
        return cls(
            camera=camera,
            points=points,
            descriptors=descriptors,
            point_ids=point_ids,
            ref_pose=ref_pose,
            ref_depth=float(header["ref_depth"]),
            ref_image=ref_image,
            ref_image_size=size,  # type: ignore[arg-type]
            colors=colors,
            name=str(header.get("name", "")),
            rotation=header.get("rotation"),
            version=int(header.get("version", 1)),
            metadata=header.get("metadata", {}),
        )

    def summary(self) -> dict:
        return {
            "num_points": len(self),
            "num_unique_points": self.num_unique_points,
            "desc_dim": int(self.descriptors.shape[1]) if len(self) else DESC_DIM,
            "camera": {
                "model": self.camera.model,
                "width": self.camera.width,
                "height": self.camera.height,
                "params": self.camera.params.tolist(),
            },
            "ref_depth": self.ref_depth,
            "ref_image_size": list(self.ref_image_size),
            "ref_image_bytes": len(self.ref_image),
            "has_colors": self.colors is not None,
            "name": self.name,
            "rotation": self.rotation,
        }
