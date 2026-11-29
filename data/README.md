# 本地数据目录

这些目录是**运行时数据**，默认不提交到 Git，只保留 `.gitkeep`：

| 目录 | 内容 | 是否提交 |
|---|---|---|
| `data/raw/` | 输入图像/视频（示例：`south-building/`） | 否 |
| `data/runs/` | PC 建图产物（`map.bin`、SfM、report、viz） | 否 |
| `data/maps/` | 额外导出的地图 | 否 |
| `data/server/` | 服务端 cases/uploads/runs/users.json | 否 |

## 获取示例数据

```bash
source scripts/env.sh
python scripts/download_demo_dataset.py
python -m vloc build-map \
  --images data/raw/south-building/frames \
  --reference data/raw/south-building/reference.jpg \
  --output data/runs/south-building \
  --name "South Building" --overwrite
```

服务端启动时会优先用 `data/runs/south-building/map.bin` 作为 `demo` 案例；
如果没有，则回退到 Android 内置的 `android/app/src/main/assets/demo_map.bin`。
