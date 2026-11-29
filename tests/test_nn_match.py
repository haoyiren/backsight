from pathlib import Path

import numpy as np
import pytest

ROOT = Path(__file__).resolve().parents[1]
MODEL = ROOT / "models" / "nn_match.onnx"


@pytest.mark.skipif(not MODEL.exists(), reason="nn_match.onnx not exported")
def test_nn_match_top2():
    import onnxruntime as ort

    rng = np.random.default_rng(0)
    q = rng.normal(size=(12, 64)).astype(np.float32)
    m = rng.normal(size=(50, 64)).astype(np.float32)
    q /= np.linalg.norm(q, axis=1, keepdims=True)
    m /= np.linalg.norm(m, axis=1, keepdims=True)
    sess = ort.InferenceSession(str(MODEL), providers=["CPUExecutionProvider"])
    vals, idx = sess.run(["top_vals", "top_idx"], {"q": q, "mT": m.T})
    sim = q @ m.T
    exp_idx = np.argsort(-sim, axis=1)[:, :2]
    exp_vals = np.take_along_axis(sim, exp_idx, axis=1)
    assert np.array_equal(idx, exp_idx)
    assert np.allclose(vals, exp_vals, atol=1e-6)
