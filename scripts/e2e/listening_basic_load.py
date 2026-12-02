"""Measure basic Listening media load on the isolated toeic-e2e stack."""

import concurrent.futures
import http.client
import json
import secrets
import subprocess
import sys
import tempfile
import threading
import time
from collections import Counter
from pathlib import Path
from uuid import UUID

from compose import GATEWAY, ROOT

sys.path.insert(0, str(ROOT / "tests"))
import listening_runtime_smoke as smoke


MIB = 2**20
CHUNK = bytes(range(256)) * (MIB // 256)
SAFE_FLAGS = {"listening": "true", "youtube": "false", "youtubeKeyPresent": False}


def wrapper(*args):
    return subprocess.check_output(
        [sys.executable, str(Path(__file__).with_name("compose.py")), *map(str, args)],
        cwd=ROOT, text=True,
    ).strip()


def database_usage(user_id):
    row = wrapper("smoke-sql", "content-db",
                  f"SELECT video_count, used_bytes FROM listening_user_usage WHERE user_id='{user_id}'")
    return tuple(map(int, row.split("|"))) if row else (0, 0)


def create_fixture(size, path):
    prefix = smoke.mp4(36)
    header = prefix[:28] + (size - 28).to_bytes(4, "big") + b"mdat"
    with path.open("wb") as output:
        output.write(header)
        remaining = size - len(header)
        while remaining:
            block = CHUNK[:min(remaining, MIB)]
            output.write(block)
            remaining -= len(block)


def measure_stream(media, fixture, size, start, end, send_gate=None, read_gate=None):
    name, value = media.cookie
    headers = {"Cookie": f"{name}={value}", "Connection": "close"}
    if end is not None:
        headers["Range"] = f"bytes={start}-{end}"
    expected_bytes = size if end is None else end - start + 1
    connection = http.client.HTTPConnection(GATEWAY.removeprefix("http://"), timeout=45)
    began = finished = None
    status = None
    count = 0
    errors = []
    try:
        if send_gate:
            send_gate.wait()
        connection.request("GET", media.media_path() + "stream", headers=headers)
        response = connection.getresponse()
        status = response.status
        if status in (200, 206):
            began = time.monotonic()
        if read_gate:
            # Keep successful response bodies unread until every client has headers.
            read_gate.wait()
        if status == 429:
            response.read()
        else:
            expected_status = 200 if end is None else 206
            smoke.require(status == expected_status, f"HTTP {status}, expected {expected_status}")
            smoke.require(response.getheader("Content-Length") == str(expected_bytes), "Content-Length mismatch")
            if end is not None:
                smoke.require(response.getheader("Content-Range") == f"bytes {start}-{end}/{size}",
                              "Content-Range mismatch")
            with fixture.open("rb") as expected:
                expected.seek(start)
                while block := response.read(MIB):
                    count += len(block)
                    smoke.require(block == expected.read(len(block)), "Stream bytes mismatch")
            smoke.require(count == expected_bytes, "Stream byte count mismatch")
    except (OSError, http.client.HTTPException, threading.BrokenBarrierError, smoke.CheckFailed) as error:
        errors.append(str(error) if isinstance(error, smoke.CheckFailed) else type(error).__name__)
        if read_gate:
            read_gate.abort()
    finally:
        finished = time.monotonic()
        connection.close()
    return status, count, began, finished, errors


def parallel_streams(media, fixture, size, workers):
    send_gate = threading.Barrier(workers, timeout=45)
    read_gate = threading.Barrier(workers, timeout=45)
    with concurrent.futures.ThreadPoolExecutor(max_workers=workers) as pool:
        jobs = [
            pool.submit(measure_stream, media, fixture, size, 0,
                        None if index == 0 else min(size, 16 * MIB) - 1, send_gate, read_gate)
            for index in range(workers)
        ]
        results = [job.result() for job in jobs]
    counts = Counter(result[0] for result in results)
    events = sorted(event for _, _, start, end, _ in results if start is not None
                    for event in ((start, 1), (end, -1)))
    active = peak = 0
    for _, delta in events:
        active += delta
        peak = max(peak, active)
    errors = sum((result[4] for result in results), [])
    print(f"Playback {workers}: 200={counts[200]} 206={counts[206]} 429={counts[429]} "
          f"overlap={peak} bytes={sum(result[1] for result in results)} "
          f"errors={len(errors)} {errors}", flush=True)
    return not errors and counts[200] + counts[206] == min(workers, 8) and counts[429] == max(0, workers - 8)


def parallel_quota(media, user_id, ids):
    quota = media.authorized("GET", f"{smoke.LISTENING}/quota").expect(200).data()
    before = database_usage(user_id)
    slots = quota["limits"]["maxVideos"] - before[0]
    smoke.require(0 < slots <= 20, "Unexpected quota fixture capacity")
    gate = threading.Barrier(slots + 1, timeout=15)

    def reserve():
        gate.wait()
        response = media.reserve(MIB)
        if response.status == 201:
            ids.append(str(UUID(response.data()["mediaId"])))
        return response.status, response.data().get("code") if response.status != 201 else None

    with concurrent.futures.ThreadPoolExecutor(max_workers=slots + 1) as pool:
        results = list(pool.map(lambda _: reserve(), range(slots + 1)))
    counts = Counter(results)
    after = database_usage(user_id)
    print(f"Quota concurrent: before={before} after={after} responses={dict(counts)}", flush=True)
    return counts[(201, None)] == slots and counts[(409, "QUOTA_EXCEEDED")] == 1 and (
        after == (before[0] + slots, before[1] + slots * MIB)
    )


def run():
    wrapper("--dry-run", "config")
    smoke.require(json.loads(wrapper("content-flags")) == SAFE_FLAGS, "Content flags are unsafe")
    smoke.local_stack = object()  # Reuse smoke HTTP helpers with the fixed local gateway.
    session = smoke.request("POST", smoke.IDENTITY + "/register", payload={
        "email": f"e2e-load-{secrets.token_hex(12)}@example.test",
        "password": secrets.token_hex(24),
        "displayName": "E2E Listening load",
    }).expect(200, 201).data()
    user_id = UUID(session["user"]["userId"])
    media = smoke.ListeningSmoke()
    media.token = session["accessToken"]
    quota = media.authorized("GET", f"{smoke.LISTENING}/quota").expect(200).data()
    size = quota["limits"]["maxFileBytes"]
    before = database_usage(user_id)
    print(f"Upload: role={session['user']['role']} tier={quota['tier']} maxFileBytes={size} DB before={before}")
    print(wrapper("media-space", 0, size), flush=True)
    ids = []
    try:
        with tempfile.TemporaryDirectory() as directory:
            fixture = Path(directory) / "fixture.mp4"
            create_fixture(size, fixture)
            media.media_id = media.reserved_id(size)
            ids.append(media.media_id)
            with fixture.open("rb") as source:
                data = media.authorized(
                    "PUT", f"{smoke.UPLOADS}/{media.media_id}/content", body=source, timeout=120,
                    headers={"Content-Type": "application/octet-stream", "Content-Length": str(size)},
                ).expect(200).data()
            after = database_usage(user_id)
            print(f"Upload result: status={data['status']} bytes={data['sizeBytes']} DB after={after}", flush=True)
            smoke.require(data["status"] == "READY" and data["sizeBytes"] == size
                          and after == (before[0] + 1, before[1] + size), "Upload or database quota mismatch")
            media.r08()
            for start, end in ((0, 4095), (4096, 8191), (8192, 12287)):
                status, count, _, _, errors = measure_stream(media, fixture, size, start, end)
                print(f"Sequential Range: {start}-{end}/{size} status={status} bytes={count} errors={errors}")
                smoke.require(not errors and status == 206, "Sequential Range mismatch")
            within = parallel_streams(media, fixture, size, 8)
            excess = parallel_streams(media, fixture, size, 20)
            quota_ok = parallel_quota(media, user_id, ids)
            return within and excess and quota_ok
    finally:
        failures = 0
        for media_id in reversed(ids):
            try:
                media.authorized("DELETE", f"{smoke.LISTENING}/media/{media_id}").expect(204)
            except smoke.CheckFailed:
                failures += 1
        restored = database_usage(user_id)
        print(f"DELETE cleanup: fixtures={len(ids)} failures={failures} DB after={restored}", flush=True)
        smoke.require(not failures and restored == before, "DELETE cleanup did not restore quota")


if __name__ == "__main__":
    try:
        sys.exit(0 if run() else 1)
    except smoke.CheckFailed as error:
        sys.exit(str(error))
