#!/usr/bin/env python3
"""Pack the Nyxware client classes + the bootstrap into nyxware_classes.hpp.

* xyz/nyxware/** (including the mixin implementation classes) and the
  SpongePowered Mixin runtime (org/spongepowered/asm/**) are taken from the
  client jar, so ClientBootstrap can boot Mixin at runtime and transform
  classes that load after injection.
* Superclasses, interfaces and enclosing classes are emitted before their
  subclasses, so DefineClass can link every type on first definition.
* Every class body is XOR-encoded with a per-class key and written as a C
  string literal so it can be DefineClass'ed straight from memory.
"""
import os
import struct
import sys
import zipfile

XA = 0x5A


def u1(b, i):
    return b[i]


def u2(b, i):
    return struct.unpack_from('>H', b, i)[0]


def u4(b, i):
    return struct.unpack_from('>I', b, i)[0]


def parse_class(b):
    if len(b) < 10 or b[:4] != b'\xca\xfe\xba\xbe':
        raise ValueError('bad class file')
    count = u2(b, 8)
    cp = [None] * count
    i = 10
    k = 1
    while k < count:
        tag = b[i]
        i += 1
        if tag == 1:
            n = u2(b, i)
            i += 2
            cp[k] = b[i:i + n].decode('utf-8', 'replace')
            i += n
        elif tag in (3, 4):
            i += 4
        elif tag in (5, 6):
            i += 8
            k += 1
        elif tag in (7, 8, 16, 19, 20):
            cp[k] = ('ref', u2(b, i))
            i += 2
        elif tag in (9, 10, 11, 12, 17, 18):
            i += 4
        elif tag == 15:
            i += 3
        else:
            raise ValueError('unknown constant pool tag %d at %d' % (tag, i - 1))
        k += 1
    access, this_idx, super_idx = struct.unpack_from('>HHH', b, i)
    i += 6
    iface_count = u2(b, i)
    i += 2
    interfaces = []
    for _ in range(iface_count):
        interfaces.append(cp[u2(b, i)][1])
        i += 2

    def class_name(idx):
        if idx == 0:
            return None
        v = cp[idx]
        if isinstance(v, tuple):
            return cp[v[1]]
        return v

    name = class_name(this_idx)
    super_name = class_name(super_idx)
    iface_names = [class_name(x) for x in interfaces]
    return name, super_name, iface_names, access


def octal_literal(data, width=48):
    lines = []
    for start in range(0, len(data), width):
        chunk = data[start:start + width]
        lines.append('"' + ''.join('\\%03o' % v for v in chunk) + '"')
    if not lines:
        lines.append('""')
    return lines


def main():
    if len(sys.argv) != 4:
        print('usage: pack_payload.py <client.jar> <bootstrap-srg-dir> <nyxware_classes.hpp>')
        return 2
    jar_path, bootstrap_dir, out_path = sys.argv[1], sys.argv[2], sys.argv[3]
    entries = {}
    with zipfile.ZipFile(jar_path, 'r') as z:
        for info in z.infolist():
            n = info.filename
            if not n.endswith('.class'):
                continue
            if not (n.startswith('xyz/') or n.startswith('org/spongepowered/asm/')):
                continue
            if n.startswith('org/spongepowered/asm/mixin/transformer/debug/'):
                # Debug decompiler needs Fernflower, which is not on the game
                # classpath; Mixin loads it by reflection only on demand.
                continue
            entries[n] = z.read(info)
    for root, dirs, files in os.walk(bootstrap_dir):
        for f in files:
            if not f.endswith('.class'):
                continue
            full = os.path.join(root, f)
            rel = os.path.relpath(full, bootstrap_dir).replace('\\', '/')
            entries[rel] = open(full, 'rb').read()

    parsed = {}
    for name, data in entries.items():
        cls_name, super_name, interfaces, access = parse_class(data)
        expected = name[:-6]
        if cls_name != expected:
            print('name mismatch: %s vs %s' % (cls_name, expected))
            return 3
        parsed[cls_name] = (super_name, interfaces, data, access)
    names = set(parsed)

    # A class must follow its superclass/interfaces/outer class.  Ordinary
    # client classes plus the three mixin accessor interfaces are all ordinary
    # JVM classes and can be defined in this order.
    deps = {}
    for name, (super_name, interfaces, _data, _access) in parsed.items():
        d = set()
        if super_name in names:
            d.add(super_name)
        for iface in interfaces:
            if iface in names:
                d.add(iface)
        if '$' in name:
            # A$B$C must follow both A$B and A, not only A.
            parts = name.split('$')
            for cut in range(1, len(parts)):
                outer = '$'.join(parts[:cut])
                if outer in names:
                    d.add(outer)
        d.discard(name)
        deps[name] = d

    order = []
    ready = sorted([n for n in names if not deps[n]])
    remaining = dict((n, set(v)) for n, v in deps.items() if v)
    while ready:
        n = ready.pop(0)
        order.append(n)
        for other in list(remaining):
            if n in remaining[other]:
                remaining[other].remove(n)
                if not remaining[other]:
                    ready.append(other)
                    del remaining[other]
        ready.sort()
    if remaining:
        # DefineClass links the superclass and interfaces eagerly, so a class
        # emitted before its parent aborts the whole injection.  Fail closed
        # instead of booting a partial payload.
        print('error: dependency cycle for %d classes: %s' %
              (len(remaining), ', '.join(sorted(remaining)[:5])))
        return 4

    lines = []
    lines.append('// Generated by tools/pack_payload.py. Do not edit.')
    lines.append('#pragma once')
    lines.append('#include <stddef.h>')
    lines.append('')
    lines.append('struct NyxwarePayloadClass {')
    lines.append('    const char* name;')
    lines.append('    const char* data;')
    lines.append('    unsigned int length;')
    lines.append('    unsigned char key;')
    lines.append('};')
    lines.append('')
    for index, name in enumerate(order):
        data = parsed[name][2]
        key = (XA + index * 37) & 0xFF
        if key == 0:
            key = 0xA5
        encoded = bytes((v ^ key) for v in data)
        lines.append('static const char kClass%d[] =' % index)
        lit = octal_literal(encoded)
        for j, part in enumerate(lit):
            suffix = ';' if j + 1 == len(lit) else ''
            lines.append('    ' + part + suffix)
        lines.append('')
    lines.append('static const NyxwarePayloadClass kPayloadClasses[] = {')
    for index, name in enumerate(order):
        key = (XA + index * 37) & 0xFF
        if key == 0:
            key = 0xA5
        lines.append('    { "%s", kClass%d, %d, %d },' % (name, index, len(parsed[name][2]), key))
    lines.append('};')
    lines.append('')
    lines.append('static const unsigned int kPayloadClassCount = %d;' % len(order))
    lines.append('')
    os.makedirs(os.path.dirname(os.path.abspath(out_path)), exist_ok=True)
    with open(out_path, 'w', encoding='utf-8', newline='\n') as f:
        f.write('\n'.join(lines) + '\n')
    manifest = out_path + '.txt'
    with open(manifest, 'w', encoding='utf-8', newline='\n') as f:
        for index, name in enumerate(order):
            f.write('%04d %8d %s\n' % (index, len(parsed[name][2]), name))
    total = sum(len(parsed[n][2]) for n in order)

    # Small header for the injector UI, so the class count it prints is real.
    meta = os.path.join(os.path.dirname(os.path.abspath(out_path)),
                        'nyxware_meta.h')
    with open(meta, 'w', encoding='utf-8', newline='\n') as f:
        f.write('// Generated by tools/pack_payload.py. Do not edit.\n')
        f.write('#pragma once\n')
        f.write('#define NYXWARE_PAYLOAD_CLASS_COUNT %du\n' % len(order))
        f.write('#define NYXWARE_PAYLOAD_BYTE_COUNT %du\n' % total)
        f.write('#define NYXWARE_PAYLOAD_XOR_BASE 0x%02Xu\n' % XA)
        f.write('#define NYXWARE_PAYLOAD_PACKAGE "xyz/nyxware/"\n')
    print('meta: ' + meta)
    print('payload: %d classes, %d bytes -> %s (%.1f MB)' %
          (len(order), total, out_path, os.path.getsize(out_path) / 1048576.0))
    print('manifest: ' + manifest)
    return 0


if __name__ == '__main__':
    sys.exit(main())
