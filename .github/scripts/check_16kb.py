#!/usr/bin/env python3
"""Fails if a 64-bit native library in an APK/AAB is not aligned for 16 KB memory pages."""
import struct
import sys
import zipfile

PAGE = 16384
PT_LOAD = 1


def min_load_alignment(elf: bytes) -> int:
    phoff = struct.unpack_from("<Q", elf, 32)[0]
    entsize, count = struct.unpack_from("<HH", elf, 54)
    headers = [phoff + i * entsize for i in range(count)]
    return min(struct.unpack_from("<Q", elf, h + 48)[0]
               for h in headers if struct.unpack_from("<I", elf, h)[0] == PT_LOAD)


bad = 0
with zipfile.ZipFile(sys.argv[1]) as archive:
    libs = [n for n in archive.namelist()
            if n.endswith(".so") and ("/arm64-v8a/" in n or "/x86_64/" in n)]
    for name in libs:
        align = min_load_alignment(archive.read(name))
        ok = align >= PAGE
        bad += not ok
        print(f"{'ok  ' if ok else 'FAIL'} {align:>6} {name}")
print(f"{len(libs)} libraries checked, {bad} not 16 KB compatible")
sys.exit(1 if bad else 0)
