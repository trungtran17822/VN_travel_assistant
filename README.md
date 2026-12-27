# SmartHeritageKit

**100% Offline, On-Device Edge-AI Heritage & Cultural Travel Assistant for Snapdragon Android Devices.**

*Trợ lý du lịch di sản chạy AI 100% trực tiếp trên thiết bị (không cần Internet), tối ưu cho kiến trúc Snapdragon Hexagon NPU & Adreno GPU.*

<p align="left">
  <a href="https://kotlinlang.org/"><img src="https://img.shields.io/badge/Kotlin-2.0.21-7F52FF?logo=kotlin&logoColor=white" alt="Kotlin 2.0.21" /></a>
  <a href="https://developer.android.com/"><img src="https://img.shields.io/badge/Android-API%2029%E2%80%9335-3DDC84?logo=android&logoColor=white" alt="Android API 29-35" /></a>
  <a href="https://onnxruntime.ai/docs/execution-providers/QNN-ExecutionProvider.html"><img src="https://img.shields.io/badge/ONNX%20Runtime%20QNN-1.21.1-005CED?logo=onnx&logoColor=white" alt="ONNX Runtime QNN 1.21.1" /></a>
  <a href="https://www.qualcomm.com/"><img src="https://img.shields.io/badge/Snapdragon-8%20Gen%203%20(SM8650)-E31B23?logo=qualcomm&logoColor=white" alt="Snapdragon 8 Gen 3 SM8650" /></a>
  <a href="#100-offline-by-design"><img src="https://img.shields.io/badge/Network-100%25%20Offline%20(No%20INTERNET%20Perm)-0A2920" alt="100% Offline" /></a>
</p>

<p align="center">
  <img src="docs/images/qdc_explore_cool_hud.png" width="245" alt="SmartHeritageKit EXPLORE Mode on Snapdragon 8 Gen 3 (COOL, 60 fps, HIGH LOD)" />
  &nbsp;&nbsp;
  <img src="docs/images/qdc_thermal_warm.png" width="245" alt="SmartHeritageKit Thermal Adaptation (WARM, 30 fps, MED LOD)" />
  &nbsp;&nbsp;
  <img src="docs/images/qdc_thermal_hot_snapshot.png" width="245" alt="SmartHeritageKit Thermal Protection (HOT, SnapshotARMode, LOW LOD)" />
</p>
<p align="center">
  <sub><i>Real screenshots captured on physical Qualcomm Snapdragon 8 Gen 3 (SM8650, Android 14) via Qualcomm Device Cloud — showing 3D Filament Điện Kính Thiên, live <code>QvicTelemetryHud</code>, 4-era <code>TimelineSlider</code>, <code>VI/EN</code> toggle, and 3-tier thermal adaptation (<code>COOL → WARM → HOT</code>).</i></sub>
</p>

---

## Table of Contents

- [Problem & Solution](#problem--solution)
- [Visual Demo Gallery](#visual-demo-gallery)
- [Key Features](#key-features)
- [Architecture & On-Device Pipeline](#architecture--on-device-pipeline)
- [Hardware Verification & Benchmarks](#hardware-verification--benchmarks)
- [Project Structure](#project-structure)
- [Getting Started](#getting-started)
- [Current Status & Roadmap](#current-status--roadmap)
- [License & Contributing](#license--contributing)

---

## Problem & Solution

### The Problem
Historic complexes and crowded cultural landmarks frequently suffer from **congested or absent mobile networks**, making cloud-dependent AR, vision recognition, and travel Q&A unreliable. Offloading continuous camera frames and user location to cloud APIs also introduces high round-trip latency, cellular roaming costs for travelers, and unnecessary privacy exposure.

### The Solution
**SmartHeritageKit** moves the entire heritage-guide stack directly onto the smartphone using a modular Android architecture built around **ONNX Runtime QNN**, **Google Filament (Vulkan)**, an **offline SQLite + vector Geo-RAG engine**, and a **state-based hardware orchestrator**.

### 100% Offline by Design
`app/src/main/AndroidManifest.xml` explicitly removes both `android.permission.INTERNET` and `android.permission.ACCESS_NETWORK_STATE` via `tools:node="remove"`, guaranteeing that neither application code nor transitive AAR dependencies can declare network access in the merged APK manifest.

---

## Visual Demo Gallery

All screenshots below are real captures from a physical **Snapdragon 8 Gen 3 (`SM8650`)** Qualcomm Device Cloud session (plus the bundled QDC calibration feed):

| 1. Sample Feed & QDC Replay (`IDLE -> SCAN`) | 2. Live `QvicTelemetryHud` Close-up (`SCAN -> EXPLORE`) |
| :---: | :---: |
| <img src="app/src/main/assets/qdc_samples/dien_kinh_thien.png" width="320" alt="Bundled QDC replay feed for Dien Kinh Thien" /> | <img src="docs/images/qdc_hud_closeup.png" width="320" alt="Close-up of QVIC Edge-AI Telemetry HUD on Snapdragon 8 Gen 3" /> |
| **Deterministic QDC Input Source:** `QdcReplaySource` feeds bundled landmark frames (`dien_kinh_thien`, `thap_rua`, `bo_dong_ho_guom`) or local `.mp4` videos through the exact same Vision/Depth pipeline as CameraX. | **Hardware Proof Overlay:** Displays `100% OFFLINE` pill, `Rel#1` confirmation that Vision buffers were released on `SCAN -> EXPLORE`, `Geo-RAG 0.67 ms (<15ms)`, `60/60 fps \| Depth 8 fps`, and real Native+JVM RAM (`179 MB`). |

| 3. 3D Filament AR & Timeline (`EXPLORE — COOL`) | 4. Thermal Control (`WARM -> HOT SnapshotARMode`) |
| :---: | :---: |
| <img src="docs/images/qdc_explore_cool_hud.png" width="240" alt="EXPLORE state with 3D Filament model and TimelineSlider" /> | <img src="docs/images/qdc_thermal_warm.png" width="175" alt="WARM thermal tier MED LOD 30fps" /> &nbsp; <img src="docs/images/qdc_thermal_hot_snapshot.png" width="175" alt="HOT thermal tier SnapshotARMode LOW LOD 20fps" /> |
| **TimeLens 3D & Bilingual Dock:** Renders `kinh_thien_high.glb` on Filament (`60 fps`), with 4-era `TimelineSlider` (`1880 → 1925 → 1975 → Hiện tại`), instant `VI / EN` toggle, and quick actions (`Quét di tích`, `Radar Ăn-Chơi`, `Micro Hỏi đáp`). | **Autonomous Thermal Protection:** At `WARM` (`38–42°C`), switches to `_med.glb` (`30 fps`, Depth `3 fps`). At `HOT` (`>42°C`), activates red `SnapshotARMode`, drops to `_low.glb` (`20 fps`, Depth `0 fps`), and reclaims Native RAM (`146 MB → 83 MB`). |

> **Planned Visual Additions (`docs/images/` — TODO after `UINT8` HTP fix):**
> - `docs/images/qdc_htp_active.png` — HUD screenshot showing `Active Backend: Hexagon NPU (HTP)` across active Vision & Depth inference.
> - `docs/images/demo_radar_georag.png` — **Radar Ăn-Chơi** bottom sheet displaying Top 3–5 offline verified local places.
> - `docs/images/demo_voice_interact.png` — **Micro Hỏi đáp** (`INTERACT` state at `15–20 fps`) with bilingual VI/EN Q&A transcript.

---

## Key Features

- **On-Device Vision Recognition & Monocular Depth**
  - `VisionLandmarkRecognizer` runs INT8 `mobilenet_v3_large` (`vision_landmark_int8.onnx` + external `model.data`) and L2-normalized embedding matching against `vision_index.bin`.
  - `DepthEstimator` runs INT8 `depth_anything_v2` (`depth_small_int8.onnx` + external `model.data`) to generate normalized metric occlusion grids for `DepthOcclusionRenderer`.
  - `OnnxQnnSessionManager` configures `ADSP_LIBRARY_PATH` and loads sessions on Qualcomm `libQnnHtp.so` (Hexagon NPU HTP) with automatic, crash-free fallback to CPU/heuristic execution if NPU inference errors occur.

- **Time-Multiplexed Hardware Orchestrator (`IDLE -> SCAN -> EXPLORE -> INTERACT`)**
  - `SystemStateOrchestrator` enforces strict exclusive states so heavy pipelines never contend for RAM or thermal headroom simultaneously.
  - Transitioning `SCAN -> EXPLORE` immediately calls `releaseVisionBuffer()` and closes the Vision ONNX session before activating Filament 3D rendering and Depth estimation.
  - Transitioning into `INTERACT` releases Depth resources and caps target AR frame rate to `15–20 fps` to preserve headroom for local voice interaction.

- **TimeLens 3D AR, Historical Timeline & Bilingual Voice Guide (`VI / EN`)**
  - `FilamentArEngineController` renders `.glb` heritage reconstructions using Google Filament (`1.56.0`), prioritizing **Vulkan** on Adreno GPUs with automatic fallback to **OpenGL ES**.
  - Bundled Hanoi pilot pack (`city_pack_hanoi_v1`) covers **3 landmarks** (*Điện Kính Thiên*, *Tháp Rùa*, *Bờ Đông Hồ Gươm*) with 3-tier LOD `.glb` assets (`_high.glb`, `_med.glb`, `_low.glb`) and a 4-era `TimelineSlider` (`1880`, `1925`, `1975`, `Hiện tại`).
  - `BilingualVoiceGuide` supports instant `VI / EN` switching, cached/TTS timeline narration (`OfflineAudioCache` -> `LocalTtsEngine`), and offline voice Q&A orchestration (`LocalWhisperAsr` + `LocalLlmBridge`).

- **Sub-Millisecond Offline Geo-RAG (`OfflineGeoRagEngine`)**
  - Pure on-device CPU retrieval combining Haversine spatial filtering, opening-hours eligibility, 64-dim cosine similarity over `geo_vectors.bin`, and anti-seeding ranking across verified local merchants in `knowledge.db` (target `< 15 ms`, measured `0.69 ms` average on SM8650).

- **3-Tier Thermal Adaptation & Live `QvicTelemetryHud`**
  - `ThermalAdaptiveController` dynamically adjusts 3D LOD, target AR FPS, and Depth cadence across **`COOL`** (`< 38°C`: HIGH LOD, 60 fps AR, 8 fps Depth), **`WARM`** (`38–42°C`: MED LOD, 30 fps AR, 3 fps Depth), and **`HOT`** (`> 42°C`: LOW LOD, 20 fps AR, 0 fps Depth + `SnapshotARMode`).
  - `QvicTelemetryHud` (triple-tap the top-left Heritage Badge or launch via `--ez show_hud true`) displays live State, Active Backend, Vision/Depth/Geo-RAG latency, RAM/VRAM usage, Thermal Tier, Depth Occlusion Preview toggle, and a `32°C–46°C` temperature simulator.
  - `QdcTelemetryExporter` emits 1 Hz `[QVIC_METRIC]` logcat lines and persists cumulative `qdc_report.json` files for automated Qualcomm Device Cloud verification.

---

## Architecture & On-Device Pipeline

```mermaid
flowchart LR
    classDef input fill:#1B4332,stroke:#52B788,stroke-width:2px,color:#FFFFFF
    classDef control fill:#3D2C00,stroke:#F4A261,stroke-width:2px,color:#FFFFFF
    classDef runtime fill:#0D3B66,stroke:#4EA8DE,stroke-width:2px,color:#FFFFFF
    classDef data fill:#2B2D42,stroke:#8D99AE,stroke-width:2px,color:#FFFFFF
    classDef ui fill:#143642,stroke:#6EE7B7,stroke-width:2px,color:#FFFFFF

    subgraph IN["1. Input & Replay (:core:input_source)"]
        CAM["LiveHardwareSource (CameraX + IMU/GNSS)"]:::input
        QDC["QdcReplaySource (MP4/PNG QDC Feed)"]:::input
        ROUTER["InputSourceRouter"]:::input
        CAM --> ROUTER
        QDC --> ROUTER
    end

    subgraph CTRL["2. State Machine & Thermal (:core:orchestrator / :core:thermal)"]
        ORCH["SystemStateOrchestrator (IDLE / SCAN / EXPLORE / INTERACT)"]:::control
        THM["ThermalAdaptiveController (COOL / WARM / HOT)"]:::control
        MEM["RuntimeMemoryMonitor (Native + JVM Heap)"]:::control
        THM --> ORCH
        MEM --> ORCH
    end

    subgraph AI["3. On-Device AI Runtime (:core:ai_runtime)"]
        PRE["Preprocess (Vision 224x224 / Depth 518x518)"]:::runtime
        VIS["VisionLandmarkRecognizer (vision_landmark_int8.onnx)"]:::runtime
        DEP["DepthEstimator (depth_small_int8.onnx)"]:::runtime
        ORT["OnnxQnnSessionManager (QNN HTP / Safe CPU Fallback)"]:::runtime
        ROUTER --> PRE
        PRE --> VIS
        PRE --> DEP
        VIS --> ORT
        DEP --> ORT
        THM --> DEP
        VIS --> ORCH
    end

    subgraph DATA["4. Offline Knowledge & Geo-RAG (:core:citypack / :feature:georag)"]
        PACK["CityPackRepository (SQLite + 64-dim Vectors + 3-LOD GLB)"]:::data
        RAG["OfflineGeoRagEngine (CPU Haversine + Cosine < 1 ms)"]:::data
        PACK --> VIS
        PACK --> RAG
        RAG --> ORCH
    end

    subgraph UI["5. Rendering, Voice & Telemetry (:feature:*)"]
        AR["FilamentArEngineController (Adreno Vulkan + DepthOcclusion)"]:::ui
        VOICE["BilingualVoiceGuide (VI/EN AudioCache / ASR / LLM / TTS)"]:::ui
        HUD["QvicTelemetryHud & QdcTelemetryExporter (1 Hz JSON/Logcat)"]:::ui
        DEP --> AR
        ORCH --> AR
        ORCH --> VOICE
        ORCH --> HUD
    end
```

---

## Hardware Verification & Benchmarks

### 1. Visual Budget Snapshot (`SM8650` Real QDC Run vs. Targets)

```text
Offline Geo-RAG Latency  [█░░░░░░░░░░░░░░░░░░░]   0.69 ms avg  (Target < 15.0 ms  -> PASS)
Peak Process RAM         [██░░░░░░░░░░░░░░░░░░]  197 MB peak   (Warn  > 2,500 MB  -> PASS)
Backend Samples (43 @1Hz)[█|█|██████████████████]  Standby 2.33% | HTP 2.33% | CPU Fallback 95.35%*
Vision Latency           432.65 ms (QDC CPU Fallback*)  --->  0.36 ms target (AI Hub INT8 HTP)
Depth Latency (Active)   791.39 ms (QDC CPU Fallback*)  ---> 99.17 ms target (AI Hub INT8 HTP)
* Sessions loaded on Hexagon NPU (HTP); OrtSession.run() fell back to CPU due to float vs uint8 input dtype.
```

### 2. Real-Device Verification on Qualcomm Device Cloud (QDC — Snapdragon 8 Gen 3)

Captured directly from a physical **Qualcomm Snapdragon 8 Gen 3 (`SM8650` / `pineapple`, Android 14)** QDC session using `tools/qdc_runner/deploy_and_run_qdc.ps1` (`feed_name=dien_kinh_thien`, 43 samples @ 1 Hz, `offline_only=true`, `qdc_mode=true`):

| Metric | Verified QDC Measurement (`SM8650`) | Notes |
| :--- | :--- | :--- |
| **Device (SoC / Platform)** | `SM8650` (`pineapple`) — Android 14 | Physical Qualcomm Device Cloud session |
| **Feed / Telemetry Samples** | `dien_kinh_thien` — **43 samples @ 1 Hz** | `offline_only=true`, `qdc_mode=true` |
| **Hexagon NPU (HTP) Status** | **Partial (Session Loaded on HTP; Inference Fell Back to CPU)** | See root-cause breakdown below |
| **Observed Backends** | `Standby (Low Power)`: **1/43 (2.33%)**<br/>`Hexagon NPU (HTP)`: **1/43 (2.33%)**<br/>`CPU Fallback`: **41/43 (95.35%)** | Both ONNX sessions loaded on HTP; runtime inference fell back to CPU |
| **Vision Latency (`> 0`, n=41)** | **432.65 ms** (Min / Avg / Max) | Single failed `SCAN` attempt + CPU fallback value latched across 41 `EXPLORE` samples |
| **Depth Latency (`> 0`, n=38)** | Active `COOL+WARM` (`depth_fps > 0`, n=12): **781.10 – 800.63 ms** (Avg **791.39 ms**)<br/>Overall (`COOL+WARM+HOT`, n=38): Avg **843.05 ms** \| Max **866.89 ms** | `HOT` (`depth_fps = 0`, n=26) froze on the last **866.89 ms** value after session-close race, pulling the naive 38-sample mean up to 843.05 ms |
| **Geo-RAG Latency (`> 0`, n=42)** | Min **0.67 ms** \| Avg **0.69 ms** \| Max **1.31 ms** | **PASS** (Target `< 15 ms` on CPU) |
| **Peak Process RAM** | **197 MB** (Native Peak: **147 MB** \| JVM Peak: **50 MB**) | `ram_warning_over_2500mb = False` |
| **States Traversed** | `IDLE` (1) -> `SCAN` (1) -> `EXPLORE` (41) | State machine verified end-to-end |
| **Thermal Tiers Seen** | `COOL` (16), `WARM` (1), `HOT` (26) | Verified dynamic LOD (`HIGH -> MED -> LOW`), Depth throttle (`8 -> 3 -> 0 fps`), and `SnapshotARMode` |

#### Honest Note on Current QDC HTP vs. CPU Fallback Behavior
In the verified QDC logcat (`SM8650`):
1. `OnnxQnnSessionManager` successfully configured `ADSP_LIBRARY_PATH` and **loaded both `vision_landmark_int8.onnx` and `depth_small_int8.onnx` onto `Hexagon NPU (HTP)`**.
2. However, both quantized INT8 models expect **`tensor(uint8)`** input tensors while `VisionLandmarkRecognizer` and `DepthEstimator` currently supply `FloatBuffer` (`tensor(float)`), causing `OrtSession.run()` to return `ORT_INVALID_ARGUMENT: Unexpected input data type. Actual: (tensor(float)), expected: (tensor(uint8))`.
3. The app safely caught these exceptions without crashing and executed deterministic/heuristic CPU fallbacks (explaining the `CPU Fallback` label and ~432 ms / ~791 ms latencies). A secondary `Trying to score a closed OrtSession.` race was also observed when entering `HOT` thermal throttling.

### 3. Qualcomm AI Hub INT8 Reference Profile (Model-Level Target on HTP)

For comparison, the standalone INT8 ONNX models compiled and profiled via `tools/qai_hub_deploy/02_compile_profile_export.py` on **Samsung Galaxy S24 (Family)** (`onnx` / QNN HTP EP) in [`tools/qai_hub_deploy/outputs/ai_hub_profile_summary.md`](tools/qai_hub_deploy/outputs/ai_hub_profile_summary.md) achieved:

| Task | Model (INT8 W8A8) | Input Shape | AI Hub Avg Latency | NPU Offload | Peak RAM | Tensor Sanity | AI Hub Profile Job |
| :--- | :--- | :---: | :---: | :---: | :---: | :---: | :--- |
| Vision Retrieval | `mobilenet_v3_large` | `[1, 3, 224, 224]` | **0.36 ms** | **100.0%** (134 layers) | 65.6 MB | PASS (0 NaN/Inf) | [jgdw1qor5](https://workbench.aihub.qualcomm.com/jobs/jgdw1qor5/) |
| AR Depth Occlusion | `depth_anything_v2` | `[1, 3, 518, 518]` | **99.17 ms** | **93.4%** (656 layers) | 444.1 MB | PASS (0 NaN/Inf) | [jp10zwd85](https://workbench.aihub.qualcomm.com/jobs/jp10zwd85/) |

> Once the `tensor(uint8)` input preprocessing fix lands in `:core:ai_runtime`, on-device QDC inference latency is expected to align with these AI Hub HTP reference figures.

---

## Project Structure

Only Git-tracked source, asset, documentation, and tooling directories are listed below:

```text
.
├── app/                                # Android application entry point, Compose theme, Manifest & assets
│   └── src/main/
│       ├── assets/
│       │   ├── city_pack_hanoi_v1/     # Offline Hanoi CityPack (SQLite DB, 64-dim vectors, 3-LOD GLB models)
│       │   ├── models/                 # INT8 ONNX models + external weights (vision/ & depth/)
│       │   └── qdc_samples/            # Sample landmark frames for QDC replay mode
│       └── java/com/smartheritage/kit/ # MainActivity (ADB QDC Intent extras), SmartHeritageApp
├── core/
│   ├── ai_runtime/                     # OnnxQnnSessionManager, VisionLandmarkRecognizer, DepthEstimator, LocalLlmBridge
│   ├── citypack/                       # CityPackExtractor & CityPackRepository (SHA-256 verified unpack)
│   ├── input_source/                   # LiveHardwareSource (CameraX) & QdcReplaySource
│   ├── orchestrator/                   # SystemStateOrchestrator, OnDeviceHardwarePipeline, QdcTelemetryExporter
│   └── thermal/                        # 3-tier ThermalAdaptiveController (COOL / WARM / HOT)
├── docs/
│   └── images/                         # Verified Snapdragon 8 Gen 3 QDC screenshots for README
├── feature/
│   ├── camera_ar/                      # SmartHeritageScreen, ViewModel, HeritageDock, QvicTelemetryHud
│   ├── georag/                         # OfflineGeoRagEngine (Haversine + 64-dim Cosine + Anti-seeding)
│   ├── timelens_ar/                    # FilamentArEngineController (Vulkan/GLES) & DepthOcclusionRenderer
│   └── voice_guide/                    # BilingualVoiceGuide (VI/EN AudioCache, LocalWhisperAsr, LocalTtsEngine)
├── gradle/                             # Version catalog (libs.versions.toml) & Gradle 8.9 wrapper
└── tools/
    ├── citypack_builder/               # Python scripts to build & verify city_pack_hanoi_v1
    ├── qai_hub_deploy/                 # Qualcomm AI Hub INT8 quantize/compile/profile scripts & reports
    └── qdc_runner/                     # Windows PowerShell 5.1 QDC deploy, screenrecord & telemetry runner
```

---

## Getting Started

### Prerequisites
- **Android Studio** (Ladybug or newer) with **Android SDK API 35** and `platform-tools` (`adb`) in `PATH`.
- **JDK 17** (`sourceCompatibility` / `targetCompatibility` = Java 17).
- **Gradle 8.9** (bundled via `./gradlew` / `.\gradlew.bat`).
- **Windows PowerShell 5.1+** (if running the automated QDC runner script `tools/qdc_runner/deploy_and_run_qdc.ps1`).
- **Python 3.10–3.12** (optional, only needed to re-run `tools/qai_hub_deploy/` or `tools/citypack_builder/`).

### Clone, Build & Run Unit Tests

```bash
git clone -b feat/mvp-smart-heritage-qvic https://github.com/trungtran17822/VN_travel_assistant.git
cd VN_travel_assistant

# Run all JVM unit tests across core & feature modules
# (VisionProjectionTest, SystemStateOrchestratorTest, ThermalAdaptiveControllerTest, OfflineGeoRagEngineTest)
./gradlew testDebugUnitTest

# Assemble Debug APK (outputs app/build/outputs/apk/debug/app-debug.apk)
./gradlew assembleDebug
```

On Windows PowerShell, replace `./gradlew` with `.\gradlew.bat`.

### Running Automated Verification on Qualcomm Device Cloud (QDC)

> **Security Reminder:** Never commit SSH private keys, `.pem` files, or `local.properties` to Git. Keep your QDC private key strictly outside version control (SSH keys, `*.pem`, and `local.properties` are blocked by `.gitignore`).

1. Start an active **Snapdragon 8 Gen 3 / 8 Elite** session on Qualcomm Device Cloud and open an ADB-over-SSH port forward in a dedicated terminal:
   ```powershell
   ssh -N -L <LOCAL_PORT>:localhost:5037 <QDC_USER>@<QDC_HOST> -i <PRIVATE_KEY_PATH>
   ```
   *(Replace `<LOCAL_PORT>` e.g. `5037`, `<QDC_USER>@<QDC_HOST>`, `<PRIVATE_KEY_PATH>`, and any `<SESSION_ID>` provided by your QDC portal.)*

2. Confirm the device is visible over ADB:
   ```powershell
   adb -P <LOCAL_PORT> devices
   ```

3. Run the automated deploy, screen-record, and telemetry pull script (see [`tools/qdc_runner/README_QDC.md`](tools/qdc_runner/README_QDC.md) for full options):
   ```powershell
   Set-ExecutionPolicy -Scope Process -ExecutionPolicy Bypass
   .\tools\qdc_runner\deploy_and_run_qdc.ps1 -AdbPort <LOCAL_PORT> -FeedName "dien_kinh_thien" -RecordSeconds 60 -SkipBuild
   ```
   Artifacts (`qdc_demo.mp4`, `qdc_report.json`, `qdc_logcat.txt`, `device_info.txt`, `qdc_summary.md`) are pulled locally into an ignored `outputs/qdc_evidence_<timestamp>/` folder before the QDC session resets.

---

## Current Status & Roadmap

### Completed (`feat/mvp-smart-heritage-qvic`)
- [x] Multi-module offline-first Android architecture (`:app`, 5 `:core:*` modules, 4 `:feature:*` modules) with `INTERNET` permissions stripped at manifest merge time.
- [x] Bundled Hanoi pilot `city_pack_hanoi_v1` (3 landmarks, 12 verified merchants, 64-dim vector tables, 3-LOD `.glb` models) + build/verification scripts.
- [x] Qualcomm AI Hub INT8 quantization, compilation, profiling, and tensor sanity verification for `mobilenet_v3_large` and `depth_anything_v2`.
- [x] Automated QDC PowerShell 5.1 runner (`deploy_and_run_qdc.ps1`) hardened for `StrictMode` and ADB `stderr` handling.
- [x] End-to-end physical Snapdragon 8 Gen 3 (`SM8650`) QDC run verifying QNN HTP session loading, safe CPU fallback, 0.69 ms Geo-RAG, 197 MB Peak RAM, and `COOL/WARM/HOT` thermal adaptation, with real screenshots archived in `docs/images/`.
- [x] Unit test suite passing across `:core:ai_runtime`, `:core:orchestrator`, `:core:thermal`, and `:feature:georag`.

### Next Engineering Milestones
- [ ] **Switch ONNX input tensors to `UINT8` (`ByteBuffer` + `OnnxJavaType.UINT8`)** in `VisionLandmarkRecognizer` and `DepthEstimator` so `OrtSession.run()` executes 100% on Hexagon NPU (HTP) without `ORT_INVALID_ARGUMENT` CPU fallback.
- [ ] **Add thread-safe locking around `closeSession()` / inference execution** in `DepthEstimator` & `OnnxQnnSessionManager` to eliminate the `Trying to score a closed OrtSession.` race on `HOT` thermal transition.
- [ ] **Re-run QDC SM8650 verification** after the `UINT8` fix to capture full HTP-accelerated Vision & Depth latencies and drop `qdc_htp_active.png`, `demo_radar_georag.png`, and `demo_voice_interact.png` into `docs/images/`.
- [ ] **Consider Git LFS** for large external model weights (`model.data`, `94.67 MB` for Depth) as the model catalog grows.
- [ ] **Add an open-source `LICENSE` file** before public release.

---

## License & Contributing

- **License:** TBD *(No `LICENSE` file is currently present in this repository; please add an explicit license before public distribution.)*
- **Contributing:** Contributions, issue reports, and Snapdragon device verification feedback are welcome via Pull Requests against the development branch. Please ensure `./gradlew testDebugUnitTest` passes and never commit private keys, API tokens, or raw QDC session dumps.
