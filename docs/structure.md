# 工程结构

## 源码

```
backsight/
├── README.md                  # 用户入口：下载/安装/建图
├── app.md                     # Android 复刻指南
├── LICENSE / NOTICE
├── .github/workflows/          # CI + debug APK release
├── docs/images/               # README 截图
├── pyproject.toml             # Python 包与依赖
├── requirements.txt
├── environment.yml
├── Makefile                   # setup/weights/onnx/test/build-map/localize
├── configs/
│   └── default.yaml           # 建图/定位默认参数
├── docs/
│   ├── algorithm.md           # 算法/参数设计（原 README）
│   ├── environment.md         # 软硬件/版本/端口
│   ├── architecture.md
│   ├── setup.md
│   ├── map_format.md
│   ├── server.md
│   └── structure.md
├── scripts/
│   ├── run_server.sh
│   ├── setup_env.sh
│   ├── fetch_weights.py
│   ├── export_xfeat_onnx.py
│   ├── export_nn_match_onnx.py
│   └── download_demo_dataset.py
├── src/vloc/                  # PC 端：mapping/localization/features/geometry/server/viz
├── tests/                     # pytest 单元测试
├── third_party/               # accelerated_features 源码
├── models/                    # 权重（本地生成/下载，不提交）
├── data/                      # 输入/输出/服务端数据（本地，不提交）
└── android/                   # Android Studio/Gradle 工程
    ├── app/src/main/java/com/example/vlocguide/
    ├── app/src/main/assets/   # ONNX + demo map/query（提交）
    └── gradle/wrapper/
```

## 不提交的内容

- 构建产物：`android/app/build/`、`android/.gradle/`、`android/build/`、APK/AAB
- Python 缓存：`__pycache__/`、`*.egg-info/`、`.pytest_cache/`、`.ruff_cache/`
- 本机配置：`android/local.properties`、`.idea/`
- 权重：`models/*.pt`、`models/*.onnx`（用 Makefile 生成）
- 运行数据：`data/raw/`、`data/runs/`、`data/maps/`、`data/server/`

Android 的 `app/src/main/assets/` 是例外：其中的 ONNX 和 demo 数据是
APK 运行必需，已提交。`data/raw/.gitkeep` 等占位文件会保留目录结构。

## 最短启动

```bash
# PC 服务端
source scripts/env.sh
python -m vloc.server.app

# Android
cd android
export JAVA_HOME=/home/hyr/miniconda3/envs/android
export ANDROID_HOME=/home/hyr/Android/Sdk
./gradlew :app:assembleDebug
adb reverse tcp:6666 tcp:6666
```
