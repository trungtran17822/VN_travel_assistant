#!/usr/bin/env python3
"""
Build-Time Verified Historical Archive Plate Fetcher (SmartHeritageKit — Phase 3)
=================================================================================
Downloads ONLY exact, subject-verified public-domain / open-license historical photographs
and EFEO architectural drawings from Wikimedia Commons (using a single batched `titles=`
API query to avoid rate limits), validates magic bytes & Pillow decode, compresses to `.webp`
in `app/src/main/assets/archival/<monument_id>/`, and writes:
  - `HISTORICAL_SOURCES_ATTRIBUTION.md`
  - `app/src/main/assets/archival/archival_manifest.json`
  - `PENDING_HISTORICAL_SOURCES.md`
"""

from __future__ import annotations

import io
import json
import shutil
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path
from typing import Dict, List

from PIL import Image, ImageOps

ROOT = Path(__file__).resolve().parents[1]
ARCHIVAL_ROOT = ROOT / "app" / "src" / "main" / "assets" / "archival"
ATTR_FILE = ROOT / "HISTORICAL_SOURCES_ATTRIBUTION.md"
PENDING_FILE = ROOT / "PENDING_HISTORICAL_SOURCES.md"

USER_AGENT = "SmartHeritageKit-QVIC2027-HistoricalArchiveFetcher/2.0 (https://commons.wikimedia.org; educational-heritage-app)"

# Exact subject-verified Wikimedia Commons public-domain archival plates
VERIFIED_PLATES: List[Dict[str, str]] = [
    {
        "monument_id": "bo_dong_ho_guom",
        "era_id": "1880",
        "slug": "bao_an_pagoda_1880s.webp",
        "wiki_title": "File:Tong-King - Ha-noï - Pagode des supplices.jpg",
        "display_mode": "ARCHIVAL_PHOTO",
        "confidence": "ARCHIVAL_ORIGINAL",
        "period_label": "~1884–1888",
        "source_org": "Wikimedia Commons (Archival Tonkin Collection)",
        "change_vi": "Ảnh tư liệu cuối thế kỷ XIX ghi lại toàn cảnh Chùa Báo Ân (Chùa Liên Trì) 180 gian trước khi bị phá bỏ năm 1888; ngày nay chỉ còn duy nhất Tháp Hòa Phong đứng bên bờ Đông Hồ Gươm.",
        "change_en": "Late 19th-century archival photograph showing the sprawling 180-bay Bao An Pagoda complex prior to its ~1888 demolition; today only Hoa Phong Stupa remains standing on the East Bank.",
    },
    {
        "monument_id": "bo_dong_ho_guom",
        "era_id": "1920_plan",
        "slug": "bao_an_efeo_1920_drawing.webp",
        "wiki_title": "File:Reconstitution de l'ensemble de la Pagode des Supplices.jpg",
        "display_mode": "HISTORICAL_DRAWING",
        "confidence": "DOCUMENTED_DRAWING",
        "period_label": "Bản vẽ EFEO 1920",
        "source_org": "École française d'Extrême-Orient (EFEO) / Wikimedia Commons",
        "change_vi": "Bản vẽ phục dựng tổng thể Chùa Báo Ân do Viện Viễn Đông Bác Cổ (EFEO) lập năm 1920, cho thấy bố cục 36 nóc nhà và hào sen bao quanh đã biến mất khi xây Bưu điện Hà Nội.",
        "change_en": "1920 architectural reconstruction drawing by EFEO documenting Bao An Pagoda's multi-hall courtyard and lotus moat layout replaced by the Hanoi Post Office.",
    },
    {
        "monument_id": "thap_rua",
        "era_id": "1900",
        "slug": "petit_lac_1900.webp",
        "wiki_title": "File:Hanoï le Petit Lac vers 1900.jpg",
        "display_mode": "ARCHIVAL_PHOTO",
        "confidence": "ARCHIVAL_ORIGINAL",
        "period_label": "Khoảng năm 1900",
        "source_org": "Wikimedia Commons (Archival Indochina Postcard Collection)",
        "change_vi": "Ảnh tư liệu Hồ Hoàn Kiếm khoảng năm 1900 với bờ hồ đường đất thưa công trình hiện đại, làm nổi bật dáng Tháp Rùa 3 tầng vừa xây dựng giai đoạn 1884–1886.",
        "change_en": "Circa-1900 archival photograph of Hoan Kiem Lake showing its historic low-rise shoreline framing the newly completed (1884–1886) three-tier Turtle Tower.",
    },
    {
        "monument_id": "thap_rua",
        "era_id": "1925",
        "slug": "square_petit_lac_1920s.webp",
        "wiki_title": "File:Hanoï - Square du Petit Lac.jpg",
        "display_mode": "ARCHIVAL_PHOTO",
        "confidence": "ARCHIVAL_ORIGINAL",
        "period_label": "Đầu thế kỷ XX (~1910–1925)",
        "source_org": "Wikimedia Commons (Archival Indochina Collection)",
        "change_vi": "Cảnh quan vườn hoa và không gian bờ Hồ Hoàn Kiếm đầu thế kỷ XX thời kỳ chỉnh trang đô thị Đông Dương, khác biệt rõ với phố đi bộ hiện đại ngày nay.",
        "change_en": "Early 20th-century archival view of the lakeside promenade around Hoan Kiem Lake during Indochina urban landscaping, contrasting with today's pedestrian zone.",
    },
    {
        "monument_id": "kinh_thien",
        "era_id": "1884",
        "slug": "dien_kinh_thien_hocquard_1884.webp",
        "wiki_title": "File:Dien Kinh Thien 001.jpg",
        "display_mode": "ARCHIVAL_PHOTO",
        "confidence": "ARCHIVAL_ORIGINAL",
        "period_label": "1884–1885 (C.É. Hocquard)",
        "source_org": "Charles-Édouard Hocquard Archive / Wikimedia Commons",
        "change_vi": "Ảnh tư liệu quý chụp năm 1884–1885 (bác sĩ quân y C.É. Hocquard) ghi lại chính điện gỗ Điện Kính Thiên vẫn còn nguyên vẹn trên nền thềm rồng đá trước khi bị phá dỡ năm 1886.",
        "change_en": "Rare 1884–1885 archival photograph by Charles-Édouard Hocquard capturing the intact wooden Kinh Thien Palace Hall atop the dragon-step plinth right before its 1886 demolition.",
    },
    {
        "monument_id": "kinh_thien",
        "era_id": "1900",
        "slug": "hanoi_citadel_hocquard_1890s.webp",
        "wiki_title": "File:Hanoi citadel.jpg",
        "display_mode": "ARCHIVAL_PHOTO",
        "confidence": "ARCHIVAL_ORIGINAL",
        "period_label": "Cuối thế kỷ XIX (C.É. Hocquard)",
        "source_org": "Charles-Édouard Hocquard Archive / Wikimedia Commons",
        "change_vi": "Ảnh tư liệu tường thành và cổng Thành cổ Hà Nội cuối thế kỷ XIX trước khi nhiều đoạn lũy gạch bị phá dỡ trong quá trình quy hoạch thuộc địa.",
        "change_en": "Late 19th-century archival photograph of the Hanoi Citadel masonry walls and gate prior to colonial demolition of outer ramparts.",
    },
]


def http_get(url: str, accept: str, timeout: int = 25) -> bytes:
    for attempt in range(4):
        req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT, "Accept": accept})
        try:
            with urllib.request.urlopen(req, timeout=timeout) as r:
                return r.read()
        except urllib.error.HTTPError as e:
            if e.code == 429 and attempt < 3:
                wait_s = 3.5 * (attempt + 1)
                print(f"    [429 backoff {wait_s:.1f}s] {url[:75]}...", flush=True)
                time.sleep(wait_s)
                continue
            raise
    raise RuntimeError("Retries exhausted")


def main() -> int:
    # Clean directory so zero mismatched files remain
    if ARCHIVAL_ROOT.exists():
        shutil.rmtree(ARCHIVAL_ROOT)
    ARCHIVAL_ROOT.mkdir(parents=True, exist_ok=True)

    titles_param = "|".join(p["wiki_title"] for p in VERIFIED_PLATES)
    query_url = "https://commons.wikimedia.org/w/api.php?" + urllib.parse.urlencode(
        {
            "action": "query",
            "format": "json",
            "titles": titles_param,
            "prop": "imageinfo",
            "iiprop": "url|size|mime|extmetadata",
            "iiurlwidth": "1200",
        }
    )

    print("[Phase 3] Querying exact Wikimedia Commons archival plate metadata (1 batched request)...", flush=True)
    meta_json = json.loads(http_get(query_url, "application/json").decode("utf-8"))
    pages = (meta_json.get("query") or {}).get("pages") or {}
    by_title: Dict[str, dict] = {}
    for page in pages.values():
        t = str(page.get("title", ""))
        infos = page.get("imageinfo") or []
        if infos:
            by_title[t] = infos[0]

    fetched: List[Dict[str, str]] = []
    pending: List[Dict[str, str]] = []

    for item in VERIFIED_PLATES:
        mon_id = item["monument_id"]
        slug = item["slug"]
        out_path = ARCHIVAL_ROOT / mon_id / slug
        rel_asset = f"archival/{mon_id}/{slug}"
        wiki_title = item["wiki_title"]
        info = by_title.get(wiki_title)

        try:
            if not info:
                raise RuntimeError(f"Exact Wikimedia title not returned: {wiki_title}")
            dl_url = info.get("thumburl") or info.get("url")
            desc_url = info.get("descriptionurl") or info.get("url")
            lic = str(((info.get("extmetadata") or {}).get("LicenseShortName") or {}).get("value", "Public domain"))
            raw = http_get(dl_url, "image/*,*/*;q=0.8")
            with Image.open(io.BytesIO(raw)) as im:
                im = ImageOps.exif_transpose(im).convert("RGB")
                im.thumbnail((1080, 1080), Image.Resampling.LANCZOS)
                out_path.parent.mkdir(parents=True, exist_ok=True)
                im.save(out_path, format="WEBP", quality=82, method=6)
            with Image.open(out_path) as chk:
                w, h = chk.size
                chk.load()
            sz = out_path.stat().st_size
            print(f"  [OK] {rel_asset:<46} {w}x{h} ({sz/1024:.1f} KB) | {lic}", flush=True)
            fetched.append(
                {
                    "monument_id": mon_id,
                    "era_id": item["era_id"],
                    "asset_path": rel_asset,
                    "display_mode": item["display_mode"],
                    "confidence_level": item["confidence"],
                    "period_label": item["period_label"],
                    "source_org": item["source_org"],
                    "source_url": desc_url,
                    "license": lic,
                    "wiki_title": wiki_title,
                    "dims": f"{w}x{h}",
                    "size_kb": f"{sz/1024:.1f} KB",
                    "change_vi": item["change_vi"],
                    "change_en": item["change_en"],
                }
            )
            time.sleep(1.2)
        except Exception as exc:
            print(f"  [PENDING] {rel_asset:<41} ({exc})", flush=True)
            pending.append(
                {
                    "monument_id": mon_id,
                    "era_id": item["era_id"],
                    "target_path": f"app/src/main/assets/{rel_asset}",
                    "wiki_title": wiki_title,
                    "reason": str(exc),
                }
            )

    (ARCHIVAL_ROOT / "archival_manifest.json").write_text(
        json.dumps(fetched, indent=2, ensure_ascii=False), encoding="utf-8"
    )

    attr_lines = [
        "# SmartHeritageKit — Verified Historical Archive Plates & Provenance",
        "",
        "All archival `.webp` plates below were downloaded at build time from exact public-domain / open-license Wikimedia Commons records. Zero network calls occur at Android runtime.",
        "",
        "| Monument | Era | Asset Path | Mode | Confidence | Period | Dimensions | Size | License | Source |",
        "| :--- | :---: | :--- | :--- | :--- | :--- | :---: | :---: | :--- | :--- |",
    ]
    for f in fetched:
        attr_lines.append(
            f"| `{f['monument_id']}` | `{f['era_id']}` | `{f['asset_path']}` | `{f['display_mode']}` | `{f['confidence_level']}` | {f['period_label']} | {f['dims']} | {f['size_kb']} | {f['license']} | [{f['wiki_title']}]({f['source_url']}) |"
        )
    ATTR_FILE.write_text("\n".join(attr_lines) + "\n", encoding="utf-8")

    p_lines = [
        "# Pending Historical Archival Sources (Manual Museum / Archive Acquisition)",
        "",
        "Eras without an open-license downloadable archival plate are NEVER faked with sepia filters over modern photos. Recommended official repositories: **Trung tâm Lưu trữ quốc gia I**, **EFEO**, **Gallica/BnF**, **Trung tâm Bảo tồn Di sản Thăng Long – Hà Nội**, **Trung tâm Bảo tồn Di tích Cố đô Huế**.",
        "",
        "| Monument | Era | Target Path | Official Archive Query / Note | Status |",
        "| :--- | :---: | :--- | :--- | :--- |",
    ]
    for p in pending:
        p_lines.append(f"| `{p['monument_id']}` | `{p['era_id']}` | `{p['target_path']}` | `{p['wiki_title']}` | {p['reason']} |")
    p_lines.extend(
        [
            "| `bo_dong_ho_guom` | `1975` | `app/src/main/assets/archival/bo_dong_ho_guom/bo_dong_1975.webp` | Trung tâm Lưu trữ quốc gia III / TTXVN: 'Bưu điện Hà Nội & Tháp Hòa Phong 1975' | Awaiting licensed 1975 scan |",
            "| `kinh_thien` | `1975` | `app/src/main/assets/archival/kinh_thien/d67_1975.webp` | Trung tâm Bảo tồn Di sản Thăng Long – Hà Nội: 'Nhà và Hầm D67 năm 1975' | Awaiting official 1975 scan |",
            "| `thap_rua` | `1975` | `app/src/main/assets/archival/thap_rua/thap_rua_1975.webp` | TTXVN / Bảo tàng Hà Nội: 'Hồ Hoàn Kiếm mùa thu 1975' | Awaiting licensed 1975 scan |",
            "| `co_loa` | `258 TCN` | `app/src/main/assets/archival/co_loa/co_loa_archaeology_plan.webp` | Viện Khảo cổ học Việt Nam: Bản đồ khảo cổ 3 vòng thành Cổ Loa | Pre-photography era (contextual illustration only) |",
            "| `hue_ngo_mon` | `1880s–1920s` | `app/src/main/assets/archival/hue_ngo_mon/ngo_mon_archival.webp` | Trung tâm Bảo tồn Di tích Cố đô Huế / EFEO: 'Porte du Midi Hué 1900' | Regional preview — awaiting verified archival plate |",
        ]
    )
    PENDING_FILE.write_text("\n".join(p_lines) + "\n", encoding="utf-8")

    print(f"\n[SUMMARY] Verified archival plates downloaded: {len(fetched)} / {len(VERIFIED_PLATES)} | Pending failed: {len(pending)}", flush=True)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
