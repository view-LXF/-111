# Windows 桌面原生运行库目录

按[源码构建说明](../../README.md)取得离线模型包后，在仓库根目录运行 `.\scripts\restore-models.ps1` 还原 WebView2 SDK、ONNX Runtime 和 sherpa-onnx 的 DLL。`desktop/build.ps1` 也能从 `release/EchoGuard-Desktop-v2.0.1.exe` 提取 WebView2 文件。ONNX Runtime 和 sherpa-onnx 仍需另外提供。
