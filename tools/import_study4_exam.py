"""Convert an embedded STUDY4 TOEIC JSON export to the exam import format."""
import argparse
import base64
import hashlib
import html
import json
import re
from html.parser import HTMLParser
from pathlib import Path
from urllib.parse import urlsplit


class Passages(HTMLParser):
    def __init__(self):
        super().__init__()
        self.depth = 0
        self.blocks = []
        self.audio_depth = 0
        self.audio_urls = []

    def handle_starttag(self, tag, attrs):
        attributes = dict(attrs)
        if tag == "audio":
            self.audio_depth += 1
        if tag in {"audio", "source"} and self.audio_depth and attributes.get("src"):
            self.audio_urls.append(attributes["src"])
        if tag == "div" and (self.depth or "context-content" in dict(attrs).get("class", "")):
            if not self.depth:
                self.blocks.append("")
            self.depth += 1
        if self.depth and tag in {"p", "br", "tr", "li", "div"}:
            self.blocks[-1] += "\n"
        if self.depth and tag == "td":
            self.blocks[-1] += "  "

    def handle_endtag(self, tag):
        if tag == "audio":
            self.audio_depth = max(0, self.audio_depth - 1)
        if tag == "div" and self.depth:
            self.depth -= 1

    def handle_data(self, text):
        if self.depth:
            self.blocks[-1] += text


def compact(text):
    return re.sub(r"\s", "", text)


def decode_asset(name, value):
    raw = base64.b64decode(value["base64"], validate=True)
    if value["type"] == "audio" and (raw.startswith(b"ID3") or raw[:1] == b"\xff"):
        suffix = ".mp3"
    elif value["type"] == "image" and raw.startswith(b"\xff\xd8\xff"):
        suffix = ".jpg"
    elif value["type"] == "image" and raw.startswith(b"\x89PNG\r\n\x1a\n"):
        suffix = ".png"
    elif value["type"] == "image" and raw.startswith(b"RIFF") and raw[8:12] == b"WEBP":
        suffix = ".webp"
    else:
        raise ValueError("Unsupported media signature: " + name)
    filename = hashlib.sha256(raw).hexdigest() + suffix
    return filename, raw


def load_listening_clips(listening_source, slug, files):
    listening_data = json.loads(listening_source.read_text(encoding="utf-8-sig"))
    if listening_data.get("missingMedia"):
        raise ValueError("Listening clip source reports missing media")
    clip_assets = {}
    for name, value in listening_data.get("assets", {}).items():
        if value.get("type") != "audio":
            continue
        filename, raw = decode_asset(name, value)
        clip_assets[name] = f"/exam-media/{slug}/{filename}"
        files[filename] = raw
    clips = {}
    for part in listening_data.get("parts", []):
        part_number = part["part"]
        if part_number > 4:
            continue
        for group in part.get("groups", []):
            audio_list = group.get("audio") or []
            if len(audio_list) != 1:
                raise ValueError("Expected one clip audio per Listening group")
            key = (part_number, tuple(int(q["number"]) for q in group["questions"]))
            if key in clips:
                raise ValueError("Duplicate Listening clip group key")
            clips[key] = clip_assets[audio_list[0]]
    return clips


def convert(source, destination, media_root, listening_source=None):
    data = json.loads(source.read_text(encoding="utf-8-sig"))
    slug = re.sub(r"[^a-z0-9]+", "-", data["title"].removesuffix(" - STUDY4").lower()).strip("-")
    if not slug or len(slug) > 120:
        raise ValueError("Invalid test title")
    if data.get("missingMedia"):
        raise ValueError("The source reports missing media")
    if [p["count"] for p in data["parts"]] != [6, 25, 39, 30, 30, 16, 54]:
        raise ValueError("Expected a full 200-question TOEIC test")
    html_path = source.parent.parent / (data["title"] + ".html")
    original = html_path.read_text(encoding="utf-8") if html_path.exists() else ""
    parser = Passages()
    parser.feed(original)
    passages = {compact(text): "\n\n".join(line.strip() for line in text.splitlines() if line.strip())
                for text in parser.blocks}
    listening_groups = [g for p in data["parts"] if p["part"] <= 4 for g in p["groups"]]
    full_audio = None
    if any(not g["audio"] for g in listening_groups):
        # Some exports omit the single Listening recording shown above the questions.
        # Use only the corresponding original HTML; never infer or invent audio URLs.
        candidates = list(dict.fromkeys(parser.audio_urls))
        if len(candidates) != 1 or any(g["audio"] for g in listening_groups):
            raise ValueError("Missing group audio: expected one full Listening recording in original HTML")
        parsed = urlsplit(candidates[0])
        if (parsed.scheme != "https" or parsed.username or parsed.password
                or not (parsed.hostname or "").endswith(".study4.com")
                or not parsed.path.lower().endswith(".mp3")):
            raise ValueError("Invalid full Listening audio source")
        full_audio = candidates[0]
    match = re.search(r'<link[^>]*rel=["\x27]canonical["\x27][^>]*href=["\x27]([^"\x27]+)', original)
    source_url = html.unescape(match[1]).split("?")[0] if match else "https://study4.com/"
    assets = {}
    files = {}
    for name, value in data["assets"].items():
        filename, raw = decode_asset(name, value)
        assets[name] = f"/exam-media/{slug}/{filename}"
        files[filename] = raw
    default_listening = source.parent.parent / "Listening-JSON" / "reading-only.json"
    clip_source = listening_source if listening_source is not None else (default_listening if default_listening.exists() else None)
    listening_clips = load_listening_clips(clip_source, slug, files) if clip_source else {}

    groups = []
    numbers = []
    expected = [6, 25, 39, 30, 30, 16, 54]
    for part in data["parts"]:
        part_number = part["part"]
        actual = sum(len(group["questions"]) for group in part["groups"])
        if actual != expected[part_number - 1]:
            raise ValueError("Incorrect question count for part " + str(part_number))
        for position, group in enumerate(part["groups"]):
            if len(group["audio"]) > 1 or len(group["images"]) > 1:
                raise ValueError("Multiple media per group require manual mapping")
            def media(key):
                return assets[group[key][0]] if group[key] else None
            passage = group["passage"].replace("Your browser does not support the audio element.", "").strip()
            questions = []
            group_numbers = []
            for question in group["questions"]:
                number = int(question["number"])
                numbers.append(number)
                group_numbers.append(number)
                options = [{"key": chr(65 + i), "text": re.sub(r"^[A-D]\.\s*", "", text).strip()}
                           for i, text in enumerate(question["choices"])]
                if question["correctAnswer"] not in [option["key"] for option in options]:
                    raise ValueError("Invalid answer key")
                if len(options) != (3 if part_number == 2 else 4):
                    raise ValueError("Invalid choices")
                prompt = question["text"].strip()
                if not prompt:
                    prompt = f"Question {number}."
                questions.append({
                    "questionNumber": number, "skillTag": f"toeic_part_{part_number}",
                    "prompt": prompt, "options": options, "correctKey": question["correctAnswer"],
                    "explanationVi": "Đáp án trong dữ liệu nguồn: " + question["correctAnswer"] + ".",
                })
            audio_url = media("audio") or (full_audio if part_number <= 4 else None)
            entry = {
                "sourceKey": "study4_" + str(group["groupId"]), "part": part_number,
                "position": position, "instructions": None,
                "passage": passages.get(compact(passage), passage) or None,
                "audioUrl": audio_url,
                "imageUrl": media("images"), "transcript": None,
                "questions": questions,
            }
            if part_number <= 4 and listening_clips:
                clip_key = (part_number, tuple(group_numbers))
                if clip_key not in listening_clips:
                    raise ValueError(f"Missing Listening clip for part {part_number} questions {group_numbers}")
                clip_url = listening_clips[clip_key]
                if clip_url != audio_url:
                    entry["clipAudioUrl"] = clip_url
            groups.append(entry)
    if numbers != list(range(1, 201)):
        raise ValueError("Question numbers must be consecutive from 1 to 200")
    bundle = {
        "slug": slug, "title": data["title"].removesuffix(" - STUDY4"),
        "testType": "FULL_TEST", "durationMinutes": 120, "isPremium": False,
        "published": True, "mediaReviewed": True, "sourceUrl": source_url,
        "rightsNote": "Dữ liệu từ tệp STUDY4 do người dùng cung cấp để nhập vào ứng dụng.",
        "groups": groups,
    }
    media_dir = media_root / slug
    media_dir.mkdir(parents=True, exist_ok=True)
    for filename, raw in files.items():
        output = media_dir / filename
        if output.exists() and output.read_bytes() == raw:
            continue
        temporary = output.with_suffix(output.suffix + ".tmp")
        temporary.write_bytes(raw)
        temporary.replace(output)
    destination.parent.mkdir(parents=True, exist_ok=True)
    destination.write_text(json.dumps(bundle, ensure_ascii=False, indent=2), encoding="utf-8")
    print(json.dumps({"slug": slug, "questions": len(numbers), "groups": len(groups),
                      "audio": sum(bool(g["audioUrl"]) for g in groups),
                      "clipAudio": sum(bool(g.get("clipAudioUrl")) for g in groups),
                      "images": sum(bool(g["imageUrl"]) for g in groups),
                      "audioMode": "full-listening" if full_audio else "per-group"}, ensure_ascii=False))


if __name__ == "__main__":
    arguments = argparse.ArgumentParser(description=__doc__)
    arguments.add_argument("source", type=Path)
    arguments.add_argument("--output", type=Path, required=True)
    arguments.add_argument("--media-dir", type=Path, required=True)
    arguments.add_argument("--listening-json", type=Path, default=None)
    args = arguments.parse_args()
    convert(args.source, args.output, args.media_dir, args.listening_json)
