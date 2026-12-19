#!/usr/bin/env python3
"""Make every payload class (and every event handler) public.

Forge's ASMEventHandler is generated into
net.minecraftforge.fml.common.eventhandler and casts the registered listener
to the concrete class that declares the handler method.  When that class is a
package-private anonymous or nested class (for example StasisModule$1), the
cast throws java.lang.IllegalAccessError at dispatch time.

This tool copies the client jar and sets ACC_PUBLIC on:

* the class access_flags of every payload class,
* the matching InnerClasses entry of every payload class,
* every method that carries @SubscribeEvent.

Nothing else in the class file is touched, so the constant pool offsets stay
valid.

usage: fix_listener_access.py <in.jar> <out.jar> [--dry-run]
"""
import struct
import sys
import zipfile

SUBSCRIBE = 'Lnet/minecraftforge/fml/common/eventhandler/SubscribeEvent;'
ACC_PUBLIC = 0x0001
PAYLOAD_ROOT = 'xyz/'


class ClassFile:
    def __init__(self, data):
        self.data = data
        self.cp = []
        self.access_offset = 0
        self.inner_entries = []  # (flags_offset, inner_class_index)
        self.methods = []        # (access_offset, declares_subscribe)
        self._parse()

    def _u1(self, i):
        return self.data[i]

    def _u2(self, i):
        return struct.unpack_from('>H', self.data, i)[0]

    def _u4(self, i):
        return struct.unpack_from('>I', self.data, i)[0]

    def _parse(self):
        if self.data[:4] != b'\xca\xfe\xba\xbe':
            raise ValueError('bad class file')
        count = self._u2(8)
        cp = [None] * count
        i = 10
        k = 1
        while k < count:
            tag = self.data[i]
            i += 1
            if tag == 1:
                n = self._u2(i)
                i += 2
                cp[k] = (1, self.data[i:i + n].decode('utf-8', 'replace'))
                i += n
            elif tag in (3, 4):
                cp[k] = (tag, self.data[i:i + 4])
                i += 4
            elif tag in (5, 6):
                cp[k] = (tag, self.data[i:i + 8])
                i += 8
                k += 1
            elif tag in (7, 8, 16, 19, 20):
                cp[k] = (tag, self._u2(i))
                i += 2
            elif tag in (9, 10, 11, 12, 17, 18):
                cp[k] = (tag, self.data[i:i + 4])
                i += 4
            elif tag == 15:
                cp[k] = (tag, self.data[i:i + 3])
                i += 3
            else:
                raise ValueError('unknown constant pool tag %d' % tag)
            k += 1
        self.cp = cp
        self.access_offset = i
        i += 6  # access, this, super
        iface_count = self._u2(i)
        i += 2 + 2 * iface_count

        # fields
        field_count = self._u2(i)
        i += 2
        for _ in range(field_count):
            i += 6
            i = self._skip_attributes(i)

        # methods
        method_count = self._u2(i)
        i += 2
        for _ in range(method_count):
            method_access = i
            i += 6
            attr_count = self._u2(i)
            i += 2
            subscribe = False
            for _ in range(attr_count):
                name_index = self._u2(i)
                length = self._u4(i + 2)
                body = i + 6
                if self.constant(name_index) == 'InnerClasses':
                    self._parse_inner_classes(body, length)
                elif self.constant(name_index) in (
                        'RuntimeVisibleAnnotations', 'RuntimeInvisibleAnnotations'):
                    if self._has_annotation(body, length):
                        subscribe = True
                i = body + length
            self.methods.append((method_access, subscribe))
        self.attributes_offset = i

    def _skip_attributes(self, i):
        attr_count = self._u2(i)
        i += 2
        for _ in range(attr_count):
            length = self._u4(i + 2)
            i += 6 + length
        return i

    def _parse_inner_classes(self, offset, length):
        count = self._u2(offset)
        entry = offset + 2
        for _ in range(count):
            inner_index = self._u2(entry)
            self.inner_entries.append((entry + 6, inner_index))
            entry += 8

    def constant(self, index):
        entry = self.cp[index] if 0 < index < len(self.cp) else None
        return entry[1] if entry and entry[0] == 1 else None

    def class_name(self, index):
        entry = self.cp[index] if 0 < index < len(self.cp) else None
        if not entry or entry[0] != 7:
            return None
        return self.constant(entry[1])

    def this_name(self):
        return self.class_name(self._u2(self.access_offset + 2))

    def access(self):
        return self._u2(self.access_offset)

    def _has_annotation(self, body, length):
        end = body + length
        count = self._u2(body)
        i = body + 2
        for _ in range(count):
            if i + 2 > end:
                return False
            type_index = self._u2(i)
            if self.constant(type_index) == SUBSCRIBE:
                return True
            pairs = self._u2(i + 2)
            i += 4
            for _ in range(pairs):
                i = self._skip_element_value(i + 2, end)
        return False

    def _skip_element_value(self, i, end):
        tag = chr(self.data[i])
        i += 1
        if tag in 'BCDFIJSZs':
            return i + 2
        if tag == 'e':
            return i + 4
        if tag == 'c':
            return i + 2
        if tag == '@':
            count = self._u2(i + 2)
            i += 4
            for _ in range(count):
                i = self._skip_element_value(i + 2, end)
            return i
        if tag == '[':
            count = self._u2(i)
            i += 2
            for _ in range(count):
                i = self._skip_element_value(i, end)
            return i
        raise ValueError('unknown annotation element tag %r' % tag)


def patch(data, name, report):
    if not name.startswith(PAYLOAD_ROOT):
        return data, False
    cls = ClassFile(data)
    out = bytearray(data)
    changed = False

    if not cls.access() & ACC_PUBLIC:
        struct.pack_into('>H', out, cls.access_offset, cls.access() | ACC_PUBLIC)
        changed = True
    this_name = cls.this_name()
    for flag_offset, inner_index in cls.inner_entries:
        if cls.class_name(inner_index) != this_name:
            continue
        flags = struct.unpack_from('>H', out, flag_offset)[0]
        if not flags & ACC_PUBLIC:
            struct.pack_into('>H', out, flag_offset, flags | ACC_PUBLIC)
            changed = True
    handlers = 0
    for method_offset, subscribe in cls.methods:
        if not subscribe:
            continue
        handlers += 1
        flags = struct.unpack_from('>H', out, method_offset)[0]
        if not flags & ACC_PUBLIC:
            struct.pack_into('>H', out, method_offset, flags | ACC_PUBLIC)
            changed = True
    if changed or handlers:
        report.append((name, handlers))
    return bytes(out), changed


def main(argv):
    if len(argv) < 3:
        print(__doc__.strip().splitlines()[0], file=sys.stderr)
        return 2
    source, target = argv[1], argv[2]
    dry_run = '--dry-run' in argv[3:]
    report = []
    entries = 0
    handlers = 0
    with zipfile.ZipFile(source, 'r') as zin, zipfile.ZipFile(target, 'w', zipfile.ZIP_DEFLATED) as zout:
        for info in zin.infolist():
            data = zin.read(info)
            name = info.filename
            if name.endswith('.class'):
                data, _ = patch(data, name, report)
            entries += 1
            zout.writestr(info, data)
    for _name, count in report:
        handlers += count
    label = 'would publicize' if dry_run else 'publicized'
    print('%s %d payload classes, %d @SubscribeEvent method(s) -> %s'
          % (label, len(report), handlers, target))
    print('jar entries: %d' % entries)
    return 0


if __name__ == '__main__':
    sys.exit(main(sys.argv))
