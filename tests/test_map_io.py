import numpy as np

from vloc.geometry.camera import Camera
from vloc.geometry.pose import Pose
from vloc.localization.map_data import MapData


def test_map_roundtrip(tmp_path):
    rng = np.random.default_rng(1)
    n = 17
    points = rng.normal(size=(n, 3)).astype(np.float32)
    desc = rng.normal(size=(n, 64)).astype(np.float32)
    desc /= np.linalg.norm(desc, axis=1, keepdims=True)
    ids = np.arange(n, dtype=np.uint32) // 2
    colors = rng.integers(0, 256, size=(n, 3), dtype=np.uint8)
    cam = Camera("SIMPLE_RADIAL", 1920, 1080, np.array([1000.0, 960.0, 540.0, -0.02]))
    R = np.eye(3)
    pose = Pose(R, np.array([0.1, -0.2, 0.3]))
    m = MapData(
        camera=cam,
        points=points,
        descriptors=desc,
        point_ids=ids,
        ref_pose=pose,
        ref_depth=4.2,
        ref_image=b"fake-jpeg",
        ref_image_size=(640, 360),
        colors=colors,
        name="South Building",
        rotation=90,
        metadata={"hello": "world"},
    )
    path = tmp_path / "map.bin"
    m.save(path)
    loaded = MapData.load(path)
    assert loaded.camera.model == "SIMPLE_RADIAL"
    assert loaded.camera.params[0] == 1000.0
    assert np.allclose(loaded.points, points)
    assert np.allclose(loaded.descriptors, desc, atol=2e-3)
    assert np.array_equal(loaded.point_ids, ids)
    assert np.array_equal(loaded.colors, colors)
    assert loaded.summary()["has_colors"] is True
    assert np.allclose(loaded.ref_pose.R, pose.R)
    assert np.allclose(loaded.ref_pose.t, pose.t)
    assert loaded.ref_depth == 4.2
    assert loaded.ref_image == b"fake-jpeg"
    assert loaded.ref_image_size == (640, 360)
    assert loaded.metadata["hello"] == "world"
    assert loaded.name == "South Building"
    assert loaded.rotation == 90
    assert loaded.num_unique_points == int(ids.max()) + 1
