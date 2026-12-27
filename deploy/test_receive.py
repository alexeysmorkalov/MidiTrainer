import hashlib
import io
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

import receive


class DeployTest(unittest.TestCase):
    def setUp(self):
        work = tempfile.TemporaryDirectory()
        self.addCleanup(work.cleanup)
        self.release = Path(work.name)
        directory = patch.object(receive, "RELEASES", self.release)
        directory.start()
        self.addCleanup(directory.stop)
        self.current = self.release / "current"
        self.current.write_bytes(b"old")
        self.payload = b"\x7fELFexample"
        self.command = "deploy " + "a" * 40 + " " + hashlib.sha256(self.payload).hexdigest()

    def test_bad_input_never_replaces_current(self):
        for command, data in [("id", self.payload), (self.command, b"wrong"),
                              (self.command + " ; id", self.payload)]:
            with self.assertRaises(ValueError):
                receive.receive(command, io.BytesIO(data))
        self.assertEqual(self.current.read_bytes(), b"old")
        self.assertFalse((self.release / ".incoming").exists())

    @patch("receive.restart")
    def test_success(self, restart):
        receive.receive(self.command, io.BytesIO(self.payload))
        restart.assert_called_once_with("a" * 40)
        self.assertEqual(self.current.read_bytes(), self.payload)
        self.assertEqual((self.release / "previous").read_bytes(), b"old")

    @patch("receive.subprocess.run")
    @patch("receive.restart", side_effect=RuntimeError("unhealthy"))
    def test_rollback(self, restart, run):
        with self.assertRaises(RuntimeError):
            receive.receive(self.command, io.BytesIO(self.payload))
        self.assertEqual(self.current.read_bytes(), b"old")
        self.assertIn("midi-trainer.service", run.call_args.args[0])
