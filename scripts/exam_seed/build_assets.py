"""Build and inspect offline media for the original structured exam manifests."""

import argparse
import io
import json
import re
import shutil
import sys
import tempfile
from contextlib import nullcontext
from pathlib import Path
from xml.etree import ElementTree

from part1_art import illustration
from seed_exams import ASSET_REF, ROOT, asset_directory, manifests, media_documents, read_json, sha256

from windows_audio import AudioBuilder, probe

AUDIO_LICENSE = "Windows built-in voices; redistribution terms unverified; internal demo only"
IMAGE_LICENSE = "CC0-1.0 original project illustration"
TURN = re.compile(r"^(?:(M[12]|W[12]):\s*)?(?:\(([A-D])\)\s*)?(.+)$")


def speech_segments(part, group, doc):
    speaker = doc["voices"][0] + "1"
    segments = []
    labels = []
    for index, line in enumerate(doc["transcript"].splitlines()):
        if not line.strip():
            continue
        match = TURN.fullmatch(line.strip())
        if not match:
            raise ValueError(f"Invalid audio turn: {doc['assetRef']}")
        role, label, text = match.groups()
        if role is None and re.match(r"^[MW]\d+:", text):
            raise ValueError(f"Unsupported speaker: {doc['assetRef']}")
        speaker = role or speaker
        if label:
            labels.append(label)
            text = f"{label}. {text}"
        pause = 1050 if part == 2 and index == 0 else 650 if part < 3 else 320
        segments.append((speaker, text, pause))
    if (part == 1 and labels != list("ABCD")) or (part == 2 and labels != list("ABC")):
        raise ValueError(f"Invalid response order: {doc['assetRef']}")
    if part in (3, 4):
        segments[-1] = (*segments[-1][:2], 1100)
        for question in group["questions"]:
            segments.append(("W2", f"Number {question['examPosition']}. {question['prompt']}", 1500))
    return segments


def raster(svg, path):
    """Rasterize the explicit rect/circle/polyline/polygon subset used by part1_art."""
    from PIL import Image, ImageDraw

    image = Image.new("RGB", (1200, 800))
    draw = ImageDraw.Draw(image)
    root = ElementTree.fromstring(svg)
    for element in root:
        a = element.attrib
        fill = None if a.get("fill") in {None, "none"} else a["fill"]
        stroke = a.get("stroke")
        width = round(float(a.get("stroke-width", 1)) * 2)
        kind = element.tag.rsplit("}", 1)[-1]
        if kind == "rect":
            x, y, w, h = (2 * float(a.get(key, 0)) for key in ("x", "y", "width", "height"))
            draw.rounded_rectangle((x, y, x + w, y + h), float(a.get("rx", 0)) * 2,
                                   fill=fill, outline=stroke, width=width)
        elif kind == "circle":
            x, y, r = (2 * float(a[key]) for key in ("cx", "cy", "r"))
            draw.ellipse((x - r, y - r, x + r, y + r), fill=fill, outline=stroke, width=width)
        elif kind in {"polyline", "polygon"}:
            points = [tuple(2 * float(value) for value in point.split(",")) for point in a["points"].split()]
            if fill:
                draw.polygon(points, fill=fill)
            if stroke:
                draw.line(points, fill=stroke, width=width, joint="curve")
                radius = width / 2
                for x, y in (points[0], points[-1]):
                    draw.ellipse((x - radius, y - radius, x + radius, y + radius), fill=stroke)
        else:
            raise ValueError(f"Unsupported illustration element: {kind}")
    x, y, width, height = (round(float(value) * 2) for value in root.attrib["viewBox"].split())
    if (x, y, width, height) != (0, 0, 1200, 800):
        image = image.crop((x, y, x + width, y + height)).resize((1200, 800), Image.Resampling.LANCZOS)
    image.save(path, format="PNG", optimize=True)


def key(data):
    return sha256(json.dumps(data, ensure_ascii=False, sort_keys=True).encode("utf-8"))


def write_index(path, entries):
    payload = (json.dumps({"assets": list(entries.values())}, indent=2, ensure_ascii=False) + "\n").encode("utf-8")
    if path.exists() and path.read_bytes() == payload:
        return
    with tempfile.NamedTemporaryFile(dir=path.parent, delete=False) as temp:
        temp.write(payload)
    Path(temp.name).replace(path)


def build(manifest, directory, audio, images_only, reuse_audio_from=None, revision=None):
    from PIL import __version__ as pillow_version

    slug = manifest["slug"]
    directory.mkdir(parents=True, exist_ok=True)
    index = directory / "assets.json"
    previous = {row["assetRef"]: row for row in read_json(index)["assets"]} if index.exists() else {}
    source_audio = ({row["assetRef"]: row for row in read_json(reuse_audio_from / "assets.json")["assets"]}
                    if reuse_audio_from else {})
    entries = {}
    for part, group, doc in media_documents(manifest):
        ref = doc["assetRef"]
        if not ASSET_REF.fullmatch(ref):
            raise ValueError(f"Invalid asset reference: {ref}")
        path = directory / ref
        is_audio = doc["kind"] == "audio"
        if is_audio and images_only:
            if ref in source_audio:
                source = reuse_audio_from / ref
                row = source_audio[ref]
                if sha256(source.read_bytes()) != row["sha256"]:
                    raise ValueError(f"Source audio checksum mismatch: {ref}")
                if not path.is_file() or sha256(path.read_bytes()) != row["sha256"]:
                    with tempfile.NamedTemporaryFile(dir=directory, delete=False) as temp:
                        temporary = Path(temp.name)
                    try:
                        shutil.copyfile(source, temporary)
                        temporary.replace(path)
                    finally:
                        temporary.unlink(missing_ok=True)
                entries[ref] = row
            elif reuse_audio_from:
                raise ValueError(f"Source audio missing: {ref}")
            elif ref in previous:
                entries[ref] = previous[ref]
            continue
        if is_audio:
            source = speech_segments(part, group, doc)
            tool, license_name, content_type = audio.tool, AUDIO_LICENSE, "audio/mpeg"
            fingerprint = key([source, tool, audio.encoder_id,
                               sha256(Path(__file__).read_bytes())])
        else:
            source = illustration(slug, ref, revision or manifest["revision"])
            tool, license_name, content_type = f"Original SVG / Pillow {pillow_version}", IMAGE_LICENSE, "image/png"
            fingerprint = key([source, doc["imagePrompt"], doc["altText"], tool,
                               sha256(Path(__file__).read_bytes())])
        cached = previous.get(ref)
        if (cached and path.is_file() and cached["inputHash"] == fingerprint
                and cached["sha256"] == sha256(path.read_bytes())):
            entries[ref] = cached
            continue
        with tempfile.NamedTemporaryFile(dir=directory, suffix=path.suffix, delete=False) as temp:
            temporary = Path(temp.name)
        try:
            if is_audio:
                measurements = audio.render(source, temporary)
            else:
                raster(source, temporary)
                measurements = dict(durationSec=None)
            data = temporary.read_bytes()
            temporary.replace(path)
        finally:
            temporary.unlink(missing_ok=True)
        entries[ref] = dict(assetRef=ref, sha256=sha256(data), bytes=len(data),
                            contentType=content_type, tool=tool, license=license_name,
                            inputHash=fingerprint, **measurements)
    write_index(index, entries)


def audit(manifest, directory, images_only):
    from PIL import Image

    rows = {row["assetRef"]: row for row in read_json(directory / "assets.json")["assets"]}
    durations = []
    missing_audio = 0
    images = 0
    for _, _, doc in media_documents(manifest):
        ref = doc["assetRef"]
        if ref not in rows and doc["kind"] == "audio" and images_only:
            missing_audio += 1
            continue
        row = rows[ref]
        path = directory / ref
        data = path.read_bytes()
        if not data or len(data) != row["bytes"] or sha256(data) != row["sha256"]:
            raise ValueError(f"Invalid asset checksum or size: {ref}")
        if doc["kind"] == "audio":
            measurements = probe(path)
            if any(row[key] != value for key, value in measurements.items()):
                raise ValueError(f"MP3 metadata differs from assets.json: {ref}")
            durations.append(measurements["durationSec"])
        else:
            with Image.open(io.BytesIO(data)) as image:
                if image.size != (1200, 800) or image.format != "PNG":
                    raise ValueError(f"Unexpected image dimensions or format: {ref}")
                image.verify()
            images += 1
    if (images, len(durations) + missing_audio) != (6, 54):
        raise ValueError("Expected 6 PNG and 54 MP3 references per demo")
    print(f"{manifest['slug']}: {images} PNG, {len(durations)} MP3, {missing_audio} missing MP3")
    if durations:
        print(f"  seconds: total={sum(durations):.1f} mean={sum(durations)/len(durations):.1f} "
              f"min={min(durations):.1f} max={max(durations):.1f}")
    return len(durations), images, missing_audio


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", required=True, type=Path)
    parser.add_argument("--only")
    parser.add_argument("--revision", type=int)
    parser.add_argument("--images-only", action="store_true")
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()
    output = args.output.resolve()
    if output.is_relative_to(ROOT):
        parser.error("--output must be outside the repository")
    try:
        audio_context = nullcontext() if args.check or args.images_only else AudioBuilder()
        totals = [0, 0, 0]
        with audio_context as builder:
            for manifest in manifests(args.only):
                directory = asset_directory(output, manifest, args.revision)
                base_directory = asset_directory(output, manifest)
                if not args.check:
                    reuse = base_directory if args.images_only and directory != base_directory else None
                    build(manifest, directory, builder, args.images_only, reuse, args.revision)
                result = audit(manifest, directory, args.images_only)
                totals = [a + b for a, b in zip(totals, result)]
        print(f"Total: {totals[0]} MP3, {totals[1]} PNG, {totals[2]} missing MP3")
    except (ValueError, KeyError, IndexError, OSError, EOFError, ImportError) as failure:
        print(f"Asset build failed: {failure}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
