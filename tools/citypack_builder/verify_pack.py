#!/usr/bin/env python3
"""
Verification script for SmartHeritageKit offline City Pack & Manifest audit.
"""

from __future__ import annotations

import hashlib
import json
import sqlite3
import struct
import xml.etree.ElementTree as ET
from pathlib import Path


def verify(project_root: Path) -> None:
    pack_dir = project_root / "app" / "src" / "main" / "assets" / "city_pack_hanoi_v1"
    manifest = json.loads((pack_dir / "manifest.json").read_text(encoding="utf-8"))

    # 1. Verify SHA-256 & budget < 150 MB
    total_bytes = 0
    for entry in manifest["files"]:
        f = pack_dir / entry["path"]
        assert f.exists(), f"Missing asset: {f}"
        actual_sha = hashlib.sha256(f.read_bytes()).hexdigest()
        assert actual_sha == entry["sha256"], f"SHA mismatch for {entry['path']}"
        total_bytes += f.stat().st_size
    assert total_bytes < 150 * 1024 * 1024, "Pack exceeds 150 MB!"

    # 2. Verify SQLite knowledge.db
    conn = sqlite3.connect(str(pack_dir / "knowledge.db"))
    cur = conn.cursor()
    monuments = cur.execute("SELECT id, is_demolished FROM monuments").fetchall()
    timelines = cur.execute("SELECT monument_id, COUNT(*) FROM timeline_entries GROUP BY monument_id").fetchall()
    merchants = cur.execute("SELECT COUNT(*) FROM merchants").fetchone()[0]
    faqs = cur.execute("SELECT COUNT(*) FROM offline_faq").fetchone()[0]
    conn.close()

    assert len(monuments) == 3, f"Expected 3 monuments, got {len(monuments)}"
    assert all(cnt == 4 for _, cnt in timelines), f"Every monument must have 4 timeline eras: {timelines}"
    assert merchants == 12, f"Expected 12 verified merchants, got {merchants}"
    assert faqs >= 3, f"Expected >= 3 offline FAQs, got {faqs}"

    # 3. Verify vision_index.bin & geo_vectors.bin headers
    v_magic, v_ver, v_cnt, v_dim = struct.unpack("<4sIII", (pack_dir / "vision_index.bin").read_bytes()[:16])
    assert (v_magic, v_ver, v_cnt, v_dim) == (b"SHVI", 1, 3, 64)
    g_magic, g_ver, g_cnt, g_dim = struct.unpack("<4sIII", (pack_dir / "geo_vectors.bin").read_bytes()[:16])
    assert (g_magic, g_ver, g_cnt, g_dim) == (b"SHGV", 1, 12, 64)

    # 4. Verify all 6 GLB files are valid glTF 2.0 binaries with decreasing LOD sizes
    models_dir = pack_dir / "models_3d"
    for prefix in ("kinh_thien", "bo_dong"):
        sizes = {}
        for lod in ("high", "med", "low"):
            p = models_dir / f"{prefix}_{lod}.glb"
            data = p.read_bytes()
            magic, version, length = struct.unpack("<4sII", data[:12])
            assert magic == b"glTF" and version == 2 and length == len(data), f"Invalid GLB: {p}"
            sizes[lod] = len(data)
        assert sizes["high"] > sizes["med"] > sizes["low"], f"LOD size ordering invalid for {prefix}: {sizes}"

    # 5. Verify QDC fallback samples exist
    qdc_dir = project_root / "app" / "src" / "main" / "assets" / "qdc_samples"
    for sample in ("dien_kinh_thien.png", "thap_rua.png", "bo_dong_ho_guom.png"):
        assert (qdc_dir / sample).exists(), f"Missing QDC fallback sample: {sample}"

    # 6. Verify AndroidManifest.xml does NOT grant android.permission.INTERNET
    manifest_xml = project_root / "app" / "src" / "main" / "AndroidManifest.xml"
    tree = ET.parse(manifest_xml)
    ns_android = "{http://schemas.android.com/apk/res/android}"
    ns_tools = "{http://schemas.android.com/tools}"
    for perm in tree.getroot().findall("uses-permission"):
        name = perm.attrib.get(f"{ns_android}name")
        node_action = perm.attrib.get(f"{ns_tools}node")
        if name == "android.permission.INTERNET":
            assert node_action == "remove", "INTERNET permission must NOT be granted!"

    print("ALL VERIFICATION CHECKS PASSED:")
    print(f"  - Monuments: {len(monuments)} (demolished flags: {monuments})")
    print(f"  - Timeline eras/monument: {timelines}")
    print(f"  - Verified local merchants: {merchants}")
    print(f"  - Binary indices: SHVI ({v_cnt}x{v_dim}), SHGV ({g_cnt}x{g_dim})")
    print(f"  - GLB LOD models validated: 6 files (strict high > med > low)")
    print(f"  - Total City Pack size: {total_bytes:,} bytes (< 150 MB)")
    print(f"  - Offline proof: AndroidManifest.xml strictly blocks android.permission.INTERNET")


if __name__ == "__main__":
    verify(Path(__file__).resolve().parents[2])
