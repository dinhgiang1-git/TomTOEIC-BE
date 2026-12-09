"""Convert a reviewed local WebVTT to a curated video bundle. No network or DB writes."""
import argparse
import html
import json
import re
from datetime import date
from pathlib import Path


def timestamp(value):
    if not re.fullmatch(r"(?:\d{2}:)?[0-5]\d:[0-5]\d\.\d{3}", value):
        raise ValueError("Expected mm:ss.mmm or hh:mm:ss.mmm timestamp")
    parts = value.split(":")
    hours, minutes, seconds = (["0"] + parts if len(parts) == 2 else parts)
    whole, fraction = seconds.split(".")
    return ((int(hours) * 60 + int(minutes)) * 60 + int(whole)) * 1000 + int(fraction)


def parse_vtt(raw):
    raw = raw.lstrip("\ufeff").replace("\r\n", "\n").replace("\r", "\n")
    if not raw.startswith("WEBVTT") or "X-TIMESTAMP-MAP" in raw:
        raise ValueError("Local WEBVTT required; offset maps must be resolved by the editor first")
    cues, keys, previous_end = [], set(), 0
    for block in re.split(r"\n[ \t]*\n", raw)[1:]:
        lines = block.strip().splitlines()
        if not lines or lines[0].startswith(("NOTE", "STYLE", "REGION")):
            continue
        if len(lines) < 3 or "-->" in lines[0]:
            raise ValueError("Every cue needs a stable explicit identifier and text")
        key = lines[0].strip()
        if key in keys or len(key) > 120:
            raise ValueError("Cue identifiers must be unique and at most 120 characters")
        match = re.fullmatch(r"(\S+)\s+-->\s+(\S+)(?:\s+.*)?", lines[1])
        if not match:
            raise ValueError("Invalid cue timing line")
        start, end = map(timestamp, match.groups())
        text = html.unescape(re.sub(r"<[^>]*>", "", " ".join(lines[2:]))).strip()
        if start < previous_end or end <= start or end > 86400000 or not text or len(text) > 2000:
            raise ValueError("Unordered/overlapping timing, excessive duration or invalid cue text")
        cues.append(dict(key=key, startMs=start, endMs=end, textEn=text))
        keys.add(key)
        previous_end = end
    if not 1 <= len(cues) <= 2000:
        raise ValueError("Expected 1..2000 reviewed cues")
    return cues


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--bundle", type=Path, required=True)
    p.add_argument("--youtube-id", required=True)
    p.add_argument("--vtt", type=Path, required=True)
    p.add_argument("--source-url", required=True)
    p.add_argument("--reviewer", required=True)
    p.add_argument("--reviewed-on", type=date.fromisoformat, required=True)
    p.add_argument("--provenance", choices=["publisher_timed", "editor_manual"], required=True)
    p.add_argument("--output", type=Path, required=True)
    args = p.parse_args()
    if args.output.resolve() in (args.bundle.resolve(), args.vtt.resolve()):
        p.error("Output must be separate from source files for review")
    if args.vtt.stat().st_size > 1000000 or args.bundle.stat().st_size > 10000000:
        p.error("Input too large")
    bundle = json.loads(args.bundle.read_text(encoding="utf-8"))
    matches = [v for v in bundle if v.get("youtubeId") == args.youtube_id]
    if len(matches) != 1:
        p.error("Expected exactly one matching YouTube video in bundle")
    raw = args.vtt.read_text(encoding="utf-8-sig")
    cues = parse_vtt(raw)
    matches[0]["captions"] = dict(youtubeId=args.youtube_id, timingVerified=True,
        sourceUrl=args.source_url, provenance=args.provenance, reviewer=args.reviewer,
        reviewedOn=args.reviewed_on.isoformat(), evidence=raw)
    matches[0]["cues"] = cues
    args.output.write_text(json.dumps(bundle, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"Prepared {len(cues)} cues for offline review/import. No database changed.")


if __name__ == "__main__":
    main()
