from __future__ import annotations

import io
import shutil
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path
from unittest.mock import patch

import film_version


class FilmVersionTest(unittest.TestCase):
    """Replaces only the answer of Maven Central."""

    def setUp(self) -> None:
        self.checkout = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, self.checkout)

    def send(self, used: str, central: str) -> tuple[int, str]:
        (self.checkout / "gradle.properties").write_text(used, encoding="utf-8")
        errors = io.StringIO()
        with patch("urllib.request.urlopen", return_value=io.BytesIO(central.encode())), \
                redirect_stderr(errors), redirect_stdout(io.StringIO()):
            return film_version.main([str(self.checkout)]), errors.getvalue()

    def test_only_the_newest_version_may_be_sent(self) -> None:
        pin = "mod_id=sample\nminecraftmodconventions_version=3.9.0\n"
        self.assertEqual(self.send(pin, "<release>3.9.0</release>"), (0, ""))
        self.assertEqual(self.send(pin, "<release>3.8.7</release>"), (0, ""), "a version that is not published yet")
        code, errors = self.send(pin, "<release>3.10.0</release>")
        self.assertEqual(code, 1)
        self.assertIn("3.9.0, and 3.10.0 is out", errors)

    def test_an_unreadable_version_may_not_be_sent(self) -> None:
        self.assertEqual(self.send("mod_id=sample\n", "<release>3.9.0</release>")[0], 1)
        self.assertEqual(self.send("minecraftmodconventions_version=3.9.0\n", "<metadata/>")[0], 1)


if __name__ == "__main__":
    unittest.main()
