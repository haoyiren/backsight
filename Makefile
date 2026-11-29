ENV ?= reloc
PY := conda run -n $(ENV) python
CONFIG ?= configs/default.yaml
RUN ?= data/runs/demo

.PHONY: setup weights onnx test build-map localize inspect clean

setup:
	bash scripts/setup_env.sh

weights:
	$(PY) scripts/fetch_weights.py

onnx: weights
	$(PY) scripts/export_xfeat_onnx.py
	$(PY) scripts/export_nn_match_onnx.py

test:
	$(PY) -m pytest -q

build-map:
	$(PY) -m vloc build-map --config $(CONFIG) --output $(RUN) \
		--images $(IMAGES) --reference $(REFERENCE) --overwrite

localize:
	$(PY) -m vloc localize --config $(CONFIG) --map $(MAP) --image $(IMAGE)

inspect:
	$(PY) -m vloc inspect-map --map $(MAP)

clean:
	rm -rf .pytest_cache src/vloc.egg-info
	find . -type d -name __pycache__ -prune -exec rm -rf {} +
