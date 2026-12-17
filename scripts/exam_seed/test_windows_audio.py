"""Unit checks for platform-independent audio validation."""

import tempfile
import unittest
import wave
from pathlib import Path

from windows_audio import normalize, probe


class AudioTests(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.path = Path(directory.name)

    def test_probe_accepts_mono_and_rejects_stereo_or_truncated_streams(self):
        # MPEG-1 Layer III, 80 kbps, 44.1 kHz. Synthetic frame payload for structural checks.
        header = bytes.fromhex("fffb60c0")
        frame = header + bytes(261 - len(header))
        clip = self.path / "test.mp3"
        clip.write_bytes(frame * 200)
        self.assertEqual(probe(clip), dict(durationSec=5.224, bitrateKbps=[80],
                                           sampleRateHz=44100, channels=1))
        for mode in ("fffb6000", "fffb6040", "fffb6080"):
            with self.subTest(channel_header=mode):
                clip.write_bytes((bytes.fromhex(mode) + frame[4:]) * 200)
                with self.assertRaisesRegex(ValueError, "must be mono"):
                    probe(clip)
        clip.write_bytes((frame * 200)[:-1])
        with self.assertRaisesRegex(ValueError, "frame length"):
            probe(clip)

    def test_normalize_tones_and_rejects_silence(self):
        raw = self.path / "raw.wav"
        output = self.path / "normalized.wav"

        def write_samples(sample):
            with wave.open(str(raw), "wb") as stream:
                stream.setparams((1, 2, 22050, 0, "NONE", "not compressed"))
                stream.writeframes(sample * 22050)

        write_samples(b"\x00\x04")
        result = normalize(raw, output)
        self.assertEqual(result["pcmSeconds"], 1)
        self.assertEqual(result["pcmRmsDbfs"], -20)
        with wave.open(str(output), "rb") as stream:
            self.assertEqual(stream.getnframes(), 22050)
        write_samples(b"\x00\x00")
        with self.assertRaisesRegex(ValueError, "near-silent"):
            normalize(raw, output)


if __name__ == "__main__":
    unittest.main()
