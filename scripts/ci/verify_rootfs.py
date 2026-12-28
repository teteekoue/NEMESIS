#!/usr/bin/env python3
"""Host-side verification that every 32-bit rootfs NEMESIS can download is intact.

This runs on a plain Linux CI runner (not on Android). For each of the four
combinations the app supports on 32-bit hardware -- Alpine/x86, Alpine/armhf,
Debian/i686, Debian/arm -- it:

  1. rebuilds the exact download URL with the same code the app uses
     (``proot_runtime._archive_url`` + the pinned ``SPECS`` checksums),
  2. downloads the archive over HTTPS,
  3. verifies its SHA-256 against the checksum pinned in the app, and
  4. inspects the tarball: ``/etc`` marker files of the right distribution and
     an ELF ``busybox``/``dash`` whose machine matches the target ABI.

It then checks, from the official package repositories only, that every
package in ``proot_runtime.PACKAGES`` exists in the Alpine v3.22 indices
(``x86`` and ``armhf``) and in the Debian trixie indices (``binary-i386``
and ``binary-armhf``). Together with the emulator run this proves the
download/install sources the app uses on-device are reachable and complete.

Exit code is non-zero if any check fails. A JSON summary is written to
``--output`` when given.
"""
import argparse
import gzip
import hashlib
import io
import json
import sys
import tarfile
import time
import urllib.request
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "app" / "src" / "main" / "python"))

import proot_runtime as rt  # noqa: E402

USER_AGENT = {"User-Agent": "NEMESIS-Android/PRoot-CI", "Accept-Encoding": "identity"}
ELF_MACHINE = {"x86": 3, "armeabi-v7a": 40, "arm64-v8a": 183}


def download(url, dest, timeout=180, attempts=3):
    last = None
    for attempt in range(1, attempts + 1):
        try:
            req = urllib.request.Request(url, headers=USER_AGENT)
            digest = hashlib.sha256()
            with urllib.request.urlopen(req, timeout=timeout) as resp, open(dest, "wb") as out:
                while True:
                    chunk = resp.read(1024 * 1024)
                    if not chunk:
                        break
                    out.write(chunk)
                    digest.update(chunk)
            return digest.hexdigest()
        except Exception as exc:  # noqa: BLE001 - reported, then retried
            last = exc
            print("  download attempt %d failed for %s: %s" % (attempt, url, exc), flush=True)
            time.sleep(5 * attempt)
    raise RuntimeError("download failed after %d attempts: %s (%s)" % (attempts, url, last))


def download_bytes(url, timeout=120, attempts=3):
    last = None
    for attempt in range(1, attempts + 1):
        try:
            req = urllib.request.Request(url, headers=USER_AGENT)
            with urllib.request.urlopen(req, timeout=timeout) as resp:
                return resp.read()
        except Exception as exc:  # noqa: BLE001
            last = exc
            time.sleep(5 * attempt)
    raise RuntimeError("download failed: %s (%s)" % (url, last))


def elf_machine(data):
    if len(data) < 20 or data[:4] != b"\x7fELF" or data[5] not in (1, 2):
        return None  # not a little-endian ELF (1=32-bit, 2=64-bit)
    return int.from_bytes(data[18:20], "little")


def check_rootfs(distro, abi, workdir):
    spec = rt.SPECS[distro]
    arch, expected_sha = spec["arches"][abi]
    url, filename = rt._archive_url(distro, spec, arch)
    print("[%s/%s] %s" % (distro, abi, url), flush=True)
    archive = workdir / filename
    actual_sha = download(url, archive)
    if actual_sha.lower() != expected_sha.lower():
        raise RuntimeError("SHA-256 mismatch: got %s expected %s" % (actual_sha, expected_sha))
    print("  SHA-256 OK (%s bytes)" % archive.stat().st_size, flush=True)

    strip = spec["strip"]
    names = {}
    with tarfile.open(str(archive), spec["mode"]) as tf:
        for member in tf.getmembers():
            parts = [p for p in member.name.split("/") if p not in ("", ".")]
            if len(parts) <= strip:
                continue
            names["/".join(parts[strip:])] = member

    def member_text(suffix):
        for name, member in names.items():
            if name.endswith(suffix) and member.isfile():
                with tarfile.open(str(archive), spec["mode"]) as tf:
                    stream = tf.extractfile(member)
                    if stream is not None:
                        return stream.read().decode("utf-8", "replace")
        return None

    if distro == "alpine":
        release = member_text("etc/alpine-release")
        if release is None or rt.ALPINE_VERSION not in release:
            raise RuntimeError("etc/alpine-release missing or wrong version: %r" % release)
    else:
        os_release = member_text("etc/os-release")
        if os_release is None or "VERSION_CODENAME=trixie" not in os_release:
            raise RuntimeError("etc/os-release missing trixie marker")
    print("  distribution marker OK", flush=True)

    expected_machine = ELF_MACHINE[abi]
    checked = []
    for suffix in ("bin/busybox", "bin/dash", "usr/bin/dash", "bin/sh"):
        for name, member in names.items():
            if name.endswith(suffix) and member.isfile():
                with tarfile.open(str(archive), spec["mode"]) as tf:
                    stream = tf.extractfile(member)
                    data = stream.read(64) if stream is not None else b""
                machine = elf_machine(data)
                if machine is not None:
                    checked.append((name, machine))
                    break
        if checked:
            break
    if not checked:
        raise RuntimeError("no regular-file ELF shell/busybox found in rootfs")
    name, machine = checked[0]
    if machine != expected_machine:
        raise RuntimeError("ELF machine of %s is %s, expected %s for ABI %s"
                           % (name, machine, expected_machine, abi))
    print("  ELF shell OK: %s machine=%d (%s)" % (name, machine, abi), flush=True)
    archive.unlink(missing_ok=True)
    return {"distro": distro, "abi": abi, "arch": arch, "url": url,
            "sha256": actual_sha, "elf": name, "elf_machine": machine}


def alpine_packages(arch):
    found = set()
    for repo in ("main", "community"):
        url = "https://dl-cdn.alpinelinux.org/alpine/v3.22/%s/%s/APKINDEX.tar.gz" % (repo, arch)
        raw = download_bytes(url)
        with tarfile.open(fileobj=io.BytesIO(raw), mode="r:gz") as tf:
            member = next(m for m in tf.getmembers() if m.name.endswith("APKINDEX"))
            text = tf.extractfile(member).read().decode("utf-8", "replace")
        for line in text.splitlines():
            if line.startswith("P:"):
                found.add(line[2:].strip())
    return found


def debian_packages(binary_arch):
    url = "http://deb.debian.org/debian/dists/trixie/main/binary-%s/Packages.gz" % binary_arch
    text = gzip.decompress(download_bytes(url)).decode("utf-8", "replace")
    found = set()
    for line in text.splitlines():
        if line.startswith("Package:"):
            found.add(line.split(":", 1)[1].strip())
    return found


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--output", default="")
    parser.add_argument("--workdir", default="")
    args = parser.parse_args()
    workdir = Path(args.workdir) if args.workdir else Path("/tmp/nemesis-rootfs-check")
    workdir.mkdir(parents=True, exist_ok=True)

    results = {"rootfs": [], "repositories": []}
    failures = []

    for distro, abi in (("alpine", "x86"), ("alpine", "armeabi-v7a"), ("alpine", "arm64-v8a"),
                        ("debian", "x86"), ("debian", "armeabi-v7a"), ("debian", "arm64-v8a")):
        try:
            results["rootfs"].append(check_rootfs(distro, abi, workdir))
        except Exception as exc:  # noqa: BLE001
            failures.append("%s/%s: %s" % (distro, abi, exc))
            print("FAIL %s/%s: %s" % (distro, abi, exc), flush=True)

    for arch, abi in (("x86", "x86"), ("armhf", "armeabi-v7a"), ("aarch64", "arm64-v8a")):
        try:
            available = alpine_packages(arch)
            missing = [p for p in rt.PACKAGES["alpine"] if p not in available]
            if missing:
                raise RuntimeError("missing Alpine packages for %s: %s" % (arch, ", ".join(missing)))
            print("[alpine/%s] all %d packages present in official v3.22 indices"
                  % (abi, len(rt.PACKAGES["alpine"])), flush=True)
            results["repositories"].append({"distro": "alpine", "abi": abi, "missing": []})
        except Exception as exc:  # noqa: BLE001
            failures.append("alpine/%s index: %s" % (abi, exc))
            print("FAIL alpine/%s index: %s" % (abi, exc), flush=True)

    for binary_arch, abi in (("i386", "x86"), ("armhf", "armeabi-v7a"), ("arm64", "arm64-v8a")):
        try:
            available = debian_packages(binary_arch)
            missing = [p for p in rt.PACKAGES["debian"] if p not in available]
            if missing:
                raise RuntimeError("missing Debian packages for %s: %s" % (binary_arch, ", ".join(missing)))
            print("[debian/%s] all %d packages present in official trixie indices (binary-%s)"
                  % (abi, len(rt.PACKAGES["debian"]), binary_arch), flush=True)
            results["repositories"].append({"distro": "debian", "abi": abi, "missing": []})
        except Exception as exc:  # noqa: BLE001
            failures.append("debian/%s index: %s" % (abi, exc))
            print("FAIL debian/%s index: %s" % (abi, exc), flush=True)

    results["ok"] = not failures
    results["failures"] = failures
    if args.output:
        Path(args.output).write_text(json.dumps(results, indent=2, ensure_ascii=False) + "\n",
                                      encoding="utf-8")
    if failures:
        print("\nROOTFS VERIFICATION FAILED (%d):" % len(failures))
        for failure in failures:
            print(" -", failure)
        return 1
    print("\nROOTFS VERIFICATION OK: Alpine + Debian downloadable and complete for x86, armeabi-v7a and arm64-v8a")
    return 0


if __name__ == "__main__":
    sys.exit(main())
