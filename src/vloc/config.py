"""Typed configuration for the mapping and localization pipelines.

The YAML file is intentionally flat-ish and mirrors the parameter tables in
``README.md``.  ``Config.load`` merges the YAML on top of the dataclass
defaults so a partial config file is enough.
"""

from __future__ import annotations

import os
from dataclasses import dataclass, field, fields, is_dataclass
from pathlib import Path
from typing import Any, TypeVar, get_type_hints

import yaml

PROJECT_ROOT = Path(__file__).resolve().parents[2]

T = TypeVar("T")


def _build(cls: type[T], data: dict[str, Any]) -> T:
    hints = get_type_hints(cls)
    kwargs: dict[str, Any] = {}
    for f in fields(cls):
        if f.name not in data:
            continue
        value = data[f.name]
        expected = hints[f.name]
        if is_dataclass(expected):
            kwargs[f.name] = _build(expected, value or {})
        elif expected is Path:
            kwargs[f.name] = Path(value) if value is not None else None
        else:
            kwargs[f.name] = value
    return cls(**kwargs)  # type: ignore[return-value]


@dataclass
class PathsConfig:
    xfeat_weights: str = "models/xfeat.pt"
    lighterglue_weights: str = "models/xfeat-lighterglue.pt"
    xfeat_onnx: str = "models/xfeat.onnx"
    third_party: str = "third_party/accelerated_features"


@dataclass
class CaptureConfig:
    """Phone side capture settings, kept here so PC tools can reuse them."""

    build_width: int = 1920
    build_height: int = 1080
    guide_width: int = 1280
    guide_height: int = 720
    frame_interval_ms: int = 200
    max_duration_s: int = 120
    min_frames: int = 20
    server_min_frames: int = 10
    jpeg_quality_build: int = 90
    jpeg_quality_reference: int = 95


@dataclass
class FrameSelectionConfig:
    sharpness_width: int = 480
    window: int = 15
    keep_ratio: float = 0.35
    max_frames: int = 180


@dataclass
class XFeatConfig:
    backend: str = "torch"  # "torch" on PC, "onnx" for parity with the phone
    device: str = "cuda"
    long_side: int = 640
    max_keypoints_map: int = 2048
    max_keypoints_query: int = 1024
    detection_threshold: float = 0.05
    nms_kernel: int = 5
    border: int = 4
    descriptor_dim: int = 64
    require_divisible_by: int = 32


@dataclass
class RetrievalConfig:
    enabled: bool = True
    model: str = "resnet50"
    gem_p: float = 3.0
    input_long_side: int = 512
    frame_topk: int = 10
    sequential_window: int = 6
    reference_topk: int = 25
    exhaustive_threshold: int = 12
    device: str = "cuda"


@dataclass
class MatchingConfig:
    backend: str = "lighterglue"  # "lighterglue" | "cosine"
    device: str = "cuda"
    min_cosine: float = 0.70
    ratio: float = 0.90
    min_matches: int = 15


@dataclass
class SfMConfig:
    camera_model: str = "SIMPLE_RADIAL"
    min_registered_images: int = 5
    num_threads: int = 12
    skip_geometric_verification: bool = False


@dataclass
class MapConfig:
    min_track_length: int = 2
    max_reproj_error: float = 4.0
    max_points: int = 40000
    descriptor_dim: int = 64
    descriptor_dtype: str = "float16"
    reference_long_side: int = 1080
    reference_jpeg_quality: int = 90
    reference_portrait: bool = False


@dataclass
class RelocalizationConfig:
    aspect_tol: float = 0.01
    min_keypoints: int = 20
    min_cosine: float = 0.70
    ratio: float = 0.90
    ransac_reproj_px: float = 6.0
    ransac_iterations: int = 1000
    ransac_confidence: float = 0.999
    min_inliers: int = 30
    refine_reproj_px: float = 6.0
    refine_min_inliers: int = 30
    px_scale_base: float = 1280.0


@dataclass
class TrackingConfig:
    ransac_reproj_px: float = 4.0
    ransac_iterations: int = 100
    ransac_confidence: float = 0.99
    min_inliers: int = 25
    min_seed_inliers: int = 25
    kl_x21: int = 21
    kl_pyr_levels: int = 3
    kl_term_eps: float = 0.01
    kl_term_count: int = 30
    fb_check_px: float = 1.0
    degrade_inliers: int = 50
    force_reloc_every: int = 10
    ema_old: float = 0.7
    max_translation: float = 0.5      # normalised by ref_depth
    max_rotation_deg: float = 30.0


@dataclass
class GuidanceConfig:
    pos_tol: float = 0.08
    ang_tol_deg: float = 5.0
    arrive_dist: float = 0.12
    priority_translation: float = 0.15
    max_tips: int = 2
    lost_tolerance: int = 3
    arrive_debounce: int = 3
    draw_reference_quad: bool = True


@dataclass
class Config:
    paths: PathsConfig = field(default_factory=PathsConfig)
    capture: CaptureConfig = field(default_factory=CaptureConfig)
    frame_selection: FrameSelectionConfig = field(default_factory=FrameSelectionConfig)
    xfeat: XFeatConfig = field(default_factory=XFeatConfig)
    retrieval: RetrievalConfig = field(default_factory=RetrievalConfig)
    matching: MatchingConfig = field(default_factory=MatchingConfig)
    sfm: SfMConfig = field(default_factory=SfMConfig)
    map: MapConfig = field(default_factory=MapConfig)
    relocalization: RelocalizationConfig = field(default_factory=RelocalizationConfig)
    tracking: TrackingConfig = field(default_factory=TrackingConfig)
    guidance: GuidanceConfig = field(default_factory=GuidanceConfig)

    @classmethod
    def load(cls, path: str | Path | None = None) -> Config:
        data: dict[str, Any] = {}
        if path is not None:
            with open(path, "r", encoding="utf-8") as f:
                data = yaml.safe_load(f) or {}
        cfg = _build(cls, data)
        cfg.resolve_paths()
        return cfg

    def resolve_paths(self) -> None:
        root = Path(os.environ.get("VLOC_HOME", PROJECT_ROOT))
        for name in ("xfeat_weights", "lighterglue_weights", "xfeat_onnx", "third_party"):
            value = getattr(self.paths, name)
            p = Path(value)
            if not p.is_absolute():
                setattr(self.paths, name, str(root / p))

    @property
    def root(self) -> Path:
        return Path(os.environ.get("VLOC_HOME", PROJECT_ROOT))
