# Phase 2 Overhaul Report — Architecture, 3D/Timeline UX & Regional Identity (QVIC 2027)

- **Workspace:** `D:\VietNam_travel_asstant`
- **Branch:** `feat/mvp-smart-heritage-qvic`
- **Target Hardware:** Qualcomm Snapdragon 8 Gen 3 (SM8650 / `arm64-v8a`) — 100% Offline (`android.permission.INTERNET` removed via `tools:node="remove"`)
- **Build & Test Result:** `.\gradlew.bat testDebugUnitTest assembleDebug` -> **`BUILD SUCCESSFUL`** (Zero compiler warnings, **17 / 17 unit tests passing** across 7 suites)
- **Final Debug APK Size:** `244,370,328` bytes (`233.05 MB`, `-14.77 MB` vs `247.82 MB` baseline)
- **Safety Verification:** `.qdc_ssh/` and `local.properties` untouched and untracked; no `git push` or destructive git operations executed.

---

## 1. Exact Root Causes Identified & Fixed

| Bug Observed on QDC / Screenshots | Root Cause Found in Codebase | Fix Implemented |
| :--- | :--- | :--- |
| **Black Screen in `Snapshot AR (>42°C)` & After Scanning** | When `HOT` thermal tier activated `SnapshotARMode`, `SmartHeritageViewModel` froze `_latestFrameFlow.value` (a pitch-black frame from QDC's rack camera) and `TimeLensArViewport` painted that dark `frozenBackdropFrame` right over Layer 0 `HeritageEnvironmentBackdrop`. | Added `TemporalImageProcessor.isBitmapVisuallyUsable(bmp, minMeanLuma = 10)` guard before capturing/freezing any snapshot bitmap. When camera frames are dark/unavailable, both `PHOTO_TIME_TRAVEL` and `RECONSTRUCTION_3D` seamlessly render the monument's verified offline `.webp` landmark photo or luminous sky/ground environment — **zero black voids**. |
| **False `Offline · CPU` + `20 FPS` Indicator** | `SystemStateOrchestrator` set `ActiveBackend.ADRENO_VULKAN_GPU` in `EXPLORE`, which wrote `runtimeBackendLabel = "Adreno Vulkan GPU"`. `FloatingTopChrome` checked only `.contains("NPU") || .contains("HTP")`, mislabeling Vulkan GPU rendering as `CPU`! Meanwhile `DepthEstimator` also ran continuously even when viewing standing photos or browsing Radar. | Fixed `OnDeviceHardwarePipeline.setActiveBackend()` to distinguish `"Adreno Vulkan + Hexagon HTP"` vs genuine `"CPU Fallback"` (only when `fallbackReason != null`). Updated `FloatingTopChrome` to display `HTP` / `GPU` / `CPU` accurately. Paused background Depth inference in `PHOTO_TIME_TRAVEL`, when `Radar` is open, or in `SnapshotARMode` so SM8650 stays cooler without falling back to CPU. |
| **Crude 3D Sticker Pasted Over Real `Tháp Hòa Phong` Photo** | `bo_dong_ho_guom` was marked `is_demolished = 1`, pairing a real photo of standing `Tháp Hòa Phong` with a 3D mesh pasted straight over it. | Implemented strict 2-mode state machine `HeritageViewMode` (`PHOTO_TIME_TRAVEL` vs `RECONSTRUCTION_3D`). Standing/partial-ruin sites (`Tháp Hòa Phong`, `Tháp Rùa`, `Điện Kính Thiên`) default to **`PHOTO_TIME_TRAVEL`** (zero 3D sticker!) with Before/After Swipe Curtain + explicit **`Phục dựng 3D`** pill to enter the dedicated 3D stage. |
| **Floating Unlit 3D Model Drifting Off-Center** | `FilamentArEngineController` only had 1 directional light (0 ambient fill -> black backfaces), no ground plane in the GLBs, and applied model rotation after a fixed Z/Y translation offset (`-0.4`), causing the monument to swing off-center when orbited. | Upgraded `build_city_pack.py` to generate **multi-material grounded GLBs** (stone courtyard / emerald lake islet flush at `y = 0`, 6 PBR heritage materials, mathematically centered at `0,0,0`) + added **3-point lighting & Spherical-Harmonics Ambient IBL** + exact AABB centering (`OrbitCameraMath.computeGroundedPivotTransform`) + true spherical **Orbit Camera** orbiting fixed `(0, focusTargetY, 0)` with pitch clamped `12°..68°`. |
| **Clipped Top-Left Pill (`Offline · HTP`) & Overlapping Red Thermal Banner** | Top-left pill lacked `includeFontPadding = false` and adequate vertical height/horizontal room (`Bờ Đông Hồ Gươ...`), while `TimeLensArViewport` hardcoded the red `Snapshot AR (>42°C)` pill at `top = 74.dp`, colliding with the top bar. | Wrapped Top Bar + sleek dismissible amber `ThermalSaverPill` (`Tiết kiệm nhiệt · 42°C`) inside a vertical `Column` with `Arrangement.spacedBy(8.dp)`. Shortened display alias to `"Tháp Hòa Phong"`, set `minHeight = 44.dp` + `includeFontPadding = false`, and tightened right pills (`60·HTP`, `VI|EN`). |

---

## 2. Verified Monument Schema (`city_pack_hanoi_v1 v2.0.0`)

Upgraded `CityPackModels.kt`, `CityPackRepository.kt`, and `tools/citypack_builder/build_city_pack.py` (auto-re-extracts on device via `PACK_VERSION = "2.0.0"` in `manifest.json`) with backward-compatible SQLite inspection:

| ID | Display Title | Status | Region | Founding / Demolished | Verified GPS | 3D Link |
| :--- | :--- | :--- | :--- | :---: | :---: | :--- |
| `kinh_thien` | **Điện Kính Thiên** | `PARTIAL_RUINS` | `hanoi_thang_long` | `1428` / `1886` (verified) | `21.0352, 105.8403` | `Chính điện Kính Thiên (1428)` (`kinh_thien_{high,med,low}.glb`) |
| `thap_rua` | **Tháp Rùa** | `STILL_EXISTS` | `hanoi_thang_long` | `1886` / `null` (verified) | `21.0278, 105.8523` | `Sa bàn 3D Tháp Rùa & Gò Rùa` (`thap_rua_{high,med,low}.glb`) |
| `bo_dong_ho_guom` | **Tháp Hòa Phong** | `STILL_EXISTS` | `hanoi_thang_long` | `1842` / `~1888` *(main Chùa Báo Ân approx. late-1880s; tower stands)* | `21.0289, 105.8541` | `Chùa Báo Ân (1842)` (`bo_dong_{high,med,low}.glb`) |
| `co_loa` | **Thành Cổ Loa** | `PARTIAL_RUINS` | `hanoi_thang_long` | `-258` (`258 TCN`, approx.) | `21.1128, 105.8742` | `Cổng thành Cổ Loa (258 TCN)` |
| `hue_ngo_mon` | **Ngọ Môn Huế** | `STILL_EXISTS` | `hue_imperial` | `1833` (verified) | `16.4674, 107.5779` | Regional Theme Preview |
| `hoi_an_chua_cau` | **Chùa Cầu** | `STILL_EXISTS` | `hoi_an_quang_nam` | `1593` (verified) | `15.8771, 108.3261` | Regional Theme Preview |
| `saigon_buu_dien` | **Bưu điện Sài Gòn** | `STILL_EXISTS` | `saigon_southern` | `1891` (verified) | `10.7798, 106.7000` | Regional Theme Preview |

---

## 3. Summary of Major Architecture & UX Upgrades

1. **Strict `PHOTO_TIME_TRAVEL` vs `RECONSTRUCTION_3D` Pipeline** (`TemporalImageProcessor.kt`, `TimeLensArViewport.kt`):
   - **Tier 1 (60 FPS GPU ColorMatrix + Atmospheric Grading, safe at >42°C):** Calibrated across all 7 BCE-to-Present epochs (prehistoric earth haze, ancient ink patina, dynastic amber, 1880s albumen sepia, 1925 archival cyan-sepia, 1975 muted Kodachrome, Present true-color) and labeled honestly (`"Đối chiếu sắc ảnh 1880s"` / `"Tái hiện sắc thái..."`).
   - **Tier 2 (`NeuralEraStyleHook`):** Clean interface ready for settle-only quantized ONNX/QNN stylization when thermal tier is `COOL`.
   - **Before/After Swipe Curtain Divider:** Vertical gold hairline divider with circular drag handle sliding smoothly across the real photograph, paired with a slim `Ảnh gốc | So sánh | Sắc thái` pill bar (replacing the old bulky yellow opacity slider).
2. **Grounded Fixed-Pivot 3D Stage & Multi-Material GLBs** (`OrbitCameraMath.kt`, `FilamentArEngineController.kt`, `build_city_pack.py`):
   - Rebuilt all 9 GLBs (`kinh_thien`, `bo_dong`, `thap_rua` at `high > med > low` triangle counts) with stone courtyards / emerald lake islets flush at `y = 0`, 6 PBR heritage materials, 3-point + Spherical Harmonics Ambient IBL, true spherical Orbit Camera (`pitch` clamped `12°..68°`, pinch-zoom clamped `11.5..28.0`), and a `⟲ Đặt lại góc` reset pill.
3. **Non-Linear BCE-to-Present Historical Timeline** (`HistoricalTimelineModel.kt`, `HeritageDockComponents.kt`):
   - Signed integer years supporting negative BCE (`-258` -> `"258 TCN"` / `"258 BCE"`), piecewise monotonic era mapping across 7 epochs (`TCN · 1010 · 1880 · 1925 · 1975 · Hiện tại`) with floating era tooltip, founding-year emerald pin, magnetic snap, haptic tick, and context-aware pre-founding landscape display when scrubbing earlier than `monument.foundingYear`.
4. **Regional Heritage Identity & Cultural Lookbook Radar** (`RegionalHeritageTheme.kt`, `HeritageDockComponents.kt`):
   - Replaced Google-Maps-style drawer completely with an **Editorial Cultural Journal** dynamically styled per region (**Hà Nội** Sơn son / Đồng thau + *Hồi văn* corners, **Huế** Imperial Purple-Plum & Lacquer Gold + *Kỷ hà* border, **Hội An** Heritage Ochre + Lantern motif, **Sài Gòn** Indochine Jade & Terracotta + *Gạch bông* motif, **Tây Bắc** Indigo Brocade + *Thổ cẩm* zigzag).
   - Features a **Regional Chapter Header Card** with live `📍 Hà Nội ▾` 5-region theme switcher, expandable search icon, minimal **Editorial Underline Tabs**, **16:10 Hero Signature Postcard** with regional seal stamp, **2-column Magazine Feature Tiles**, and a **Dotted Cultural Footpath Trail** backed by all 12 real offline `.webp` Hanoi photos (plus clearly disclosed preview samples for Huế/Hội An/Sài Gòn/Tây Bắc).

---

## 4. Unit Test Verification (17 / 17 Passing)

| Test Suite | Tests | Failures | Errors | Skipped |
| :--- | :---: | :---: | :---: | :---: |
| `com.smartheritage.core.airuntime.VisionProjectionTest` | 3 | 0 | 0 | 0 |
| `com.smartheritage.core.citypack.HistoricalTimelineAndMonumentTest` | 3 | 0 | 0 | 0 |
| `com.smartheritage.core.orchestrator.SystemStateOrchestratorTest` | 3 | 0 | 0 | 0 |
| `com.smartheritage.core.thermal.ThermalAdaptiveControllerTest` | 1 | 0 | 0 | 0 |
| `com.smartheritage.feature.cameraar.RegionalHeritageThemeTest` | 3 | 0 | 0 | 0 |
| `com.smartheritage.feature.georag.OfflineGeoRagEngineTest` | 1 | 0 | 0 | 0 |
| `com.smartheritage.feature.timelensar.OrbitCameraMathTest` | 3 | 0 | 0 | 0 |
| **TOTAL** | **17** | **0** | **0** | **0** |

---

## 5. Quick QDC Verification Checklist (SM8650, ADB Port `15037`)

1. Install `app\build\outputs\apk\debug\app-debug.apk` (`pm install -r -g`). City Pack v2.0.0 auto-extracts cleanly on launch.
2. **Tháp Hòa Phong (`bo_dong_ho_guom`) & Tháp Rùa (`thap_rua`):** Verify default mode opens in `PHOTO_TIME_TRAVEL` (real landmark photo, zero 3D sticker pasted on top, top-left pill shows `Tháp Hòa Phong` + unclipped `Offline · HTP`).
3. **BCE Timeline & Curtain:** Scrub left to `1880` (verify gold Before/After curtain slides smoothly) and further left to `TCN` (`258 TCN` -> verify pre-founding landscape appears instead of modern building).
4. **Dedicated Grounded 3D Stage:** Tap `Phục dựng 3D` -> verify luminous sky/horizon + grounded multi-material stone courtyard / lake islet (zero black void), drag horizontally 360° (verify strictly centered spin with zero drift) and tap `⟲ Đặt lại góc` / `← Quay lại ảnh hiện tại`.
5. **Thermal >42°C (`Snapshot AR`):** Simulate `44°C` in Telemetry Inspector -> verify compact amber `Tiết kiệm nhiệt · 44°C` pill sits cleanly BELOW the top bar (zero overlap) and viewport NEVER turns black.
6. **Regional Cultural Radar:** Open `Radar` -> verify Hanoi Sơn son / Đồng thau Cultural Journal (Hero Postcard + 2-column magazine cards + dotted footpath trail), then tap `📍 Hà Nội ▾` -> select **Huế** to verify instant transformation into Imperial Huế Purple-Gold + *Kỷ hà* border motif!
