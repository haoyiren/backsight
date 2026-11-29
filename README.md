# Backsight

**Backsight — 用视觉回到那个机位。**

手机拍一段环境视频 + 一张参考照，PC 端用 XFeat / LightGlue / COLMAP 建稀疏地图；手机端加载地图后用 XFeat + PnP + KLT 做实时视觉重定位，并用 Ghost 参考框和文字引导你回到拍摄机位。

> 当前是 **alpha**：APK 为 debug 签名，适合试用和开发，不建议直接用于生产。网关模式、后台重定位/环形缓存仍在完善。

![Guide](docs/images/guide.jpg)

## 环境要求

完整的软硬件/版本/端口清单见 [docs/environment.md](docs/environment.md)。简版：

- PC：Linux/macOS/WSL2，Python 3.11 + conda，建议 16 GB 内存；GPU 可选
- Android 构建：JDK 21、Android SDK 36 / build-tools 36
- 手机：Android 7.0+，arm64，相机；与 PC 同 Wi-Fi 或 USB `adb reverse`
- 端口：TCP 6666

## 能做什么

- **无需服务器即可验证**：App 内置一张 South Building 地图和查询图，打开「指导」→「测试图」即可跑完整定位流程
- 手机建图：拍参考照 → 录制多视角 → 上传 PC 服务端 → 下载生成的 `map.bin`
- 实时指导：匹配/内点、参考画面 Ghost、黄色参考框、距离/角度、到达提示、快门
- 案例库：下载/删除/重命名、附近筛选、远程缩略图缓存、横竖屏布局
- PC 端：建图、定位、可视化、FastAPI 服务端

| Cases | Mapping |
|---|---|
| ![Cases](docs/images/cases.jpg) | ![Mapping](docs/images/mapping.jpg) |

## 最快体验（只装 App）

1. 打开 [Releases](../../releases/latest)，下载最新的 `backsight-*.apk`
2. 安装并授予 **相机**、**定位** 权限
3. 打开 App →「指导」→ 点「测试图」
4. 预期结果：`匹配 676 · 内点 510 · 误差 1.63 px`

没有服务器时，也可以看「机位案例」里内置的 demo 案例；但**给自己场景建图需要 PC 服务端**。

## 完整流程（手机 + PC）

### 1. 启动 PC 服务端

要求：Linux/macOS、Python 3.11、conda；NVIDIA GPU 可用时会自动用 CUDA，CPU 也能跑但更慢。

```bash
git clone https://github.com/haoyiren/backsight.git
cd relocation

bash scripts/setup_env.sh          # 创建 conda 环境，下载 XFeat 权重，导出 ONNX
conda activate reloc
source scripts/env.sh
bash scripts/run_server.sh         # 默认监听 0.0.0.0:6666
```

`run_server.sh` 会打印本机局域网地址，例如：

```
http://192.168.1.23:6666
```

也可以手动启动：

```bash
python -m vloc.server.app --host 0.0.0.0 --port 6666
```

### 2. 让手机连上服务器

**Wi-Fi（推荐）**

- 手机和电脑在同一局域网
- 电脑防火墙放行 TCP 6666
- App →「设置」→ 服务器地址填 `http://<电脑IP>:6666` → 保存并测试

**USB（临时调试）**

```bash
adb reverse tcp:6666 tcp:6666
```

App 服务器地址保持 `http://127.0.0.1:6666`。

### 3. 建图

1. App →「开始建图」
2. 对准场景，点「拍摄参考照」
3. 点「开始录制」，保持同一方向，缓慢移动手机覆盖不同角度（≥20 帧，≤120 s）
4. 点「停止录制」→「上传建图」
5. 服务端返回成功后，到「机位案例」下载并打开「指导」

真机实测示例：24 帧 → 25/25 注册、7217 点、约 20 s；Guide 394 匹配 / 251 内点，到达误差 0.098 m。

## 维护者：发布 alpha APK

GitHub Actions 会在打 tag 时自动构建并创建 Release（debug 签名）：

```bash
git tag v0.1.0
git push origin main --tags
```

工作流：`.github/workflows/release.yml`；普通 push/PR 会跑
`.github/workflows/ci.yml` 的 Python 测试和 Android lint/build。

## 从源码构建 Android

要求：JDK 21、Android SDK（platform 36 / build-tools 36）。

```bash
cd android
export JAVA_HOME=/path/to/jdk-21
export ANDROID_HOME=/path/to/Android/Sdk
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

如果手机厂商拦截 USB 安装（如小米 `INSTALL_FAILED_USER_RESTRICTED`），可把 APK 推到
`/sdcard/Download/` 用系统文件安装器手动安装。

## 工程结构

详见 [docs/structure.md](docs/structure.md)。核心目录：

```
src/vloc/        PC 建图/定位/服务端/可视化
android/         Android App（Gradle）
models/          本地权重，不提交；make weights/onnx 生成
data/            本地输入/输出/服务端数据，不提交
docs/            环境、架构、地图格式、服务端、算法
scripts/         环境、权重、ONNX、示例数据、启动脚本
```

算法与参数说明见 [docs/algorithm.md](docs/algorithm.md)；App 复刻指南见 [app.md](app.md)。

## 已知限制

- 网关模式只有开关，实际走直连 REST
- 跟踪是同步简化版，没有后台重定位/环形缓存/滞后结果对时
- Mapping 由 CameraX 选择实际支持的分辨率；新版会按参考图比例显示，旧地图需重建
- NNAPI 未在真机验证；不同厂商相机方向/安装策略可能不同
- 服务端无账号密码体系，仅适合局域网/演示

## License

Apache-2.0，见 [LICENSE](LICENSE)。第三方 XFeat 代码许可见 `third_party/accelerated_features/LICENSE`。
