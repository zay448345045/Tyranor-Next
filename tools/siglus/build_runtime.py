#!/usr/bin/env python3
"""Build the current upstream Android runtime and verify its packaged bytes."""

import argparse
import hashlib
import io
import json
import lzma
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[2]
UPSTREAM = "https://github.com/xmoezzz/siglus_rs"
BRANCH = "main"
TARGET = "aarch64-linux-android"
API = 26
NDK_VERSION = "28.0.13004108"
RUST = "1.96.0"
CARGO_NDK = "cargo-ndk 4.1.2"
LIBRARY = "libsiglus.so"
PROVENANCE = "siglus-provenance.json"
ASSET = "assets/engine-runtime/siglus.zip.xz"
ABI_CHECK = Path(__file__).with_name("check_abi.rs").resolve()


def require(condition, message):
    if not condition:
        raise ValueError(message)


def output(*command, cwd=None):
    return subprocess.check_output(command, cwd=cwd, text=True).strip()


def sha256(data):
    return hashlib.sha256(data).hexdigest()


def required_symbols():
    bridges = ROOT / "engine/src/main/cpp"
    required = {
        name
        for bridge in ("siglus_bridge.cpp", "games_bridge.cpp")
        for name in re.findall(r'\bload_symbol\("(\w+)"\)', (bridges / bridge).read_text(encoding="utf-8"))
    }
    checked = set(re.findall(r"=\s*((?:siglus_|game_)\w+);", ABI_CHECK.read_text(encoding="utf-8")))
    require(required and required == checked,
            f"Rust ABI check and JNI bridges differ: missing {sorted(required - checked)}, "
            f"extra {sorted(checked - required)}")
    return required


def check_elf(library, ndk, required):
    hosts = list((ndk / "toolchains/llvm/prebuilt").glob("*/bin"))
    require(len(hosts) == 1, f"expected one NDK LLVM tool directory under {ndk}")
    suffix = ".exe" if os.name == "nt" else ""
    nm = hosts[0] / f"llvm-nm{suffix}"
    readelf = hosts[0] / f"llvm-readelf{suffix}"
    headers = output(readelf, "-h", "-lW", "-dW", "-n", library)
    require(re.search(r"Class:\s+ELF64", headers) and re.search(r"Type:\s+DYN\b", headers)
            and re.search(r"Data:.*little endian", headers)
            and re.search(r"Machine:\s+AArch64", headers), "expected a little-endian ELF64/AArch64 shared object")
    notes = re.findall(r"NT_ANDROID_TYPE_IDENT\s+description data:\s*((?:[0-9a-fA-F]{2} ){3}[0-9a-fA-F]{2})",
                       headers)
    require(notes and [int.from_bytes(bytes.fromhex(note), "little") for note in notes] == [API],
            f"expected one Android API {API} note, got {notes}")
    loads = [line.split() for line in headers.splitlines() if line.lstrip().startswith("LOAD ")]
    page_size = 16 * 1024
    require(loads and all(int(load[-1], 0) >= page_size
                          and int(load[1], 0) % page_size == int(load[2], 0) % page_size for load in loads),
            "expected 16 KiB aligned PT_LOAD segments")

    symbols = {}
    for line in output(nm, "-D", "--extern-only", "--format=posix", library).splitlines():
        name, kind, *_ = line.split()
        symbols[name] = kind
    missing = {symbol for symbol in required if symbols.get(symbol) != "T"}
    require(not missing, f"missing dynamic function exports: {', '.join(sorted(missing))}")

    needed = re.findall(r"\(NEEDED\).*?\[([^\]]+)\]", headers)
    require(len(needed) == headers.count("(NEEDED)") and needed, "invalid DT_NEEDED")
    require("(RPATH)" not in headers and "(RUNPATH)" not in headers, "unexpected ELF library search path")
    stub_dir = hosts[0].parent / "sysroot/usr/lib" / TARGET / str(API)
    system_symbols = set()
    for name in needed:
        stub = stub_dir / name
        require(re.fullmatch(r"lib[\w.+-]+\.so", name) and stub.is_file(),
                f"DT_NEEDED {name} is not an Android API {API} system library")
        for line in output(nm, "-D", "--defined-only", "--format=just-symbols", stub).splitlines():
            system_symbols.add(line.replace("@@", "@"))
            if "@@" in line:
                system_symbols.add(line.split("@@", 1)[0])
    unresolved = {name for name, kind in symbols.items() if kind == "U"} - system_symbols
    require(not unresolved, f"unresolved strong imports on API {API}: {', '.join(sorted(unresolved))}")
    return {"needed": sorted(needed), "requiredExports": sorted(required)}


def build(directory, ndk):
    required = required_symbols()
    ndk = ndk.resolve(strict=True)
    require(re.search(rf"^Pkg\.Revision\s*=\s*{re.escape(NDK_VERSION)}\s*$",
                      (ndk / "source.properties").read_text(encoding="utf-8"), re.M), f"expected NDK {NDK_VERSION}")
    rustc = output("rustc", "--version")
    require(rustc.startswith(f"rustc {RUST} "), f"expected rustc {RUST}, got {rustc}")
    require(output("cargo", "ndk", "--version") == CARGO_NDK, f"expected {CARGO_NDK}")
    directory.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="siglus-build-", dir=directory.parent) as work:
        work = Path(work).resolve()
        source = work / "source"
        subprocess.run(["git", "clone", "--depth=1", "--single-branch", "--branch", BRANCH,
                        UPSTREAM, source], check=True)
        revision = output("git", "rev-parse", "HEAD", cwd=source)
        lock_hash = sha256((source / "Cargo.lock").read_bytes())
        # Compile the type assertions as part of the same library. They add no callable code.
        abi_check = ABI_CHECK.read_bytes()
        launcher = source / "crates/game_launcher/src"
        (launcher / "tyranor_abi_check.rs").write_bytes(abi_check)
        with (launcher / "lib.rs").open("a", encoding="utf-8") as library_source:
            library_source.write('\n#[cfg(target_os = "android")]\nmod tyranor_abi_check;\n')
        print(f"Building {UPSTREAM}@{revision}", flush=True)
        target_dir = work / "target"
        subprocess.run(["cargo", "ndk", "-t", "arm64-v8a", "--platform", str(API),
                        "build", "--release", "--locked", "-p", "game_launcher", "--lib"],
                       cwd=source, check=True,
                       env={**os.environ, "ANDROID_NDK_HOME": str(ndk), "CARGO_TARGET_DIR": str(target_dir)})
        release = target_dir / TARGET / "release"
        library = release / "libgame_launcher.so"
        provenance = {
            "source": UPSTREAM, "ref": f"refs/heads/{BRANCH}", "revision": revision,
            "cargoLockSha256": lock_hash, "abiCheckSha256": sha256(abi_check), "rustc": rustc,
            "cargoNdk": CARGO_NDK, "ndkVersion": NDK_VERSION, "target": TARGET, "androidApi": API,
            "sha256": sha256(library.read_bytes()), **check_elf(library, ndk, required),
        }
        shutil.copyfile(library, work / LIBRARY)
        (work / PROVENANCE).write_text(json.dumps(provenance, indent=2) + "\n", encoding="utf-8")
        # Publish only after both the compiled ABI and the shared object pass.
        (work / LIBRARY).replace(directory / LIBRARY)
        (work / PROVENANCE).replace(directory / PROVENANCE)
        print(f"Verified {len(provenance['requiredExports'])} exports, SHA-256 {provenance['sha256']}")


def verify_apks(directory, apks):
    library = (directory / LIBRARY).read_bytes()
    provenance = json.loads((directory / PROVENANCE).read_text(encoding="utf-8"))
    require(sha256(library) == provenance["sha256"], "runtime bytes differ from build provenance")
    require(apks, "no APKs to verify")
    for apk in apks:
        with ZipFile(apk) as package:
            names = package.namelist()
            require(names.count(ASSET) == 1, f"{apk}: expected exactly one {ASSET}")
            require(not any(name.startswith("lib/") and name.endswith(f"/{LIBRARY}") for name in names),
                    f"{apk}: unexpected copy of {LIBRARY} under lib/")
            with ZipFile(io.BytesIO(lzma.decompress(package.read(ASSET)))) as pack:
                require(pack.namelist() == [LIBRARY] and pack.read(LIBRARY) == library,
                        f"{apk}: runtime pack differs from the verified build")
        print(f"{apk}: siglus_rs {provenance['revision']} ({provenance['sha256']})")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, default=ROOT / "build/siglus-runtime")
    commands = parser.add_subparsers(dest="command", required=True)
    build_parser = commands.add_parser("build")
    build_parser.add_argument("--ndk", type=Path, default=os.environ.get("ANDROID_NDK_HOME"),
                              required=not os.environ.get("ANDROID_NDK_HOME"))
    verify_parser = commands.add_parser("verify-apks")
    verify_parser.add_argument("apks", type=Path, nargs="+")
    args = parser.parse_args()
    try:
        if args.command == "build":
            build(args.output.resolve(), args.ndk)
        else:
            verify_apks(args.output, args.apks)
    except (OSError, ValueError, subprocess.CalledProcessError) as error:
        parser.exit(1, f"Siglus runtime: {error}\n")


if __name__ == "__main__":
    main()
