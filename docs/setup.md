# 环境与快速开始

> 完整软硬件/版本清单见 [environment.md](environment.md)。

## 1. 创建环境

推荐 Python 3.11（`pycolmap` / `hloc` 兼容性最好）。

```bash
bash scripts/setup_env.sh          # conda create -n reloc
conda activate reloc
source scripts/env.sh              # 把 src/ 加入 PYTHONPATH
python -m vloc --help
```

脚本会安装 `requirements.txt`、下载 XFeat 权重并导出 `models/xfeat.onnx`。
如果已经有 conda 环境，也可以：

```bash
pip install -r requirements.txt
python scripts/fetch_weights.py
python scripts/export_xfeat_onnx.py
pip install -e .
```

> `hloc` 以 git 方式安装（`hloc @ git+https://github.com/cvg/Hierarchical-Localization.git`），
> 它会安装 `pycolmap` 和 `lightglue`。

## 2. 权重与 ONNX

```bash
python scripts/fetch_weights.py          # models/xfeat.pt, models/xfeat-lighterglue.pt
python scripts/export_xfeat_onnx.py      # models/xfeat.onnx (opset 17, IR 8)
python scripts/export_nn_match_onnx.py   # models/nn_match.onnx (64-d top-2 matcher)
```

ONNX 输入 `image (1,1,H,W)`，输出：

| 输出 | 形状 | 说明 |
|---|---|---|
| `descriptors` | `(1,64,H/8,W/8)` | dense 描述子 |
| `keypoint_logits` | `(1,65,H/8,W/8)` | 64 格 + dustbin |
| `heatmap` | `(1,1,H/8,W/8)` | 可靠性 |

`nn_match.onnx` 输入 `q (N,64)`、`mT (64,M)`，输出 `top_vals (N,2)`、`top_idx (N,2)`；内部再做一次 L2 归一化，结果即余弦相似度。

稀疏化（softmax→去 dustbin→8×8 展开→NMS→top-k→双三次采样）在
`features/onnx_xfeat.py` 中完成，手机端按同样步骤实现即可。

## 3. 建图

```bash
# 输入：帧目录（或 --video）+ 参考照片
python -m vloc build-map \
  --images data/raw/my_scene/frames \
  --reference data/raw/my_scene/reference.jpg \
  --output data/runs/my_scene \
  --name "My Scene" \
  --overwrite
```

常用可选项：

- `--no-select`：跳过清晰度选帧。
- `--max-long-side 1536`：建图前统一缩小帧（PC 上加速 COLMAP）。
- `--name "My Scene"`：写入 `map.bin` header，App 显示用。
- `--rotation 90`：App 方向校验用；PC 建图不知道时可省略（写 `null`，App 不提示方向）。
- 配置：`--config configs/default.yaml`。

产物：`data/runs/my_scene/map.bin`、`report.json`、`sfm/` 等。

## 4. 重定位

```bash
# 单张
python -m vloc localize --map data/runs/my_scene/map.bin \
  --image query.jpg

# 图像序列 / 视频（KLT 跟踪 + 定期重定位）
python -m vloc localize --map data/runs/my_scene/map.bin \
  --images data/raw/my_query_frames --output result.json

# 用 ONNX 后端验证手机一致性
python -m vloc localize --map ... --image ... --backend onnx
```

输出 JSON 包含：`status`、`pose`（R/t/四元数/相机中心）、`guidance`
（dist/yaw/pitch/roll/angle/arrived/tips/score/ref_quad）、匹配与内点统计。

## 5. 可视化

```bash
# 单帧：内点、参考框、引导面板 + 3D 点云 + 交互式 HTML
vloc visualize --map data/runs/my_scene/map.bin \
  --image data/raw/my_scene/frames/frame_000020.jpg

# 序列：额外生成 sequence.gif 与 6 帧拼接图
vloc visualize --map data/runs/my_scene/map.bin \
  --images data/raw/my_scene/frames
```

默认输出到 `<map 所在目录>/viz/`：

| 文件 | 内容 |
|---|---|
| `query_overlay.png` | 绿色内点、橙色参考画面框、匹配/内点/误差/距离/角度/提示 |
| `map_3d.png` | 3D 点云 + 建图相机轨迹 + 红/绿参考/查询相机 |
| `visualization.html` | **单文件彩色总览**：可交互 3D + 查询/参考图 + 指标 |
| `summary.png` | 参考图 + 查询叠加 + 3D 点的汇总图 |
| `sequence.gif` / `contact_sheet.png` | 序列定位过程 |

## 6. 测试

```bash
pytest -q
```

单元测试覆盖内参缩放、位姿、引导几何、ratio/同点特例、地图读写、选帧与抽帧。
端到端冒烟测试需要真实多视角图像（见 `scripts/download_demo_dataset.py`）。
