from collections.abc import Callable

from images.loader import load_image


def show_photo(url: str, display: Callable, force_refresh: bool = False):
    """将选中的图片显示在相册，可选强制刷新。"""
    image = load_image(url, force_refresh=force_refresh)
    display(image)
