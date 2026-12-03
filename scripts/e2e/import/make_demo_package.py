"""Generate synthetic TOEIC Exam Package v1 ZIPs for E2E import demo."""
import argparse
import hashlib
import json
from pathlib import Path
import zipfile


LICENSE_TEXT = b"SYNTHETIC-DEMO-LICENSE-CC0-1.0\n"


def sha256_hex(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def build_package(output_path: Path, source_id: str = "synthetic-demo") -> Path:
    questions = {
        "questions": [
            {
                "questionNo": 101,
                "part": 5,
                "prompt": "Synthetic Part 5 item 101: Choose the best option to complete the sentence.",
                "choices": {"A": "option A", "B": "option B", "C": "option C", "D": "option D"},
            },
            {
                "questionNo": 131,
                "part": 6,
                "groupId": "p6-g1",
                "prompt": "Synthetic Part 6 item 131: Select the best word for blank [131].",
                "choices": {"A": "word A", "B": "word B", "C": "word C", "D": "word D"},
            },
            {
                "questionNo": 147,
                "part": 7,
                "groupId": "p7-g1",
                "prompt": "Synthetic Part 7 item 147: What is the main purpose of the synthetic notice?",
                "choices": {"A": "purpose A", "B": "purpose B", "C": "purpose C", "D": "purpose D"},
            },
        ]
    }
    passages = {
        "passages": [
            {
                "groupId": "p6-g1",
                "part": 6,
                "title": "Synthetic Memo",
                "content": "This is a synthetic Part 6 passage [131] for E2E import verification.",
            },
            {
                "groupId": "p7-g1",
                "part": 7,
                "title": "Synthetic Notice",
                "content": "This is a synthetic Part 7 reading passage for E2E import verification.",
            },
        ]
    }
    answer_key = {
        "answers": [
            {"questionNo": 101, "correctChoice": "A"},
            {"questionNo": 131, "correctChoice": "B"},
            {"questionNo": 147, "correctChoice": "C"},
        ]
    }

    q_bytes = json.dumps(questions, indent=2).encode("utf-8")
    p_bytes = json.dumps(passages, indent=2).encode("utf-8")
    a_bytes = json.dumps(answer_key, indent=2).encode("utf-8")

    manifest = {
        "schemaVersion": "1.0",
        "packageId": f"pkg-{source_id}-001",
        "title": f"Synthetic TOEIC Demo ({source_id})",
        "source": {
            "sourceId": source_id,
            "revision": "1.0.0",
            "kind": "SYNTHETIC_TEST",
            "licenseSpdx": "CC0-1.0",
            "licenseTextSha256": sha256_hex(LICENSE_TEXT),
            "attributionRequired": False,
            "resourceKind": "EXAM",
            "approvalRef": "E2E-SYNTHETIC-DEMO",
            "thirdParty": False,
        },
        "files": {
            "questions.json": {"sha256": sha256_hex(q_bytes), "bytes": len(q_bytes)},
            "passages.json": {"sha256": sha256_hex(p_bytes), "bytes": len(p_bytes)},
            "answer-key.json": {"sha256": sha256_hex(a_bytes), "bytes": len(a_bytes)},
            "LICENSE": {"sha256": sha256_hex(LICENSE_TEXT), "bytes": len(LICENSE_TEXT)},
        },
    }
    m_bytes = json.dumps(manifest, indent=2).encode("utf-8")

    output_path.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(output_path, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        zf.writestr("manifest.json", m_bytes)
        zf.writestr("questions.json", q_bytes)
        zf.writestr("passages.json", p_bytes)
        zf.writestr("answer-key.json", a_bytes)
        zf.writestr("LICENSE", LICENSE_TEXT)
    return output_path


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out-dir", default=".", help="Output directory for demo ZIPs")
    args = parser.parse_args()
    out_dir = Path(args.out_dir)
    valid = build_package(out_dir / "valid_demo_package.zip", source_id="synthetic-demo")
    rejected = build_package(out_dir / "rejected_demo_package.zip", source_id="unapproved-source")
    print(f"Generated: {valid}")
    print(f"Generated: {rejected}")


if __name__ == "__main__":
    main()
