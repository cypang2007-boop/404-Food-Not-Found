"""Shared file integrity and atomic output helpers for the geography pipeline."""
import hashlib
import json
import os
from datetime import datetime, timezone
from pathlib import Path
import tempfile

ROOT = Path(__file__).resolve().parents[2]
WORK = ROOT / 'collection_work/teamlead/2026-12-02'
RESTAURANTS = 'b8938fcb0e2d97798300094ce875c40faf2f97b62f91424f8e4368d08ea9de00'
PREVIEW = '8baf70384ce5a2f59730d4268d37b10b971239449fff7e23754a3c6dff16cc0f'
STATUS = 'DRAFT_NOT_APPROVED_WALKING_UNVERIFIED'
BBOX = '3.066043,101.588547,3.182144,101.713433'
LIMITATION = 'Walking access is not verified. Road checks use mapped centre-lines.'
INPUTS = ('carpool_zone_preview.json', 'coverage_map_expanded_KL_PJ_zones.html',
          'osm_ids_extracted.json', 'zone_registry_proposed.csv', 'overpass_queries.md')


def now():
    return datetime.now(timezone.utc).isoformat(timespec='seconds')


def digest(path):
    return hashlib.sha256(Path(path).read_bytes()).hexdigest()


def canonical(value):
    return (json.dumps(value, ensure_ascii=False, sort_keys=True, indent=2, allow_nan=False) + '\n').encode()


def read_json(path):
    return json.loads(Path(path).read_bytes())


def checked(path, expected):
    if digest(path) != expected:
        raise ValueError(f'SHA-256 mismatch: {path}')
    return path


def guard(work):
    work = Path(work).resolve()
    if any(part.casefold() in {'data', 'raw', 'media_staging'} for part in work.parts):
        raise ValueError('Geo outputs must be outside data/, raw/ and media_staging/')
    return work


def atomic(path, data):
    path = Path(path)
    if any(part.casefold() == 'data' for part in path.resolve().parts):
        raise ValueError('Refusing geography output under data/')
    path.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.NamedTemporaryFile(dir=path.parent, delete=False) as temp:
        candidate = Path(temp.name)
        try:
            temp.write(data)
        except BaseException:
            temp.close()
            candidate.unlink(missing_ok=True)
            raise
    try:
        os.replace(candidate, path)
    finally:
        candidate.unlink(missing_ok=True)


def inputs(work=WORK, root=ROOT):
    work = guard(work)
    checked(work / INPUTS[0], PREVIEW)
    checked(root / 'data/restaurants.txt', RESTAURANTS)
    return {name: digest(work / name) for name in INPUTS} | {'data/restaurants.txt': RESTAURANTS}
