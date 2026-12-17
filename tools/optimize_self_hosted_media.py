"""Optimize Codex-generated raw images into web-ready WebP assets and update phase manifests.

Usage examples:
  python backend/tools/optimize_self_hosted_media.py --phase 1a
  python backend/tools/optimize_self_hosted_media.py --phase 1a --trim-edge 0.025 --quality 82
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
from datetime import datetime, timezone
from pathlib import Path

from PIL import Image, ImageOps


SUPPORTED_RAW_EXTS = (".png", ".jpg", ".jpeg", ".webp")

DEFAULT_QUALITY = {
    "word": 82,
    "unit": 84,
    "book": 85,
}


def sha256_bytes(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


def find_raw_file(storage_root: Path, raw_rel_path: str) -> Path | None:
    candidate = (storage_root / raw_rel_path).resolve()
    if candidate.is_file():
        return candidate
    stem = candidate.with_suffix("")
    for ext in SUPPORTED_RAW_EXTS:
        alt = stem.with_suffix(ext)
        if alt.is_file():
            return alt
    return None


def optimize_image(
    source_path: Path,
    target_size: tuple[int, int],
    trim_edge: float,
    quality: int,
) -> tuple[bytes, tuple[int, int]]:
    with Image.open(source_path) as img:
        img = ImageOps.exif_transpose(img)
        if img.mode in ("RGBA", "LA") or (img.mode == "P" and "transparency" in img.info):
            background = Image.new("RGB", img.size, (255, 255, 255))
            rgba = img.convert("RGBA")
            background.paste(rgba, mask=rgba.split()[-1])
            img = background
        else:
            img = img.convert("RGB")

        if trim_edge > 0:
            w, h = img.size
            dx = int(round(w * trim_edge))
            dy = int(round(h * trim_edge))
            if w - 2 * dx >= 64 and h - 2 * dy >= 64:
                img = img.crop((dx, dy, w - dx, h - dy))

        fitted = ImageOps.fit(img, target_size, method=Image.Resampling.LANCZOS, centering=(0.5, 0.5))

        from io import BytesIO

        buf = BytesIO()
        fitted.save(buf, format="WEBP", quality=quality, method=6)
        return buf.getvalue(), fitted.size


def optimized_rel_path(item: dict, content_sha: str) -> str:
    short_hash = content_sha[:8]
    kind = item["kind"]
    slug = item["slug"]
    if kind == "word":
        return f"optimized/words/{slug}-{short_hash}.webp"
    if kind == "unit":
        level, unit_slug = slug.split("/", 1)
        return f"optimized/units/{level}/{unit_slug}-{short_hash}.webp"
    if kind == "book":
        return f"optimized/books/{slug}-{short_hash}.webp"
    raise ValueError(f"Unsupported asset kind: {kind}")


def atomic_write_bytes(path: Path, data: bytes) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(path.suffix + ".part")
    tmp.write_bytes(data)
    os.replace(tmp, path)


def atomic_write_json(path: Path, payload: dict) -> None:
    tmp = path.with_suffix(path.suffix + ".tmp")
    tmp.write_text(json.dumps(payload, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    os.replace(tmp, path)


def sync_batch_statuses(storage_root: Path, phase: str, status_by_id: dict[str, str]) -> int:
    batches_dir = storage_root / "batches" / f"phase-{phase}"
    if not batches_dir.is_dir():
        return 0
    updated = 0
    for batch_file in sorted(batches_dir.glob("*.json")):
        data = json.loads(batch_file.read_text(encoding="utf-8"))
        changed = False
        for item in data.get("items", []):
            new_status = status_by_id.get(item["id"])
            if new_status and item.get("status") != new_status:
                item["status"] = new_status
                changed = True
        if changed:
            atomic_write_json(batch_file, data)
            updated += 1
    return updated


def process_phase(
    storage_root: Path,
    phase: str,
    trim_edge: float,
    quality_override: int | None,
    force: bool,
) -> dict:
    storage_root = storage_root.resolve()
    manifest_path = storage_root / "manifests" / f"phase-{phase}.json"
    if not manifest_path.is_file():
        raise FileNotFoundError(f"Manifest not found: {manifest_path}. Run export_media_targets.py --phase {phase} first.")

    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    optimized_count = 0
    skipped_cached = 0
    missing_raw = 0
    total_bytes = 0
    status_by_id: dict[str, str] = {}

    for item in manifest["items"]:
        raw_file = find_raw_file(storage_root, item["raw_rel_path"])
        if raw_file is None:
            missing_raw += 1
            item["status"] = "pending"
            status_by_id[item["id"]] = "pending"
            continue

        raw_sha = sha256_file(raw_file)
        existing_opt = item.get("optimized") or {}
        existing_path = storage_root / existing_opt["rel_path"] if existing_opt.get("rel_path") else None

        if (
            not force
            and existing_opt.get("raw_sha256") == raw_sha
            and existing_opt.get("trim_edge") == trim_edge
            and existing_opt.get("quality") == (quality_override or DEFAULT_QUALITY[item["kind"]])
            and existing_path
            and existing_path.is_file()
            and existing_opt.get("sha256") == sha256_file(existing_path)
            and [existing_opt.get("width"), existing_opt.get("height")] == item["target_size"]
        ):
            skipped_cached += 1
            total_bytes += existing_opt.get("bytes", existing_path.stat().st_size)
            item["status"] = "optimized"
            status_by_id[item["id"]] = "optimized"
            continue

        target_w, target_h = item["target_size"]
        quality = quality_override or DEFAULT_QUALITY[item["kind"]]
        webp_bytes, final_size = optimize_image(raw_file, (int(target_w), int(target_h)), trim_edge, quality)
        content_sha = sha256_bytes(webp_bytes)
        rel_out = optimized_rel_path(item, content_sha)
        out_path = storage_root / rel_out

        # Keep prior immutable assets available for rollback and older release manifests.
        atomic_write_bytes(out_path, webp_bytes)
        item["optimized"] = {
            "rel_path": rel_out,
            "sha256": content_sha,
            "raw_sha256": raw_sha,
            "raw_source": str(raw_file.relative_to(storage_root)).replace("\\", "/"),
            "bytes": len(webp_bytes),
            "width": final_size[0],
            "height": final_size[1],
            "quality": quality,
            "trim_edge": trim_edge,
            "optimized_at": datetime.now(timezone.utc).isoformat(),
        }
        item["status"] = "optimized"
        status_by_id[item["id"]] = "optimized"
        optimized_count += 1
        total_bytes += len(webp_bytes)

    manifest["lastOptimizedAt"] = datetime.now(timezone.utc).isoformat()
    atomic_write_json(manifest_path, manifest)
    batches_synced = sync_batch_statuses(storage_root, phase, status_by_id)

    return {
        "phase": phase,
        "manifest": str(manifest_path),
        "newlyOptimized": optimized_count,
        "cachedUnchanged": skipped_cached,
        "missingRaw": missing_raw,
        "readyTotal": optimized_count + skipped_cached,
        "totalInPhase": len(manifest["items"]),
        "totalOptimizedKB": round(total_bytes / 1024, 1),
        "batchesSynced": batches_synced,
    }


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--phase", required=True, help="Phase name matching manifests/phase-<phase>.json (e.g. 0, 1a, 1b)")
    parser.add_argument(
        "--trim-edge",
        type=float,
        default=0.0,
        help="Optional fraction to trim from each side before fitting (e.g. 0.025 removes 2.5%% edge border; default: 0.0)",
    )
    parser.add_argument("--quality", type=int, help="Override WebP quality (1-100)")
    parser.add_argument("--force", action="store_true", help="Re-optimize all found raw images even if unchanged")
    parser.add_argument(
        "--storage-root",
        type=Path,
        default=Path(__file__).resolve().parents[1] / "storage/self-hosted-media",
    )
    args = parser.parse_args()
    if not (0.0 <= args.trim_edge < 0.2):
        parser.error("--trim-edge must be between 0.0 and 0.2")
    if args.quality is not None and not (1 <= args.quality <= 100):
        parser.error("--quality must be between 1 and 100")

    summary = process_phase(args.storage_root.resolve(), args.phase.lower(), args.trim_edge, args.quality, args.force)
    print(json.dumps(summary, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
