import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from zipfile import ZIP_DEFLATED, ZIP_STORED, ZipFile

ROOT = Path(__file__).resolve().parents[2]
FONT = ROOT / 'app/src/main/res/font/one_ui_sans_flex.ttf'


class ApkSizeTest(unittest.TestCase):
    def check_budget(self, expected, padding, compression=None, copies=1, extra=()):
        with tempfile.TemporaryDirectory() as directory:
            apk = Path(directory) / 'test.apk'
            with ZipFile(apk, 'w') as archive:
                archive.writestr('classes.dex', bytes(padding))
                if compression is not None:
                    for index in range(copies):
                        archive.write(FONT, f'res/{index}.ttf', compress_type=compression)
            result = subprocess.run([sys.executable, ROOT / 'scripts/check-apk-size.py', apk, *extra],
                                    capture_output=True, text=True)
            self.assertFalse(result.stderr, result.stderr)
            self.assertEqual(expected, result.returncode, result.stdout)

    def test_renamed_font(self):
        self.check_budget(0, 18_000_000, ZIP_DEFLATED)

    def test_independent_limits(self):
        self.check_budget(1, 19_000_001)
        self.check_budget(1, 19_000_001, ZIP_DEFLATED)
        self.check_budget(1, 1, ZIP_STORED)
        self.check_budget(1, 18_000_000, ZIP_DEFLATED, copies=2)

    def test_absolute_override(self):
        self.check_budget(1, 1000, extra=('--max-bytes', '999'))
