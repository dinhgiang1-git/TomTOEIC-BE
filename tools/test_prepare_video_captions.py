import unittest
from prepare_video_captions import parse_vtt

class CaptionTests(unittest.TestCase):
    def test_milliseconds_stable_keys_and_markup(self):
        cues = parse_vtt("WEBVTT\n\nintro\n00:01.125 --> 00:02.800\n<v Anna>Hello &amp; welcome.</v>\n")
        self.assertEqual(cues, [dict(key="intro", startMs=1125, endMs=2800, textEn="Hello & welcome.")])

    def test_rejects_unidentified_overlapping_and_offset_cues(self):
        invalid = ["WEBVTT\n\n00:01.000 --> 00:02.000\nHello.",
            "WEBVTT\n\na\n00:01.000 --> 00:02.000\nA.\n\nb\n00:01.900 --> 00:03.000\nB.",
            "WEBVTT\nX-TIMESTAMP-MAP=LOCAL:00:00:00.000,MPEGTS:900000\n\na\n00:01.000 --> 00:02.000\nA."]
        for value in invalid:
            with self.subTest(value=value), self.assertRaises(ValueError):
                parse_vtt(value)

if __name__ == "__main__":
    unittest.main()
