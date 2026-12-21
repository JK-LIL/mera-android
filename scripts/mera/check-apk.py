"""Check native library packaging and every offline pet asset before publication."""

# SPDX-License-Identifier: GPL-3.0-or-later
import hashlib
import re
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
MAIN = ROOT / "android/src/android/app/src/main"
PREFIX = "Java_io_github_nanomuse_ui_pet_MeraNative_"
METHODS = {"create", "textureNames", "upload", "resize", "touch", "draw", "destroy"}


def require(condition, reason):
    if not condition:
        raise ValueError(reason)


def check(path):
    header = (MAIN / "cpp/mera/model_generated.hpp").read_text(encoding="utf-8")
    textures = re.findall(r'"(mera/native/[^"/]+\.webp)"', header)
    require(len(textures) == len(set(textures)) == 15, "Unexpected native texture table")
    with zipfile.ZipFile(path) as apk, tempfile.TemporaryDirectory() as tmp:
        library = Path(tmp) / "libmera_engine.so"
        library.write_bytes(apk.read(f"lib/arm64-v8a/{library.name}"))
        elf = library.read_bytes()
        require(elf[:6] == b"\x7fELF\x02\x01" and elf[18:20] == b"\xb7\x00", "Expected arm64 ELF")
        symbols = subprocess.check_output(["readelf", "--dyn-syms", "--wide", library], text=True)
        exported = {
            line.split()[-1]
            for line in symbols.splitlines()
            if "GLOBAL" in line and "UND" not in line
        }
        missing = {PREFIX + method for method in METHODS} - exported
        require(not missing, f"Missing native methods: {missing}")
        for name in [*textures, "mera/mera.html", "mera/gpu-atlas-prebuilt.js"]:
            entry = "assets/" + name
            require(apk.read(entry) == (MAIN / entry).read_bytes(), f"Asset mismatch for {entry}")
        require(
            any(
                b"Lio/github/nanomuse/ui/pet/MeraNative;" in apk.read(name)
                for name in apk.namelist()
                if name.endswith(".dex")
            ),
            "Missing Kotlin bridge",
        )
        print(
            f"{len(textures)} native textures, fallback assets and {len(METHODS)} JNI methods verified"
        )
        print("libmera_engine.so SHA-256", hashlib.sha256(elf).hexdigest())


if __name__ == "__main__":
    check(Path(sys.argv[1]))
