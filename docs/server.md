# VLOC Guide 服务端（PC）

最小 REST 服务，供 Android App 直连（默认 `http://127.0.0.1:6666`）。

```bash
source scripts/env.sh

# 本机调试（默认 127.0.0.1）
python -m vloc.server.app

# 手机 Wi-Fi 调试（监听所有网卡，并在 App 里填 http://<PC-IP>:6666）
bash scripts/run_server.sh
# 等价于：python -m vloc.server.app --host 0.0.0.0 --port 6666

# 手机 USB 调试（App 里服务器地址保持 127.0.0.1:6666）
adb reverse tcp:6666 tcp:6666
```

可通过环境变量覆盖默认监听：`VLOC_HOST`、`VLOC_PORT`。

> 监听 `0.0.0.0` 会暴露到局域网；仅建议在可信网络/演示环境使用。防火墙需放行
> TCP 6666。

启动时会自动把 `data/runs/south-building/map.bin` 作为 `demo` 案例写入
`data/server/cases/demo/`（map.bin/ref.jpg/thumb.jpg/info.json）。新克隆如果没有
PC 建图产物，会回退使用 `android/app/src/main/assets/demo_map.bin`。

## 端点

- `GET  /api/health`
- `POST /api/register` → `{token,user}`
- `GET/PATCH /api/me`（昵称）
- `GET  /api/cases?scope=all|mine|nearby&lat&lon&radius`
- `GET  /api/cases/{id}`、`/map`、`/ref`、`/thumb`
- `POST /api/cases`（multipart：`meta`、`ref`、`frames.zip`）→ 在独立的
  spawn 子进程里跑 `MappingPipeline`，成功返回建好的案例；失败返回 500
- `DELETE /api/cases/{id}`（仅 owner；删除案例文件、run、upload 和下载记录）
- `PATCH /api/cases/{id}`（name/visibility）
- `GET  /api/downloads`、`POST /api/cases/{id}/download`

## 已验证

- 注册/列表/健康检查
- 上传 30 帧 South Building：COLMAP 31/31 注册、9352 点、约 9.6s
- 隔离子进程成功路径：9304 点、约 12.5s；HTTP 200，服务仍健康
- 隔离子进程崩溃路径：静态重复帧让 poselib abort，API 返回 500 且
  `/api/health` 仍 200（不再杀服务进程）
- 下载 map/ref/thumb、下载记录
- App（x86_64 模拟器）注册、列表、下载、Guide 加载下载地图（502 内点）
- App 上传静态帧到服务端（触发建图失败）→ 服务端保持存活，App 收到错误

## 说明

- Demo 使用直连 REST + `usesCleartextTraffic`；仅本地开发用。
- COLMAP/poselib 对退化帧可能直接 abort；因此建图不放在 uvicorn 主进程，
  而是 spawn 子进程，超时 900s，子进程异常时返回可读的 500。
- 网关模式（vivo `/agent/async_task/...`）仅保留开关和说明，尚未实现。
- 服务端令牌是随机 Bearer token，无密码体系，仅 demo。
