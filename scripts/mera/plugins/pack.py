#!/usr/bin/env python3
"""Pack a clean activity directory as a deterministic .meraplugin ZIP."""

import argparse
import json
import re
from io import BytesIO
from pathlib import Path
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo

LIMIT = 16 * 1024 * 1024
SEGMENT = re.compile(r"[A-Za-z0-9_-][A-Za-z0-9._-]*")


def collect(source: Path) -> dict[str, Path]:
    files: dict[str, Path] = {}
    folded: dict[str, str] = {}
    for path in sorted(source.rglob("*")):
        relative = path.relative_to(source)
        name = relative.as_posix()
        if (
            len(name) > 200
            or len(relative.parts) > 12
            or not all(SEGMENT.fullmatch(part) for part in relative.parts)
            or path.is_symlink()
            or folded.setdefault(name.lower(), name) != name
        ):
            raise ValueError(f"invalid asset path: {name}")
        if path.is_dir():
            continue
        if not path.is_file():
            raise ValueError(f"not a regular file: {name}")
        files[name] = path
        if len(files) > 256:
            raise ValueError("more than 256 files")
    return files


def pack(source: Path, output: Path) -> None:
    if not source.is_dir():
        raise ValueError("source must be an activity directory")
    if output.suffix != ".meraplugin" or output.is_relative_to(source):
        raise ValueError("output must end in .meraplugin and be outside the source directory")
    files = collect(source)
    if "manifest.json" not in files:
        raise ValueError("missing root manifest.json")
    archive = BytesIO()
    expanded = 0
    with ZipFile(archive, "w", allowZip64=False) as bundle:
        for name, path in files.items():
            limit = 16 * 1024 if name == "manifest.json" else 4 * 1024 * 1024
            with path.open("rb") as stream:
                data = stream.read(limit + 1)
            expanded += len(data)
            if len(data) > limit or expanded > LIMIT:
                raise ValueError(f"archive size limit exceeded at {name}")
            if name == "manifest.json":
                manifest = json.loads(data.decode("utf-8"))
                entry = manifest.get("entry") if isinstance(manifest, dict) else None
                if not isinstance(entry, str) or not entry.endswith(".html") or entry not in files:
                    raise ValueError("manifest entry must name a local .html file")
                if "icon" in manifest:
                    icon = manifest["icon"]
                    if not isinstance(icon, str) or icon not in files:
                        raise ValueError("manifest icon must name a local file")
            info = ZipInfo(name, (1980, 1, 1, 0, 0, 0))
            info.create_system = 3
            info.external_attr = 0o100644 << 16
            bundle.writestr(info, data, compress_type=ZIP_DEFLATED, compresslevel=9)
    if archive.tell() > LIMIT:
        raise ValueError("compressed archive exceeds 16 MiB")
    output.write_bytes(archive.getvalue())


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    try:
        pack(args.source.resolve(), args.output.resolve())
    except (OSError, ValueError) as error:
        parser.exit(1, f"pack: {error}\n")
    print(args.output.resolve())


if __name__ == "__main__":
    main()
