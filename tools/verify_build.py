#!/usr/bin/env python3
"""Static verification for the Nyxware build outputs.

Checks that both binaries are 64-bit PE32+ images, that the DLL does not
import jvm.dll (JNI is resolved through GetProcAddress), that every payload
class name from the generated manifest is embedded in the DLL, and that no
jar was produced next to the runtime artifacts.
"""
import argparse
import hashlib
import os
import struct
import sys

MACHINE_NAMES = {
    0x014c: 'i386',
    0x8664: 'x86-64',
    0xaa64: 'arm64',
}


def u16(data, offset):
    return struct.unpack_from('<H', data, offset)[0]


def u32(data, offset):
    return struct.unpack_from('<I', data, offset)[0]


def pe_info(path):
    with open(path, 'rb') as handle:
        data = handle.read()
    if len(data) < 0x40 or data[:2] != b'MZ':
        raise ValueError('%s: missing MZ header' % path)
    nt = u32(data, 0x3c)
    if nt + 24 > len(data) or data[nt:nt + 4] != b'PE\0\0':
        raise ValueError('%s: missing PE signature' % path)
    machine = u16(data, nt + 4)
    sections = u16(data, nt + 6)
    optional_size = u16(data, nt + 20)
    optional = nt + 24
    magic = u16(data, optional)
    if magic == 0x20b:
        image_kind = 'PE32+'
        directory_offset = optional + 112
        directory_count = u32(data, optional + 108)
    elif magic == 0x10b:
        image_kind = 'PE32'
        directory_offset = optional + 96
        directory_count = u32(data, optional + 92)
    else:
        raise ValueError('%s: unknown optional header magic 0x%04x' % (path, magic))
    size_of_headers = u32(data, optional + 60)

    section_table = optional + optional_size
    section_list = []
    for index in range(sections):
        offset = section_table + index * 40
        if offset + 40 > len(data):
            break
        name = data[offset:offset + 8].rstrip(b'\0').decode('ascii', 'replace')
        virtual_size = u32(data, offset + 8)
        virtual_address = u32(data, offset + 12)
        raw_size = u32(data, offset + 16)
        raw_offset = u32(data, offset + 20)
        section_list.append((virtual_address, virtual_size, raw_size, raw_offset))

    def rva_to_offset(rva):
        if rva < size_of_headers:
            return rva
        for virtual_address, virtual_size, raw_size, raw_offset in section_list:
            span = max(virtual_size, raw_size)
            if virtual_address <= rva < virtual_address + span:
                return raw_offset + (rva - virtual_address)
        raise ValueError('RVA 0x%x is not mapped by any section' % rva)

    imports = []
    if directory_count > 1:
        import_rva = u32(data, directory_offset + 8)
        if import_rva:
            descriptor = rva_to_offset(import_rva)
            for _ in range(256):
                if descriptor + 20 > len(data):
                    break
                original, timestamp, forwarder, name_rva, first = struct.unpack_from(
                    '<IIIII', data, descriptor)
                if not (original or timestamp or forwarder or name_rva or first):
                    break
                name_offset = rva_to_offset(name_rva)
                end = data.find(b'\0', name_offset)
                if end < 0:
                    break
                imports.append(data[name_offset:end].decode('ascii', 'replace'))
                descriptor += 20

    return {
        'data': data,
        'machine': machine,
        'machine_name': MACHINE_NAMES.get(machine, '0x%04x' % machine),
        'kind': image_kind,
        'imports': imports,
        'size': len(data),
        'sha256': hashlib.sha256(data).hexdigest(),
    }


def read_manifest(path):
    entries = []
    with open(path, 'r', encoding='utf-8') as handle:
        for line in handle:
            fields = line.split()
            if len(fields) != 3:
                continue
            entries.append((int(fields[0]), int(fields[1]), fields[2]))
    return entries


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--dll', required=True)
    parser.add_argument('--exe', required=True)
    parser.add_argument('--manifest', required=True)
    parser.add_argument('--expect-classes', type=int, default=0,
                        help='optional exact class count; 0 checks for a sane payload')
    parser.add_argument('--brand', default='nyxware',
                        help='package root every payload class must live in')
    args = parser.parse_args()

    errors = []
    print('== Build verification ==')

    exe = pe_info(args.exe)
    dll = pe_info(args.dll)
    for label, info in (('NyxwareInjector.exe', exe), ('NyxwarePayload.dll', dll)):
        print('%-21s %9d bytes  %-6s  %-5s  sha256=%s' % (
            label, info['size'], info['machine_name'], info['kind'],
            info['sha256'][:16] + '...'))
        print('  imports: %s' % (', '.join(info['imports']) or '<none>'))
        if info['machine'] != 0x8664:
            errors.append('%s is not x86-64 (machine=%s)' % (
                label, info['machine_name']))
        if info['kind'] != 'PE32+':
            errors.append('%s is not PE32+' % label)

    dll_imports = set(name.lower() for name in dll['imports'])
    if 'jvm.dll' in dll_imports:
        errors.append('NyxwarePayload.dll imports jvm.dll; it must resolve '
                      'JNI_GetCreatedJavaVMs dynamically')
    else:
        print('JNI link dependency: none (JNI_GetCreatedJavaVMs resolved at runtime)')

    entries = read_manifest(args.manifest)
    if args.expect_classes:
        if len(entries) != args.expect_classes:
            errors.append('manifest has %d classes, expected %d' % (
                len(entries), args.expect_classes))
    elif len(entries) < 400:
        errors.append('manifest has only %d classes; the payload looks incomplete'
                      % len(entries))
    total = 0
    missing = []
    blob = dll['data']
    for index, (manifest_index, size, name) in enumerate(entries):
        if manifest_index != index:
            errors.append('manifest index %d is out of order' % manifest_index)
            break
        total += size
        if (name.encode('ascii') + b'\0') not in blob:
            missing.append(name)
    if missing:
        errors.append('%d payload class names are missing from the DLL: %s' % (
            len(missing), ', '.join(missing[:5])))
    print('Payload table: %d classes, %d bytecode bytes, class names in DLL: %d/%d' % (
        len(entries), total, len(entries) - len(missing), len(entries)))
    root = 'xyz/' + args.brand + '/'
    allowed = (root, 'org/spongepowered/asm/')
    foreign = [name for _, _, name in entries if not name.startswith(allowed)]
    if foreign:
        errors.append('%d payload classes are outside %s or org/spongepowered/asm/: %s' % (
            len(foreign), root, ', '.join(foreign[:5])))
    else:
        print('Payload packages: client classes in %s, Mixin runtime in org/spongepowered/asm/' % root)
    if not any(name.endswith('/ClientBootstrap') for _, _, name in entries):
        errors.append('ClientBootstrap is missing from the payload manifest')
    if not any(name.endswith('/MemoryAssets') for _, _, name in entries):
        errors.append('MemoryAssets is missing from the payload manifest')

    runtime_dir = os.path.dirname(os.path.abspath(args.dll))
    jars = [name for name in os.listdir(runtime_dir)
            if name.lower().endswith('.jar')]
    if jars:
        errors.append('jar files were produced next to the runtime artifacts: %s'
                      % ', '.join(jars))
    else:
        print('Runtime artifacts: %s' % ', '.join(sorted(
            name for name in os.listdir(runtime_dir)
            if os.path.isfile(os.path.join(runtime_dir, name)))))
        print('Dropped jar files: none')

    if errors:
        print('\nResult: FAILED')
        for error in errors:
            print('  - ' + error)
        return 1
    print('\nResult: OK')
    return 0


if __name__ == '__main__':
    sys.exit(main())
