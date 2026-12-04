#!/usr/bin/env python3
"""Fail-closed acceptance gate for the vendored SoftPAL (sena-rs) runtime.

Cross-checks the committed ``libsena.so`` against its build manifest, the pinned
NDK 28.0.13004108 LLVM views (readelf/nm) and, optionally, the exact bytes in a
release APK's ``assets/engine-runtime/sena.zip.xz`` pack.

This gate is source-free: it proves artifact/provenance consistency and the
static Android ABI contract only. It does not rebuild the library, fetch the
upstream source, prove device behavior or certify commercial-game compatibility.
"""

import argparse
import hashlib
import io
import json
import lzma
import os
from pathlib import Path, PurePosixPath
import re
import subprocess
import sys
import zipfile

API_LEVEL = 26
PAGE_SIZE = 0x4000
NDK_VERSION = "28.0.13004108"
TARGET = "aarch64-linux-android"
RUNTIME = Path("engine/src/main/jniLibs/arm64-v8a/libsena.so")
PATCH_PREFIX = "tools/sena/patches/"
APK_RUNTIME_PACK = "assets/engine-runtime/sena.zip.xz"
APK_RUNTIME_LIBRARY = "libsena.so"
APK_LIB_ENTRY = "lib/arm64-v8a/libsena.so"
APPROVED_REPOSITORIES = frozenset({
    "https://github.com/Weiss-UltimateSavior/sena-rs",
    "https://github.com/xmoezzz/sena-rs",
})
# Any Rust/Android system dependencies outside this set are drift and need review.
SYSTEM_LIBRARIES = frozenset({
    "liblog.so", "libdl.so", "libandroid.so", "libaaudio.so", "libm.so", "libc.so",
})
# The complete sena_android_* Android ABI surface (platform/android .../sena.h).
SENA_ANDROID_EXPORTS = (
    "sena_android_init_context",
    "sena_android_create",
    "sena_android_set_native_messagebox_callback",
    "sena_android_submit_messagebox_result",
    "sena_android_step",
    "sena_android_resize",
    "sena_android_frame_rgba",
    "sena_android_frame_width",
    "sena_android_frame_height",
    "sena_android_frame_generation",
    "sena_android_set_surface",
    "sena_android_touch",
    "sena_android_destroy",
)
# Host hooks the Android host actually binds, including the local audio-mute patch.
REQUIRED_EXPORTS = SENA_ANDROID_EXPORTS + (
    "sena_host_set_audio_paused",
    "sena_host_key",
    "sena_host_mouse_button",
)


class ValidationError(ValueError):
    pass


def require(condition, message):
    if not condition:
        raise ValidationError(message)


def sha256(data):
    return hashlib.sha256(data).hexdigest()


def object_pairs(pairs):
    result = {}
    for key, value in pairs:
        require(key not in result, f"duplicate JSON key: {key}")
        result[key] = value
    return result


def read_manifest(path):
    value = json.loads(path.read_text(encoding="utf-8"), object_pairs_hook=object_pairs)
    require(isinstance(value, dict), "provenance must be a JSON object")
    return value


def hash_value(value, label):
    require(isinstance(value, str) and re.fullmatch(r"[0-9a-f]{64}", value),
            f"invalid SHA256: {label}")
    return value


def revision_value(manifest):
    values = [manifest[key] for key in ("source_revision", "upstream_commit") if key in manifest]
    require(values, "missing source_revision/upstream_commit")
    require(len(set(values)) == 1, "source_revision/upstream_commit disagree")
    require(re.fullmatch(r"[0-9a-f]{40}", str(values[0])) is not None,
            "source revision must be a full 40-character Git commit SHA")
    return values[0]


def local_patches(manifest):
    primary = manifest.get("local_patches")
    legacy = manifest.get("patches")
    require(primary is not None or legacy is not None, "missing local_patches list")
    if primary is not None and legacy is not None:
        require(primary == legacy, "local_patches/patches disagree")
    patches = primary if primary is not None else legacy
    require(isinstance(patches, list), "local_patches must be a list")
    return patches


def verify_patches(root, patches, revision, dirty):
    require(type(dirty) is bool, "missing/invalid dirty source provenance flag")
    if dirty is False:
        require(not patches, "clean source provenance cannot carry local_patches")
    entries, seen = [], set()
    for patch in patches:
        require(isinstance(patch, dict), "each local patch must be an object")
        name = patch.get("path")
        require(isinstance(name, str) and name, "local patch is missing a path")
        require("\\" not in name and "\0" not in name, f"unsafe local patch path: {name}")
        path = PurePosixPath(name)
        require(path.parts and not path.is_absolute()
                and all(part not in (".", "..") for part in path.parts),
                f"unsafe local patch path: {name}")
        require(name.startswith(PATCH_PREFIX),
                f"local patch must live under {PATCH_PREFIX}: {name}")
        require(name not in seen, f"duplicate local patch: {name}")
        seen.add(name)
        if "base_revision" in patch:
            require(patch["base_revision"] == revision,
                    f"local patch base revision differs from source revision: {name}")
        file = root / name
        require(file.is_file(), f"missing local patch file: {name}")
        expected = hash_value(patch.get("sha256"), name)
        actual = sha256(file.read_bytes())
        require(actual == expected, f"local patch SHA256 mismatch: {name}")
        entries.append({"path": name, "sha256": actual})
    return entries


def run(command):
    result = subprocess.run([str(part) for part in command], capture_output=True,
                            text=True, env={**os.environ, "LC_ALL": "C"}, timeout=120)
    require(result.returncode == 0,
            f"tool failed: {command[0]}: {result.stderr.strip()}")
    return result.stdout


def resolve_tools(ndk, host_tag, tool_bin):
    if tool_bin:
        directory = Path(tool_bin)
    else:
        require(ndk, "supply --ndk (or ANDROID_NDK_HOME / ANDROID_NDK_ROOT) or --tool-bin")
        root = Path(ndk) / "toolchains/llvm/prebuilt"
        if host_tag:
            directory = root / host_tag / "bin"
        else:
            hosts = list(root.glob("*/bin"))
            require(len(hosts) == 1, "ambiguous/missing NDK host; supply --host-tag")
            directory = hosts[0]
    suffix = ".exe" if os.name == "nt" else ""
    tools = {name: directory / ("llvm-" + name + suffix) for name in ("readelf", "nm")}
    for path in tools.values():
        require(path.is_file(), f"missing NDK tool: {path}")
    return tools


def require_pinned_ndk(ndk):
    properties = Path(ndk) / "source.properties"
    require(properties.is_file(), f"missing NDK source.properties: {ndk}")
    text = properties.read_text(encoding="utf-8")
    require(re.search(r"^Pkg\.Revision\s*=\s*" + re.escape(NDK_VERSION) + r"\s*$", text, re.M),
            f"static gate requires official NDK {NDK_VERSION}")


def parse_readelf_header(text):
    def field(label):
        values = re.findall(r"^\s*" + re.escape(label) + r":\s*(.+)$", text, re.M)
        require(len(values) == 1, f"readelf missing/duplicate {label}")
        return values[0].strip()

    require(field("Class") == "ELF64", "runtime is not ELF64")
    require(field("Machine") == "AArch64", "runtime is not AArch64")
    require(field("Data") == "2's complement, little endian", "runtime is not little endian")
    require(field("Type").startswith("DYN "), "runtime is not a shared object")
    require(field("OS/ABI") in ("UNIX - System V", "UNIX - GNU"),
            "unexpected runtime OS/ABI")


def parse_segments(text):
    segments = []
    for line in text.splitlines():
        match = re.match(r"^\s*(LOAD|GNU_RELRO)\s+"
                         r"(0x[0-9a-fA-F]+)\s+(0x[0-9a-fA-F]+)\s+"
                         r"(0x[0-9a-fA-F]+)\s+(0x[0-9a-fA-F]+)\s+"
                         r"(0x[0-9a-fA-F]+)\s+([RWE ]+)\s+(0x[0-9a-fA-F]+)\s*$", line)
        if match:
            kind, off, va, _pa, size, mem, _flags, align = match.groups()
            segments.append({"kind": kind, "offset": int(off, 16), "vaddr": int(va, 16),
                             "filesz": int(size, 16), "memsz": int(mem, 16),
                             "align": int(align, 16)})
        elif re.match(r"^\s*(LOAD|GNU_RELRO)\s", line):
            raise ValidationError(f"unrecognized program header: {line}")
    return segments


def segment_errors(segments):
    loads = [segment for segment in segments if segment["kind"] == "LOAD"]
    require(loads, "runtime has no LOAD segments")
    errors = []
    for index, segment in enumerate(loads):
        align = segment["align"]
        if align != PAGE_SIZE:
            errors.append(f"LOAD[{index}] p_align={align:#x}, expected {PAGE_SIZE:#x} (16 KB)")
        if (segment["vaddr"] - segment["offset"]) % max(align, 1):
            errors.append(f"LOAD[{index}] file/virtual addresses are not congruent")
        if segment["filesz"] > segment["memsz"]:
            errors.append(f"LOAD[{index}] filesz exceeds memsz")
    return errors


def parse_needed(text):
    needed = re.findall(r"\(NEEDED\)\s+Shared library:\s*\[([^\]]+)\]", text)
    require(len(needed) == len(set(needed)), "duplicate DT_NEEDED")
    require(len(needed) == len(re.findall(r"\(NEEDED\)", text)), "unparsed DT_NEEDED")
    return needed


def parse_android_api_notes(text):
    notes = []
    for match in re.finditer(r"Android\s+0x[0-9a-fA-F]+\s+NT_ANDROID_TYPE_IDENT\s*\n"
                             r"\s*description data:\s*([0-9a-fA-F ]+)", text):
        data = bytes.fromhex(match.group(1).replace(" ", ""))
        require(len(data) >= 4, "short Android API note")
        notes.append(int.from_bytes(data[:4], "little"))
    require(len(notes) == len(re.findall(r"NT_ANDROID_TYPE_IDENT", text)),
            "unparsed Android ident note")
    return notes


def parse_nm(text):
    symbols = {}
    for line in text.splitlines():
        if not line.strip():
            continue
        match = re.fullmatch(r"(\S+)\s+([A-Za-z?])(?:\s+[0-9a-fA-F]+){0,2}\s*", line)
        require(match is not None, f"unrecognized llvm-nm line: {line}")
        name, kind = match.groups()
        symbols[name] = kind
    require(symbols, "no dynamic symbols from llvm-nm")
    return symbols


def verify_provenance(manifest, library, root):
    require(library.is_file(), f"missing formal runtime: {library}; no skip is permitted")
    if "library" in manifest:
        require(manifest["library"] == library.name,
                f"manifest library name differs from {library.name}")
    if "abi" in manifest:
        require(manifest["abi"] == "arm64-v8a", "manifest ABI must be arm64-v8a")
    if "target" in manifest:
        require(manifest["target"] == TARGET, f"manifest target must be {TARGET}")
    require(manifest.get("api", manifest.get("api_level")) == API_LEVEL,
            f"manifest API must be {API_LEVEL}")
    if "ndk" in manifest:
        require(manifest["ndk"] == NDK_VERSION, f"manifest NDK must be {NDK_VERSION}")
    revision = revision_value(manifest)
    if "source_repository" in manifest:
        require(manifest["source_repository"] in APPROVED_REPOSITORIES,
                "unapproved source repository")
    dirty = manifest.get("dirty")
    patches = verify_patches(root, local_patches(manifest), revision, dirty)
    if dirty is True:
        require(patches, "dirty source provenance must list the applied local patches")

    data = library.read_bytes()
    size = manifest.get("library_bytes", manifest.get("size"))
    require(type(size) is int and size == len(data),
            f"runtime byte size differs from provenance: {len(data)} != {size}")
    expected_hash = hash_value(manifest.get("library_sha256", manifest.get("sha256")), "library")
    actual_hash = sha256(data)
    require(actual_hash == expected_hash, "runtime SHA256 differs from build provenance")
    if "load_segment_align" in manifest:
        require(manifest["load_segment_align"].lower() == hex(PAGE_SIZE),
                "manifest load_segment_align must be 0x4000")
    return {"data": data, "revision": revision, "dirty": dirty,
            "patches": patches, "library_sha256": actual_hash}


def verify_elf(library, tools, manifest):
    readelf = run([tools["readelf"], "-h", "-lW", "-dW", "-n", library])
    nm = run([tools["nm"], "--dynamic", "--extern-only", "--defined-only",
              "--format=posix", library])
    parse_readelf_header(readelf)
    segments = parse_segments(readelf)
    errors = segment_errors(segments)
    notes = parse_android_api_notes(readelf)
    if notes != [API_LEVEL]:
        errors.append(f"expected one Android API note {API_LEVEL}; got {notes}")
    needed = parse_needed(readelf)
    if len(needed) != len(set(needed)):
        errors.append("duplicate DT_NEEDED")
    for name in needed:
        if name not in SYSTEM_LIBRARIES:
            errors.append(f"DT_NEEDED is not an approved system library: {name}")
    if "needed" in manifest:
        if sorted(needed) != sorted(manifest["needed"]):
            errors.append(f"manifest DT_NEEDED differs from ELF: {manifest['needed']} != {needed}")

    symbols = parse_nm(nm)
    for name in REQUIRED_EXPORTS:
        if symbols.get(name) != "T":
            errors.append(f"missing/non-text ABI export: {name}")
    extras = sorted(name for name in symbols
                    if name.startswith("sena_android_") and name not in SENA_ANDROID_EXPORTS)
    if extras:
        errors.append(f"unexpected sena_android_* exports outside the ABI: {extras}")
    manifest_exports = manifest.get("exported_symbols")
    if manifest_exports is not None:
        require(isinstance(manifest_exports, list)
                and all(isinstance(name, str) for name in manifest_exports),
                "manifest exported_symbols must be a string list")
        missing = sorted(set(manifest_exports) - set(symbols))
        if missing:
            errors.append(f"manifest exports absent from ELF: {missing}")
        declared_android = sorted(name for name in manifest_exports
                                  if name.startswith("sena_android_"))
        if declared_android != sorted(SENA_ANDROID_EXPORTS):
            errors.append("manifest sena_android_* exports differ from the pinned ABI")

    return {"readelf": readelf, "nm": nm, "errors": errors,
            "segments": segments, "needed": needed, "android_api_notes": notes}


def verify_apk(apk, data):
    raw = apk.read_bytes()
    with zipfile.ZipFile(io.BytesIO(raw)) as archive:
        names = archive.namelist()
        require(APK_LIB_ENTRY not in names,
                f"{APK_LIB_ENTRY} must not enter APK lib/; ship it through {APK_RUNTIME_PACK}")
        require(APK_RUNTIME_PACK in names,
                f"missing packaged SoftPAL runtime pack: {APK_RUNTIME_PACK}")
        member = archive.read(APK_RUNTIME_PACK)
    inner = zipfile.ZipFile(io.BytesIO(lzma.decompress(member)))
    require(APK_RUNTIME_LIBRARY in inner.namelist(),
            f"missing {APK_RUNTIME_LIBRARY} inside {APK_RUNTIME_PACK}")
    packaged = inner.read(APK_RUNTIME_LIBRARY)
    require(packaged == data, "packaged libsena.so differs from the verified runtime bytes")
    return {"apk_sha256": sha256(raw), "runtime_pack": APK_RUNTIME_PACK,
            "runtime_sha256": sha256(packaged)}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--library", type=Path, default=RUNTIME)
    parser.add_argument("--provenance", type=Path,
                        help="defaults to <library>.provenance.json")
    parser.add_argument("--local-static", action="store_true", required=True,
                        help="required: source-free artifact/ELF acceptance scope")
    parser.add_argument("--ndk", default=os.environ.get("ANDROID_NDK_HOME")
                        or os.environ.get("ANDROID_NDK_ROOT"))
    parser.add_argument("--host-tag", help="e.g. linux-x86_64, darwin-x86_64, windows-x86_64")
    parser.add_argument("--tool-bin", help="explicit NDK LLVM bin directory")
    parser.add_argument("--apk", type=Path,
                        help="also verify the exact bytes inside the APK sena runtime pack")
    parser.add_argument("--report", type=Path, help="write JSON evidence; otherwise stdout")
    args = parser.parse_args()

    root = Path(__file__).resolve().parents[2]
    library = args.library
    if not library.is_absolute():
        library = root / library
    provenance = args.provenance or library.with_name(library.stem + ".provenance.json")
    if not provenance.is_absolute():
        provenance = root / provenance
    report = {"schema": 1, "scope": "sena-local-static-provenance-elf",
              "status": "failed", "errors": [],
              "not_verified": ["source reproduction/build attestation", "device/API runtime behavior",
                               "audio/video/game compatibility", "APK ZIP alignment"]}
    try:
        require(library.is_file(), f"missing formal runtime: {library}; no skip is permitted")
        require(provenance.is_file(),
                f"missing provenance manifest: {provenance}; generate it next to the runtime")
        manifest = read_manifest(provenance)
        report["provenance_sha256"] = sha256(provenance.read_bytes())
        verified = verify_provenance(manifest, library, root)
        report.update(source_revision=verified["revision"], dirty=verified["dirty"],
                      local_patches=verified["patches"],
                      library_bytes=len(verified["data"]),
                      library_sha256=verified["library_sha256"])
        tools = resolve_tools(args.ndk, args.host_tag, args.tool_bin)
        if args.ndk:
            require_pinned_ndk(args.ndk)
        report["tool_versions"] = {key: run([path, "--version"]).strip()
                                   for key, path in tools.items()}
        elf = verify_elf(library, tools, manifest)
        report["segments"] = elf["segments"]
        report["needed"] = elf["needed"]
        report["android_api_notes"] = elf["android_api_notes"]
        report["required_exports"] = list(REQUIRED_EXPORTS)
        report["errors"].extend(elf["errors"])
        if args.apk:
            report["apk"] = verify_apk(args.apk, verified["data"])
    except (ValidationError, KeyError, TypeError, OSError, UnicodeError,
            subprocess.SubprocessError, zipfile.BadZipFile, lzma.LZMAError) as error:
        report["errors"].append(str(error))
    report["status"] = "passed" if not report["errors"] else "failed"
    output = json.dumps(report, ensure_ascii=False, indent=2) + "\n"
    if args.report:
        args.report.write_text(output, encoding="utf-8")
    else:
        sys.stdout.write(output)
    if report["status"] != "passed":
        print("SoftPAL provenance gate failed: " + "; ".join(report["errors"]), file=sys.stderr)
    else:
        print(f"SoftPAL provenance gate passed: {library.name} "
              f"sha256={report['library_sha256']} bytes={report['library_bytes']}", file=sys.stderr)
    return 0 if report["status"] == "passed" else 1


if __name__ == "__main__":
    sys.exit(main())
