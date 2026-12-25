# SmartHeritageKit — Qualcomm AI Hub INT8 Profiling & Verification Report (QVIC)

- **Generated At**: `2026-12-24 17:44:16 UTC`
- **Target Snapdragon Device**: `Samsung Galaxy S24 (Family)`
- **Target Runtime**: `onnx` (ONNX Runtime QNN HTP / Hexagon NPU Execution Provider)
- **Deployment Mode**: 100% On-Device Offline (`app/src/main/assets/models/`)

## 1. Performance & NPU Offload Summary

| Task | Model | Precision | Input Shape | Avg Latency (ms) | NPU Offload (%) | GPU / CPU Fallback (%) | Peak RAM (MB) | Tensor Sanity | Exported File (MB) |
| :--- | :--- | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :--- |
| Vision Retrieval | `mobilenet_v3_large` | INT8 (W8A8) | `[1, 3, 224, 224]` | **0.36 ms** | **100.0%** (134 layers) | 0.0% (GPU 0.0% / CPU 0.0%) | 65.6 MB | PASS (No NaN/Inf) | `app/src/main/assets/models/vision_landmark_int8.onnx` (0.30 MB) |
| AR Depth Occlusion | `depth_anything_v2` | INT8 (W8A8) | `[1, 3, 518, 518]` | **99.17 ms** | **93.4%** (656 layers) | 6.6% (GPU 0.0% / CPU 6.6%) | 444.1 MB | PASS (No NaN/Inf) | `app/src/main/assets/models/depth_small_int8.onnx` (0.84 MB) |

## 2. Direct Qualcomm AI Hub Job Links (Audit Trail for QVIC Judges)

| Model | Quantize Job (INT8) | Compile Job | Profile Job | Inference Verification Job |
| :--- | :--- | :--- | :--- | :--- |
| `mobilenet_v3_large` | [jpe9mwkog](https://workbench.aihub.qualcomm.com/jobs/jpe9mwkog/) | [j5wo63q3p](https://workbench.aihub.qualcomm.com/jobs/j5wo63q3p/) | [jgdw1qor5](https://workbench.aihub.qualcomm.com/jobs/jgdw1qor5/) | [jp28y9lrp](https://workbench.aihub.qualcomm.com/jobs/jp28y9lrp/) |
| `depth_anything_v2` | [jp28y9mrp](https://workbench.aihub.qualcomm.com/jobs/jp28y9mrp/) | [j5q8qr2n5](https://workbench.aihub.qualcomm.com/jobs/j5q8qr2n5/) | [jp10zwd85](https://workbench.aihub.qualcomm.com/jobs/jp10zwd85/) | [jgn2vm9kg](https://workbench.aihub.qualcomm.com/jobs/jgn2vm9kg/) |

## 3. Output Tensor Verification Details

- **`mobilenet_v3_large`** (`app/src/main/assets/models/vision_landmark_int8.onnx`): PASS (0 NaN, 0 Inf) | output_0[0] shape=[1, 1000] dtype=float32 range=[-9.994, 9.916]
- **`depth_anything_v2`** (`app/src/main/assets/models/depth_small_int8.onnx`): PASS (0 NaN, 0 Inf) | output_0[0] shape=[1, 1, 518, 518] dtype=float32 range=[0.049, 2.749]
