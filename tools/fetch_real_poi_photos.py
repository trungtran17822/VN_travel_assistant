#!/usr/bin/env python3
"""
Build-Time Offline Photo Fetcher & Quality Gate for SmartHeritageKit (QVIC 2027)
================================================================================
Fetches real, open-license (CC0 / CC-BY / CC-BY-SA / Public Domain) Vietnamese dish
photos and Hanoi heritage courtyard backdrops from Wikimedia Commons API, validates
real image bytes via Pillow, center-crops & compresses to `.webp`, and writes:
  - app/src/main/assets/poi_images/*.webp        (512x512 square thumbnails)
  - app/src/main/assets/poi_images/ATTRIBUTION.md
  - app/src/main/assets/backdrops/*.webp         (900x1600 portrait heritage backdrops)
  - PENDING_REAL_PHOTOS.md                       (only if any asset remains missing)

NOTE: Strictly a build-time tool. The Android app performs ZERO runtime network calls.
"""

from __future__ import annotations

import io
import json
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path
from typing import Dict, List, Optional, Sequence, Tuple

from PIL import Image, ImageOps

ROOT = Path(__file__).resolve().parents[1]
POI_DIR = ROOT / "app" / "src" / "main" / "assets" / "poi_images"
BACKDROP_DIR = ROOT / "app" / "src" / "main" / "assets" / "backdrops"
ATTR_FILE = POI_DIR / "ATTRIBUTION.md"
PENDING_FILE = ROOT / "PENDING_REAL_PHOTOS.md"

USER_AGENT = "SmartHeritageKit-QVIC2027-OfflinePackBuilder/1.0 (https://github.com/smartheritage; educational-heritage-app)"

# Target POI photos (512x512 WebP) with concise primary + fallback Wikimedia queries
POI_TARGETS: List[Dict[str, object]] = [
    {"slug": "pho_khoi_hoi.webp", "title": "Phở Khôi Hói – Hàng Vải", "queries": ["Pho bo Hanoi", "Pho beef noodle soup"]},
    {"slug": "ca_phe_nau_da.webp", "title": "Cà Phê Lâu Năm – Điện Biên Phủ", "queries": ["Iced coffee glass", "Vietnamese coffee", "Cà phê sữa đá"]},
    {"slug": "bun_cha_cua_dong.webp", "title": "Bún Chả Cửa Đông Gia Truyền", "queries": ["Bun cha", "Bún chả", "Bun cha Hanoi"]},
    {"slug": "banh_cuon_nong.webp", "title": "Bánh Cuốn Nóng Hòe Nhai – Quán Thánh", "queries": ["Banh cuon", "Bánh cuốn"]},
    {"slug": "tra_sen_phan_dinh_phung.webp", "title": "Tiệm Trà Cổ Thụ – Phan Đình Phùng", "queries": ["Vietnamese tea", "Lotus tea", "Green tea pot"]},
    {"slug": "xoi_xeo.webp", "title": "Xôi Xéo Góc Phố – Lý Nam Đế", "queries": ["Xoi xeo", "Xôi xéo", "Vietnamese sticky rice"]},
    {"slug": "ca_phe_trung_dinh.webp", "title": "Cà Phê Đinh – Gác 2 Bờ Hồ", "queries": ["Vietnamese egg coffee", "Ca phe trung"]},
    {"slug": "pho_bat_dan.webp", "title": "Phở Gia Truyền 49 Bát Đàn", "queries": ["Pho Bat Dan", "Phở bò", "Vietnamese pho bowl"]},
    {"slug": "kem_trang_tien.webp", "title": "Kem Tràng Tiền Nguyên Bản 1958", "queries": ["Kem Trang Tien", "Ice cream cone Vietnam", "Vietnamese ice cream"]},
    {"slug": "bun_thang_cau_go.webp", "title": "Bún Thang Bà Đức – Cầu Gỗ", "queries": ["Bun thang", "Bún thang", "Vietnamese chicken noodle soup"]},
    {"slug": "pho_sach_dinh_le.webp", "title": "Không Gian Sách Cổ & Cà Phê – Đinh Lễ", "queries": ["Hanoi Old Quarter", "Hanoi cafe", "Bookstore Hanoi"]},
    {"slug": "cha_ca_gia_ngu.webp", "title": "Chả Cá Gia Truyền – Gia Ngư", "queries": ["Cha ca La Vong", "Chả cá", "Grilled fish Vietnam"]},
]

# Heritage environmental backdrops (900x1600 WebP)
BACKDROP_TARGETS: List[Dict[str, object]] = [
    {"slug": "kinh_thien_courtyard.webp", "title": "Hoàng Thành Thăng Long – Nền Điện Kính Thiên", "queries": ["Kinh Thien Palace", "Hoang Thanh Thang Long", "Imperial Citadel of Thang Long"]},
    {"slug": "thap_rua_lake.webp", "title": "Hồ Hoàn Kiếm – Tháp Rùa", "queries": ["Turtle Tower", "Ngoc Son Temple Hanoi", "Hanoi Hoàn Kiếm"]},
    {"slug": "bo_dong_ho_guom.webp", "title": "Bờ Đông Hồ Gươm – Tháp Hòa Phong", "queries": ["Hoa Phong Tower", "Tháp Hòa Phong", "Hoan Kiem Lake Hanoi"]},
]


def http_get_json(url: str, timeout: int = 15) -> dict:
    for attempt in range(3):
        req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT, "Accept": "application/json"})
        try:
            with urllib.request.urlopen(req, timeout=timeout) as resp:
                return json.loads(resp.read().decode("utf-8"))
        except urllib.error.HTTPError as e:
            if e.code == 429 and attempt < 2:
                time.sleep(2.5 * (attempt + 1))
                continue
            raise
    raise RuntimeError("Exceeded JSON retries")


def http_get_bytes(url: str, timeout: int = 25) -> bytes:
    for attempt in range(3):
        req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT, "Accept": "image/*,*/*;q=0.8"})
        try:
            with urllib.request.urlopen(req, timeout=timeout) as resp:
                data = resp.read()
                if len(data) < 4096:
                    raise RuntimeError(f"Payload too small ({len(data)} bytes)")
                return data
        except urllib.error.HTTPError as e:
            if e.code == 429 and attempt < 2:
                time.sleep(3.0 * (attempt + 1))
                continue
            raise
    raise RuntimeError("Exceeded image download retries")


def search_wikimedia_candidates(queries: Sequence[str], min_width: int = 450, used_urls: Optional[set] = None) -> List[Dict[str, str]]:
    used_urls = used_urls or set()
    for query in queries:
        params = urllib.parse.urlencode(
            {
                "action": "query",
                "format": "json",
                "generator": "search",
                "gsrsearch": query,
                "gsrnamespace": "6",
                "gsrlimit": "12",
                "prop": "imageinfo",
                "iiprop": "url|size|mime|extmetadata",
                "iiurlwidth": "1024",
            }
        )
        url = f"https://commons.wikimedia.org/w/api.php?{params}"
        data = http_get_json(url)
        pages = (data.get("query") or {}).get("pages") or {}

        candidates = []
        for _, page in pages.items():
            title = str(page.get("title", ""))
            low_title = title.lower()
            if any(bad in low_title for bad in ("map", "logo", "flag", "diagram", "stamp", "sign", "svg", "pdf", "coat")):
                continue
            infos = page.get("imageinfo") or []
            if not infos:
                continue
            info = infos[0]
            mime = str(info.get("mime", "")).lower()
            if mime not in ("image/jpeg", "image/png", "image/webp"):
                continue
            w = int(info.get("width", 0) or 0)
            h = int(info.get("height", 0) or 0)
            if w < min_width or h < 280:
                continue
            thumb_url = info.get("thumburl") or info.get("url")
            desc_url = info.get("descriptionurl") or thumb_url
            if desc_url in used_urls:
                continue
            meta = info.get("extmetadata") or {}
            lic = (meta.get("LicenseShortName") or {}).get("value", "Wikimedia Commons")
            candidates.append(
                {
                    "download_url": thumb_url,
                    "source_url": desc_url,
                    "license": str(lic),
                    "title": title,
                    "area": w * h,
                }
            )

        if candidates:
            candidates.sort(key=lambda c: c["area"], reverse=True)
            return candidates[:3]
        time.sleep(0.6)
    return []


def validate_and_save_webp(raw_bytes: bytes, out_path: Path, target_size: Tuple[int, int], quality: int = 80) -> Tuple[int, int, int]:
    is_valid_magic = (
        raw_bytes.startswith(b"\xff\xd8\xff")
        or raw_bytes.startswith(b"\x89PNG\r\n\x1a\n")
        or (raw_bytes[:4] == b"RIFF" and raw_bytes[8:12] == b"WEBP")
    )
    if not is_valid_magic:
        raise ValueError("Invalid image magic bytes")

    with Image.open(io.BytesIO(raw_bytes)) as img:
        img = ImageOps.exif_transpose(img).convert("RGB")
        fitted = ImageOps.fit(img, target_size, method=Image.Resampling.LANCZOS, centering=(0.5, 0.5))
        out_path.parent.mkdir(parents=True, exist_ok=True)
        fitted.save(out_path, format="WEBP", quality=quality, method=6)

    with Image.open(out_path) as check:
        w, h = check.size
        check.load()
    size_bytes = out_path.stat().st_size
    if size_bytes < 3000:
        out_path.unlink(missing_ok=True)
        raise ValueError(f"Output WebP too small: {size_bytes} bytes")
    return w, h, size_bytes


def fetch_one_target(
    out_path: Path,
    rel_asset: str,
    title: str,
    queries: Sequence[str],
    target_size: Tuple[int, int],
    quality: int,
    min_width: int,
    used_urls: set,
) -> Optional[Dict[str, str]]:
    candidates = search_wikimedia_candidates(queries, min_width=min_width, used_urls=used_urls)
    if not candidates:
        raise RuntimeError("No suitable Wikimedia bitmap found")
    last_err: Optional[Exception] = None
    for meta in candidates:
        try:
            raw = http_get_bytes(meta["download_url"])
            w, h, sz = validate_and_save_webp(raw, out_path, target_size, quality=quality)
            used_urls.add(meta["source_url"])
            print(f"  [OK] {out_path.name:<32} {w}x{h} ({sz/1024:.1f} KB) | {meta['license']}", flush=True)
            return {
                "asset": rel_asset,
                "label": title,
                "dims": f"{w}x{h}",
                "size_kb": f"{sz/1024:.1f} KB",
                "license": meta["license"],
                "source_url": meta["source_url"],
            }
        except Exception as exc:
            last_err = exc
            time.sleep(0.8)
    raise RuntimeError(str(last_err or "Candidate download failed"))


def main() -> int:
    POI_DIR.mkdir(parents=True, exist_ok=True)
    BACKDROP_DIR.mkdir(parents=True, exist_ok=True)

    # Preserve existing attribution rows for already-verified local WebP assets
    existing_rows: Dict[str, str] = {}
    used_urls: set = set()
    if ATTR_FILE.exists():
        for line in ATTR_FILE.read_text(encoding="utf-8").splitlines():
            if line.startswith("| `"):
                asset_key = line.split("`")[1]
                existing_rows[asset_key] = line
                if "(http" in line:
                    url_part = line.split("(")[-1].rstrip(") |")
                    used_urls.add(url_part)

    pending: List[Dict[str, str]] = []
    verified_count = 0

    all_jobs: List[Tuple[Path, str, str, Sequence[str], Tuple[int, int], int, int]] = []
    for item in POI_TARGETS:
        slug = str(item["slug"])
        all_jobs.append((POI_DIR / slug, f"poi_images/{slug}", str(item["title"]), list(item["queries"]), (512, 512), 80, 450))  # type: ignore[arg-type]
    for item in BACKDROP_TARGETS:
        slug = str(item["slug"])
        all_jobs.append((BACKDROP_DIR / slug, f"backdrops/{slug}", str(item["title"]), list(item["queries"]), (900, 1600), 78, 600))  # type: ignore[arg-type]

    print("[Phase 4] Syncing verified offline WebP photos (skipping already-valid assets)...", flush=True)
    for out_path, rel_asset, title, queries, target_size, quality, min_width in all_jobs:
        if out_path.exists() and out_path.stat().st_size >= 3000:
            try:
                with Image.open(out_path) as chk:
                    w, h = chk.size
                    chk.load()
                sz = out_path.stat().st_size
                print(f"  [CACHED] {out_path.name:<28} {w}x{h} ({sz/1024:.1f} KB)", flush=True)
                verified_count += 1
                continue
            except Exception:
                out_path.unlink(missing_ok=True)

        try:
            meta = fetch_one_target(out_path, rel_asset, title, queries, target_size, quality, min_width, used_urls)
            if meta:
                existing_rows[rel_asset] = (
                    f"| `{meta['asset']}` | {meta['label']} | {meta['dims']} | {meta['size_kb']} | {meta['license']} | [Wikimedia Commons]({meta['source_url']}) |"
                )
                verified_count += 1
            time.sleep(1.2)
        except Exception as exc:
            print(f"  [PENDING] {out_path.name:<27} ({exc})", flush=True)
            out_path.unlink(missing_ok=True)
            pending.append(
                {
                    "path": f"app/src/main/assets/{rel_asset}",
                    "label": title,
                    "dims": f"{target_size[0]}x{target_size[1]} WebP",
                    "query": queries[0],
                    "reason": str(exc),
                }
            )
            time.sleep(1.0)

    attr_lines = [
        "# SmartHeritageKit — Offline Photo Attributions (Wikimedia Commons)",
        "",
        "All bundled `.webp` assets were fetched at build time only. The Android app performs **zero runtime network calls**.",
        "",
        "| Asset Path | Title | Dimensions | Size | License | Source |",
        "| :--- | :--- | :---: | :---: | :--- | :--- |",
    ]
    for _, rel_asset, _, _, _, _, _ in all_jobs:
        if rel_asset in existing_rows:
            attr_lines.append(existing_rows[rel_asset])
    ATTR_FILE.write_text("\n".join(attr_lines) + "\n", encoding="utf-8")

    if pending:
        p_lines = [
            "# Pending Real Offline Photos",
            "",
            "Drop real `.webp` photos at the exact paths below for any items that could not be fetched automatically:",
            "",
            "| Target Path | Dish / Landmark | Target Size | Suggested Wikimedia Query | Reason |",
            "| :--- | :--- | :---: | :--- | :--- |",
        ]
        for p in pending:
            p_lines.append(f"| `{p['path']}` | {p['label']} | {p['dims']} | `{p['query']}` | {p['reason']} |")
        PENDING_FILE.write_text("\n".join(p_lines) + "\n", encoding="utf-8")
    elif PENDING_FILE.exists():
        PENDING_FILE.unlink()

    print(f"\n[SUMMARY] Verified real WebP photos: {verified_count} / {len(all_jobs)} | Pending: {len(pending)}", flush=True)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
