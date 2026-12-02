#!/usr/bin/env python3
"""Validate Element Call catalogues and patch the Persian payload in Embedded 0.28.2.

Copyright (c) 2026 Poopak
SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
"""
import argparse
from base64 import b64decode, b64encode
from collections import Counter
from hashlib import sha256
import json
from pathlib import Path
import re
import xml.etree.ElementTree as ET
from zipfile import ZipFile


WEB_ROOT = 'assets/element-call'
ENTRY_SCRIPT = re.compile(rb'<script type="module"[^>]+src="\./(assets/index-[\w-]+\.js)"')
# The AAR inlines locales/fa/app.json as a Vite data URL. Identify that payload by
# its upstream digest so the patch cannot silently alter a different language.
UPSTREAM_FA_SHA256 = '98430688fd63f7dd52ae2b3e7ffdc04fedb9d846f9da4d0dea6b35c24061f0c1'
DATA_URL = re.compile(rb'data:application/json;base64,([A-Za-z0-9+/=]+)')
WEB_TOKEN = re.compile(r'\{\{(?P<placeholder>[^{}]+)\}\}|<(?P<closing>/?)(?P<tag>[A-Za-z0-9]+)\s*(?P<self_closing>/?)>')


def web_strings(catalogue, prefix=''):
    for key, value in catalogue.items():
        path = prefix + key
        if isinstance(value, dict):
            yield from web_strings(value, path + '.')
        else:
            assert isinstance(value, str), f'Element Call locale value must be a string: {path}'
            yield path, value


def web_tokens(value, key):
    placeholders = Counter()
    tags = Counter()
    opened = []
    for match in WEB_TOKEN.finditer(value):
        tag = match['tag']
        if match['placeholder'] is not None:
            token = tuple(part.strip() for part in match['placeholder'].split(','))
            placeholders[tuple(opened), token] += 1
        elif match['closing']:
            assert opened and opened.pop() == tag, f'Unbalanced Element Call translation tag: {key}'
        else:
            tags[tuple(opened) + (tag,)] += 1
            if not match['self_closing']:
                opened.append(tag)
    assert not opened, f'Unclosed Element Call translation tag: {key}'
    return placeholders, tags


def unique_json_keys(entries):
    result = dict(entries)
    assert len(result) == len(entries), 'Duplicate key in Element Call locale'
    return result


def embedded_catalogue(archive, translations):
    persian = json.loads(translations.read_text(encoding='utf-8'), object_pairs_hook=unique_json_keys)
    with ZipFile(archive) as aar:
        page = aar.read(f'{WEB_ROOT}/index.html')
        entry = ENTRY_SCRIPT.search(page)
        assert entry, f'Element Call entry script has changed: {archive}'
        bundle_path = f'{WEB_ROOT}/{entry[1].decode()}'
        bundle = aar.read(bundle_path)
        english_name = re.search(rb'new URL\(`(en-app-[\w-]+\.json)`,import\.meta\.url\)', bundle)
        assert english_name, f'Element Call English catalogue location has changed: {archive}'
        english = json.loads(aar.read(f'{WEB_ROOT}/assets/{english_name[1].decode()}'), object_pairs_hook=unique_json_keys)

    inline = [match for match in DATA_URL.finditer(bundle) if sha256(b64decode(match[1])).hexdigest() == UPSTREAM_FA_SHA256]
    assert len(inline) == 1, f'Expected one inline Persian catalogue from Element Call Embedded 0.28.2: {archive}'
    defaults = dict(web_strings(english))
    translations_by_path = list(web_strings(persian))
    targets = dict(translations_by_path)
    assert len(targets) == len(translations_by_path), 'Duplicate key path in Element Call Persian locale'
    assert defaults.keys() == targets.keys(), (
        f'Element Call Embedded locale keys differ. Missing: {sorted(defaults.keys() - targets.keys())}. '
        f'Unexpected: {sorted(targets.keys() - defaults.keys())}.'
    )
    for key, source in defaults.items():
        target = targets[key]
        assert target.strip() or not source.strip(), f'Empty Element Call Persian translation: {key}'
        assert web_tokens(source, key) == web_tokens(target, key), f'Element Call interpolation or tags differ: {key}'

    return persian, len(targets), bundle_path.removeprefix('assets/'), inline[0][1]


def verify_embedded(archive, translations):
    _, count, _, _ = embedded_catalogue(archive, translations)
    return count


def patch_embedded(archive, translations, merged_assets, output):
    persian, _, bundle_path, upstream = embedded_catalogue(archive, translations)
    index = merged_assets / 'element-call/index.html'
    assert index.is_file(), f'Missing merged Element Call index: {index}'
    entries = ENTRY_SCRIPT.findall(index.read_bytes())
    assert entries == [bundle_path.removeprefix('element-call/').encode()], (
        f'Merged Element Call index does not reference the expected script {bundle_path}: {index}'
    )
    source = merged_assets / bundle_path
    assert source.is_file(), f'Missing merged Element Call entry script: {source}'
    target = output / bundle_path
    assert target.is_file(), f'Missing copied Element Call entry script: {target}'
    target.write_bytes(localize_entry_script(source, archive, persian, upstream))


def localize_entry_script(source, archive, persian, upstream):
    bundle = source.read_bytes()
    payloads = [match for match in DATA_URL.finditer(bundle) if match[1] == upstream]
    assert len(payloads) == 1, (
        f'Merged Element Call Persian payload mismatch: expected one original payload from {archive.name}, '
        f'found {len(payloads)} in {source} (SHA-256 {sha256(bundle).hexdigest()})'
    )
    encoded = b64encode(json.dumps(persian, ensure_ascii=False, separators=(',', ':')).encode('utf-8'))
    start, end = payloads[0].span(1)
    return bundle[:start] + encoded + bundle[end:]


def native_call_defaults(archives):
    resources = {}
    for archive in archives:
        artifact = re.fullmatch(r'(element-call(?:-ui)?)-.+\.aar', archive.name)
        assert artifact, f'Unexpected native Element Call archive: {archive}'
        owner = f'io.element.android:{artifact[1]}'
        with ZipFile(archive) as aar:
            for filename in aar.namelist():
                if not re.fullmatch(r'res/values/[^/]+\.xml', filename):
                    continue
                xml = ET.fromstring(aar.read(filename))
                for value in xml:
                    kind = value.get('type') if value.tag == 'item' else value.tag
                    name = value.get('name', '')
                    if kind in {'string', 'plurals'} and name.startswith('element_call_'):
                        key = kind, name
                        assert key not in resources, f'Duplicate native Element Call resource: {key}'
                        translatable = xml.get('translatable') != 'false' and value.get('translatable') != 'false'
                        resources[key] = owner, f'{archive.name}!/{filename}', value, translatable
    assert resources, 'No native Element Call defaults found'
    return resources


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('archive', type=Path)
    parser.add_argument('translations', type=Path)
    parser.add_argument('merged_assets', type=Path, help='Read-only input from the app asset merger')
    parser.add_argument('output', type=Path, help='Separate copy of the merged assets to patch')
    args = parser.parse_args()
    try:
        patch_embedded(args.archive, args.translations, args.merged_assets, args.output)
    except AssertionError as error:
        parser.exit(1, f'{error}\n')


if __name__ == '__main__':
    main()
