"""Build the article and revision list used by minidump regeneration."""

import re
import sys
from pathlib import Path
from unicodedata import normalize
from urllib.parse import quote, unquote, urlsplit


WIKIPEDIA = re.compile(r"([a-z0-9-]+)\.wikipedia\.org")


def article_key(url):
    parsed = urlsplit(url)
    match = WIKIPEDIA.fullmatch(parsed.netloc.lower())
    if not match or parsed.scheme not in ("http", "https") or not parsed.path.startswith("/wiki/"):
        return "-", url
    title = unquote(parsed.path[len("/wiki/"):], errors="strict")
    title = normalize("NFC", re.sub(r"[ _]+", "_", title).strip("_"))
    if not title:
        raise ValueError(f"Missing article title in {url}")
    return match[1], f"https://{match[0]}/wiki/{quote(title, safe='/():')}"


def article_rows(articles, pin_table):
    pins = {}
    for row in pin_table.splitlines():
        if not row.strip():
            continue
        url, revision = row.split("\t")
        key = article_key(url.strip())
        if key[0] == "-" or not re.fullmatch(r"[0-9]+", revision):
            raise ValueError(f"Invalid revision pin: {row}")
        if pins.setdefault(key, revision) != revision:
            raise ValueError(f"Conflicting revision pins for {key[1]}")

    keys = {article_key(url.strip()) for url in articles.splitlines() if url.strip()}
    for key in sorted(keys, key=lambda key: key[1]):
        yield (*key, pins.get(key, "-"))


if __name__ == "__main__":
    try:
        articles, pins = (Path(path).read_text(encoding="utf-8") for path in sys.argv[1:])
        for row in article_rows(articles, pins):
            print("\t".join(row))
    except (OSError, ValueError) as error:
        sys.exit(str(error))
