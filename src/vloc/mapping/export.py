"""Export a COLMAP reconstruction to the compact ``VLOCMAP1`` map."""

from __future__ import annotations

import json
from pathlib import Path

import numpy as np

from ..config import Config
from ..geometry.camera import Camera
from ..image_io import prepare_reference_image
from ..localization.map_data import MapData
from ..logging_utils import get_logger
from ..types import Features

logger = get_logger(__name__)


def majority_camera(rec) -> Camera:
    counts: dict[int, int] = {}
    for image in rec.images.values():
        counts[image.camera_id] = counts.get(image.camera_id, 0) + 1
    if not counts:
        raise RuntimeError("Reconstruction has no cameras")
    cam_id = max(counts, key=counts.get)
    return Camera.from_pycolmap(rec.cameras[cam_id])


def export_map(
    rec,
    features: dict[str, Features],
    ref_name: str,
    ref_image_path: str | Path,
    ref_pose,
    out_path: str | Path,
    cfg: Config,
    metadata: dict | None = None,
    ref_registered: bool | None = None,
    image_dir: str | Path | None = None,
    name: str = "",
    rotation: int | None = None,
) -> MapData:
    mcfg = cfg.map
    if image_dir is not None:
        try:
            rec.extract_colors_for_all_images(str(image_dir))
            logger.info("Extracted 3D point colors from images")
        except Exception as exc:  # noqa: BLE001 - colours are nice-to-have
            logger.warning("Could not extract point colors: %s", exc)
    image = None
    for img in rec.images.values():
        if img.name == ref_name:
            image = img
            break
    camera = Camera.from_pycolmap(rec.cameras[image.camera_id]) if image is not None else majority_camera(rec)

    groups = []
    for point in rec.points3D.values():
        track = point.track
        if track.length() < mcfg.min_track_length:
            continue
        if point.error > mcfg.max_reproj_error:
            continue
        descs = []
        ref_desc = None
        for element in track.elements:
            img = rec.images[element.image_id]
            feat = features.get(img.name)
            if feat is None or element.point2D_idx >= len(feat):
                continue
            d = feat.descriptors[element.point2D_idx]
            descs.append(d)
            if img.name == ref_name:
                ref_desc = d
        if not descs:
            continue
        avg = np.mean(descs, axis=0)
        norm = np.linalg.norm(avg)
        if norm < 1e-12:
            continue
        avg = (avg / norm).astype(np.float32)
        color = np.asarray(point.color, dtype=np.uint8).reshape(3)
        if int(color.sum()) == 0:
            color = np.array([185, 185, 185], dtype=np.uint8)
        groups.append(
            {
                "track_len": int(track.length()),
                "xyz": np.asarray(point.xyz, dtype=np.float32),
                "desc": avg,
                "ref_desc": None if ref_desc is None else np.asarray(ref_desc, dtype=np.float32),
                "color": color,
            }
        )

    groups.sort(key=lambda g: -g["track_len"])
    groups = groups[: mcfg.max_points]

    points, descriptors, point_ids, colors = [], [], [], []
    for new_id, group in enumerate(groups):
        points.append(group["xyz"])
        descriptors.append(group["desc"])
        point_ids.append(new_id)
        colors.append(group["color"])
        if group["ref_desc"] is not None:
            points.append(group["xyz"])
            descriptors.append(group["ref_desc"])
            point_ids.append(new_id)
            colors.append(group["color"])

    if not points:
        raise RuntimeError("No map points survived the export filters")

    points_arr = np.asarray(points, dtype=np.float32)
    desc_arr = np.asarray(descriptors, dtype=np.float32)
    ids_arr = np.asarray(point_ids, dtype=np.uint32)
    colors_arr = np.asarray(colors, dtype=np.uint8)

    unique_xyz = np.asarray([g["xyz"] for g in groups], dtype=np.float32)
    depths = (unique_xyz @ ref_pose.R.T + ref_pose.t)[:, 2]
    depths = depths[depths > 1e-6]
    ref_depth = float(np.median(depths)) if len(depths) else 1.0

    ref_bytes, ref_size = prepare_reference_image(
        ref_image_path,
        long_side=mcfg.reference_long_side,
        quality=mcfg.reference_jpeg_quality,
        portrait=mcfg.reference_portrait,
    )

    meta = dict(metadata or {})
    meta.update(
        {
            "num_registered_images": int(rec.num_reg_images()),
            "num_sfm_points": int(rec.num_points3D()),
            "ref_name": ref_name,
            "ref_registered": bool(image is not None if ref_registered is None else ref_registered),
        }
    )
    map_data = MapData(
        camera=camera,
        points=points_arr,
        descriptors=desc_arr,
        point_ids=ids_arr,
        ref_pose=ref_pose,
        ref_depth=ref_depth,
        ref_image=ref_bytes,
        ref_image_size=ref_size,
        colors=colors_arr,
        name=name,
        rotation=rotation,
        metadata=meta,
    )
    out_path = Path(out_path)
    map_data.save(out_path)
    sidecar = out_path.with_suffix(".json")
    sidecar.write_text(
        json.dumps(
            {"summary": map_data.summary(), "metadata": meta},
            indent=2,
            ensure_ascii=False,
        ),
        encoding="utf-8",
    )
    logger.info(
        "Map exported: %d entries / %d unique points -> %s (%.1f MB)",
        len(map_data), map_data.num_unique_points, out_path,
        out_path.stat().st_size / 1e6,
    )
    return map_data
