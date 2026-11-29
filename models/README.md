# 模型权重

`.pt` / `.onnx` 权重默认不提交，避免把大二进制放进 Git。

```bash
source scripts/env.sh
make weights        # 下载 XFeat 原始权重到 models/*.pt
make onnx           # 导出 models/xfeat.onnx、models/nn_match.onnx
```

Android 运行所需的两个 ONNX 和示例地图已经提交在
`android/app/src/main/assets/`，因此只构建 App 时不需要先执行上面的命令。
