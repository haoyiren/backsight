# VLOCMAP1 地图格式

地图是**自包含**的单个二进制文件，手机端只需 `map.bin` 即可定位与显示参考图。

## 布局（小端）

| 偏移 | 类型 | 内容 |
|---|---|---|
| 0 | 8 bytes | magic `VLOCMAP1` |
| 8 | uint32 | header 长度 `H` |
| 12 | `H` bytes | UTF-8 JSON header |
| 12+H | 0–3 bytes | 零填充到 4 字节对齐 |
| … | float32 `[N,3]` | 地图点 XYZ（SfM 尺度） |
| … | float16 `[N,64]` | 描述子（逐点 64 个 half；已 L2 归一化） |
| … | uint32 `[N]` | `point_id`：同一 3D 点的多个描述子共享 id（App 可跳过） |
| … | uint8 `[N,3]` | 若 `has_colors`：真实图像 RGB（App 可跳过） |
| … | bytes | 参考图 JPEG（可选） |

## Header

```json
{
  "version": 2,
  "name": "South Building",
  "rotation": null,
  "num_points": 12345,
  "desc_dim": 64,
  "desc_dtype": "float16",
  "num_unique_points": 11000,
  "camera": {
    "model": "SIMPLE_RADIAL",
    "width": 1920,
    "height": 1080,
    "params": [1400.0, 960.0, 540.0, -0.01]
  },
  "ref_depth": 3.7,
  "ref_pose": {"R": [[...]], "t": [...]},
  "ref_image_size": [1080, 608],
  "ref_image_bytes": 123456,
  "has_colors": true,
  "metadata": {"num_registered_images": 30, "ref_registered": true}
}
```

## 关键点

- **一张地图两种描述子来源**：每个 3D 点先存所有观测帧描述子的平均值；若参考图
  观测到该点，再追加一条参考视角原始描述子。两条共享 `point_id`，定位时若 top-2
  落在同一 `point_id`，跳过 ratio test。
- `ref_depth`：参考相机看到的保留下来的地图点深度中位数（`z > 0`），用于把平移
  变成无量纲量。
- 参考图：按配置可旋转为竖直、长边 ≤1080、JPEG 90；`ref_image_size` 与
  `ref_pose`/内参一起用于画参考框。
- `points` 已按 track 长度降序截断（默认 40000 个唯一 3D 点）。
- `rotation` 为 App 采集时首帧锁定的显示旋转（0/90/180/270）；PC 建图未知时写 `null`，App 不做方向提示。
- App 只读 `points + descriptors`，后面的 `point_ids/colors/ref_image` 可跳过。
