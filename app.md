
# 机位指导 App（VLOC Guide）复刻设计文档

> 范围：`android/app/src/main/java/com/example/vlocguide` · 版本 0.1.0
> 目的：按本文可独立复刻出等价 App。只覆盖客户端，服务端 SfM 与 `map.bin` 由后端产出。

---

## 1. 产品与原理

**一句话**：把一张参考照片拍回原机位。

| 阶段 | 端 | 做的事 |
| --- | --- | --- |
| 建图 | 手机 | 在参考机位拍一张参考照 → 录制 5fps 环绕视频 → 打包上传 → 服务端 SfM 产出 `map.bin` |
| 指导 | 手机 | 下载 `map.bin`+`ref.jpg` → 端上 XFeat 提特征 → 与地图 3D 点匹配 → PnP 求位姿 → 文字+黄框引导 |
| 定位 | 端上 | 重定位（全图匹配）+ KLT 跟踪（帧间），无 ARCore、无 IMU |

关键取舍：**完全单目视觉**，位姿只来自单帧图像匹配，所以引导只给方向性文字，不给精确米数。

---

## 2. 技术栈（`gradle/libs.versions.toml`）

| 项 | 值 |
| --- | --- |
| AGP / Kotlin | 9.2.1 / 2.2.10（Compose 编译器插件同版本） |
| compileSdk / minSdk / targetSdk | 35 / 24 / 35 |
| ABI | 仅 `arm64-v8a` |
| Compose BOM | 2026.02.01（Material3 + icons-extended） |
| CameraX | 1.4.1（core/camera2/lifecycle/view） |
| ONNX Runtime Android | 1.22.0 |
| OpenCV | 4.12.0（org.opencv:opencv） |
| 网络 / 图片 / 协程 | OkHttp 4.12.0 / Coil 2.7.0 / coroutines 1.9.0 |
| 模型资产 | `assets/xfeat.onnx`（2.6 MB）、`assets/nn_match.onnx`（64 维 top-2） |
| 其它 | `noCompress += "onnx"`；`largeHeap=true`；`pickFirsts libc++_shared.so` |

依赖极简：**无 Navigation、无 Hilt、无 Room**。状态机 + ViewModel + SharedPreferences + 文件目录。

---

## 3. 信息架构与状态机

```
Home ─┬─ Mapping ── DONE → Cases
      ├─ Cases ── Guide ── back → Cases
      └─ Settings
```

- `MainActivity` 里 `enum Screen { Home, Mapping, Cases, Guide }` + `BackHandler`，返回栈固定 `Guide → Cases → Home`。
- 每个页面用 `screenViewModel(key)` 创建 VM，**离开即销毁**：释放 70 MB ONNX 会话与相机绑定，避免串到下一条案例。
- Manifest 不锁方向；`configChanges="orientation|screenSize|screenLayout|smallestScreenSize|keyboardHidden"` 保活 Activity（旋转不重建、不重载模型）。
- 横竖屏判断用 `BoxWithConstraints` 的 `maxWidth > maxHeight`，不用 `Configuration`。

---

## 4. 视觉规范

| 语义 | 值 | 用途 |
| --- | --- | --- |
| 背景 | `#000000` | 全页（取景页必须纯黑） |
| Accent | `#4CC9F0` | 主按钮、进度、取景框、选中 Tab（青蓝） |
| Mint | `#2EE6C5` | 已到达 / 连接成功 / 已下载（青绿） |
| Bg | `#050B14` | 全局深蓝黑背景 |
| Card | `#102437` | 卡片/输入框 |
| Line | `#1E3A5F` | 分隔线/缩略图底 |
| SubText | `#B8D2E8` | 次级文字 |
| TechText | `#7FA6C8` | 技术指标 |
| Danger | `#FB7185` | 删除/停止录制 |
| Warn | `#FFB74D` | 需用户动作（持机方向不符） |
| Danger | `#FFFF8A80` / `#FFFF3B30` | 错误文案 / 录制键 |
| Panel | `#CC1C1C1E` 圆角 12dp | 半透明信息卡 |
| Card | `#FF26262A` 圆角 12–18dp | 列表卡、大按钮 |
| 次级文字 | White 60% | 副标题 |
| 技术文字 | Gray 10–12sp | 内点/耗时/偏差/GPS |

字号：32/22 标题 · 18–22sp 引导语 · 15–16sp 列表标题 · 12–13sp 正文 · 10–11sp 技术。

---



## 5. 页面布局要点

### 5.1 Home（`HomeScreen.kt`）
- 竖屏：Center 列，标题 32sp + 副标题 + 两个 84dp 通栏 BigButton（开始建图 / 机位指导）+ 状态行。内边距 32dp、间距 20dp。
- 横屏（高仅 ~360dp）：标题 22sp，两按钮**并排** `weight(1f)` 各 68dp 高，整页 `verticalScroll`，内边距 16dp、间距 10dp。
- 设置齿轮 `TopEnd + statusBarsPadding + 12dp`；状态行显示 `health()` 结果：Mint「服务器已连接」/ 灰「未连接，可用已下载案例」。

### 5.2 Mapping（`MappingScreen.kt`）
- 预览 `Center`，`aspectRatio(横 16:9 / 竖 9:16, matchHeightConstraintsFirst=横屏)`，与 CameraX FILL_CENTER 一致。
- 竖屏：顶部通栏 Column（TopBar + 信息卡），底部 BottomCenter 控件区 + `navigationBarsPadding` + 16dp。
- 横屏：左侧信息卡收窄为 128dp 竖条并右移避开左侧前摄，落在相机左侧黑边内不遮挡画面；操作区 `CenterEnd`；REVIEW 参考图缩为 108×192dp 缩略图。
- 拍摄页顶部直接提供 `4:3 / 16:9` 画幅快捷切换（REF/READY 可用），设置里也保留同一项。
- 录制失败（帧数不足、录制中转动手机、参考/录制方向不一致）保留参考照并回到 READY；上传失败回到 REVIEW，可直接重试上传或选择重录视频，不需要重拍参考。
- 顶部信息卡居中显示（不再左上角），采用宽卡片布局；标题/提示在左，画幅切换在右。
- 横屏：相机画面、顶部栏、右侧拍摄/录制/Review 按钮保持原布局不变；只把左侧信息卡做成 128dp 窄竖条，落在相机左侧黑边内并避开前置摄像头。
- 五阶段与控件：

| 阶段 | 卡片标题 | 控件 |
| --- | --- | --- |
| REF | 第 1 步：拍摄参考机位 | 快门 76dp；（已拍过）取消重拍 |
| READY | 第 2 步：录制环境 | 录制键 76dp + 重拍参考 |
| RECORDING | 录制中 Ns · M 帧 | 录制键内芯变 28dp 圆角方块=停止 |
| REVIEW | 第 3 步：确认并上传 | 参考图 → 名称输入框 → 重录视频 / 重拍参考 → 上传建图 |
| UPLOADING | 上传中 X% | 进度条 + 按钮禁用 |
| DONE / ERROR | 上传完成 / 出错了 | 再建一个 / 查看案例 / 重录视频 / 重拍参考 |

### 5.3 Cases（`CasesScreen.kt`）
- 四 Tab：`我的素材 / 已下载 / 素材库 / 下载历史`（选中青蓝字 + 下划线；默认 index=2）；列表内容支持左右滑动切换 Tab。
- 竖屏：TopBar（返回 + 昵称）+ TabRow + 状态条 + 列表；列表区左右滑动切 Tab。
- 横屏：左**竖栏 184dp**（返回+标题 20sp / 昵称 / 四个纵向 Tab，选中青蓝字加粗 + 青蓝 16% 底圆角 8dp）；右侧内容区；1dp 分隔；左右栏都加 `statusBarsPadding`，避免返回键和「全部 / 附近 500m」落入状态栏触摸区。
- 列表头：[全部] [附近 500m] chips + 刷新 ⟳ + 当前坐标 `lat, lon ±30m`（灰 12sp）。
- `CaseRow`：horiz 12dp；缩略图 **72dp** 圆角 8dp；文字区 `weight(1f)`；右侧操作列。
- 操作规则：**点击案例区域进入指导**（未下载时先自动下载再进入）；不再有单独「指导」按钮。**我的素材**未下载显示「下载」、并有「删除」（同时删除服务器和本机）；**素材库**未下载显示「下载」；**已下载**显示「删除」（只清本机 map/ref/info）；**下载历史**显示「重新下载」。
- 昵称修改用居中 `AlertDialog`（标题「修改昵称」）。
- 下载历史行：名称、owner、时间；统一显示「重新下载」；本地内容可在「已下载」中打开「指导」；案例已从服务器移除时显示「案例已失效」。

### 5.4 Guide（`GuideScreen.kt`）——核心页
- 竖屏：TopBar；InfoPanel 移到顶部居中并使用宽卡片（技术指标并排一行）；中心预览 + Overlay；`BottomStart` 参考缩略图 84dp（点开 1.6×）、`BottomCenter` 快门 76dp（到达 84dp+Mint 边）、`BottomEnd` 重置 28dp；Toast `bottom 128dp`。
- 横屏：相机画面、返回栏保持原布局不变；左侧信息卡为 128dp 窄竖条（避开前置摄像头、不遮挡画面）；快门固定在右侧垂直中间，重置下移并拉开间距；参考缩略图在右上角（对应竖屏右下角）。
- Overlay：黄框（到达转 Mint）4dp 描边 + 中心 10dp 圆 + 连线；帧间指数缓动 `alpha = 1-exp(-dt*14)`；丢失 3 帧后 3/s 淡出，不冻结不回弹。
- 方向不一致时：全屏相机预览铺满画面，上覆 45% 黑色半透明膜，只显示青蓝色方向提示文字；顶部栏、信息卡、Overlay、快门/重置和参考图全部隐藏；相机分析继续运行，方向恢复后自动还原界面。
- Ghost（参考画面透视叠加）：默认开，alpha 110；到达后降到 45。设置可关。

### 5.5 Settings（`HomeScreen.kt`）
整体 `verticalScroll` + 16dp 内边距，行距 12dp；每组 Choice 带一行灰说明。

| 项 | 选项 | 默认 |
| --- | --- | --- |
| 通过中转网关访问（algorithm=yiren） | 开关 | 开 |
| 网关地址 / 服务器地址 | 输入框 | 见 §7 |
| 建图画面比例 | 4:3 / 16:9（拍摄页可快速切换） | 4:3 |
| 指导时叠加参考画面 | 开关 | 开 |
| 特征图长边 | 448 / 512 / 640 / 800 | 640 |
| 查询关键点上限 | 512 / 768 / 1024 | 0=用地图 header |
| 推理线程 | 2 / 4 / 6 / 8 | 4 |
| 每隔几帧定位一次（stride） | 1 / 2 / 3 | 1 |
| 重定位间隔（relocEvery） | 0 / 1 / 3 / 5 / 10 | 10 |
| 尝试 NNAPI 加速 | 开关 | 关 |

「保存并测试」写回 `AppSettings` 并立即 `health()`，结果绿字显示。

---



---

## 6. 核心算法与参数

### 6.1 特征与匹配（`vloc/XFeat.kt`、`Localizer.kt`）
- 输入灰度，单通道复制成 `[1,1,H,W]`（XFeat 内部对通道取均值），长边缩放到 `maxSide`（默认 640），内部再对齐到 32 的倍数，归一化 1/255，输入名 `image`。
- `xfeat.onnx` 输出 `descriptors (1,64,H/8,W/8)`、`keypoint_logits (1,65,H/8,W/8)`、`heatmap (1,1,H/8,W/8)`。
- 后处理：softmax(65)→去 dustbin→8×8 展开→5×5 NMS→top-k（默认 1024，上限受地图 header 约束）→双三次采样描述子→L2 归一化；检测阈值 `0.05`。
- 描述子存 **float16**，地图侧转置为 `(D, M)` 供 `nn_match.onnx` 输入 `mT`。
- `nn_match.onnx`：`q (N,64)`、`mT (64,M)` → `top_vals/top_idx`；内部再做一次 L2 归一化。
- 互近邻 + Lowe ratio `0.90`（`d1 < ratio*d2` 或同 3D 点放行）。`minCos = 0.70`。

### 6.2 位姿求解
| 参数 | 值 | 说明 |
| --- | --- | --- |
| `relocPx` | 6.0 px | 重定位 RANSAC 重投影阈值（乘 `frameW/1280`） |
| `relocMinInliers` | 30 | 重定位最小内点，EPNP + 1000 iter + 0.999 conf |
| `trackPx` | 4.0 px | 跟踪 PnP 阈值，ITERATIVE，100 iter |
| `trackMinInliers` | 25 | 跟踪最小内点 |
| `smoothAlpha` | 0.45 | 位姿 EMA 权重 |
| `fuseAlpha` | 0.35 | 每帧消化的重定位校正比例 |
| `relocMinGapMs` | 120 | 后台重定位最小间隔 |
| `inlineEvery` | 4 | 丢失时最多每 4 帧内联重定位 |
| `maxStep` | 2.0 | 单帧位移上限（场景尺度倍数） |
| `ringMax` | 20 | 最近帧环形缓存（供滞后重定位结果对时） |

- 模式文字：`reloc / track / hold / lost`。跟踪丢失后保留「hold」冻结位姿，超过 3 帧才报 lost。
- 滞后重定位结果不向前链式推导（快速运动时帧间位移可达 80 px，KLT 桥不过去），而是按 `frameSeq` 与当时的跟踪位姿对比后融合。
- 跟踪种子保留**所有光流验证点**（不只用 PnP 内点），否则种子数指数衰减（248→15 约 8 帧）。

### 6.3 引导（`vloc/Guidance.kt`）
- `POS_TOL = 0.08`（场景尺度单位），`ANG_TOL = 5.0°`。
- 到达：`dist < 0.12`（=POS_TOL×1.5）且光轴夹角 `< 5°` → 「已到达参考机位，可以拍摄」，框转 Mint、快门放大。
- 接近度 `score = (1-dist) × (1-ang/45°)`，0–1，显示前 EMA 0.7/0.3 平滑。
- 文案挑选：最多 2 条；平移优先于旋转；若最大平移分量 > 0.15 则取前两条平移，否则取旋转。
  - 平移：向前/向后、向左/向右、向上/向下
  - 旋转：向左转/向右转、抬头/低头、顺时针/逆时针旋转

### 6.4 持机方向（描述子无旋转不变性）★
XFeat 描述子不具备 90°/180° 旋转不变性，方向错了几乎匹配不上。

**建图侧**
- 录制第一帧 `rotationDegrees` 锁存为 `recRotation`（0/90/180/270），参考照方向单独记 `refRotation`。
- 上传 meta 的 `rotation` **必须用 `recRotation`**，绝不能用「上传那一刻的帧旋转」——用户输案例名时通常已把手机转正，会造成横图库写成竖图。
- 录制中每帧比对，转向时该帧不入库并在预览中央弹 Warn 横幅「请保持竖屏/横屏：录制中不能转动手机」；转回后恢复。
- 停止时 `refRotation != recRotation` 判为无效；上传前再校验一次。

**指导侧**
- 只有 `curRotation == mapRot`（精确相等，不是只比横竖）才可能匹配。
- 仅在**定位失败**时显示提示，文案只有两种：`请把手机横过来`（`mapRot % 180 == 0`）/ `请把手机竖起来`。
- 匹配成功立即清除提示；不写「顶部朝左/右」（取决于机型 sensorOrientation，跨设备不通用）。
- header 无 `rotation` 字段（旧图）时视为未知，**完全不给提示**（`MapData.rotationOrNull`）。

---

---

## 7. 网络与接口（`net/CaseApi.kt`）

两种传输，设置里切换：

| 模式 | 基址 | 特点 |
| --- | --- | --- |
| 直连 REST | `http://127.0.0.1:6666`（默认） | `/api/...`，`Authorization: Bearer <token>` |
| 中转网关 | `https://cloud-agent-composition-pre.vivo.com.cn`（默认开） | `algorithm=yiren`；`/agent/async_task/composition` 提交 → `/agent/async_task/result/composition` 轮询，`POLL_MAX_MS=1000` |

REST 端点：

```
GET   /api/health                       → 连通性
POST  /api/register                     → {token, user}
GET   /api/me            PATCH /api/me  → 昵称
GET   /api/cases?scope=all|mine|nearby & lat & lon & radius=500
GET   /api/cases/{id}
POST  /api/cases         multipart: meta + ref.jpg + frames.zip → {case_id}
PATCH /api/cases/{id}    → name / visibility
GET   /api/cases/{id}/{kind}   kind ∈ map | ref | thumb
DELETE /api/cases/{id}                  # 仅 owner；删除服务器案例、run、upload 和下载记录
GET   /api/downloads / POST /api/cases/{id}/download
```

- 网关模式文件走 base64，并校验 `size` 与 `sha256`，不符即报「校验失败」。
- 本地记录：上传过的 id（`uploads.json`，最多 `MAX_HISTORY=500`）、下载历史 `DownloadRecord(id,name,time,owner)`、随机设备号 `dev_` + 24 hex（`SecureRandom`，不用硬件标识）。

上传 `meta` 字段：
```json
{ "name": "...", "rotation": 90, "width": 1080, "height": 1920,
  "device": "Xiaomi 14", "visibility": "public",
  "capture": { "record_start": 0, "record_end": 0, "ref_time": 0,
               "ref_time_local": "2026-11-25T19:44:00+08:00", "timezone": "Asia/Shanghai" },
  "location": { "lat": 30.29, "lon": 120.07, "acc": 30 } }
```

---

## 8. 数据格式

`map.bin`（魔数 `VLOCMAP1`，小端）：

```
[0..8)   "VLOCMAP1"
[8..12)  int32 headerLen (hl)
[12..)   JSON header (UTF-8, hl bytes)
align →  4 字节对齐
         M × 3   float32  xyz
         M × D   float16  descriptors（逐点：点0的D个half，点1的D个half…）
         M × 4   uint32   point_ids（可忽略；参考视角重复条目共享同一 id）
         若 has_colors：M × 3 uint8 RGB
         若 ref_image_bytes>0：参考图 JPEG bytes
```

header 字段：

- `version`、`num_points`(M)、`desc_dim`(D)、`desc_dtype`
- `name`、`rotation`（0/90/180/270，未知为 `null`）
- `camera{model,width,height,params}`：`SIMPLE_RADIAL` 时 `params=[f,cx,cy,k]`
- `ref_depth`：参考相机看到的地图点深度中位数
- `ref_pose{R[9],t[3]}`：世界→相机（`X_cam = R·X_world + t`）
- `ref_image_size[w,h]`、`ref_image_bytes`、`has_colors`
- `metadata`（可忽略）

App 只读 `xyz + descriptors` 即可定位；`point_ids/colors/ref_image` 可跳过。最小校验：`size >= off + M*12 + M*D*2`，不足报 `map.bin truncated`。旧图没有 `rotation` 时视为未知，不显示方向提示。

本地落盘（`filesDir`）：
```
files/cases/<id>/map.bin     地图
files/cases/<id>/ref.jpg     参考照
files/cases/<id>/info.json   列表条目快照
files/download_history.json  下载历史
files/my_uploads.json        我上传过的 id（≤500）
files/list_<scope>.json      列表缓存
cache/thumbs/<id>.jpg        未下载案例的列表缩略图（按需拉取）
```
`isDownloaded` = `map.bin` 与 `ref.jpg` 同时存在。指导页加载顺序：地图 → ONNX 会话 → 相机绑定。

---




## 9. 采集参数

| 项 | 值 |
| --- | --- |
| 建图相机分辨率 | 1920×1080 |
| 录制帧率 | `INTERVAL_MS = 200`（5 fps） |
| 最长录制 | `MAX_SECONDS = 120` |
| 最短帧数 | 20 帧（不足提示「录制太短」） |
| 帧 JPEG 质量 | 90；参考照 95 |
| 指导相机分辨率 | 跟随地图：4:3=1280×960，16:9=1280×720（`pxScale = frameW/1280`） |
| 参考照旋转 | 解码后按 `refRotation` `postRotate` 摆正再展示/上传 |
| 保存照片 | `Pictures/VlocGuide` |

---

## 10. 权限与安全区

- 权限：`CAMERA`、`INTERNET`、`ACCESS_FINE/COARSE_LOCATION`（可选）、`WRITE_EXTERNAL_STORAGE`(maxSdk 28)；`uses-feature camera required=true`。
- 启动申请相机；进入建图/指导二次校验，未授权 Toast「需要相机权限」并重新申请。
- 位置可选：拒绝仍可建图，只是不上报 GPS。
- 旋转：用 `DisplayListener`（`rememberDisplayRotation`）在旋转时手动把 `targetRotation` 推给 CameraX，否则预览裁剪与叠加坐标会错位。
- 所有顶部栏和靠上按钮加 `statusBarsPadding`，底部按钮/列表加 `navigationBarsPadding`；横屏 Cases 左右栏都避开状态栏触摸区，Map/Guide 的浮层卡也相对状态栏下移，左侧继续用 48dp 起始内边距避开前摄挖孔。

---

## 11. 使用流程

**建图**：首页「开始建图」→ 授权 → 第 1 步拍参考照（5 次重试内）→ 第 2 步从参考机位出发缓慢移动，覆盖多角度，红键录制（5fps ≤120s ≥20 帧）→ 第 3 步确认参考照 + 填名称（可选）→ 打包 zip 上传（进度%）→ 服务端 SfM → 完成页。

**指导**：首页「机位指导」→ 素材库选 Tab → 点案例（未下载先下 map/ref/thumb）→ 加载地图与模型 → 对准场景 → 重定位成功 → 文字 + 黄框引导 → 边框变绿「已到达」→ 快门拍照。「重置」清空跟踪重新重定位。

---

## 12. 关键设计约束

1. **描述子无旋转不变性** → 建图锁定方向、指导精确比对，只做提示不做旋转增强。
2. **横屏高度仅 ~360dp** → 首页并排、素材库改左竖栏、指导三区分置、建图信息卡左上 + 操作区右中。
3. **上传时机方向污染** → `rotation` 取录制首帧锁定值。
4. **端上算力有限** → `stride`、`relocEvery`、`maxSide`（默认 640）、关键点上限、线程数、NNAPI 全部可调；特征图长边只影响查询侧，不影响地图。
5. **无 ARCore / 无惯导** → 位姿仅来自单帧图像匹配，引导只给方向，不给精确距离。
6. **VM 生命周期绑定页面** → 离开即释放 70 MB ONNX 会话与相机，防止跨案例串味。

---
