# Overnight Master Refactor Report — SmartHeritageKit ("Vietnam Travel Assistant", QVIC 2027)

- **Workspace:** `D:\VietNam_travel_asstant`
- **Branch:** `feat/mvp-smart-heritage-qvic`
- **Target Hardware:** Qualcomm Snapdragon 8 Gen 3 (SM8650 / `arm64-v8a`) — 100% Offline (`android.permission.INTERNET` removed via `tools:node="remove"`)
- **Build & Test Status:** `.\gradlew.bat testDebugUnitTest assembleDebug` -> **`BUILD SUCCESSFUL`** (Zero compiler warnings, **8 / 8 unit tests passing**, 0 failures, 0 errors, 0 skipped)
- **Safety Verification:** `.qdc_ssh/` and `local.properties` untouched and untracked; no `git push` or destructive git commands executed.

---

## 1. Phase 0: Root-Cause Audit Findings (Verified from Code, ONNX Protobufs & APK Archive)

| Issue | Exact Root Cause Found | Fix Applied |
| :--- | :--- | :--- |
| **Double / Ghost Điện Kính Thiên Model** | `TimeLensArViewport.kt` rendered BOTH the real Filament Vulkan 3D `TextureView` (`_high.glb`) AND a secondary 2D Canvas overlay (`Heritage3DAnchorGuide`) drawing an oversized dark translucent 2-tier roof wireframe silhouette + vertical lines + bounding box behind it. | Removed `Heritage3DAnchorGuide` completely; strictly ONE grounded Filament Vulkan 3D model is rendered per view with a soft zero-alloc elliptical ground contact shadow. |
| **ONNX Runtime `ORT_INVALID_ARGUMENT` / `CPU Fallback`** | Direct protobuf inspection of the bundled Qualcomm AI Hub INT8 models proved both models were exported with quantized I/O (`UINT8`):<br>• `vision_landmark_int8.onnx`: Input `image_tensor` **`UINT8` `[1, 3, 224, 224]`**, Output `output_0` **`UINT8` `[1, 1000]`**<br>• `depth_small_int8.onnx`: Input `image` **`UINT8` `[1, 3, 518, 518]`**, Output `output_0` **`UINT8` `[1, 1, 518, 518]`**<br>Both recognizers were feeding `FloatBuffer` (`FLOAT`), causing `ORT_INVALID_ARGUMENT` and triggering fallback. | `OnnxQnnSessionManager` now introspects `session.inputInfo`/`outputInfo` (`OnnxJavaType`) at load time. `VisionLandmarkRecognizer` and `DepthEstimator` dynamically pack `ByteBuffer` (`OnnxJavaType.UINT8`) when `UINT8` is required (keeping `FLOAT` compatibility) and decode `UINT8` outputs cleanly. |
| **Session Race Conditions & Potential ANR/Use-After-Close** | `closeSession()` could race with in-flight inference threads in `VisionLandmarkRecognizer` / `DepthEstimator`. | Added per-session `ReentrantReadWriteLock` (`runWithSession {}` read lock for inference, write lock for `closeSession()` / `closeAll()`). |
| **UI Jank & Root Compose Recompositions** | `SmartHeritageUiState` bundled high-frequency streams (`sensorPose` at 50 Hz IMU, `latestFrame`, `depthMapFrame`), forcing the entire `SmartHeritageScreen` tree to recompose continuously. `TimelineSlider` fired immediate TTS on every drag step, and per-frame Bitmaps were allocated during Vision/Depth preprocessing. | Decoupled `sensorPoseFlow`, `latestFrameFlow`, `depthMapFlow`, and `isCameraDarkFlow` into isolated leaf composables; switched `TimeLensArViewport` to pull `sensorPoseProvider: () -> SensorPose` directly on Choreographer ticks; throttled numeric telemetry UI commits to ~3 Hz (`320 ms`); debounced Timeline TTS narration by `260 ms`; reused scaled Bitmaps/Canvas in Vision & Depth; marked `SmartHeritageUiState` `@Stable` and design models `@Immutable`. |
| **Black Camera Viewport on QDC / Headless Devices** | When live CameraX received pitch-black frames from a rack-mounted QDC handset (or permission was denied), `PreviewView` rendered solid black behind the 3D scene. | `FullScreenCameraFeed` always renders full-bleed `HeritageEnvironmentBackdrop` (real bundled Hanoi courtyard `.webp` photo with zero-alloc `drawWithCache` painterly fallback) as Layer 0. Live CameraX samples Y-plane mean luminance (`DARK_LUMA_THRESHOLD = 14`, hysteresis) and fades `PreviewView` in smoothly only when real bright camera frames are present. |
| **247.82 MB Debug APK Bloat** | Baseline `app-debug.apk` was `259,853,317` bytes (`247.82 MB`), packaging unused `x86` (`4.65 MB`), `x86_64` (`4.53 MB`), and `armeabi-v7a` (`4.21 MB`) `.so` libraries (`13.39 MB` wasted) plus an unused `io.github.sceneview:sceneview:2.2.1` dependency (0 Kotlin references). | Added `abiFilters += listOf("arm64-v8a")` in `app/build.gradle.kts` (for SM8650) and removed unused `libs.sceneview` from `feature/timelens_ar/build.gradle.kts`. |

---

## 2. Files Modified & Created by Phase

### Phase 1 — Edge-AI QNN HTP Integrity, 60 FPS Runtime & APK Shrink
- **Modified:** `core/ai_runtime/src/main/java/com/smartheritage/core/airuntime/OnnxQnnSessionManager.kt` — `ReentrantReadWriteLock` + `runWithSession()`, exact `inputType`/`outputType` (`OnnxJavaType`) introspection, `fallbackReason` telemetry.
- **Modified:** `core/ai_runtime/src/main/java/com/smartheritage/core/airuntime/VisionLandmarkRecognizer.kt` — Dynamic `UINT8` (`ByteBuffer`) & `FLOAT` input/output pipeline, reusable `224x224` Bitmap/Canvas (zero per-frame allocs), thread-safe `releaseVisionBuffer()`.
- **Modified:** `core/ai_runtime/src/main/java/com/smartheritage/core/airuntime/DepthEstimator.kt` — Dynamic `UINT8` (`[1, 3, 518, 518]`) & `FLOAT` input/output decoding, reusable `518x518` Bitmap/Canvas, `runWithSession()`.
- **Modified:** `core/ai_runtime/src/test/java/com/smartheritage/core/airuntime/VisionProjectionTest.kt` — Added unit tests covering `UINT8` vision preprocessing/extraction and `UINT8` depth map normalization.
- **Modified:** `app/build.gradle.kts` — Configured `ndk { abiFilters += listOf("arm64-v8a") }`. *(Note: x86_64 emulator builds can temporarily comment out `abiFilters` if needed.)*
- **Modified:** `feature/timelens_ar/build.gradle.kts` — Removed unused `io.github.sceneview:sceneview`.

### Phase 2 — Spatial Heritage Editorial Design System
- **Created:** `feature/camera_ar/src/main/java/com/smartheritage/feature/cameraar/ui/HeritageDesignTokens.kt` — `HeritagePalette` (Obsidian Glass `#0A0E0D` / `rgba(14,21,19,0.81)`, Warm Ivory `#F5F2EB`, Champagne Gold `#D9B36C`, Verified Jade `#35C292`, Coral `#D9534F`), `HeritageDimens`, `TabularNumberStyle` (`tnum`), `TelemetryMonoStyle`.
- **Created:** `feature/camera_ar/src/main/java/com/smartheritage/feature/cameraar/ui/AssistantMessageUiModel.kt` — `@Immutable data class AssistantResponseCard` for structured Perplexity/Apple Intelligence Q&A cards.
- **Modified:** `app/src/main/java/com/smartheritage/kit/ui/theme/Theme.kt` — Aligned Material 3 dark scheme with Obsidian/Ivory/Gold/Jade tokens.
- **Modified:** `feature/camera_ar/src/main/java/com/smartheritage/feature/cameraar/components/OfflinePoiImageLoader.kt` — Bounded 10 MB `LruCache`, `Dispatchers.IO` `inSampleSize` + `RGB_565` decode, `Crossfade(180ms)` transition, editorial category fallback.

### Phase 3 — Single Grounded 3D Monument + Full-Bleed Heritage Environment Backdrop
- **Created:** `feature/timelens_ar/src/main/java/com/smartheritage/feature/timelensar/HeritageEnvironmentBackdrop.kt` — 6 MB bounded `HeritageBackdropCache` loading offline `assets/backdrops/*.webp` photos with era-reactive mood tint + zero-alloc `drawWithCache` `PainterlyCourtyardBackdrop` fallback.
- **Modified:** `feature/timelens_ar/src/main/java/com/smartheritage/feature/timelensar/FilamentArEngineController.kt` — Refined camera & monument elevation (`lookAt(0, 5.2, 23.0) -> (0, 2.3, 0)`, translate `(0, 3.9, 0)`, scale `0.62f`) to frame the single monument cleanly in the upper-center focus zone.
- **Modified:** `feature/timelens_ar/src/main/java/com/smartheritage/feature/timelensar/TimeLensArViewport.kt` — Removed `Heritage3DAnchorGuide` (eliminating double model) and `HeritageEraDescriptionCard`; switched to `sensorPoseProvider: () -> SensorPose`; added zero-alloc elliptical ground contact shadow.

### Phase 4 — Real Verified Offline `.webp` Photos (15 / 15 Bundled, 0 Pending)
- **Created:** `tools/fetch_real_poi_photos.py` — Build-time Wikimedia Commons fetcher with magic-byte + Pillow quality gate, center-crop LANCZOS resize, WebP compression, and automatic `ATTRIBUTION.md` generation (zero runtime network calls in Android).
- **Created:** `app/src/main/assets/poi_images/*.webp` (12 verified 512×512 dish/spot photos) + `app/src/main/assets/poi_images/ATTRIBUTION.md`.
- **Created:** `app/src/main/assets/backdrops/*.webp` (3 verified 900×1600 Hanoi heritage backdrops).

### Phase 5 — BigTech Feature Screen Overhaul
- **Modified:** `feature/camera_ar/src/main/java/com/smartheritage/feature/cameraar/SmartHeritageViewModel.kt` — Isolated high-frequency flows (`sensorPoseFlow`, `latestFrameFlow`, `depthMapFlow`, `isCameraDarkFlow`), 3 Hz telemetry throttling, 260 ms debounced Timeline TTS narration, `RuntimeMemoryMonitor` cache purge hooks, structured `AssistantResponseCard` builder (`askQuickPrompt`, `askOfflineFaq`, `askOfflineFoodRecommendation`, `jumpToEraFromQa`).
- **Modified:** `feature/camera_ar/src/main/java/com/smartheritage/feature/cameraar/components/FullScreenCameraFeed.kt` — Full-bleed `HeritageEnvironmentBackdrop` base + Y-plane darkness detection with smooth alpha reveal of live CameraX.
- **Created:** `feature/camera_ar/src/main/java/com/smartheritage/feature/cameraar/components/InteractQaSheet.kt` — Perplexity/Apple Intelligence style Q&A sheet with interactive horizontal POI Photo Carousel, scannable Historical Answer Cards + clickable `Xem mốc XXXX →` Year Jump pills, full readable Quick Prompt Chips (`LazyRow`), and GPU-accelerated (`graphicsLayer`) audio waveform + circular Coral Stop / Ivory Mic button.
- **Modified:** `feature/camera_ar/src/main/java/com/smartheritage/feature/cameraar/components/QvicTelemetryHud.kt` — Collapsible Obsidian Glass **QVIC Edge-AI Inspector** consolidating `Active Backend`, `Vision/Depth/Geo-RAG ms`, `AR/Depth FPS`, `Native+JVM RAM`, `Thermal Tier & 3D _high/_med/_low.glb`, `Audio DSP (NS/AEC/TTS)` & `RAG/LLM Bridge`, Depth Preview toggle, Debug Temp Simulator (32–46°C), and Monument/IDLE switcher.
- **Modified:** `feature/camera_ar/src/main/java/com/smartheritage/feature/cameraar/components/HeritageDockComponents.kt` — Cinema-grade minimal `TimelineSlider` (`3dp` hairline track, Champagne Gold fill, milestone dots, gold-ringed thumb, haptic snap tick, sleek `Thuyết minh` speaker pill) + Airbnb/Google Maps style `RadarFoodFunBottomSheet` with Featured Horizontal Strip (`Đáng thử quanh đây`), `88×88dp` Horizontal Photo Cards, and shared `MerchantDetailDialog` (16:9 hero banner + offline VI TTS button).
- **Modified:** `feature/camera_ar/src/main/java/com/smartheritage/feature/cameraar/SmartHeritageScreen.kt` — Spatial full-bleed layout with isolated leaf layers (`CameraBackdropLayer`, `ArStageLayer`), floating Obsidian Glass Top Bar (compact Landmark pill + `VI | EN` pill + 1-tap collapsible `XX FPS · NPU` Telemetry pill), compact `CompactEraStoryCard` + `HistoricalEraDetailDialog`, minimalist corner-bracket `SCAN` reticle with GPU scan beam, and sleek single floating Bottom Navigation Pill Dock (`Quét` · `Radar` · `Hỏi đáp`).

---

## 3. APK Size Before vs After & Performance Notes

| Metric | Before Refactor | After Refactor | Delta |
| :--- | :---: | :---: | :---: |
| **`app-debug.apk` Size** | `259,853,317` bytes (`247.82 MB`) | **`243,954,863` bytes (`232.65 MB`)** | **`-15.16 MB`** (net reduction even after adding `1.20 MB` of 15 real `.webp` photos) |
| **Packaged Native ABIs** | `arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64` | **`arm64-v8a` only** | Removed `13.39 MB` of unused ABI `.so` |
| **Unused `sceneview` Dependency** | Bundled (`2.2.1`) | **Removed** | Cleaner DEX & dependency graph |

### Top Remaining Entries in `app-debug.apk` (Expected for Offline INT8 Edge-AI Debug Build)
1. `assets/models/depth/model.data`: `94.67 MB` (Depth Anything V2 INT8 external weights, uncompressed for zero-copy mmap/load)
2. `classes.dex` + `classes17.dex` + `classes18.dex`: `57.85 MB` (unminified debug multi-dex; `assembleRelease` with `isMinifyEnabled = true` + `isShrinkResources = true` significantly reduces DEX size)
3. `lib/arm64-v8a/libQnnHtpPrepare.so` + `libQnnHtpV*Skel.so` + `libonnxruntime.so`: `~41.5 MB` (Qualcomm QNN Hexagon HTP runtime)
4. `assets/models/vision/model.data`: `20.98 MB` (MobileNetV3-Large INT8 external weights)

> **Honest Benchmark Distinction:** All `UINT8` tensor alignment, `ReentrantReadWriteLock` session safety, Compose root-recomposition isolation, and APK size numbers above are **verified directly in code, unit tests, and build artifacts**. Live on-device SM8650 `Hexagon NPU (HTP)` execution latency and sustained `55–60 FPS` measurements are **awaiting morning QDC device verification** using the exact commands in Section 6.

---

## 4. Real Offline Photo Inventory (15 / 15 Verified via Pillow, 0 Pending)

All 15 `.webp` assets passed magic-byte validation, Pillow full-pixel decode (`im.load()`), and exact dimension checks (`1,218.7 KB` / `1.19 MB` total). Full source links are recorded in `app/src/main/assets/poi_images/ATTRIBUTION.md`.

| Asset Path | Dish / Landmark | Dimensions | File Size | License |
| :--- | :--- | :---: | :---: | :--- |
| `poi_images/pho_khoi_hoi.webp` | Phở Khôi Hói – Hàng Vải | `512×512` | `48.0 KB` | CC0 |
| `poi_images/ca_phe_nau_da.webp` | Cà Phê Lâu Năm – Điện Biên Phủ | `512×512` | `52.3 KB` | CC BY 4.0 |
| `poi_images/bun_cha_cua_dong.webp` | Bún Chả Cửa Đông Gia Truyền | `512×512` | `35.1 KB` | CC BY-SA 4.0 |
| `poi_images/banh_cuon_nong.webp` | Bánh Cuốn Nóng Hòe Nhai – Quán Thánh | `512×512` | `26.1 KB` | CC BY-SA 4.0 |
| `poi_images/tra_sen_phan_dinh_phung.webp` | Tiệm Trà Cổ Thụ – Phan Đình Phùng | `512×512` | `8.4 KB` | CC BY-SA 4.0 |
| `poi_images/xoi_xeo.webp` | Xôi Xéo Góc Phố – Lý Nam Đế | `512×512` | `30.6 KB` | CC0 |
| `poi_images/ca_phe_trung_dinh.webp` | Cà Phê Đinh – Gác 2 Bờ Hồ | `512×512` | `28.3 KB` | CC BY-SA 2.0 |
| `poi_images/pho_bat_dan.webp` | Phở Gia Truyền 49 Bát Đàn | `512×512` | `33.9 KB` | CC BY-SA 4.0 |
| `poi_images/kem_trang_tien.webp` | Kem Tràng Tiền Nguyên Bản 1958 | `512×512` | `19.2 KB` | CC BY-SA 4.0 |
| `poi_images/bun_thang_cau_go.webp` | Bún Thang Bà Đức – Cầu Gỗ | `512×512` | `33.8 KB` | CC BY-SA 4.0 |
| `poi_images/pho_sach_dinh_le.webp` | Không Gian Sách Cổ & Cà Phê – Đinh Lễ | `512×512` | `63.1 KB` | CC BY-SA 2.0 |
| `poi_images/cha_ca_gia_ngu.webp` | Chả Cá Gia Truyền – Gia Ngư | `512×512` | `29.5 KB` | CC BY-SA 2.0 |
| `backdrops/kinh_thien_courtyard.webp` | Hoàng Thành Thăng Long – Nền Điện Kính Thiên | `900×1600` | `245.5 KB` | CC BY 4.0 |
| `backdrops/thap_rua_lake.webp` | Hồ Hoàn Kiếm – Tháp Rùa | `900×1600` | `228.9 KB` | CC BY 2.0 |
| `backdrops/bo_dong_ho_guom.webp` | Bờ Đông Hồ Gươm – Tháp Hòa Phong | `900×1600` | `336.0 KB` | CC BY-SA 4.0 |

- **`PENDING_REAL_PHOTOS.md`:** None required (0 missing assets).

---

## 5. Build & Unit Test Verification Summary

Command executed:
```powershell
$env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-17.0.21.10002-hotspot'
$env:Path="$env:JAVA_HOME\bin;$env:Path"
.\gradlew.bat testDebugUnitTest assembleDebug
```

Result: **`BUILD SUCCESSFUL`** (Zero Kotlin compiler warnings)

| Test Suite | Tests | Failures | Errors | Skipped |
| :--- | :---: | :---: | :---: | :---: |
| `com.smartheritage.core.airuntime.VisionProjectionTest` | 3 | 0 | 0 | 0 |
| `com.smartheritage.core.orchestrator.SystemStateOrchestratorTest` | 3 | 0 | 0 | 0 |
| `com.smartheritage.core.thermal.ThermalAdaptiveControllerTest` | 1 | 0 | 0 | 0 |
| `com.smartheritage.feature.georag.OfflineGeoRagEngineTest` | 1 | 0 | 0 | 0 |
| **TOTAL** | **8** | **0** | **0** | **0** |

---

## 6. Morning Copy-Paste PowerShell Commands for Qualcomm Device Cloud (SM8650, ADB Port `15037`)

Once your QDC SSH tunnel is open on local port `15037`, run the following block from `D:\VietNam_travel_asstant`:

```powershell
$PORT = 15037
$PKG  = "com.smartheritage.kit.debug"
$ACT  = "com.smartheritage.kit.MainActivity"
$APK  = "app\build\outputs\apk\debug\app-debug.apk"
$OUT  = "outputs\qdc_morning_verify_$(Get-Date -Format 'yyyyMMdd_HHmmss')"
New-Item -ItemType Directory -Force -Path $OUT | Out-Null

# 1. Verify SM8650 connection
adb -P $PORT devices
adb -P $PORT shell getprop ro.soc.model
adb -P $PORT shell getprop ro.product.model

# 2. Push APK & install cleanly (granting runtime permissions)
adb -P $PORT push $APK /data/local/tmp/smartheritage_debug.apk
adb -P $PORT shell pm install -r -g /data/local/tmp/smartheritage_debug.apk

# 3. Clear logcat and launch in QDC Replay Mode (Điện Kính Thiên, clean default UI first)
adb -P $PORT logcat -c
adb -P $PORT shell am start -n "$PKG/$ACT" --ez qdc_mode true --ez show_hud false --es feed_name "dien_kinh_thien"
Start-Sleep -Seconds 6

# 4. Capture clean EXPLORE screenshot (single 3D model + courtyard backdrop + cinema timeline)
adb -P $PORT exec-out screencap -p > "$OUT\01_explore_clean.png"

# 5. Re-launch with Collapsible QVIC Telemetry Inspector expanded (`show_hud true`)
adb -P $PORT shell am start -n "$PKG/$ACT" --ez qdc_mode true --ez show_hud true --es feed_name "dien_kinh_thien"
Start-Sleep -Seconds 4
adb -P $PORT exec-out screencap -p > "$OUT\02_explore_hud_inspector.png"

# 6. Verify Hexagon NPU (HTP) active backend & ZERO ORT_INVALID_ARGUMENT errors
adb -P $PORT logcat -d -s OnnxQnnSessionManager VisionLandmarkRecognizer DepthEstimator QdcTelemetryExporter AndroidRuntime:E > "$OUT\qdc_logcat.txt"
Select-String -Path "$OUT\qdc_logcat.txt" -Pattern "Hexagon NPU|HTP|UINT8|ORT_INVALID_ARGUMENT|CPU Fallback|QVIC_METRIC|FATAL"

# 7. Pull structured 1 Hz telemetry JSON report
adb -P $PORT pull "/sdcard/Android/data/$PKG/files/qdc_report.json" "$OUT\qdc_report.json"
Get-Content "$OUT\qdc_report.json" -Tail 30
```
