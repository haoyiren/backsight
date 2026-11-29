import numpy as np
import pytest

from vloc.config import GuidanceConfig
from vloc.geometry.camera import Camera
from vloc.geometry.guidance import compute_guidance
from vloc.geometry.pose import Pose, rotation_matrix_to_quaternion, smooth_pose


def make_camera():
    return Camera("SIMPLE_RADIAL", 1920, 1080, np.array([1000.0, 960.0, 540.0, 0.01]))


def test_camera_scaling():
    cam = make_camera()
    scaled = cam.scaled(1280, 720)
    assert scaled.width == 1280 and scaled.height == 720
    assert scaled.fx == pytest.approx(1000 * 1280 / 1920)
    assert scaled.cx == pytest.approx(960 * 1280 / 1920)
    assert scaled.k1 == pytest.approx(0.01)
    K = scaled.K()
    assert K[0, 0] == pytest.approx(scaled.fx)
    with pytest.raises(ValueError):
        cam.scaled(1000, 1000)


def test_pose_inverse_and_center():
    R, _ = np.linalg.qr(np.random.default_rng(0).normal(size=(3, 3)))
    if np.linalg.det(R) < 0:
        R[:, 0] *= -1
    pose = Pose(R, np.array([1.0, 2.0, 3.0]))
    inv = pose.inverse()
    composed = Pose(pose.R @ inv.R, pose.R @ inv.t + pose.t)
    assert np.allclose(composed.R, np.eye(3), atol=1e-8)
    assert np.allclose(composed.t, 0, atol=1e-8)
    assert np.allclose(pose.center, -R.T @ pose.t)
    q = rotation_matrix_to_quaternion(pose.R)
    assert np.linalg.norm(q) == pytest.approx(1.0)


def test_guidance_arrived():
    cfg = GuidanceConfig()
    p = Pose.identity()
    g = compute_guidance(p, p, 2.0, cfg)
    assert g.arrived
    assert g.tips == ["已到位"]
    assert g.dist == pytest.approx(0.0)


def test_guidance_translation_and_rotation():
    cfg = GuidanceConfig()
    cur = Pose.identity()
    # Reference camera is 1m to the right, same orientation.
    ref = Pose(np.eye(3), np.array([-1.0, 0.0, 0.0]))  # center = (1, 0, 0)
    g = compute_guidance(cur, ref, 1.0, cfg)
    assert not g.arrived
    assert "向右移动" in g.tips
    assert g.displacement[0] == pytest.approx(1.0)

    # Reference camera yawed to the left by 20 degrees.
    th = np.radians(20)
    Ry = np.array([[np.cos(th), 0, np.sin(th)], [0, 1, 0], [-np.sin(th), 0, np.cos(th)]])
    ref_rot = Pose(Ry, np.zeros(3))
    g2 = compute_guidance(cur, ref_rot, 1.0, cfg)
    assert "向左转" in g2.tips
    assert g2.yaw_deg == pytest.approx(-20.0, abs=1e-4)


def test_guidance_reference_quad():
    cfg = GuidanceConfig()
    K = np.array([[500.0, 0, 320.0], [0, 500.0, 240.0], [0, 0, 1.0]])
    p = Pose.identity()
    quad = compute_guidance(
        p, p, 1.0, cfg, K_cur=K, K_ref=K, ref_size=(640, 480)
    ).ref_quad
    assert quad is not None
    assert np.allclose(quad[0], [0, 0], atol=1e-6)
    assert np.allclose(quad[2], [639, 479], atol=1e-6)


def test_smooth_pose_orthonormal():
    old = Pose.identity()
    th = np.radians(10)
    Rz = np.array([[np.cos(th), -np.sin(th), 0], [np.sin(th), np.cos(th), 0], [0, 0, 1]])
    new = Pose(Rz, np.array([1.0, 0, 0]))
    sm = smooth_pose(old, new, 0.7)
    assert np.allclose(sm.R @ sm.R.T, np.eye(3), atol=1e-8)
    assert np.linalg.det(sm.R) == pytest.approx(1.0)
    assert np.allclose(sm.t, [0.3, 0, 0])
