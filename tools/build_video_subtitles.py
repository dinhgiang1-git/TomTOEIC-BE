"""Build reviewable per-video subtitle candidates from LOCAL timed captions.

No network, DB, translation, speech recognition, rolling-caption deduplication or
intra-fragment timing interpolation. Drafts intentionally fail VideoImporter until
an editor supplies a hash-bound review manifest. Example:
  python -B tools/build_video_subtitles.py --bundle curated-videos.json \
    --youtube-id ABCDEFGHIJK --captions captions.vtt \
    --source-url https://publisher.example/captions --output candidate.json \
    --report candidate-report.json

VI map schema: {youtubeId, sourceSha256, cueDigest, reviewer, reviewedOn,
  translations: {exactCueKey: "manually reviewed Vietnamese"}}.
Timing review schema: {youtubeId, sourceSha256, cueDigest, reviewer, reviewedOn,
  timingVerified: true, provenance: "publisher_timed"|"editor_manual"}.
Only --review-manifest opts into timing verification. A VI map alone never does.
--vi-captions offers temporal suggestions in REPORT ONLY (never auto-translates).
"""
import argparse
import copy
import hashlib
from html.parser import HTMLParser
import json
import re
import unicodedata
from dataclasses import dataclass, replace
from datetime import date
from decimal import Decimal, InvalidOperation
from pathlib import Path
from urllib.parse import urlsplit
import xml.etree.ElementTree as ET

MAX_SOURCE_BYTES = 1_000_000
MAX_BUNDLE_BYTES = 10_000_000
MAX_FRAGMENTS = 20_000
MAX_CUES = 2_000
MAX_TEXT = 2_000
MAX_DURATION = 86_400_000
MARKERS = {"music", "background music", "applause", "laughter", "laughs", "silence"}
ABBREVIATIONS = {"mr.", "mrs.", "ms.", "dr.", "prof.", "sr.", "jr.", "st.",
                 "vs.", "e.g.", "i.e.", "a.m.", "p.m.", "etc."}


@dataclass(frozen=True)
class Fragment:
    anchor: str
    start_ms: int
    end_ms: int
    text: str


def digest(value):
    encoded = json.dumps(value, ensure_ascii=False, sort_keys=True,
                         separators=(",", ":")).encode("utf-8")
    return hashlib.sha256(encoded).hexdigest()


def require(ok, message):
    if not ok:
        raise ValueError(message)


def timestamp(value):
    """Strict VTT/SRT timestamp, milliseconds only; no guessed offsets."""
    require(bool(re.fullmatch(r"(?:\d{2,}:)?[0-5]\d:[0-5]\d[.,]\d{3}", value)),
            "Invalid caption timestamp: " + value[:60])
    parts = value.replace(",", ".").split(":")
    h, m, seconds = (["0"] + parts if len(parts) == 2 else parts)
    s, ms = seconds.split(".")
    result = ((int(h) * 60 + int(m)) * 60 + int(s)) * 1000 + int(ms)
    require(result <= MAX_DURATION, "Timestamp exceeds 24 hours")
    return result


def seconds_ms(value):
    try:
        result = Decimal(value) * 1000
        require(result.is_finite() and result == result.to_integral_value(),
                "XML time must have exact millisecond precision")
        require(0 <= result <= MAX_DURATION, "Invalid XML time range")
        return int(result)
    except (InvalidOperation, TypeError):
        raise ValueError("Invalid XML seconds") from None


class CaptionHTML(HTMLParser):
    def __init__(self):
        super().__init__(convert_charrefs=True)
        self.parts = []

    def handle_starttag(self, tag, attrs):
        require(tag in {"i", "b", "u", "c", "v", "lang", "span", "font", "br"},
                "Unsupported caption markup: " + tag)
        if tag == "br":
            self.parts.append("\n")

    def handle_endtag(self, tag):
        require(tag in {"i", "b", "u", "c", "v", "lang", "span", "font", "br"},
                "Unsupported caption markup: " + tag)

    def handle_data(self, data):
        self.parts.append(data)


def sanitize(raw, speaker_labels=()):
    """Strip known display markup, explicit speaker labels and standalone SFX.

    Unknown bracketed content remains spoken content. No inferred speaker names,
    no repeated-caption removal, no deletion of inline [Music] in speech.
    """
    require(len(raw) <= 20_000, "Source fragment text too long")
    raw = raw.translate(str.maketrans({"\u2019": "'", "\u2018": "'",
                                     "\u201c": '"', "\u201d": '"', "\u00a0": " "}))
    # VTT inline timing tags and <c.class> carry display data, not new boundaries.
    raw = re.sub(r"<(?:\d{2}:)?[0-5]\d:[0-5]\d\.\d{3}>", "", raw)
    raw = re.sub(r"<c(?:\.[\w-]+)+>", "<c>", raw)
    parser = CaptionHTML()
    try:
        parser.feed(raw)
        parser.close()
    except (AssertionError, EOFError) as exc:
        raise ValueError("Malformed caption markup") from exc
    lines = []
    for line in "".join(parser.parts).splitlines():
        line = " ".join(line.split())
        marker = re.fullmatch(r"(?:\[([^\[\]]+)\]|\(([^()]+)\))", line)
        if marker and (marker.group(1) or marker.group(2)).strip().casefold() in MARKERS:
            continue
        for speaker in speaker_labels:
            if line.startswith(speaker + ":"):
                line = line[len(speaker) + 1:].lstrip()
                break
        if line:
            lines.append(line)
    text = " ".join(lines)
    # HTMLParser has already decoded entities once. Keep escaped literal text.
    # Normalize quotation entities decoded by the parser without double decoding.
    text = text.translate(str.maketrans({"\u2019": "'", "\u2018": "'",
                                                      "\u201c": '"', "\u201d": '"'}))
    require(not re.search(r"[\x00-\x08\x0b\x0c\x0e-\x1f]", text), "Control character in caption")
    require(len(text) <= MAX_TEXT, "Sanitized fragment exceeds 2000 characters")
    return " ".join(text.split())


def _fragment(source_id, start, end, raw):
    require(isinstance(start, int) and isinstance(end, int) and 0 <= start < end <= MAX_DURATION,
            "Invalid fragment timing")
    require(raw.strip(), "Empty source caption fragment")
    return Fragment(digest([source_id, start, end, raw]), start, end, raw)


def parse_text_captions(raw, fmt):
    raw = raw.lstrip("\ufeff").replace("\r\n", "\n").replace("\r", "\n")
    require("X-TIMESTAMP-MAP" not in raw, "Offset maps need explicit editor resolution")
    if fmt == "vtt":
        lines = raw.splitlines()
        require(bool(lines) and re.fullmatch(r"WEBVTT(?:[ \t].*)?", lines[0]) is not None,
                "Expected WEBVTT header")
        remaining = lines[1:]
        while remaining and re.match(r"^(?:Kind|Language):[^\r\n]*$", remaining[0]):
            remaining.pop(0)
        raw = "\n".join(remaining).lstrip("\n")
    fragments, ids = [], set()
    for block in re.split(r"\n[ \t]*\n", raw):
        lines = block.strip().splitlines()
        if not lines:
            continue
        if fmt == "vtt" and re.match(r"^(NOTE|STYLE|REGION)(?:\s|$)", lines[0]):
            continue
        source_id = ""
        if "-->" not in lines[0]:
            require(len(lines) > 1 and "-->" in lines[1], "Malformed caption block")
            source_id = lines.pop(0).strip()
            require(len(source_id) <= 200 and source_id not in ids, "Duplicate/long source cue identifier")
            ids.add(source_id)
        require(len(lines) >= 2, "Caption has no text")
        match = re.fullmatch(r"(\S+)\s+-->\s+(\S+)(?:[ \t]+.*)?", lines[0])
        require(match is not None, "Invalid caption timing line")
        if fmt == "srt":
            require("," in match.group(1) and "," in match.group(2), "SRT requires comma milliseconds")
        else:
            require("." in match.group(1) and "." in match.group(2), "VTT requires dot milliseconds")
        fragments.append(_fragment(source_id, timestamp(match.group(1)), timestamp(match.group(2)),
                                   "\n".join(lines[1:])))
        require(len(fragments) <= MAX_FRAGMENTS, "Too many source fragments")
    return fragments


def _xml_text(node):
    value = node.text or ""
    for child in node:
        value += ("\n" + (child.text or "")) if child.tag == "br" else _xml_text(child)
        value += child.tail or ""
    return value


def parse_xml(raw):
    require(re.search(r"<!\s*(DOCTYPE|ENTITY)", raw, re.I) is None, "XML declarations/entities prohibited")
    try:
        root = ET.fromstring(raw)
    except ET.ParseError:
        raise ValueError("Malformed timed XML") from None
    require(root.tag in {"transcript", "timedtext"}, "Expected YouTube transcript/timedtext XML")
    if root.tag == "transcript":
        nodes = list(root)
        require(all(n.tag == "text" for n in nodes), "Unexpected transcript XML node")
    else:
        bodies = root.findall("body")
        require(len(bodies) == 1, "Timed XML must have one body")
        nodes = list(bodies[0])
        require(all(n.tag == "p" for n in nodes), "Unsupported timed XML node")
    fragments = []
    for n in nodes:
        if root.tag == "transcript":
            require("start" in n.attrib and "dur" in n.attrib, "Missing XML start/duration")
            start, duration = seconds_ms(n.attrib["start"]), seconds_ms(n.attrib["dur"])
        else:
            require(re.fullmatch(r"\d+", n.get("t", "")) is not None and
                    re.fullmatch(r"\d+", n.get("d", "")) is not None, "Missing XML t/d milliseconds")
            start, duration = int(n.attrib["t"]), int(n.attrib["d"])
        require(all(child.tag in {"s", "br"} and len(child) == 0 for child in n),
                "Unsupported inner timed XML node")
        # Child s offsets are not a complete word timing model. Preserve the REAL
        # parent fragment interval and exact concatenated text, never interpolate.
        text = _xml_text(n)
        fragments.append(_fragment(n.get("id", ""), start, start + duration, text))
        require(len(fragments) <= MAX_FRAGMENTS, "Too many source fragments")
    return fragments


def parse_captions(raw, fmt="auto"):
    require(isinstance(raw, str) and len(raw.encode("utf-8")) <= MAX_SOURCE_BYTES, "Caption source too large")
    if fmt == "auto":
        stripped = raw.lstrip("\ufeff \r\n\t")
        fmt = "vtt" if stripped.startswith("WEBVTT") else "xml" if stripped.startswith("<") else "srt"
    require(fmt in {"vtt", "srt", "xml"}, "Unsupported caption format")
    fragments = parse_xml(raw.lstrip("\ufeff")) if fmt == "xml" else parse_text_captions(raw, fmt)
    require(1 <= len(fragments) <= MAX_FRAGMENTS, "Expected at least one source caption")
    return fragments


def sentence_end(text):
    tail = text.rstrip('"\')]} ')
    if not tail.endswith((".", "?", "!")):
        return False
    last = tail.split()[-1].casefold()
    if last in ABBREVIATIONS or re.fullmatch(r"(?:[a-z]\.)+", last):
        return False
    return True


def resegment(fragments, duration_ms, allow_overlap_clamp=False, speaker_labels=()):
    require(isinstance(duration_ms, int) and not isinstance(duration_ms, bool) and
            0 < duration_ms <= MAX_DURATION, "Measured durationMs required (1..86400000)")
    require(len(speaker_labels) <= 20 and all(isinstance(s, str) and 0 < len(s) <= 80 and
            not re.search(r"[\r\n:]", s) for s in speaker_labels), "Invalid explicit speaker labels")
    warnings, clean, removed, adjustments = [], [], [], []
    previous = None
    for fragment in fragments:
        require(fragment.end_ms <= duration_ms, "Source fragment exceeds measured durationMs")
        if previous is not None:
            require(fragment.start_ms >= previous.start_ms, "Source fragments are not ordered")
            overlap = previous.end_ms - fragment.start_ms
            if overlap > 0:
                require(allow_overlap_clamp and overlap <= 200, "Overlapping source fragments (explicit clamp allows at most 200ms)")
                require(fragment.start_ms > previous.start_ms, "Overlap clamp would erase a fragment")
                adjustments.append(dict(anchor=previous.anchor,oldEndMs=previous.end_ms,newEndMs=fragment.start_ms))
                if clean and clean[-1].anchor == previous.anchor:
                    clean[-1] = replace(clean[-1], end_ms=fragment.start_ms)
        text = sanitize(fragment.text, speaker_labels)
        if text:
            clean.append(replace(fragment, text=text))
        else:
            removed.append(fragment.anchor)
        previous = fragment
    require(clean, "No dialogue remains after explicit non-dialogue sanitation")
    groups, current = [], []
    def flush():
        if current:
            groups.append(list(current))
            current.clear()
    for fragment in clean:
        if current:
            gap = fragment.start_ms - current[-1].end_ms
            proposed_words = sum(len(f.text.split()) for f in current) + len(fragment.text.split())
            proposed_duration = fragment.end_ms - current[0].start_ms
            if gap >= 600 or sentence_end(current[-1].text) or proposed_words > 22 or proposed_duration > 9000:
                flush()
        current.append(fragment)
        if sentence_end(fragment.text):
            flush()
    flush()
    require(len(groups) <= MAX_CUES, "Candidate exceeds 2000 cues; editor must select a shorter source")
    cues, boundaries = [], []
    for group in groups:
        text = " ".join(f.text for f in group)
        require(len(text.encode("utf-16-le")) // 2 <= MAX_TEXT, "Merged text exceeds importer limit")
        tokens = re.findall(r"[^\W_]+(?:'[^\W_]+)*", unicodedata.normalize("NFKC", text))
        require(1 <= len(tokens) <= 400, "Candidate requires 1..400 grader tokens; cannot invent a source split")
        start, end = group[0].start_ms, group[-1].end_ms
        key = "cue-" + digest([[f.anchor for f in group],start,end,text])[:32]
        cues.append(dict(key=key,startMs=start,endMs=end,textEn=text,textVi=None,
                         words=[dict(text=t) for t in text.split()]))
        boundaries.append(dict(key=key,sourceAnchors=[f.anchor for f in group]))
        if len(text.split()) > 22 or end-start > 9000:
            warnings.append(dict(key=key,code="unsplittable_source_fragment",wordCount=len(text.split()),durationMs=end-start))
    require([t for f in clean for t in f.text.split()] == [t for c in cues for t in c["textEn"].split()],
            "Spoken token parity failed")
    return cues, dict(sourceFragmentCount=len(fragments),dialogueFragmentCount=len(clean),
                      removedStandaloneMarkers=removed,overlapAdjustments=adjustments,
                      cueSources=boundaries,warnings=warnings,
                      spokenTokenCount=sum(len(f.text.split()) for f in clean),tokenParity=True)


def cue_digest(cues):
    return digest([{k:c[k] for k in ("key","startMs","endMs","textEn")} for c in cues])


def validate_review(data, youtube_id, source_sha, cues):
    require(isinstance(data, dict), "Review must be an object")
    require(data.get("youtubeId") == youtube_id and data.get("sourceSha256") == source_sha and
            data.get("cueDigest") == cue_digest(cues), "Review binding does not match source/candidate")
    reviewer = data.get("reviewer")
    require(isinstance(reviewer, str) and 0 < len(reviewer.strip()) <= 120, "Explicit reviewer required")
    try:
        reviewed = date.fromisoformat(data.get("reviewedOn", ""))
    except (TypeError, ValueError):
        raise ValueError("Explicit ISO review date required") from None
    require(reviewed <= date.today(), "Future review date")
    return reviewer.strip(), reviewed.isoformat()


def apply_vi_map(cues, mapping, youtube_id, source_sha):
    reviewer, reviewed_on = validate_review(mapping, youtube_id, source_sha, cues)
    translations = mapping.get("translations")
    require(isinstance(translations, dict) and set(translations) == {c["key"] for c in cues},
            "VI translations must map every exact cue key (no missing/foreign keys)")
    for cue in cues:
        text = translations[cue["key"]]
        require(isinstance(text, str) and 0 < len(text.strip()) <= MAX_TEXT and
                "<" not in text and ">" not in text and not re.search(r"[\x00-\x1f]", text),
                "Invalid reviewed VI translation")
    for cue in cues:
        cue["textVi"] = translations[cue["key"]].strip()
    return dict(reviewer=reviewer,reviewedOn=reviewed_on,source="exact_key_reviewed_mapping")


def temporal_suggestions(cues, vi_fragments):
    """Report candidate overlaps only. Never assign textVi or claim alignment."""
    result = []
    ownership = {}
    for cue in cues:
        candidates = []
        for fragment in vi_fragments:
            overlap = min(cue["endMs"],fragment.end_ms) - max(cue["startMs"],fragment.start_ms)
            if overlap > 0:
                candidates.append(dict(anchor=fragment.anchor,startMs=fragment.start_ms,
                                       endMs=fragment.end_ms,text=sanitize(fragment.text),overlapMs=overlap))
                ownership[fragment.anchor] = ownership.get(fragment.anchor,0)+1
        result.append(dict(key=cue["key"],status="manual_review_required",candidates=candidates))
    for item in result:
        item["ambiguous"] = len(item["candidates"]) != 1 or any(
            ownership[c["anchor"]] != 1 for c in item["candidates"])
    return result


def https_url(value):
    parsed = urlsplit(value)
    require(parsed.scheme == "https" and parsed.hostname and not parsed.username and not parsed.password,
            "HTTPS source URL required")
    require(len(value) <= 1500, "Source URL too long")
    return value


def build_candidate(video, raw, source_url, fmt="auto", allow_overlap_clamp=False,
                    speaker_labels=(), vi_map=None, vi_raw=None, vi_format="auto", review=None):
    require(isinstance(video,dict) and re.fullmatch(r"[A-Za-z0-9_-]{11}",video.get("youtubeId","")),
            "Invalid video metadata/youtubeId")
    source_url = https_url(source_url)
    source_sha = hashlib.sha256(raw.encode("utf-8")).hexdigest()
    cues, report = resegment(parse_captions(raw,fmt),video.get("durationMs"),allow_overlap_clamp,speaker_labels)
    report.update(schemaVersion=1,youtubeId=video["youtubeId"],sourceSha256=source_sha,
                  cueDigest=cue_digest(cues),sourceUrl=source_url,cueCount=len(cues),timingVerified=False)
    if vi_map is not None:
        report["translationReview"] = apply_vi_map(cues,vi_map,video["youtubeId"],source_sha)
    report["missingViKeys"] = [c["key"] for c in cues if not c["textVi"]]
    if vi_raw is not None:
        vi = parse_captions(vi_raw,vi_format)
        require(all(f.end_ms <= video["durationMs"] for f in vi),"VI fragment exceeds video duration")
        require(len(cues)*len(vi) <= 2_000_000,"VI alignment workload too large; use smaller files")
        report["viTemporalSuggestions"] = temporal_suggestions(cues,vi)
    evidence = json.dumps(dict(sourceSha256=source_sha,rawCaptionSource=raw,cueDigest=cue_digest(cues),
                               sanitation=dict(speakerLabels=list(speaker_labels)),
                               overlapAdjustments=report["overlapAdjustments"],cueSources=report["cueSources"]),
                          ensure_ascii=False,separators=(",",":"))
    require(len(evidence) <= MAX_SOURCE_BYTES,"Caption evidence exceeds importer limit")
    captions = dict(youtubeId=video["youtubeId"],timingVerified=False,sourceUrl=source_url,
                    status="draft_unreviewed",evidence=evidence)
    if review is not None:
        reviewer, reviewed_on = validate_review(review,video["youtubeId"],source_sha,cues)
        require(review.get("timingVerified") is True and review.get("provenance") in
                {"publisher_timed","editor_manual"},"Explicit timing approval/provenance required")
        captions.update(timingVerified=True,status="reviewed",provenance=review["provenance"],
                        reviewer=reviewer,reviewedOn=reviewed_on)
        report["timingVerified"] = True
    candidate = copy.deepcopy(video)
    candidate["captions"], candidate["cues"] = captions,cues
    return [candidate],report


def guard_paths(inputs, outputs):
    resolved_in = [p.resolve() for p in inputs if p is not None]
    resolved_out = [p.resolve() for p in outputs]
    require(len(set(resolved_out)) == len(resolved_out) and not set(resolved_in)&set(resolved_out),
            "Output/report must be separate from ALL inputs and each other")
    require(all(not p.exists() for p in outputs),"Refusing to overwrite existing output/report")


def read_text(path, limit, strip_bom=True):
    require(path.stat().st_size <= limit,"Input file too large: " + path.name)
    return path.read_bytes().decode("utf-8-sig" if strip_bom else "utf-8")


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--bundle",type=Path,required=True)
    parser.add_argument("--youtube-id",required=True)
    parser.add_argument("--captions",type=Path,required=True)
    parser.add_argument("--format",choices=["auto","vtt","srt","xml"],default="auto")
    parser.add_argument("--source-url",required=True)
    parser.add_argument("--output",type=Path,required=True)
    parser.add_argument("--report",type=Path,required=True)
    parser.add_argument("--allow-overlap-clamp",action="store_true")
    parser.add_argument("--speaker-label",action="append",default=[])
    parser.add_argument("--vi-map",type=Path)
    parser.add_argument("--vi-captions",type=Path)
    parser.add_argument("--vi-format",choices=["auto","vtt","srt","xml"],default="auto")
    parser.add_argument("--review-manifest",type=Path)
    args = parser.parse_args(argv)
    try:
        guard_paths([args.bundle,args.captions,args.vi_map,args.vi_captions,args.review_manifest],
                    [args.output,args.report])
        bundle = json.loads(read_text(args.bundle,MAX_BUNDLE_BYTES))
        require(isinstance(bundle,list) and 1 <= len(bundle) <= 500,"Expected video catalog array")
        videos = [v for v in bundle if isinstance(v,dict) and v.get("youtubeId")==args.youtube_id]
        require(len(videos)==1,"Expected exactly one video matching youtubeId")
        candidate,report = build_candidate(videos[0],read_text(args.captions,MAX_SOURCE_BYTES,False),
            args.source_url,args.format,args.allow_overlap_clamp,args.speaker_label,
            json.loads(read_text(args.vi_map,MAX_SOURCE_BYTES)) if args.vi_map else None,
            read_text(args.vi_captions,MAX_SOURCE_BYTES,False) if args.vi_captions else None,args.vi_format,
            json.loads(read_text(args.review_manifest,MAX_SOURCE_BYTES)) if args.review_manifest else None)
        output = json.dumps(candidate,ensure_ascii=False,indent=2)+"\n"
        summary = json.dumps(report,ensure_ascii=False,indent=2)+"\n"
        require(len(output.encode("utf-8")) <= MAX_BUNDLE_BYTES,"Candidate exceeds import size limit")
        # Exclusive creation: even a concurrent writer cannot silently overwrite.
        with args.output.open("x",encoding="utf-8") as stream:
            stream.write(output)
        with args.report.open("x",encoding="utf-8") as stream:
            stream.write(summary)
        print(f"Prepared {report['cueCount']} cues; timingVerified={report['timingVerified']}; missing VI={len(report['missingViKeys'])}. No DB/network calls.")
        return 0
    except (ValueError,OSError,TypeError) as exc:
        parser.error(str(exc))


if __name__ == "__main__":
    main()
