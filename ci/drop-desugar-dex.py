#!/usr/bin/env python3
"""Removes the j$ (core library desugaring) classes from a test APK.

A release test APK brings its own copy, cut down to what the tests use. Android looks there first,
so the app then misses what only the app uses. Without the copy both use the one of the app.
"""
import struct
import sys
import zipfile

source, target = sys.argv[1:3]


def classes(dex):
    string_ids, type_ids = struct.unpack_from('<I', dex, 0x3C)[0], struct.unpack_from('<I', dex, 0x44)[0]
    count, offset = struct.unpack_from('<II', dex, 0x60)
    for i in range(count):
        type_index = struct.unpack_from('<I', dex, offset + i * 32)[0]
        string_index = struct.unpack_from('<I', dex, type_ids + type_index * 4)[0]
        at = struct.unpack_from('<I', dex, string_ids + string_index * 4)[0]
        while dex[at] & 0x80:  # length, a variable number of bytes
            at += 1
        at += 1
        yield dex[at:dex.index(b'\0', at)]


with zipfile.ZipFile(source) as apk:
    names = [n for n in apk.namelist() if n.startswith('classes') and n.endswith('.dex')]
    names.sort(key=lambda n: int(n[7:-4] or 1))
    keep = [n for n in names if not all(c.startswith(b'Lj$/') for c in classes(apk.read(n)))]
    print('dropped', [n for n in names if n not in keep])
    renamed = {old: 'classes%s.dex' % (i or '') for i, old in zip([0] + list(range(2, 99)), keep)}
    with zipfile.ZipFile(target, 'w') as out:
        for item in apk.infolist():
            if item.filename in names and item.filename not in keep:
                continue
            if item.filename.startswith('META-INF/') and item.filename.endswith(('.SF', '.RSA', '.MF')):
                continue
            data = apk.read(item)
            info = zipfile.ZipInfo(renamed.get(item.filename, item.filename), item.date_time)
            info.compress_type = item.compress_type
            out.writestr(info, data)
