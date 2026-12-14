"""Build an accent-specific, licensed exact IPA lexicon offline; no phoneme generation.

Inputs: vocabulary export {provenance, entries:[{term,ipaUs?,ipaUk?,ipa?,accent?}]};
prepared dictionary {sourceName,sourceUrl,license,entries:[{headword,ipaUs?,ipaUk?}]};
licensed lexicon {provenance:{source,license,sourceUrl,accent?},entries:[{term,ipa...}]}.
Generic ipa requires explicit accent metadata, or --vocabulary-accent for a separately
verified legacy export. Untagged coalesced US/UK exports are skipped by default.
"""
import argparse
from collections import Counter
import hashlib
import json
from pathlib import Path
import re
import unicodedata
from urllib.parse import urlparse

HETERONYMS = frozenset({'read', 'live', 'lead', 'record', 'present'})
MAX_FILES = 10
MAX_BYTES = 256_000_000
MAX_ENTRIES = 1_000_000
OPEN_LICENSE = re.compile(r'(?i)(CC[ -]?(?:BY|0)|GFDL|MIT|Apache|BSD|public[ -]domain|GPL)')


def normalize(term):
    if not isinstance(term, str):
        return ''
    term = unicodedata.normalize('NFKC', term).replace('\u2019', "'").replace('\u2018', "'").casefold().strip()
    term = term.strip('.,!?;:()[]{}"“”')
    return term if len(term) <= 120 and re.fullmatch(r"'?[a-z]+(?:['-][a-z]+)*", term) else ''


def accent_name(value):
    return {'us': 'us', 'en-us': 'us', 'american': 'us', 'uk': 'uk',
            'en-gb': 'uk', 'british': 'uk'}.get(str(value).strip().casefold())


def ipa_value(value):
    if not isinstance(value, str):
        return None
    value = unicodedata.normalize('NFC', value.strip())
    if value.startswith('/') and value.endswith('/') or value.startswith('[') and value.endswith(']'):
        value = value[1:-1].strip()
    # Validates a bounded IPA field, not the linguistic truth of upstream data.
    if not value or len(value) > 100 or re.search(r'[<>\d/\[\]{}\x00-\x1f\x7f]', value):
        return None
    return value


def metadata(data, kind):
    p = data.get('provenance', {})
    if not isinstance(p, dict):
        raise ValueError('provenance must be an object')
    source = p.get('source') or data.get('sourceName')
    license_text = p.get('license') or data.get('license')
    url = p.get('sourceUrl') or p.get('sourceURL') or data.get('sourceUrl')
    if not isinstance(source, str) or not source.strip() or len(source) > 1000:
        raise ValueError('A bounded source name is required')
    if not isinstance(license_text, str) or not license_text.strip() or len(license_text) > 2000:
        raise ValueError('A license statement is required')
    if kind != 'vocabulary' and not OPEN_LICENSE.search(license_text):
        raise ValueError('Dictionary/licensed inputs require an explicit recognized open-license statement')
    if not url and kind == 'vocabulary':
        url = 'urn:tomtoeic:public-vocabulary-export'
    if not isinstance(url, str) or len(url) > 2000 or urlparse(url).scheme not in ('https', 'urn'):
        raise ValueError('A source HTTPS URL or local-source URN is required')
    return {'source': source.strip(), 'license': license_text.strip(), 'sourceUrl': url,
            'accent': accent_name(p.get('accent') or data.get('accent')),
            'attribution': p.get('attribution') or data.get('attribution'),
            'upstreamSourceChecksum': data.get('sourceChecksum')}


def regional_values(row, meta, accent, legacy_accent=None):
    # Regional fields are authoritative; never borrow the other region's IPA.
    fields = ('ipaUs', 'ipa_us') if accent == 'us' else ('ipaUk', 'ipa_uk')
    regional = [row[f] for f in fields if isinstance(row.get(f), str) and row[f].strip()]
    if regional:
        return regional
    declared = accent_name(row.get('accent')) or meta['accent'] or legacy_accent
    return [row['ipa']] if declared == accent and 'ipa' in row else []


def load_ipa_dict(path, license_path, source_url, accent, max_bytes, max_entries):
    """Read ipa-dict regional TSV without converting/generating any pronunciation."""
    expected = {'en_US.txt': 'us', 'en_UK.txt': 'uk', 'en_GB.txt': 'uk'}
    path, license_path = Path(path).resolve(), Path(license_path).resolve()
    if expected.get(path.name) != accent:
        raise ValueError('ipa-dict filename must identify the requested accent (en_US/en_UK/en_GB.txt)')
    if not isinstance(source_url, str) or urlparse(source_url).scheme != 'https' or len(source_url) > 2000:
        raise ValueError('ipa-dict requires an explicit HTTPS source URL')
    if not path.is_file() or path.stat().st_size > max_bytes:
        raise ValueError('ipa-dict source exceeds byte bound')
    if not license_path.is_file() or license_path.stat().st_size > 16000:
        raise ValueError('ipa-dict MIT license file missing or oversized')
    raw = path.read_bytes()
    notice_bytes = license_path.read_bytes()
    if len(raw) > max_bytes or len(notice_bytes) > 16000:
        raise ValueError('ipa-dict source/license exceeds byte bound')
    notice = notice_bytes.decode('utf-8-sig')
    if 'MIT' not in notice or 'Copyright' not in notice or 'Permission is hereby granted' not in notice or 'THE SOFTWARE IS PROVIDED' not in notice:
        raise ValueError('A complete MIT copyright/permission/warranty notice is required')
    entries = []
    for line_no, line in enumerate(raw.decode('utf-8-sig').splitlines(), 1):
        if not line:
            continue
        if len(line) > 4000 or line.count('\t') != 1:
            raise ValueError('Malformed ipa-dict TSV line ' + str(line_no))
        term, values = line.split('\t')
        if not re.fullmatch(r'/[^/]+/(?:\s*,\s*/[^/]+/)*', values):
            raise ValueError('Malformed ipa-dict alternatives on line ' + str(line_no))
        variants = re.findall(r'/([^/]+)/', values)
        for variant in variants:
            if not ipa_value(variant):
                raise ValueError('Invalid IPA value on TSV line ' + str(line_no))
            entries.append({'term': term, 'ipa': variant, 'accent': accent})
            if len(entries) > max_entries:
                raise ValueError('ipa-dict variants exceed entry bound')
    return {'provenance': {'source': 'open-dict-data/ipa-dict regional lexicon', 'sourceUrl': source_url,
                           'license': 'MIT; full notice retained in root provenance.sources[].licenseNotice',
                           'attribution': 'Copyright (c) 2016 dohliam', 'accent': accent,
                           'licenseNotice': notice, 'licenseSha256': hashlib.sha256(notice_bytes).hexdigest()},
            'entries': entries}, raw


def build(sources, accent, max_file_bytes=64_000_000, max_entries=500_000, vocabulary_accent=None, ipa_dict=None, ambiguous_policy='omit'):
    """sources is [(kind, Path)], tiers vocabulary/dictionary/licensed; return output, report."""
    sources = list(sources)
    if ipa_dict:
        sources.append(('ipa-dict', ipa_dict['path']))
    if ambiguous_policy not in ('omit', 'variants'):
        raise ValueError('Ambiguous policy must be omit or variants')
    if accent not in ('us', 'uk') or vocabulary_accent not in (None, 'us', 'uk'):
        raise ValueError('Accent must be us or uk')
    if not 1 <= max_file_bytes <= MAX_BYTES or not 1 <= max_entries <= MAX_ENTRIES:
        raise ValueError('Invalid resource bounds')
    if not 1 <= len(sources) <= MAX_FILES:
        raise ValueError('Provide between one and ten source files')
    order = {'vocabulary': 1, 'dictionary': 2, 'licensed': 3, 'ipa-dict': 3}
    paths = [Path(path).resolve() for _, path in sources]
    protected_paths = paths + ([Path(ipa_dict['license']).resolve()] if ipa_dict else [])
    if len(set(protected_paths)) != len(protected_paths):
        raise ValueError('Duplicate/aliased input files')
    candidates = {}
    sources_report = []
    counts = Counter()
    for (kind, _), path in zip(sources, paths):
        if kind not in order:
            raise ValueError('Unknown source tier')
        if not path.is_file() or path.stat().st_size > max_file_bytes:
            raise ValueError('Source missing or exceeds byte bound')
        with path.open('rb') as handle:
            raw = handle.read(max_file_bytes + 1)
        if len(raw) > max_file_bytes:
            raise ValueError('Source exceeds byte bound')
        if kind == 'ipa-dict':
            data, raw = load_ipa_dict(path, ipa_dict['license'], ipa_dict['sourceUrl'], accent, max_file_bytes, max_entries)
        else:
            data = json.loads(raw.decode('utf-8-sig'))
        if not isinstance(data, dict) or not isinstance(data.get('entries'), list):
            raise ValueError('Expected object with entries array')
        rows = data['entries']
        counts['inputEntries'] += len(rows)
        if counts['inputEntries'] > max_entries:
            raise ValueError('Combined source entry count exceeds bound')
        meta = metadata(data, kind)
        checksum = hashlib.sha256(raw).hexdigest()
        source_record = {'kind': kind, 'sha256': checksum, 'entries': len(rows),
                         'source': meta['source'], 'license': meta['license'], 'sourceUrl': meta['sourceUrl']}
        for key in ('attribution', 'upstreamSourceChecksum'):
            value = meta.get(key)
            if value is not None:
                if not isinstance(value, str) or len(value) > 4000:
                    raise ValueError('Invalid bounded attribution/checksum')
                source_record[key] = value
        if kind == 'ipa-dict':
            source_record['licenseNotice'] = data['provenance']['licenseNotice']
            source_record['licenseSha256'] = data['provenance']['licenseSha256']
        sources_report.append(source_record)
        for row in rows:
            if not isinstance(row, dict):
                raise ValueError('Each entry must be an object')
            term = normalize(row.get('term') if kind != 'dictionary' else row.get('headword'))
            if not term:
                counts['invalidOrMultiwordTerms'] += 1
                continue
            values = regional_values(row, meta, accent, vocabulary_accent if kind == 'vocabulary' else None)
            if not values:
                counts['noMatchingRegionalIPA'] += 1
                continue
            for raw_ipa in values:
                ipa = ipa_value(raw_ipa)
                if not ipa:
                    counts['invalidIPA'] += 1
                    continue
                source_url = row.get('sourceUrl') or meta['sourceUrl']
                if not isinstance(source_url, str) or len(source_url) > 2000 or urlparse(source_url).scheme not in ('https', 'urn'):
                    raise ValueError('Invalid entry source URL')
                provenance = {'source': meta['source'], 'license': meta['license'], 'sourceUrl': source_url,
                              'sourceSha256': checksum, 'tier': order[kind]}
                if meta.get('attribution'):
                    provenance['attribution'] = meta['attribution']
                if meta.get('upstreamSourceChecksum'):
                    provenance['upstreamSourceChecksum'] = meta['upstreamSourceChecksum']
                candidates.setdefault(term, {}).setdefault(order[kind], {}).setdefault(ipa, []).append(provenance)
    entries, ambiguous, heteronyms = [], {}, {}
    variant_entries = 0
    oversized_variants = {}
    for term, tiers in sorted(candidates.items()):
        tier = min(tiers)
        options = tiers[tier]
        if term in HETERONYMS:
            heteronyms[term] = {'tier': tier, 'ipaOptions': sorted(options), 'action': 'suppressed_pending_context_review'}
            continue
        alternatives = sorted(options)
        if len(options) != 1:
            ambiguous[term] = {'tier': tier, 'ipaOptions': alternatives, 'action': 'suppressed_no_lower_tier_guess'}
            if ambiguous_policy == 'omit':
                continue
            ipa = ' · '.join(alternatives)
            if len(ipa) > 100:
                ambiguous[term]['action'] = 'suppressed_variants_exceed_100_characters'
                oversized_variants[term] = len(ipa)
                continue
            provenance = [p for variant in alternatives for p in options[variant]]
            ambiguous[term]['action'] = 'all_attested_variants_shown_context_not_verified'
            variant_entries += 1
        else:
            ipa, provenance = next(iter(options.items()))
        # Deduplicate provenance without discarding multiple legitimate attributions.
        unique = {json.dumps(p, sort_keys=True): p for p in provenance}
        entry = {'term': term, 'ipa': ipa, 'accent': accent, 'tier': tier,
                 'provenance': [unique[k] for k in sorted(unique)]}
        if len(options) > 1:
            entry['ipaAlternatives'] = alternatives
            entry['selectionPolicy'] = 'all_attested_variants_context_not_verified'
        entries.append(entry)
    root_provenance = {'source': 'Offline exact regional merge of declared licensed sources',
                       'license': 'Per-entry licenses apply; retain all source attribution and share-alike notices',
                       'sourceUrl': 'urn:tomtoeic:listening-lexicon-builder', 'accent': accent,
                       'sources': sources_report, 'ambiguousPolicy': ambiguous_policy, 'contextNotVerified': ambiguous_policy == 'variants', 'method': 'exact_only_no_morphology_no_generated_phonemes'}
    output = {'schemaVersion': 1, 'provenance': root_provenance, 'entries': entries}
    report = {'accent': accent, **dict(counts), 'outputEntries': len(entries), 'sources': sources_report,
              'byTier': dict(Counter(str(e['tier']) for e in entries)), 'ambiguous': ambiguous,
              'heteronyms': heteronyms, 'ambiguousPolicy': ambiguous_policy, 'variantsShown': variant_entries,
              'singlePronunciationEntries': len(entries) - variant_entries, 'variantEntries': variant_entries,
              'oversizedVariants': oversized_variants, 'contextNotVerified': ambiguous_policy == 'variants', 'policy': 'No sentence token coverage measured. Heteronyms require context review. No morphology, contractions expansion, function-word defaults or phonemes invented.'}
    return output, report


def write_outputs(sources, output, report, result, summary):
    inputs = {Path(p).resolve() for _, p in sources}
    out, rep = Path(output).resolve(), Path(report).resolve()
    if out == rep or out in inputs or rep in inputs or out.exists() or rep.exists():
        raise ValueError('Distinct new output/report paths required; never overwrite inputs or existing files')
    # Exclusive creation also prevents overwriting files appearing after validation.
    created = []
    try:
        for path, data in ((out, result), (rep, summary)):
            path.parent.mkdir(parents=True, exist_ok=True)
            with path.open('x', encoding='utf-8') as handle:
                created.append(path)
                json.dump(data, handle, ensure_ascii=False, separators=(',', ':') if path == out else None, indent=None if path == out else 2)
                handle.write('\n')
    except Exception:
        for path in created:
            path.unlink(missing_ok=True)
        raise


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--vocabulary')
    parser.add_argument('--dictionary')
    parser.add_argument('--licensed', action='append', default=[])
    parser.add_argument('--ambiguous-policy', choices=('omit', 'variants'), default='omit', help='variants displays every attested same-tier IPA, never a selected spoken-context pronunciation')
    parser.add_argument('--ipa-dict')
    parser.add_argument('--ipa-dict-license')
    parser.add_argument('--ipa-dict-source-url')
    parser.add_argument('--accent', choices=('us', 'uk'), required=True)
    parser.add_argument('--vocabulary-accent', choices=('us', 'uk'), help='Only for legacy generic IPA whose regional origin has been separately verified; never assume for coalesced export')
    parser.add_argument('--output', required=True)
    parser.add_argument('--report', required=True)
    parser.add_argument('--max-file-bytes', type=int, default=64_000_000)
    parser.add_argument('--max-entries', type=int, default=500_000)
    args = parser.parse_args()
    sources = ([('vocabulary', args.vocabulary)] if args.vocabulary else []) + ([('dictionary', args.dictionary)] if args.dictionary else []) + [('licensed', p) for p in args.licensed]
    ipa_dict = None
    if any((args.ipa_dict, args.ipa_dict_license, args.ipa_dict_source_url)):
        if not all((args.ipa_dict, args.ipa_dict_license, args.ipa_dict_source_url)):
            parser.error('ipa-dict, license and source-url must be supplied together')
        ipa_dict = {'path': args.ipa_dict, 'license': args.ipa_dict_license, 'sourceUrl': args.ipa_dict_source_url}
    try:
        result, summary = build(sources, args.accent, args.max_file_bytes, args.max_entries, args.vocabulary_accent, ipa_dict, args.ambiguous_policy)
        protected = sources + ([('ipa-dict', args.ipa_dict), ('license', args.ipa_dict_license)] if ipa_dict else [])
        write_outputs(protected, args.output, args.report, result, summary)
    except (ValueError, OSError, json.JSONDecodeError) as exc:
        parser.error(str(exc))
    print(json.dumps({'outputEntries': summary['outputEntries'], 'accent': args.accent,
                      'ambiguousTerms': len(summary['ambiguous']), 'heteronymTerms': len(summary['heteronyms'])}))


if __name__ == '__main__':
    main()
