# OCR / ASR Inference Boundary

This package is the model-inference boundary used by the future
`InferenceService` gRPC implementation. It deliberately does not read
`config/app.yaml`, open network connections, download models, or persist data.

## Entry points

- `OcrEngine` / `AsrEngine`: async protocols implemented by real and fake engines.
- `InferenceExecutor`: applies a deadline, cancellation handling and stable
  `InferenceErrorCode` mapping.
- `RapidOcrAdapter`: lazy RapidOCR adapter. Optional dependencies are imported
  only on first inference.
- `SenseVoiceAdapter` / `ParaformerAdapter`: lazy FunASR adapters. A local,
  pre-provisioned model directory is required; implicit model download is disabled.
- `FakeOcrEngine` / `FakeAsrEngine`: deterministic engines for service tests.

## Integration sketch

```python
executor = InferenceExecutor(timeout_seconds=30)
ocr_engine = RapidOcrAdapter(device="auto")
asr_engine = SenseVoiceAdapter(model_path="/models/SenseVoiceSmall", device="cpu")

response = await executor.recognize(ocr_engine, ocr_request)
response = await executor.transcribe(asr_engine, asr_request)
```

Map `InferenceError.code` to gRPC status in the service layer:

- `INVALID_ARGUMENT` -> `INVALID_ARGUMENT`
- `UNAVAILABLE` -> `UNAVAILABLE`
- `DEADLINE_EXCEEDED` -> `DEADLINE_EXCEEDED`
- `CANCELLED` -> `CANCELLED`
- `RESOURCE_EXHAUSTED` -> `RESOURCE_EXHAUSTED`
- `INTERNAL` -> `INTERNAL`

`asyncio.to_thread` cancellation stops waiting for a running native inference
call, but cannot interrupt a blocking native model call already executing in the
worker thread. Production engines should additionally enforce cooperative
cancellation at the model/runtime layer where supported.