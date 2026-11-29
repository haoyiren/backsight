# Third-party code

## accelerated_features

- Upstream: https://github.com/verlab/accelerated_features
- Paper: "XFeat: Accelerated Features for Lightweight Image Matching", CVPR 2024
- License: Apache-2.0 (see `accelerated_features/LICENSE`)

Only the inference modules (`modules/xfeat.py`, `modules/model.py`,
`modules/interpolator.py`, `modules/lighterglue.py`) are vendored.  The official
weights are downloaded by `scripts/fetch_weights.py` into `models/`.
