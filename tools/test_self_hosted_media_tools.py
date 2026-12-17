"""Unit tests for export/optimize/publish self-hosted media tools."""

from __future__ import annotations

import json
import os
import subprocess
import sys
import tempfile
import unittest
import uuid
from pathlib import Path

from PIL import Image

TOOLS_DIR = Path(__file__).resolve().parent
sys.path.insert(0, str(TOOLS_DIR))

import export_media_targets as exporter  # noqa: E402
import optimize_self_hosted_media as optimizer  # noqa: E402
import publish_self_hosted_media as publisher  # noqa: E402
import register_generated_media as registrar  # noqa: E402
from publish_brand_book_covers import build_cover  # noqa: E402


class SelfHostedMediaToolsTest(unittest.TestCase):
    def test_make_slug_handles_collisions(self):
        used: dict[str, str] = {}
        first = exporter.make_slug("a.m.", used, "a.m.")
        second = exporter.make_slug("a m", used, "a m")
        self.assertEqual(first, "a-m")
        self.assertNotEqual(first, second)
        self.assertTrue(second.startswith("a-m-"))

    def test_select_words_deduplicates_across_phases(self):
        sample = [
            {
                "term_key": "afraid",
                "term": "afraid",
                "part_of_speech": "adj.",
                "meaning_vi": "sợ hãi",
                "definition_en": "feeling fear",
                "example_en": "She is afraid.",
                "book_slug": "toeic-a1",
                "unit_slug": "feelings-personality",
                "unit_title": "Cảm xúc sở thích",
                "unit_order": 2,
                "word_order": 1,
                "current_url": "https://thocodehoctiengnhat.com/x.webp",
            },
            {
                "term_key": "afraid",
                "term": "afraid",
                "part_of_speech": "adj.",
                "meaning_vi": "sợ hãi",
                "definition_en": "feeling fear",
                "example_en": "She is afraid.",
                "book_slug": "ielts-a1",
                "unit_slug": "feelings-personality",
                "unit_title": "Cảm xúc sở thích",
                "unit_order": 2,
                "word_order": 1,
                "current_url": "https://thocodehoctiengnhat.com/x.webp",
            },
            {
                "term_key": "rare-ielts",
                "term": "rare-ielts",
                "part_of_speech": "n.",
                "meaning_vi": "từ riêng ielts",
                "definition_en": "only in ielts",
                "example_en": "Example.",
                "book_slug": "ielts-a2",
                "unit_slug": "work",
                "unit_title": "Công việc",
                "unit_order": 1,
                "word_order": 1,
                "current_url": "https://thocodehoctiengnhat.com/y.webp",
            },
        ]
        sample[0]["word_id"] = "catalog-toeic"
        sample[1]["word_id"] = "catalog-ielts"
        p1a = exporter.select_words_for_phase(sample, "1a", False, "thocodehoctiengnhat.com", False)
        p1b_default = exporter.select_words_for_phase(sample, "1b", False, "thocodehoctiengnhat.com", False)
        p1b_with_ielts = exporter.select_words_for_phase(sample, "1b", True, "thocodehoctiengnhat.com", False)
        p5 = exporter.select_words_for_phase(sample, "5", False, "thocodehoctiengnhat.com", False)

        self.assertEqual([w["term_key"] for w in p1a], ["afraid"])
        self.assertEqual(p1a[0]["shared_books"], ["ielts-a1", "toeic-a1"])
        self.assertEqual(p1a[0]["target_word_ids"], ["catalog-ielts", "catalog-toeic"])
        another_sense = dict(sample[0], word_id="another-sense", meaning_vi="khác nghĩa", book_slug="toeic-b1")
        with_other_sense = exporter.select_words_for_phase(sample + [another_sense], "1a", False, "thocodehoctiengnhat.com", False)
        self.assertEqual(with_other_sense[0]["target_word_ids"], ["catalog-ielts", "catalog-toeic"])
        self.assertEqual(p1b_default, [])
        self.assertEqual([w["term_key"] for w in p1b_with_ielts], ["rare-ielts"])
        self.assertEqual([w["term_key"] for w in p5], ["rare-ielts"])

    def test_optimize_and_publish_end_to_end_dry_run_and_local_copy(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp) / "storage"
            webapp_public = Path(tmp) / "public"
            (root / "manifests").mkdir(parents=True)
            (root / "batches" / "phase-1a").mkdir(parents=True)
            (root / "raw" / "words").mkdir(parents=True)
            (root / "raw" / "units" / "a1").mkdir(parents=True)

            # Create fake Codex PNG outputs (1024x1024 and 1344x768)
            Image.new("RGB", (1024, 1024), (220, 235, 245)).save(root / "raw" / "words" / "afraid.png")
            Image.new("RGB", (1344, 768), (230, 240, 225)).save(root / "raw" / "units" / "a1" / "feelings-personality.png")

            items = [
                {
                    "id": "unit:a1:feelings-personality",
                    "kind": "unit",
                    "level": "a1",
                    "unit_slug": "feelings-personality",
                    "slug": "a1/feelings-personality",
                    "target_size": [832, 416],
                    "raw_rel_path": "raw/units/a1/feelings-personality.png",
                    "current_url": "https://thocodehoctiengnhat.com/old-unit.webp",
                    "status": "pending",
                },
                {
                    "id": "word:afraid",
                    "kind": "word",
                    "term_key": "afraid",
                    "term": "afraid",
                    "slug": "afraid",
                    "target_size": [512, 512],
                    "raw_rel_path": "raw/words/afraid.png",
                    "current_url": "https://thocodehoctiengnhat.com/old-afraid.webp",
                    "status": "pending",
                },
            ]
            manifest = {"schemaVersion": 1, "phase": "1a", "items": items}
            (root / "manifests" / "phase-1a.json").write_text(json.dumps(manifest), encoding="utf-8")
            (root / "batches" / "phase-1a" / "01-test.json").write_text(json.dumps({"items": items}), encoding="utf-8")

            self.assertEqual(registrar.register_phase(root, '1a')['registered'], 2)
            registered = json.loads((root / 'manifests/phase-1a.json').read_text())
            self.assertTrue(all(i['status'] == 'generated' for i in registered['items']))
            self.assertEqual(registrar.register_phase(root, '1a')['registered'], 0)

            # Run optimizer with 2.5% trim
            first = optimizer.process_phase(root, "1a", trim_edge=0.025, quality_override=82, force=False)
            self.assertEqual(first["newlyOptimized"], 2)
            self.assertEqual(first["missingRaw"], 0)

            # Second run should hit cache (0 newlyOptimized)
            second = optimizer.process_phase(root, "1a", trim_edge=0.025, quality_override=82, force=False)
            self.assertEqual(second["newlyOptimized"], 0)
            self.assertEqual(second["cachedUnchanged"], 2)
            self.assertEqual(registrar.register_phase(root, '1a')['registered'], 0)

            cached = json.loads((root / 'manifests/phase-1a.json').read_text())
            (root / cached['items'][1]['optimized']['rel_path']).write_bytes(b'corrupted-cache')
            repaired = optimizer.process_phase(root, '1a', 0.025, 82, False)
            self.assertEqual(repaired['newlyOptimized'], 1)
            self.assertEqual(repaired['cachedUnchanged'], 1)

            # Verify batch status synced to "optimized"
            synced_batch = json.loads((root / "batches" / "phase-1a" / "01-test.json").read_text(encoding="utf-8"))
            self.assertTrue(all(i["status"] == "optimized" for i in synced_batch["items"]))

            # Verify dimensions of output WebP files
            updated_manifest = json.loads((root / "manifests" / "phase-1a.json").read_text(encoding="utf-8"))
            for it in updated_manifest["items"]:
                out_file = root / it["optimized"]["rel_path"]
                self.assertTrue(out_file.is_file())
                with Image.open(out_file) as im:
                    self.assertEqual(list(im.size), it["target_size"])

            # Test publish CLI in r2 dry-run mode
            proc_r2 = subprocess.run(
                [
                    sys.executable,
                    str(TOOLS_DIR / "publish_self_hosted_media.py"),
                    "--phase",
                    "1a",
                    "--mode",
                    "r2",
                    "--public-base-url",
                    "https://media.dinhgiang1.xyz",
                    "--storage-root",
                    str(root),
                ],
                capture_output=True,
                text=True,
                check=True,
            )
            r2_summary = json.loads(proc_r2.stdout)
            self.assertEqual(r2_summary["readyPublished"], 2)
            self.assertFalse(r2_summary["dbApplied"])
            rel_dir = Path(r2_summary["releaseDir"])
            migrate_sql = (rel_dir / "migrate.sql").read_text(encoding="utf-8")
            rollback_sql = (rel_dir / "rollback.sql").read_text(encoding="utf-8")
            self.assertIn("https://media.dinhgiang1.xyz/vocab/words/afraid-", migrate_sql)
            self.assertIn("https://media.dinhgiang1.xyz/vocab/units/a1/feelings-personality-", migrate_sql)
            self.assertIn("SET image_url = s.old_url", rollback_sql)
            self.assertIn("t.id::text = s.entity_id", rollback_sql)
            self.assertIn("IS NOT DISTINCT FROM s.new_url", rollback_sql)

            # Test publish CLI in local-webapp copy mode (without DB apply)
            proc_local = subprocess.run(
                [
                    sys.executable,
                    str(TOOLS_DIR / "publish_self_hosted_media.py"),
                    "--phase",
                    "1a",
                    "--mode",
                    "local-webapp",
                    "--copy-local",
                    "--storage-root",
                    str(root),
                    "--webapp-public",
                    str(webapp_public),
                ],
                capture_output=True,
                text=True,
                check=True,
            )
            local_summary = json.loads(proc_local.stdout)
            self.assertEqual(local_summary["copiedToWebapp"], 2)
            copied_files = list((webapp_public / "media" / "self-hosted").rglob("*.webp"))
            self.assertEqual(len(copied_files), 2)

            # A changed source keeps the previous immutable release asset for rollback.
            previous = root / updated_manifest['items'][1]['optimized']['rel_path']
            Image.new('RGB', (1024, 1024), (255, 210, 200)).save(root / 'raw/words/afraid.png')
            optimizer.process_phase(root, '1a', 0.025, 82, False)
            self.assertTrue(previous.is_file())

            # Optimization must not bypass a human style-review hold.
            held = json.loads((root / 'manifests/phase-1a.json').read_text())
            for item in held['items']:
                item['qa'] = {'status': 'needs_review'}
            (root / 'manifests/phase-1a.json').write_text(json.dumps(held), encoding='utf-8')
            blocked = subprocess.run([
                sys.executable, str(TOOLS_DIR / 'publish_self_hosted_media.py'),
                '--phase', '1a', '--mode', 'local-webapp', '--allow-partial',
                '--storage-root', str(root),
            ], capture_output=True, text=True)
            self.assertNotEqual(blocked.returncode, 0)
            self.assertIn('No publishable optimized images', blocked.stderr)

    def test_brand_covers_contain_visible_art_and_resolve_all_internal_references(self):
        import xml.etree.ElementTree as ET
        sprite = (TOOLS_DIR.parents[1] / 'webapp/public/brand/book-covers.svg').read_text()
        for series in ('toeic', 'ielts', 'grammar'):
            for level in ('a1', 'a2', 'b1', 'b2', 'c1'):
                root = ET.fromstring(build_cover(sprite, series, level))
                ids = {node.get('id') for node in root.iter() if node.get('id')}
                uses = [node.get('href') for node in root.iter() if node.tag.endswith('}use')]
                self.assertTrue(all(ref.startswith('#') and ref[1:] in ids for ref in uses))
                self.assertGreater(len(list(root)), 1)  # Not a defs-only sprite.

    @unittest.skipUnless(os.environ.get('SELF_HOSTED_MEDIA_TEST_DOCKER'), 'Set SELF_HOSTED_MEDIA_TEST_DOCKER=1 for PostgreSQL integration')
    def test_real_postgres_rollback_preserves_each_row_and_later_changes(self):
        database = 'media_test_' + uuid.uuid4().hex[:12]
        run = lambda db, sql: publisher.run_psql('postgresql-postgres-1', db, 'postgres', sql)
        run('postgres', f'CREATE DATABASE {database};')
        try:
            run(database, '''CREATE SCHEMA vocabulary;
                CREATE TABLE vocabulary.words(id text PRIMARY KEY, term text, image_url text, updated_at timestamptz);
                INSERT INTO vocabulary.words VALUES
                ('one','afraid','old-one',now()), ('two',' Afraid ','old-two',now()),
                ('three','AFRAID',NULL,now()), ('four','other','untouched',now());''')
            up, down = publisher.build_sql_pair([{'kind':'word','term_key':'afraid','target_url':'new'}], 'release-test')
            run(database, up)
            run(database, up)  # Replay must not overwrite backups.
            run(database, "UPDATE vocabulary.words SET image_url='later-release' WHERE id='two';")
            run(database, down)
            rows = run(database, "COPY (SELECT id,coalesce(image_url,'<NULL>') FROM vocabulary.words ORDER BY id) TO STDOUT WITH CSV;")
            self.assertIn('one,old-one', rows)
            self.assertIn('two,later-release', rows)
            self.assertIn('three,<NULL>', rows)
            self.assertIn('four,untouched', rows)
            # Target IDs exclude a different sense/custom notebook row sharing the term.
            scoped_up, scoped_down = publisher.build_sql_pair([
                {'kind':'word','term_key':'afraid','target_url':'scoped', 'target_word_ids':['one']}
            ], 'release-scoped')
            run(database, scoped_up)
            scoped_rows = run(database, "COPY (SELECT id,coalesce(image_url,'<NULL>') FROM vocabulary.words ORDER BY id) TO STDOUT WITH CSV;")
            self.assertIn('one,scoped', scoped_rows)
            self.assertIn('two,later-release', scoped_rows)
            self.assertIn('three,<NULL>', scoped_rows)
            run(database, scoped_down)
        finally:
            run('postgres', f'DROP DATABASE {database};')


if __name__ == "__main__":
    unittest.main()
