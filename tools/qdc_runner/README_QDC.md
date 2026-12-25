# SmartHeritageKit — Qualcomm Device Cloud (QDC) Runner Guide (`tools/qdc_runner`)

Tài liệu hướng dẫn triển khai, chạy demo tự động và kéo trọn bộ bằng chứng thực chứng (`qdc_demo.mp4`, `qdc_report.json`, `qdc_logcat.txt`, `qdc_summary.md`) từ điện thoại Snapdragon thật trên **Qualcomm Device Cloud (QDC)** trước khi phiên QDC hết giờ và tự reset thiết bị.

---

## 1. Cấu hình thực tế trích xuất từ mã nguồn SmartHeritageKit

Script `deploy_and_run_qdc.ps1` **tự động đọc trực tiếp** từ mã nguồn (không hardcode đoán key):

| Thông số | Giá trị hiện tại trong mã nguồn | Nguồn tham chiếu |
| :--- | :--- | :--- |
| Debug Package (`applicationId` + suffix) | `com.smartheritage.kit.debug` | `app/build.gradle.kts` |
| Activity khởi chạy | `com.smartheritage.kit.debug/com.smartheritage.kit.MainActivity` | `app/build.gradle.kts` & `MainActivity.kt` |
| Intent Extras | `--ez qdc_mode true --ez show_hud true --es feed_name "<feed>"` | `MainActivity.kt` |
| Thư mục Feed trên thiết bị | `/sdcard/Android/data/com.smartheritage.kit.debug/files/qdc_feeds/` | `QdcReplaySource.kt` |
| File báo cáo Telemetry | `/sdcard/Android/data/com.smartheritage.kit.debug/files/qdc_report.json` | `QdcTelemetryExporter.kt` |
| Logcat Tag chính | `QVIC_METRIC`, `OnnxQnnSessionManager`, `VisionLandmarkRecognizer`, `DepthEstimator`, `QNN`, `AndroidRuntime:E` | `QdcTelemetryExporter.kt` & `core/ai_runtime` |

---

## 2. Chuẩn bị kết nối ADB over SSH Tunnel với Qualcomm Device Cloud (QDC)

1. Mở cổng **Qualcomm Device Cloud** và khởi tạo phiên với thiết bị mục tiêu (khuyến nghị **Snapdragon 8 Gen 3** hoặc **Snapdragon 8 Elite**, ví dụ Samsung Galaxy S24 / S25 / QRD).
2. Trong giao diện phiên QDC, mở mục **Connect via ADB / SSH Tunnel** để lấy lệnh chuyển tiếp cổng SSH (thường forward về `localhost:5037` hoặc cổng tùy chọn như `5038`):
   ```powershell
   ssh -N -L 5037:localhost:5037 <qdc_user>@<qdc_host> -i <path_to_private_key.pem>
   ```
3. Mở một cửa sổ **PowerShell mới** tại thư mục gốc dự án `D:\VietNam_travel_asstant` và kiểm tra kết nối:
   ```powershell
   adb -P 5037 devices
   ```
   Kết quả phải hiển thị thiết bị ở trạng thái **`device`** (không phải `offline` hay `unauthorized`).

---

## 3. Chạy kịch bản tự động `deploy_and_run_qdc.ps1`

### Cách 1: Build APK mới + Cài đặt + Quay demo 60 giây + Kéo bằng chứng
```powershell
Set-ExecutionPolicy -Scope Process -ExecutionPolicy Bypass
.\tools\qdc_runner\deploy_and_run_qdc.ps1 -AdbPort 5037 -FeedName "dien_kinh_thien" -RecordSeconds 60
```

### Cách 2: Đã có sẵn `app-debug.apk` (bỏ qua bước build Gradle để tiết kiệm thời gian phiên QDC)
```powershell
.\tools\qdc_runner\deploy_and_run_qdc.ps1 -AdbPort 5037 -FeedName "dien_kinh_thien" -RecordSeconds 60 -SkipBuild
```

### Cách 3: Đổi sang các di tích khác trong cụm thí điểm Hà Nội hoặc dùng cổng ADB tùy chỉnh
```powershell
# Tháp Rùa – Hồ Hoàn Kiếm (is_demolished = false -> chế độ đối chiếu ảnh tư liệu + thanh kéo Opacity)
.\tools\qdc_runner\deploy_and_run_qdc.ps1 -AdbPort 5038 -FeedName "thap_rua" -RecordSeconds 45 -SkipBuild

# Không gian bờ Đông Hồ Gươm xưa (is_demolished = true -> mô hình 3D Tam Quan Chùa Báo Ân)
.\tools\qdc_runner\deploy_and_run_qdc.ps1 -AdbPort 5038 -FeedName "bo_dong_ho_guom" -RecordSeconds 45 -SkipBuild
```

> **Mẹo dùng video quay thực tế 1080p MP4:** Nếu bạn có sẵn video quay hiện trường `dien_kinh_thien.mp4`, chỉ cần đặt vào `app\src\main\assets\qdc_samples\` (hoặc `adb push` thẳng vào `/sdcard/Android/data/com.smartheritage.kit.debug/files/qdc_feeds/dien_kinh_thien.mp4`). `QdcReplaySource` sẽ ưu tiên đọc `.mp4` trước `.png/.jpg` và đẩy toàn bộ khung hình đi qua pipeline AI thật (`Vision → Depth → Filament 3D → Geo-RAG → VoiceGuide`).

---

## 4. Kịch bản thao tác trên trình duyệt QDC trong 60 giây quay màn hình

Khi Bước 5 bắt đầu quay `screenrecord`, `QvicTelemetryHud` đã tự bật sẵn (`--ez show_hud true`) và app tự chạy `SCAN → EXPLORE`:

1. **0s – 15s (Verify Hexagon NPU & 3D Filament):** Quan sát HUD hiển thị `Active Backend: Hexagon NPU (HTP)`, `Vision ms` & `Depth ms`. Dùng chuột vuốt trên màn hình trình duyệt QDC để xoay mô hình 3D Điện Kính Thiên.
2. **15s – 30s (Timeline & Bilingual Voice + VI/EN):** Kéo `TimelineSlider` qua 4 mốc `1880 → 1925 → 1975 → Hiện tại`, chạm công tắc `VI / EN` ở góc trên phải để kiểm chứng đổi ngôn ngữ tức thì.
3. **30s – 45s (Thermal Adaptation & Depth Occlusion):** Bật công tắc **Depth Occlusion Preview** trong HUD; kéo thanh **Simulate Temp (32°C - 46°C)** qua 39°C (`WARM`, `_med.glb`, 30 fps, Depth 3 fps) và 44°C (`HOT`, kích hoạt `SnapshotARMode`, `_low.glb`, Depth 0 fps).
4. **45s – 60s (Offline Geo-RAG & INTERACT 15-20 FPS):** Mở **Radar Ăn-Chơi** xem Top 3–5 quán xác thực (< 15 ms trên CPU), sau đó chạm **Micro Hỏi đáp** để chứng minh app chuyển sang `INTERACT` và hạ AR xuống `15–20 fps`.

---

## 5. Thư mục bằng chứng xuất ra sau khi chạy xong

Toàn bộ bằng chứng được kéo tự động về máy trước khi phiên QDC reset tại:
```text
outputs\qdc_evidence_<yyyyMMdd_HHmmss>\
├── qdc_demo.mp4         # Video quay trực tiếp màn hình thiết bị Snapdragon thật
├── qdc_report.json      # Dữ liệu telemetry từng giây (1 Hz) xuất bởi QdcTelemetryExporter
├── qdc_logcat.txt       # Log lọc các tag QVIC_METRIC, OnnxQnnSessionManager, QNN, AndroidRuntime:E
├── device_info.txt      # Thông tin phần cứng thật (ro.soc.model, ro.board.platform, Android version)
└── qdc_summary.md       # Bảng tóm tắt NPU HTP, Vision ms, Depth ms, Geo-RAG ms, Peak RAM MB cho hồ sơ QVIC
```

---

## 6. Xử lý sự cố thường gặp

- **`adb` không được nhận diện:** Thêm `...\Android\Sdk\platform-tools` vào biến môi trường `PATH` của Windows.
- **Không thấy thiết bị ở Bước 2:** Kiểm tra cửa sổ SSH tunnel QDC còn mở không và xác nhận đúng tham số `-AdbPort`.
- **Lỗi `ExecutionPolicy` trên Windows PowerShell:** Chạy `Set-ExecutionPolicy -Scope Process -ExecutionPolicy Bypass` trước khi gọi script.
- **`Active Backend` hiện `CPU Fallback`:** Kiểm tra file `qdc_logcat.txt` ở tag `OnnxQnnSessionManager` và `QNN` để xác nhận thiết bị QDC chọn đúng dòng Snapdragon có Hexagon HTP DSP và APK được build với `useLegacyPackaging = true`.
