# 工程结构与数据流

## 目录

```
relocation/
├── README.md                 # 设计文档（参数与算法）
├── configs/default.yaml      # 所有可调参数
├── docs/                     # 工程文档
├── models/                   # XFeat / LighterGlue 权重、xfeat.onnx
├── third_party/              # vendored XFeat 官方推理代码（Apache-2.0）
├── scripts/                  # 环境、权重、ONNX、demo 数据脚本
├── src/vloc/                 # 主包
│   ├── config.py             # dataclass 配置
│   ├── image_io.py           # EXIF、灰度、缩放、参考图
│   ├── types.py              # Features
│   ├── geometry/             # 相机、位姿、引导几何
│   ├── features/             # XFeat(torch/onnx)、匹配、HLoc H5 IO
│   ├── mapping/              # 选帧→检索→配对→匹配→SfM→导出
│   ├── localization/         # 地图读取→重定位→KLT 跟踪→引导
│   ├── viz.py                # 2D 叠加 / 3D 点云 / 序列 GIF
│   └── cli/                  # build-map / localize / inspect-map / visualize
└── tests/                    # 单元测试
```

## 建图（服务端 / PC）

```
frames/video
  │  frames.py        抽帧、清晰度+滑窗选帧
  ▼
run/frames/*.jpg      安全文件名，+ reference.jpg
  │  extract.py       XFeat → features.h5
  │  retrieval.py     ResNet50-GeM 全局描述子
  │  pairs.py         顺序窗口 + 检索 top-k + 参考图 top-k
  │  match.py         LighterGlue → matches.h5
  ▼
run/sfm/              HLoc + COLMAP 增量式 SfM（SINGLE + SIMPLE_RADIAL）
  │  reference.py     参考位姿（已注册 / 多帧投票+PnP 回退）
  │  export.py        VLOCMAP1 map.bin（平均描述子 + 参考视角条目）
  ▼
run/map.bin + report.json
```

产物目录：

```
data/runs/<name>/
├── raw_frames/       视频抽出的原始帧（若输入视频）
├── frames/           实际参与建图的帧 + reference.jpg
├── features.h5       HLoc 格式
├── matches.h5        HLoc 格式
├── pairs.txt
├── sfm/              COLMAP 模型 / database.db
├── map.bin           VLOCMAP1
├── map.json          地图头信息
└── report.json       全流程统计
```

## 定位（手机 / PC 一致）

```
query 灰度图
  │  XFeat(onnx) → 1024 点
  │  CosineMatcher：top-2 余弦 + Lowe ratio + 同点特例
  │  solvePnPRansac(EPnP) → solvePnPRefineLM
  ▼
pose (world→camera) ──► guidance.py ──► 位移/朝向/翻滚/到位/参考框
  │
  └─ 下一帧：KLT 前后向光流 → 带初值 PnP → EMA 平滑
```

## 坐标与位姿约定

- 位姿：`X_cam = R @ X_world + t`（与 COLMAP `cam_from_world` 一致）。
- 相机中心：`c = -R.T @ t`。
- 引导位移：`R_cur @ (c_ref - c_cur) / ref_depth`，在**当前相机坐标系**中解释：
  `x` 右、`y` 下、`z` 前。
- 相机模型：`SIMPLE_RADIAL`（`f, cx, cy, k`）；查询分辨率不同时按
  `s = frameW / cam.width` 缩放内参，`k` 不变。
- 建图/参考图宽度比必须一致（默认容差 0.01）。

## 可替换点

- `features/xfeat.py` 与 `features/onnx_xfeat.py`：PC 用 torch，手机对齐用 ONNX。
- `matching.backend: lighterglue | cosine`：建图匹配可退化到余弦。
- `retrieval.enabled`：无网络/无 ResNet 权重时退化为顺序配对。
- `localization` 与 `mapping` 只通过 `MapData` 和 HLoc H5 契约耦合。
