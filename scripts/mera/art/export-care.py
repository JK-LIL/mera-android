#!/usr/bin/env python3
"""Render Mera's six transparent care sprites with librsvg (rsvg-convert)."""

import argparse
import struct
import subprocess
import xml.etree.ElementTree as ET
from pathlib import Path

ART = Path(__file__).resolve().parent
REPO = ART.parents[2]
DRAWABLE = REPO / "android/src/android/app/src/main/res/drawable-nodpi"
SVG_NS = "http://www.w3.org/2000/svg"
DRINKS = ("orange", "boba", "berry", "matcha")
PNG = b"\x89PNG\r\n\x1a\n"


def render(svg: bytes, size: tuple[int, int]) -> bytes:
    result = subprocess.run(
        ["rsvg-convert", "--format=png"], input=svg, check=True, stdout=subprocess.PIPE
    ).stdout
    # All drawables must have an explicit 8-bit alpha channel and keep the artboard.
    if result[:8] != PNG or struct.unpack(">IIBB", result[16:26]) != (*size, 8, 6):
        raise ValueError(f"Expected an RGBA PNG at {size[0]}×{size[1]}")
    return result


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true", help="verify, do not write drawables")
    args = parser.parse_args()

    ET.register_namespace("", SVG_NS)
    sheet = ET.parse(ART / "care-drinks.svg").getroot()
    sprites: dict[str, bytes] = {}
    for column, name in enumerate(DRINKS):
        sheet.set("width", "256")
        sheet.set("height", "256")
        sheet.set("viewBox", f"{256 * column} 0 256 256")
        sprites[name] = render(ET.tostring(sheet), (256, 256))
    for name, size in (("coin", (128, 128)), ("paw", (128, 96))):
        sprites[name] = render((ART / f"care-{name}.svg").read_bytes(), size)

    stale = []
    for name, png in sprites.items():
        path = DRAWABLE / f"mera_care_{name}.png"
        if args.check:
            if not path.is_file() or path.read_bytes() != png:
                stale.append(path.name)
        else:
            path.write_bytes(png)
        print(f"{path.name}: {len(png):,} bytes")
    if stale:
        raise SystemExit(f"Re-export with the documented librsvg build: {', '.join(stale)}")


if __name__ == "__main__":
    main()
