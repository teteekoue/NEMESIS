#!/usr/bin/env python3
"""Verify that a built APK is a pure single-ABI APK (armeabi-v7a, x86 or arm64-v8a).

Checks (stdlib only, plus ``aapt2``/``apksigner`` from the Android SDK when
available):

  * the APK contains native libraries for exactly the expected ABI
    (``armeabi-v7a`` or ``x86``) and for no other ABI;
  * every bundled ``.so`` is a 32-bit ELF of that ABI's machine
    (ARM=40, Intel x86=3) -- this catches any 64-bit/ARM64 leak;
  * the PRoot payload (libproot, libproot-loader, libtalloc,
    libandroid-shmem) and the Chaquopy Python libraries are present;
  * ``aapt2 dump badging`` reports the expected package, version and a
    single-entry ``native-code`` list;
  * ``apksigner verify`` passes and the signer certificate SHA-256 is
    reported (and written to the JSON summary).

Exit code is non-zero on the first failing category; all problems found are
printed before exiting.
"""
import argparse
import hashlib
import json
import os
import shutil
import subprocess
import sys
import zipfile
from pathlib import Path

ELF_EXPECTED = {"armeabi-v7a": (1, 40), "x86": (1, 3), "arm64-v8a": (2, 183)}
REQUIRED_LIBS = ("libproot.so", "libproot-loader.so", "libtalloc.so", "libandroid-shmem.so")


def sha256_file(path):
    digest = hashlib.sha256()
    with open(path, "rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def find_tool(name):
    found = shutil.which(name)
    if found:
        return found
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT") or ""
    if sdk:
        candidates = sorted(Path(sdk, "build-tools").glob("*/" + name), reverse=True)
        if candidates:
            return str(candidates[0])
    return None


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--apk", required=True)
    parser.add_argument("--abi", required=True, choices=sorted(ELF_EXPECTED))
    parser.add_argument("--package", default="com.nemesis.apk")
    parser.add_argument("--version-code", default="")
    parser.add_argument("--version-name", default="")
    parser.add_argument("--output", default="")
    args = parser.parse_args()

    apk = Path(args.apk)
    failures = []
    summary = {"apk": apk.name, "abi": args.abi, "sha256": sha256_file(apk),
               "size": apk.stat().st_size}

    with zipfile.ZipFile(apk) as zf:
        names = zf.namelist()
        lib_abis = sorted({n.split("/")[1] for n in names
                           if n.startswith("lib/") and len(n.split("/")) > 2})
        summary["lib_abis"] = lib_abis
        if lib_abis != [args.abi]:
            failures.append("lib/ ABIs are %s, expected exactly [%s]" % (lib_abis, args.abi))

        expected_class, expected_machine = ELF_EXPECTED[args.abi]
        so_names = [n for n in names if n.startswith("lib/%s/" % args.abi) and n.endswith(".so")]
        summary["native_libs"] = len(so_names)
        for name in so_names:
            with zf.open(name) as stream:
                header = stream.read(20)
            if len(header) < 20 or header[:4] != b"\x7fELF":
                failures.append("%s is not an ELF file" % name)
                continue
            elf_class = header[4]
            machine = int.from_bytes(header[18:20], "little")
            if (elf_class, machine) != (expected_class, expected_machine):
                failures.append("%s is ELF class=%s machine=%s, expected class=%s machine=%s"
                                % (name, elf_class, machine, expected_class, expected_machine))

        present = {Path(n).name for n in so_names}
        for lib in REQUIRED_LIBS:
            if lib not in present:
                failures.append("required PRoot library missing: lib/%s/%s" % (args.abi, lib))
        if not any("python" in n.lower() for n in so_names):
            failures.append("no Chaquopy/Python native library found under lib/%s/" % args.abi)
        if "AndroidManifest.xml" not in names:
            failures.append("AndroidManifest.xml missing")
        if not any(n.startswith("classes") and n.endswith(".dex") for n in names):
            failures.append("no dex file found")

    aapt2 = find_tool("aapt2")
    if aapt2:
        out = subprocess.run([aapt2, "dump", "badging", str(apk)],
                             capture_output=True, text=True, timeout=120)
        badging = out.stdout or ""
        if out.returncode != 0:
            failures.append("aapt2 dump badging failed: %s" % out.stderr.strip()[:300])
        else:
            first = badging.splitlines()[0] if badging.splitlines() else ""
            summary["badging_package_line"] = first
            if ("package: name='%s'" % args.package) not in first:
                failures.append("unexpected package line: %s" % first)
            if args.version_code and ("versionCode='%s'" % args.version_code) not in first:
                failures.append("versionCode mismatch in: %s" % first)
            if args.version_name and ("versionName='%s'" % args.version_name) not in first:
                failures.append("versionName mismatch in: %s" % first)
            native_lines = [l for l in badging.splitlines() if l.startswith("native-code:")]
            summary["native_code"] = native_lines[0] if native_lines else ""
            if native_lines and ("'%s'" % args.abi) not in native_lines[0]:
                failures.append("native-code does not list %s: %s" % (args.abi, native_lines[0]))
            if any(("'%s'" % other) in (native_lines[0] if native_lines else "")
                   for other in ELF_EXPECTED if other != args.abi):
                failures.append("native-code leaks another 32-bit ABI: %s" % native_lines[0])
            for token in ("'arm64-v8a'", "'x86_64'"):
                if token == "'%s'" % args.abi:
                    continue
                if token in summary["native_code"]:
                    failures.append("native-code leaks other 64-bit ABI %s" % token)

    apksigner = find_tool("apksigner")
    if apksigner:
        out = subprocess.run([apksigner, "verify", "--verbose", "--print-certs", str(apk)],
                             capture_output=True, text=True, timeout=180)
        text = (out.stdout or "") + (out.stderr or "")
        if out.returncode != 0:
            failures.append("apksigner verify failed: %s" % text.strip()[:400])
        for line in text.splitlines():
            if "certificate SHA-256 digest:" in line:
                summary["cert_sha256"] = line.rsplit(":", 1)[-1].strip()
            if "certificate SHA-1 digest:" in line:
                summary["cert_sha1"] = line.rsplit(":", 1)[-1].strip()
        summary["v2_scheme"] = "v2 scheme: true" in text

    summary["ok"] = not failures
    summary["failures"] = failures
    print(json.dumps(summary, indent=2, ensure_ascii=False))
    if args.output:
        Path(args.output).write_text(json.dumps(summary, indent=2, ensure_ascii=False) + "\n",
                                      encoding="utf-8")
    if failures:
        print("APK VERIFICATION FAILED for %s:" % apk, file=sys.stderr)
        for failure in failures:
            print(" -", failure, file=sys.stderr)
        return 1
    print("APK VERIFICATION OK: %s is a pure %s APK" % (apk.name, args.abi))
    return 0


if __name__ == "__main__":
    sys.exit(main())
