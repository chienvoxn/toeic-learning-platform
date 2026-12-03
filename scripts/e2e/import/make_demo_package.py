"""Generate synthetic TOEIC Exam Package v1 ZIPs for E2E import demo."""
import argparse
import hashlib
import json
from pathlib import Path
import time
import zipfile


LICENSE_TEXT = b"SYNTHETIC-DEMO-LICENSE-CC0-1.0\n"


def sha256_hex(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def build_package(
    output_path: Path,
    source_id: str = "synthetic-demo",
    package_tag: str | None = None,
) -> Path:
    tag = package_tag or "demo-001"
    p6_passage = (
        b"Memo: Please submit the synthetic quarterly report by Friday [131].\n"
    )
    p7_passage = (
        b"Notice: The synthetic training room will be renovated next Monday.\n"
    )

    questions = [
        {
            "sourceItemId": f"syn-{tag}-p5-1",
            "quizKey": "part5-demo",
            "part": 5,
            "position": 1,
            "groupKey": None,
            "prompt": f"Synthetic Part 5 ({tag}): Choose the best word to complete the sentence.",
            "options": [
                {"key": "A", "text": "carefully"},
                {"key": "B", "text": "careful"},
                {"key": "C", "text": "care"},
                {"key": "D", "text": "caring"},
            ],
            "passageRef": None,
            "explanation": {
                "vi": "Chon trang tu bo nghia cho dong tu.",
                "en": "Choose an adverb to modify the verb.",
            },
            "provenance": {"transform": []},
        },
        {
            "sourceItemId": f"syn-{tag}-p6-1",
            "quizKey": "part6-demo",
            "part": 6,
            "position": 1,
            "groupKey": "p6-g1",
            "prompt": "Select the best word for blank [131].",
            "options": [
                {"key": "A", "text": "before"},
                {"key": "B", "text": "until"},
                {"key": "C", "text": "during"},
                {"key": "D", "text": "while"},
            ],
            "passageRef": "passages/p6-g1.txt",
            "explanation": {"vi": None, "en": None},
            "provenance": {"transform": []},
        },
        {
            "sourceItemId": f"syn-{tag}-p7-1",
            "quizKey": "part7-demo",
            "part": 7,
            "position": 1,
            "groupKey": "p7-g1",
            "prompt": "What is the main purpose of the synthetic notice?",
            "options": [
                {"key": "A", "text": "Announce renovation"},
                {"key": "B", "text": "Cancel meeting"},
                {"key": "C", "text": "Hire staff"},
                {"key": "D", "text": "Update policy"},
            ],
            "passageRef": "passages/p7-g1.txt",
            "explanation": {
                "vi": "Thong bao sua chua phong dao tao.",
                "en": "It announces room renovation.",
            },
            "provenance": {"transform": []},
        },
    ]

    answer_key = [
        {"sourceItemId": f"syn-{tag}-p5-1", "correct": "A"},
        {"sourceItemId": f"syn-{tag}-p6-1", "correct": "A"},
        {"sourceItemId": f"syn-{tag}-p7-1", "correct": "A"},
    ]

    q_bytes = json.dumps(questions, indent=2).encode("utf-8")
    a_bytes = json.dumps(answer_key, indent=2).encode("utf-8")

    package_files = [
        ("questions.json", q_bytes),
        ("answer-key.json", a_bytes),
        ("LICENSE.txt", LICENSE_TEXT),
        ("passages/p6-g1.txt", p6_passage),
        ("passages/p7-g1.txt", p7_passage),
    ]

    manifest = {
        "schemaVersion": 1,
        "kind": "EXAM",
        "packageId": f"pkg-{source_id}-{tag}",
        "source": {
            "sourceId": source_id,
            "revision": "1.0.0",
            "retrievedAt": "2026-12-03T00:00:00Z",
            "url": "https://example.invalid/synthetic",
        },
        "quizzes": [
            {
                "quizKey": "part5-demo",
                "title": "Synthetic Part 5 Demo",
                "part": 5,
                "premium": False,
                "questionCount": 1,
            },
            {
                "quizKey": "part6-demo",
                "title": "Synthetic Part 6 Demo",
                "part": 6,
                "premium": False,
                "questionCount": 1,
            },
            {
                "quizKey": "part7-demo",
                "title": "Synthetic Part 7 Demo",
                "part": 7,
                "premium": False,
                "questionCount": 1,
            },
        ],
        "files": [
            {"path": path, "sha256": sha256_hex(content), "bytes": len(content)}
            for path, content in package_files
        ],
        "transforms": [],
    }
    m_bytes = json.dumps(manifest, indent=2).encode("utf-8")

    output_path.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(output_path, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        zf.writestr("manifest.json", m_bytes)
        for path, content in package_files:
            zf.writestr(path, content)
    return output_path


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out-dir", default=".", help="Output directory for demo ZIPs")
    parser.add_argument("--tag", default="", help="Optional unique tag for packageId/items")
    args = parser.parse_args()
    out_dir = Path(args.out_dir)
    tag = args.tag or str(int(time.time()))
    valid = build_package(
        out_dir / "valid_demo_package.zip",
        source_id="synthetic-demo",
        package_tag=tag,
    )
    rejected = build_package(
        out_dir / "rejected_demo_package.zip",
        source_id="unapproved-source",
        package_tag=f"bad-{tag}",
    )
    print(f"Generated: {valid}")
    print(f"Generated: {rejected}")


if __name__ == "__main__":
    main()
