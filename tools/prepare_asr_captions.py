"""Normalize local YouTube ASR captions (VTT, SRT, or timedtext XML) into clean,
non-overlapping timedtext XML compatible with build_video_subtitles.py.

Handles YouTube auto-generated caption quirks offline (no network, no DB):
- Rolling 2-line VTT/SRT duplication and 10ms scroll-freeze cues
- Inline <00:00:01.234><c>...</c> word timing tags
- Overlapping rolling <p t="..." d="..."> windows in timedtext format="3" XML
- Standalone sound markers ([Music], [Applause], (laughter), >>)
- Safe casing normalization for lowercase ASR text (pronoun I, contractions, cue start)
- Natural Shadowing-sized grouping bounded by real source timestamps (never invents timestamps)

Single-file usage:
  python -B tools/prepare_asr_captions.py --input raw.en.vtt --duration-ms 1061000 \
    --output normalized.en.xml --report normalized-report.json

Batch pipeline usage (scans raw-captions/ for any matching podcast videos):
  python -B tools/prepare_asr_captions.py --batch \
    --bundles-dir src/main/resources/listening/bundles \
    --raw-dir target/video-subtitles/raw-captions \
    --work-dir target/video-subtitles/podcast-work \
    --lexicon target/video-subtitles/lexicon-us-v3.json
"""
import argparse
import html
import json
import re
import subprocess
import sys
import xml.etree.ElementTree as ET
from dataclasses import dataclass
from pathlib import Path

from build_video_subtitles import (
    ABBREVIATIONS,
    MARKERS,
    MAX_DURATION,
    MAX_SOURCE_BYTES,
    build_candidate,
    cue_digest,
    require,
    timestamp,
)

PRONOUN_I_RE = re.compile(r"\bi(?=(?:'(?:m|ve|ll|d)\b|\b))")
INLINE_VTT_TIME_RE = re.compile(r"<(?:\d{2}:)?[0-5]\d:[0-5]\d\.\d{3}>")
TAG_RE = re.compile(r"</?(?:c(?:\.[\w-]+)*|i|b|u|v(?:\s+[^>]*)?|lang(?:\s+[^>]*)?|span(?:\s+[^>]*)?|font(?:\s+[^>]*)?)>", re.I)
SFX_ONLY_RE = re.compile(r"^(?:>>\s*)?(?:\[[^\[\]]+\]|\([^()]+\)|♪[^♪]*♪)$")
EXTRA_MARKERS = MARKERS | {"music playing", "upbeat music", "friendly music", "soft music", "cheering", "sighs"}


@dataclass(frozen=True)
class RawSegment:
    start_ms: int
    end_ms: int
    lines: tuple[str, ...]


def _norm_key(line: str) -> str:
    return " ".join(line.casefold().split())


def _clean_line(line: str) -> str:
    line = INLINE_VTT_TIME_RE.sub("", line)
    line = TAG_RE.sub("", line)
    line = html.unescape(line)
    line = line.translate(str.maketrans({
        "\u2019": "'", "\u2018": "'", "\u201c": '"', "\u201d": '"', "\u00a0": " ",
    }))
    line = " ".join(line.split())
    if not line:
        return ""
    # Strip YouTube speaker-turn chevron prefixes (>> )
    line = re.sub(r"^>+\s*", "", line).strip()
    if not line:
        return ""
    m = re.fullmatch(r"(?:\[([^\[\]]+)\]|\(([^()]+)\))", line)
    if m:
        inner = (m.group(1) or m.group(2)).strip().casefold()
        if inner in EXTRA_MARKERS or "music" in inner or "applause" in inner:
            return ""
    if SFX_ONLY_RE.fullmatch(line):
        return ""
    # Remove inline standalone [Music] markers if present alongside speech
    line = re.sub(r"\s*\[(?:music|applause|laughter)\]\s*", " ", line, flags=re.I)
    line = " ".join(line.split())
    # Drop punctuation-only / non-spoken fragments (0 alphanumeric grader tokens)
    if not re.search(r"[^\W_]", line):
        return ""
    return line


def _parse_vtt_or_srt(raw: str, fmt: str) -> list[RawSegment]:
    raw = raw.lstrip("\ufeff").replace("\r\n", "\n").replace("\r", "\n")
    require("X-TIMESTAMP-MAP" not in raw, "Offset maps need explicit resolution")
    if fmt == "vtt":
        lines = raw.splitlines()
        require(bool(lines) and lines[0].startswith("WEBVTT"), "Expected WEBVTT header")
        rest = lines[1:]
        while rest and (re.match(r"^(?:Kind|Language):[^\r\n]*$", rest[0]) or not rest[0].strip()):
            if not rest[0].strip():
                rest.pop(0)
                break
            rest.pop(0)
        raw = "\n".join(rest)
    segments: list[RawSegment] = []
    for block in re.split(r"\n\n+", raw):
        lines = [ln.strip() for ln in block.strip().splitlines() if ln.strip()]
        if not lines:
            continue
        if fmt == "vtt" and re.match(r"^(?:NOTE|STYLE|REGION)(?:\s|$)", lines[0]):
            continue
        if "-->" not in lines[0]:
            if len(lines) < 2 or "-->" not in lines[1]:
                continue
            lines = lines[1:]
        m = re.fullmatch(r"(\S+)\s+-->\s+(\S+)(?:\s+.*)?", lines[0])
        if not m:
            continue
        start_ms = timestamp(m.group(1))
        end_ms = timestamp(m.group(2))
        if end_ms <= start_ms:
            continue
        cleaned = tuple(c for c in (_clean_line(ln) for ln in lines[1:]) if c)
        if cleaned:
            segments.append(RawSegment(start_ms=start_ms, end_ms=end_ms, lines=cleaned))
    return segments


def _parse_xml_asr(raw: str) -> list[RawSegment]:
    require(re.search(r"<!\s*(DOCTYPE|ENTITY)", raw, re.I) is None, "XML declarations prohibited")
    root = ET.fromstring(raw.lstrip("\ufeff"))
    require(root.tag in {"timedtext", "transcript"}, "Expected timedtext or transcript XML")
    segments: list[RawSegment] = []
    if root.tag == "transcript":
        for node in root:
            if node.tag != "text":
                continue
            start_ms = int(round(float(node.attrib["start"]) * 1000))
            dur_ms = int(round(float(node.attrib.get("dur", "0")) * 1000))
            if dur_ms <= 0:
                continue
            text = _clean_line("".join(node.itertext()))
            if text:
                segments.append(RawSegment(start_ms=start_ms, end_ms=start_ms + dur_ms, lines=(text,)))
    else:
        body = root.find("body")
        require(body is not None, "Timed XML missing body")
        for node in body:
            if node.tag != "p":
                continue
            if node.get("a") == "1":
                continue
            t_str = node.get("t")
            d_str = node.get("d")
            if not (t_str and t_str.isdigit()):
                continue
            start_ms = int(t_str)
            dur_ms = int(d_str) if (d_str and d_str.isdigit()) else 0
            if dur_ms <= 0:
                continue
            raw_text = "".join(node.itertext())
            cleaned = tuple(c for c in (_clean_line(ln) for ln in raw_text.splitlines()) if c)
            if cleaned:
                segments.append(RawSegment(start_ms=start_ms, end_ms=start_ms + dur_ms, lines=cleaned))
    return segments


def _deduplicate_rolling(segments: list[RawSegment]) -> list[tuple[int, int, str]]:
    """Remove rolling 2-line duplicates & 10ms scroll-freeze frames from YouTube ASR."""
    emitted: list[tuple[int, int, str]] = []
    prev_lines: list[str] = []
    for seg in segments:
        # Skip ultra-short scroll-freeze frames (< 60ms) that repeat previous text
        new_lines = list(seg.lines)
        if prev_lines:
            # Remove any leading lines that match trailing lines of previous emission
            max_overlap = min(len(prev_lines), len(new_lines))
            overlap_len = 0
            for k in range(max_overlap, 0, -1):
                if [_norm_key(x) for x in prev_lines[-k:]] == [_norm_key(x) for x in new_lines[:k]]:
                    overlap_len = k
                    break
            if overlap_len:
                new_lines = new_lines[overlap_len:]
            elif len(new_lines) == 1 and _norm_key(new_lines[0]) == _norm_key(prev_lines[-1]):
                new_lines = []
        if not new_lines:
            # Extend previous segment's end slightly if it was just the same text still on screen
            if emitted and seg.end_ms > emitted[-1][1] and seg.start_ms - emitted[-1][1] <= 50:
                s, _, t = emitted[-1]
                emitted[-1] = (s, seg.end_ms, t)
            continue
        text = " ".join(new_lines)
        # Word-level prefix dedup if rolling happened within a single line
        if emitted:
            prev_words = emitted[-1][2].split()
            curr_words = text.split()
            if len(curr_words) <= len(prev_words) and [w.casefold() for w in curr_words] == [w.casefold() for w in prev_words[-len(curr_words):]]:
                prev_lines = list(seg.lines)
                continue
        emitted.append((seg.start_ms, seg.end_ms, text))
        prev_lines = list(seg.lines)
    return emitted


def _resolve_overlaps_and_bounds(items: list[tuple[int, int, str]], duration_ms: int) -> tuple[list[tuple[int, int, str]], int]:
    """Ensure strictly ordered, non-overlapping [start, end] <= duration_ms using real starts."""
    items = sorted(items, key=lambda x: (x[0], x[1]))
    resolved: list[tuple[int, int, str]] = []
    clamped_count = 0
    for start, end, text in items:
        if start >= duration_ms:
            continue
        end = min(end, duration_ms)
        if end <= start:
            continue
        if resolved:
            prev_s, prev_e, prev_t = resolved[-1]
            if start == prev_s:
                # Merge identical-start fragments
                resolved[-1] = (prev_s, max(prev_e, end), f"{prev_t} {text}".strip())
                clamped_count += 1
                continue
            if start < prev_e:
                # Clamp previous end to real start of next spoken fragment
                resolved[-1] = (prev_s, start, prev_t)
                clamped_count += 1
        resolved.append((start, end, text))
    return resolved, clamped_count


def _sentence_end(text: str) -> bool:
    tail = text.rstrip('"\')]} ')
    if not tail.endswith((".", "?", "!")):
        return False
    last = tail.split()[-1].casefold()
    return last not in ABBREVIATIONS and not re.fullmatch(r"(?:[a-z]\.)+", last)


def _normalize_casing(text: str, is_lowercase_asr: bool) -> str:
    text = PRONOUN_I_RE.sub("I", text)
    if is_lowercase_asr and text and text[0].islower():
        text = text[0].upper() + text[1:]
    return text


def _group_for_shadowing(items: list[tuple[int, int, str]], max_words: int = 18, max_ms: int = 7500, pause_ms: int = 500) -> list[tuple[int, int, str]]:
    """Group short ASR fragments into natural Shadowing cues without exceeding limits."""
    total_alpha = sum(1 for _, _, t in items for ch in t if ch.isalpha())
    upper_alpha = sum(1 for _, _, t in items for ch in t if ch.isupper())
    is_lowercase_asr = total_alpha > 0 and (upper_alpha / total_alpha) < 0.02

    groups: list[list[tuple[int, int, str]]] = []
    current: list[tuple[int, int, str]] = []

    def flush():
        if current:
            groups.append(list(current))
            current.clear()

    for frag in items:
        s, e, text = frag
        if current:
            gap = s - current[-1][1]
            cur_words = sum(len(x[2].split()) for x in current)
            new_words = cur_words + len(text.split())
            new_dur = e - current[0][0]
            if gap >= pause_ms or _sentence_end(current[-1][2]) or new_words > max_words or new_dur > max_ms:
                flush()
        current.append(frag)
        if _sentence_end(text):
            flush()
    flush()

    result: list[tuple[int, int, str]] = []
    for grp in groups:
        start = grp[0][0]
        end = grp[-1][1]
        joined = " ".join(x[2] for x in grp)
        joined = _normalize_casing(" ".join(joined.split()), is_lowercase_asr)
        result.append((start, end, joined))
    return result


def normalize_asr_captions(raw: str, duration_ms: int, fmt: str = "auto") -> tuple[str, dict]:
    require(isinstance(raw, str) and len(raw.encode("utf-8")) <= MAX_SOURCE_BYTES * 4, "Caption input too large")
    require(isinstance(duration_ms, int) and 0 < duration_ms <= MAX_DURATION, "Valid durationMs required")
    if fmt == "auto":
        stripped = raw.lstrip("\ufeff \r\n\t")
        fmt = "vtt" if stripped.startswith("WEBVTT") else "xml" if stripped.startswith("<") else "srt"
    require(fmt in {"vtt", "srt", "xml"}, "Unsupported caption format")

    raw_segments = _parse_xml_asr(raw) if fmt == "xml" else _parse_vtt_or_srt(raw, fmt)
    require(bool(raw_segments), "No spoken caption segments found in source")

    deduped = _deduplicate_rolling(raw_segments)
    require(bool(deduped), "All caption segments were empty after deduplication")

    resolved, clamped_count = _resolve_overlaps_and_bounds(deduped, duration_ms)
    require(bool(resolved), "No caption segments remain within video duration")

    grouped = _group_for_shadowing(resolved)
    require(1 <= len(grouped) <= 2000, f"Expected 1..2000 cues after grouping, got {len(grouped)}")

    lines = ['<?xml version="1.0" encoding="utf-8" ?><timedtext format="3">', "<body>"]
    for start, end, text in grouped:
        lines.append(f'<p t="{start}" d="{end - start}">{html.escape(text, quote=False)}</p>')
    lines.append("</body>")
    lines.append("</timedtext>")
    xml_out = "\n".join(lines) + "\n"

    total_words = sum(len(t.split()) for _, _, t in grouped)
    report = {
        "inputFormat": fmt,
        "rawSegmentCount": len(raw_segments),
        "dedupedSegmentCount": len(deduped),
        "overlapClampedCount": clamped_count,
        "normalizedCueCount": len(grouped),
        "totalWords": total_words,
        "durationMs": duration_ms,
        "xmlBytes": len(xml_out.encode("utf-8")),
    }
    return xml_out, report


def _find_raw_caption(raw_dir: Path, youtube_id: str) -> Path | None:
    candidates = [
        f"{youtube_id}.en.vtt",
        f"{youtube_id}.en.srt",
        f"{youtube_id}.en.xml",
        f"{youtube_id}.en-US.vtt",
        f"{youtube_id}.en-GB.vtt",
        f"{youtube_id}.vtt",
        f"{youtube_id}.srt",
        f"{youtube_id}.xml",
    ]
    for name in candidates:
        p = raw_dir / name
        if p.is_file() and p.stat().st_size > 0:
            return p
    return None


def run_batch(bundles_dir: Path, raw_dir: Path, work_dir: Path, lexicon: Path | None) -> dict:
    work_dir.mkdir(parents=True, exist_ok=True)
    norm_dir = work_dir / "normalized-xml"
    cand_dir = work_dir / "candidates"
    norm_dir.mkdir(exist_ok=True)
    cand_dir.mkdir(exist_ok=True)

    summary_items = []
    for bundle_file in sorted(bundles_dir.glob("*.json")):
        videos = json.loads(bundle_file.read_text(encoding="utf-8"))
        for v in videos:
            if v.get("catalogActive") is False:
                continue
            if v.get("cues"):
                continue  # Already has verified timed cues
            vid = v["youtubeId"]
            raw_file = _find_raw_caption(raw_dir, vid)
            if raw_file is None:
                summary_items.append({
                    "youtubeId": vid,
                    "bundle": bundle_file.name,
                    "title": v["title"],
                    "status": "awaiting_raw_caption",
                    "expectedPath": str(raw_dir / f"{vid}.en.vtt"),
                })
                continue

            raw_text = raw_file.read_text(encoding="utf-8-sig")
            xml_out, norm_report = normalize_asr_captions(raw_text, v["durationMs"])
            xml_path = norm_dir / f"{vid}.en.xml"
            xml_path.write_text(xml_out, encoding="utf-8")

            vi_map_path = raw_dir.parent / "vi-maps" / f"{vid}.vi.json"
            review_path = raw_dir.parent / "reviews" / f"{vid}.review.json"
            vi_map = json.loads(vi_map_path.read_text(encoding="utf-8")) if vi_map_path.is_file() else None
            review = json.loads(review_path.read_text(encoding="utf-8")) if review_path.is_file() else None

            candidate, build_report = build_candidate(
                v,
                xml_out,
                source_url=v["sourceUrl"],
                fmt="xml",
                allow_overlap_clamp=True,
                vi_map=vi_map,
                review=review,
            )

            cand_path = cand_dir / f"{vid}.candidate.json"
            cand_path.write_text(json.dumps(candidate, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
            (cand_dir / f"{vid}.report.json").write_text(
                json.dumps({"normalization": norm_report, "build": build_report}, ensure_ascii=False, indent=2) + "\n",
                encoding="utf-8",
            )

            # Write ready-to-translate VI template bound to exact sourceSha256 & cueDigest
            to_translate = {
                "youtubeId": vid,
                "sourceSha256": build_report["sourceSha256"],
                "cueDigest": build_report["cueDigest"],
                "reviewer": "TODO_REVIEWER",
                "reviewedOn": "YYYY-MM-DD",
                "cues": [
                    {"key": c["key"], "startMs": c["startMs"], "endMs": c["endMs"], "textEn": c["textEn"], "textVi": ""}
                    for c in candidate[0]["cues"]
                ],
            }
            (cand_dir / f"{vid}.to-translate.json").write_text(
                json.dumps(to_translate, ensure_ascii=False, indent=2) + "\n", encoding="utf-8"
            )

            ipa_coverage = None
            if lexicon is not None and lexicon.is_file():
                enriched_path = cand_dir / f"{vid}.enriched.json"
                ipa_report_path = cand_dir / f"{vid}.ipa-report.json"
                for p in (enriched_path, ipa_report_path):
                    if p.exists():
                        p.unlink()
                proc = subprocess.run(
                    [
                        sys.executable,
                        "-B",
                        str(Path(__file__).with_name("enrich_listening_ipa.py")),
                        "--input", str(cand_path),
                        "--lexicon", str(lexicon),
                        "--output", str(enriched_path),
                        "--report", str(ipa_report_path),
                    ],
                    capture_output=True,
                    text=True,
                )
                if proc.returncode == 0 and ipa_report_path.is_file():
                    ipa_data = json.loads(ipa_report_path.read_text(encoding="utf-8"))
                    if ipa_data.get("videos"):
                        ipa_coverage = ipa_data["videos"][0].get("coveragePercent")

            summary_items.append({
                "youtubeId": vid,
                "bundle": bundle_file.name,
                "title": v["title"],
                "rawFile": raw_file.name,
                "status": "reviewed_ready" if (review and vi_map) else "candidate_needs_vi_and_review",
                "cueCount": build_report["cueCount"],
                "ipaCoveragePercent": ipa_coverage,
                "timingVerified": build_report["timingVerified"],
                "missingViCount": len(build_report["missingViKeys"]),
                "candidatePath": str(cand_path),
            })

    summary = {
        "pendingVideoCount": len(summary_items),
        "processedCount": sum(1 for x in summary_items if x["status"] != "awaiting_raw_caption"),
        "awaitingRawCount": sum(1 for x in summary_items if x["status"] == "awaiting_raw_caption"),
        "items": summary_items,
    }
    (work_dir / "batch-summary.json").write_text(json.dumps(summary, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    return summary


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--batch", action="store_true", help="Scan bundles and raw-captions/ in batch mode")
    parser.add_argument("--input", type=Path)
    parser.add_argument("--format", choices=["auto", "vtt", "srt", "xml"], default="auto")
    parser.add_argument("--duration-ms", type=int)
    parser.add_argument("--output", type=Path)
    parser.add_argument("--report", type=Path)
    parser.add_argument("--bundles-dir", type=Path)
    parser.add_argument("--raw-dir", type=Path)
    parser.add_argument("--work-dir", type=Path)
    parser.add_argument("--lexicon", type=Path)
    args = parser.parse_args(argv)

    if args.batch:
        require(args.bundles_dir and args.raw_dir and args.work_dir, "--bundles-dir, --raw-dir, --work-dir required in --batch mode")
        summary = run_batch(args.bundles_dir, args.raw_dir, args.work_dir, args.lexicon)
        print(json.dumps(summary, ensure_ascii=False, indent=2))
        return 0

    require(args.input and args.output and args.duration_ms, "--input, --output, and --duration-ms required")
    raw = args.input.read_text(encoding="utf-8-sig")
    xml_out, report = normalize_asr_captions(raw, args.duration_ms, args.format)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(xml_out, encoding="utf-8")
    if args.report:
        args.report.parent.mkdir(parents=True, exist_ok=True)
        args.report.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(report, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
