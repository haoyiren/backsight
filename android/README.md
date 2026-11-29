# Backsight — Android

`applicationId = com.hyr.vlocguide`，package/namespace 为
`com.example.vlocguide`。启动组件：

```
com.hyr.vlocguide/com.example.vlocguide.MainActivity
```

> 安装包是 **debug 签名 alpha**；如用于生产请配置自己的 release keystore。
> App 显示名已改为 **Backsight**；`applicationId` 暂保留 `com.hyr.vlocguide` 以兼容已安装版本。

## 环境

完整清单见 [../docs/environment.md](../docs/environment.md)。

- JDK 21
- Android SDK：platform 36、build-tools 36
- 工程自带 Gradle wrapper（Gradle 9.9.3），不要依赖本机 Gradle

```bash
export JAVA_HOME=/path/to/jdk-21
export ANDROID_HOME=/path/to/Android/Sdk
```

## 构建/安装

```bash
cd android
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

如果厂商拦截 USB 安装（例如小米 `INSTALL_FAILED_USER_RESTRICTED`），把
`app-debug.apk` 推到手机 `/sdcard/Download/`，用系统文件管理器手动安装。

首次启动授予相机、定位权限。

## 连接服务端

Wi-Fi：

1. PC 上运行 `scripts/run_server.sh`（监听 `0.0.0.0:6666`）
2. 手机与 PC 同一局域网，防火墙放行 6666
3. App →「设置」→ 服务器地址填 `http://<PC-IP>:6666` → 保存并测试

USB 调试：

```bash
adb reverse tcp:6666 tcp:6666
```

App 服务器地址保持 `http://127.0.0.1:6666`。

## 调试入口

```bash
# 指定页面：home|cases|settings|mapping|guide
adb shell am start -n com.hyr.vlocguide/com.example.vlocguide.MainActivity --es screen cases

# 内置测试图：完整定位 + Ghost + 参考框
adb shell am start -n com.hyr.vlocguide/com.example.vlocguide.MainActivity --ez testImage true

# 内置测试跟踪：测试图 + 平移 8px 后跑 KLT/PnP
adb shell am start -n com.hyr.vlocguide/com.example.vlocguide.MainActivity --ez testTrack true

# 直接打开指定案例
adb shell am start -n com.hyr.vlocguide/com.example.vlocguide.MainActivity \
  --es screen guide --es case c_xxx
```

日志：

```bash
adb logcat -s VlocGuide
```

## 资源

- `app/src/main/assets/xfeat.onnx`（2.6 MB）
- `app/src/main/assets/nn_match.onnx`（64 维 top-2 matcher）
- `app/src/main/assets/demo_map.bin`
- `app/src/main/assets/demo_query.jpg`

地图优先从
`/sdcard/Android/data/com.hyr.vlocguide/files/cases/<id>/map.bin` 读取；
demo 不存在时回退到 assets。

## 已知限制

- 网关模式只有开关，实际走直连 REST
- 跟踪是同步简化版，没有后台重定位/环形缓存
- Mapping 实际分辨率由 CameraX/相机决定，UI 按参考图比例显示
- NNAPI 未在真机验证
