#!/usr/bin/env python3
"""Removes the j$ (core library desugaring) classes from a test APK.

A release test APK brings its own copy, cut down to what the tests use. Android looks there first,
so the app then misses what only the app uses. Without the copy both use the one of the app.
"""
import collections
import hashlib
import struct
import sys
import zipfile
import zlib

CLASS_DEF_SIZE = 32
TYPE_CLASS_DEF = 0x0006
source, target = sys.argv[1:3]


def u32(data, offset):
    return struct.unpack_from('<I', data, offset)[0]


def class_name(dex, type_index):
    string_index = u32(dex, u32(dex, 0x44) + type_index * 4)
    at = u32(dex, u32(dex, 0x3C) + string_index * 4)
    while dex[at] & 0x80:  # length, a variable number of bytes
        at += 1
    at += 1
    return bytes(dex[at:dex.index(b'\0', at)])


def without_desugared(dex):
    """The dex without its j$ classes, None when nothing else is in it"""
    count, offset = u32(dex, 0x60), u32(dex, 0x64)
    entries = [bytes(dex[offset + i * CLASS_DEF_SIZE:offset + (i + 1) * CLASS_DEF_SIZE]) for i in range(count)]
    kept = [e for e in entries if not class_name(dex, u32(e, 0)).startswith(b'Lj$/')]
    if len(kept) == count:
        return dex, 0
    if not kept:
        return None, count
    dex = bytearray(dex)
    table = b''.join(kept)
    dex[offset:offset + count * CLASS_DEF_SIZE] = table.ljust(count * CLASS_DEF_SIZE, b'\0')
    struct.pack_into('<I', dex, 0x60, len(kept))
    map_offset = u32(dex, 0x34)
    for i in range(u32(dex, map_offset)):
        item = map_offset + 4 + i * 12
        if struct.unpack_from('<H', dex, item)[0] == TYPE_CLASS_DEF:
            struct.pack_into('<I', dex, item + 4, len(kept))
    dex[12:32] = hashlib.sha1(dex[32:]).digest()
    struct.pack_into('<I', dex, 8, zlib.adler32(dex[12:]))
    return bytes(dex), count - len(kept)


with zipfile.ZipFile(source) as apk:
    names = [n for n in apk.namelist() if n.startswith('classes') and n.endswith('.dex')]
    names.sort(key=lambda n: int(n[7:-4] or 1))
    kept = []
    for name in names:
        dex = apk.read(name)
        packages = collections.Counter(
            class_name(dex, u32(dex, u32(dex, 0x64) + i * CLASS_DEF_SIZE)).split(b'/')[0]
            for i in range(u32(dex, 0x60)))
        result, removed = without_desugared(dex)
        print(name, dict(packages.most_common(6)), 'removed', removed)
        if result is not None:
            kept.append(result)
    with zipfile.ZipFile(target, 'w') as out:
        for item in apk.infolist():
            if item.filename in names:
                continue
            if item.filename.startswith('META-INF/') and item.filename.endswith(('.SF', '.RSA', '.MF')):
                continue
            info = zipfile.ZipInfo(item.filename, item.date_time)
            info.compress_type = item.compress_type
            out.writestr(info, apk.read(item))
        for i, dex in enumerate(kept):
            info = zipfile.ZipInfo('classes%s.dex' % (i + 1 if i else ''))
            info.compress_type = zipfile.ZIP_STORED
            out.writestr(info, dex)
