# 知间 OCR / ASR 推理模块 POC

用于验证 OCR / ASR 技术路线的独立 POC。它不是目标架构中的第三个微服务；目标架构中由 `business-api` 负责 OCR/ASR 业务编排和持久化，模型推理代码迁入 `ai-service/app/inference/`：

- OCR：RapidOCR + PP-OCR ONNX
- ASR：FunASR + SenseVoiceSmall
- GPU：Windows DirectML 加速 OCR；ROCm 路线的后续验证见第 6 节

当前 POC 使用 FastAPI 提供最小测试 API；目标架构中由 Python `ai-service` 内部调用，客户端只访问 Go `business-api`，不得直连推理端口。

## 1. 目录

```text
inference/
├── app/
│   ├── main.py          # FastAPI 接口
│   ├── engines.py       # RapidOCR / SenseVoice 懒加载封装
│   └── settings.py      # 环境变量
├── scripts/
│   ├── generate_assets.py
│   ├── generate_audio.ps1
│   ├── bench_ocr.py
│   ├── bench_asr.py
│   └── check_runtime.py
├── samples/             # 生成样本与结果，不提交大文件
├── Dockerfile
├── docker-compose.yml
└── requirements-*.txt
```

## 2. 本地启动

### 2.1 CPU OCR

```powershell
cd inference
python -m venv .venv
.\.venv\Scripts\python.exe -m pip install -r requirements-ocr.txt
.\.venv\Scripts\python.exe -m uvicorn app.main:app --host 127.0.0.1 --port 8000
```

### 2.2 CPU ASR

```powershell
.\.venv\Scripts\python.exe -m pip install -r requirements-asr.txt
$env:ASR_MODEL_ID="iic/SenseVoiceSmall"
$env:ASR_DEVICE="cpu"
.\.venv\Scripts\python.exe -m uvicorn app.main:app --host 127.0.0.1 --port 8000
```

首次启动会下载约 936 MB 的 SenseVoiceSmall 模型。模型目录由 `MODELSCOPE_CACHE` 控制，默认在用户缓存目录。

### 2.3 Windows DirectML OCR

DirectML 需要单独环境，避免与 CPU 版 `onnxruntime` 混装：

```powershell
python -m venv .venv-dml
.\.venv-dml\Scripts\python.exe -m pip install rapidocr_onnxruntime==1.4.4 --no-deps
.\.venv-dml\Scripts\python.exe -m pip install -r requirements-ocr-directml.txt
.\.venv-dml\Scripts\python.exe -m pip install fastapi uvicorn python-multipart
$env:OCR_USE_DML="true"
.\.venv-dml\Scripts\python.exe -m uvicorn app.main:app --host 127.0.0.1 --port 8000
```

## 3. 测试样本与命令

```powershell
$env:PYTHONPATH=(Get-Location).Path
.\.venv\Scripts\python.exe scripts\generate_assets.py
.\.venv\Scripts\python.exe scripts\generate_audio.ps1
.\.venv\Scripts\python.exe scripts\bench_ocr.py
.\.venv\Scripts\python.exe scripts\bench_asr.py
```

`generate_assets.py` 使用 Windows 微软雅黑字体生成中文试卷样式图片；`generate_audio.ps1` 使用 Windows 中文 TTS 生成 15 秒语音。

## 4. 实测结果

测试环境：Windows、AMD Radeon RX 9070 XT、32 GB 内存、16 核 CPU，未安装 Docker。

### 4.1 OCR

| 环境 | 样本 | 冷启动 | 热请求 | 平均置信度 |
|---|---|---:|---:|---:|
| CPU | `exam_clear.png` | 1252 ms | 约 645–743 ms | 0.948 |
| DirectML | `exam_clear.png` | 约 1127 ms（模型 858 ms + 推理 269 ms） | 约 101 ms | 0.948 |
| CPU | `exam_low_contrast.png` | — | 约 645 ms | 0.971 |
| DirectML | `exam_low_contrast.png` | — | 约 151 ms | 0.971 |
| CPU | `exam_rotated.png` | — | 约 743 ms | 0.948 |
| DirectML | `exam_rotated.png` | — | 约 191 ms | 0.948 |

清晰样图识别结果：

```text
第1题 已知函数 f(x)=x~2+2x+1，求 f(2)的值。
A. 4
B. 8
C. 9
D.12
解析：f(2)=2^2+2×2+1=9，所以答案是C。
知识点：函数求值、代入计算
```

已知问题：

- 数学上标 `x^2` 可能被识别为 `x~2`。
- 低对比度样图中 `2^2` 可能丢失为 `22`。
- 旋转图片会打乱行顺序，且可能把相邻选项合并，需要在 OCR 前做透视校正/旋转，或按文字框重新排序。
- 当前样本是合成图片，不代表真实拍照、手写和复杂公式效果。

### 4.2 ASR

样本：15.03 秒中文 TTS 语音。

| 指标 | CPU |
|---|---:|
| 首次请求 | 15.40 s |
| 模型加载 | 14.73 s |
| 首次推理 | 672 ms |
| 热请求 | 617 ms |
| 热请求 RTF | 0.041 |

识别结果：

```text
之间是一款面向考研和英语四6级的学习应用，用户可以通过学习空间制定计划，完成拍照、判题和背诵检查，再把错题沉淀下来。
```

已知问题：

- “知间”被识别为“之间”。
- “四六级”被识别为“四6级”。
- 当前为合成语音，缺少真实麦克风、噪音、口音和语速样本。
- SenseVoice 的模型注册名与 FunASR 1.4.26 存在兼容问题，POC 通过 ModelScope 下载后传本地快照路径解决。

## 5. API

### OCR

```powershell
curl.exe -X POST -F "file=@samples/exam_clear.png" http://127.0.0.1:8000/v1/ocr
```

### ASR

```powershell
curl.exe -X POST -F "file=@samples/recite_zh.wav" http://127.0.0.1:8000/v1/asr
```

### 健康检查

```powershell
curl.exe http://127.0.0.1:8000/health
```

## 6. 9070 XT 使用建议

已确认本机为 `AMD Radeon RX 9070 XT`，DirectML 可用 provider：

```text
['DmlExecutionProvider', 'CPUExecutionProvider']
```

结论：

- **OCR 已使用 9070 XT 加速**：RapidOCR 通过 ONNX Runtime DirectML 运行，热请求约 101–191 ms。
- **当前 SenseVoice 仍为 CPU**：FunASR 使用 PyTorch，Windows 的 PyTorch 没有 AMD ROCm 后端；`torch-directml` 发布较旧，不建议直接承担 FunASR 生产推理。
- **推荐 GPU 路线**：在 Ubuntu/Linux 上使用 ROCm + PyTorch ROCm。AMD ROCm 当前文档已列出 RX 9070 XT（RDNA4 / gfx1201）支持；需要在目标机器确认内核、驱动和 PyTorch ROCm 版本匹配。
- **Windows 替代 ASR GPU 路线**：可评估 `whisper.cpp` 的 Vulkan/ROCm 后端，但它更适合录音后识别，不是当前 SenseVoice 的流式替代。
- **不建议**在 Windows 上用 `torch-directml` 强行跑 FunASR；版本老、算子覆盖和稳定性不确定。

## 7. Docker

镜像会安装 CPU 版 OCR/ASR 依赖：

```powershell
docker compose up --build
```

当前机器未安装 Docker，因此 Dockerfile 未在本机执行验证。若使用 9070 XT，建议后续增加独立的 Linux ROCm Compose profile，而不是把 ROCm 塞进当前 CPU 镜像。

## 8. 下一步

1. 用 30–100 张真实试卷照片测试 OCR，覆盖倾斜、阴影、手写和公式。
2. 用真实用户录音测试 ASR，加入 VAD、噪声和断句。
3. 将 OCR/ASR 模型代码迁入 `ai-service/app/inference/`，由 `business-api` 通过内部 gRPC 调用；业务状态、结果校验和持久化留在 `business-api`。
4. ASR 目标使用流式音频：客户端向 `business-api` 发 WebSocket，`business-api` 通过内部 gRPC 调用 `ai-service`。
5. 在 Linux + ROCm 环境验证 SenseVoice GPU 推理，记录 VRAM、RTF 和稳定性。
