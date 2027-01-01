# SmartHeritageKit — Documented 3D Architectural Specifications & Provenance (`docs/3D_HISTORICAL_SPEC.md`)

This document strictly distinguishes **verified historical dimensions and structural elements** (from official heritage authorities & documented archival records) from **simplified procedural placeholders** used inside the lightweight offline Vulkan `.glb` dioramas.

---

## 1. Tháp Rùa — Hồ Hoàn Kiếm (`thap_rua_{high,med,low}.glb`)
- **Preservation Status:** `STILL_EXISTS` (Center islet of Hồ Hoàn Kiếm, `21.0278, 105.8523`)
- **Construction Period:** `1884–1886` (Nguyen / early French colonial period, built by Bá hộ Nguyễn Ngọc Kim)
- **Verified Structural Specifications** *(Sources: Wikipedia Vietnam architectural survey of Tháp Rùa; Thinh Vuong Viet Nam heritage records)*:
  - **Islet Area:** `~350 m²` grassy oval mound surrounded by Hoan Kiem Lake.
  - **Total Height:** **`8.8 m`** from islet ground to roof peak.
  - **Foundation Plinth:** `0.8 m` high.
  - **Tier 1 (Ground Story):** Rectangular plan **`6.28 m × 4.54 m`**; 3 pointed Gothic-arched openings on each long facade, 2 on each narrow facade (10 exterior arches total), 3 interior bays.
  - **Tier 2:** Recessed rectangular plan **`4.80 m × 3.64 m`**, echoing the Gothic arched openings with perimeter balustrade.
  - **Tier 3:** Recessed rectangular plan **`2.97 m × 1.90 m`**; single circular oculus opening (`~0.68 m` diameter) facing East beneath embossed Han characters **“Quy Sơn Tháp”**.
  - **Roof Crown (Vọng lâu):** Square-ish pavilion crown (`~2.0 m` side) with four traditional upturned curved Vietnamese eaves (*đầu đao*) and summit ornament.
- **What is Simplified / Conjectural in the Procedural `.glb`:**
  - Exact Gothic arch molding profiles, embossed calligraphy relief, and surface stucco weathering are simplified into crisp low-poly architectural blocks to keep GPU load under budget on mobile (`< 600` triangles at High LOD).

---

## 2. Điện Kính Thiên — Hoàng Thành Thăng Long (`kinh_thien_{high,med,low}.glb`)
- **Preservation Status:** `PARTIAL_RUINS` (`21.0352, 105.8403`, 19C Hoàng Diệu, Ba Đình, Hà Nội)
- **Historical Span:** Founded **`1428`** (Early Lê Dynasty, King Lê Thái Tổ); southern stone dragon steps carved **`1467`** (National Treasure); wooden main palace hall dismantled **`1886`** by French colonial authorities.
- **Verified Surviving Structural Dimensions** *(Sources: Trung tâm Bảo tồn Di sản Thăng Long – Hà Nội; Báo Nhân Dân; Hà Nội Mới)*:
  - **Surviving Foundation Platform:** **`~57 m` long × `~41.5 m` wide × `2.1–2.3 m` high**.
  - **Southern Stone Dragon Staircase (1467):** Width **`13.0–13.7 m`** divided into **3 axial bays** (central imperial way + 2 side ways), framed by 4 carved stone dragon balustrades; central dragons measure **`~5.3 m`** long (7 sinuous curves, 5 claws).
  - **Northern Stone Dragon Staircase (17th–18th c.):** Smaller rear steps with stone dragons **`~3.4 m`** long.
- **What is Reconstructed / Scholarly Estimate in the Procedural `.glb`:**
  - **UNKNOWN exact timber superstructure:** Because the wooden hall was demolished in 1886 and archaeological research by the Thang Long Heritage Conservation Center is still ongoing, the double-tiered glazed roof (*trùng diêm*), 6×4 ironwood column grid, and ridge finials in `kinh_thien_*.glb` are **SCHOLARLY_ESTIMATE / simplified proportional placeholders** scaled to the verified foundation & 3-bay dragon-staircase footprint (clearly disclosed in the in-app `ℹ Nguồn tư liệu` inspector).

---

## 3. Tháp Hòa Phong & Quần thể Chùa Báo Ân — Bờ Đông Hồ Gươm (`bo_dong_{high,med,low}.glb`)
- **Standing Landmark:** **Tháp Hòa Phong** (`STILL_EXISTS`, `21.0289, 105.8541`, Đinh Tiên Hoàng St., opposite Hanoi Central Post Office) — the sole surviving brick tower of the vanished **Chùa Báo Ân** (*Chùa Liên Trì*).
- **Historical Span:** Chùa Báo Ân constructed **`1842–1846`** under Governor Nguyễn Đăng Giai; main complex demolished **`~1888–1892`** to construct the Hanoi Central Post Office.
- **Verified Architectural Features** *(Sources: Wikipedia Vietnam; VietnamNet; VOV Giao thông; late 19th-century archival photographs of Pagode des Supplices / Chùa Báo Ân)*:
  - **Surviving Tháp Hòa Phong:** Square **3-tier** tapering brick tower; **Tier 1** features 4 cardinal arched portals inscribed *Báo Ân môn* (E), *Báo Nghĩa môn* (W), *Báo Đức môn* (S), *Báo Phúc môn* (N); **Tier 2** displays 4 corner stone *nghê* guardian sculptures facing East; **Tier 3** bears *“Hòa Phong Tháp”* and a stone gourd finial (*bầu hồ lô*).
  - **Vanished Chùa Báo Ân Complex:** Documented historically at **~180 bays / 36 roofed structures** surrounded by a lotus moat (*hồ Liên Trì*) extending from the eastern shore of Hoan Kiem Lake.
- **What is Simplified / Conjectural in the Procedural `.glb`:**
  - Exact meter-by-meter blueprint measurements of all 180 timber bays of Chùa Báo Ân do not survive in full modern CAD plans; `bo_dong_*.glb` models the documented **triple-portal Tam Quan gate + lakeside lotus courtyard + flanking Hòa Phong 3-tier square tower** as a **SCHOLARLY_ESTIMATE** proportional reconstruction informed by 1880s archival plates.
