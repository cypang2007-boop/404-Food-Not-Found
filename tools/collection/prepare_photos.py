"""Prepare local staging copies; originals stay untouched. Requires Pillow."""
import argparse
import csv
from pathlib import Path
from PIL import Image, ImageOps

ROOT = Path(__file__).resolve().parents[2]
FIELDS = ['restaurantId', 'type', 'original', 'compressed', 'width', 'height', 'bytes']


def prepare(raw, output):
    """Write fresh JPEGs without EXIF; refuse overwrites or output inside raw/data."""
    raw, output = Path(raw).resolve(), Path(output).resolve()
    data = (ROOT / 'data').resolve()
    if (output.is_relative_to(raw) or raw.is_relative_to(output)
            or output.is_relative_to(data) or data.is_relative_to(output)):
        raise ValueError('output must be separate from raw/ and data/')
    if not raw.is_dir():
        raise ValueError(f'raw directory does not exist: {raw}')
    manifest = output / 'manifest.csv'
    if manifest.exists():
        raise ValueError('manifest already exists; choose a fresh output directory')
    jobs = []
    for restaurant in sorted(raw.iterdir()):
        if not restaurant.is_dir() or restaurant.is_symlink():
            continue
        for kind, label, edge in (('menu', 'menu', 1600), ('storefront', 'front', 1000)):
            folder = restaurant / kind
            if not folder.is_dir() or folder.is_symlink():
                continue
            originals = sorted(p for p in folder.iterdir() if p.is_file()
                               and not p.is_symlink()
                               and p.suffix.lower() in {'.jpg', '.jpeg', '.png', '.webp', '.tif', '.tiff'})
            for index, original in enumerate(originals, 1):
                target = output / restaurant.name / kind / f'{restaurant.name}_{label}_{index:02d}.jpg'
                if target.exists() or not target.resolve().is_relative_to(output):
                    raise ValueError(f'unsafe or existing output: {target}')
                jobs.append((restaurant.name, kind, edge, original, target))
    rows, before, after = [], 0, 0
    for rid, kind, edge, original, target in jobs:
        with Image.open(original) as source:
            image = ImageOps.exif_transpose(source).convert('RGB')
            image.thumbnail((edge, edge), Image.Resampling.LANCZOS)
            # Fresh pixel-only image: do not propagate EXIF, GPS, XMP or comments.
            clean = Image.new('RGB', image.size)
            clean.paste(image)
            target.parent.mkdir(parents=True, exist_ok=True)
            with target.open('xb') as destination:
                clean.save(destination, format='JPEG', quality=80, optimize=True)
            size = target.stat().st_size
            rows.append([rid, kind, original.relative_to(raw).as_posix(),
                         target.relative_to(output).as_posix(), clean.width, clean.height, size])
            before += original.stat().st_size
            after += size
    output.mkdir(parents=True, exist_ok=True)
    with manifest.open('x', newline='', encoding='utf-8') as destination:
        writer = csv.writer(destination)
        writer.writerow(FIELDS)
        writer.writerows(rows)
    return len(rows), before, after


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--raw', type=Path, default=ROOT / 'raw')
    parser.add_argument('--output', type=Path, default=ROOT / 'media_staging')
    args = parser.parse_args()
    try:
        count, before, after = prepare(args.raw, args.output)
    except (OSError, ValueError) as exc:
        parser.exit(1, f'Photo preparation failed: {exc}\n')
    print(f'{count} photos; originals {before} bytes; compressed {after} bytes')
    print(f'Manifest: {args.output / "manifest.csv"}')


if __name__ == '__main__':
    main()
