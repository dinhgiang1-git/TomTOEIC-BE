"""Unit tests for prepare_asr_captions.py (offline, no network/DB)."""
import json
import tempfile
import unittest
from pathlib import Path

from build_video_subtitles import build_candidate
from prepare_asr_captions import normalize_asr_captions, run_batch


SAMPLE_VTT = """WEBVTT
Kind: captions
Language: en

00:00:00.200 --> 00:00:02.000 align:start position:0%
[Music]

00:00:02.100 --> 00:00:04.500 align:start position:0%
welcome<00:00:02.400><c> back</c><00:00:02.700><c> to</c><00:00:03.000><c> the</c><00:00:03.300><c> show</c>

00:00:04.500 --> 00:00:04.510 align:start position:0%
welcome back to the show

00:00:04.510 --> 00:00:07.800 align:start position:0%
welcome back to the show
today i'm talking about daily habits

00:00:09.000 --> 00:00:11.500 align:start position:0%
>> i think small steps really matter
"""

SAMPLE_ASR_XML = """<?xml version="1.0" encoding="utf-8" ?><timedtext format="3">
<body>
<p t="180" d="4420" w="1">[Music]</p>
<p t="4710" w="1" a="1">\n</p>
<p t="4720" d="4000" w="1"><s ac="255">hello</s><s t="500" ac="255"> everyone</s></p>
<p t="6500" d="3500" w="1"><s ac="255">i</s><s t="200" ac="255"> want</s><s t="400" ac="255"> to</s><s t="600" ac="255"> share</s><s t="900" ac="255"> five</s><s t="1200" ac="255"> tips</s></p>
<p t="12000" d="2500" w="1"><s ac="255">first</s><s t="400" ac="255"> breathe</s><s t="900" ac="255"> slowly</s></p>
</body>
</timedtext>
"""


class PrepareAsrCaptionsTest(unittest.TestCase):
    def test_vtt_rolling_dedup_and_casing(self):
        xml_out, report = normalize_asr_captions(SAMPLE_VTT, duration_ms=15000)
        self.assertEqual(report["inputFormat"], "vtt")
        self.assertEqual(report["normalizedCueCount"], 2)
        self.assertNotIn("[Music]", xml_out)
        self.assertNotIn(">>", xml_out)
        self.assertIn("Welcome back to the show today I'm talking about daily habits", xml_out)
        self.assertIn("I think small steps really matter", xml_out)

    def test_drops_punctuation_only_asr_fragments(self):
        vtt = """WEBVTT

00:00:01.000 --> 00:00:02.000
Hello world.

00:00:03.000 --> 00:00:04.000
.

00:00:05.000 --> 00:00:06.000
How are you?
"""
        xml_out, report = normalize_asr_captions(vtt, duration_ms=10000)
        self.assertEqual(report["normalizedCueCount"], 2)
        self.assertNotIn(">.<", xml_out)

    def test_preserves_youtube_space_padded_first_cue_timing(self):
        vtt = (
            "WEBVTT\nKind: captions\nLanguage: en\n\n"
            "00:00:00.200 --> 00:00:03.090 align:start position:0%\n"
            " \n"
            "Hello<00:00:00.800><c> everyone.</c>\n\n"
            "00:00:03.090 --> 00:00:03.100 align:start position:0%\n"
            "Hello everyone.\n"
            " \n\n"
        )
        xml_out, report = normalize_asr_captions(vtt, duration_ms=10000)
        self.assertEqual(report["normalizedCueCount"], 1)
        self.assertIn('t="200" d="2900"', xml_out)

    def test_asr_xml_resolves_rolling_overlaps_and_passes_build_candidate(self):
        xml_out, report = normalize_asr_captions(SAMPLE_ASR_XML, duration_ms=20000)
        self.assertEqual(report["inputFormat"], "xml")
        self.assertEqual(report["overlapClampedCount"], 1)
        video = {
            "youtubeId": "FypCodgy9As",
            "slug": "03-elia-01-think-in-english",
            "title": "Stop Translating! How to Think in English",
            "durationMs": 20000,
            "sourceUrl": "https://www.youtube.com/watch?v=FypCodgy9As",
        }
        candidates, build_report = build_candidate(video, xml_out, video["sourceUrl"], fmt="xml")
        self.assertEqual(build_report["cueCount"], 2)
        self.assertEqual(candidates[0]["cues"][0]["startMs"], 4720)
        self.assertEqual(candidates[0]["cues"][0]["endMs"], 10000)
        self.assertEqual(candidates[0]["cues"][1]["startMs"], 12000)
        self.assertIn("I want to share five tips", candidates[0]["cues"][0]["textEn"])

    def test_batch_mode_generates_candidates_and_awaiting_status(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            bundles = root / "bundles"
            raw = root / "raw"
            work = root / "work"
            bundles.mkdir()
            raw.mkdir()
            (bundles / "03-elia.json").write_text(json.dumps([
                {
                    "youtubeId": "FypCodgy9As",
                    "slug": "03-elia-01",
                    "title": "Think in English",
                    "durationMs": 20000,
                    "sourceUrl": "https://www.youtube.com/watch?v=FypCodgy9As",
                    "catalogActive": True,
                    "cues": [],
                },
                {
                    "youtubeId": "o9V8y9e6JhU",
                    "slug": "03-elia-02",
                    "title": "Do It Today",
                    "durationMs": 20000,
                    "sourceUrl": "https://www.youtube.com/watch?v=o9V8y9e6JhU",
                    "catalogActive": True,
                    "cues": [],
                },
            ]), encoding="utf-8")
            (raw / "FypCodgy9As.en.vtt").write_text(SAMPLE_VTT, encoding="utf-8")
            summary = run_batch(bundles, raw, work, lexicon=None)
            self.assertEqual(summary["pendingVideoCount"], 2)
            self.assertEqual(summary["processedCount"], 1)
            self.assertEqual(summary["awaitingRawCount"], 1)
            self.assertTrue((work / "candidates" / "FypCodgy9As.candidate.json").is_file())
            self.assertTrue((work / "candidates" / "FypCodgy9As.to-translate.json").is_file())


if __name__ == "__main__":
    unittest.main()
