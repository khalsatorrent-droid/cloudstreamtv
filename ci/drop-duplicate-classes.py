#!/usr/bin/env python3
"""Removes what the app has as well from a test APK: drop-duplicate-classes.py test.apk out.apk app.apk...

A release test APK brings its own copy of j$ (core library desugaring), cut down to what the tests
use. Android looks there first, so the app then misses what only the app uses. And with any class in
both, Android does not trust the compiled code of the app and runs it without, much slower.
"""
import collections
import hashlib
import struct
import sys
import zipfile
import zlib

CLASS_DEF_SIZE = 32
TYPE_CLASS_DEF = 0x0006
source, target, *apps = sys.argv[1:]


def u32(data, offset):
    return struct.unpack_from('<I', data, offset)[0]


def class_name(dex, type_index):
    string_index = u32(dex, u32(dex, 0x44) + type_index * 4)
    at = u32(dex, u32(dex, 0x3C) + string_index * 4)
    while dex[at] & 0x80:  # length, a variable number of bytes
        at += 1
    at += 1
    return bytes(dex[at:dex.index(b'\0', at)])


def dex_files(apk):
    names = [n for n in apk.namelist() if n.startswith('classes') and n.endswith('.dex')]
    return sorted(names, key=lambda n: int(n[7:-4] or 1))


def all_classes(dex):
    count, offset = u32(dex, 0x60), u32(dex, 0x64)
    return [class_name(dex, u32(dex, offset + i * CLASS_DEF_SIZE)) for i in range(count)]


in_app = set()
for app in apps:
    with zipfile.ZipFile(app) as apk:
        for name in dex_files(apk):
            in_app.update(all_classes(apk.read(name)))


def is_duplicate(name):
    return name.startswith(b'Lj$/') or name in in_app


def without_duplicates(dex):
    """The dex without the classes of the app, None when nothing else is in it"""
    count, offset = u32(dex, 0x60), u32(dex, 0x64)
    entries = [bytes(dex[offset + i * CLASS_DEF_SIZE:offset + (i + 1) * CLASS_DEF_SIZE]) for i in range(count)]
    kept = [e for e in entries if not is_duplicate(class_name(dex, u32(e, 0)))]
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
    names = dex_files(apk)
    kept = []
    for name in names:
        dex = apk.read(name)
        packages = collections.Counter(c.split(b'/')[0] for c in all_classes(dex))
        result, removed = without_duplicates(dex)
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
