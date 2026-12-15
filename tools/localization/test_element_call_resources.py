"""Regression tests for the Embedded Element Call locale guard and asset patch."""
from base64 import b64decode, b64encode
from hashlib import sha256
import json
from pathlib import Path
from shutil import copytree
import tempfile
import unittest
from unittest.mock import patch
from zipfile import ZipFile

import element_call_resources as resources


class EmbeddedElementCallLocaleTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.root = Path(directory.name)
        self.archive = self.root / 'element-call-embedded-test.aar'
        self.translations = self.root / 'fa.json'
        upstream = '{"action":{"close":"بستن"}}'.encode()
        digest = patch.object(resources, 'UPSTREAM_FA_SHA256', sha256(upstream).hexdigest())
        digest.start()
        self.addCleanup(digest.stop)
        self.upstream = b64encode(upstream)
        self.entry_path = 'element-call/assets/index-test.js'
        self.bundle = (
            b'new URL(`en-app-test.json`,import.meta.url);'
            b'"data:application/json;base64,e30=";'
            b'"data:application/json;base64,' + self.upstream + b'";'
        )
        with ZipFile(self.archive, 'w') as archive:
            archive.writestr('assets/element-call/index.html', '<script type="module" src="./assets/index-test.js"></script>')
            archive.writestr(f'assets/{self.entry_path}', self.bundle)
            archive.writestr('assets/element-call/assets/en-app-test.json', json.dumps({
                'action': {'close': 'Close'},
                'background_effects': {'numbered': 'Background {{n}}'},
            }))

    def write_translations(self, catalogue):
        self.translations.write_text(json.dumps(catalogue, ensure_ascii=False), encoding='utf-8')

    def test_patch_preserves_nested_translations_and_other_assets(self):
        catalogue = {
            'action': {'close': 'بستن'},
            'background_effects': {'numbered': 'پس‌زمینهٔ {{n}}'},
        }
        self.write_translations(catalogue)
        self.assertEqual(resources.verify_embedded(self.archive, self.translations), 2)
        with ZipFile(self.archive) as archive:
            archive.extractall(self.root)
        merged = self.root / 'assets'
        logo = Path('element-call/logo.svg')
        (merged / logo).write_bytes(b'<svg id="brand"/>')
        output = self.root / 'patched'
        copytree(merged, output)

        resources.patch_embedded(self.archive, self.translations, merged, output)

        patched = (output / self.entry_path).read_bytes()
        other_locale, persian = resources.DATA_URL.findall(patched)
        self.assertEqual(json.loads(b64decode(persian)), catalogue)
        self.assertEqual(other_locale, b'e30=')
        self.assertEqual(patched, self.bundle.replace(self.upstream, persian))
        self.assertEqual((merged / self.entry_path).read_bytes(), self.bundle)
        self.assertEqual((output / logo).read_bytes(), b'<svg id="brand"/>')

    def test_old_catalogue_reports_missing_and_obsolete_keys(self):
        self.write_translations({'action': {'close': 'بستن', 'blur_background': 'محو کردن پس‌زمینه'}})
        with self.assertRaisesRegex(
            AssertionError,
            r"Missing: \['background_effects\.numbered'\]\. Unexpected: \['action\.blur_background'\]",
        ):
            resources.verify_embedded(self.archive, self.translations)

    def test_numbered_background_requires_the_original_placeholder(self):
        self.write_translations({
            'action': {'close': 'بستن'},
            'background_effects': {'numbered': 'پس‌زمینهٔ {{number}}'},
        })
        with self.assertRaisesRegex(AssertionError, r'interpolation or tags differ: background_effects\.numbered'):
            resources.verify_embedded(self.archive, self.translations)


if __name__ == '__main__':
    unittest.main()
