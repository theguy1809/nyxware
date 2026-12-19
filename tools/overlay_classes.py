#!/usr/bin/env python3
"""Copy a jar and replace entries with freshly compiled classes.

usage: overlay_classes.py <jar-in> <jar-out> <class-dir> [entry-to-remove ...]

Every .class file below <class-dir> replaces the entry with the same path in the
jar.  Entries named on the command line (slash separated, e.g.
xyz/nyxware/client/Clutch$Face.class) are removed from the copy.  Entry order of
the input jar is kept, and new entries are appended.
"""
import os
import sys
import zipfile


def main(argv):
    if len(argv) < 4:
        print("usage: overlay_classes.py <jar-in> <jar-out> <class-dir> [remove ...]")
        return 2
    source, target, class_dir = argv[1], argv[2], argv[3]
    removals = set(argv[4:])

    overlay = {}
    for root, _dirs, files in os.walk(class_dir):
        for name in files:
            if not name.endswith(".class"):
                continue
            full = os.path.join(root, name)
            entry = os.path.relpath(full, class_dir).replace(os.sep, "/")
            with open(full, "rb") as handle:
                overlay[entry] = handle.read()
    if not overlay:
        print("error: no class files below %s" % class_dir)
        return 3

    replaced = 0
    removed = 0
    written = set()
    with zipfile.ZipFile(source) as src, zipfile.ZipFile(target, "w", zipfile.ZIP_DEFLATED) as out:
        for info in src.infolist():
            name = info.filename
            if name in removals:
                removed += 1
                continue
            data = overlay.get(name)
            if data is not None:
                replaced += 1
                written.add(name)
            else:
                data = src.read(name)
            out.writestr(info, data)
        for name, data in sorted(overlay.items()):
            if name in written:
                continue
            if name in removals:
                continue
            out.writestr(name, data)
            written.add(name)

    missing = sorted(set(overlay) - written)
    print("overlay: %d replaced, %d added, %d removed -> %s"
          % (replaced, len(written) - replaced, removed, target))
    if missing:
        print("error: entries not written: %s" % ", ".join(missing))
        return 4
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
