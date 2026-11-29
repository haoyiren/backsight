from pathlib import Path

import cv2
import numpy as np

from vloc.config import Config
from vloc.mapping.frames import (
    extract_video_frames,
    list_images,
    select_frames,
    sharpness,
)


def _checker(size=480):
    y, x = np.mgrid[0:size, 0:size]
    img = ((x // 16 + y // 16) % 2 * 255).astype(np.uint8)
    return cv2.cvtColor(img, cv2.COLOR_GRAY2BGR)


def _flat(size=480):
    return np.full((size, size, 3), 128, dtype=np.uint8)


def test_sharpness_orders_images():
    sharp = cv2.cvtColor(_checker(), cv2.COLOR_BGR2GRAY)
    flat = cv2.cvtColor(_flat(), cv2.COLOR_BGR2GRAY)
    assert sharpness(sharp) > sharpness(flat)


def test_select_frames(tmp_path):
    for i in range(20):
        img = _checker() if i % 2 == 0 else _flat()
        cv2.imwrite(str(tmp_path / f"{i:03d}.jpg"), img)
    cfg = Config()
    cfg.capture.server_min_frames = 5
    cfg.frame_selection.max_frames = 10
    selected, infos = select_frames(list_images(tmp_path), cfg)
    assert 5 <= len(selected) <= 10
    assert any(info.kept and info.sharpness > 10 for info in infos)
    assert len(infos) == 20


def test_extract_video_frames(tmp_path):
    video = tmp_path / "clip.avi"
    writer = cv2.VideoWriter(
        str(video), cv2.VideoWriter_fourcc(*"MJPG"), 20.0, (320, 240)
    )
    frame = cv2.resize(_checker(240), (320, 240))
    for i in range(40):
        writer.write(frame)
    writer.release()
    out = tmp_path / "frames"
    paths = extract_video_frames(video, out, interval_ms=200, max_duration_s=10)
    assert len(paths) == 10
    assert all(Path(p).exists() for p in paths)
