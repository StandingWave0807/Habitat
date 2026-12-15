from urllib.request import urlopen

TIMEOUT = 10


def download(url: str) -> bytes:
    """获取远端图片的原始字节。"""
    with urlopen(url, timeout=TIMEOUT) as response:
        return response.read()
