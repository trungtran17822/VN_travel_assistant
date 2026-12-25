# SmartHeritageKit — Qualcomm AI Hub Deployment & Profiling (`tools/qai_hub_deploy`)

Bộ công cụ tự động hóa quy trình **Lượng tử hóa INT8 → Biên dịch cho Hexagon NPU → Profiling trên thiết bị Snapdragon thật → Kiểm chứng suy luận (Inference Sanity Check) → Xuất model thẳng vào Android Assets** phục vụ dự án **SmartHeritageKit (100% Offline)** và hồ sơ kỹ thuật **QVIC**.

---

## 1. Cài đặt môi trường

Khuyến nghị dùng **Python 3.10 – 3.12** (để tương thích tốt nhất với `qai-hub-models` và PyTorch):

```bash
cd tools/qai_hub_deploy
python -m venv .venv

# Windows (PowerShell)
.\.venv\Scripts\Activate.ps1
# macOS / Linux
source .venv/bin/activate

pip install --upgrade pip
pip install -r requirements.txt
```

## 2. Xác thực Qualcomm AI Hub API Token

1. Đăng nhập [https://app.aihub.qualcomm.com](https://app.aihub.qualcomm.com) → **Account** → **Settings** → sao chép **API Token**.
2. Cấu hình CLI:
   ```bash
   qai-hub configure --api_token <YOUR_API_TOKEN>
   ```
   *(Hoặc gán biến môi trường `QAI_HUB_API_TOKEN=<YOUR_API_TOKEN>`.)*

## 3. Bước 1 — Kiểm tra Token & Lọc thiết bị Snapdragon

```bash
python tools/qai_hub_deploy/01_check_devices.py
```

Script sẽ:
- Kiểm tra `qai-hub` CLI đã xác thực API token hay chưa.
- In ra bảng các thiết bị Snapdragon đang online trên Qualcomm AI Hub, lọc riêng:
  - Dòng Flagship **Snapdragon 8 Gen 3 / Snapdragon 8 Elite** (ví dụ: *Samsung Galaxy S24*, *Galaxy S25*, *Snapdragon 8 Elite QRD*).
  - Thiết bị **Snapdragon tầm trung** (dòng Snapdragon 7 / 6 / 8s) để đối chiếu hiệu năng.
- Lưu danh sách JSON vào `tools/qai_hub_deploy/outputs/available_snapdragon_devices.json`.

## 4. Bước 2 — Lượng tử hóa INT8, Biên dịch, Profile & Xuất Model

```bash
# Chạy mặc định với FastViT-T8 (224x224 INT8) + Depth-Anything-V2-Small (INT8), runtime ONNX QNN HTP
python tools/qai_hub_deploy/02_compile_profile_export.py \
  --device "Samsung Galaxy S24 (Family)" \
  --runtime onnx \
  --vision-model fastvit_t8
```

Tùy chọn bổ sung:
- `--vision-model mobilenet_v3_large`: đổi backbone Vision sang MobileNetV3-Large (224×224 INT8).
- `--runtime qnn_dlc`: xuất định dạng `qnn_dlc` thay vì `onnx` (ONNX Runtime QNN HTP EP).
- `--sample-image path/to/monument.jpg`: dùng ảnh chụp thực tế tại Hoàng Thành Thăng Long / Hồ Hoàn Kiếm cho bước calibration & inference kiểm chứng (mặc định dùng `app/src/main/assets/qdc_samples/dien_kinh_thien.png`).

## 5. Đầu ra tự động

Sau khi chạy xong `02_compile_profile_export.py`, các tệp sau sẽ được tạo trực tiếp:

1. **Android Assets** (không nén trong APK nhờ `noCompress` trong `app/build.gradle.kts`):
   - `app/src/main/assets/models/vision_landmark_int8.onnx`
   - `app/src/main/assets/models/depth_small_int8.onnx`
2. **Báo cáo QVIC có link trực tiếp từng Job trên `aihub.qualcomm.com`**:
   - `tools/qai_hub_deploy/outputs/ai_hub_profile_summary.md`
   - `tools/qai_hub_deploy/outputs/ai_hub_profile_summary.json`

Mỗi mô hình đều có đủ bằng chứng **4 Job thật** trên thiết bị Snapdragon:
- `Quantize Job` (INT8 W8A8)
- `Compile Job` (`onnx` / `qnn_dlc`)
- `Profile Job` (Độ trễ trung bình ms, % lớp chạy trên NPU vs CPU/GPU fallback, Peak RAM MB)
- `Inference Job` (xác nhận đầu ra hợp lệ: 0 NaN, 0 Inf)
