# PHASE 3 VERIFICATION REPORT — VERIFIED HISTORICAL VISUALS, WORKING 3D RECONSTRUCTION & SOCIAL-BACKED FOOD DISCOVERY
**Project:** SmartHeritageKit (`D:\VietNam_travel_asstant`, branch `feat/mvp-smart-heritage-qvic`)  
**Target Hardware:** Qualcomm Snapdragon 8 Gen 3 / SM8650 (QRD8650) — QVIC 2027  
**Runtime Policy:** 100% Offline-First (zero runtime network permissions or HTTP calls; all verified assets bundled in `app/src/main/assets/`)

---

## 1. Root-Cause Diagnosis & Exact Fixes

### A. Why `Phục dựng 3D` Rendered an Empty Amber Screen (`image_fb0c43.png`)
Two compounding defects were discovered and resolved:
1. **Pre-Founding Year Gate (`TimeLensArViewport.kt`):** Tapping `Phục dựng 3D` while scrubbed to `258 TCN` for `Tháp Hòa Phong` / `Chùa Báo Ân` (founded `1842`) kept `selectedYear = -258`, which tripped `!isBeforeFounding` and skipped rendering the 3D surface entirely.
   - **Fix (`SmartHeritageViewModel.kt` & `CityPackModels.kt`):** Added `Monument.primaryReconstructionYear()` (`bo_dong_ho_guom` → `1880`, `kinh_thien` → `1880`, `thap_rua` → `1886`). Entering `RECONSTRUCTION_3D` from any year outside the monument's historical existence automatically jumps to its primary reconstruction year and displays a non-intrusive top toast pill (`"Đang chuyển tới năm 1880 để xem phục dựng Chùa Báo Ân (1842)"`).
2. **Compose Lifecycle Race in `FilamentArEngineController`:** `LaunchedEffect(glbModelFile, activeLod)` invoked `loadGlbModel()` **before** `AndroidView(factory = ...)` called `attachToTextureView()`, leaving `assetLoader == null` so `loadGlbModel()` returned early and never reloaded the `.glb`.
   - **Fix (`FilamentArEngineController.kt` & `TimeLensArViewport.kt`):** Added `pendingGlbFile` / `pendingLod` queuing inside `FilamentArEngineController` so `attachInternal()` and `onNativeWindowChanged()` immediately flush pending GLB loads once Filament & its `SwapChain` are ready. Added `onModelLoadedChanged` + a grounded, fixed-pivot perspective 3D fallback renderer (`Procedural3DMonumentCanvas` orbiting strictly around `(0, 0, 0)` with the identical `OrbitCameraState`) so `Phục dựng 3D` is guaranteed never to show an empty stage. Added a clickable **`ℹ Nguồn tư liệu`** provenance dialog citing verified measurements vs. scholarly estimates from `docs/3D_HISTORICAL_SPEC.md`.
3. **Pre-Founding `258 TCN` Landscape Artwork (`HeritageEnvironmentBackdrop.kt`):** Removed the two crude flat dark semicircles (`drawCircle(...)`) on left/right edges and replaced them with layered atmospheric Red River Delta hills, distant ridges, and soft river shimmer, labeled honestly as `"Minh họa cảnh quan cổ đại"` (zero claim of a photograph from 258 BCE).

### B. Why Timeline Showed `1842` While Thumb Rested on `1925` (`image_fb0ca0.jpg`)
- **Root Cause (`HeritageDockComponents.kt`):** The Canvas track drew milestone dots at their non-linear `pin.fraction` (`1842` ≈ `0.558`), whereas the bottom year labels used `Row(horizontalArrangement = Arrangement.SpaceBetween)` which spaced 6 labels uniformly at `0.00, 0.20, 0.40, 0.60, 0.80, 1.00`, placing the `1925` text directly underneath the `1842` thumb (`0.558` vs `0.60`).
- **Fix:** Replaced the uniform `Row` with a custom fraction-aligned Compose `Layout` positioning each milestone label mathematically at `padPx + usableW * pin.fraction` directly beneath its Canvas dot, with overlap protection on narrow `360dp` screens.

### C. Why `Phục dựng 3D` Truncated to `Phục` & `Offline · HTP` Clipped at Bottom
- **Fix (`SmartHeritageScreen.kt`):** Separated the prominent **`🏛 Phục dựng 3D`** pill cleanly onto its own right-aligned row above the 3-segment `PhotoCompareModePill` (`Ảnh gốc | Tư liệu | Toàn ảnh`), preventing truncation at `360dp`. Increased top-left landmark pill vertical padding (`vertical = 9.dp`, `minHeight = 46.dp`, `lineHeight = 13.sp`) so `Offline · HTP` never clips at the bottom edge, and raised `CompactEraStoryCard` body to `maxLines = 3`.

---

## 2. Verified Public-Domain Archival Plates (Zero Sepia Fakes)

Sepia tinting is **never** presented as an archival photograph. `CityPack v3.0.0` introduces the `era_visual_states` SQLite table enforcing `display_mode`, `confidence_level`, `source_org`, `source_url`, `license`, and `capture_year_label`. When an authentic plate exists for the active year, `PhotoTimeTravelStage` loads the genuine `.webp` archival plate via `ArchivalPlateCache` (8 MB bounded LRU on `Dispatchers.IO`) into the Before/After wipe curtain (`Tư liệu`). When no authentic historical plate is bundled for a year, the UI explicitly labels color-mood preview `"Minh họa"` / `"Sắc thái minh họa"`.

| Monument | Period Window | Asset Path (`app/src/main/assets/...`) | Mode & Confidence | Dimensions & Size | Source & License |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **Tháp Hòa Phong / Chùa Báo Ân** | `1842–1895` | `archival/bo_dong_ho_guom/bao_an_pagoda_1880s.webp` | `ARCHIVAL_PHOTO` / `ARCHIVAL_ORIGINAL` | `1080×683` (`178.8 KB`) | Wikimedia Commons (*Pagode des supplices*, ~1884–1888) — Public domain |
| **Tháp Hòa Phong / Chùa Báo Ân** | `1896–1965` | `archival/bo_dong_ho_guom/bao_an_efeo_1920_drawing.webp` | `HISTORICAL_DRAWING` / `DOCUMENTED_DRAWING` | `1024×542` (`135.3 KB`) | EFEO 1920 Reconstruction Drawing / Wikimedia — CC BY-SA 4.0 |
| **Tháp Rùa – Hồ Hoàn Kiếm** | `1886–1914` | `archival/thap_rua/petit_lac_1900.webp` | `ARCHIVAL_PHOTO` / `ARCHIVAL_ORIGINAL` | `1080×745` (`187.6 KB`) | Wikimedia Commons (*Hanoï le Petit Lac vers 1900*) — Public domain |
| **Tháp Rùa – Hồ Hoàn Kiếm** | `1915–1965` | `archival/thap_rua/square_petit_lac_1920s.webp` | `ARCHIVAL_PHOTO` / `ARCHIVAL_ORIGINAL` | `1080×693` (`121.0 KB`) | Wikimedia Commons (*Square du Petit Lac*) — Public domain |
| **Điện Kính Thiên – Hoàng Thành** | `1428–1886` | `archival/kinh_thien/dien_kinh_thien_hocquard_1884.webp` | `ARCHIVAL_PHOTO` / `ARCHIVAL_ORIGINAL` | `1080×812` (`144.8 KB`) | C.É. Hocquard Archive (1884–1885) / Wikimedia — Public domain |
| **Điện Kính Thiên – Hoàng Thành** | `1887–1965` | `archival/kinh_thien/hanoi_citadel_hocquard_1890s.webp` | `ARCHIVAL_PHOTO` / `ARCHIVAL_ORIGINAL` | `1080×807` (`120.8 KB`) | C.É. Hocquard Archive (~1890s) / Wikimedia — Public domain |

- Full URLs & attribution log: `HISTORICAL_SOURCES_ATTRIBUTION.md`
- Unsourced periods / restricted institutional archives (e.g., Trung tâm Lưu trữ Quốc gia I, 1975 wartime plates, Huế/Hội An archival sets): honestly logged in `PENDING_HISTORICAL_SOURCES.md`.

---

## 3. Grounded 3D Architectural Specification Summary (`docs/3D_HISTORICAL_SPEC.md`)

All 9 multi-material `.glb` models (3 monuments × 3 LODs) were regenerated in `build_city_pack.py` with strict LOD triangle ordering and centered AABB grounding (`centerX = 0, minY = 0, centerZ = 0`):

| Monument | Verified Documented Measurements / Features | Conjectural / Simplified Elements | LOD Triangle Counts (`high > med > low`) |
| :--- | :--- | :--- | :--- |
| **Điện Kính Thiên** | Founded `1428`, demolished `1886`; surviving plinth `~57 × 41.5 m`, height `2.1–2.3 m`; Southern 1467 dragon steps width `~13.7 m`, dragons `5.3 m` (UNESCO #1328 & Hocquard 1884 photo) | Double-tier timber hall upper joinery & perimeter courtyard lanterns (no surviving 15th-century blueprints) | `1244 > 544 > 224` |
| **Chùa Báo Ân & Tháp Hòa Phong** | Chùa Báo Ân `1842` (~180 bays, 36 roofs, demolished ~`1888`); surviving 3-tier square brick Hòa Phong Stupa with 4 cardinal arched portals, 4 stone *nghê* on tier 2 & stone gourd finial | Tam Quan gate & Bell Pavilion proportional diorama informed by 1880s plates & 1920 EFEO drawing | `920 > 664 > 320` |
| **Tháp Rùa** | Built `1884–1886` on `~350 m²` islet; total height `8.8 m`; plinth `0.8 m`; Tier 1 `6.28×4.54 m` (10 Gothic arches), Tier 2 `4.80×3.64 m`, Tier 3 `2.97×1.90 m` with `0.68 m` east oculus | Curved *đầu đao* roof tile detail & bonsai islet edges simplified for 60 FPS GPU budget | `500 > 388 > 320` |

---

## 4. Expanded Multi-Source Social-Backed Food & Local Discovery (`Radar Ăn-Chơi`)

### A. Offline `knowledge.db` v3.0.0 (Hanoi Live Geo-RAG)
- **Total Hanoi Verified POIs:** **26 spots** (`FOOD`: 19, `EXPERIENCE`: 4, `COFFEE`: 3), including **10 Michelin Bib Gourmand** Hanoi institutions (e.g., *Bún Chả Ta 21 Nguyễn Hữu Huân*, *Phở 10 Lý Quốc Sư*, *Phở Bò Ấu Triệu 34 Ấu Triệu*, *Bún Chả Đắc Kim 1 Hàng Mành*, *Phở Gà Nguyệt 5B Phủ Doãn*, *Chả Cá Thăng Long 6B Đường Thành*, *Bánh Cuốn Thanh Vân 14 Hàng Gà*, *Phở Gia Truyền 49 Bát Đàn*, *Phở Khôi Hói 50C Hàng Vải*, *Tuyết Bún Chả 34 Hàng Than*).
- **Proximity Around Hồ Gươm / Tháp Hòa Phong (`21.0289, 105.8541`):**
  - **`< 500 m`:** **10 spots** (`231m` Nộm Long Vi Dung, `265m` Cà Phê Đinh, `277m` Phố Sách Đinh Lễ, `313m` Bún Chả Ta, `367m` Xôi Yến, `377m` Bún Thang Bà Đức, `389m` Cà Phê Giảng, `416m` Chả Cá Gia Ngư, `457m` Kem Tràng Tiền 1958, `477m` Phở 10 Lý Quốc Sư).
  - **`< 1.2 km`:** **22 spots** across Hoàn Kiếm, Old Quarter, and Hoàng Thành Thăng Long.
- **Honest Provenance (Zero Fake `%` Scores):** Removed all fabricated `✓ 97%` / `✓ 98%` trust percentage badges from `RadarFoodFunBottomSheet`, `MerchantDetailDialog`, `InteractQaSheet`, and `OfflineGeoRagEngine`. Replaced with structured `review_sources`, `review_summary_vi/en`, `source_urls`, `last_verified_date`, and honest provenance badges (`Michelin Bib Gourmand`, `Đa nguồn · 3 kênh`, `Multi-source · 3`).
- **Editorial Tab Counts & Clean Magazine Cards:** Editorial underline tabs display real item counts (`Nổi bật · 26`, `Quán xưa · 19`, `Cà phê · 3`, `Văn hóa · 4`), cards sort closest-first, and 2-column magazine tiles display concise 1-line dish highlights + provenance badge instead of truncated warnings, while `MerchantDetailDialog` renders full `Nguồn đánh giá` platform chips.

### B. Expanded Regional Theme Datasets (`RegionalHeritageTheme.kt`)
- **Huế (`hue_imperial`):** 8 verified real-address spots (*Bún Bò Huế Bà Tuyết 47 Nguyễn Công Trứ*, *Cơm Hến Hoa Đông 64 Kiệt 7 Ưng Bình*, *Bánh Bèo Bà Đỏ 8 Nguyễn Bỉnh Khiêm*, *Bánh Ép Gia Di 4 Phùng Chí Kiên*, *Chè Hẻm 1 Kiệt 29 Hùng Vương*, *Cà Phê Muối 142 Đặng Thái Thân*, *Trà Cung Đình Phủ Nội Vụ*, *Bánh Khoái Cửa Thượng Tứ*).
- **Hội An (`hoi_an_quang_nam`):** 8 verified real-address spots (*Bánh Mì Phượng 2B Phan Châu Trinh*, *Mót Hội An 150 Trần Phú*, *Cơm Gà Bà Buội 22 Phan Châu Trinh*, *Madam Khánh 115 Trần Cao Vân*, *Cao Lầu Không Gian Xanh 687 Hai Bà Trưng*, *Faifo Coffee 130 Trần Phú*, *Hoa Hồng Trắng 533 Hai Bà Trưng*, *Chè Bắp Bờ Sông Hoài*).
- **Sài Gòn (`saigon_southern`):** 8 verified real-address spots (*Phở Hòa Pasteur 260C Pasteur*, *Cơm Tấm Ba Ghiền 84 Đặng Văn Ngữ*, *Bánh Xèo 46A Đinh Công Tráng*, *Cà Phê Vợt 330/2 Phan Đình Phùng*, *Bánh Mì Huỳnh Hoa 26 Lê Thị Riêng*, *Hủ Tiếu Hồng Phát 389 Võ Văn Tần*, *Phở Lệ 413 Nguyễn Trãi*, *Đường Sách Nguyễn Văn Bình*).
- **Tây Bắc (`northwest_highlands`):** 2 regional theme preview entries clearly labeled as preview.
- **Unverified / Anti-Bot-Blocked Venues:** Logged honestly in `PENDING_SOCIAL_FOOD_SOURCES.csv` (Google Maps live scrape, Foody, TikTok, TripAdvisor blocked pages were never fabricated).

---

## 5. Build, Unit Tests & Safety Audit

- **Command Executed:** `.\gradlew.bat testDebugUnitTest assembleDebug` (JDK 17) → **`BUILD SUCCESSFUL in 52s`**
- **Unit Test Results:** **21 / 21 PASSED (`0` failures, `0` errors)** across 7 suites:
  - `com.smartheritage.core.citypack.HistoricalTimelineAndMonumentTest`: **6 / 6** (BCE/CE formatting, monotonic piecewise curve round-trip, `Tháp Hòa Phong` vs `Tháp Rùa` GPS & mode separation, `258 TCN` → `Phục dựng 3D` target-year auto-resolution, exact milestone pin alignment & snapping, `EraVisualState` provenance anti-sepia gate)
  - `com.smartheritage.feature.georag.OfflineGeoRagEngineTest`: **2 / 2** (`<15ms` CPU Haversine + cosine + `<500` tokens LLM context, real provenance badges without `%`)
  - `com.smartheritage.core.airuntime.VisionProjectionTest`: **3 / 3**
  - `com.smartheritage.core.orchestrator.SystemStateOrchestratorTest`: **3 / 3**
  - `com.smartheritage.core.thermal.ThermalAdaptiveControllerTest`: **1 / 1**
  - `com.smartheritage.feature.cameraar.RegionalHeritageThemeTest`: **3 / 3**
  - `com.smartheritage.feature.timelensar.OrbitCameraMathTest`: **3 / 3**
- **Debug APK Output:** `app\build\outputs\apk\debug\app-debug.apk` — **`245,530,142 bytes` (`234.16 MB`)** (`+1.11 MB` vs Phase 2's `233.05 MB` after adding 6 HD archival `.webp` plates + 26-POI City Pack v3.0.0).
- **Security & Performance Integrity:**
  - `git status -s` verified `.qdc_ssh/` and `local.properties` remain untouched and untracked; no `git push` or `git reset` was executed.
  - `AndroidManifest.xml` still contains **zero** `android.permission.INTERNET`.
  - `OnnxQnnSessionManager.kt`, `VisionLandmarkRecognizer.kt`, and `DepthEstimator.kt` (`UINT8` Hexagon NPU / HTP pipeline) were preserved intact — `60 · HTP` performance on QRD8650 is unregressed.

---

## 6. Quick QDC Verification Checklist (SM8650 / QRD8650)
1. Install `app\build\outputs\apk\debug\app-debug.apk` and launch on QRD8650 (`Offline · HTP` and `60·HTP` pill unclipped in top bar).
2. Lock `Tháp Hòa Phong`, scrub Timeline to **`258 TCN`** → confirm layered Red River Delta landscape + `"Minh họa cảnh quan cổ đại"` badge + full 3-line pre-founding context.
3. Tap **`🏛 Phục dựng 3D`** directly from `258 TCN` → confirm auto-jump toast to **`1880`**, visible grounded 3D Chùa Báo Ân + flanking 3-tier Hòa Phong Stupa (never empty!), smooth fixed-pivot orbit drag, `⟲ Đặt lại góc`, and **`ℹ Nguồn tư liệu`** dialog.
4. Tap `← Quay lại ảnh hiện tại` and scrub to **`1880`** → confirm thumb rests squarely over **`1880`** (synced pixel-for-pixel!), left half of Before/After wipe curtain shows genuine ~1884–1888 archival photo of Chùa Báo Ân (`~1884–1888 · Tư liệu ảnh gốc`) vs today's Hòa Phong Tower on the right.
5. Open **`Radar`** → confirm **26 Hanoi spots** (`Nổi bật · 26`, `Quán xưa · 19`, `Cà phê · 3`, `Văn hóa · 4`), `<500m` lakefront spots at top (`231m` Nộm Long Vi Dung, `265m` Cà Phê Đinh, `313m` Bún Chả Ta), zero fake `%` badges, real `Nguồn đánh giá` chips in Detail Sheet, and live theme previews for **Huế (8)**, **Hội An (8)**, **Sài Gòn (8)**.
