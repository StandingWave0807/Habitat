from pathlib import Path

from storage import DiskStore
from .network import download

CACHE_DIR = Path(".cache/images")
cache = DiskStore(CACHE_DIR)


def load_image(url: str, force_refresh: bool = False) -> bytes:
    """默认优先读取缓存，强制刷新时下载成功才覆盖旧图。"""
    if not force_refresh:
        cached = cache.get(url)
        if cached is not None:
            return cached

    data = download(url)
    cache.put(url, data)
    return data
