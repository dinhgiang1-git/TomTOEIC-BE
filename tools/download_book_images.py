"""Download book images and retain a mapping to PostgreSQL entity ULIDs. Stdlib only."""
import argparse
import csv
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import time
from urllib.error import HTTPError, URLError
from urllib.parse import urlparse
from urllib.request import Request, urlopen


def snapshot(container, database, user, book):
    if not re.fullmatch(r"[a-z0-9-]{1,150}", book):
        raise ValueError("Invalid book slug")
    sql = f"""
    SELECT coalesce(json_agg(row_to_json(q)), '[]'::json) FROM (
      SELECT 'word' AS entity_type,w.id AS entity_id,w.term AS label,
             u.id AS unit_id,u.slug AS unit_slug,b.id AS book_id,b.slug AS book_slug,w.image_url AS source_url
      FROM vocabulary.books b JOIN vocabulary.units u ON u.book_id=b.id
      JOIN vocabulary.unit_words uw ON uw.unit_id=u.id JOIN vocabulary.words w ON w.id=uw.word_id
      WHERE b.slug='{book}' AND nullif(w.image_url,'') IS NOT NULL
      UNION ALL
      SELECT 'unit',u.id,u.title,u.id,u.slug,b.id,b.slug,u.cover_url
      FROM vocabulary.books b JOIN vocabulary.units u ON u.book_id=b.id
      WHERE b.slug='{book}' AND nullif(u.cover_url,'') IS NOT NULL
      UNION ALL
      SELECT 'book',b.id,b.title,NULL,NULL,b.id,b.slug,b.cover_url
      FROM vocabulary.books b WHERE b.slug='{book}' AND nullif(b.cover_url,'') IS NOT NULL
    ) q;
    """
    result = subprocess.run(
        ['docker', 'exec', '-i', container, 'psql', '-X', '-U', user, '-d', database,
         '-At', '-v', 'ON_ERROR_STOP=1'], input=sql.encode(), capture_output=True, check=True)
    rows = json.loads(result.stdout.decode('utf-8'))
    if not rows:
        raise ValueError(f"No images found for book {book}")
    return rows


def image_extension(data):
    if data.startswith(b'\x89PNG\r\n\x1a\n'):
        return '.png'
    if data.startswith(b'\xff\xd8\xff'):
        return '.jpg'
    if data[:6] in (b'GIF87a', b'GIF89a'):
        return '.gif'
    if data.startswith(b'RIFF') and data[8:12] == b'WEBP':
        return '.webp'
    if data[4:8] == b'ftyp' and data[8:12] in (b'avif', b'avis'):
        return '.avif'
    raise ValueError('Response is not a supported raster image (PNG/JPEG/GIF/WebP/AVIF)')


def digest(data):
    return hashlib.sha256(data).hexdigest()


def cached(root, asset):
    if not asset or asset.get('status') != 'ok':
        return False
    path = (root / asset['local_path']).resolve()
    if not path.is_relative_to(root.resolve()) or not path.is_file():
        return False
    return digest(path.read_bytes()) == asset.get('sha256')


def download(url, root, timeout, max_bytes):
    parsed = urlparse(url)
    if parsed.scheme not in ('http', 'https') or not parsed.hostname or parsed.username:
        raise ValueError('Invalid image URL')
    request = Request(url, headers={'User-Agent': 'TomTOEIC-ImageArchive/1.0', 'Accept': 'image/*'})
    with urlopen(request, timeout=timeout) as response:
        data = response.read(max_bytes + 1)
    if len(data) > max_bytes:
        raise ValueError('Image exceeds size limit')
    extension = image_extension(data)
    relative = f'images/{digest(url.encode())}{extension}'
    target = root / relative
    target.parent.mkdir(parents=True, exist_ok=True)
    temporary = target.with_suffix(target.suffix + '.part')
    temporary.write_bytes(data)
    os.replace(temporary, target)
    return {'status': 'ok', 'local_path': relative, 'sha256': digest(data), 'bytes': len(data)}


def save(root, manifest):
    temporary = root / 'manifest.json.tmp'
    temporary.write_text(json.dumps(manifest, ensure_ascii=False, indent=2), encoding='utf-8')
    os.replace(temporary, root / 'manifest.json')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--book', default='toeic-a1')
    parser.add_argument('--container', default='postgresql-postgres-1')
    parser.add_argument('--database', default='TomTOEIC')
    parser.add_argument('--user', default='postgres')
    parser.add_argument('--output', type=Path, default=Path(__file__).resolve().parents[1] / 'storage/book-images')
    parser.add_argument('--delay', type=float, default=0.5, help='Seconds between network requests')
    parser.add_argument('--timeout', type=float, default=30)
    parser.add_argument('--retries', type=int, default=2, help='Extra attempts for network/5xx/429 failures')
    parser.add_argument('--max-mib', type=int, default=15)
    parser.add_argument('--limit', type=int, help='Only process first N unique image URLs; useful for smoke checks')
    parser.add_argument('--plan', action='store_true', help='Export DB mapping without downloading')
    args = parser.parse_args()
    if args.delay < 0 or args.timeout <= 0 or args.retries < 0 or args.max_mib <= 0 or (args.limit is not None and args.limit <= 0):
        parser.error('Invalid download limits')
    if not re.fullmatch(r'[a-z0-9-]{1,150}', args.book):
        parser.error('Invalid book slug')
    root = args.output.resolve() / args.book
    root.mkdir(parents=True, exist_ok=True)
    # Single writer per book; interrupted stale locks must be removed after checking no process is running.
    lock = root / '.download.lock'
    try:
        with lock.open('x', encoding='ascii') as stream:
            stream.write(str(os.getpid()))
    except FileExistsError:
        parser.error(f'Book already locked: {lock}')
    try:
        return run(args, root)
    finally:
        lock.unlink(missing_ok=True)


def run(args, root):
    rows = snapshot(args.container, args.database, args.user, args.book)
    previous = root / 'manifest.json'
    manifest = json.loads(previous.read_text(encoding='utf-8')) if previous.exists() else {}
    if manifest and (manifest.get('book') != args.book or manifest.get('database') != args.database):
        raise ValueError('Existing manifest belongs to another book/database')
    manifest.update(version=1, book=args.book, database=args.database, entities=rows)
    assets = manifest.setdefault('assets', {})
    urls = list(dict.fromkeys(row['source_url'] for row in rows))
    print(f'Book={args.book}; entity links={len(rows)}; unique URLs={len(urls)}', flush=True)
    save(root, manifest)
    if not args.plan:
        selected = urls if args.limit is None else urls[:args.limit]
        for index, url in enumerate(selected, 1):
            if cached(root, assets.get(url)):
                print(f'[{index}/{len(selected)}] cached', flush=True)
                continue
            for attempt in range(args.retries + 1):
                try:
                    time.sleep(args.delay)
                    assets[url] = download(url, root, args.timeout, args.max_mib * 1024 * 1024)
                    break
                except (OSError, ValueError, HTTPError, URLError) as exc:
                    assets[url] = {'status': 'error', 'error': str(exc)}
                    retryable = not isinstance(exc, ValueError) and (not isinstance(exc, HTTPError) or exc.code in (429, 500, 502, 503, 504))
                    if attempt == args.retries or not retryable:
                        break
                    time.sleep(min(30, 2 ** (attempt + 1)))
            save(root, manifest)
            print(f'[{index}/{len(selected)}] {assets[url]["status"]}', flush=True)
    with (root / 'mapping.csv').open('w', newline='', encoding='utf-8-sig') as stream:
        fields = ['entity_type','entity_id','label','unit_id','unit_slug','book_id','book_slug','source_url','local_path','sha256','status']
        writer = csv.DictWriter(stream, fieldnames=fields)
        writer.writeheader()
        for row in rows:
            asset = assets.get(row['source_url'], {})
            writer.writerow({**row, **{key: asset.get(key, 'pending' if key == 'status' else '') for key in ('local_path','sha256','status')}})
    failed = sum(assets.get(url, {}).get('status') == 'error' for url in urls)
    ready = sum(assets.get(url, {}).get('status') == 'ok' for url in urls)
    print(f'Ready={ready}; failed={failed}; pending={len(urls)-ready-failed}; mapping={root / "mapping.csv"}', flush=True)
    return 1 if failed else 0


if __name__ == '__main__':
    try:
        sys.exit(main())
    except (ValueError, OSError, subprocess.CalledProcessError) as exc:
        print(f'Error: {exc}', file=sys.stderr)
        sys.exit(1)
