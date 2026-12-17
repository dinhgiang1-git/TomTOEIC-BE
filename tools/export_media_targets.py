"""Export self-hosted media generation targets and Codex micro-batches from PostgreSQL.

Usage examples:
  python backend/tools/export_media_targets.py --phase 0
  python backend/tools/export_media_targets.py --phase 1a --chunk-size 30
  python backend/tools/export_media_targets.py --phase 1b --include-ielts-a2
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import subprocess
from collections import defaultdict
from datetime import datetime, timezone
from pathlib import Path


DEFAULT_EXTERNAL_HOST = "thocodehoctiengnhat.com"
CHARACTER_POLICY = {"allHumanCharacters": "Asian", "includesSupportingAndBackgroundPeople": True}
ILLUSTRATION_POLICY = {
    "styleVersion": 3,
    "style": "simple hand-drawn 2D textbook cartoon",
    "oneMeaningPerImage": True,
    "maxPeople": 2,
    "backgroundPeople": False,
    "background": "white, generous empty space",
    "detail": "large shapes, dark navy outlines, flat muted colors, faint watercolor wash",
}

UNIT_TITLE_EN = {
    "people-relationships": "People & Relationships",
    "feelings-personality": "Feelings, Emotions & Hobbies",
    "body-health": "Body & Health",
    "food-drink": "Food & Drink",
    "home-life": "Family, Home & Clothing",
    "education": "School, Study & Knowledge",
    "shopping-money": "Shopping & Services",
    "travel-transport": "Travel & Transport",
    "nature-environment": "Nature, Animals & Weather",
    "work": "Work, Office & Finance",
    "culture-arts": "Culture, Arts & Sports",
    "media": "Communication, Media & Technology",
    "time-quantity": "Time, Position & Quantity",
    "common-actions": "Everyday Actions & Verbs",
    "qualities-description": "Qualities, Colors & Degrees",
    "general-concepts": "General Objects & Concepts",
    "grammar-words": "Function & Grammar Words",
    "society-law": "Society, Law & Governance",
    "science-technology": "Science & Technology",
}

LEVEL_ACCENT = {
    "a1": "soft sky blue",
    "a2": "soft sage green",
    "b1": "soft warm ochre",
    "b2": "muted coral terracotta",
    "c1": "deep slate indigo",
}

PHASE_CHOICES = ("0", "1a", "1b", "1", "2", "3", "4", "5")


def run_psql_json(container: str, database: str, user: str, sql: str):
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
            "-At",
            "-v",
            "ON_ERROR_STOP=1",
        ],
        input=sql.encode("utf-8"),
        capture_output=True,
        check=True,
    )
    raw = result.stdout.decode("utf-8").strip()
    return json.loads(raw) if raw else []


def make_slug(text: str, used_slugs: dict[str, str], canonical_key: str) -> str:
    base = re.sub(r"[^a-z0-9]+", "-", text.lower().strip()).strip("-")
    if not base:
        base = "item"
    base = base[:64].rstrip("-")
    existing = used_slugs.get(base)
    if existing is None or existing == canonical_key:
        used_slugs[base] = canonical_key
        return base
    suffix = hashlib.sha256(canonical_key.encode("utf-8")).hexdigest()[:6]
    candidate = f"{base[:57].rstrip('-')}-{suffix}"
    used_slugs[candidate] = canonical_key
    return candidate


def fetch_books(container: str, database: str, user: str, external_host: str, include_already_hosted: bool):
    host_filter = "" if include_already_hosted else f"WHERE b.cover_url LIKE '%{external_host}%'"
    sql = f"""
    SELECT coalesce(json_agg(row_to_json(q)), '[]'::json) FROM (
      SELECT 'grammar' AS series,
             b.slug AS book_slug,
             lower(coalesce(nullif(b.level_code, ''), b.slug)) AS level,
             b.title,
             coalesce(b.subtitle, '') AS subtitle,
             coalesce(b.description, '') AS description,
             b.cover_url AS current_url
      FROM grammar.books b
      {host_filter}
      UNION ALL
      SELECT CASE WHEN b.slug LIKE 'ielts-%' THEN 'ielts' ELSE 'toeic' END AS series,
             b.slug AS book_slug,
             lower(coalesce(nullif(b.level_code, ''), substring(b.slug FROM '(a1|a2|b1|b2|c1)$'))) AS level,
             b.title,
             coalesce(b.subtitle, '') AS subtitle,
             coalesce(b.description, '') AS description,
             b.cover_url AS current_url
      FROM vocabulary.books b
      {host_filter}
      ORDER BY 1, 2
    ) q;
    """
    return run_psql_json(container, database, user, sql)


def fetch_units_for_levels(
    container: str,
    database: str,
    user: str,
    levels: list[str],
    external_host: str,
    include_already_hosted: bool,
):
    if not levels:
        return []
    lvl_list = ", ".join(f"'{lvl}'" for lvl in levels)
    host_filter = "" if include_already_hosted else f"AND u.cover_url LIKE '%{external_host}%'"
    sql = f"""
    SELECT coalesce(json_agg(row_to_json(q)), '[]'::json) FROM (
      WITH unit_rows AS (
        SELECT substring(b.slug FROM '(a1|a2|b1|b2|c1)$') AS level,
               u.slug AS unit_slug,
               u.title AS unit_title,
               u.sort_order,
               u.cover_url AS current_url,
               b.slug AS book_slug,
               (
                 SELECT coalesce(array_agg(t ORDER BY t), ARRAY[]::text[])
                 FROM (
                   SELECT DISTINCT w.term AS t
                   FROM vocabulary.unit_words uw
                   JOIN vocabulary.words w ON w.id = uw.word_id
                   WHERE uw.unit_id = u.id
                   ORDER BY w.term
                   LIMIT 6
                 ) s
               ) AS sample_words
        FROM vocabulary.units u
        JOIN vocabulary.books b ON b.id = u.book_id
        WHERE substring(b.slug FROM '(a1|a2|b1|b2|c1)$') IN ({lvl_list})
          AND nullif(u.cover_url, '') IS NOT NULL
          {host_filter}
      )
      SELECT DISTINCT ON (level, unit_slug)
             level,
             unit_slug,
             unit_title,
             sort_order,
             current_url,
             sample_words
      FROM unit_rows
      ORDER BY level, unit_slug, CASE WHEN book_slug LIKE 'toeic-%' THEN 0 ELSE 1 END, sort_order
    ) q;
    """
    rows = run_psql_json(container, database, user, sql)
    rows.sort(key=lambda r: (levels.index(r["level"]), r.get("sort_order") or 0, r["unit_slug"]))
    return rows


def fetch_all_word_occurrences(container: str, database: str, user: str):
    sql = """
    SELECT coalesce(json_agg(row_to_json(q)), '[]'::json) FROM (
      SELECT w.id AS word_id,
             lower(trim(w.term)) AS term_key,
             trim(w.term) AS term,
             coalesce(w.part_of_speech, '') AS part_of_speech,
             coalesce(w.meaning_vi, '') AS meaning_vi,
             coalesce(w.definition_en, '') AS definition_en,
             coalesce(w.example_en, '') AS example_en,
             b.slug AS book_slug,
             u.slug AS unit_slug,
             u.title AS unit_title,
             coalesce(u.sort_order, 0) AS unit_order,
             coalesce(uw.sort_order, 0) AS word_order,
             coalesce(w.image_url, '') AS current_url
      FROM vocabulary.books b
      JOIN vocabulary.units u ON u.book_id = b.id
      JOIN vocabulary.unit_words uw ON uw.unit_id = u.id
      JOIN vocabulary.words w ON w.id = uw.word_id
      WHERE nullif(w.image_url, '') IS NOT NULL
      ORDER BY b.slug, u.sort_order, uw.sort_order, w.term
    ) q;
    """
    return run_psql_json(container, database, user, sql)


def select_words_for_phase(
    occurrences: list[dict],
    phase: str,
    include_ielts_a2: bool,
    external_host: str,
    include_already_hosted: bool,
):
    by_term: dict[str, list[dict]] = defaultdict(list)
    for row in occurrences:
        by_term[row["term_key"]].append(row)

    book_priority = [
        "toeic-a1",
        "toeic-a2",
        "toeic-b1",
        "toeic-b2",
        "toeic-c1",
        "ielts-a1",
        "ielts-a2",
        "ielts-b1",
        "ielts-b2",
        "ielts-c1",
    ]
    rank = {slug: idx for idx, slug in enumerate(book_priority)}

    def in_books(rows, targets):
        return any(r["book_slug"] in targets for r in rows)

    selected = []
    for term_key, rows in by_term.items():
        if not include_already_hosted and not any(external_host in (r["current_url"] or "") for r in rows):
            continue

        in_ta1 = in_books(rows, {"toeic-a1"})
        in_ta2 = in_books(rows, {"toeic-a2"})
        in_tb1 = in_books(rows, {"toeic-b1"})
        in_tb2 = in_books(rows, {"toeic-b2"})
        in_tc1 = in_books(rows, {"toeic-c1"})
        in_ia2 = in_books(rows, {"ielts-a2"})
        in_any_toeic = in_ta1 or in_ta2 or in_tb1 or in_tb2 or in_tc1

        match = False
        if phase == "1a":
            match = in_ta1
        elif phase == "1b":
            match = (in_ta2 and not in_ta1) or (include_ielts_a2 and in_ia2 and not in_ta1 and not in_ta2)
        elif phase == "1":
            match = in_ta1 or in_ta2 or (include_ielts_a2 and in_ia2)
        elif phase == "2":
            match = in_tb1 and not (in_ta1 or in_ta2)
        elif phase == "3":
            match = in_tb2 and not (in_ta1 or in_ta2 or in_tb1)
        elif phase == "4":
            match = in_tc1 and not (in_ta1 or in_ta2 or in_tb1 or in_tb2)
        elif phase == "5":
            match = not in_any_toeic

        if not match:
            continue

        # Pick the primary row matching the current phase book order for best unit/meaning context.
        rows_sorted = sorted(rows, key=lambda r: (rank.get(r["book_slug"], 99), r["unit_order"], r["word_order"]))
        primary = rows_sorted[0]
        if phase == "1b":
            preferred = [r for r in rows_sorted if r["book_slug"] in ("toeic-a2", "ielts-a2")]
            if preferred:
                primary = preferred[0]
        elif phase == "2":
            preferred = [r for r in rows_sorted if r["book_slug"] == "toeic-b1"]
            if preferred:
                primary = preferred[0]
        elif phase == "3":
            preferred = [r for r in rows_sorted if r["book_slug"] == "toeic-b2"]
            if preferred:
                primary = preferred[0]
        elif phase == "4":
            preferred = [r for r in rows_sorted if r["book_slug"] == "toeic-c1"]
            if preferred:
                primary = preferred[0]

        selected.append(
            {
                "term_key": term_key,
                "term": primary["term"],
                "part_of_speech": primary["part_of_speech"],
                "meaning_vi": primary["meaning_vi"],
                "definition_en": primary["definition_en"],
                "example_en": primary["example_en"],
                "book_slug": primary["book_slug"],
                "unit_slug": primary["unit_slug"],
                "unit_title": primary["unit_title"],
                "unit_order": primary["unit_order"],
                "word_order": primary["word_order"],
                "shared_books": sorted({r["book_slug"] for r in rows}),
                "current_url": primary["current_url"],
                "target_word_ids": sorted({
                    r["word_id"] for r in rows
                    if r.get("word_id")
                    and r["part_of_speech"].strip().casefold() == primary["part_of_speech"].strip().casefold()
                    and r["meaning_vi"].strip().casefold() == primary["meaning_vi"].strip().casefold()
                }),
            }
        )

    selected.sort(key=lambda r: (rank.get(r["book_slug"], 99), r["unit_order"], r["unit_slug"], r["word_order"], r["term_key"]))
    return selected


def chunk_list(items: list[dict], size: int) -> list[list[dict]]:
    return [items[i : i + size] for i in range(0, len(items), size)]


def atomic_write_json(path: Path, payload: dict) -> None:
    payload.setdefault("characterPolicy", dict(CHARACTER_POLICY))
    payload.setdefault("illustrationPolicy", dict(ILLUSTRATION_POLICY))
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(path.suffix + ".tmp")
    tmp.write_text(json.dumps(payload, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    os.replace(tmp, path)


def atomic_write_text(path: Path, text: str) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(path.suffix + ".tmp")
    tmp.write_text(text, encoding="utf-8")
    os.replace(tmp, path)


def write_codex_guide(batch_dir: Path, phase: str, batch_files: list[str], total_items: int) -> None:
    lines = [
        f"# Hướng dẫn tạo ảnh bằng Codex — Phase {phase.upper()}",
        "",
        f"- Tổng số ảnh trong phase này: **{total_items}**",
        f"- Số gói micro-batch: **{len(batch_files)}**",
        "- Style chuẩn bắt buộc đọc kèm: `docs/SELF_HOSTED_MEDIA_PROMPTS_AND_PLAN.md` (Mục 2 — Style Bible v3: đơn giản, nhìn là hiểu)",
        "",
        "## Câu lệnh mẫu copy-paste cho Codex (chạy từng gói một)",
        "",
        "```text",
        "Đọc style chuẩn trong docs/SELF_HOSTED_MEDIA_PROMPTS_AND_PLAN.md (Mục 2 - Style Bible v3).",
        f"Mở file {batch_files[0] if batch_files else '<batch-file>.json'} và dùng công cụ tạo ảnh mặc định cho item pending hoặc needs_style_review. Chỉ bỏ qua file raw đã có nếu ảnh không bị đánh dấu cần xét lại.",
        "Ảnh đã có qa.status = needs_review hoặc rejected phải viết lại cảnh theo v3; không tái sử dụng/publish như ảnh đạt chuẩn chỉ vì đã có file.",
        "Một ảnh chỉ một ý: một đồ vật hoặc một hành động/biểu cảm chính. Chỉ thêm người khi cần; tối đa hai người châu Á, không người nền, không dựng cảnh đông người. Không mô tả chi tiết tóc/da/quần áo hoặc thêm đồ trang trí.",
        "Phong cách: hoạt hình 2D vẽ tay đơn giản, viền xanh mực rõ, mảng hình lớn, màu dịu gần phẳng, chỉ một lớp màu nước rất nhẹ; nền trắng nhiều khoảng trống. Không ép vẽ kín bốn mép. Không chữ/số/watermark, không khung hay bo góc trong ảnh.",
        "Sau khi sinh, lưu từng ảnh vào raw_output_path và chạy register_generated_media.py --phase tương ứng. Kiểm tra ở 160px: có hiểu đúng nghĩa từ không, có chi tiết nào bỏ được không. Không chạy hàng loạt bằng prompt v2.",
        "```",
        "",
        "## Danh sách các gói micro-batch",
        "",
    ]
    for idx, rel in enumerate(batch_files, start=1):
        lines.append(f"{idx:02d}. `{rel}`")
    lines.extend(
        [
            "",
            "## Sau khi gen xong 1 hoặc nhiều batch, chạy nén WebP tự động:",
            "",
            "```powershell",
            f"python backend/tools/optimize_self_hosted_media.py --phase {phase}",
            "```",
            "",
        ]
    )
    atomic_write_text(batch_dir / "CODEX_INSTRUCTIONS.md", "\n".join(lines))


def build_phase(args: argparse.Namespace) -> dict:
    phase = args.phase.lower()
    root = args.output.resolve()
    manifests_dir = root / "manifests"
    batches_dir = root / "batches" / f"phase-{phase}"
    batches_dir.mkdir(parents=True, exist_ok=True)
    # Clean old json batch files for this phase so re-exporting stays clean.
    for old_file in batches_dir.glob("*.json"):
        old_file.unlink()

    used_word_slugs: dict[str, str] = {}
    items: list[dict] = []
    batch_files: list[str] = []

    if phase == "0":
        books = fetch_books(args.container, args.database, args.user, args.external_host, args.include_already_hosted)
        book_items = []
        for b in books:
            level = (b["level"] or "a1").lower()
            series = b["series"]
            asset_id = f"book:{series}:{b['book_slug']}"
            slug = f"{series}-{b['book_slug']}" if not b["book_slug"].startswith(series) else b["book_slug"]
            raw_rel = f"raw/books/{slug}.png"
            entry = {
                "id": asset_id,
                "kind": "book",
                "series": series,
                "book_slug": b["book_slug"],
                "level": level,
                "accent_color": LEVEL_ACCENT.get(level, "soft sky blue"),
                "title": b["title"],
                "subtitle": b["subtitle"],
                "description": b["description"],
                "aspect_ratio": "3:4",
                "target_size": [600, 800],
                "slug": slug,
                "raw_output_path": f"backend/storage/self-hosted-media/{raw_rel}",
                "raw_rel_path": raw_rel,
                "current_url": b["current_url"],
                "status": "pending",
            }
            book_items.append(entry)
            items.append(entry)

        batch_path = batches_dir / "01-book-covers.json"
        atomic_write_json(
            batch_path,
            {
                "schemaVersion": 1,
                "phase": phase,
                "batchId": "01-book-covers",
                "assetKind": "book",
                "aspectRatio": "3:4",
                "targetSize": "600x800",
                "styleBibleRef": "docs/SELF_HOSTED_MEDIA_PROMPTS_AND_PLAN.md",
                "count": len(book_items),
                "items": book_items,
            },
        )
        batch_files.append(f"backend/storage/self-hosted-media/batches/phase-{phase}/{batch_path.name}")
    else:
        level_map = {
            "1a": ["a1"],
            "1b": ["a2"],
            "1": ["a1", "a2"],
            "2": ["b1"],
            "3": ["b2"],
            "4": ["c1"],
            "5": [],
        }
        unit_levels = level_map[phase]
        units = fetch_units_for_levels(
            args.container,
            args.database,
            args.user,
            unit_levels,
            args.external_host,
            args.include_already_hosted,
        )
        unit_items = []
        for u in units:
            level = u["level"]
            unit_slug = u["unit_slug"]
            asset_id = f"unit:{level}:{unit_slug}"
            raw_rel = f"raw/units/{level}/{unit_slug}.png"
            entry = {
                "id": asset_id,
                "kind": "unit",
                "level": level,
                "unit_slug": unit_slug,
                "unit_title_vi": u["unit_title"],
                "unit_title_en": UNIT_TITLE_EN.get(unit_slug, unit_slug.replace("-", " ").title()),
                "sample_words": u.get("sample_words") or [],
                "aspect_ratio": "16:9",
                "target_size": [832, 416],
                "slug": f"{level}/{unit_slug}",
                "raw_output_path": f"backend/storage/self-hosted-media/{raw_rel}",
                "raw_rel_path": raw_rel,
                "current_url": u["current_url"],
                "status": "pending",
            }
            unit_items.append(entry)
            items.append(entry)

        batch_idx = 1
        if unit_items:
            for part_idx, chunk in enumerate(chunk_list(unit_items, args.chunk_size), start=1):
                suffix = f"-part{part_idx}" if len(unit_items) > args.chunk_size else ""
                fname = f"{batch_idx:02d}-unit-covers{suffix}.json"
                batch_path = batches_dir / fname
                atomic_write_json(
                    batch_path,
                    {
                        "schemaVersion": 1,
                        "phase": phase,
                        "batchId": batch_path.stem,
                        "assetKind": "unit",
                        "aspectRatio": "16:9",
                        "targetSize": "832x416",
                        "styleBibleRef": "docs/SELF_HOSTED_MEDIA_PROMPTS_AND_PLAN.md",
                        "count": len(chunk),
                        "items": chunk,
                    },
                )
                batch_files.append(f"backend/storage/self-hosted-media/batches/phase-{phase}/{fname}")
                batch_idx += 1

        occurrences = fetch_all_word_occurrences(args.container, args.database, args.user)
        selected_words = select_words_for_phase(
            occurrences,
            phase=phase,
            include_ielts_a2=args.include_ielts_a2,
            external_host=args.external_host,
            include_already_hosted=args.include_already_hosted,
        )

        # Group words cleanly by (book_slug, unit_slug) and split large units by chunk_size.
        grouped: list[tuple[tuple[str, str], list[dict]]] = []
        group_map: dict[tuple[str, str], list[dict]] = {}
        for w in selected_words:
            term_slug = make_slug(w["term_key"], used_word_slugs, w["term_key"])
            raw_rel = f"raw/words/{term_slug}.png"
            entry = {
                "id": f"word:{w['term_key']}",
                "kind": "word",
                "term_key": w["term_key"],
                "target_word_ids": w["target_word_ids"],
                "term": w["term"],
                "part_of_speech": w["part_of_speech"],
                "meaning_vi": w["meaning_vi"],
                "definition_en": w["definition_en"],
                "example_en": w["example_en"],
                "book_slug": w["book_slug"],
                "unit_slug": w["unit_slug"],
                "unit_title_vi": w["unit_title"],
                "unit_title_en": UNIT_TITLE_EN.get(w["unit_slug"], w["unit_slug"].replace("-", " ").title()),
                "shared_books": w["shared_books"],
                "aspect_ratio": "1:1",
                "target_size": [512, 512],
                "slug": term_slug,
                "raw_output_path": f"backend/storage/self-hosted-media/{raw_rel}",
                "raw_rel_path": raw_rel,
                "current_url": w["current_url"],
                "status": "pending",
            }
            items.append(entry)
            gkey = (w["book_slug"], w["unit_slug"])
            if gkey not in group_map:
                group_map[gkey] = []
                grouped.append((gkey, group_map[gkey]))
            group_map[gkey].append(entry)

        for (book_slug, unit_slug), group_items in grouped:
            chunks = chunk_list(group_items, args.chunk_size)
            for part_idx, chunk in enumerate(chunks, start=1):
                part_suffix = f"-part{part_idx}" if len(chunks) > 1 else ""
                fname = f"{batch_idx:02d}-{book_slug}-{unit_slug}{part_suffix}.json"
                batch_path = batches_dir / fname
                atomic_write_json(
                    batch_path,
                    {
                        "schemaVersion": 1,
                        "phase": phase,
                        "batchId": batch_path.stem,
                        "assetKind": "word",
                        "bookSlug": book_slug,
                        "unitSlug": unit_slug,
                        "unitTitleVi": chunk[0]["unit_title_vi"],
                        "unitTitleEn": chunk[0]["unit_title_en"],
                        "aspectRatio": "1:1",
                        "targetSize": "512x512",
                        "styleBibleRef": "docs/SELF_HOSTED_MEDIA_PROMPTS_AND_PLAN.md",
                        "count": len(chunk),
                        "items": chunk,
                    },
                )
                batch_files.append(f"backend/storage/self-hosted-media/batches/phase-{phase}/{fname}")
                batch_idx += 1

    write_codex_guide(batches_dir, phase, batch_files, len(items))

    manifest = {
        "schemaVersion": 1,
        "phase": phase,
        "generatedAt": datetime.now(timezone.utc).isoformat(),
        "database": args.database,
        "externalHostFilter": None if args.include_already_hosted else args.external_host,
        "chunkSize": args.chunk_size,
        "counts": {
            "total": len(items),
            "books": sum(1 for i in items if i["kind"] == "book"),
            "units": sum(1 for i in items if i["kind"] == "unit"),
            "words": sum(1 for i in items if i["kind"] == "word"),
            "batches": len(batch_files),
        },
        "batchFiles": batch_files,
        "items": items,
    }
    manifest_path = manifests_dir / f"phase-{phase}.json"
    atomic_write_json(manifest_path, manifest)
    return {"manifest": str(manifest_path), "batchesDir": str(batches_dir), "counts": manifest["counts"]}


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--phase", required=True, choices=PHASE_CHOICES, help="Target rollout phase (0, 1a, 1b, 1, 2, 3, 4, 5)")
    parser.add_argument("--chunk-size", type=int, default=30, help="Max items per Codex micro-batch (default: 30)")
    parser.add_argument("--include-ielts-a2", action="store_true", help="Include the 11 IELTS-A2-only words in phase 1b/1")
    parser.add_argument("--include-already-hosted", action="store_true", help="Export all items even if DB no longer points to external host")
    parser.add_argument("--external-host", default=DEFAULT_EXTERNAL_HOST)
    parser.add_argument("--container", default="postgresql-postgres-1")
    parser.add_argument("--database", default="TomTOEIC")
    parser.add_argument("--user", default="postgres")
    parser.add_argument(
        "--output",
        type=Path,
        default=Path(__file__).resolve().parents[1] / "storage/self-hosted-media",
    )
    args = parser.parse_args()
    if args.chunk_size <= 0 or args.chunk_size > 200:
        parser.error("--chunk-size must be between 1 and 200")
    summary = build_phase(args)
    print(json.dumps(summary, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
