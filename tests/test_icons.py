"""
Icon and manifest tests.

Every icon the browser is told about must actually exist (HTTP 200) and any `sizes` value must
match the real pixel dimensions of the file, so the browser is never told a 192x192 icon is
available when the file is a different picture or missing entirely.

Reads are made through the Flask test client (real static routing), and image dimensions are
parsed from the file headers so the tests do not depend on Pillow.

ATTENDANCE_DATA_DIR is redirected to a temporary folder before flask_app is imported.
"""
import json
import os
import re
import struct
import sys
import tempfile

_tmp = tempfile.mkdtemp(prefix="attendance_icons_test_")
os.environ["ATTENDANCE_DATA_DIR"] = _tmp

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

import pytest  # noqa: E402

import auth  # noqa: E402
import flask_app  # noqa: E402
import store  # noqa: E402

app = flask_app.app

PROJECT_ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
STATIC = os.path.join(PROJECT_ROOT, "static")

ADMIN_USER, ADMIN_PW = "icons_admin", "iconspass12345"

_STATIC_PREFIX = "/static/"

_JPEG_SOF = {0xC0, 0xC1, 0xC2, 0xC3, 0xC5, 0xC6, 0xC7, 0xC9, 0xCA, 0xCB, 0xCD, 0xCE, 0xCF}


def _image_info(path):
    """Return (width, height, mime type) read from the file header."""
    with open(path, "rb") as fh:
        data = fh.read()

    if data.startswith(b"\x89PNG\r\n\x1a\n"):
        width, height = struct.unpack(">II", data[16:24])
        return width, height, "image/png"

    if data.startswith(b"\xff\xd8"):
        i = 2
        while i < len(data) - 9:
            if data[i] != 0xFF:
                i += 1
                continue
            marker = data[i + 1]
            if marker in _JPEG_SOF:
                height, width = struct.unpack(">HH", data[i + 5:i + 9])
                return width, height, "image/jpeg"
            if marker in (0xD8, 0xD9) or 0xD0 <= marker <= 0xD7:
                i += 2
                continue
            segment_length = struct.unpack(">H", data[i + 2:i + 4])[0]
            i += 2 + segment_length
        raise AssertionError(f"no JPEG size header found in {path}")

    raise AssertionError(f"{path} is not a PNG or JPEG file")


def _local_path(url):
    assert url.startswith(_STATIC_PREFIX), f"{url} is not served by the static route"
    return os.path.join(STATIC, url[len(_STATIC_PREFIX):])


def _manifest():
    with open(os.path.join(STATIC, "manifest.json"), encoding="utf-8") as fh:
        return json.load(fh)


def _manifest_icon_cases():
    """(label, icon) pairs so parametrised test ids stay readable when a path repeats."""
    manifest = _manifest()
    cases = [(f"icon[{i}]:{os.path.basename(item['src'])}", item)
             for i, item in enumerate(manifest.get("icons", []))]
    for shortcut in manifest.get("shortcuts", []):
        name = shortcut.get("short_name") or shortcut.get("name")
        for item in shortcut.get("icons", []):
            cases.append((f"shortcut:{name}:{os.path.basename(item['src'])}", item))
    return cases


_ICON_CASES = _manifest_icon_cases()


@pytest.fixture(scope="module", autouse=True)
def _accounts():
    store.ensure_db()
    if not any(t["username"] == ADMIN_USER for t in store.list_teachers()):
        store.create_teacher(ADMIN_USER, "Icons Admin", ADMIN_PW, is_admin=True)
    yield


@pytest.fixture()
def page_html():
    """HTML of a page built on base.html (the icons live in its <head>)."""
    c = app.test_client()
    auth._fails.clear()
    assert c.post("/login", data={"username": ADMIN_USER, "password": ADMIN_PW}).status_code == 302
    r = c.get("/")
    assert r.status_code == 200
    return r.get_data(as_text=True)


def test_manifest_is_served():
    r = app.test_client().get(_STATIC_PREFIX + "manifest.json")
    assert r.status_code == 200
    assert r.get_json() is not None


@pytest.mark.parametrize("label,icon", _ICON_CASES, ids=[c[0] for c in _ICON_CASES])
def test_manifest_icon_url_returns_200(label, icon):
    r = app.test_client().get(icon["src"])
    assert r.status_code == 200, f"{icon['src']} -> HTTP {r.status_code}"
    assert r.headers.get("Content-Type", "").startswith("image/"), r.headers.get("Content-Type")


@pytest.mark.parametrize("label,icon", _ICON_CASES, ids=[c[0] for c in _ICON_CASES])
def test_manifest_icon_declared_size_and_type_match_the_file(label, icon):
    width, height, mime = _image_info(_local_path(icon["src"]))
    assert icon.get("sizes") == f"{width}x{height}", (
        f"{icon['src']} declares sizes={icon.get('sizes')!r} but the file is {width}x{height}"
    )
    if "type" in icon:
        assert icon["type"] == mime, f"{icon['src']} declares {icon['type']} but is {mime}"


def test_page_icon_links_return_200_and_declared_sizes_match(page_html):
    links = re.findall(r'<link\b[^>]*rel="(?:icon|apple-touch-icon)"[^>]*>', page_html, re.I)
    assert links, "base.html exposes no icon links"

    for tag in links:
        href = re.search(r'href="([^"]+)"', tag).group(1)
        r = app.test_client().get(href)
        assert r.status_code == 200, f"{href} -> HTTP {r.status_code}"

        sizes = re.search(r'sizes="(\d+)x(\d+)"', tag)
        if sizes:
            width, height, _mime = _image_info(_local_path(href))
            assert (int(sizes.group(1)), int(sizes.group(2))) == (width, height), (
                f"{href} declares {sizes.group(0)} but the file is {width}x{height}"
            )


def test_page_no_longer_references_missing_icon_files(page_html):
    assert "icon-192.png" not in page_html
    for tag in re.findall(r'<link\b[^>]*rel="(?:icon|apple-touch-icon)"[^>]*>', page_html, re.I):
        href = re.search(r'href="([^"]+)"', tag).group(1)
        assert os.path.isfile(_local_path(href)), f"{href} does not exist on disk"
