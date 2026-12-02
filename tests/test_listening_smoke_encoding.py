import io
import os
import subprocess
import sys
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SMOKE_PATH = ROOT / "tests" / "listening_runtime_smoke.py"


class ListeningSmokeEncodingTest(unittest.TestCase):
    def test_cp1258_stdout_does_not_crash_with_vietnamese_marker(self):
        env = os.environ.copy()
        env["PYTHONIOENCODING"] = "cp1258"
        env.pop("PYTHONUTF8", None)

        code = (
            "import sys; "
            f"sys.path.insert(0, {str(ROOT / 'tests')!r}); "
            "import listening_runtime_smoke; "
            "print('PASS R01: Ki\\u1ec3m tra t\\u1ea3i \\u0111\\u1ec1 Listening (\\u1ea3)'); "
            "print('ERR: L\\u1ed7i m\\u00f4 ph\\u1ecfng (\\u1ea3)', file=sys.stderr)"
        )
        proc = subprocess.run(
            [sys.executable, "-B", "-c", code],
            env=env,
            capture_output=True,
        )
        self.assertEqual(
            proc.returncode,
            0,
            msg=f"Expected exit 0, got {proc.returncode}. stderr={proc.stderr!r}",
        )

    def test_ensure_utf8_stdio_safe_without_reconfigure(self):
        sys.path.insert(0, str(ROOT / "tests"))
        import listening_runtime_smoke

        class DummyStream:
            pass

        orig_out, orig_err = sys.stdout, sys.stderr
        try:
            sys.stdout = DummyStream()
            sys.stderr = io.StringIO()
            listening_runtime_smoke.ensure_utf8_stdio()
        finally:
            sys.stdout, sys.stderr = orig_out, orig_err


if __name__ == "__main__":
    unittest.main()
