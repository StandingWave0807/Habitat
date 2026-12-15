from pathlib import Path
from tempfile import TemporaryDirectory
from unittest import TestCase, main
from unittest.mock import patch

from app import show_photo
from images import loader
from storage import DiskStore


class CacheTests(TestCase):
    def test_repeated_image(self):
        with TemporaryDirectory() as directory:
            photos = []
            with patch.object(loader, "cache", DiskStore(Path(directory))):
                with patch.object(loader, "download", return_value=b"image") as fetch:
                    show_photo("sunrise", photos.append)
                    show_photo("sunrise", photos.append)
                    self.assertEqual(photos, [b"image", b"image"])
                    fetch.assert_called_once_with("sunrise")

    def test_two_addresses_and_reopen(self):
        with TemporaryDirectory() as directory:
            with patch.object(loader, "cache", DiskStore(Path(directory))):
                with patch.object(loader, "download", side_effect=[b"A", b"B"]) as fetch:
                    self.assertEqual(loader.load_image("a"), b"A")
                    self.assertEqual(loader.load_image("b"), b"B")
                    loader.cache = DiskStore(Path(directory))
                    self.assertEqual(loader.load_image("a"), b"A")
                    self.assertEqual(fetch.call_count, 2)

    def test_refresh_replaces_cached_image(self):
        with TemporaryDirectory() as directory:
            store = DiskStore(Path(directory))
            store.put("sunrise", b"old")
            photos = []
            with patch.object(loader, "cache", store):
                with patch.object(loader, "download", return_value=b"new") as fetch:
                    show_photo("sunrise", photos.append, force_refresh=True)
                    show_photo("sunrise", photos.append)
                    fetch.assert_called_once_with("sunrise")
            self.assertEqual(photos, [b"new", b"new"])
            self.assertEqual(store.get("sunrise"), b"new")

    def test_failed_refresh_preserves_cached_image(self):
        with TemporaryDirectory() as directory:
            store = DiskStore(Path(directory))
            store.put("sunrise", b"old")
            photos = []
            error = OSError("offline")
            with patch.object(loader, "cache", store):
                with patch.object(loader, "download", side_effect=error) as fetch:
                    with self.assertRaises(OSError) as raised:
                        show_photo("sunrise", photos.append, force_refresh=True)
                    self.assertIs(raised.exception, error)
                    self.assertEqual(photos, [])
                    show_photo("sunrise", photos.append)
                    fetch.assert_called_once_with("sunrise")
            self.assertEqual(photos, [b"old"])


if __name__ == "__main__":
    main()
