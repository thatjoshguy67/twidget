"""Gate fresh universal release APKs; this is not the Play device download size."""
import argparse
from pathlib import Path
from zipfile import ZipFile

APP_LIMIT = 19_000_000
FONT_LIMIT = 8_400_000
FONT = Path(__file__).resolve().parents[1] / 'app/src/main/res/font/one_ui_sans_flex.ttf'


def flex_bytes(apk):
    # Resource shrinking renames the font. Only count one exact copy of the shipped file.
    with ZipFile(apk) as archive:
        for entry in archive.infolist():
            if (entry.filename.endswith('.ttf') and entry.file_size == FONT.stat().st_size
                    and archive.read(entry) == FONT.read_bytes()):
                return entry.compress_size
    return 0


parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('apks', nargs='+', type=Path)
parser.add_argument('--max-bytes', type=int, help='Override with an absolute limit for the entire APK')
args = parser.parse_args()
failed = False
for path in args.apks:
    size = path.stat().st_size
    if args.max_bytes is not None:
        print(f'{path}: {size:,} bytes (budget {args.max_bytes:,})')
        failed |= size > args.max_bytes
        continue
    font = flex_bytes(path)
    print(f'{path}: {size:,} bytes (app {size - font:,}/{APP_LIMIT:,}, One UI Sans Flex {font:,}/{FONT_LIMIT:,})')
    failed |= size - font > APP_LIMIT or font > FONT_LIMIT
raise SystemExit(1 if failed else 0)
