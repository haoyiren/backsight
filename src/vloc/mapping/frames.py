"""Frame extraction and server-side selection."""

from __future__ import annotations

from dataclasses import dataclass
from pathlib import Path

import cv2
import numpy as np

from ..config import Config
from ..image_io import SUPPORTED_IMAGE_EXTS, read_image, resize_long_side
from ..logging_utils import get_logger

logger = get_logger(__name__)


@dataclass
class FrameInfo:
    name: str
    path: Path
    sharpness: float
    kept: bool


def list_images(directory: str | Path) -> list[Path]:
    directory = Path(directory)
    files = [
        p
        for p in directory.iterdir()
        if p.is_file() and p.suffix.lower() in SUPPORTED_IMAGE_EXTS
    ]
    return sorted(files, key=lambda p: p.name.lower())


def extract_video_frames(
    video: str | Path,
    out_dir: str | Path,
    interval_ms: int = 200,
    max_duration_s: int = 120,
    jpeg_quality: int = 90,
) -> list[Path]:
    """Extract frames every ``interval_ms`` (capped at ``max_duration_s``)."""
    out_dir = Path(out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    cap = cv2.VideoCapture(str(video))
    if not cap.isOpened():
        raise OSError(f"Cannot open video: {video}")
    fps = cap.get(cv2.CAP_PROP_FPS) or 30.0
    total = int(cap.get(cv2.CAP_PROP_FRAME_COUNT))
    step = max(1, round(fps * interval_ms / 1000.0))
    max_frames = int(max_duration_s * 1000 / interval_ms)
    logger.info(
        "Video: %.1f fps, %d frames; sampling every %d frames (%.0f ms), max %d",
        fps, total, step, interval_ms, max_frames,
    )
    paths: list[Path] = []
    idx = 0
    kept = 0
    while kept < max_frames:
        ok, frame = cap.read()
        if not ok:
            break
        if idx % step == 0:
            name = f"frame_{kept:06d}.jpg"
            path = out_dir / name
            cv2.imwrite(str(path), frame, [cv2.IMWRITE_JPEG_QUALITY, jpeg_quality])
            paths.append(path)
            kept += 1
        idx += 1
    cap.release()
    logger.info("Extracted %d frames to %s", len(paths), out_dir)
    return paths


def sharpness(image: np.ndarray, width: int = 480) -> float:
    h, w = image.shape[:2]
    if w != width:
        new_h = max(1, round(h * width / w))
        image = cv2.resize(image, (width, new_h), interpolation=cv2.INTER_AREA)
    return float(cv2.Laplacian(image, cv2.CV_64F).var())


def sliding_median(values: np.ndarray, window: int = 15) -> np.ndarray:
    half = max(1, window // 2)
    out = np.empty_like(values, dtype=np.float64)
    for i in range(len(values)):
        lo = max(0, i - half)
        hi = min(len(values), i + half + 1)
        out[i] = np.median(values[lo:hi])
    return out


def select_frames(
    paths: list[Path],
    cfg: Config,
) -> tuple[list[Path], list[FrameInfo]]:
    """Apply the sharpness + sliding-median filter from the design."""
    scfg = cfg.frame_selection
    min_frames = cfg.capture.server_min_frames
    if len(paths) < min_frames:
        raise ValueError(
            f"Only {len(paths)} frames provided; at least {min_frames} are required"
        )

    scores = np.array([sharpness(read_image(p, grayscale=True), scfg.sharpness_width) for p in paths])
    medians = sliding_median(scores, scfg.window)
    keep = (scores > 0) & (scores >= medians * scfg.keep_ratio)
    infos = [FrameInfo(p.name, p, float(s), bool(k)) for p, s, k in zip(paths, scores, keep)]

    kept = [info for info in infos if info.kept]
    if len(kept) < min_frames:
        logger.warning(
            "Sharpness filter kept only %d/%d frames; relaxing to top %d",
            len(kept), len(paths), min_frames,
        )
        order = np.argsort(-scores)
        selected = set(order[:min_frames].tolist())
        for i, info in enumerate(infos):
            info.kept = i in selected
        kept = [info for info in infos if info.kept]

    if len(kept) > scfg.max_frames:
        idx = np.linspace(0, len(kept) - 1, scfg.max_frames).round().astype(int)
        selected_names = {kept[i].name for i in idx}
        for info in infos:
            info.kept = info.name in selected_names
        kept = [info for info in infos if info.kept]

    logger.info(
        "Frame selection: %d -> %d kept (sharpness threshold ratio %.2f)",
        len(paths), len(kept), scfg.keep_ratio,
    )
    return [info.path for info in kept], infos


def stage_frames(
    selected: list[Path],
    out_dir: str | Path,
    reference_path: str | Path,
    frame_jpeg_quality: int = 90,
    reference_jpeg_quality: int = 95,
    max_long_side: int | None = None,
) -> tuple[list[str], str]:
    """Copy selected frames to a safe, space-free naming scheme.

    Returns ``(frame_names, reference_name)``.  Image names are normalised
    because COLMAP's pair files are whitespace separated.
    """
    out_dir = Path(out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    names: list[str] = []
    for i, src in enumerate(selected):
        name = f"frame_{i:06d}.jpg"
        dst = out_dir / name
        img = read_image(src, grayscale=False)
        if max_long_side is not None:
            img, _, _ = resize_long_side(img, int(max_long_side))
        cv2.imwrite(str(dst), img, [cv2.IMWRITE_JPEG_QUALITY, frame_jpeg_quality])
        names.append(name)

    # Enforce the shared-camera constraint: the reference must have the same
    # image size as the mapping frames.
    ref_img = read_image(reference_path, grayscale=False)
    if selected:
        first = read_image(selected[0], grayscale=False)
        if max_long_side is not None:
            first, _, _ = resize_long_side(first, int(max_long_side))
        fh, fw = first.shape[:2]
        rh, rw = ref_img.shape[:2]
        if abs(fw / fh - rw / rh) > 0.01:
            raise ValueError(
                f"Reference aspect {rw / rh:.4f} differs from frames {fw / fh:.4f}"
            )
        if (rw, rh) != (fw, fh):
            ref_img = cv2.resize(ref_img, (fw, fh), interpolation=cv2.INTER_AREA)
    ref_name = "reference.jpg"
    cv2.imwrite(
        str(out_dir / ref_name),
        ref_img,
        [cv2.IMWRITE_JPEG_QUALITY, reference_jpeg_quality],
    )
    names.append(ref_name)
    return names, ref_name
