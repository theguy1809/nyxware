#!/usr/bin/env python3
"""Fail when an old brand token is still present in the project.

The scan covers the source tree, the generated payload files and the runtime
binaries in output/.  Client jars and build intermediates are skipped: they are
the input of the rebrand step and keep their original package names.

Long lines are skipped in text files, because the generated asset table holds
Base64 data that can contain short letter sequences by chance.  Text files
also match spaced-out spellings of a token, where its letters are separated
by spaces or banner punctuation.

usage: check_brand.py <project-root>
"""
import base64
import os
import re
import sys

# Encoded so this file does not match its own scan.
TOKENS = base64.b64decode(
    'cmF2ZW4KdmFwZQpkYWlraXJhaQpjb20ubGVnaXQKY29tL2xlZ2l0CnJ2bl8='
).decode('ascii').split('\n')

# Letters may be split by spaces or by banner punctuation (dots, dashes,
# underscores, bars, slashes and similar), or not split at all.
SEPARATOR = r'[\s._\-|/*#~+=]*'


def letter_pattern(token):
    core = ''.join(ch for ch in token if ch.isalnum())
    return re.compile(SEPARATOR.join(re.escape(ch) for ch in core),
                      re.IGNORECASE)


TEXT_PATTERNS = [(token, letter_pattern(token)) for token in TOKENS]

SCAN_DIRS = ('src', 'native', 'tools', os.path.join('build', 'gen-src'),
             'output')
SCAN_FILES = ('build_all.bat', 'README.md')
SKIP_EXTENSIONS = ('.jar', '.pyc', '.pyo')
MAX_TEXT_LINE = 400
BINARY_EXTENSIONS = ('.exe', '.dll', '.log', '.png', '.ico')


def is_binary(name):
    return name.lower().endswith(BINARY_EXTENSIONS)


def scan_text(path, hits):
    with open(path, 'r', encoding='utf-8', errors='replace') as handle:
        for number, line in enumerate(handle, 1):
            if len(line) > MAX_TEXT_LINE:
                continue
            for token, pattern in TEXT_PATTERNS:
                if pattern.search(line):
                    hits.append('%s:%d: %s' % (path, number, token))
                    break


def scan_binary(path, hits):
    with open(path, 'rb') as handle:
        data = handle.read().lower()
    for token in TOKENS:
        if token.encode('ascii') in data:
            hits.append('%s: %s' % (path, token))


def walk(root, hits):
    for name in SCAN_FILES:
        path = os.path.join(root, name)
        if os.path.isfile(path):
            scan_text(path, hits)
    for folder in SCAN_DIRS:
        base = os.path.join(root, folder)
        if not os.path.isdir(base):
            continue
        for current, dirs, files in os.walk(base):
            dirs[:] = [d for d in dirs if d != '__pycache__']
            for name in files:
                if name.lower().endswith(SKIP_EXTENSIONS):
                    continue
                path = os.path.join(current, name)
                if is_binary(name):
                    scan_binary(path, hits)
                else:
                    scan_text(path, hits)


def main(argv):
    root = argv[1] if len(argv) > 1 else os.getcwd()
    hits = []
    walk(root, hits)
    if hits:
        print('brand check: %d old token(s) found' % len(hits))
        for hit in hits[:40]:
            print('  ' + hit)
        if len(hits) > 40:
            print('  ... %d more' % (len(hits) - 40))
        return 1
    print('brand check: clean (%d tokens, %d folders)' % (len(TOKENS), len(SCAN_DIRS)))
    return 0


if __name__ == '__main__':
    sys.exit(main(sys.argv))
