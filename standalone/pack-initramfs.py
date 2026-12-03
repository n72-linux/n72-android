#!/usr/bin/env python3
"""Repack initramfs-n72.cpio.gz into initramfs-android.cpio.gz replacing only /init."""
import gzip
import os
import struct
import sys

def read_newc_entries(raw: bytes):
    pos = 0
    entries = []
    while pos + 110 <= len(raw):
        hdr = raw[pos:pos + 110]
        if hdr[:6] != b"070701":
            raise ValueError(f"bad cpio magic at {pos}: {hdr[:6]!r}")
        fields = [int(hdr[6 + i * 8:14 + i * 8], 16) for i in range(13)]
        ino, mode, uid, gid, nlink, mtime, filesize, devmajor, devminor, rdevmajor, rdevminor, namesize, check = fields
        pos += 110
        name = raw[pos:pos + namesize - 1].decode("utf-8", "replace")
        pos = (pos + namesize + 3) & ~3
        data = raw[pos:pos + filesize]
        pos = (pos + filesize + 3) & ~3
        if name == "TRAILER!!!":
            break
        entries.append((ino, mode, uid, gid, nlink, mtime, devmajor, devminor, rdevmajor, rdevminor, name, data))
    return entries

def pack_newc(entries) -> bytes:
    out = bytearray()
    for ino, mode, uid, gid, nlink, mtime, devmajor, devminor, rdevmajor, rdevminor, name, data in entries:
        nb = name.encode("utf-8") + b"\x00"
        hdr = (
            f"070701"
            f"{ino:08x}{mode:08x}{uid:08x}{gid:08x}{nlink:08x}{mtime:08x}"
            f"{len(data):08x}{devmajor:08x}{devminor:08x}{rdevmajor:08x}{rdevminor:08x}"
            f"{len(nb):08x}{0:08x}"
        ).encode("ascii")
        out.extend(hdr)
        out.extend(nb)
        while len(out) & 3:
            out.append(0)
        out.extend(data)
        while len(out) & 3:
            out.append(0)
    trailer = b"TRAILER!!!\x00"
    hdr = f"070701{'0'*48}{0:08x}{'0'*32}{len(trailer):08x}{0:08x}".encode("ascii")
    # Match standard cpio trailer nlink=1
    hdr = f"070701{0:08x}{0:08x}{0:08x}{0:08x}{1:08x}{0:08x}{0:08x}{0:08x}{0:08x}{0:08x}{0:08x}{len(trailer):08x}{0:08x}".encode("ascii")
    out.extend(hdr)
    out.extend(trailer)
    while len(out) & 3:
        out.append(0)
    # 512-byte block pad
    while len(out) & 511:
        out.append(0)
    return bytes(out)

def main():
    base_dir = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
    src_cpio_gz = os.path.join(base_dir, "out/kx/initramfs-n72.cpio.gz")
    init_script = os.path.join(base_dir, "standalone/init-android")
    out_cpio_gz = os.path.join(base_dir, "out/kx/initramfs-android.cpio.gz")

    with gzip.open(src_cpio_gz, "rb") as f:
        raw = f.read()
    with open(init_script, "rb") as f:
        init_data = f.read()

    entries = read_newc_entries(raw)
    replaced = False
    new_entries = []
    for ent in entries:
        ino, mode, uid, gid, nlink, mtime, devmajor, devminor, rdevmajor, rdevminor, name, data = ent
        if name == "init":
            new_entries.append((ino, 0o100755, 0, 0, 1, mtime, devmajor, devminor, rdevmajor, rdevminor, name, init_data))
            replaced = True
        else:
            new_entries.append(ent)
    if not replaced:
        raise RuntimeError("did not find 'init' entry in base initramfs")

    packed = pack_newc(new_entries)
    with gzip.open(out_cpio_gz, "wb", compresslevel=9) as f:
        f.write(packed)
    print(f"Packed {out_cpio_gz}: {len(new_entries)} entries, {os.path.getsize(out_cpio_gz)} bytes")

if __name__ == "__main__":
    main()
