#!/usr/bin/env python3
"""
SmartHeritageKit - Qualcomm AI Hub INT8 Compile, Profile & Inference Pipeline (Step 2)
======================================================================================
Automates end-to-end Edge-AI deployment on Qualcomm AI Hub for SmartHeritageKit's 2 core models:
  1. Vision Retrieval : `fastvit_t8` (default) or `mobilenet_v3_large` (224x224, INT8)
                        -> app/src/main/assets/models/vision_landmark_int8.onnx
  2. AR Depth         : `depth_anything_v2_small` (INT8)
                        -> app/src/main/assets/models/depth_small_int8.onnx

For each model, submits & verifies all 3 required Qualcomm AI Hub jobs (+ INT8 quantization):
  (q) hub.submit_quantize_job  : INT8 weights & activations calibration using Hanoi heritage frames
  (a) hub.submit_compile_job   : Target runtime ONNX (QNN HTP EP) or QNN DLC (`onnx` / `qnn_dlc`)
  (b) hub.submit_profile_job   : Measures avg latency (ms), NPU vs CPU/GPU layer offload (%), Peak RAM (MB)
  (c) hub.submit_inference_job : Runs real on-device inference with a heritage sample photo and
                                 verifies output tensors contain ZERO NaN/Inf values.

Generates QVIC submission report:
  tools/qai_hub_deploy/outputs/ai_hub_profile_summary.md
"""

from __future__ import annotations

import argparse
import datetime as dt
import importlib
import json
import shutil
import sys
import tempfile
import zipfile
from dataclasses import asdict, dataclass
from pathlib import Path
from typing import Any, Dict, List, Optional, Tuple

import numpy as np
from PIL import Image

try:
    import torch
    import qai_hub as hub
except ImportError as exc:
    print(
        f"[ERROR] Missing required dependency: {exc}\n"
        "Install dependencies with:\n"
        "  pip install -r tools/qai_hub_deploy/requirements.txt",
        file=sys.stderr,
    )
    sys.exit(1)


PROJECT_ROOT = Path(__file__).resolve().parents[2]
DEPLOY_DIR = Path(__file__).resolve().parent
OUTPUTS_DIR = DEPLOY_DIR / "outputs"
ANDROID_MODELS_DIR = PROJECT_ROOT / "app" / "src" / "main" / "assets" / "models"
QDC_SAMPLES_DIR = PROJECT_ROOT / "app" / "src" / "main" / "assets" / "qdc_samples"


@dataclass
class ModelDeploymentReport:
    task_name: str
    model_key: str
    precision: str
    input_shape: List[int]
    target_device: str
    target_runtime: str
    quantize_job_id: str
    quantize_job_url: str
    compile_job_id: str
    compile_job_url: str
    profile_job_id: str
    profile_job_url: str
    inference_job_id: str
    inference_job_url: str
    avg_latency_ms: float
    npu_layer_pct: float
    gpu_layer_pct: float
    cpu_layer_pct: float
    total_layers: int
    peak_ram_mb: float
    inference_valid: bool
    inference_summary: str
    exported_asset_path: str
    exported_size_mb: float


def load_qai_hub_model(module_candidates: Tuple[str, ...]) -> Tuple[Any, str]:
    """Imports a pretrained model from `qai_hub_models` with resilient module name fallback."""
    last_err: Optional[Exception] = None
    for mod_name in module_candidates:
        try:
            mod = importlib.import_module(f"qai_hub_models.models.{mod_name}")
            model_cls = getattr(mod, "Model")
            return model_cls.from_pretrained(), mod_name
        except Exception as exc:
            last_err = exc
    raise RuntimeError(
        f"Unable to load any of {module_candidates} from `qai_hub_models`. "
        f"Check `pip install qai-hub-models`. Last error: {last_err}"
    )


def get_primary_input_spec(qaihm_model: Any, fallback_hw: Tuple[int, int]) -> Tuple[str, Tuple[int, ...]]:
    """Reads canonical (input_name, (1, 3, H, W)) from qai_hub_models BaseModel."""
    if hasattr(qaihm_model, "get_input_spec"):
        spec = qaihm_model.get_input_spec()
        if isinstance(spec, dict) and spec:
            name, shape_and_type = next(iter(spec.items()))
            shape = shape_and_type[0] if isinstance(shape_and_type, tuple) else shape_and_type
            return str(name), tuple(int(x) for x in shape)
    return "image", (1, 3, fallback_hw[0], fallback_hw[1])


def preprocess_heritage_image(image_path: Path, shape: Tuple[int, ...]) -> np.ndarray:
    """Loads a real Hanoi heritage sample image and resizes to NCHW float32 [0..1]."""
    _, c, h, w = shape
    img = Image.open(image_path).convert("RGB").resize((w, h), Image.Resampling.BILINEAR)
    arr = np.asarray(img, dtype=np.float32) / 255.0  # HWC
    if c == 3:
        arr = np.transpose(arr, (2, 0, 1))  # CHW
    return np.expand_dims(arr, axis=0).astype(np.float32)


def build_calibration_dataset(
    input_name: str,
    input_shape: Tuple[int, ...],
    sample_image: Path,
    num_samples: int = 8,
) -> Dict[str, List[np.ndarray]]:
    """
    Builds a compact INT8 calibration dataset from bundled Hanoi monument images
    (`app/src/main/assets/qdc_samples/`) plus deterministic brightness/crop variations.
    """
    candidates: List[Path] = []
    if sample_image.exists():
        candidates.append(sample_image)
    if QDC_SAMPLES_DIR.exists():
        for ext in ("*.jpg", "*.jpeg", "*.png"):
            for p in sorted(QDC_SAMPLES_DIR.glob(ext)):
                if p not in candidates:
                    candidates.append(p)

    tensors: List[np.ndarray] = []
    for p in candidates:
        base = preprocess_heritage_image(p, input_shape)
        tensors.append(base)
        # Exposure / contrast variants for robust INT8 activation range calibration
        tensors.append(np.clip(base * 0.85, 0.0, 1.0).astype(np.float32))
        tensors.append(np.clip(base * 1.15, 0.0, 1.0).astype(np.float32))
        if len(tensors) >= num_samples:
            break

    while len(tensors) < num_samples:
        rng = np.random.default_rng(seed=42 + len(tensors))
        tensors.append(rng.random(input_shape, dtype=np.float32))

    return {input_name: tensors[:num_samples]}


def trace_to_torchscript(qaihm_model: Any, input_shape: Tuple[int, ...]) -> Any:
    """Traces PyTorch model on CPU for Qualcomm AI Hub upload."""
    qaihm_model.eval()
    example_input = torch.rand(input_shape, dtype=torch.float32)
    with torch.no_grad():
        traced = torch.jit.trace(qaihm_model, example_input, strict=False)
    return traced


def export_to_onnx_for_quantization(
    qaihm_model: Any,
    input_name: str,
    input_shape: Tuple[int, ...],
    work_dir: Path,
    tag: str,
) -> Path:
    """Exports an FP32 ONNX graph locally so `hub.submit_quantize_job` can quantize cleanly to INT8."""
    qaihm_model.eval()
    example_input = torch.rand(input_shape, dtype=torch.float32)
    onnx_path = work_dir / f"{tag}_fp32.onnx"
    with torch.no_grad():
        torch.onnx.export(
            qaihm_model,
            example_input,
            str(onnx_path),
            input_names=[input_name],
            output_names=["output"],
            opset_version=17,
            do_constant_folding=True,
        )
    return onnx_path


def parse_profile_metrics(profile_data: Dict[str, Any]) -> Tuple[float, float, float, float, int, float]:
    """
    Extracts:
      - avg_latency_ms
      - npu_pct, gpu_pct, cpu_pct, total_layers
      - peak_ram_mb
    Handles both current and legacy Qualcomm AI Hub profile JSON schemas.
    """
    summary = profile_data.get("execution_summary", {}) or {}
    est_time_us = summary.get("estimated_inference_time", 0.0) or 0.0
    avg_latency_ms = float(est_time_us) / 1000.0

    # Peak RAM in bytes -> MB
    peak_range = (
        summary.get("estimated_inference_peak_memory_range")
        or summary.get("inference_memory_peak_range")
        or summary.get("all_layers_peak_memory_range")
        or [0, 0]
    )
    if isinstance(peak_range, (list, tuple)) and peak_range:
        peak_bytes = max(float(x) for x in peak_range if x is not None)
    elif isinstance(peak_range, (int, float)):
        peak_bytes = float(peak_range)
    else:
        peak_bytes = 0.0
    peak_ram_mb = peak_bytes / (1024.0 * 1024.0)

    # Compute unit distribution across layers
    details = profile_data.get("execution_detail", []) or []
    npu_count = 0
    gpu_count = 0
    cpu_count = 0
    for layer in details:
        cu = str(layer.get("compute_unit", "")).upper()
        if "NPU" in cu or "HTP" in cu or "DSP" in cu:
            npu_count += 1
        elif "GPU" in cu:
            gpu_count += 1
        elif "CPU" in cu:
            cpu_count += 1

    total_layers = npu_count + gpu_count + cpu_count
    if total_layers > 0:
        npu_pct = 100.0 * npu_count / total_layers
        gpu_pct = 100.0 * gpu_count / total_layers
        cpu_pct = 100.0 * cpu_count / total_layers
    else:
        npu_pct = gpu_pct = cpu_pct = 0.0

    return avg_latency_ms, npu_pct, gpu_pct, cpu_pct, total_layers, peak_ram_mb


def validate_inference_outputs(output_data: Dict[str, Any]) -> Tuple[bool, str]:
    """Verifies every returned tensor from on-device inference has no NaN/Inf and valid shape."""
    if not output_data:
        return False, "Empty output dictionary from inference job"

    summaries: List[str] = []
    all_ok = True
    for name, batches in output_data.items():
        arrays = batches if isinstance(batches, list) else [batches]
        for idx, raw in enumerate(arrays):
            arr = np.asarray(raw)
            has_nan = bool(np.isnan(arr).any())
            has_inf = bool(np.isinf(arr).any())
            if arr.size == 0 or has_nan or has_inf:
                all_ok = False
                summaries.append(f"{name}[{idx}] INVALID(shape={list(arr.shape)}, nan={has_nan}, inf={has_inf})")
            else:
                summaries.append(
                    f"{name}[{idx}] shape={list(arr.shape)} dtype={arr.dtype} "
                    f"range=[{float(arr.min()):.3f}, {float(arr.max()):.3f}]"
                )
    prefix = "PASS (0 NaN, 0 Inf)" if all_ok else "FAIL"
    return all_ok, f"{prefix} | " + "; ".join(summaries)


def download_and_place_asset(compile_job: Any, destination_file: Path) -> float:
    """
    Downloads the compiled target model directly into `app/src/main/assets/models/<fixed_name>`.
    Transparently unpacks zip archives produced by ONNX QNN compilation so the target `.onnx`
    file sits cleanly at `destination_file` alongside any external `.data` weights if generated.
    """
    destination_file.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="qaihub_dl_") as tmp:
        tmp_dir = Path(tmp)
        downloaded_path = Path(compile_job.download_target_model(str(tmp_dir)))

        if downloaded_path.suffix.lower() == ".zip" and zipfile.is_zipfile(downloaded_path):
            extract_dir = tmp_dir / "unzipped"
            with zipfile.ZipFile(downloaded_path, "r") as zf:
                zf.extractall(extract_dir)
            ext = destination_file.suffix.lower()
            primary_candidates = list(extract_dir.rglob(f"*{ext}"))
            if not primary_candidates:
                primary_candidates = [p for p in extract_dir.rglob("*") if p.is_file()]
            primary = primary_candidates[0]
            shutil.copy2(primary, destination_file)

            # Copy companion external weight files (.data) if present for ONNX Runtime
            for sidecar in primary.parent.glob("*.data"):
                shutil.copy2(sidecar, destination_file.parent / sidecar.name)
        else:
            shutil.copy2(downloaded_path, destination_file)

    size_mb = destination_file.stat().st_size / (1024.0 * 1024.0)
    return size_mb


def run_model_pipeline(
    task_name: str,
    model_candidates: Tuple[str, ...],
    fallback_hw: Tuple[int, int],
    fixed_output_filename: str,
    device: Any,
    target_runtime: str,
    sample_image: Path,
    work_dir: Path,
) -> ModelDeploymentReport:
    print(f"\n=================================================================")
    print(f"[SmartHeritageKit] Deploying: {task_name} ({model_candidates[0]})")
    print(f"=================================================================")

    qaihm_model, resolved_model_key = load_qai_hub_model(model_candidates)
    input_name, input_shape = get_primary_input_spec(qaihm_model, fallback_hw=fallback_hw)
    print(f"  Loaded model      : qai_hub_models.{resolved_model_key}")
    print(f"  Input spec        : {input_name} -> {list(input_shape)}")

    # 1. Export FP32 ONNX locally & submit INT8 Quantize Job on Qualcomm AI Hub
    print("  [1/4] Exporting FP32 graph & running INT8 quantization on AI Hub...")
    fp32_onnx_path = export_to_onnx_for_quantization(
        qaihm_model=qaihm_model,
        input_name=input_name,
        input_shape=input_shape,
        work_dir=work_dir,
        tag=resolved_model_key,
    )
    calib_data = build_calibration_dataset(input_name, input_shape, sample_image, num_samples=8)

    quantize_job = hub.submit_quantize_job(
        model=str(fp32_onnx_path),
        calibration_data=calib_data,
        weights_dtype=hub.QuantizeDtype.INT8,
        activations_dtype=hub.QuantizeDtype.INT8,
        name=f"SmartHeritage_{resolved_model_key}_int8_quant",
    )
    print(f"        Quantize Job : {quantize_job.url}")
    q_status = quantize_job.wait()
    if not q_status.success:
        raise RuntimeError(f"Quantize job failed for {resolved_model_key}: {q_status.message}")
    quantized_model = quantize_job.get_target_model()

    # 2. (a) hub.submit_compile_job -> ONNX (QNN HTP EP compatible) or QNN DLC
    compile_options = f"--target_runtime {target_runtime}"
    if target_runtime == "onnx":
        compile_options += " --quantize_io"

    print(f"  [2/4] Submitting compile job ({compile_options}) for {device.name}...")
    compile_job = hub.submit_compile_job(
        model=quantized_model,
        device=device,
        input_specs={input_name: input_shape},
        options=compile_options,
        name=f"SmartHeritage_{resolved_model_key}_{target_runtime}_int8",
    )
    print(f"        Compile Job  : {compile_job.url}")
    c_status = compile_job.wait()
    if not c_status.success:
        raise RuntimeError(f"Compile job failed for {resolved_model_key}: {c_status.message}")
    compiled_target_model = compile_job.get_target_model()

    # 3. (b) hub.submit_profile_job -> Latency (ms), NPU vs CPU/GPU %, Peak RAM (MB)
    print(f"  [3/4] Submitting profile job on {device.name}...")
    profile_job = hub.submit_profile_job(
        model=compiled_target_model,
        device=device,
        name=f"SmartHeritage_{resolved_model_key}_profile",
    )
    print(f"        Profile Job  : {profile_job.url}")
    p_status = profile_job.wait()
    if not p_status.success:
        raise RuntimeError(f"Profile job failed for {resolved_model_key}: {p_status.message}")

    profile_json = profile_job.download_profile()
    avg_ms, npu_pct, gpu_pct, cpu_pct, total_layers, peak_ram_mb = parse_profile_metrics(profile_json)
    print(
        f"        Profile Result: {avg_ms:.2f} ms | NPU {npu_pct:.1f}% / GPU {gpu_pct:.1f}% / CPU {cpu_pct:.1f}% "
        f"({total_layers} layers) | Peak RAM {peak_ram_mb:.1f} MB"
    )

    # 4. (c) hub.submit_inference_job -> Real heritage photo tensor validation (no NaN/Inf)
    print(f"  [4/4] Submitting on-device inference job with sample: {sample_image.name}...")
    sample_tensor = preprocess_heritage_image(sample_image, input_shape)
    inference_job = hub.submit_inference_job(
        model=compiled_target_model,
        device=device,
        inputs={input_name: [sample_tensor]},
        name=f"SmartHeritage_{resolved_model_key}_verify",
    )
    print(f"        Inference Job: {inference_job.url}")
    i_status = inference_job.wait()
    if not i_status.success:
        raise RuntimeError(f"Inference job failed for {resolved_model_key}: {i_status.message}")

    output_data = inference_job.download_output_data()
    is_valid, inference_summary = validate_inference_outputs(output_data)
    print(f"        Verification : {inference_summary}")
    if not is_valid:
        raise RuntimeError(f"Output tensor validation failed for {resolved_model_key}: {inference_summary}")

    # 5. Export compiled binary directly into app/src/main/assets/models/
    out_filename = fixed_output_filename
    if target_runtime == "qnn_dlc" and out_filename.endswith(".onnx"):
        out_filename = out_filename.replace(".onnx", ".dlc")
    dest_path = ANDROID_MODELS_DIR / out_filename
    exported_size_mb = download_and_place_asset(compile_job, dest_path)
    print(f"  [OK] Exported compiled model -> {dest_path} ({exported_size_mb:.2f} MB)")

    return ModelDeploymentReport(
        task_name=task_name,
        model_key=resolved_model_key,
        precision="INT8 (W8A8)",
        input_shape=list(input_shape),
        target_device=device.name,
        target_runtime=target_runtime,
        quantize_job_id=quantize_job.job_id,
        quantize_job_url=quantize_job.url,
        compile_job_id=compile_job.job_id,
        compile_job_url=compile_job.url,
        profile_job_id=profile_job.job_id,
        profile_job_url=profile_job.url,
        inference_job_id=inference_job.job_id,
        inference_job_url=inference_job.url,
        avg_latency_ms=avg_ms,
        npu_layer_pct=npu_pct,
        gpu_layer_pct=gpu_pct,
        cpu_layer_pct=cpu_pct,
        total_layers=total_layers,
        peak_ram_mb=peak_ram_mb,
        inference_valid=is_valid,
        inference_summary=inference_summary,
        exported_asset_path=str(dest_path.relative_to(PROJECT_ROOT).as_posix()),
        exported_size_mb=exported_size_mb,
    )


def write_qvic_markdown_report(reports: List[ModelDeploymentReport], out_md: Path, out_json: Path) -> None:
    now_utc = dt.datetime.now(dt.timezone.utc).strftime("%Y-%m-%d %H:%M:%S UTC")
    device_name = reports[0].target_device if reports else "Unknown Snapdragon Device"
    runtime_name = reports[0].target_runtime if reports else "onnx"

    lines: List[str] = [
        "# SmartHeritageKit — Qualcomm AI Hub INT8 Profiling & Verification Report (QVIC)",
        "",
        f"- **Generated At**: `{now_utc}`",
        f"- **Target Snapdragon Device**: `{device_name}`",
        f"- **Target Runtime**: `{runtime_name}` (ONNX Runtime QNN HTP / Hexagon NPU Execution Provider)",
        f"- **Deployment Mode**: 100% On-Device Offline (`app/src/main/assets/models/`)",
        "",
        "## 1. Performance & NPU Offload Summary",
        "",
        "| Task | Model | Precision | Input Shape | Avg Latency (ms) | NPU Offload (%) | GPU / CPU Fallback (%) | Peak RAM (MB) | Tensor Sanity | Exported File (MB) |",
        "| :--- | :--- | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :--- |",
    ]

    for r in reports:
        fallback_pct = r.gpu_layer_pct + r.cpu_layer_pct
        sanity = "PASS (No NaN/Inf)" if r.inference_valid else "FAIL"
        lines.append(
            f"| {r.task_name} | `{r.model_key}` | {r.precision} | `{r.input_shape}` | "
            f"**{r.avg_latency_ms:.2f} ms** | **{r.npu_layer_pct:.1f}%** ({r.total_layers} layers) | "
            f"{fallback_pct:.1f}% (GPU {r.gpu_layer_pct:.1f}% / CPU {r.cpu_layer_pct:.1f}%) | "
            f"{r.peak_ram_mb:.1f} MB | {sanity} | `{r.exported_asset_path}` ({r.exported_size_mb:.2f} MB) |"
        )

    lines.extend(
        [
            "",
            "## 2. Direct Qualcomm AI Hub Job Links (Audit Trail for QVIC Judges)",
            "",
            "| Model | Quantize Job (INT8) | Compile Job | Profile Job | Inference Verification Job |",
            "| :--- | :--- | :--- | :--- | :--- |",
        ]
    )

    for r in reports:
        lines.append(
            f"| `{r.model_key}` | "
            f"[{r.quantize_job_id}]({r.quantize_job_url}) | "
            f"[{r.compile_job_id}]({r.compile_job_url}) | "
            f"[{r.profile_job_id}]({r.profile_job_url}) | "
            f"[{r.inference_job_id}]({r.inference_job_url}) |"
        )

    lines.extend(["", "## 3. Output Tensor Verification Details", ""])
    for r in reports:
        lines.append(f"- **`{r.model_key}`** (`{r.exported_asset_path}`): {r.inference_summary}")

    out_md.parent.mkdir(parents=True, exist_ok=True)
    out_md.write_text("\n".join(lines) + "\n", encoding="utf-8")
    out_json.write_text(
        json.dumps([asdict(r) for r in reports], indent=2, ensure_ascii=False),
        encoding="utf-8",
    )


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Compile, INT8-quantize, profile, verify, and export SmartHeritageKit models via Qualcomm AI Hub.",
    )
    parser.add_argument(
        "--device",
        type=str,
        default="Samsung Galaxy S24 (Family)",
        help='Target Snapdragon device on Qualcomm AI Hub (e.g., "Samsung Galaxy S24 (Family)" or "Snapdragon 8 Elite QRD").',
    )
    parser.add_argument(
        "--runtime",
        type=str,
        choices=("onnx", "qnn_dlc"),
        default="onnx",
        help="Target compiled runtime compatible with ONNX Runtime QNN HTP (`onnx` default, or `qnn_dlc`).",
    )
    parser.add_argument(
        "--vision-model",
        type=str,
        choices=("fastvit_t8", "mobilenet_v3_large"),
        default="fastvit_t8",
        help="Vision landmark retrieval backbone (default: fastvit_t8, 224x224 INT8).",
    )
    parser.add_argument(
        "--sample-image",
        type=Path,
        default=QDC_SAMPLES_DIR / "dien_kinh_thien.png",
        help="Path to heritage sample image used for calibration & real on-device inference check.",
    )
    return parser.parse_args()


def main() -> int:
    args = parse_args()
    if not args.sample_image.exists():
        print(
            f"[ERROR] Sample heritage image not found: {args.sample_image}\n"
            "Run `python tools/citypack_builder/build_city_pack.py` first to generate qdc_samples/.",
            file=sys.stderr,
        )
        return 1

    device = hub.Device(args.device)
    print(f"[SmartHeritageKit] Target AI Hub Device : {device.name}")
    print(f"[SmartHeritageKit] Target Runtime       : {args.runtime}")
    print(f"[SmartHeritageKit] Sample Heritage Image: {args.sample_image}")

    vision_candidates = (
        ("fastvit_t8", "mobilenet_v3_large")
        if args.vision_model == "fastvit_t8"
        else ("mobilenet_v3_large", "fastvit_t8")
    )
    depth_candidates = ("depth_anything_v2_small", "depth_anything_v2")

    reports: List[ModelDeploymentReport] = []
    with tempfile.TemporaryDirectory(prefix="smartheritage_qaihub_") as work_tmp:
        work_dir = Path(work_tmp)

        # Model 1: Vision Retrieval (224x224, INT8 -> vision_landmark_int8.onnx)
        reports.append(
            run_model_pipeline(
                task_name="Vision Retrieval",
                model_candidates=vision_candidates,
                fallback_hw=(224, 224),
                fixed_output_filename="vision_landmark_int8.onnx",
                device=device,
                target_runtime=args.runtime,
                sample_image=args.sample_image,
                work_dir=work_dir,
            )
        )

        # Model 2: AR Depth (INT8 -> depth_small_int8.onnx)
        reports.append(
            run_model_pipeline(
                task_name="AR Depth Occlusion",
                model_candidates=depth_candidates,
                fallback_hw=(518, 518),
                fixed_output_filename="depth_small_int8.onnx",
                device=device,
                target_runtime=args.runtime,
                sample_image=args.sample_image,
                work_dir=work_dir,
            )
        )

    out_md = OUTPUTS_DIR / "ai_hub_profile_summary.md"
    out_json = OUTPUTS_DIR / "ai_hub_profile_summary.json"
    write_qvic_markdown_report(reports, out_md, out_json)

    print("\n=================================================================")
    print("[SmartHeritageKit] ALL QUALCOMM AI HUB JOBS SUCCEEDED!")
    print(f"  QVIC Markdown Report : {out_md}")
    print(f"  JSON Metrics Archive : {out_json}")
    print(f"  Android Asset Folder : {ANDROID_MODELS_DIR}")
    print("=================================================================")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
