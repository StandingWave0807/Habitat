"""Exercise local note recovery with synthetic current and historical files."""
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from zipfile import ZipFile

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "scripts"))
import recover_guides as recovery


class RecoveryTest(unittest.TestCase):
    def setUp(self):
        scratch = tempfile.TemporaryDirectory(prefix="habitat-recovery-")
        self.addCleanup(scratch.cleanup)
        self.root = Path(scratch.name).resolve()
        self.folder = self.root / ".habitat"
        self.folder.mkdir()
        self.code = "def read(key):\n    item = cached(key)\n    return item"
        self.name = "src/read.py"
        self.anchor = dict(path=self.name, first=1, last=3, digest=recovery.digest(self.code))
        self.book = dict(format="habitat.notes", version=1, notes=[
            dict(anchor=self.anchor, text="Read a cached item.", logic=[]),
        ])
        self.file = self.folder / "project.hab"
        self.file.write_text(json.dumps(self.book) + "\n", encoding="utf8")
        self.hint = self.folder / "recovery.local.json"
        self.history = self.root / "snapshot.zip"

    def test_optional_write_uses_verified_source_and_preserves_existing_files(self):
        with ZipFile(self.history, "w") as archive:
            archive.writestr("old/" + self.name, "\ufeff# header\r\n" + self.code.replace("\n", "\r\n"))
        original = self.file.read_bytes()
        command = [sys.executable, "-I", "-B", recovery.__file__, "--project", str(self.root), str(self.history)]
        subprocess.run(command, check=True, capture_output=True)
        self.assertFalse(self.hint.exists())
        subprocess.run(command + ["--write"], check=True, capture_output=True)
        data = self.hint.read_bytes()
        hints = json.loads(data)["items"]
        expected = recovery.digest(self.name + "\n" + self.anchor["digest"])
        self.assertEqual(list(hints), [expected])
        self.assertEqual(len(hints[expected]["pins"]), 3)
        for identifier in [b"src/", b"cached", b"item", b"key", b"read"]:
            self.assertNotIn(identifier, data.replace(b'"items"', b'""'))
        self.assertFalse((self.root / "old").exists())
        self.assertNotEqual(subprocess.run(command + ["--write"], capture_output=True).returncode, 0)
        self.assertEqual(self.hint.read_bytes(), data)
        self.assertEqual(self.file.read_bytes(), original)

    def test_repeated_changed_and_ineligible_sources_supply_no_hints(self):
        old = self.root / "old"
        (old / "src").mkdir(parents=True)
        for text in [self.code + "\n" + self.code, self.code.replace("cached", "fetch")]:
            (old / self.name).write_text(text, encoding="utf8")
            self.assertEqual(recovery.build(self.book, [old])["items"], {})
        for name in ["../read.py", "build/read.py", ".private/a.py", "src/secret.py", "src/key.bin", "D:/read.py"]:
            self.assertFalse(recovery.allowed(name))
        with ZipFile(self.history, "w") as archive:
            archive.writestr("../" + self.name, self.code)
        self.assertEqual(recovery.build(self.book, [self.history])["items"], {})


if __name__ == "__main__":
    unittest.main()
