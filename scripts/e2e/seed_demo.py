"""Seed and verify the isolated TOEIC E2E gateway."""
import argparse
import csv
import io
import json
import os
import secrets
import sys
import time
from datetime import datetime, timezone
from pathlib import Path
from urllib.error import HTTPError, URLError
from urllib.parse import urlencode
from urllib.request import Request
from uuid import NAMESPACE_URL, UUID, uuid5
from zipfile import ZipFile

from compose import GATEWAY, OPENER, ROOT, Rejected, locked, private_directory, require, safe_write

IDENTITY = "/ms/v1/identity"
VOCAB = "/ms/v1/vocabulary"
DECKS = VOCAB + "/decks"
GAME = "/api/v1/interactions/game/me"
LESSONS = "/ms/v1/contents/listening/lessons"
EXERCISES = "/api/v1/interactions/listening/exercises"
QUIZZES = "/ms/v1/contents/quizzes"
ATTEMPTS = "/ms/v1/attempts"
IMPORTS = "/ms/v1/contents/imports"
DATA = Path(__file__).with_name("demo-data")
MEDIA = LESSONS.rsplit("/", 1)[0] + "/media"
DEMO_DIRECTORY = Path("D:/Orchestrator/data/artifacts/toeic-learning-platform-micro-1/demo")
ASSETS = Path(os.environ.get("TOEIC_DEMO_ASSETS", str(DEMO_DIRECTORY / "assets")))
ACCOUNTS = (
    ("admin", "ADMIN", "Demo Admin"),
    ("teacher-a", "TEACHER", "Demo Teacher A"),
    ("teacher-b", "TEACHER", "Demo Teacher B"),
    ("fresh", "LEARNER", "Demo Learner Fresh"),
    ("active", "LEARNER", "Demo Learner Active"),
)
BASE_DECKS = ("Office & Operations", "Business & Contracts", "Travel & Hospitality", "Finance & Banking")
ATTRIBUTION = {"license": "OWNER_CREATED", "authorAttribution": "TOEIC demo fixtures",
               "sourceNote": "Original synthetic demo material", "rightsConfirmed": True}
FIXTURE = "VG-DEMO-DATA curated fixture"
LIFECYCLE = (
    ("teacher-a", "Demo Teacher Office", "PUBLIC"),
    ("teacher-b", "Demo Teacher Travel", "PUBLIC"),
    ("teacher-a", "Demo Teacher Private", "PRIVATE"),
    ("teacher-a", "Demo Teacher Archive", "ARCHIVED"),
    ("teacher-a", "Demo Teacher Trash", "DELETED"),
    ("teacher-b", "Demo Moderation Removed", "REMOVED"),
    ("teacher-b", "Demo Moderation Restored", "RESTORED"),
    ("active", "Demo Learner Notebook", "PRIVATE"),
)


class ApiError(Rejected):
    def __init__(self, method, path, status):
        super().__init__(f"{method} {path.split('?')[0]}: HTTP {status}")
        self.status = status


class Api:
    def call(self, method, path, payload=None, token=None, version=None, binary=None):
        headers = {}
        data = None
        if payload is not None:
            data = json.dumps(payload).encode()
            headers["Content-Type"] = "application/json"
        if binary is not None:
            data, headers["Content-Type"] = binary
        if token:
            headers["Authorization"] = "Bearer " + token
        if version is not None:
            headers["If-Match"] = str(version)
        request = Request(GATEWAY + path, data=data, headers=headers, method=method)
        for delay in (5, 10, 20, 40, None):
            try:
                with OPENER.open(request, timeout=30) as response:
                    body = response.read()
                    return json.loads(body) if body and "json" in response.headers.get("Content-Type", "") else body
            except HTTPError as error:
                with error:
                    if error.code != 429 or delay is None:
                        raise ApiError(method, path, error.code) from None
                time.sleep(delay)
            except (URLError, TimeoutError, OSError):
                raise Rejected(f"{method} {path.split('?')[0]}: gateway unavailable") from None

    def get(self, path, token=None):
        return self.call("GET", path, token=token)

    def post(self, path, token=None, payload=None, version=None):
        return self.call("POST", path, payload, token, version)

    def pages(self, path, token=None, size=50):
        page = 0
        while True:
            separator = "&" if "?" in path else "?"
            result = self.get(f"{path}{separator}page={page}&size={size}", token)
            items = result if isinstance(result, list) else result["items"]
            yield from items
            page_size = size if isinstance(result, list) else result.get("size", size)
            if len(items) < page_size or (isinstance(result, dict) and
                                          (page + 1) * page_size >= result.get("total", float("inf"))):
                return
            page += 1


def one(items, title):
    matches = [item for item in items if item["title"] == title]
    require(len(matches) <= 1, f"Ambiguous fixture title: {title}")
    return next(iter(matches), None)


def rows(name):
    with (DATA / name).open(encoding="utf-8", newline="") as handle:
        return list(csv.DictReader(handle))


def card_input(row):
    return {"englishWord": row["english_word"], "ipa": row["ipa"], "partOfSpeech": row["part_of_speech"],
            "vietnameseMeaning": row["vietnamese_meaning"], "exampleSentenceEn": row["example_sentence_en"],
            "exampleSentenceVi": row["example_sentence_vi"]}


def credentials(s):
    return {key: s[key] for key in ("email", "password")}


def find_bootstrap(api, accounts):
    for account in reversed(accounts):
        if account.get("role") == "ADMIN" and not account.get("label", "").startswith("vg-demo-"):
            try:
                session = api.post(IDENTITY + "/login", payload=credentials(account))
            except ApiError as error:
                if error.status == 401:
                    continue
                raise
            if session["user"]["role"] == "ADMIN":
                return session["accessToken"]
    raise Rejected("No working E2E Admin in accounts.json. Initialize the existing E2E stack first.")


def ensure_accounts(api, path):
    require(path.is_file() and path.resolve() == path, "Expected the private E2E accounts.json.")
    accounts = json.loads(path.read_text(encoding="utf-8-sig"))
    bootstrap = find_bootstrap(api, accounts)
    result = {}
    for name, role, display in ACCOUNTS:
        email = f"vg-demo-{name}@example.test"
        matches = [account for account in accounts if account["email"] == email]
        require(len(matches) <= 1, f"Ambiguous fixture account: {email}")
        if matches:
            account = matches[0]
            require(account.get("label") == f"vg-demo-{name}", f"Unexpected account label for {email}")
        else:
            account = {"email": email, "password": secrets.token_hex(24),
                       "label": f"vg-demo-{name}", "role": role}
            # Persist credentials before the first network mutation so interruption is recoverable.
            accounts.append(account)
            safe_write(path, json.dumps(accounts, indent=2) + "\n")
        try:
            session = api.post(IDENTITY + "/login", payload=credentials(account))
        except ApiError as error:
            if error.status != 401 or account.get("userId"):
                raise
            session = api.post(IDENTITY + "/register", payload={**credentials(account), "displayName": display})
        user = session["user"]
        require(not account.get("userId") or account["userId"] == user["userId"],
                f"Unexpected account identity for {email}")
        access = api.get(IDENTITY + "/rbac/me", session["accessToken"])
        if role not in access["roles"]:
            require(set(access["roles"]) == {"LEARNER"} and not account.get("userId"),
                    f"Unexpected role for {email}")
            api.call("PUT", f"{IDENTITY}/admin/users/{user['userId']}/roles", {"role": role}, bootstrap)
            session = api.post(IDENTITY + "/login", payload=credentials(account))
            access = api.get(IDENTITY + "/rbac/me", session["accessToken"])
        require(set(access["roles"]) == {"LEARNER", role}, f"Unexpected roles for {email}")
        if not account.get("userId"):
            account["userId"] = user["userId"]
            safe_write(path, json.dumps(accounts, indent=2) + "\n")
        result[name] = (account, session["accessToken"])
    return result


def write_account_sheet(path, accounts):
    require(ROOT not in path.resolve().parents and path.resolve() == path.absolute(),
            "Credentials sheet must be outside the checkout and must not be redirected.")
    lines = ["# Demo accounts on the local E2E gateway", "",
             "Credentials for local use. Keep this file private.", "",
             "| Email | Role | Password |", "| --- | --- | --- |"]
    for account, _ in accounts.values():
        lines.append(f"| {account['email']} | {account['role']} | {account['password']} |")
    safe_write(path, "\n".join(lines) + "\n")


def multipart(filename, content_type, data):
    boundary = secrets.token_hex(24)
    header = (f"--{boundary}\r\nContent-Disposition: form-data; name=\"file\"; "
              f"filename=\"{filename}\"\r\nContent-Type: {content_type}\r\n\r\n").encode()
    return header + data + f"\r\n--{boundary}--\r\n".encode(), f"multipart/form-data; boundary={boundary}"


def exam_package(package, previous_id):
    original = package.read_bytes()
    if previous_id is None:
        return original
    # Before the sweeper marks an expired job, identical ZIP bytes can resolve to it.
    # A stable archive comment refreshes the upload without changing package entries.
    result = io.BytesIO(original)
    with ZipFile(result, "a") as archive:
        archive.comment = f"VG-DEMO-DATA replacement for {previous_id}".encode()
    return result.getvalue()


class Seed:
    def __init__(self, api, tokens):
        self.api = api
        self.tokens = tokens

    def detail(self, deck, token, admin=False):
        prefix = VOCAB + "/admin/decks" if admin else DECKS
        return self.api.get(f"{prefix}/{deck['deckId']}", token)

    def audit(self, deck):
        path = f"{VOCAB}/admin/decks/{deck['deckId']}/audit"
        return {entry["action"] for entry in self.api.get(path, self.tokens["admin"])}

    def ensure_deck(self, owner, title, target, cards, category="OFFICE"):
        admin = self.tokens["admin"]
        token = self.tokens[owner]
        system = owner == "admin"
        scope = "SYSTEM" if system else "PUBLIC"
        query = urlencode({"scope": scope, "q": title})
        moderated = self.api.pages(f"{VOCAB}/admin/decks?{query}", admin)
        if system:
            found = one(moderated, title)
        else:
            found = one(self.api.get(DECKS + "/mine", token), title)
            if not found:
                found = one(self.api.get(DECKS + "/mine?status=DELETED", token), title)
            if not found and target in ("REMOVED", "RESTORED"):
                query += "&status=REMOVED"
                found = one((item for item in self.api.pages(f"{VOCAB}/admin/decks?{query}", admin)
                             if item.get("owner", {}).get("ownerId") == self.tokens[owner + "-id"]), title)
        if found and found["status"] == "DELETED":
            require(target == "DELETED", f"Unexpected trash state for {title}")
            return found
        if found:
            detail = self.detail(found, admin if system or found["status"] == "REMOVED" else token,
                                 admin=system or found["status"] == "REMOVED")
            require(detail["deck"]["description"] == FIXTURE, f"Fixture marker mismatch: {title}")
        else:
            detail = self.api.post(DECKS, token, {
                "title": title, "description": FIXTURE, "category": category, "cefrLevel": "B1", "system": system,
            })
        deck = detail["deck"]
        path = f"{DECKS}/{deck['deckId']}"
        if deck["status"] == "ACTIVE":
            present = {card["englishWord"].casefold() for card in detail["cards"]}
            missing = [card for card in cards if card["englishWord"].casefold() not in present]
            for card in missing:
                self.api.post(path + "/cards", token, card)
            if missing:
                deck = self.detail(deck, token)["deck"]
            if target in ("PUBLIC", "REMOVED", "RESTORED") and deck["visibility"] == "PRIVATE":
                deck = self.api.post(path + "/publish", token, ATTRIBUTION, deck["version"])["deck"]
            if target == "ARCHIVED":
                deck = self.api.post(path + "/archive", token, version=deck["version"])["deck"]
            if target == "DELETED":
                self.api.call("DELETE", path, token=token, version=deck["version"])
                deck = one(self.api.get(DECKS + "/mine?status=DELETED", token), title)
        if target in ("REMOVED", "RESTORED"):
            admin_path = f"{VOCAB}/admin/decks/{deck['deckId']}"
            if deck["status"] == "ACTIVE" and (target == "REMOVED" or "ADMIN_RESTORE" not in self.audit(deck)):
                deck = self.api.post(admin_path + "/remove", admin,
                                     {"reasonCode": "OTHER", "note": FIXTURE}, deck["version"])
            if target == "RESTORED" and deck["status"] == "REMOVED":
                deck = self.api.post(admin_path + "/restore", admin,
                                     {"restoreAs": "PUBLIC", "note": FIXTURE}, deck["version"])
            expected = {"ADMIN_REMOVE", "ADMIN_RESTORE"} if target == "RESTORED" else {"ADMIN_REMOVE"}
            require(expected <= self.audit(deck), f"Missing moderation audit: {title}")
        state = {"ARCHIVED": "ARCHIVED", "DELETED": "DELETED", "REMOVED": "REMOVED"}.get(target, "ACTIVE")
        require(deck and deck["status"] == state, f"Unexpected state for {title}")
        if target in ("PUBLIC", "RESTORED", "PRIVATE"):
            require(deck["visibility"] == ("PRIVATE" if target == "PRIVATE" else "PUBLIC"),
                    f"Unexpected visibility for {title}")
        return deck

    def vocabulary(self):
        fresh = self.tokens["fresh"]
        active = self.tokens["active"]
        seeds = [card_input(row) for row in rows("vocabulary-valid.csv")]
        decks = [self.ensure_deck("admin", title, "PUBLIC", [card_input(row) for row in rows(filename)], category)
                 for title, filename, category in (("Demo Meeting", "meeting.csv", "OFFICE"),
                                                   ("Demo HR", "hr.csv", "BUSINESS"))]
        fixtures = [self.ensure_deck(owner, title, target, seeds) for owner, title, target in LIFECYCLE]
        catalog = list(self.api.pages(DECKS + "?scope=PUBLIC", fresh))
        system = [one(catalog, title) for title in (*BASE_DECKS, "Demo Meeting", "Demo HR")]
        require(all(deck and deck["ownerType"] == "SYSTEM" and deck["totalCards"] >= 20 for deck in system),
                "Expected six public system decks with at least 20 cards each.")
        source = decks[0]
        title = "Demo Learner Copy"
        copy = one(self.api.get(DECKS + "/mine", active), title)
        if not copy:
            copy = self.api.post(f"{DECKS}/{source['deckId']}/copy", active, {"title": title})["deck"]
        require(copy["visibility"] == "PRIVATE" and copy["copiedFromDeckId"] == source["deckId"],
                "Unexpected private copy provenance.")
        saved_id = None
        for card in self.detail(source, active)["cards"][:3]:
            saved = self.api.post(VOCAB + "/saved-cards", active, {"cardId": card["cardId"]})
            saved_id = saved["savedDeckId"]
        saved = self.detail({"deckId": saved_id}, active)
        require(len(saved["cards"]) >= 3, "Missing saved cards.")
        self.study([copy, fixtures[-1], saved["deck"]])
        return {"public system decks": len(system), "system cards": sum(d["totalCards"] for d in system),
                "teacher public decks": sum(d["visibility"] == "PUBLIC" and d["status"] == "ACTIVE"
                                             for d in fixtures[:-1]),
                "teacher private decks": 1, "archived decks": 1, "trash decks": 1,
                "admin removed decks": 1, "admin restored decks": 1,
                "learner private decks": 2, "saved cards": len(saved["cards"])}

    def study(self, decks):
        token = self.tokens["active"]
        history = list(self.api.pages(VOCAB + "/reviews/history", token))
        reviewed = {item["cardId"] for item in history}
        for deck in decks:
            detail = self.detail(deck, token)
            for index, card in enumerate(detail["cards"][:12]):
                card_id = card["cardId"]
                if card_id in reviewed:
                    continue
                request_id = str(uuid5(NAMESPACE_URL, f"{FIXTURE}/review/{card_id}"))
                self.api.post(VOCAB + "/reviews", token, {
                    "cardId": card_id, "requestId": request_id,
                    "expectedVersion": card["version"] or 0, "rating": "AGAIN" if index < 2 else "GOOD",
                })

    def listening_upload(self, receipt, title, asset, teacher):
        upload = None
        if receipt.is_file():
            media_id = UUID(receipt.read_text(encoding="utf-8").strip())
            try:
                upload = self.api.get(f"{MEDIA}/{media_id}", teacher)
            except ApiError as error:
                if error.status not in (404, 410):
                    raise
        if upload and upload["status"] == "READY":
            return upload["mediaId"]
        clip = (ASSETS / asset).read_bytes()
        if not upload or upload["status"] != "RESERVED":
            upload = self.api.post(MEDIA + "/uploads", teacher, {
                "fileName": title.replace(" ", "-") + ".mp4", "contentType": "video/mp4",
                "sizeBytes": len(clip),
            })
            safe_write(receipt, upload["mediaId"] + "\n")
        media_id = upload["mediaId"]
        self.api.call("PUT", f"{MEDIA}/uploads/{media_id}/content", token=teacher,
                      binary=(clip, "application/octet-stream"))
        return media_id

    def listening(self, directory):
        teacher = self.tokens["teacher-a"]
        active = self.tokens["active"]
        owned = list(self.api.pages(LESSONS + "/mine?scope=CATALOG", teacher))
        fixtures = (
            ("Demo Listening Meeting", "Agenda. Minutes. Quorum.", "demo-listening-video.mp4"),
            ("Demo Listening HR", "Applicant. Orientation. Payroll.", "demo-listening-video.mp4"),
            ("Demo Listening Lookup", "Agenda. Applicant. Xenolith. Axolotl.", "demo-listening-video.mp4"),
            ("Demo Listening Audio", "Agenda. Applicant.", "demo-listening-audio.mp4"),
        )
        for title, transcript, asset in fixtures:
            lesson = one(owned, title)
            if lesson is None:
                receipt = directory / (title.lower().replace(" ", "-") + "-media.txt")
                media_id = self.listening_upload(receipt, title, asset, teacher)
                lesson = self.api.post(LESSONS, teacher, {
                    "scope": "CATALOG", "title": title, "description": FIXTURE, "topic": "OFFICE",
                    "level": "BEGINNER", "sourceType": "UPLOAD", "mediaId": media_id, "rightsConfirmed": True,
                })
            path = f"{LESSONS}/{lesson['id']}"
            lesson = self.api.get(path, teacher)
            require(lesson["description"] == FIXTURE, f"Fixture marker mismatch: {title}")
            if not lesson["transcript"]["available"]:
                self.api.call("PUT", path + "/transcript", {
                    "version": lesson["version"], "segments": [{"startMs": 0, "endMs": 1500, "text": transcript}],
                }, teacher)
                lesson = self.api.get(path, teacher)
            if not lesson["exercises"]["available"]:
                exercises = self.api.get(path + "/exercises", teacher)
                questions = [
                    {"position": pos, "prompt": f"Which word is in the transcript: item {pos}?",
                     "options": {"A": word.rstrip("."), "B": "Curtain", "C": "Sidewalk"},
                     "correctChoice": "A", "explanation": "Read the highlighted transcript segment.",
                     "startMs": 0, "endMs": 1500}
                    for pos, word in enumerate(transcript.split()[:2], 1)
                ]
                self.api.call("PUT", path + "/exercises",
                              {"version": exercises["version"], "questions": questions}, teacher)
                lesson = self.api.get(path, teacher)
            if lesson["status"] == "DRAFT":
                lesson = self.api.post(path + "/publish", teacher, {"version": lesson["version"]})
            public = self.api.get(path, active)
            require(public["status"] == "PUBLISHED" and public["transcript"]["available"]
                    and public["exercises"]["questionCount"] >= 2, f"Incomplete Listening fixture: {title}")
            if title == fixtures[0][0]:
                lesson_id = lesson["id"]
        transcript_hits = ("agenda", "minutes", "quorum", "applicant", "orientation", "payroll")
        missing_words = ("xenolith", "axolotl")
        for word in transcript_hits:
            self.api.get(f"{VOCAB}/lookup?word={word}", active)
        for word in missing_words:
            try:
                self.api.get(f"{VOCAB}/lookup?word={word}", active)
            except ApiError as error:
                if error.status == 404:
                    continue
                raise
            raise Rejected(f"Expected missing lookup word: {word}")
        history_path = f"{EXERCISES}/attempts?lessonId={lesson_id}"
        history = self.api.get(history_path, active)["items"]
        if not any(item["scorePercent"] >= 80 for item in history):
            attempt = self.api.post(f"{EXERCISES}/lessons/{lesson_id}/attempts", active)
            answers = [{"position": question["position"], "choice": "A"} for question in attempt["questions"]]
            graded = self.api.post(f"{EXERCISES}/attempts/{attempt['attemptId']}/submit", active,
                                   {"answers": answers})
            require(graded["scorePercent"] >= 80, "Demo Listening submission did not earn XP.")
            history = self.api.get(history_path, active)["items"]
        return {"demo Listening lessons with transcript and exercises": len(fixtures),
                "passing Listening submissions": sum(item["scorePercent"] >= 80 for item in history)}

    def quizzes(self):
        active = self.tokens["active"]
        teacher = self.tokens["teacher-b"]
        catalog = self.api.get(QUIZZES, active)
        media_fields = {1: "imageUrl", 2: "audioUrl"}
        samples = {}
        for part, field in media_fields.items():
            for quiz in catalog:
                if quiz["part"] == part and not quiz["premium"]:
                    detail = self.api.get(f"{QUIZZES}/{quiz['id']}", active)
                    if any(question.get(field) for question in detail["questions"]):
                        samples[part] = quiz
                        break
            if part in samples:
                continue
            title = f"Demo TOEIC Part {part}"
            files = ({"audioUrl": ("demo-part1-audio.wav", "audio/wav"),
                      "imageUrl": ("demo-part1-photo.png", "image/png")} if part == 1
                     else {"audioUrl": ("demo-part1-audio.wav", "audio/wav")})
            question = {"prompt": "Select the best response.", "a": "At nine.", "b": "The red folder.",
                        "c": "Next to reception.", "answer": "A", "explanation": "The question asks when."}
            if part == 1:
                question.update(d="By email.", prompt="Select the description of the picture.")
            for field, (filename, content_type) in files.items():
                upload = self.api.call("POST", "/ms/v1/contents/media/upload", token=teacher,
                                       binary=multipart(filename, content_type, (ASSETS / filename).read_bytes()))
                question[field] = upload["url"]
            quiz = self.api.post(QUIZZES, teacher, {
                "title": title, "part": part, "premium": False, "questions": [question],
            })
            samples[part] = quiz
        selected = samples[1]
        attempts = [item for item in self.api.get(ATTEMPTS, active) if item["quizId"] == selected["id"]]
        result = next((item for item in attempts if item["correct"] is not None), None)
        if result is None:
            attempt = next(iter(attempts), None) or self.api.post(ATTEMPTS, active, {"quizId": selected["id"]})
            path = f"{ATTEMPTS}/{attempt['id']}"
            attempt = self.api.get(path, active)
            for question in attempt["questions"]:
                choice = ("B" if selected["title"] == "demo-quiz-part1-media" and question["position"] == 2
                          else "A")
                self.api.call("PUT", f"{path}/answers/{question['id']}", {"choice": choice}, active)
            result = self.api.post(path + "/submit", active)
        require(result["correct"] is not None and result["total"] > 0, "Missing graded quiz result.")
        return {"quiz parts with required media": len(samples), "graded quiz questions": result["total"],
                "correct quiz answers": result["correct"]}

    def progress(self):
        token = self.tokens["active"]
        for _ in range(15):
            profile = self.api.get(GAME, token)
            if profile["level"] >= 2 and profile["currentStreak"] > 0 and profile["badges"]:
                break
            time.sleep(2)
        else:
            raise Rejected("Gamification events did not produce level 2, a streak and a badge.")
        fresh = self.api.get(GAME, self.tokens["fresh"])
        vocab = self.api.get(VOCAB + "/progress/me", token)
        return {"fresh XP": fresh["totalXp"], "active XP": profile["totalXp"],
                "active level": profile["level"], "active streak": profile["currentStreak"],
                "active badges": len(profile["badges"]), "active reviews": vocab["totalReviews"],
                "active cards due now": vocab["dueNowCards"]}

    def import_preview(self, receipt):
        teacher = self.tokens["teacher-a"]
        job = None
        preview = False
        previous_id = None
        fixture_id = str(uuid5(NAMESPACE_URL, FIXTURE))
        if receipt.is_file():
            stored = json.loads(receipt.read_text(encoding="utf-8"))
            require(stored.get("fixture") == fixture_id, "Unexpected import receipt.")
            previous_id = UUID(stored["importId"])
            try:
                job = self.api.get(f"{IMPORTS}/{previous_id}", teacher)
                if job["state"] == "COMMITTED":
                    return {"exam package previews ready": 0, "exam packages already committed": 1}
                expires_at = job.get("expiresAt")
                if job["state"] == "VALIDATED" and (
                    not expires_at or datetime.fromisoformat(expires_at.replace("Z", "+00:00"))
                    > datetime.now(timezone.utc)
                ):
                    self.api.get(f"{IMPORTS}/{job['importId']}/preview", teacher)
                    preview = True
            except ApiError as error:
                if error.status not in (404, 410):
                    raise
        if not preview:
            package = ASSETS / "valid_demo_package_v5.zip"
            job = self.api.call("POST", IMPORTS, token=teacher,
                                binary=multipart(package.name, "application/zip", exam_package(package, previous_id)))
            safe_write(receipt, json.dumps({
                "fixture": fixture_id, "importId": job["importId"],
            }) + "\n")
            require(job["state"] == "VALIDATED", f"Demo import returned state {job['state']}.")
            self.api.get(f"{IMPORTS}/{job['importId']}/preview", teacher)
        print(f"Teacher A exam package preview: {GATEWAY}/teacher/quizzes/import/{job['importId']}")
        return {"exam package previews ready": 1, "exam packages already committed": 0}


def run(dry_run=False, account_sheet=None):
    if dry_run:
        print(f"Plan for {GATEWAY}: five accounts, vocabulary lifecycle, Listening and quiz results.")
        print("Dry run makes no API calls and writes no files.")
        return
    directory = private_directory()
    with locked(directory):
        accounts = ensure_accounts(Api(), directory / "accounts.json")
        sheet_directory = DEMO_DIRECTORY if DEMO_DIRECTORY.is_dir() else directory
        write_account_sheet(account_sheet or sheet_directory / "DEMO-ACCOUNTS-LOCAL.md", accounts)
        tokens = {name: token for name, (_, token) in accounts.items()}
        tokens.update({name + "-id": account["userId"] for name, (account, _) in accounts.items()})
        seed = Seed(Api(), tokens)
        counts = seed.vocabulary()
        counts.update(seed.listening(directory))
        counts.update(seed.quizzes())
        counts.update(seed.progress())
        counts.update(seed.import_preview(directory / "vg-demo-import.json"))
    print("Account                                  Role")
    for account, _ in accounts.values():
        print(f"{account['email']:40} {account['role']}")
    print("\nFixture                                  Count")
    for name, count in counts.items():
        print(f"{name:40} {count}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--dry-run", action="store_true")
    parser.add_argument("--account-sheet", type=Path)
    options = parser.parse_args()
    try:
        run(options.dry_run, options.account_sheet)
    except (Rejected, OSError, KeyError, ValueError) as error:
        print(str(error) if isinstance(error, Rejected) else f"Demo seed failed: {type(error).__name__}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
