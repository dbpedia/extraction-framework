"""Build the article and revision list used by minidump regeneration."""

import re
import subprocess
import sys
import xml.etree.ElementTree as ET
from collections import defaultdict
from pathlib import Path
from unicodedata import normalize
from urllib.parse import quote, unquote, urlsplit


WIKIPEDIA = re.compile(r"([a-z0-9-]+)\.wikipedia\.org")
USER_AGENT = "DBpedia Extraction Framework (https://github.com/dbpedia/extraction-framework)"


def article_key(url):
    parsed = urlsplit(url)
    match = WIKIPEDIA.fullmatch(parsed.netloc.lower())
    if not match or parsed.scheme not in ("http", "https") or not parsed.path.startswith("/wiki/"):
        return "-", url
    title = unquote(parsed.path[len("/wiki/"):], errors="strict")
    title = normalize("NFC", re.sub(r"[ _]+", "_", title).strip("_"))
    if not title:
        raise ValueError(f"Missing article title in {url}")
    if re.search(r"[|\x00-\x1f\x7f]", title):
        raise ValueError(f"Invalid article title in {url}")
    return match[1], title


def article_url(language, title):
    path = quote(title.replace(" ", "_"), safe="/():")
    return f"https://{language}.wikipedia.org/wiki/{path}"


def title_batches(titles):
    # MediaWiki accepts up to 50 titles. Leave room in the GET URL for API parameters.
    batch = []
    encoded_length = 0
    for title in sorted(titles):
        title_length = len(quote(title, safe="")) + 3  # Includes the encoded delimiter.
        if batch and (len(batch) == 50 or encoded_length + title_length > 7000):
            yield batch
            batch = []
            encoded_length = 0
        batch.append(title)
        encoded_length += title_length
    if batch:
        yield batch


def canonical_titles(language, titles):
    wiki = f"https://{language}.wikipedia.org"
    for batch in title_batches(titles):
        # Follow HTTP redirects for wiki host aliases. Omit the API's redirects flag.
        try:
            response = ET.fromstring(subprocess.check_output([
                "curl", "-fsSL", "-A", USER_AGENT, "--max-time", "30", "-G", f"{wiki}/w/api.php",
                "--data-urlencode", "action=query", "--data-urlencode", "titles=" + "|".join(batch),
                "--data-urlencode", "format=xml",
            ]))
        except (OSError, subprocess.CalledProcessError, ET.ParseError) as error:
            raise ValueError(f"Could not normalize titles on {wiki}: {error}") from error
        error = response.find("error")
        if error is not None:
            raise ValueError(f"Could not normalize titles on {wiki}: {error.get('info') or error.get('code')}")
        if response.tag != "api" or response.find("query/redirects") is not None:
            raise ValueError(f"Unexpected title normalization response from {wiki}")

        normalized = {entry.get("from"): entry.get("to") for entry in response.findall("query/normalized/n")}
        page_titles = {page.get("title") for page in response.findall("query/pages/page")
                       if page.get("title") and "invalid" not in page.attrib}
        for title in batch:
            canonical = normalized.get(title, title)
            if canonical not in page_titles:
                raise ValueError(f"Could not normalize title {title!r} on {wiki}")
            yield title, canonical


def article_rows(articles, pin_table):
    pin_rows = []
    for row in pin_table.splitlines():
        if not row.strip():
            continue
        url, revision = row.split("\t")
        key = article_key(url.strip())
        if key[0] == "-" or not re.fullmatch(r"[0-9]+", revision):
            raise ValueError(f"Invalid revision pin: {row}")
        pin_rows.append((key, revision))

    keys = {article_key(url.strip()) for url in articles.splitlines() if url.strip()}
    titles_by_language = defaultdict(set)
    for language, title in keys:
        if language != "-":
            titles_by_language[language].add(title)
    for (language, title), _ in pin_rows:
        if language in titles_by_language:
            titles_by_language[language].add(title)

    canonical = {(language, title): (language, normalized)
                 for language, titles in sorted(titles_by_language.items())
                 for title, normalized in canonical_titles(language, titles)}
    pins = {}
    for key, revision in pin_rows:
        key = canonical.get(key, key)
        if pins.setdefault(key, revision) != revision:
            raise ValueError(f"Conflicting revision pins for {article_url(*key)}")

    rows = set()
    for key in keys:
        language, title = canonical.get(key, key)
        url = title if language == "-" else article_url(language, title)
        rows.add((language, url, pins.get((language, title), "-")))
    yield from sorted(rows, key=lambda row: row[1])


if __name__ == "__main__":
    try:
        articles, pins = (Path(path).read_text(encoding="utf-8") for path in sys.argv[1:])
        for row in article_rows(articles, pins):
            print("\t".join(row))
    except (OSError, ValueError) as error:
        sys.exit(str(error))
