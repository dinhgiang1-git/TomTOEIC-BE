"""Checkpoint generated raw images without re-exporting or losing optimized state.

Run after saving each image: python backend/tools/register_generated_media.py --phase 1b
This validates image decoding, not semantic accuracy or the absence of text.
"""
from __future__ import annotations

import argparse
import json
from datetime import datetime, timezone
from pathlib import Path

from PIL import Image

from optimize_self_hosted_media import atomic_write_json, find_raw_file, sha256_file, sync_batch_statuses


def register_phase(root: Path, phase: str) -> dict:
    root = root.resolve()
    path = root / 'manifests' / f'phase-{phase}.json'
    manifest = json.loads(path.read_text(encoding='utf-8'))
    registered = 0
    statuses = {}
    for item in manifest['items']:
        raw = find_raw_file(root, item['raw_rel_path'])
        if raw is None:
            continue
        digest = sha256_file(raw)
        if item.get('generation', {}).get('raw_sha256') == digest:
            statuses[item['id']] = item['status']
            continue
        with Image.open(raw) as image:
            image.verify()
        with Image.open(raw) as image:
            size = list(image.size)
        item['generation'] = {
            'raw_sha256': digest,
            'source_size': size,
            'registered_at': datetime.now(timezone.utc).isoformat(),
        }
        if (item.get('optimized') or {}).get('raw_sha256') != digest:
            item['status'] = 'generated'
        statuses[item['id']] = item['status']
        # Persist each item so interruption never loses completed registrations.
        atomic_write_json(path, manifest)
        registered += 1
    sync_batch_statuses(root, phase, statuses)
    return {'phase': phase, 'registered': registered}


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--phase', required=True)
    parser.add_argument('--storage-root', type=Path, default=Path(__file__).resolve().parents[1] / 'storage/self-hosted-media')
    args = parser.parse_args()
    print(json.dumps(register_phase(args.storage_root, args.phase)))


if __name__ == '__main__':
    main()
