# 环境需求

本文是完整的软硬件依赖清单。最短安装命令见 [docs/setup.md](setup.md)，
Android 构建/调试见 [android/README.md](../android/README.md)。

## 1. 总览

| 部分 | 必须 | 推荐 |
|---|---|---|
| PC 服务端 | Linux / macOS / WSL2、Python 3.11、conda、git | NVIDIA GPU（CUDA）、16 GB 内存 |
| Android 构建 | JDK 21、Android SDK 36、build-tools 36 | Android Studio 或命令行 SDK |
| 手机 | Android 7.0+（API 24）、相机、Wi-Fi/USB | Android 10+、arm64、3 GB+ 内存 |
| 网络 | PC 和手机同局域网，或 USB adb | 千兆 Wi-Fi/网线 |

## 2. PC 服务端

### 操作系统

- Ubuntu 20.04+ / Debian 11+（推荐，已验证）
- macOS（Intel/Apple Silicon，`pycolmap` 以 wheel 为准）
- Windows 建议使用 **WSL2**；原生 Windows 未验证（脚本是 bash，`pycolmap/hloc` 兼容性较差）

### 必须安装

- **Miniconda/Anaconda**（Python 3.11 环境）
- **git**（`hloc` 从 GitHub 安装，XFeat 源码在 `third_party/`）
- **Python 3.11**（`pycolmap` / `hloc` 兼容性最好；`pyproject` 声明 >=3.10，但不要用 3.13）
- **curl**（健康检查/下载示例数据）
- C/C++ 运行时库（`opencv-python` 需要；Ubuntu：`libgl1 libglib2.0-0`）

### Python 依赖

由 `requirements.txt` / `scripts/setup_env.sh` 安装，主要包括：

| 依赖 | 版本/说明 |
|---|---|
| torch / torchvision | >=2.0；GPU 版需匹配 CUDA 驱动 |
| pycolmap | >=3.13（COLMAP 的 Python 绑定） |
| hloc | GitHub 最新版（`Hierarchical-Localization`） |
| kornia | 0.7.2 |
| onnxruntime | >=1.16（PC 验证/ONNX 后端） |
| opencv-python | >=4.8 |
| fastapi / uvicorn / python-multipart | 服务端 REST |
| numpy / scipy / h5py / Pillow / PyYAML / tqdm | 基础处理 |
| pytest | 测试（可选，`requirements.txt` 已含） |

### GPU（可选）

- NVIDIA 驱动 + CUDA 兼容的 PyTorch 即可；不要求单独装 CUDA Toolkit
- 有 GPU 时建图会用 CUDA，速度明显更快
- 无 GPU 也能跑 CPU，但建图/匹配会慢很多
- 建议显存 >= 8 GB；建图时同时读多帧特征

### 磁盘与内存

- conda 环境 + torch/hloc/pycolmap：约 **8–12 GB**
- Android SDK/构建缓存（如果同机构建）：约 **8–12 GB**
- 示例数据 + 建图产物：每场景几十 MB 到数 GB
- 建议至少预留 **30 GB** 空闲磁盘
- 建议 **16 GB 内存**；8 GB 可跑小场景，但 COLMAP/匹配可能紧张

### 端口

- 默认 REST 端口：**TCP 6666**
- 服务端监听：
  - 本机调试：`127.0.0.1:6666`
  - 手机 Wi-Fi：`0.0.0.0:6666`（`scripts/run_server.sh`）
- PC 防火墙需放行；手机和 PC 必须能互相访问

## 3. Android 构建环境

### 必须安装

- **JDK 21**（AGP 9.2.1；项目 `compileOptions` 为 Java 17，但推荐 JDK 21）
- **Android SDK**
  - platform：**android-36**
  - build-tools：**36.0.0**
  - platform-tools：`adb`
- **Gradle**：使用工程自带 `./gradlew`（Gradle **9.9.3**），不需要系统 Gradle
- **Android Studio**（可选，推荐用于调试/签名）

### 不需要

- NDK / CMake（ONNX Runtime、OpenCV 使用 AAR 预编译包）
- 本机 Gradle 安装

### 版本锁定

| 项 | 版本 |
|---|---|
| compileSdk | 36 |
| targetSdk | 35 |
| minSdk | 24 |
| AGP | 9.2.1 |
| Kotlin | 2.2.10 |
| Gradle wrapper | 9.9.3 |
| Compose BOM | 2025.06.01 |
| CameraX | 1.4.1 |
| ONNX Runtime Android | 1.22.0 |
| OpenCV Android | 4.12.0 |

### 网络/代理

`android/gradle.properties` **不要写死本机代理**。如果构建环境必须走代理，
把配置放在用户级 `~/.gradle/gradle.properties`，例如：

```properties
systemProp.http.proxyHost=127.0.0.1
systemProp.http.proxyPort=7897
systemProp.https.proxyHost=127.0.0.1
systemProp.https.proxyPort=7897
```

## 4. 手机

- Android **7.0+（API 24）**；推荐 Android 10+
- 支持 CameraX 的后置/前置摄像头；自动对焦更好
- **arm64-v8a** 手机；x86_64 仅用于模拟器
- 建议 3 GB+ 内存、500 MB+ 可用存储
- 首次运行授予 **相机**、**定位** 权限
- 安装来源：允许“安装未知应用”（小米/OPPO/vivo 等厂商有额外 USB 安装限制）
- 与 PC 同一 Wi-Fi，或开启 USB 调试并 `adb reverse tcp:6666 tcp:6666`

## 5. 实际使用到的版本

- Python 3.11（conda 环境 `reloc`）
- Java 21
- Gradle 9.9.3
- Android compileSdk 36 / targetSdk 35 / minSdk 24
- 服务端模型：XFeat + LighterGlue + COLMAP
- Android 模型：`android/app/src/main/assets/xfeat.onnx`、`nn_match.onnx`

## 6. 环境自检

```bash
python --version                 # 3.11.x
java -version                    # 21.x
adb version
sdkmanager --list_installed | grep -E "android-36|build-tools;36"
nvidia-smi                       # 可选，有 GPU 时
curl http://127.0.0.1:6666/api/health
```

Android SDK 环境变量：

```bash
export JAVA_HOME=/path/to/jdk-21
export ANDROID_HOME=/path/to/Android/Sdk
export PATH="$ANDROID_HOME/platform-tools:$PATH"
```

## 7. 常见问题

- **`INSTALL_FAILED_USER_RESTRICTED`**：小米/部分厂商限制 USB 安装。把 APK 放到
  `/sdcard/Download/`，用系统文件管理器手动安装；或在开发者选项打开 USB 安装。
- **手机连不上服务器**：确认服务端监听 `0.0.0.0`、PC 防火墙放行 6666、手机和
  PC 同网段；也可用 `adb reverse`。
- **`pycolmap`/`hloc` 安装失败**：优先 Python 3.11 + Linux；Windows 用 WSL2。
- **Torch 下载巨大**：只装 CPU 版可显著减小体积，但建图会慢；GPU 版需匹配驱动。
- **Android 构建卡在下载**：检查 Gradle 代理是否只写在用户级配置中。
