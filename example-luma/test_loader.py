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

    def test_empty_bytes_are_a_cache_hit(self):
        with TemporaryDirectory() as directory:
            store = DiskStore(Path(directory))
            store.put("empty", b"")
            with patch.object(loader, "cache", store), patch.object(loader, "download", return_value=b"remote") as fetch:
                self.assertEqual(loader.load_image("empty"), b"")
                fetch.assert_not_called()

    def test_write_failure_after_partial_replacement(self):
        # Inject a failure after a partial write. This tests the loader, not OS failure semantics.
        with TemporaryDirectory() as directory:
            store = DiskStore(Path(directory))
            store.put("sunrise", b"old")
            error = OSError("injected write failure")
            photos = []

            def partial_write(url, data):
                store._path(url).write_bytes(data[:1])
                raise error

            with patch.object(loader, "cache", store), patch.object(loader, "download", return_value=b"new"):
                with patch.object(store, "put", side_effect=partial_write):
                    with self.assertRaises(OSError) as raised:
                        show_photo("sunrise", photos.append, force_refresh=True)
                self.assertIs(raised.exception, error)
                self.assertEqual(photos, [])
                self.assertEqual(loader.load_image("sunrise"), b"n")


if __name__ == "__main__":
    main()
