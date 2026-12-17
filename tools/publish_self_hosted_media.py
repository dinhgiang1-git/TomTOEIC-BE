"""Publish optimized self-hosted media (R2 or local static) and generate/apply safe DB migrations.

Default mode is DRY-RUN (no network upload, no DB writes):
  - Validates sha256 checksums of all optimized images in the phase manifest.
  - Builds immutable target URLs (Cloudflare R2 or local static path).
  - Writes backup_mapping.csv, migrate.sql, and rollback.sql into releases/.

Examples:
  # 1. Dry-run plan for Cloudflare R2:
  python backend/tools/publish_self_hosted_media.py --phase 1a --mode r2 --public-base-url https://media.dinhgiang1.xyz

  # 2. Upload to Cloudflare R2 and apply SQL migration to PostgreSQL:
  python backend/tools/publish_self_hosted_media.py --phase 1a --mode r2 --public-base-url https://media.dinhgiang1.xyz --upload --apply-db

  # 3. Self-host locally inside webapp/public/media/self-hosted (no R2 needed):
  python backend/tools/publish_self_hosted_media.py --phase 1a --mode local-webapp --copy-local --apply-db
"""

from __future__ import annotations

import argparse
import csv
import hashlib
import json
import os
import shutil
import subprocess
import uuid
from datetime import datetime, timezone
from pathlib import Path
from urllib.parse import quote, urlparse


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


def sql_quote(value: str) -> str:
    return "'" + value.replace("'", "''") + "'"


def r2_client_from_env():
    names = ("R2_ENDPOINT", "R2_ACCESS_KEY_ID", "R2_SECRET_ACCESS_KEY", "R2_BUCKET")
    missing = [k for k in names if not os.environ.get(k)]
    if missing:
        raise ValueError(f"Missing required R2 environment variables: {', '.join(missing)}")
    endpoint = os.environ["R2_ENDPOINT"]
    parsed = urlparse(endpoint)
    if parsed.scheme != "https" or not parsed.hostname or parsed.query or parsed.fragment:
        raise ValueError("Invalid R2_ENDPOINT (must be clean HTTPS origin)")
    try:
        import boto3
        from botocore.config import Config
    except ImportError as exc:
        raise ValueError("Install boto3 before using --upload: pip install boto3") from exc
    client = boto3.client(
        "s3",
        endpoint_url=endpoint,
        region_name="auto",
        aws_access_key_id=os.environ["R2_ACCESS_KEY_ID"],
        aws_secret_access_key=os.environ["R2_SECRET_ACCESS_KEY"],
        config=Config(connect_timeout=5, read_timeout=20, retries={"max_attempts": 3}),
    )
    return client, os.environ["R2_BUCKET"]


def object_key_for_item(item: dict) -> str:
    opt = item["optimized"]
    rel = opt["rel_path"]  # optimized/words/foo-12345678.webp
    if not rel.startswith("optimized/"):
        raise ValueError(f"Unexpected optimized path: {rel}")
    sub = rel[len("optimized/") :]
    if item["kind"] in ("word", "unit"):
        return f"vocab/{sub}"
    return sub


def build_target_url(mode: str, object_key: str, public_base_url: str | None, public_prefix: str) -> str:
    if mode == "r2":
        if not public_base_url:
            raise ValueError("--public-base-url is required for --mode r2")
        parsed = urlparse(public_base_url)
        if parsed.scheme != "https" or not parsed.hostname or parsed.query or parsed.fragment:
            raise ValueError("--public-base-url must be a clean HTTPS base URL")
        return public_base_url.rstrip("/") + "/" + quote(object_key, safe="/")
    prefix = "/" + public_prefix.strip("/")
    return f"{prefix}/{quote(object_key, safe='/')}"


def build_sql_pair(planned: list[dict], release_id: str | None = None) -> tuple[str, str]:
    """Snapshot actual row URLs, including duplicates with different URLs, in one transaction."""
    release = sql_quote(release_id or uuid.uuid4().hex)
    backup_table = "public.self_hosted_media_url_backup"
    targets = []
    for entry in planned:
        kind = entry["kind"]
        if kind == "word":
            table, column = "vocabulary.words", "image_url"
            predicate = f"lower(trim(t.term)) = {sql_quote(entry['term_key'])}"
            # A shared spelling can also occur in another sense or in a user's notebook.
            # Explicit catalog row IDs keep publication scoped to the reviewed meaning.
            target_ids = entry.get("target_word_ids")
            if target_ids is not None:
                if not isinstance(target_ids, list) or not target_ids or not all(isinstance(i, str) and i for i in target_ids):
                    raise ValueError("target_word_ids must be a non-empty list of word IDs")
                predicate += " AND t.id::text IN (" + ", ".join(sql_quote(i) for i in sorted(set(target_ids))) + ")"
        elif kind == "unit":
            table, column = "vocabulary.units", "cover_url"
            predicate = (
                f"t.slug = {sql_quote(entry['unit_slug'])} AND EXISTS ("
                "SELECT 1 FROM vocabulary.books b WHERE b.id = t.book_id "
                f"AND b.slug LIKE {sql_quote('%-' + entry['level'])})"
            )
        elif kind == "book":
            table = "grammar.books" if entry["series"] == "grammar" else "vocabulary.books"
            column = "cover_url"
            predicate = f"t.slug = {sql_quote(entry['book_slug'])}"
        else:
            raise ValueError(f"Unknown kind: {kind}")
        targets.append((table, column, predicate, sql_quote(entry["target_url"])))

    up_lines = [
        "-- Auto-generated self-hosted media migration",
        "BEGIN;",
        f"CREATE TABLE IF NOT EXISTS {backup_table} ("
        "release_id text NOT NULL, table_name text NOT NULL, entity_id text NOT NULL, "
        "old_url text, new_url text NOT NULL, created_at timestamptz NOT NULL DEFAULT now(), "
        "PRIMARY KEY (release_id, table_name, entity_id));",
    ]
    down_lines = [
        "-- Auto-generated rollback to previous URLs",
        "BEGIN;",
    ]

    for table in sorted({t[0] for t in targets}):
        up_lines.append(f"LOCK TABLE {table} IN SHARE ROW EXCLUSIVE MODE;")
    for table, column, predicate, new_url in targets:
        up_lines.append(
            f"INSERT INTO {backup_table} (release_id, table_name, entity_id, old_url, new_url) "
            f"SELECT {release}, {sql_quote(table)}, t.id::text, t.{column}, {new_url} "
            f"FROM {table} t WHERE {predicate} AND t.{column} IS DISTINCT FROM {new_url} "
            "ON CONFLICT DO NOTHING;"
        )
    for table, column in sorted({(t[0], t[1]) for t in targets}):
        scope = (
            f"s.release_id = {release} AND s.table_name = {sql_quote(table)} "
            "AND t.id::text = s.entity_id"
        )
        up_lines.append(
            f"UPDATE {table} t SET {column} = s.new_url, updated_at = now() "
            f"FROM {backup_table} s WHERE {scope} AND t.{column} IS NOT DISTINCT FROM s.old_url;"
        )
        down_lines.append(
            f"UPDATE {table} t SET {column} = s.old_url, updated_at = now() "
            f"FROM {backup_table} s WHERE {scope} AND t.{column} IS NOT DISTINCT FROM s.new_url;"
        )

    up_lines.append("COMMIT;")
    down_lines.append("COMMIT;")
    return "\n".join(up_lines) + "\n", "\n".join(down_lines) + "\n"


def run_psql(container: str, database: str, user: str, sql_text: str) -> str:
    result = subprocess.run(
        [
            os.environ.get("DOCKER_BIN", "docker"),
            "exec",
            "-i",
            container,
            "psql",
            "-X",
            "-U",
            user,
            "-d",
            database,
            "-v",
            "ON_ERROR_STOP=1",
        ],
        input=sql_text.encode("utf-8"),
        capture_output=True,
        check=True,
    )
    return result.stdout.decode("utf-8")


def audit_remaining(container: str, database: str, user: str, external_host: str) -> str:
    sql = f"""
    SELECT 'vocab.words' AS tbl, count(*) FILTER (WHERE image_url LIKE '%{external_host}%') AS remaining_external FROM vocabulary.words
    UNION ALL
    SELECT 'vocab.units', count(*) FILTER (WHERE cover_url LIKE '%{external_host}%') FROM vocabulary.units
    UNION ALL
    SELECT 'vocab.books', count(*) FILTER (WHERE cover_url LIKE '%{external_host}%') FROM vocabulary.books
    UNION ALL
    SELECT 'grammar.books', count(*) FILTER (WHERE cover_url LIKE '%{external_host}%') FROM grammar.books;
    """
    return run_psql(container, database, user, sql)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--phase", required=True, help="Phase name (0, 1a, 1b, 1, 2, 3, 4, 5)")
    parser.add_argument("--mode", choices=("r2", "local-webapp", "local-backend"), default="r2")
    parser.add_argument("--public-base-url", help="Stable HTTPS origin for --mode r2 (e.g. https://media.dinhgiang1.xyz)")
    parser.add_argument(
        "--public-prefix",
        default="/media/self-hosted",
        help="URL path prefix for local-webapp or local-backend modes (default: /media/self-hosted)",
    )
    parser.add_argument("--upload", action="store_true", help="Upload optimized WebP files to Cloudflare R2 (--mode r2)")
    parser.add_argument("--copy-local", action="store_true", help="Copy optimized WebP files into webapp/public (--mode local-webapp)")
    parser.add_argument("--apply-db", action="store_true", help="Apply migrate.sql directly into PostgreSQL")
    parser.add_argument("--allow-partial", action="store_true", help="Publish only items already optimized even if phase is incomplete")
    parser.add_argument("--external-host", default="thocodehoctiengnhat.com")
    parser.add_argument("--container", default="postgresql-postgres-1")
    parser.add_argument("--database", default="TomTOEIC")
    parser.add_argument("--user", default="postgres")
    parser.add_argument(
        "--storage-root",
        type=Path,
        default=Path(__file__).resolve().parents[1] / "storage/self-hosted-media",
    )
    parser.add_argument(
        "--webapp-public",
        type=Path,
        default=Path(__file__).resolve().parents[2] / "webapp/public",
    )
    args = parser.parse_args()

    storage_root = args.storage_root.resolve()
    phase = args.phase.lower()
    manifest_path = storage_root / "manifests" / f"phase-{phase}.json"
    if not manifest_path.is_file():
        raise FileNotFoundError(f"Manifest not found: {manifest_path}")

    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    ready_items = [
        i for i in manifest["items"]
        if i.get("status") == "optimized" and i.get("optimized")
        and i.get("qa", {}).get("status") not in ("needs_review", "rejected")
    ]
    pending_count = len(manifest["items"]) - len(ready_items)

    if not ready_items:
        raise ValueError(f"No publishable optimized images for phase {phase}. Optimize images and resolve any QA review holds first.")
    if pending_count > 0 and not args.allow_partial:
        raise ValueError(
            f"Phase {phase} still has {pending_count} pending item(s). Pass --allow-partial to publish the {len(ready_items)} ready item(s)."
        )

    # Validate checksums for every ready file before any upload or copy.
    planned = []
    for item in ready_items:
        if args.apply_db and item["kind"] == "word" and not item.get("target_word_ids"):
            raise ValueError(f"Word {item['id']} needs reviewed target_word_ids before --apply-db; resolve catalog rows and meanings first.")
        opt = item["optimized"]
        local_file = (storage_root / opt["rel_path"]).resolve()
        if not local_file.is_file():
            raise FileNotFoundError(f"Optimized file missing on disk: {local_file}")
        actual_sha = sha256_file(local_file)
        if actual_sha != opt["sha256"]:
            raise ValueError(f"Checksum mismatch for {local_file}; re-run optimize_self_hosted_media.py")
        obj_key = object_key_for_item(item)
        target_url = build_target_url(args.mode, obj_key, args.public_base_url, args.public_prefix)
        planned.append(
            {
                "id": item["id"],
                "kind": item["kind"],
                "term_key": item.get("term_key"),
                "target_word_ids": item.get("target_word_ids"),
                "level": item.get("level"),
                "unit_slug": item.get("unit_slug"),
                "series": item.get("series"),
                "book_slug": item.get("book_slug"),
                "local_file": str(local_file),
                "object_key": obj_key,
                "sha256": actual_sha,
                "bytes": local_file.stat().st_size,
                "current_url": item.get("current_url", ""),
                "target_url": target_url,
            }
        )

    stamp = datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%S%fZ")
    release_dir = storage_root / "releases" / f"phase-{phase}-{stamp}"
    release_dir.mkdir(parents=True, exist_ok=True)

    release_id = release_dir.name
    migrate_sql, rollback_sql = build_sql_pair(planned, release_id)
    (release_dir / "migrate.sql").write_text(migrate_sql, encoding="utf-8")
    (release_dir / "rollback.sql").write_text(rollback_sql, encoding="utf-8")

    with (release_dir / "backup_mapping.csv").open("w", encoding="utf-8", newline="") as f:
        writer = csv.DictWriter(
            f,
            fieldnames=["id", "kind", "object_key", "sha256", "bytes", "current_url", "target_url"],
        )
        writer.writeheader()
        for row in planned:
            writer.writerow({k: row[k] for k in writer.fieldnames})

    uploaded_count = 0
    copied_count = 0
    if args.mode == "r2" and args.upload:
        client, bucket = r2_client_from_env()
        for row in planned:
            with Path(row["local_file"]).open("rb") as stream:
                client.put_object(
                    Bucket=bucket,
                    Key=row["object_key"],
                    Body=stream,
                    ContentType="image/webp",
                    CacheControl="public, max-age=31536000, immutable",
                    Metadata={"sha256": row["sha256"]},
                )
            uploaded_count += 1
    elif args.mode == "local-webapp" and args.copy_local:
        dest_base = args.webapp_public.resolve() / args.public_prefix.strip("/")
        for row in planned:
            dest_file = dest_base / row["object_key"]
            dest_file.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(row["local_file"], dest_file)
            copied_count += 1

    db_applied = False
    audit_output = None
    if args.apply_db:
        if args.mode == "local-backend":
            raise ValueError("local-backend serving is not implemented; use local-webapp or r2.")
        if args.mode == "r2" and not args.upload:
            raise ValueError("Refusing --apply-db in --mode r2 without --upload (images would 404).")
        if args.mode == "local-webapp" and not args.copy_local:
            raise ValueError("Refusing --apply-db in --mode local-webapp without --copy-local (images would 404).")
        run_psql(args.container, args.database, args.user, migrate_sql)
        db_applied = True
        backup_csv = run_psql(
            args.container, args.database, args.user,
            "COPY (SELECT table_name, entity_id, old_url, new_url "
            "FROM public.self_hosted_media_url_backup "
            f"WHERE release_id = {sql_quote(release_id)} ORDER BY table_name, entity_id) "
            "TO STDOUT WITH (FORMAT CSV, HEADER true);",
        )
        (release_dir / "backup_rows.csv").write_text(backup_csv, encoding="utf-8")
        audit_output = audit_remaining(args.container, args.database, args.user, args.external_host)
        (release_dir / "audit.txt").write_text(audit_output, encoding="utf-8")

    result = {
        "phase": phase,
        "mode": args.mode,
        "readyPublished": len(planned),
        "pendingInPhase": pending_count,
        "uploadedToR2": uploaded_count,
        "copiedToWebapp": copied_count,
        "dbApplied": db_applied,
        "releaseDir": str(release_dir),
        "releaseId": release_id,
    }
    (release_dir / "release-summary.json").write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(result, ensure_ascii=False, indent=2))
    if audit_output:
        print(audit_output)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
