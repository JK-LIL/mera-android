#!/usr/bin/env python3
"""Build and run the independent Mera native QA programs.

Nothing here edits product files. Binaries, logs and captures are written below
--out (default /tmp/mera-native-qa). The source tree is always derived from
this file; the web lab defaults to a sibling checkout named `mpet`.

Examples:
  python3 scripts/mera/run-native-qa.py core --no-bench --deps /   # minimal CI
  python3 scripts/mera/run-native-qa.py egl --deps /tmp/mera-native-deps
  python3 scripts/mera/run-native-qa.py all --reference normalized --deps /tmp/mera-native-deps
"""

# SPDX-License-Identifier: GPL-3.0-or-later
import argparse
import os
import platform
import subprocess
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
CPP = ROOT / "android/src/android/app/src/main/cpp/mera"
ASSETS = ROOT / "android/src/android/app/src/main/assets"


def multiarch():
    machine = platform.machine().lower()
    return {
        "aarch64": "aarch64-linux-gnu",
        "arm64": "aarch64-linux-gnu",
        "x86_64": "x86_64-linux-gnu",
        "amd64": "x86_64-linux-gnu",
    }.get(machine, f"{machine}-linux-gnu")


def library_dirs(deps: Path):
    arch = multiarch()
    seen, result = set(), []
    for path in (
        deps / "usr/lib" / arch,
        deps / "usr/lib64",
        deps / "usr/lib",
        Path("/lib") / arch,
        Path("/usr/lib") / arch,
        Path("/usr/lib64"),
        Path("/usr/lib"),
    ):
        resolved = path.resolve() if path.exists() else path
        if resolved not in seen:
            seen.add(resolved)
            result.append(path)
    for path in deps.glob("usr/lib/*-linux-gnu"):
        if path.is_dir() and path not in result:
            result.insert(0, path)
    return result


def find_library(deps: Path, names):
    for directory in library_dirs(deps):
        for name in names:
            candidate = directory / name
            if candidate.exists():
                return candidate
    raise SystemExit(
        f"Missing shared library {names[0]} under {deps} or the system ({'/'.join(str(p) for p in library_dirs(deps))})"
    )


def include_dirs(deps: Path):
    result = []
    for path in (deps / "usr/include", Path("/usr/include")):
        if path.exists() and path not in result:
            result.append(path)
    return result


def vendor_json(deps: Path):
    candidates = [
        deps / "usr/share/glvnd/egl_vendor.d/50_mesa.json",
        deps / "etc/glvnd/egl_vendor.d/50_mesa.json",
        Path("/usr/share/glvnd/egl_vendor.d/50_mesa.json"),
    ]
    for candidate in candidates:
        if candidate.exists():
            return candidate
    return None


def require_header(includes, relative, hint):
    if not any((path / relative).exists() for path in includes):
        raise SystemExit(f"Missing header {relative}. {hint}")


def run(command, env=None):
    print("+", " ".join(str(part) for part in command), flush=True)
    subprocess.run([str(part) for part in command], env=env, check=True)


def build(kind: str, out: Path, deps: Path):
    binary = out / ("native-egl-qa" if kind == "egl" else "native-core-qa")
    command = [
        "g++",
        "-std=c++20",
        "-O2",
        "-g",
        "-Wall",
        "-Wextra",
        "-I",
        CPP,
        HERE / ("native-egl-qa.cpp" if kind == "egl" else "native-core-qa.cpp"),
        CPP / "simulation.cpp",
        CPP / "camera.cpp",
    ]
    if kind == "egl":
        includes = include_dirs(deps)
        for path in includes:
            command.extend(["-I", path])
        for header, package in [
            ("EGL/egl.h", "libegl-dev"),
            ("webp/decode.h", "libwebp-dev"),
            ("GLES3/gl3.h", "libgles-dev"),
        ]:
            require_header(
                includes, header, f"Install {package} or point --deps at unpacked headers."
            )
        libraries = [
            find_library(deps, ("libGLESv2.so.2", "libGLESv2.so")),
            find_library(deps, ("libEGL.so.1", "libEGL.so")),
            find_library(deps, ("libwebp.so.7", "libwebp.so")),
        ]
        rpaths = sorted({str(lib.parent) for lib in libraries})
        command.extend([CPP / "renderer.cpp", *libraries, "-lz", f"-Wl,-rpath,{':'.join(rpaths)}"])
    command.extend(["-o", binary])
    binary.parent.mkdir(parents=True, exist_ok=True)
    run(command)
    return binary


def runtime_env(deps: Path):
    env = os.environ.copy()
    paths = [str(path) for path in library_dirs(deps) if path.exists()]
    env["LD_LIBRARY_PATH"] = ":".join(
        paths + ([env["LD_LIBRARY_PATH"]] if env.get("LD_LIBRARY_PATH") else [])
    )
    env["LIBGL_ALWAYS_SOFTWARE"] = "1"
    # llvmpipe 25.2.8 SIGILLs inside glGenerateMipmap on this aarch64 host (a
    # minimal GLES3 texture probe reproduces it). Mesa softpipe is the working
    # pure-C software ES3 driver; allow an explicit override for other hosts.
    env.setdefault("GALLIUM_DRIVER", "softpipe")
    vendor = vendor_json(deps)
    if vendor:
        env["__EGL_VENDOR_LIBRARY_FILENAMES"] = str(vendor)
    return env


def main():
    parser = argparse.ArgumentParser(
        description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter
    )
    parser.add_argument(
        "stage", nargs="?", default="all", choices=("all", "egl", "web", "compare", "core")
    )
    parser.add_argument("--out", default="/tmp/mera-native-qa", type=Path)
    parser.add_argument(
        "--deps",
        default=os.environ.get("MERA_NATIVE_DEPS", "/tmp/mera-native-deps"),
        type=Path,
        help="Unpacked dependency root or / for Ubuntu system libraries",
    )
    parser.add_argument(
        "--mpet",
        default=None,
        type=Path,
        help="Web lab checkout (default: sibling mpet checkout; env MERA_MPET_ROOT also works)",
    )
    parser.add_argument("--bundle", default=None, type=Path)
    parser.add_argument("--launcher", default=None, type=Path)
    parser.add_argument(
        "--reference",
        choices=("normalized", "fixed", "legacy"),
        default="normalized",
        help="Use a time-scaled sway reference, unscaled 120 Hz or historical 60 Hz",
    )
    parser.add_argument(
        "--no-bench", action="store_true", help="skip the C++ microbenchmark in the core stage"
    )
    args = parser.parse_args()
    out = args.out.resolve()
    deps = args.deps.resolve()
    mpet = args.mpet or Path(os.environ.get("MERA_MPET_ROOT", ROOT.parent / "mpet"))
    bundle = args.bundle or mpet / "dist/mera-lab.html"
    launcher = args.launcher or mpet / "tools/check-headless-gl.cjs"
    egl_out = out / "egl"
    suffix = "" if args.reference == "fixed" else f"-{args.reference}"
    web_out = egl_out / f"web{suffix}"
    comparison = egl_out / f"compare{suffix}.json"
    out.mkdir(parents=True, exist_ok=True)
    env = runtime_env(deps)

    def egl():
        binary = build("egl", out, deps)
        run([binary, "--out", egl_out, "--assets", ASSETS], env=env)

    def web():
        log = egl_out / "native-egl.json"
        if not log.exists():
            raise SystemExit(f"Run the egl stage first: missing {log}")
        if not bundle.exists():
            raise SystemExit(f"Missing web bundle {bundle}; pass --mpet or --bundle")
        if not launcher.exists():
            raise SystemExit(f"Missing headless launcher {launcher}; pass --mpet or --launcher")
        web_out.mkdir(parents=True, exist_ok=True)
        run(
            [
                "node",
                HERE / "web-reference.cjs",
                "--log",
                log,
                "--out",
                web_out,
                "--bundle",
                bundle,
                "--launcher",
                launcher,
                "--reference",
                args.reference,
            ]
        )

    def compare():
        if not (egl_out / "native-egl.json").exists() or not (web_out / "web-egl.json").exists():
            raise SystemExit("Run the egl and web stages first.")
        run(
            [
                "node",
                HERE / "compare-qa.cjs",
                "--native",
                egl_out,
                "--web",
                web_out,
                "--out",
                comparison,
                "--reference",
                args.reference,
            ]
        )

    def core():
        binary = build("core", out, deps)
        command = [binary, "--out", out / "core-qa.json"]
        if not args.no_bench:
            command.append("--bench")
        run(command)

    try:
        if args.stage in ("core", "all"):
            core()
        if args.stage in ("egl", "all"):
            egl()
        if args.stage in ("web", "all"):
            web()
        if args.stage in ("compare", "all"):
            compare()
    except subprocess.CalledProcessError as error:
        sys.exit(error.returncode)
    print(f"\nNative QA ({args.stage}) outputs: {out}")
    if args.stage in ("egl", "all"):
        print(f"  EGL captures: {egl_out}/*.png + native-egl.json")
    if args.stage in ("web", "all"):
        print(f"  Web reference captures: {web_out}/*.png + web-egl.json")
    if args.stage in ("compare", "all"):
        print(f"  Comparison: {comparison}")
    if args.stage in ("core", "all"):
        print(f"  Core checks/benchmark: {out / 'core-qa.json'}")


if __name__ == "__main__":
    main()
