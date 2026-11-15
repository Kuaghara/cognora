from __future__ import annotations

import importlib.util
import os

print("OCR_USE_DML=", os.getenv("OCR_USE_DML", "false"))
if importlib.util.find_spec("onnxruntime") is not None:
    import onnxruntime as ort

    print("onnxruntime=", ort.__version__)
    print("providers=", ort.get_available_providers())
if importlib.util.find_spec("torch") is not None:
    import torch

    print("torch=", torch.__version__)
    print("torch_cuda=", torch.cuda.is_available())
