import argparse
import io
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

import download_book_images as tool


class DownloadTests(unittest.TestCase):
    def test_rejects_html_and_oversized_response(self):
        with tempfile.TemporaryDirectory() as folder:
            for body, limit in [(b'<html>login</html>', 100), (b'x' * 11, 10)]:
                with patch.object(tool, 'urlopen', return_value=io.BytesIO(body)):
                    with self.assertRaises(ValueError):
                        tool.download('https://example.com/a', Path(folder), 1, limit)
            self.assertFalse(list(Path(folder).glob('images/*')))

    def test_checks_cached_hash_and_does_not_allow_path_escape(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            body = b'\x89PNG\r\n\x1a\nexample'
            with patch.object(tool, 'urlopen', return_value=io.BytesIO(body)):
                asset = tool.download('https://example.com/a', root, 1, 100)
            self.assertTrue(tool.cached(root, asset))
            (root / asset['local_path']).write_bytes(b'corrupt')
            self.assertFalse(tool.cached(root, asset))
            self.assertFalse(tool.cached(root, {**asset, 'local_path': '../outside'}))

    def test_shared_url_has_two_entity_mappings_and_resumes(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            rows = [dict(entity_type='word', entity_id=str(index), label='word', unit_id='unit',
                         unit_slug='people', book_id='book', book_slug='toeic-a1',
                         source_url='https://example.com/a') for index in (1, 2)]
            args = argparse.Namespace(container='test', database='test', user='test', book='toeic-a1',
                                      plan=False, limit=None, retries=0, delay=0, timeout=1, max_mib=1)
            with patch.object(tool, 'snapshot', return_value=rows), patch.object(tool, 'urlopen', return_value=io.BytesIO(b'GIF89aexample')) as network:
                self.assertEqual(tool.run(args, root), 0)
                self.assertEqual(tool.run(args, root), 0)
                self.assertEqual(network.call_count, 1)
            manifest = json.loads((root / 'manifest.json').read_text(encoding='utf-8'))
            self.assertEqual(len(manifest['entities']), 2)
            self.assertEqual(len(manifest['assets']), 1)


if __name__ == '__main__':
    unittest.main()
