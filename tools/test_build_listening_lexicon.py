import importlib.util
import json
from pathlib import Path
import tempfile
import unittest

spec = importlib.util.spec_from_file_location('lexicon', Path(__file__).with_name('build_listening_lexicon.py'))
mod = importlib.util.module_from_spec(spec)
spec.loader.exec_module(mod)


class LexiconTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.base = Path(self.temp.name)
        self.counter = 0

    def source(self, rows, kind='vocabulary', **overrides):
        self.counter += 1
        data = {'provenance': {'source': 'Fixture source', 'sourceUrl': 'https://example.org/dictionary',
                               'license': 'CC-BY-SA-4.0'}, 'entries': rows}
        data.update(overrides)
        path = self.base / ('source%d.json' % self.counter)
        path.write_text(json.dumps(data, ensure_ascii=False), encoding='utf-8')
        return kind, path

    def test_priority_and_provenance(self):
        a = self.source([{'term': 'desk', 'ipaUs': '/desk/'}])
        b = self.source([{'headword': 'desk', 'ipaUs': '/dɛsk/', 'sourceUrl': 'https://example.org/desk'}], 'dictionary')
        c = self.source([{'term': 'desk', 'ipa': '/dɪsk/', 'accent': 'us'}], 'licensed')
        out, report = mod.build([c, b, a], 'us')
        self.assertEqual(out['entries'][0]['ipa'], 'desk')
        self.assertEqual(out['entries'][0]['tier'], 1)
        self.assertEqual(len(out['entries'][0]['provenance'][0]['sourceSha256']), 64)
        self.assertEqual(report['byTier'], {'1': 1})

    def test_requested_accent_only(self):
        source = self.source([{'term': 'car', 'ipaUs': '/kɑr/', 'ipaUk': '/kɑː/'},
                              {'term': 'only', 'ipaUk': '/əʊnli/'}, {'term': 'vague', 'ipa': '/veɪɡ/', 'ipaUs': None, 'ipaUk': None}])
        us, _ = mod.build([source], 'us')
        uk, _ = mod.build([source], 'uk')
        self.assertEqual([(r['term'], r['ipa']) for r in us['entries']], [('car', 'kɑr')])
        self.assertEqual(uk['entries'][0]['ipa'], 'kɑː')
        self.assertEqual(len(uk['entries']), 2)

    def test_explicit_verified_legacy_accent(self):
        source = self.source([{'term': 'desk', 'ipa': '/desk/'}])
        self.assertEqual(mod.build([source], 'us')[0]['entries'], [])
        self.assertEqual(len(mod.build([source], 'us', vocabulary_accent='us')[0]['entries']), 1)
        self.assertEqual(mod.build([source], 'uk', vocabulary_accent='us')[0]['entries'], [])

    def test_explicit_wrong_accent_never_fallback(self):
        source = self.source([{'term': 'car', 'ipa': '/kɑː/', 'accent': 'uk'}])
        self.assertEqual(mod.build([source], 'us', vocabulary_accent='us')[0]['entries'], [])

    def test_ambiguity_suppresses_without_lower_tier_fallback(self):
        a = self.source([{'term': 'wind', 'ipaUs': '/wɪnd/'}, {'term': 'wind', 'ipaUs': '/waɪnd/'}])
        b = self.source([{'headword': 'wind', 'ipaUs': '/wɪnd/'}], 'dictionary')
        out, report = mod.build([a, b], 'us')
        self.assertEqual(out['entries'], [])
        self.assertEqual(report['ambiguous']['wind']['tier'], 1)

    def test_duplicate_identical_values_not_ambiguous(self):
        source = self.source([{'term': 'desk', 'ipaUs': '/desk/'}, {'term': 'DESK', 'ipaUs': '[desk]'}])
        out, report = mod.build([source], 'us')
        self.assertEqual(len(out['entries']), 1)
        self.assertFalse(report['ambiguous'])

    def test_known_heteronyms_always_require_context(self):
        source = self.source([{'term': word, 'ipaUs': '/riːd/'} for word in mod.HETERONYMS])
        out, report = mod.build([source], 'us')
        self.assertEqual(out['entries'], [])
        self.assertEqual(set(report['heteronyms']), mod.HETERONYMS)

    def test_normalization_contractions_and_no_morphology(self):
        source = self.source([{'term': 'Don’t', 'ipaUs': '/doʊnt/'}, {'term': 'ＤＥＳＫ', 'ipaUs': '/desk/'}])
        out, _ = mod.build([source], 'us')
        lookup = {r['term']: r['ipa'] for r in out['entries']}
        self.assertEqual(lookup["don't"], 'doʊnt')
        self.assertEqual(mod.normalize('“DESK,”'), 'desk')
        self.assertNotIn('desks', lookup)
        self.assertNotIn('do', lookup)
        self.assertNotIn('not', lookup)

    def test_no_reading_or_function_word_defaults(self):
        source = self.source([{'term': 'desk', 'reading': 'desk'}, {'term': 'office space', 'ipaUs': '/a/'}])
        out, _ = mod.build([source], 'us')
        self.assertEqual(out['entries'], [])

    def test_prepared_dictionary_schema(self):
        source = self.source([{'headword': 'you', 'ipaUs': '/juː/', 'meaningVi': 'bạn',
                               'sourceUrl': 'https://vi.wiktionary.org/wiki/you'}], 'dictionary',
                             provenance={}, sourceName='Kaikki', sourceUrl='https://kaikki.org/viwiktionary/', license='CC-BY-SA / GFDL', attribution='Wiktionary contributors', sourceChecksum='a' * 64)
        out, _ = mod.build([source], 'us')
        self.assertEqual(out['entries'][0]['provenance'][0]['sourceUrl'], 'https://vi.wiktionary.org/wiki/you')
        self.assertEqual(out['entries'][0]['provenance'][0]['attribution'], 'Wiktionary contributors')
        self.assertEqual(out['entries'][0]['provenance'][0]['upstreamSourceChecksum'], 'a' * 64)

    def test_missing_and_unrecognized_license_rejected(self):
        for license_text in ['', 'unknown', 'All rights reserved']:
            source = self.source([], 'licensed', provenance={'source': 'x', 'sourceUrl': 'https://example.org', 'license': license_text})
            with self.assertRaises(ValueError):
                mod.build([source], 'us')

    def test_bad_ipa_and_url(self):
        source = self.source([{'term': 'bad', 'ipaUs': '<script>'}, {'term': 'digit', 'ipaUs': '/a1/'}])
        self.assertEqual(mod.build([source], 'us')[0]['entries'], [])
        bad = self.source([{'term': 'desk', 'ipaUs': '/desk/', 'sourceUrl': 'javascript:alert(1)'}])
        with self.assertRaises(ValueError):
            mod.build([bad], 'us')

    def test_source_bounds_and_aliases(self):
        source = self.source([{'term': 'desk', 'ipaUs': '/desk/'}])
        with self.assertRaises(ValueError):
            mod.build([source], 'us', max_file_bytes=2)
        with self.assertRaises(ValueError):
            mod.build([source, (source[0], source[1].parent / '.' / source[1].name)], 'us')
        with self.assertRaises(ValueError):
            mod.build([source], 'us', max_entries=0)
        with self.assertRaises(ValueError):
            mod.build([source] * 11, 'us')
        two = self.source([{'term': 'one'}, {'term': 'two'}])
        with self.assertRaises(ValueError):
            mod.build([two], 'us', max_entries=1)

    def test_output_report_aliases_and_no_overwrite(self):
        source = self.source([])
        out, report = self.base / 'out.json', self.base / 'report.json'
        original = source[1].read_bytes()
        for a, b in [(source[1], report), (out, source[1]), (out, out)]:
            with self.assertRaises(ValueError):
                mod.write_outputs([source], a, b, {}, {})
        self.assertEqual(source[1].read_bytes(), original)
        mod.write_outputs([source], out, report, {'entries': []}, {'outputEntries': 0})
        before = out.read_bytes()
        with self.assertRaises(ValueError):
            mod.write_outputs([source], out, report, {}, {})
        self.assertEqual(before, out.read_bytes())

    def ipa_fixture(self, text):
        path = self.base / 'en_US.txt'
        path.write_text(text, encoding='utf-8')
        license_path = self.base / 'LICENSE'
        license_path.write_text('The MIT License (MIT)\nCopyright (c) 2016 dohliam\nPermission is hereby granted, free of charge.\nTHE SOFTWARE IS PROVIDED AS IS.', encoding='utf-8')
        return {'path': path, 'license': license_path, 'sourceUrl': 'https://example.org/en_US.txt'}

    def test_ipa_dict_alternatives_and_license_notice(self):
        source = self.ipa_fixture("a\t/ˈeɪ/, /ə/\ndesk\t/dɛsk/\n'em\t/əm/\n")
        out, report = mod.build([], 'us', ipa_dict=source)
        lookup = {r['term']: r for r in out['entries']}
        self.assertIn("'em", lookup)
        self.assertNotIn('a', lookup)
        self.assertEqual(report['ambiguous']['a']['ipaOptions'], ['ə', 'ˈeɪ'])
        self.assertIn('Permission is hereby granted', out['provenance']['sources'][0]['licenseNotice'])
        self.assertEqual(len(report['sources'][0]['sha256']), 64)
        self.assertEqual(len(report['sources'][0]['licenseSha256']), 64)
        self.assertNotIn('licenseNotice', lookup['desk']['provenance'][0])
        self.assertEqual(lookup['desk']['tier'], 3)

    def test_ipa_dict_malformed_and_accent_mismatch(self):
        source = self.ipa_fixture('desk\t/desk/\n')
        with self.assertRaises(ValueError):
            mod.build([], 'uk', ipa_dict=source)
        for text in ['desk no tab', 'desk\t/desk/, broken', 'desk\t/a1/']:
            source['path'].write_text(text, encoding='utf-8')
            with self.assertRaises(ValueError):
                mod.build([], 'us', ipa_dict=source)

    def test_ipa_dict_priority_bounds_and_protected_license(self):
        source = self.ipa_fixture('desk\t/dɛsk/\n')
        vocab = self.source([{'term': 'desk', 'ipaUs': '/desk/'}])
        out, report = mod.build([vocab], 'us', ipa_dict=source)
        self.assertEqual(out['entries'][0]['ipa'], 'desk')
        with self.assertRaises(ValueError):
            mod.build([], 'us', max_file_bytes=1, ipa_dict=source)
        before = source['license'].read_bytes()
        with self.assertRaises(ValueError):
            mod.write_outputs([('ipa-dict', source['path']), ('license', source['license'])], source['license'], self.base / 'report.json', out, report)
        self.assertEqual(source['license'].read_bytes(), before)
        source['license'].write_text('MIT', encoding='utf-8')
        with self.assertRaises(ValueError):
            mod.build([], 'us', ipa_dict=source)

    def test_explicit_variants_shows_all_without_context_claim(self):
        source = self.source([{'term': 'wind', 'ipaUs': '/wɪnd/'}, {'term': 'wind', 'ipaUs': '/waɪnd/'}])
        self.assertEqual(mod.build([source], 'us')[0]['entries'], [])
        out, report = mod.build([source], 'us', ambiguous_policy='variants')
        entry = out['entries'][0]
        self.assertEqual(set(entry['ipaAlternatives']), {'wɪnd', 'waɪnd'})
        self.assertEqual(entry['ipa'], ' · '.join(sorted(entry['ipaAlternatives'])))
        self.assertEqual(entry['selectionPolicy'], 'all_attested_variants_context_not_verified')
        self.assertTrue(report['contextNotVerified'])
        self.assertEqual(report['variantsShown'], 1)
        self.assertEqual(report['singlePronunciationEntries'], 0)

    def test_variants_still_suppresses_heteronyms_and_lower_tier(self):
        a = self.source([{'term': 'read', 'ipaUs': '/riːd/'}, {'term': 'read', 'ipaUs': '/rɛd/'},
                         {'term': 'wind', 'ipaUs': '/wɪnd/'}, {'term': 'wind', 'ipaUs': '/waɪnd/'}])
        b = self.source([{'headword': 'wind', 'ipaUs': '/lower/'}], 'dictionary')
        out, report = mod.build([a, b], 'us', ambiguous_policy='variants')
        self.assertEqual([r['term'] for r in out['entries']], ['wind'])
        self.assertNotIn('lower', out['entries'][0]['ipaAlternatives'])
        self.assertIn('read', report['heteronyms'])

    def test_variants_oversized_is_suppressed_not_truncated(self):
        source = self.source([{'term': 'wind', 'ipaUs': '/' + 'a' * 60 + '/'},
                              {'term': 'wind', 'ipaUs': '/' + 'b' * 60 + '/'}])
        out, report = mod.build([source], 'us', ambiguous_policy='variants')
        self.assertEqual(out['entries'], [])
        self.assertGreater(report['oversizedVariants']['wind'], 100)
        self.assertEqual(report['variantEntries'], 0)


if __name__ == '__main__':
    unittest.main()
