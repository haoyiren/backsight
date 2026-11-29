#!/usr/bin/env bash
# Create the dedicated conda environment and install all dependencies.
set -euo pipefail

ENV_NAME="${1:-reloc}"
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

if ! command -v conda >/dev/null 2>&1; then
  echo "conda not found; install Miniconda first" >&2
  exit 1
fi

if conda env list | awk '{print $1}' | grep -qx "$ENV_NAME"; then
  echo "Environment '$ENV_NAME' already exists"
else
  conda create -n "$ENV_NAME" python=3.11 -y
fi

conda run -n "$ENV_NAME" pip install --upgrade pip
conda run -n "$ENV_NAME" pip install -r requirements.txt

if [ ! -d "$ROOT/third_party/accelerated_features/modules" ]; then
  echo "Fetching XFeat source..."
  git clone --depth 1 https://github.com/verlab/accelerated_features.git \
    "$ROOT/third_party/accelerated_features"
fi

conda run -n "$ENV_NAME" python scripts/fetch_weights.py
conda run -n "$ENV_NAME" python scripts/export_xfeat_onnx.py
conda run -n "$ENV_NAME" python scripts/export_nn_match_onnx.py
conda run -n "$ENV_NAME" pip install -e . --no-deps

echo
echo "Environment ready. Run:"
echo "  conda activate $ENV_NAME"
echo "  source scripts/env.sh"
echo "  python -m vloc --help"
