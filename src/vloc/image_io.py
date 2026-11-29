"""Image loading / resizing utilities.

The phone records frames with EXIF orientation and the reference photo is
captured separately, so all PC readers normalise EXIF orientation first.  This
also keeps the keypoint coordinate frame consistent between mapping and query.
"""

from __future__ import annotations

from pathlib import Path

import cv2
import numpy as np
from PIL import Image, ImageOps

SUPPORTED_IMAGE_EXTS = {".jpg", ".jpeg", ".png", ".bmp", ".webp", ".tif", ".tiff"}


def read_image(path: str | Path, grayscale: bool = True) -> np.ndarray:
    """Read an image as uint8, applying EXIF orientation."""
    path = Path(path)
    try:
        with Image.open(path) as im:
            im = ImageOps.exif_transpose(im)
            mode = "L" if grayscale else "RGB"
            arr = np.asarray(im.convert(mode))
        if grayscale:
            return np.ascontiguousarray(arr)
        return np.ascontiguousarray(arr[:, :, ::-1])  # RGB -> BGR for OpenCV users
    except Exception:  # noqa: BLE001 - fall back to OpenCV for exotic formats
        mode = cv2.IMREAD_GRAYSCALE if grayscale else cv2.IMREAD_COLOR
        img = cv2.imread(str(path), mode | cv2.IMREAD_IGNORE_ORIENTATION)
        if img is None:
            raise ValueError(f"Cannot read image: {path}")
        if not grayscale:
            img = cv2.cvtColor(img, cv2.COLOR_BGR2RGB)
        return img


def write_image(path: str | Path, image: np.ndarray, quality: int = 95) -> None:
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    params = [int(cv2.IMWRITE_JPEG_QUALITY), int(quality)] if path.suffix.lower() in {".jpg", ".jpeg"} else []
    if not cv2.imwrite(str(path), image, params):
        raise OSError(f"Cannot write image: {path}")


def resize_long_side(
    image: np.ndarray,
    long_side: int,
    allow_upscale: bool = False,
) -> tuple[np.ndarray, float, float]:
    """Resize so that the longer side equals ``long_side``.

    Returns ``(resized, scale_x, scale_y)`` where ``scale_x = original_w / new_w``
    can be used to map coordinates back to the original image.
    """
    h, w = image.shape[:2]
    current = max(h, w)
    if current == long_side or (current < long_side and not allow_upscale):
        return image, 1.0, 1.0
    scale = long_side / float(current)
    new_w = max(1, round(w * scale))
    new_h = max(1, round(h * scale))
    interp = cv2.INTER_AREA if scale < 1.0 else cv2.INTER_LINEAR
    resized = cv2.resize(image, (new_w, new_h), interpolation=interp)
    return resized, w / float(new_w), h / float(new_h)


def jpeg_encode(image: np.ndarray, quality: int = 90) -> bytes:
    if image.ndim == 2:
        image = cv2.cvtColor(image, cv2.COLOR_GRAY2BGR)
    ok, buf = cv2.imencode(".jpg", image, [cv2.IMWRITE_JPEG_QUALITY, quality])
    if not ok:
        raise OSError("JPEG encoding failed")
    return buf.tobytes()


def prepare_reference_image(
    path: str | Path,
    long_side: int = 1080,
    quality: int = 90,
    portrait: bool = False,
) -> tuple[bytes, tuple[int, int]]:
    """Load, optionally rotate to portrait, resize and JPEG-encode a reference."""
    img = read_image(path, grayscale=False)
    if portrait and img.shape[1] > img.shape[0]:
        img = cv2.rotate(img, cv2.ROTATE_90_CLOCKWISE)
    img, _, _ = resize_long_side(img, long_side)
    h, w = img.shape[:2]
    return jpeg_encode(img, quality), (w, h)
