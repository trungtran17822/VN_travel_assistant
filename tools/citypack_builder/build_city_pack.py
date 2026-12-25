#!/usr/bin/env python3
"""
SmartHeritageKit - Offline City Pack Builder (city_pack_hanoi_v1)
=================================================================
Generates a 100% offline Hanoi heritage & verified merchant pack:
  - knowledge.db       : SQLite DB (3 pilot monuments x 4 eras bilingual VI/EN,
                         12 Verified Local Merchants within 300m-800m, offline Q&A seeds)
  - vision_index.bin   : Binary visual descriptors for offline landmark recognition
  - geo_vectors.bin    : L2-normalized 64-dim float32 semantic vectors for <15ms CPU Geo-RAG
  - models_3d/*.glb    : Valid binary glTF 2.0 architectural LOD models (_high, _med, _low)
  - manifest.json      : Integrity checksums, pack metadata & size verification (<150 MB)

Copies outputs directly into:
  - app/src/main/assets/city_pack_hanoi_v1/
  - app/src/main/assets/qdc_samples/ (fallback sample frames for Qualcomm Device Cloud)
"""

from __future__ import annotations

import hashlib
import json
import math
import shutil
import sqlite3
import struct
import zlib
from pathlib import Path
from typing import Dict, List, Sequence, Tuple

MAX_PACK_SIZE_BYTES = 150 * 1024 * 1024  # 150 MB hard budget
VECTOR_DIM = 64
PACK_ID = "city_pack_hanoi_v1"
PACK_VERSION = "1.0.0"

# ==============================================================================
# 1. Deterministic Bilingual Semantic Encoder (Mirrored verbatim in Kotlin Geo-RAG)
# ==============================================================================
CONCEPT_GROUPS: List[Tuple[int, Sequence[str]]] = [
    (0, ("pho", "phở", "noodle", "beef", "bò", "gà", "chicken", "broth", "súp")),
    (1, ("bun", "bún", "cha", "chả", "grilled", "pork", "thịt nướng", "nem")),
    (2, ("coffee", "cafe", "cà phê", "ca phe", "trứng", "egg", "cacao", "espresso", "trà", "tea")),
    (3, ("banh", "bánh", "cuốn", "cuon", "mì", "mi", "xôi", "xoi", "sticky rice", "breakfast", "sáng")),
    (4, ("chả cá", "cha ca", "fish", "cá", "lẩu", "hotpot", "dinner", "tối", "cơm", "rice")),
    (5, ("dessert", "chè", "che", "kem", "ice cream", "sweet", "ngọt", "tráng miệng")),
    (6, ("quiet", "yên tĩnh", "yen tinh", "view", "hồ", "lake", "balcony", "ban công", "chill", "lịch sử", "heritage")),
    (7, ("cheap", "rẻ", "budget", "bình dân", "street", "vỉa hè", "nhanh", "quick", "local")),
    (8, ("family", "gia đình", "nhóm", "group", "spacious", "rộng", "ngồi lâu", "aircon", "máy lạnh")),
    (9, ("craft", "thủ công", "art", "nghệ thuật", "sách", "book", "văn hóa", "culture", "walk", "chơi", "experience")),
    (10, ("hoàng thành", "hoang thanh", "kính thiên", "kinh thien", "ba đình", "citadel", "điện biên")),
    (11, ("hoàn kiếm", "hoan kiem", "hồ gươm", "ho guom", "phố cổ", "old quarter", "bờ hồ", "tháp rùa")),
]


def _fnv1a_32(text: str) -> int:
    h = 0x811C9DC5
    for b in text.encode("utf-8"):
        h ^= b
        h = (h * 0x01000193) & 0xFFFFFFFF
    return h


def encode_semantic_vector(text: str, dim: int = VECTOR_DIM) -> List[float]:
    """Deterministic 64-dim L2-normalized semantic vector matching OfflineGeoRagEngine.kt."""
    vec = [0.0] * dim
    normalized = text.lower().strip()

    # Concept channels (dims 0..11, strong semantic weight)
    for idx, keywords in CONCEPT_GROUPS:
        for kw in keywords:
            if kw in normalized:
                vec[idx] += 2.2

    # Token & character-trigram hashing into dims 12..63
    raw_tokens = [t for t in normalized.replace(",", " ").replace(".", " ").replace("/", " ").replace("-", " ").split() if t]
    for tok in raw_tokens:
        bucket = 12 + (_fnv1a_32(tok) % (dim - 12))
        sign = 1.0 if ((_fnv1a_32(tok + "#") & 1) == 0) else -1.0
        vec[bucket] += sign * 1.0
        if len(tok) >= 3:
            for i in range(len(tok) - 2):
                tri = tok[i : i + 3]
                tb = 12 + (_fnv1a_32(tri) % (dim - 12))
                vec[tb] += 0.35

    norm = math.sqrt(sum(v * v for v in vec))
    if norm < 1e-8:
        vec[0] = 1.0
        return vec
    return [v / norm for v in vec]


# ==============================================================================
# 2. Hanoi Pilot Seed Data: 3 Monuments (x4 Timeline Eras) + 12 Verified Merchants
# ==============================================================================
MONUMENTS = [
    {
        "id": "kinh_thien",
        "code": "dien_kinh_thien",
        "name_vi": "Nền Điện Kính Thiên – Hoàng Thành Thăng Long",
        "name_en": "Kinh Thien Palace Foundation – Thang Long Imperial Citadel",
        "short_name_vi": "Điện Kính Thiên",
        "short_name_en": "Kinh Thien Palace",
        "is_demolished": 1,
        "latitude": 21.0352,
        "longitude": 105.8403,
        "model_prefix": "kinh_thien",
        "default_heading_deg": 180.0,
        "distance_hint_m": 18.0,
        "summary_vi": "Trung tâm quyền lực tối cao của vương triều Lê sơ (1428), nơi thiết triều và tiếp sứ giả. Chính điện bị phá hủy năm 1886, hiện còn nền đá và đôi rồng đá chạm khắc tuyệt mỹ thế kỷ XV.",
        "summary_en": "Supreme ceremonial heart of the Early Le Dynasty (1428), hosting imperial courts and envoys. The main hall was demolished in 1886; today the stone foundation and 15th-century carved stone dragons remain.",
        "timelines": [
            {
                "era_code": "1880",
                "year_label_vi": "1880",
                "year_label_en": "1880",
                "title_vi": "Chính điện Hoàng cung cuối triều Nguyễn",
                "title_en": "Imperial Hall in Late Nguyen Dynasty",
                "description_vi": "Tòa Điện Kính Thiên (khi đó gọi là Điện Long Thiên) vẫn đứng sừng sững với bộ mái ngói lưu ly hai tầng, hệ cột lim sơn son thếp vàng và bậc thềm rồng đá uy nghi giữa trục thần đạo.",
                "description_en": "Kinh Thien Palace (then Long Thien Hall) still stood intact with double-tiered glazed tile roofs, lacquered ironwood pillars, and imperial stone dragon balustrades along the sacred axis.",
                "photo_asset_key": "kinh_thien_1880",
                "model_scale": 1.0,
                "accent_hex": "#C89D54",
            },
            {
                "era_code": "1925",
                "year_label_vi": "1925",
                "year_label_en": "1925",
                "title_vi": "Tòa nhà Cục Pháo binh Pháp trên nền điện cũ",
                "title_en": "French Artillery Command atop the Palace Plinth",
                "description_vi": "Sau khi chính điện cổ bị phá dỡ năm 1886, chính quyền thuộc địa Pháp xây dựng tòa nhà kiến trúc thuộc địa trên chính nền móng cũ; đôi rồng đá triều Lê vẫn lặng lẽ trấn giữ phía trước.",
                "description_en": "Following the 1886 demolition of the wooden hall, French colonial authorities erected an artillery headquarters on the royal plinth while the Le-era stone dragons remained guarding the steps.",
                "photo_asset_key": "kinh_thien_1925",
                "model_scale": 0.94,
                "accent_hex": "#A88B68",
            },
            {
                "era_code": "1975",
                "year_label_vi": "1975",
                "year_label_en": "1975",
                "title_vi": "Khu vực Nhà D67 & Bộ Tổng tham mưu lịch sử",
                "title_en": "Historic D67 Bunker & Command Complex",
                "description_vi": "Ngay sau thềm Điện Kính Thiên là Nhà và Hầm D67 – nơi diễn ra những quyết sách lịch sử thống nhất đất nước mùa Xuân 1975, nối tiếp mạch di sản nghìn năm.",
                "description_en": "Directly behind the Kinh Thien steps stood House & Bunker D67, the strategic command center for the 1975 reunification campaign, continuing a millennium of national history.",
                "photo_asset_key": "kinh_thien_1975",
                "model_scale": 0.92,
                "accent_hex": "#6E8B74",
            },
            {
                "era_code": "PRESENT",
                "year_label_vi": "Hiện tại",
                "year_label_en": "Present",
                "title_vi": "Di sản Thế giới UNESCO & Phục dựng AR 3D",
                "title_en": "UNESCO World Heritage Site & 3D AR Reconstruction",
                "description_vi": "Khu di tích đang được khảo cổ mở rộng để nghiên cứu phục dựng chính điện. TimeLens AR tái hiện tức thời khung kiến trúc Điện Kính Thiên tỷ lệ thực ngay trên nền rồng đá.",
                "description_en": "Ongoing excavations prepare for faithful heritage conservation. TimeLens AR instantaneously reconstructs the vanished palace timber frame at true scale above the stone dragon foundation.",
                "photo_asset_key": "kinh_thien_present",
                "model_scale": 1.0,
                "accent_hex": "#2E8B6E",
            },
        ],
    },
    {
        "id": "thap_rua",
        "code": "thap_rua",
        "name_vi": "Tháp Rùa – Hồ Hoàn Kiếm",
        "name_en": "Turtle Tower – Hoan Kiem Lake",
        "short_name_vi": "Tháp Rùa",
        "short_name_en": "Turtle Tower",
        "is_demolished": 0,
        "latitude": 21.0278,
        "longitude": 105.8523,
        "model_prefix": "",
        "default_heading_deg": 90.0,
        "distance_hint_m": 65.0,
        "summary_vi": "Biểu tượng văn hóa bất diệt giữa lòng Hồ Gươm, xây dựng năm 1886 với kiến trúc giao thoa mái cong truyền thống và cửa vòm Gothic. Công trình vẫn hiện hữu nguyên vẹn.",
        "summary_en": "Iconic cultural emblem on Jade Islet in Hoan Kiem Lake, built in 1886 blending traditional curved eaves with Gothic arches. The monument stands intact today.",
        "timelines": [
            {
                "era_code": "1880",
                "year_label_vi": "1880",
                "year_label_en": "1880",
                "title_vi": "Gò Rùa hoang sơ trước khi xây tháp (1880–1884)",
                "title_en": "Natural Turtle Islet Prior to Tower Construction",
                "description_vi": "Trước năm 1886, gò nổi giữa hồ chỉ có nền điếu đài cũ thời Lê và bóng cây xanh rợp mặt nước tĩnh lặng, xung quanh là đường đất rợp bóng cổ thụ.",
                "description_en": "Before 1886, the small lake islet held only remnants of a Le-dynasty royal fishing pavilion shaded by banyans above tranquil waters and unpaved lakeside paths.",
                "photo_asset_key": "thap_rua_1880",
                "model_scale": 1.0,
                "accent_hex": "#B59A6B",
            },
            {
                "era_code": "1925",
                "year_label_vi": "1925",
                "year_label_en": "1925",
                "title_vi": "Tháp Rùa thời Đông Dương & bản sao Tượng Nữ thần Tự do",
                "title_en": "Indochina Era Tower & Miniature Liberty Statue",
                "description_vi": "Từ 1891 đến 1896 từng đặt phiên bản thu nhỏ Tượng Nữ thần Tự do trên đỉnh tháp; tới thập niên 1920 tháp mang dáng vẻ cổ kính bên tuyến tàu điện leng keng quanh bờ hồ.",
                "description_en": "After briefly bearing a miniature Statue of Liberty in the 1890s, by 1925 the moss-patinated tower watched over Hanoi's clanging electric trams circling the manicured lakefront.",
                "photo_asset_key": "thap_rua_1925",
                "model_scale": 1.0,
                "accent_hex": "#9B8666",
            },
            {
                "era_code": "1975",
                "year_label_vi": "1975",
                "year_label_en": "1975",
                "title_vi": "Tháp Rùa ngày hòa bình & mùa thu Hà Nội",
                "title_en": "Peaceful Autumn & Post-1975 Reunion",
                "description_vi": "Mùa thu 1975, người dân thủ đô tụ hội bên bờ hồ rợp cờ hoa, bóng Tháp Rùa in nghiêng giữa mặt nước xanh biếc trong ký ức ảnh đen trắng kinh điển.",
                "description_en": "In 1975, Hanoians gathered along the lakeside in celebration; the weathered silhouette of Turtle Tower reflected over emerald waters in timeless monochrome photography.",
                "photo_asset_key": "thap_rua_1975",
                "model_scale": 1.0,
                "accent_hex": "#7D8C85",
            },
            {
                "era_code": "PRESENT",
                "year_label_vi": "Hiện tại",
                "year_label_en": "Present",
                "title_vi": "Phố đi bộ Hồ Gươm & đối chiếu ảnh tư liệu",
                "title_en": "Hoan Kiem Walking Zone & Archival Overlay",
                "description_vi": "Kéo thanh độ mờ (Opacity) để so sánh trực tiếp đường nét Tháp Rùa hiện tại với ảnh tư liệu gốc qua 4 thời kỳ lịch sử.",
                "description_en": "Slide the opacity control to directly compare today's Turtle Tower silhouette against authentic historical photographs across four eras.",
                "photo_asset_key": "thap_rua_present",
                "model_scale": 1.0,
                "accent_hex": "#2E8B6E",
            },
        ],
    },
    {
        "id": "bo_dong_ho_guom",
        "code": "bo_dong_ho_guom",
        "name_vi": "Không gian bờ Đông Hồ Gươm xưa",
        "name_en": "Historic East Bank of Hoan Kiem Lake",
        "short_name_vi": "Bờ Đông Hồ Gươm xưa",
        "short_name_en": "Historic East Bank",
        "is_demolished": 1,
        "latitude": 21.0289,
        "longitude": 105.8541,
        "model_prefix": "bo_dong",
        "default_heading_deg": 270.0,
        "distance_hint_m": 22.0,
        "summary_vi": "Xưa là quần thể Chùa Báo Ân (Chùa Liên Trì) đồ sộ với 180 gian kiến trúc gỗ và Tháp Hòa Phong. Quần thể chùa bị phá bỏ giai đoạn 1888–1892 để xây Bưu điện Hà Nội, nay chỉ còn Tháp Hòa Phong.",
        "summary_en": "Formerly home to the grand 180-bay Bao An (Lotus Pond) Pagoda complex. Demolished between 1888 and 1892 for the Central Post Office, leaving only Hoa Phong Stupa standing today.",
        "timelines": [
            {
                "era_code": "1880",
                "year_label_vi": "1880",
                "year_label_en": "1880",
                "title_vi": "Quần thể Chùa Báo Ân 180 gian uy nghi",
                "title_en": "Grand 180-Bay Bao An Pagoda Complex",
                "description_vi": "Chùa Báo Ân do Tổng đốc Nguyễn Đăng Giai xây dựng (1842) với hồ sen bao quanh, tam quan mái đao cong vút và Tháp Hòa Phong soi bóng sát mép nước bờ Đông.",
                "description_en": "Built in 1842 by Governor Nguyen Dang Giai, Bao An Pagoda featured lotus moats, triple arched timber gates, and Hoa Phong Stupa reflected along the eastern shore.",
                "photo_asset_key": "bo_dong_1880",
                "model_scale": 1.0,
                "accent_hex": "#C89D54",
            },
            {
                "era_code": "1925",
                "year_label_vi": "1925",
                "year_label_en": "1925",
                "title_vi": "Đại lộ Francis Garnier & Bưu điện Đông Dương",
                "title_en": "Rue Francis Garnier & Indochina Post Office",
                "description_vi": "Chùa cổ nhường chỗ cho quần thể hành chính Pháp dọc phố Đinh Tiên Hoàng; tuyến tàu điện bờ Đông chạy ngang Tháp Hòa Phong cô lẻ giữa vườn hoa.",
                "description_en": "The vanished temple gave way to colonial civic boulevards along Dinh Tien Hoang Street, with streetcars gliding past solitary Hoa Phong Stupa.",
                "photo_asset_key": "bo_dong_1925",
                "model_scale": 0.95,
                "accent_hex": "#9E8464",
            },
            {
                "era_code": "1975",
                "year_label_vi": "1975",
                "year_label_en": "1975",
                "title_vi": "Tòa nhà Bưu điện Hà Nội mới & Đồng hồ 4 mặt",
                "title_en": "Hanoi Post Office & Iconic Four-Faced Clock",
                "description_vi": "Tòa Bưu điện Hà Nội hoàn thiện với tháp đồng hồ vang tiếng chuông quen thuộc, trở thành điểm hẹn văn hóa biểu tượng của người Tràng An.",
                "description_en": "The modern Hanoi Post Office with its four-faced chiming clock tower became the unmistakable civic landmark and meeting point of Hanoi.",
                "photo_asset_key": "bo_dong_1975",
                "model_scale": 0.96,
                "accent_hex": "#6E8B74",
            },
            {
                "era_code": "PRESENT",
                "year_label_vi": "Hiện tại",
                "year_label_en": "Present",
                "title_vi": "Không gian văn hóa mở & Phục dựng Chùa Báo Ân AR",
                "title_en": "Open Cultural Promenade & Bao An AR Revival",
                "description_vi": "Không gian bờ Đông đang được quy hoạch thành quảng trường văn hóa công cộng; TimeLens AR dựng lại khối Tam Quan Chùa Báo Ân xưa bằng Vulkan 3D ngay cạnh Tháp Hòa Phong.",
                "description_en": "Reimagined as a public cultural promenade, TimeLens AR restores the historic Bao An Pagoda triple gate in real-time Vulkan 3D beside Hoa Phong Stupa.",
                "photo_asset_key": "bo_dong_present",
                "model_scale": 1.0,
                "accent_hex": "#2E8B6E",
            },
        ],
    },
]

MERCHANTS = [
    # --- Near Hoang Thanh Thang Long (21.0352, 105.8403) - 300m to 800m ---
    {
        "id": "m_pho_khoi_hoi",
        "name": "Phở Khôi Hói – Hàng Vải",
        "category": "FOOD",
        "signature_dish_vi": "Phở bò lõi rùa giòn nước trong truyền thống",
        "signature_dish_en": "Heirloom clear-broth beef shank (loi rua) pho",
        "price_range_vnd": "55.000 – 85.000 VND",
        "open_minute": 6 * 60,
        "close_minute": 21 * 60 + 30,
        "opening_hours_label": "06:00 – 21:30",
        "off_peak_vi": "09:15 – 11:00 & 14:00 – 16:30",
        "off_peak_en": "09:15 – 11:00 & 14:00 – 16:30",
        "anti_seeding_score": 0.96,
        "helpful_warning_vi": "Lõi rùa thường hết sớm trước 10h sáng; gọi trực tiếp tại quầy và giữ xe phía đối diện.",
        "helpful_warning_en": "Signature beef shank sells out before 10:00 AM; order directly at the front counter.",
        "latitude": 21.0356,
        "longitude": 105.8468,
        "address": "50C Hàng Vải, Hoàn Kiếm",
        "tags": "pho bo beef noodle breakfast local authentic hoang thanh",
        "near_monument_id": "kinh_thien",
    },
    {
        "id": "m_cafe_nhi_dien_bien",
        "name": "Cà Phê Lâu Năm – Điện Biên Phủ",
        "category": "COFFEE",
        "signature_dish_vi": "Cà phê nâu đá rang mộc & hạt hướng dương",
        "signature_dish_en": "Traditional dark-roast iced brown coffee under old trees",
        "price_range_vnd": "30.000 – 50.000 VND",
        "open_minute": 6 * 60 + 30,
        "close_minute": 22 * 60,
        "opening_hours_label": "06:30 – 22:00",
        "off_peak_vi": "10:00 – 12:00 & 15:00 – 17:00",
        "off_peak_en": "10:00 – 12:00 & 15:00 – 17:00",
        "anti_seeding_score": 0.93,
        "helpful_warning_vi": "Cà phê pha phin rất đậm, nên dặn ít đường hoặc thêm đá nếu không quen uống đặc.",
        "helpful_warning_en": "Very strong phin-brewed robusta; ask for extra ice or lighter condensed milk if preferred.",
        "latitude": 21.0324,
        "longitude": 105.8415,
        "address": "28 Điện Biên Phủ, Ba Đình",
        "tags": "coffee ca phe quiet yen tinh heritage view hoang thanh ba dinh cheap",
        "near_monument_id": "kinh_thien",
    },
    {
        "id": "m_bun_cha_cua_dong",
        "name": "Bún Chả Cửa Đông Gia Truyền",
        "category": "FOOD",
        "signature_dish_vi": "Bún chả nướng than hoa & nem cua bể giòn",
        "signature_dish_en": "Charcoal-grilled pork bun cha & crispy crab spring rolls",
        "price_range_vnd": "50.000 – 75.000 VND",
        "open_minute": 10 * 60,
        "close_minute": 20 * 60 + 30,
        "opening_hours_label": "10:00 – 20:30",
        "off_peak_vi": "10:15 – 11:20 & 13:45 – 16:30",
        "off_peak_en": "10:15 – 11:20 & 13:45 – 16:30",
        "anti_seeding_score": 0.95,
        "helpful_warning_vi": "Khung 12h–13h cực đông dân văn phòng, nên đi sớm 15 phút để có chỗ ngồi tầng 2 mát.",
        "helpful_warning_en": "Packed with local office lunch crowds 12:00–13:00; arrive early for cooler 2nd-floor seating.",
        "latitude": 21.0346,
        "longitude": 105.8454,
        "address": "41 Cửa Đông, Hoàn Kiếm",
        "tags": "bun cha grilled pork nem lunch family authentic hoang thanh",
        "near_monument_id": "kinh_thien",
    },
    {
        "id": "m_banh_cuon_ba_xuan",
        "name": "Bánh Cuốn Nóng Hòe Nhai – Quán Thánh",
        "category": "FOOD",
        "signature_dish_vi": "Bánh cuốn tráng tay nhân thịt mộc nhĩ chả quế",
        "signature_dish_en": "Hand-steamed rice rolls with wood-ear mushroom & cinnamon pork sausage",
        "price_range_vnd": "35.000 – 55.000 VND",
        "open_minute": 6 * 60,
        "close_minute": 21 * 60,
        "opening_hours_label": "06:00 – 21:00",
        "off_peak_vi": "09:30 – 11:30 & 14:30 – 17:00",
        "off_peak_en": "09:30 – 11:30 & 14:30 – 17:00",
        "anti_seeding_score": 0.92,
        "helpful_warning_vi": "Nên gọi thêm hành phi nhà làm và nước chấm ấm; quán chủ yếu nhận tiền mặt/QR nội địa.",
        "helpful_warning_en": "Ask for extra house-fried shallots; local cash or VietQR preferred (no card terminal).",
        "latitude": 21.0394,
        "longitude": 105.8421,
        "address": "16 Quán Thánh, Ba Đình",
        "tags": "banh cuon breakfast cheap quick local hoang thanh ba dinh",
        "near_monument_id": "kinh_thien",
    },
    {
        "id": "m_tra_chanh_phan_dinh_phung",
        "name": "Tiệm Trà Cổ Thụ – Phan Đình Phùng",
        "category": "EXPERIENCE",
        "signature_dish_vi": "Trà sen Tây Hồ ủ lạnh & bánh cốm Hàng Than",
        "signature_dish_en": "Cold-brew West Lake lotus tea & green sticky rice cake",
        "price_range_vnd": "40.000 – 65.000 VND",
        "open_minute": 8 * 60,
        "close_minute": 22 * 60,
        "opening_hours_label": "08:00 – 22:00",
        "off_peak_vi": "08:30 – 10:30 & 13:30 – 15:30",
        "off_peak_en": "08:30 – 10:30 & 13:30 – 15:30",
        "anti_seeding_score": 0.94,
        "helpful_warning_vi": "Cuối tuần chiều 16h–18h rất đông khách chụp ảnh hàng sấu; buổi sáng nắng xuyên lá đẹp nhất.",
        "helpful_warning_en": "Heavy weekend photo crowds 16:00–18:00 along the dracontomelon trees; morning light is calmest.",
        "latitude": 21.0398,
        "longitude": 105.8396,
        "address": "34 Phan Đình Phùng, Ba Đình",
        "tags": "tea tra sen dessert quiet culture heritage walk experience hoang thanh",
        "near_monument_id": "kinh_thien",
    },
    {
        "id": "m_xoi_yen_nguyen_huu_huan",
        "name": "Xôi Xéo Góc Phố – Lý Nam Đế",
        "category": "FOOD",
        "signature_dish_vi": "Xôi xéo đỗ xanh mỡ hành thịt kho trứng",
        "signature_dish_en": "Turmeric sticky rice with mung bean paste & braised pork",
        "price_range_vnd": "30.000 – 50.000 VND",
        "open_minute": 6 * 60,
        "close_minute": 22 * 60 + 30,
        "opening_hours_label": "06:00 – 22:30",
        "off_peak_vi": "09:30 – 11:30 & 14:30 – 17:30",
        "off_peak_en": "09:30 – 11:30 & 14:30 – 17:30",
        "anti_seeding_score": 0.91,
        "helpful_warning_vi": "Một suất đầy đủ khá no, có thể dặn ít xôi nếu định đi thử nhiều món phố cổ.",
        "helpful_warning_en": "Portions are generous; request a smaller rice base if you are doing a multi-stop food walk.",
        "latitude": 21.0342,
        "longitude": 105.8442,
        "address": "22 Lý Nam Đế, Hoàn Kiếm",
        "tags": "xoi sticky rice cheap quick breakfast dinner local hoang thanh",
        "near_monument_id": "kinh_thien",
    },
    # --- Near Thap Rua & East Bank Hoan Kiem (21.0278-21.0289, 105.8523-105.8541) ---
    {
        "id": "m_cafe_dinh",
        "name": "Cà Phê Đinh – Gác 2 Bờ Hồ",
        "category": "COFFEE",
        "signature_dish_vi": "Cà phê trứng đánh tay công thức gia truyền 1946",
        "signature_dish_en": "Hand-whipped heritage egg coffee overlooking Hoan Kiem Lake",
        "price_range_vnd": "30.000 – 45.000 VND",
        "open_minute": 7 * 60,
        "close_minute": 22 * 60,
        "opening_hours_label": "07:00 – 22:00",
        "off_peak_vi": "07:30 – 09:00 & 13:30 – 15:00",
        "off_peak_en": "07:30 – 09:00 & 13:30 – 15:00",
        "anti_seeding_score": 0.98,
        "helpful_warning_vi": "Lối vào đi qua cửa hàng túi xách tầng 1 rồi leo cầu thang cổ nhỏ; ban công chỉ đủ 4–5 người.",
        "helpful_warning_en": "Enter through the ground-floor bag shop and climb the narrow French-era stairs; balcony seats only 4–5.",
        "latitude": 21.0310,
        "longitude": 105.8529,
        "address": "13 Đinh Tiên Hoàng, Hoàn Kiếm",
        "tags": "coffee egg ca phe trung lake view heritage hoan kiem ho guom cheap",
        "near_monument_id": "thap_rua",
    },
    {
        "id": "m_pho_gia_truyen_bat_dan",
        "name": "Phở Gia Truyền 49 Bát Đàn",
        "category": "FOOD",
        "signature_dish_vi": "Phở tái nạm nước hầm xương ống nguyên bản",
        "signature_dish_en": "Classic slow-simmered marrow-bone rare & brisket beef pho",
        "price_range_vnd": "55.000 – 70.000 VND",
        "open_minute": 6 * 60,
        "close_minute": 20 * 60 + 30,
        "opening_hours_label": "06:00 – 10:00 & 18:00 – 20:30",
        "off_peak_vi": "06:15 – 07:00 & 18:00 – 18:30",
        "off_peak_en": "06:15 – 07:00 & 18:00 – 18:30",
        "anti_seeding_score": 0.97,
        "helpful_warning_vi": "Quán tự xếp hàng trả tiền trước và tự bưng bát; tuyệt đối không có chi nhánh hay cò mồi mời bên ngoài.",
        "helpful_warning_en": "Strict self-service queue & pay upfront; ignore street touts claiming a 'sister branch' nearby.",
        "latitude": 21.0334,
        "longitude": 105.8473,
        "address": "49 Bát Đàn, Hoàn Kiếm",
        "tags": "pho beef noodle authentic breakfast dinner hoan kiem old quarter",
        "near_monument_id": "thap_rua",
    },
    {
        "id": "m_kem_trang_tien",
        "name": "Kem Tràng Tiền Nguyên Bản 1958",
        "category": "EXPERIENCE",
        "signature_dish_vi": "Kem cốm sữa dừa & kem ốc quế vani Hà Nội xưa",
        "signature_dish_en": "Iconic 1958 young-rice popsicle & fresh vanilla waffle cone",
        "price_range_vnd": "15.000 – 30.000 VND",
        "open_minute": 8 * 60,
        "close_minute": 22 * 60 + 30,
        "opening_hours_label": "08:00 – 22:30",
        "off_peak_vi": "09:00 – 11:30 & 14:00 – 16:00",
        "off_peak_en": "09:00 – 11:30 & 14:00 – 16:00",
        "anti_seeding_score": 0.95,
        "helpful_warning_vi": "Đi thẳng vào sân số 35 Tràng Tiền mua đúng quầy chính hãng, tránh mua hàng rong nhái ngoài vỉa hè.",
        "helpful_warning_en": "Walk straight into courtyard No. 35 Trang Tien for official counters; avoid sidewalk imitations.",
        "latitude": 21.0249,
        "longitude": 105.8551,
        "address": "35 Tràng Tiền, Hoàn Kiếm",
        "tags": "dessert kem ice cream sweet cheap walk experience family hoan kiem bo dong",
        "near_monument_id": "bo_dong_ho_guom",
    },
    {
        "id": "m_bun_thang_cau_go",
        "name": "Bún Thang Bà Đức – Cầu Gỗ",
        "category": "FOOD",
        "signature_dish_vi": "Bún thang 20 nguyên liệu hương tinh dầu cà cuống",
        "signature_dish_en": "Delicate 20-ingredient Hanoi chicken, silk egg & shrimp-broth bun thang",
        "price_range_vnd": "50.000 – 75.000 VND",
        "open_minute": 17 * 60,
        "close_minute": 22 * 60 + 30,
        "opening_hours_label": "17:00 – 22:30",
        "off_peak_vi": "17:15 – 18:15 & 21:00 – 22:00",
        "off_peak_en": "17:15 – 18:15 & 21:00 – 22:00",
        "anti_seeding_score": 0.94,
        "helpful_warning_vi": "Quán chỉ mở buổi tối; ai không ăn được mắm tôm nên dặn trước khi chan nước dùng.",
        "helpful_warning_en": "Dinner-only spot; let the cook know upfront if you prefer no fermented shrimp paste.",
        "latitude": 21.0319,
        "longitude": 105.8524,
        "address": "48 Cầu Gỗ, Hoàn Kiếm",
        "tags": "bun noodle chicken dinner authentic local hoan kiem ho guom",
        "near_monument_id": "thap_rua",
    },
    {
        "id": "m_pho_sach_dinh_le",
        "name": "Không Gian Sách Cổ & Cà Phê – Đinh Lễ",
        "category": "EXPERIENCE",
        "signature_dish_vi": "Khám phá sách lịch sử Hà Nội & trà hoa cúc mật ong",
        "signature_dish_en": "Curated Hanoi history bookshops & quiet chrysanthemum tea",
        "price_range_vnd": "35.000 – 65.000 VND",
        "open_minute": 8 * 60 + 30,
        "close_minute": 21 * 60 + 30,
        "opening_hours_label": "08:30 – 21:30",
        "off_peak_vi": "09:00 – 11:30 & 14:00 – 16:00",
        "off_peak_en": "09:00 – 11:30 & 14:00 – 16:00",
        "anti_seeding_score": 0.97,
        "helpful_warning_vi": "Nằm ngay sau Bưu điện Hà Nội và Tháp Hòa Phong (~200m); tránh giờ tan tầm nếu đi xe máy.",
        "helpful_warning_en": "Steps behind Hanoi Post Office & Hoa Phong Stupa (~200m); walkable directly from East Bank.",
        "latitude": 21.0265,
        "longitude": 105.8548,
        "address": "5 Đinh Lễ, Hoàn Kiếm",
        "tags": "book sach culture art quiet yen tinh coffee tea experience walk hoan kiem bo dong",
        "near_monument_id": "bo_dong_ho_guom",
    },
    {
        "id": "m_cha_ca_anh_vu_hang_be",
        "name": "Chả Cá Gia Truyền – Gia Ngư",
        "category": "FOOD",
        "signature_dish_vi": "Chả cá lăng nướng nghệ ăn kèm thì là, lạc rang, mắm tôm",
        "signature_dish_en": "Turmeric-marinated river catfish sizzling with dill, peanuts & vermicelli",
        "price_range_vnd": "140.000 – 195.000 VND",
        "open_minute": 10 * 60 + 30,
        "close_minute": 21 * 60 + 30,
        "opening_hours_label": "10:30 – 21:30",
        "off_peak_vi": "10:45 – 11:45 & 14:00 – 17:00",
        "off_peak_en": "10:45 – 11:45 & 14:00 – 17:00",
        "anti_seeding_score": 0.92,
        "helpful_warning_vi": "Nên đi từ 2 người trở lên để chia suất hợp lý; có máy lạnh tầng 2 phù hợp tránh nóng trưa.",
        "helpful_warning_en": "Best shared by 2+ people; air-conditioned 2nd floor is ideal for midday heat relief.",
        "latitude": 21.0326,
        "longitude": 105.8535,
        "address": "18 Gia Ngư, Hoàn Kiếm",
        "tags": "cha ca fish dinner family group aircon spacious authentic hoan kiem bo dong",
        "near_monument_id": "bo_dong_ho_guom",
    },
]

OFFLINE_FAQS = [
    (
        "kinh_thien",
        "Điện Kính Thiên bị phá hủy vào năm nào và hiện còn gì?",
        "When was Kinh Thien Palace demolished and what survives?",
        "Chính điện gỗ Điện Kính Thiên bị thực dân Pháp phá dỡ năm 1886. Hiện nay vẫn còn nguyên nền điện cao 2,3m cùng 4 bậc thềm rồng đá chạm khắc tuyệt mỹ thời Lê sơ (1467).",
        "The wooden Kinh Thien Hall was demolished by French colonial authorities in 1886. The 2.3m-high stone terrace and four exquisitely carved Early Le Dynasty (1467) stone dragon balustrades survive.",
    ),
    (
        "thap_rua",
        "Tháp Rùa có phong cách kiến trúc gì đặc biệt?",
        "What makes Turtle Tower's architecture unique?",
        "Xây năm 1886 gồm 3 tầng nhỏ dần: hai tầng dưới mang vòm cuốn nhọn ảnh hưởng Gothic Pháp, còn mái đỉnh tầng trên giữ nét mái cong truyền thống Việt Nam.",
        "Built in 1886 across three tapering tiers, it fuses pointed Gothic-inspired arched openings on the lower stories with a traditional Vietnamese curved roof crown.",
    ),
    (
        "bo_dong_ho_guom",
        "Bờ Đông Hồ Gươm xưa từng có công trình nổi tiếng nào?",
        "What famous monument once stood on the East Bank of Hoan Kiem Lake?",
        "Đó là Chùa Báo Ân (Chùa Liên Trì) xây năm 1842 với 180 gian kiến trúc gỗ tuyệt đẹp và hào sen bao quanh. Hiện chỉ còn lại Tháp Hòa Phong bằng gạch mộc bên bờ hồ.",
        "The grand 180-bay Bao An (Lotus Pond) Pagoda, built in 1842 with lotus moats and timber halls. Today, only the brick Hoa Phong Stupa remains by the water's edge.",
    ),
]


# ==============================================================================
# 3. Valid Procedural Binary glTF 2.0 (.glb) Generator with True LOD Decimation
# ==============================================================================
class MeshBuilder:
    """Builds clean triangulated 3D architectural meshes with flat normals."""

    def __init__(self) -> None:
        self.positions: List[float] = []
        self.normals: List[float] = []
        self.indices: List[int] = []

    def add_quad(
        self,
        p0: Tuple[float, float, float],
        p1: Tuple[float, float, float],
        p2: Tuple[float, float, float],
        p3: Tuple[float, float, float],
    ) -> None:
        ux, uy, uz = p1[0] - p0[0], p1[1] - p0[1], p1[2] - p0[2]
        vx, vy, vz = p2[0] - p0[0], p2[1] - p0[1], p2[2] - p0[2]
        nx = uy * vz - uz * vy
        ny = uz * vx - ux * vz
        nz = ux * vy - uy * vx
        length = math.sqrt(nx * nx + ny * ny + nz * nz) or 1.0
        nx, ny, nz = nx / length, ny / length, nz / length

        base = len(self.positions) // 3
        for p in (p0, p1, p2, p3):
            self.positions.extend(p)
            self.normals.extend((nx, ny, nz))
        self.indices.extend((base, base + 1, base + 2, base, base + 2, base + 3))

    def add_box(self, cx: float, cy: float, cz: float, sx: float, sy: float, sz: float) -> None:
        hx, hy, hz = sx * 0.5, sy * 0.5, sz * 0.5
        x0, x1 = cx - hx, cx + hx
        y0, y1 = cy - hy, cy + hy
        z0, z1 = cz - hz, cz + hz
        # Front (+Z)
        self.add_quad((x0, y0, z1), (x1, y0, z1), (x1, y1, z1), (x0, y1, z1))
        # Back (-Z)
        self.add_quad((x1, y0, z0), (x0, y0, z0), (x0, y1, z0), (x1, y1, z0))
        # Left (-X)
        self.add_quad((x0, y0, z0), (x0, y0, z1), (x0, y1, z1), (x0, y1, z0))
        # Right (+X)
        self.add_quad((x1, y0, z1), (x1, y0, z0), (x1, y1, z0), (x1, y1, z1))
        # Top (+Y)
        self.add_quad((x0, y1, z1), (x1, y1, z1), (x1, y1, z0), (x0, y1, z0))
        # Bottom (-Y)
        self.add_quad((x0, y0, z0), (x1, y0, z0), (x1, y0, z1), (x0, y0, z1))

    def add_cylinder(
        self, cx: float, y_bottom: float, cz: float, radius: float, height: float, segments: int
    ) -> None:
        y_top = y_bottom + height
        for i in range(segments):
            a0 = 2.0 * math.pi * i / segments
            a1 = 2.0 * math.pi * (i + 1) / segments
            x0, z0 = cx + radius * math.cos(a0), cz + radius * math.sin(a0)
            x1, z1 = cx + radius * math.cos(a1), cz + radius * math.sin(a1)
            self.add_quad((x0, y_bottom, z0), (x1, y_bottom, z1), (x1, y_top, z1), (x0, y_top, z0))

    def add_tiered_roof(
        self,
        cx: float,
        y_base: float,
        cz: float,
        w_bottom: float,
        d_bottom: float,
        w_top: float,
        d_top: float,
        height: float,
        subdivisions: int,
    ) -> None:
        """Curved Vietnamese imperial hip-and-gable roof approximation with controllable LOD subdivisions."""
        for s in range(subdivisions):
            t0 = s / subdivisions
            t1 = (s + 1) / subdivisions
            # Slight concave traditional curve
            c0 = t0 * t0 * 0.25 + t0 * 0.75
            c1 = t1 * t1 * 0.25 + t1 * 0.75
            y0 = y_base + height * c0
            y1 = y_base + height * c1
            wb0 = w_bottom + (w_top - w_bottom) * t0
            db0 = d_bottom + (d_top - d_bottom) * t0
            wb1 = w_bottom + (w_top - w_bottom) * t1
            db1 = d_bottom + (d_top - d_bottom) * t1

            hx0, hz0 = wb0 * 0.5, db0 * 0.5
            hx1, hz1 = wb1 * 0.5, db1 * 0.5

            self.add_quad((cx - hx0, y0, cz + hz0), (cx + hx0, y0, cz + hz0), (cx + hx1, y1, cz + hz1), (cx - hx1, y1, cz + hz1))
            self.add_quad((cx + hx0, y0, cz - hz0), (cx - hx0, y0, cz - hz0), (cx - hx1, y1, cz - hz1), (cx + hx1, y1, cz - hz1))
            self.add_quad((cx - hx0, y0, cz - hz0), (cx - hx0, y0, cz + hz0), (cx - hx1, y1, cz + hz1), (cx - hx1, y1, cz - hz1))
            self.add_quad((cx + hx0, y0, cz + hz0), (cx + hx0, y0, cz - hz0), (cx + hx1, y1, cz - hz1), (cx + hx1, y1, cz + hz1))
        # Ridge cap
        self.add_box(cx, y_base + height + 0.08, cz, max(w_top, 0.35), 0.16, max(d_top, 0.25))

    def triangle_count(self) -> int:
        return len(self.indices) // 3


def build_palace_mesh(style: str, lod: str) -> MeshBuilder:
    """
    Creates procedural Vietnamese palace (kinh_thien) or triple-gate pagoda (bo_dong)
    at 3 strictly decreasing polygon counts: high > med > low.
    """
    m = MeshBuilder()

    if lod == "high":
        col_segs, roof_sub, detail_level = 16, 6, 2
    elif lod == "med":
        col_segs, roof_sub, detail_level = 8, 3, 1
    else:  # low
        col_segs, roof_sub, detail_level = 4, 1, 0

    if style == "kinh_thien":
        # 2-tier stone plinth
        m.add_box(0.0, 0.4, 0.0, 12.0, 0.8, 7.6)
        if detail_level >= 1:
            m.add_box(0.0, 0.95, 0.0, 10.8, 0.3, 6.4)
        # Central imperial dragon staircase steps
        step_count = 7 if detail_level == 2 else (4 if detail_level == 1 else 2)
        for i in range(step_count):
            frac = i / max(step_count, 1)
            m.add_box(0.0, 0.12 + frac * 0.9, 3.8 + (1.0 - frac) * 1.4, 2.6, 0.18, 0.32)
        # Dragon balustrades (4 rails)
        for bx in (-1.35, -0.5, 0.5, 1.35):
            m.add_box(bx, 0.65, 4.5, 0.18, 0.55, 1.6)
        # Timber hall columns (6x4 grid on high, 4x2 on med/low)
        x_cols = (-4.5, -2.7, -0.9, 0.9, 2.7, 4.5) if detail_level >= 1 else (-4.2, -1.4, 1.4, 4.2)
        z_cols = (-2.4, -0.8, 0.8, 2.4) if detail_level == 2 else (-2.2, 2.2)
        for cx in x_cols:
            for cz in z_cols:
                m.add_cylinder(cx, 1.1, cz, 0.18, 3.2, col_segs)
        # Inner ceremonial sanctuary wall
        m.add_box(0.0, 2.6, -0.2, 8.2, 3.0, 3.6)
        # Lower + Upper Imperial Tiered Roofs (trùng diêm)
        m.add_tiered_roof(0.0, 4.1, 0.0, 12.2, 7.4, 9.2, 4.8, 1.5, roof_sub)
        m.add_tiered_roof(0.0, 5.7, 0.0, 9.4, 5.0, 4.8, 0.6, 1.8, roof_sub)
        if detail_level == 2:
            # Roof finial ornaments (kìm nóc)
            m.add_box(-2.3, 7.75, 0.0, 0.35, 0.55, 0.35)
            m.add_box(2.3, 7.75, 0.0, 0.35, 0.55, 0.35)
    else:  # bo_dong (Tam Quan Chua Bao An - triple arched gate pavilion)
        m.add_box(0.0, 0.3, 0.0, 10.2, 0.6, 4.2)
        # 4 massive brick/timber gate piers forming 3 portals
        for px in (-4.0, -1.4, 1.4, 4.0):
            m.add_box(px, 2.1, 0.0, 1.0, 3.0, 2.2)
            if detail_level >= 1:
                m.add_cylinder(px, 0.6, 1.2, 0.16, 2.9, col_segs)
                m.add_cylinder(px, 0.6, -1.2, 0.16, 2.9, col_segs)
        # Gate lintel beam & central bell pavilion upper story
        m.add_box(0.0, 3.7, 0.0, 9.8, 0.5, 2.5)
        m.add_tiered_roof(-3.2, 3.95, 0.0, 3.4, 3.4, 1.8, 1.2, 1.1, roof_sub)
        m.add_tiered_roof(3.2, 3.95, 0.0, 3.4, 3.4, 1.8, 1.2, 1.1, roof_sub)
        m.add_box(0.0, 4.75, 0.0, 3.6, 1.8, 2.6)
        m.add_tiered_roof(0.0, 5.65, 0.0, 5.4, 4.2, 2.0, 0.5, 1.7, roof_sub)
        if detail_level == 2:
            m.add_cylinder(0.0, 7.45, 0.0, 0.14, 0.9, col_segs)

    return m


def export_glb(mesh: MeshBuilder, out_path: Path, base_color_rgba: Tuple[float, float, float, float]) -> int:
    """Exports a spec-compliant glTF 2.0 binary (.glb) file loadable by Filament/SceneView."""
    pos_bytes = struct.pack(f"<{len(mesh.positions)}f", *mesh.positions)
    norm_bytes = struct.pack(f"<{len(mesh.normals)}f", *mesh.normals)
    idx_bytes = struct.pack(f"<{len(mesh.indices)}I", *mesh.indices)

    def pad4(b: bytes) -> bytes:
        rem = len(b) % 4
        return b if rem == 0 else b + b"\x00" * (4 - rem)

    pos_offset = 0
    pos_len = len(pos_bytes)
    norm_offset = len(pad4(pos_bytes))
    norm_len = len(norm_bytes)
    idx_offset = norm_offset + len(pad4(norm_bytes))
    idx_len = len(idx_bytes)

    bin_chunk = pad4(pos_bytes) + pad4(norm_bytes) + pad4(idx_bytes)

    xs = mesh.positions[0::3]
    ys = mesh.positions[1::3]
    zs = mesh.positions[2::3]
    v_count = len(mesh.positions) // 3
    i_count = len(mesh.indices)

    gltf_json = {
        "asset": {
            "version": "2.0",
            "generator": "SmartHeritageKit CityPack Builder 1.0",
        },
        "scene": 0,
        "scenes": [{"nodes": [0]}],
        "nodes": [{"mesh": 0, "name": out_path.stem}],
        "materials": [
            {
                "name": "HeritageArchitecturalMaterial",
                "pbrMetallicRoughness": {
                    "baseColorFactor": list(base_color_rgba),
                    "metallicFactor": 0.12,
                    "roughnessFactor": 0.68,
                },
            }
        ],
        "meshes": [
            {
                "name": out_path.stem,
                "primitives": [
                    {
                        "attributes": {"POSITION": 0, "NORMAL": 1},
                        "indices": 2,
                        "material": 0,
                    }
                ],
            }
        ],
        "buffers": [{"byteLength": len(bin_chunk)}],
        "bufferViews": [
            {"buffer": 0, "byteOffset": pos_offset, "byteLength": pos_len, "target": 34962},
            {"buffer": 0, "byteOffset": norm_offset, "byteLength": norm_len, "target": 34962},
            {"buffer": 0, "byteOffset": idx_offset, "byteLength": idx_len, "target": 34963},
        ],
        "accessors": [
            {
                "bufferView": 0,
                "componentType": 5126,
                "count": v_count,
                "type": "VEC3",
                "min": [min(xs), min(ys), min(zs)],
                "max": [max(xs), max(ys), max(zs)],
            },
            {
                "bufferView": 1,
                "componentType": 5126,
                "count": v_count,
                "type": "VEC3",
            },
            {
                "bufferView": 2,
                "componentType": 5125,
                "count": i_count,
                "type": "SCALAR",
            },
        ],
    }

    json_bytes = json.dumps(gltf_json, separators=(",", ":")).encode("utf-8")
    if len(json_bytes) % 4 != 0:
        json_bytes += b" " * (4 - (len(json_bytes) % 4))

    total_length = 12 + 8 + len(json_bytes) + 8 + len(bin_chunk)
    header = struct.pack("<4sII", b"glTF", 2, total_length)
    chunk0 = struct.pack("<I4s", len(json_bytes), b"JSON") + json_bytes
    chunk1 = struct.pack("<I4s", len(bin_chunk), b"BIN\x00") + bin_chunk

    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_bytes(header + chunk0 + chunk1)
    return mesh.triangle_count()


# ==============================================================================
# 4. Minimal Pure-Python PNG Generator for QDC Replay Sample Feeds
# ==============================================================================
def write_sample_png(path: Path, width: int, height: int, palette: Tuple[Tuple[int, int, int], Tuple[int, int, int], Tuple[int, int, int]]) -> None:
    """Generates a clean stylized heritage scene frame (PNG) for QDC offline fallback."""
    sky, mid, ground = palette
    raw_rows = bytearray()
    for y in range(height):
        raw_rows.append(0)  # filter type None
        t = y / max(height - 1, 1)
        for x in range(width):
            nx = (x - width * 0.5) / (width * 0.5)
            # Draw sky gradient, stylized silhouette roof, and foreground plinth
            if t < 0.42:
                r = int(sky[0] * (1.0 - t) + mid[0] * t)
                g = int(sky[1] * (1.0 - t) + mid[1] * t)
                b = int(sky[2] * (1.0 - t) + mid[2] * t)
            elif t < 0.68 and abs(nx) < (0.55 - (0.68 - t) * 1.1):
                r, g, b = mid[0], mid[1], mid[2]
            else:
                r = int(ground[0] * 0.85 + 20 * (1.0 - abs(nx)))
                g = int(ground[1] * 0.85 + 24 * (1.0 - abs(nx)))
                b = int(ground[2] * 0.85 + 18 * (1.0 - abs(nx)))
            raw_rows.extend((max(0, min(255, r)), max(0, min(255, g)), max(0, min(255, b))))

    def chunk(tag: bytes, data: bytes) -> bytes:
        return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF)

    ihdr = struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)
    idat = zlib.compress(bytes(raw_rows), level=6)
    png_bytes = b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", ihdr) + chunk(b"IDAT", idat) + chunk(b"IEND", b"")
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(png_bytes)


# ==============================================================================
# 5. Build SQLite knowledge.db, vision_index.bin, geo_vectors.bin, manifest.json
# ==============================================================================
def build_knowledge_db(db_path: Path) -> None:
    if db_path.exists():
        db_path.unlink()
    conn = sqlite3.connect(str(db_path))
    cur = conn.cursor()

    cur.executescript(
        """
        PRAGMA journal_mode = DELETE;
        PRAGMA synchronous = FULL;

        CREATE TABLE monuments (
            id TEXT PRIMARY KEY,
            code TEXT NOT NULL UNIQUE,
            name_vi TEXT NOT NULL,
            name_en TEXT NOT NULL,
            short_name_vi TEXT NOT NULL,
            short_name_en TEXT NOT NULL,
            is_demolished INTEGER NOT NULL,
            latitude REAL NOT NULL,
            longitude REAL NOT NULL,
            model_prefix TEXT NOT NULL,
            default_heading_deg REAL NOT NULL,
            distance_hint_m REAL NOT NULL,
            summary_vi TEXT NOT NULL,
            summary_en TEXT NOT NULL
        );

        CREATE TABLE timeline_entries (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            monument_id TEXT NOT NULL,
            era_code TEXT NOT NULL,
            year_label_vi TEXT NOT NULL,
            year_label_en TEXT NOT NULL,
            title_vi TEXT NOT NULL,
            title_en TEXT NOT NULL,
            description_vi TEXT NOT NULL,
            description_en TEXT NOT NULL,
            photo_asset_key TEXT NOT NULL,
            model_scale REAL NOT NULL,
            accent_hex TEXT NOT NULL,
            FOREIGN KEY (monument_id) REFERENCES monuments(id)
        );
        CREATE INDEX idx_timeline_monument ON timeline_entries(monument_id, era_code);

        CREATE TABLE merchants (
            id TEXT PRIMARY KEY,
            name TEXT NOT NULL,
            category TEXT NOT NULL,
            signature_dish_vi TEXT NOT NULL,
            signature_dish_en TEXT NOT NULL,
            price_range_vnd TEXT NOT NULL,
            open_minute INTEGER NOT NULL,
            close_minute INTEGER NOT NULL,
            opening_hours_label TEXT NOT NULL,
            off_peak_vi TEXT NOT NULL,
            off_peak_en TEXT NOT NULL,
            anti_seeding_score REAL NOT NULL,
            helpful_warning_vi TEXT NOT NULL,
            helpful_warning_en TEXT NOT NULL,
            latitude REAL NOT NULL,
            longitude REAL NOT NULL,
            address TEXT NOT NULL,
            tags TEXT NOT NULL,
            near_monument_id TEXT NOT NULL
        );
        CREATE INDEX idx_merchants_geo ON merchants(latitude, longitude);
        CREATE INDEX idx_merchants_category ON merchants(category);

        CREATE TABLE offline_faq (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            monument_id TEXT NOT NULL,
            question_vi TEXT NOT NULL,
            question_en TEXT NOT NULL,
            answer_vi TEXT NOT NULL,
            answer_en TEXT NOT NULL
        );
        """
    )

    for m in MONUMENTS:
        cur.execute(
            """
            INSERT INTO monuments VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)
            """,
            (
                m["id"],
                m["code"],
                m["name_vi"],
                m["name_en"],
                m["short_name_vi"],
                m["short_name_en"],
                m["is_demolished"],
                m["latitude"],
                m["longitude"],
                m["model_prefix"],
                m["default_heading_deg"],
                m["distance_hint_m"],
                m["summary_vi"],
                m["summary_en"],
            ),
        )
        for tl in m["timelines"]:
            cur.execute(
                """
                INSERT INTO timeline_entries (
                    monument_id, era_code, year_label_vi, year_label_en,
                    title_vi, title_en, description_vi, description_en,
                    photo_asset_key, model_scale, accent_hex
                ) VALUES (?,?,?,?,?,?,?,?,?,?,?)
                """,
                (
                    m["id"],
                    tl["era_code"],
                    tl["year_label_vi"],
                    tl["year_label_en"],
                    tl["title_vi"],
                    tl["title_en"],
                    tl["description_vi"],
                    tl["description_en"],
                    tl["photo_asset_key"],
                    tl["model_scale"],
                    tl["accent_hex"],
                ),
            )

    for s in MERCHANTS:
        cur.execute(
            """
            INSERT INTO merchants VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
            """,
            (
                s["id"],
                s["name"],
                s["category"],
                s["signature_dish_vi"],
                s["signature_dish_en"],
                s["price_range_vnd"],
                s["open_minute"],
                s["close_minute"],
                s["opening_hours_label"],
                s["off_peak_vi"],
                s["off_peak_en"],
                s["anti_seeding_score"],
                s["helpful_warning_vi"],
                s["helpful_warning_en"],
                s["latitude"],
                s["longitude"],
                s["address"],
                s["tags"],
                s["near_monument_id"],
            ),
        )

    for faq in OFFLINE_FAQS:
        cur.execute(
            "INSERT INTO offline_faq (monument_id, question_vi, question_en, answer_vi, answer_en) VALUES (?,?,?,?,?)",
            faq,
        )

    conn.commit()
    conn.execute("VACUUM")
    conn.close()


def build_vision_index(out_path: Path) -> None:
    """
    Binary format (Little-Endian):
      Header : 4s magic ('SHVI'), uint32 version (1), uint32 count, uint32 dim (64)
      Records: uint16 id_len, utf8 id_bytes, float32[dim] descriptor
    """
    buf = bytearray()
    buf.extend(struct.pack("<4sIII", b"SHVI", 1, len(MONUMENTS), VECTOR_DIM))
    for m in MONUMENTS:
        mid = m["id"].encode("utf-8")
        descriptor = encode_semantic_vector(
            f"{m['id']} {m['name_vi']} {m['name_en']} {m['summary_vi']}", VECTOR_DIM
        )
        buf.extend(struct.pack("<H", len(mid)))
        buf.extend(mid)
        buf.extend(struct.pack(f"<{VECTOR_DIM}f", *descriptor))
    out_path.write_bytes(bytes(buf))


def build_geo_vectors(out_path: Path) -> None:
    """
    Binary format (Little-Endian) for <15ms CPU Cosine Similarity in OfflineGeoRagEngine:
      Header : 4s magic ('SHGV'), uint32 version (1), uint32 count, uint32 dim (64)
      Records: uint16 id_len, utf8 id_bytes, float32[dim] L2-normalized embedding
    """
    buf = bytearray()
    buf.extend(struct.pack("<4sIII", b"SHGV", 1, len(MERCHANTS), VECTOR_DIM))
    for s in MERCHANTS:
        sid = s["id"].encode("utf-8")
        corpus = " ".join(
            [
                s["name"],
                s["category"],
                s["signature_dish_vi"],
                s["signature_dish_en"],
                s["helpful_warning_vi"],
                s["helpful_warning_en"],
                s["tags"],
                s["address"],
            ]
        )
        vec = encode_semantic_vector(corpus, VECTOR_DIM)
        buf.extend(struct.pack("<H", len(sid)))
        buf.extend(sid)
        buf.extend(struct.pack(f"<{VECTOR_DIM}f", *vec))
    out_path.write_bytes(bytes(buf))


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


def build_city_pack(project_root: Path) -> None:
    staging_dir = project_root / "tools" / "citypack_builder" / "dist" / PACK_ID
    if staging_dir.exists():
        shutil.rmtree(staging_dir)
    staging_dir.mkdir(parents=True, exist_ok=True)

    # 1. SQLite knowledge database
    build_knowledge_db(staging_dir / "knowledge.db")

    # 2. Vision & Geo-RAG binary indices
    build_vision_index(staging_dir / "vision_index.bin")
    build_geo_vectors(staging_dir / "geo_vectors.bin")

    # 3. Procedural 3D architectural GLB models (3 LOD levels each)
    models_dir = staging_dir / "models_3d"
    lod_stats: Dict[str, int] = {}
    palace_colors = {
        "kinh_thien": (0.76, 0.56, 0.28, 1.0),  # Imperial sandstone & gilded lacquer
        "bo_dong": (0.58, 0.34, 0.24, 1.0),     # Aged terracotta & ironwood
    }
    for prefix, rgba in palace_colors.items():
        for lod in ("high", "med", "low"):
            mesh = build_palace_mesh(prefix, lod)
            glb_file = models_dir / f"{prefix}_{lod}.glb"
            tris = export_glb(mesh, glb_file, rgba)
            lod_stats[glb_file.name] = tris

    # Verify strict LOD decimation ordering
    for prefix in palace_colors:
        assert (
            lod_stats[f"{prefix}_high.glb"]
            > lod_stats[f"{prefix}_med.glb"]
            > lod_stats[f"{prefix}_low.glb"]
        ), f"LOD triangle decimation failed for {prefix}: {lod_stats}"

    # 4. Manifest with SHA-256 checksums & total size check
    file_entries = []
    total_bytes = 0
    for fpath in sorted(staging_dir.rglob("*")):
        if fpath.is_file():
            rel = fpath.relative_to(staging_dir).as_posix()
            size = fpath.stat().st_size
            total_bytes += size
            file_entries.append(
                {
                    "path": rel,
                    "size_bytes": size,
                    "sha256": sha256_file(fpath),
                }
            )

    manifest = {
        "pack_id": PACK_ID,
        "version": PACK_VERSION,
        "city": "Hanoi",
        "offline_only": True,
        "monument_count": len(MONUMENTS),
        "merchant_count": len(MERCHANTS),
        "vector_dim": VECTOR_DIM,
        "lod_triangles": lod_stats,
        "total_size_bytes": total_bytes,
        "max_budget_bytes": MAX_PACK_SIZE_BYTES,
        "files": file_entries,
    }
    manifest_path = staging_dir / "manifest.json"
    manifest_path.write_text(json.dumps(manifest, indent=2, ensure_ascii=False), encoding="utf-8")
    total_bytes += manifest_path.stat().st_size

    if total_bytes >= MAX_PACK_SIZE_BYTES:
        raise RuntimeError(
            f"City Pack exceeds 150 MB limit: {total_bytes / (1024 * 1024):.2f} MB"
        )

    # 5. Copy directly into app/src/main/assets/city_pack_hanoi_v1/
    android_assets_pack = project_root / "app" / "src" / "main" / "assets" / PACK_ID
    if android_assets_pack.exists():
        shutil.rmtree(android_assets_pack)
    shutil.copytree(staging_dir, android_assets_pack)

    # 6. Generate fallback QDC replay samples in app/src/main/assets/qdc_samples/
    qdc_samples_dir = project_root / "app" / "src" / "main" / "assets" / "qdc_samples"
    write_sample_png(
        qdc_samples_dir / "dien_kinh_thien.png",
        320,
        180,
        ((26, 62, 54), (168, 126, 64), (42, 68, 52)),
    )
    write_sample_png(
        qdc_samples_dir / "thap_rua.png",
        320,
        180,
        ((24, 58, 52), (146, 134, 96), (14, 72, 62)),
    )
    write_sample_png(
        qdc_samples_dir / "bo_dong_ho_guom.png",
        320,
        180,
        ((28, 52, 48), (144, 88, 62), (34, 62, 50)),
    )

    print(f"[SmartHeritageKit] Built {PACK_ID} v{PACK_VERSION}")
    print(f"  Monuments      : {len(MONUMENTS)} (x4 bilingual timeline eras each)")
    print(f"  Merchants      : {len(MERCHANTS)} verified local spots")
    print(f"  LOD Triangles  : {lod_stats}")
    print(f"  Total Size     : {total_bytes:,} bytes ({total_bytes / (1024 * 1024):.4f} MB < 150 MB OK)")
    print(f"  Copied Assets  : {android_assets_pack}")
    print(f"  QDC Samples    : {qdc_samples_dir}")


if __name__ == "__main__":
    root = Path(__file__).resolve().parents[2]
    build_city_pack(root)
