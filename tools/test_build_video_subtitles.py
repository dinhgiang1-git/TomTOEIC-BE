"""Offline stdlib regression tests; no network, DB or paid provider."""
import copy
import hashlib
import json
from pathlib import Path
import tempfile
import unittest

import build_video_subtitles as tool

VIDEO = {"youtubeId":"ABCDEFGHIJK","slug":"sample-video","durationMs":20000,
         "captions":{"timingVerified":True,"reviewer":"must-not-survive"},"cues":[]}
SOURCE = "https://publisher.example/captions"


def vtt(*rows):
    return "WEBVTT\n\n"+"\n\n".join(f"{key}\n{start} --> {end}\n{text}" for key,start,end,text in rows)+"\n"


class SubtitleTests(unittest.TestCase):
    def build(self, raw, **kwargs):
        return tool.build_candidate(VIDEO,raw,SOURCE,**kwargs)

    def test_merge_only_fragment_boundaries_and_exact_tokens(self):
        raw=vtt(("a","00:00.000","00:01.000","We need"),
                ("b","00:01.100","00:02.000","the blue folder."),
                ("c","00:02.100","00:03.000","Please bring it."))
        bundle,report=self.build(raw)
        cues=bundle[0]["cues"]
        self.assertEqual([(0,2000),(2100,3000)],[(c["startMs"],c["endMs"]) for c in cues])
        self.assertEqual("We need the blue folder.",cues[0]["textEn"])
        self.assertTrue(report["tokenParity"])
        for cue in cues:
            self.assertEqual(cue["textEn"]," ".join(w["text"] for w in cue["words"]))
            self.assertTrue(all(set(w)=={"text"} for w in cue["words"]))

    def test_gap_600_is_boundary_but_599_is_not(self):
        for gap,count in [(599,1),(600,2)]:
            fragments=[tool.Fragment("a",0,1000,"one"),tool.Fragment("b",1000+gap,2500,"two")]
            cues,_=tool.resegment(fragments,3000)
            self.assertEqual(count,len(cues))

    def test_abbreviations_decimals_and_sentence_end(self):
        self.assertFalse(tool.sentence_end("Ask Mr."))
        self.assertFalse(tool.sentence_end("Call Dr."))
        self.assertFalse(tool.sentence_end("It costs 6.5"))
        self.assertTrue(tool.sentence_end("It costs 6.5."))
        raw=vtt(("1","00:00.000","00:01.000","Ask Dr."),
                ("2","00:01.000","00:02.000","Baker about the 6.5"),
                ("3","00:02.000","00:03.000","percent increase."))
        self.assertEqual(1,len(self.build(raw)[0][0]["cues"]))

    def test_long_source_never_split_into_invented_times(self):
        text=" ".join("word"+str(i) for i in range(30))+"."
        raw=vtt(("long","00:00.000","00:12.000",text))
        bundle,report=self.build(raw)
        self.assertEqual(1,len(bundle[0]["cues"]))
        self.assertEqual((0,12000),(bundle[0]["cues"][0]["startMs"],bundle[0]["cues"][0]["endMs"]))
        self.assertEqual("unsplittable_source_fragment",report["warnings"][0]["code"])

    def test_max_words_and_duration_split_at_source_boundary(self):
        fragments=[tool.Fragment("a",0,5000," ".join(["a"]*14)),
                   tool.Fragment("b",5000,9500," ".join(["b"]*10))]
        cues,_=tool.resegment(fragments,10000)
        self.assertEqual([(0,5000),(5000,9500)],[(c["startMs"],c["endMs"]) for c in cues])
        self.assertEqual(24,sum(len(c["words"]) for c in cues))

    def test_overlap_requires_explicit_flag_and_is_reported(self):
        raw=vtt(("1","00:00.000","00:01.100","Hello."),
                ("2","00:01.000","00:02.000","Goodbye."))
        with self.assertRaisesRegex(ValueError,"Overlapping"):
            self.build(raw)
        bundle,report=self.build(raw,allow_overlap_clamp=True)
        self.assertEqual(1000,bundle[0]["cues"][0]["endMs"])
        self.assertEqual(1100,report["overlapAdjustments"][0]["oldEndMs"])
        self.assertFalse(bundle[0]["captions"]["timingVerified"])

    def test_large_nested_or_disordered_overlap_rejected(self):
        cases=[[("a",0,1400,"one"),("b",1000,2000,"two")],
               [("a",0,1000,"one"),("b",0,1200,"two")],
               [("a",1000,2000,"one"),("b",500,2500,"two")]]
        for rows in cases:
            with self.subTest(rows=rows),self.assertRaises(ValueError):
                tool.resegment([tool.Fragment(*r) for r in rows],3000,True)

    def test_sanitize_preserves_bracketed_speech_and_no_inferred_names(self):
        self.assertEqual("I'm ready & waiting.",tool.sanitize("<i>I’m ready &amp; waiting.</i>"))
        self.assertEqual("[I agree] (not today)",tool.sanitize("[I agree] (not today)"))
        self.assertEqual("hello [Music] there",tool.sanitize("hello [Music] there"))
        self.assertEqual("Alice: Hello.",tool.sanitize("Alice: Hello."))
        self.assertEqual("Hello.",tool.sanitize("Alice: Hello.",["Alice"]))
        self.assertEqual("Hello.",tool.sanitize("[Music]\nHello.\n(Applause)"))

    def test_non_dialogue_removed_but_repeated_spoken_words_not_deduped(self):
        raw=vtt(("1","00:00.000","00:01.000","[Music]"),
                ("2","00:01.000","00:02.000","hello"),
                ("3","00:02.000","00:03.000","hello"))
        bundle,report=self.build(raw)
        self.assertEqual("hello hello",bundle[0]["cues"][0]["textEn"])
        self.assertEqual(1,len(report["removedStandaloneMarkers"]))

    def test_srt_optional_identifiers_and_html(self):
        raw="1\n00:00:00,000 --> 00:00:01,000\n<i>Yes.</i>\n\n2\n00:00:01,000 --> 00:00:02,000\nNo.\n"
        self.assertEqual(["Yes.","No."],[c["textEn"] for c in self.build(raw)[0][0]["cues"]])
        self.assertEqual(1000,tool.timestamp("00:01.000"))

    def test_xml_both_supported_formats_keep_parent_boundaries(self):
        raw='<transcript><text start="0.25" dur="1.75">Hello &amp; welcome.</text></transcript>'
        cue=self.build(raw)[0][0]["cues"][0]
        self.assertEqual((250,2000,"Hello & welcome."),(cue["startMs"],cue["endMs"],cue["textEn"]))
        raw='<timedtext><head/><body><p t="250" d="1750"><s t="0">Hello </s><s t="100">there.</s></p></body></timedtext>'
        cue=self.build(raw)[0][0]["cues"][0]
        self.assertEqual((250,2000,"Hello there."),(cue["startMs"],cue["endMs"],cue["textEn"]))
        self.assertTrue(all("startMs" not in w for w in cue["words"]))

    def test_source_change_invalidates_key_and_bound_review(self):
        raw=vtt(("one","00:00.000","00:01.000","Hello."))
        bundle,report=self.build(raw)
        self.assertEqual(bundle,self.build(raw)[0])
        changed=self.build(raw.replace("Hello.","Welcome."))[0]
        self.assertNotEqual(bundle[0]["cues"][0]["key"],changed[0]["cues"][0]["key"])
        review=self.review(report)
        with self.assertRaisesRegex(ValueError,"binding"):
            self.build(raw.replace("Hello.","Welcome."),review=review)

    def review(self, report):
        return dict(youtubeId=VIDEO["youtubeId"],sourceSha256=report["sourceSha256"],
                    cueDigest=report["cueDigest"],reviewer="Fixture reviewer",reviewedOn="2020-01-01",
                    timingVerified=True,provenance="editor_manual")

    def test_draft_never_inherits_or_mints_verification(self):
        bundle,report=self.build(vtt(("1","00:00.000","00:01.000","Hello.")))
        cap=bundle[0]["captions"]
        self.assertIs(cap["timingVerified"],False)
        self.assertNotIn("reviewer",cap)
        self.assertNotIn("reviewedOn",cap)
        self.assertEqual(1,len(report["missingViKeys"]))
        self.assertEqual([],VIDEO["cues"])

    def test_explicit_hash_bound_timing_review_only(self):
        raw=vtt(("1","00:00.000","00:01.000","Hello."));_,report=self.build(raw)
        approved=self.build(raw,review=self.review(report))[0][0]
        self.assertIs(approved["captions"]["timingVerified"],True)
        bad=self.review(report);bad["timingVerified"]=False
        with self.assertRaises(ValueError):self.build(raw,review=bad)
        bad=self.review(report);bad["reviewer"]=" "
        with self.assertRaises(ValueError):self.build(raw,review=bad)
        bad=self.review(report);bad["reviewedOn"]="2999-01-01"
        with self.assertRaises(ValueError):self.build(raw,review=bad)

    def test_vi_exact_key_mapping_is_complete_bounded_and_reviewed(self):
        raw=vtt(("1","00:00.000","00:01.000","Hello."));bundle,report=self.build(raw)
        mapping=self.review(report);key=bundle[0]["cues"][0]["key"]
        mapping["translations"]={key:"Xin chào."}
        output=self.build(raw,vi_map=mapping)[0][0]
        self.assertEqual("Xin chào.",output["cues"][0]["textVi"])
        self.assertFalse(output["captions"]["timingVerified"])
        for translations in [{},{"cue-0001":"Chào"},{key:""},{key:"x"*2001},{key:"<b>Chào</b>"}]:
            with self.subTest(translations=translations),self.assertRaises(ValueError):
                self.build(raw,vi_map=dict(mapping,translations=translations))

    def test_vi_temporal_alignment_is_draft_only_and_reports_ambiguity(self):
        raw=vtt(("1","00:00.000","00:01.000","Hello."),
                ("2","00:01.000","00:02.000","Goodbye."))
        vi=vtt(("x","00:00.000","00:02.000","Xin chào. Tạm biệt."))
        bundle,report=self.build(raw,vi_raw=vi)
        self.assertTrue(all(c["textVi"] is None for c in bundle[0]["cues"]))
        self.assertTrue(all(s["ambiguous"] for s in report["viTemporalSuggestions"]))
        self.assertEqual(2,len(report["missingViKeys"]))

    def test_invalid_sources_limits_and_timestamps(self):
        bad=['WEBVTT\n\nX-TIMESTAMP-MAP=LOCAL:00:00.000,MPEGTS:0',
             'WEBVTT\n\n00:00.000 --> 00:01.000',
             'WEBVTT\n\n00:01.000 --> 00:00.000\nHello.',
             '<!DOCTYPE x [<!ENTITY x "boom">]><transcript/>',
             '<transcript><text start="NaN" dur="1">Hi</text></transcript>',
             '<transcript><text start="0.0001" dur="1">Hi</text></transcript>',
             '<timedtext><body><p t="0" d="1000"><script>x</script></p></body></timedtext>',
             '<transcript><text start="0" dur="1">Hi</transcript>',
             'x'*1000001]
        for raw in bad:
            with self.subTest(raw=raw[:80]),self.assertRaises(ValueError):self.build(raw)
        with self.assertRaises(ValueError):self.build(vtt(("x","00:00.000","00:21.000","Too long.")))
        with self.assertRaises(ValueError):self.build(vtt(("x","00:00.000","00:01.000","[Music]")))
        with self.assertRaises(ValueError):tool.sanitize('<script>alert(1)</script>')

    def test_vtt_metadata_inline_tags_and_single_entity_decode(self):
        raw='WEBVTT\nKind: captions\nLanguage: en\n\n00:00.000 --> 00:01.000\n<c.green><00:00.100>Hello &amp;amp; welcome.</c>\n'
        cue=self.build(raw)[0][0]['cues'][0]
        self.assertEqual('Hello &amp; welcome.',cue['textEn'])
        self.assertEqual(0,cue['startMs'])
        self.assertEqual(1000,cue['endMs'])

    def test_xml_break_preserves_word_separation(self):
        raw='<timedtext><body><p t="0" d="1000"><s>Hello</s><br/><s>there.</s></p></body></timedtext>'
        self.assertEqual('Hello there.',self.build(raw)[0][0]['cues'][0]['textEn'])

    def test_punctuation_only_and_excessive_grader_tokens_rejected(self):
        for text in ['...', ' '.join(['a']*401)]:
            with self.subTest(text=text[:30]),self.assertRaises(ValueError):
                self.build(vtt(('x','00:00.000','00:01.000',text)))

    def test_unrelated_fragment_does_not_renumber_existing_key(self):
        raw=vtt(('a','00:02.000','00:03.000','Hello.'))
        before=self.build(raw)[0][0]['cues'][0]['key']
        expanded=vtt(('b','00:00.000','00:01.000','Earlier.'),('a','00:02.000','00:03.000','Hello.'))
        self.assertEqual(before,self.build(expanded)[0][0]['cues'][1]['key'])

    def test_source_checksum_preserves_bom_and_crlf_bytes(self):
        with tempfile.TemporaryDirectory() as tmp:
            path=Path(tmp)/'raw.vtt'
            raw='\ufeffWEBVTT\r\n\r\nx\r\n00:00.000 --> 00:01.000\r\nHello.\r\n'
            path.write_bytes(raw.encode('utf-8'))
            loaded=tool.read_text(path,tool.MAX_SOURCE_BYTES,False)
            _,report=self.build(loaded)
            self.assertEqual(hashlib.sha256(path.read_bytes()).hexdigest(),report['sourceSha256'])

    def test_safe_output_aliases_and_cli_no_overwrite(self):
        with tempfile.TemporaryDirectory() as tmp:
            root=Path(tmp);bundle=root/'bundle.json';source=root/'source.vtt';report=root/'report.json';out=root/'output.json'
            bundle.write_text(json.dumps([VIDEO]),encoding='utf-8')
            source.write_text(vtt(("1","00:00.000","00:01.000","Hello.")),encoding='utf-8')
            original=source.read_bytes()
            for outputs in [[source,report],[out,bundle],[out,out]]:
                with self.assertRaises(ValueError):tool.guard_paths([bundle,source],outputs)
                self.assertEqual(original,source.read_bytes())
            args=['--bundle',str(bundle),'--captions',str(source),'--youtube-id',VIDEO['youtubeId'],
                  '--source-url',SOURCE,'--output',str(out),'--report',str(report)]
            self.assertEqual(0,tool.main(args))
            candidate=json.loads(out.read_text(encoding='utf-8'))
            self.assertFalse(candidate[0]['captions']['timingVerified'])
            with self.assertRaises(SystemExit):tool.main(args)
            self.assertEqual(original,source.read_bytes())
            self.assertEqual(1,len(candidate[0]['cues']))


if __name__ == '__main__':
    unittest.main()
