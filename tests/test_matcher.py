import numpy as np

from vloc.features.matcher import CosineMatcher, cosine_top2
from vloc.types import Features


def make_features(desc, size=(640, 480)):
    desc = np.asarray(desc, dtype=np.float32)
    desc /= np.linalg.norm(desc, axis=1, keepdims=True)
    return Features(
        keypoints=np.zeros((len(desc), 2), dtype=np.float32),
        scores=np.ones(len(desc), dtype=np.float32),
        descriptors=desc,
        image_size=size,
    )


def test_cosine_top2():
    rng = np.random.default_rng(0)
    db = rng.normal(size=(20, 64)).astype(np.float32)
    db /= np.linalg.norm(db, axis=1, keepdims=True)
    q = db[[3, 7]] + 0.01
    q /= np.linalg.norm(q, axis=1, keepdims=True)
    idx, _idx2, sim, sim2 = cosine_top2(q, db, device="cpu")
    assert list(idx) == [3, 7]
    assert np.all(sim > 0.99)
    assert np.all(sim >= sim2)


def test_ratio_rejects_ambiguous():
    base = np.zeros(64, dtype=np.float32)
    base[0] = 1.0
    other = np.zeros_like(base)
    other[1] = 1.0
    matcher = CosineMatcher(min_cosine=0.5, ratio=0.9, device="cpu")
    query = make_features([base + other])
    target = make_features([base, other / np.linalg.norm(other)])
    q_idx, _m_idx, _ = matcher.match(query, target)
    assert len(q_idx) == 0


def test_same_point_skips_ratio():
    base = np.zeros(64, dtype=np.float32)
    base[0] = 1.0
    nearby = base.copy()
    nearby[1] = 0.03
    nearby /= np.linalg.norm(nearby)
    query = base + 0.015 * np.eye(64, dtype=np.float32)[1]
    query /= np.linalg.norm(query)
    matcher = CosineMatcher(min_cosine=0.5, ratio=0.9, device="cpu")
    q = make_features([query])
    t = make_features([base, nearby])
    # Without point ids the ambiguous pair is rejected.
    assert len(matcher.match(q, t)[0]) == 0
    # With the same point id the ratio test is skipped.
    q_idx, _m_idx, _ = matcher.match(q, t, target_point_ids=np.array([0, 0], dtype=np.uint32))
    assert len(q_idx) == 1
