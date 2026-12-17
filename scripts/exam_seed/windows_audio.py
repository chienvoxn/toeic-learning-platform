"""Offline Windows System.Speech and WinRT MP3 encoding."""

import json
import math
import subprocess
import sys
import tempfile
import wave
from array import array
from pathlib import Path

from seed_exams import sha256

WORKER = Path(__file__).with_suffix(".ps1")
MPEG1_BITRATES = (0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 0)
MPEG2_BITRATES = (0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160, 0)


class AudioBuilder:
    def __enter__(self):
        self.process = subprocess.Popen(
            ["powershell.exe", "-NoProfile", "-NonInteractive", "-File", str(WORKER)],
            stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True, encoding="utf-8",
        )
        try:
            info = self.request("info")
            self.tool = (
                f"Windows {info['windowsBuild']} System.Speech (Microsoft David Desktop / "
                "Microsoft Zira Desktop) + WinRT MediaTranscoder"
            )
            self.encoder_id = sha256(WORKER.read_bytes() + Path(__file__).read_bytes())
            return self
        except Exception:
            self.__exit__(None, None, None)
            raise

    def __exit__(self, *_):
        self.process.stdin.close()
        try:
            self.process.wait(timeout=10)
        except subprocess.TimeoutExpired:
            self.process.kill()
            self.process.wait()
        finally:
            self.process.stdout.close()

    def request(self, action, **payload):
        line = json.dumps(dict(action=action, **payload))
        self.process.stdin.write(line + "\n")
        self.process.stdin.flush()
        response = self.process.stdout.readline()
        if not response:
            raise ValueError(f"Windows audio worker exited during {action}")
        result = json.loads(response)
        if "error" in result:
            raise ValueError(f"Windows audio {action} failed: {result['error']}")
        return result

    def render(self, segments, output):
        turns = [dict(speaker=speaker, text=text, pause=pause) for speaker, text, pause in segments]
        with tempfile.TemporaryDirectory(prefix="exam-tts-") as temp:
            raw = Path(temp) / "speech.wav"
            normalized = Path(temp) / "normalized.wav"
            self.request("synthesize", wav=str(raw), segments=turns)
            signal = normalize(raw, normalized)
            self.request("encode", wav=str(normalized), mp3=str(output))
        encoded = probe(output)
        pcm_seconds = signal.pop("pcmSeconds")
        if abs(pcm_seconds - encoded["durationSec"]) > 0.15:
            raise ValueError(f"MP3 duration does not match synthesized WAV: {output.name}")
        return {**encoded, **signal}


def normalize(raw, output):
    with wave.open(str(raw), "rb") as source:
        params = source.getparams()
        if (params.nchannels, params.sampwidth, params.comptype) != (1, 2, "NONE"):
            raise ValueError("System.Speech returned an unexpected PCM format")
        samples = array("h", source.readframes(params.nframes))
    if sys.byteorder != "little":
        samples.byteswap()
    peak = max(map(abs, samples), default=0)
    if peak < 128:
        raise ValueError("System.Speech returned an empty or near-silent clip")
    rms = math.sqrt(sum(sample * sample for sample in samples) / len(samples))
    gain = min(32768 * 10 ** (-20 / 20) / rms, 32768 * 10 ** (-2 / 20) / peak)
    normalized = array("h", (round(sample * gain) for sample in samples))
    if sys.byteorder != "little":
        normalized.byteswap()
    with wave.open(str(output), "wb") as destination:
        destination.setparams(params)
        destination.writeframes(normalized.tobytes())
    return {
        "pcmSeconds": len(samples) / params.framerate,
        "pcmRmsDbfs": round(20 * math.log10(rms * gain / 32768), 2),
        "pcmPeakDbfs": round(20 * math.log10(peak * gain / 32768), 2),
    }


def probe(path):
    """Check every MPEG Layer III frame, including rate, channels and total duration."""
    data = path.read_bytes()
    position = 0
    if data.startswith(b"ID3"):
        size = data[6:10]
        if len(size) != 4 or any(byte >= 128 for byte in size):
            raise ValueError(f"Invalid ID3 header: {path.name}")
        position = 10 + sum(byte << (7 * (3 - index)) for index, byte in enumerate(size))
        if data[3] == 4 and data[5] & 16:
            position += 10
    end = len(data)
    if len(data) >= 128 and data[-128:-125] == b"TAG":
        end -= 128
    duration = 0.0
    rates = set()
    sampling = set()
    channels = set()
    while position + 4 <= end:
        header = int.from_bytes(data[position:position + 4], "big")
        version = (header >> 19) & 3
        layer = (header >> 17) & 3
        sample_index = (header >> 10) & 3
        if header >> 21 != 0x7FF or version == 1 or layer != 1 or sample_index == 3:
            raise ValueError(f"Invalid MP3 frame at byte {position}: {path.name}")
        bitrate_index = (header >> 12) & 15
        sample_rate = (44100, 48000, 32000)[sample_index] // {3: 1, 2: 2, 0: 4}[version]
        bitrate = (MPEG1_BITRATES if version == 3 else MPEG2_BITRATES)[bitrate_index]
        channel_mode = (header >> 6) & 3
        channel_count = 1 if channel_mode == 3 else 2
        if channel_count != 1 or not 64 <= bitrate <= 96:
            raise ValueError(f"MP3 must be mono at 64–96 kbps: {path.name}")
        rates.add(bitrate)
        sampling.add(sample_rate)
        channels.add(channel_count)
        position += (144000 if version == 3 else 72000) * bitrate // sample_rate + ((header >> 9) & 1)
        duration += (1152 if version == 3 else 576) / sample_rate
    if position != end or not 4 <= duration <= 180 or len(sampling) != 1:
        raise ValueError(f"Unexpected MP3 frame length, duration or sample rate: {path.name}")
    return {"durationSec": round(duration, 3), "bitrateKbps": sorted(rates),
            "sampleRateHz": sampling.pop(), "channels": channels.pop()}
