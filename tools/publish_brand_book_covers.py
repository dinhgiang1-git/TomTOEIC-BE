"""Reuse existing mascot SVG artwork as standalone book covers, with row-specific rollback.

The book-covers.svg sprite contains only defs and would be blank as an img URL.
Default: create standalone assets and a SQL release. Add --apply-db to apply it.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import re
from datetime import datetime, timezone
from pathlib import Path

from export_media_targets import fetch_books
from publish_self_hosted_media import build_sql_pair, run_psql, sql_quote


COLORS = {'a1': '#d5e8f5', 'a2': '#dce8db', 'b1': '#f1e3ba', 'b2': '#efc9bc', 'c1': '#d9dcec'}


def build_cover(sprite: str, series: str, level: str) -> str:
    if series not in ('toeic', 'ielts', 'grammar') or level not in COLORS:
        raise ValueError('Unsupported book series or level')
    code = 'c1-c2' if level == 'c1' else level
    portrait = f'{series}-{code}'
    backdrop = portrait if series == 'ielts' else series
    for ref in (portrait, backdrop + '-print'):
        if f'id="{ref}"' not in sprite:
            raise ValueError(f'Sprite artwork missing: {ref}')
    defs = re.search(r'<defs>.*?</defs>', sprite, re.S)
    if defs is None:
        raise ValueError('Sprite defs missing')
    return (
        '<svg xmlns="http://www.w3.org/2000/svg" width="600" height="800" viewBox="0 0 220 293.333">'
        + defs.group(0)
        + f'<rect width="220" height="293.333" fill="{COLORS[level]}"/>'
        + '<g fill="none" stroke-linejoin="round" stroke-linecap="round">'
        + f'<use href="#{backdrop}-print"/>'
        + '<svg x="15" y="105" width="200" height="189" viewBox="0 0 144 136" '
        + 'fill="none" stroke="#19283e" stroke-width="2.8" stroke-linecap="round" stroke-linejoin="round">'
        + f'<use href="#{portrait}"/></svg></g></svg>\n'
    )


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apply-db', action='store_true')
    parser.add_argument('--container', default='postgresql-postgres-1')
    parser.add_argument('--database', default='TomTOEIC')
    parser.add_argument('--user', default='postgres')
    args = parser.parse_args()
    project = Path(__file__).resolve().parents[2]
    public = project / 'webapp/public'
    sprite = (public / 'brand/book-covers.svg').read_text(encoding='utf-8')
    books = fetch_books(args.container, args.database, args.user, 'thocodehoctiengnhat.com', True)
    planned = []
    for book in books:
        art = build_cover(sprite, book['series'], book['level']).encode('utf-8')
        digest = hashlib.sha256(art).hexdigest()[:8]
        name = f"{book['series']}-{book['level']}-{digest}.svg"
        dest = public / 'brand/books' / name
        dest.parent.mkdir(parents=True, exist_ok=True)
        dest.write_bytes(art)
        planned.append(dict(book, kind='book', target_url=f'/brand/books/{name}'))
    release_id = 'brand-books-' + datetime.now(timezone.utc).strftime('%Y%m%dT%H%M%S%fZ')
    release = project / 'backend/storage/self-hosted-media/releases' / release_id
    release.mkdir(parents=True)
    up, down = build_sql_pair(planned, release_id)
    (release / 'migrate.sql').write_text(up, encoding='utf-8')
    (release / 'rollback.sql').write_text(down, encoding='utf-8')
    (release / 'asset_mapping.json').write_text(json.dumps(planned, ensure_ascii=False, indent=2), encoding='utf-8')
    if args.apply_db:
        run_psql(args.container, args.database, args.user, up)
        csv = run_psql(args.container, args.database, args.user,
            'COPY (SELECT table_name, entity_id, old_url, new_url FROM public.self_hosted_media_url_backup '
            f'WHERE release_id={sql_quote(release_id)} ORDER BY table_name, entity_id) TO STDOUT WITH (FORMAT CSV, HEADER true);')
        (release / 'backup_rows.csv').write_text(csv, encoding='utf-8')
    result = {'covers': len(planned), 'dbApplied': args.apply_db, 'releaseDir': str(release)}
    (release / 'release-summary.json').write_text(json.dumps(result, indent=2), encoding='utf-8')
    print(json.dumps(result, indent=2))


if __name__ == '__main__':
    main()
