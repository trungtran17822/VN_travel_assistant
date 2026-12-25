#!/usr/bin/env python3
"""
SmartHeritageKit - Qualcomm AI Hub Device & Token Verification (Step 1)
=======================================================================
1. Verifies that `qai-hub` CLI / Python SDK is authenticated with a valid API token.
2. Queries live Snapdragon devices available on Qualcomm AI Hub.
3. Filters and displays:
   - Flagship Snapdragon 8 Elite / Snapdragon 8 Gen 3 devices
   - Recommended Mid-range Snapdragon devices (Snapdragon 7 / 6 / 8s series)
4. Saves discovered device metadata to `outputs/available_snapdragon_devices.json`.
"""

from __future__ import annotations

import configparser
import json
import os
import sys
from pathlib import Path
from typing import Any, Dict, List, Tuple

try:
    import qai_hub as hub
except ImportError:
    print(
        "[ERROR] `qai-hub` package is not installed.\n"
        "Run: pip install -r tools/qai_hub_deploy/requirements.txt",
        file=sys.stderr,
    )
    sys.exit(1)

try:
    from tabulate import tabulate
except ImportError:
    tabulate = None


FLAGSHIP_PATTERNS = (
    "snapdragon-8-elite",
    "snapdragon-8-gen-3",
    "8 elite",
    "8 gen 3",
    "galaxy s25",
    "galaxy s24",
    "sm8750",
    "sm8650",
)

MIDRANGE_PATTERNS = (
    "snapdragon-7",
    "snapdragon-6",
    "snapdragon-8s",
    "snapdragon-x-plus",
    "7 gen",
    "7+ gen",
    "7s gen",
    "6 gen",
    "8s gen",
    "qcs6490",
    "qcs8250",
    "rb3 gen 2",
)


def check_token_configuration() -> Tuple[bool, str]:
    """Checks both QAI_HUB_API_TOKEN env var and ~/.qai_hub/client.ini."""
    env_token = os.environ.get("QAI_HUB_API_TOKEN", "").strip()
    if env_token:
        return True, "env:QAI_HUB_API_TOKEN"

    cfg_path = Path.home() / ".qai_hub" / "client.ini"
    if cfg_path.exists():
        parser = configparser.ConfigParser()
        parser.read(cfg_path, encoding="utf-8")
        if parser.has_section("api"):
            token = parser.get("api", "api_token", fallback="").strip()
            if token and not token.startswith("<"):
                return True, str(cfg_path)
    return False, str(cfg_path)


def _extract_chipset(attributes: List[str]) -> str:
    for attr in attributes:
        if attr.startswith("chipset:"):
            return attr.split(":", 1)[1]
    return "unknown"


def _matches_any(haystack: str, patterns: Tuple[str, ...]) -> bool:
    low = haystack.lower()
    return any(p in low for p in patterns)


def serialize_device(dev: Any, tier: str) -> Dict[str, Any]:
    attrs = list(getattr(dev, "attributes", []) or [])
    return {
        "tier": tier,
        "name": getattr(dev, "name", "unknown"),
        "os": str(getattr(dev, "os", "unknown")),
        "chipset": _extract_chipset(attrs),
        "attributes": attrs,
    }


def print_table(title: str, rows: List[Dict[str, Any]]) -> None:
    print(f"\n=== {title} ({len(rows)}) ===")
    if not rows:
        print("  (No matching devices currently returned by AI Hub)")
        return

    table_data = [[r["name"], r["os"], r["chipset"]] for r in rows]
    headers = ["Device Name", "OS", "Chipset"]
    if tabulate is not None:
        print(tabulate(table_data, headers=headers, tablefmt="github"))
    else:
        print(f"{headers[0]:<38} | {headers[1]:<12} | {headers[2]}")
        print("-" * 82)
        for name, os_ver, chipset in table_data:
            print(f"{name:<38} | {os_ver:<12} | {chipset}")


def main() -> int:
    print("[SmartHeritageKit] Checking Qualcomm AI Hub CLI authentication...")
    has_token, source = check_token_configuration()
    if not has_token:
        print(
            "[ERROR] Qualcomm AI Hub API token is NOT configured!\n"
            f"  Checked: QAI_HUB_API_TOKEN env var & {source}\n"
            "  Fix    : Run `qai-hub configure --api_token <YOUR_API_TOKEN>`\n"
            "           Get your token at https://app.aihub.qualcomm.com -> Account -> Settings",
            file=sys.stderr,
        )
        return 1

    print(f"  [OK] API token detected from: {source}")
    print("[SmartHeritageKit] Querying live Snapdragon device fleet on Qualcomm AI Hub...")

    try:
        all_devices = hub.get_devices()
    except Exception as exc:
        print(
            "[ERROR] Failed to authenticate or reach Qualcomm AI Hub API.\n"
            f"  Detail: {exc}\n"
            "  Verify your API token with: qai-hub configure --api_token <YOUR_API_TOKEN>",
            file=sys.stderr,
        )
        return 2

    flagship_devices: List[Dict[str, Any]] = []
    midrange_devices: List[Dict[str, Any]] = []
    other_snapdragon_android: List[Dict[str, Any]] = []

    for dev in all_devices:
        name = str(getattr(dev, "name", ""))
        os_str = str(getattr(dev, "os", ""))
        attrs = [str(a) for a in (getattr(dev, "attributes", []) or [])]
        blob = f"{name} {' '.join(attrs)}".lower()

        if "android" not in blob and not os_str.strip().startswith(("12", "13", "14", "15")):
            continue

        if _matches_any(blob, FLAGSHIP_PATTERNS):
            flagship_devices.append(serialize_device(dev, "FLAGSHIP_8_GEN3_ELITE"))
        elif _matches_any(blob, MIDRANGE_PATTERNS):
            midrange_devices.append(serialize_device(dev, "MIDRANGE_SNAPDRAGON"))
        elif "qualcomm" in blob or "snapdragon" in blob:
            other_snapdragon_android.append(serialize_device(dev, "OTHER_SNAPDRAGON"))

    # Guarantee at least 1 mid-range / secondary Snapdragon option is highlighted
    recommended_midrange = midrange_devices[:3]
    if not recommended_midrange and other_snapdragon_android:
        recommended_midrange = other_snapdragon_android[:1]

    print(f"  [OK] Authenticated! Total AI Hub devices online: {len(all_devices)}")
    print_table("Flagship Snapdragon 8 Gen 3 / 8 Elite Devices", flagship_devices)
    print_table("Recommended Mid-Range Snapdragon Device(s)", recommended_midrange)

    # Pick concrete default recommendations for step 02
    default_flagship = flagship_devices[0]["name"] if flagship_devices else "Samsung Galaxy S24 (Family)"
    default_midrange = recommended_midrange[0]["name"] if recommended_midrange else "Samsung Galaxy S23 (Family)"

    out_dir = Path(__file__).resolve().parent / "outputs"
    out_dir.mkdir(parents=True, exist_ok=True)
    out_json = out_dir / "available_snapdragon_devices.json"
    payload = {
        "authenticated": True,
        "token_source": source,
        "total_devices_online": len(all_devices),
        "recommended_flagship": default_flagship,
        "recommended_midrange": default_midrange,
        "flagship_8_gen3_or_elite": flagship_devices,
        "midrange_snapdragon": recommended_midrange,
    }
    out_json.write_text(json.dumps(payload, indent=2, ensure_ascii=False), encoding="utf-8")

    print("\n[Next Step] Run compile + INT8 quantize + profile + inference:")
    print(f'  python tools/qai_hub_deploy/02_compile_profile_export.py --device "{default_flagship}"')
    print(f'  # Optional mid-range check: --device "{default_midrange}"')
    print(f"  Saved device inventory to: {out_json}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
