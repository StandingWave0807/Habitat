from hashlib import sha256
from pathlib import Path


class DiskStore:
    def __init__(self, root: Path):
        self.root = root

    def _path(self, url: str) -> Path:
        key = sha256(url.encode()).hexdigest()
        return self.root / key

    def get(self, url: str) -> bytes | None:
        path = self._path(url)
        return path.read_bytes() if path.is_file() else None

    def put(self, url: str, data: bytes) -> None:
        self.root.mkdir(parents=True, exist_ok=True)
        self._path(url).write_bytes(data)
