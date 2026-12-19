"""Convert a pinned MediaWiki API revision into a dump page."""

import argparse
from html.entities import html5
from ipaddress import ip_address
import re
import subprocess
import sys
from urllib.parse import unquote
import xml.etree.ElementTree as ET


XML_SPACE = "{http://www.w3.org/XML/1998/namespace}space"
CHARACTER_REFERENCE = re.compile(r"&(?:([^\W_]+;)|#([0-9]+);|#[xX]([0-9A-Fa-f]+);)")
MEDIAWIKI_ENTITY_ALIASES = {"רלמ;": "rlm;", "рلم;": "rlm;"}


def decode_character_reference(match):
    name, decimal, hexadecimal = match.groups()
    if name is not None:
        return html5.get(MEDIAWIKI_ENTITY_ALIASES.get(name, name), match[0])

    digits = (decimal or hexadecimal).lstrip("0")
    if not digits or len(digits) > 7:
        return "\ufffd"
    point = int(digits, 10 if decimal is not None else 16)
    # MediaWiki accepts numeric references to characters allowed in both HTML and XML.
    if (point in (0x09, 0x0A) or 0x20 <= point <= 0x7E or 0xA0 <= point <= 0xD7FF
            or 0xE000 <= point <= 0xFFFD or 0x10000 <= point <= 0x10FFFF):
        return chr(point)
    return "\ufffd"


def redirect_target(query, source):
    # Page-level redirect metadata belongs to the latest revision.
    source = source.lstrip()
    if not source.startswith("#"):
        return ""
    directive, opens_link, link = source.partition("[[")
    if not opens_link:
        return ""
    directive = directive.strip()
    if directive.endswith(":"):
        directive = directive[:-1].rstrip()
    aliases = query.findall("magicwords/magicword[@name='redirect']/aliases/alias")
    directives = {"#redirect"} | {alias.text.casefold() for alias in aliases if alias.text}
    if directive.casefold() not in directives:
        return ""
    label, closes_link, _ = link.partition("]]")
    if not closes_link or "\n" in label or "\r" in label:
        return ""
    target, _, _ = label.partition("|")
    decoded = CHARACTER_REFERENCE.sub(decode_character_reference, target)
    return " ".join(unquote(decoded).replace("_", " ").strip().lstrip(":").split())


def normalize_redirect(wiki, target, page_title):
    # Dump redirect titles identify the page. The revision text retains the fragment.
    title = target.partition("#")[0].strip()
    if not title:
        return page_title

    # Query the wiki for its capitalization and namespace rules. Omitting the
    # redirects parameter preserves the immediate target of the pinned revision.
    response = subprocess.check_output([
        "curl", "-fsSL", "-A", "DBpedia Extraction Framework (https://github.com/dbpedia/extraction-framework)",
        "-G", f"{wiki}/w/api.php", "--data-urlencode", "action=query",
        "--data-urlencode", f"titles={title}", "--data-urlencode", "format=xml",
    ])
    query = ET.fromstring(response)
    targets = query.findall("query/pages/page") + query.findall("query/interwiki/iw")
    if len(targets) != 1 or "invalid" in targets[0].attrib or not targets[0].get("title"):
        raise ValueError(f"Could not normalize redirect target: {target}")
    return targets[0].get("title")


def anonymous_contributor(rev, name):
    if "anon" in rev.attrib:
        return True
    if rev.get("userid") == "0":
        try:
            ip_address(name)
        except ValueError:
            return False
        return True
    return False


def revision_element(response, requested_title, requested_revision, wiki):
    query = response.find("query")
    pages = query.findall("pages/page") if response.tag == "api" and query is not None else []
    page_error = "The requested page title and revision are required."
    if len(pages) != 1:
        raise ValueError(page_error)

    page, = pages
    normalized = {record.get("to") for record in query.findall("normalized/n")
                  if record.get("from") == requested_title}
    revisions = [rev for rev in page.findall("revisions/rev") if rev.get("revid") == requested_revision]
    if (page.get("title") not in (normalized or {requested_title})
            or "missing" in page.attrib or "invalid" in page.attrib or len(revisions) != 1):
        raise ValueError(page_error)

    rev, = revisions
    main_slots = rev.findall("slots/slot[@role='main']")
    slot_error = "The requested revision must have visible main-slot content."
    if len(main_slots) != 1:
        raise ValueError(slot_error)
    slot, = main_slots
    hidden = any(flag in rev.attrib or flag in slot.attrib for flag in ("texthidden", "suppressed"))
    visible_empty = slot.get(XML_SPACE) == "preserve" and slot.get("size") in (None, "0")
    if hidden or not (slot.text or visible_empty):
        raise ValueError(slot_error)

    dump_page = ET.Element("page")
    for name, field in (("title", "title"), ("ns", "ns"), ("id", "pageid")):
        ET.SubElement(dump_page, name).text = page.get(field)
    source = slot.text or ""
    if slot.get("contentmodel") == "wikitext":
        target = redirect_target(query, source)
        if target:
            ET.SubElement(dump_page, "redirect", {"title": normalize_redirect(wiki, target, page.get("title"))})

    dump_rev = ET.SubElement(dump_page, "revision")
    for name, field in (("id", "revid"), ("parentid", "parentid"), ("timestamp", "timestamp")):
        ET.SubElement(dump_rev, name).text = rev.get(field)
    contributor = ET.SubElement(dump_rev, "contributor")
    user = rev.get("user")
    if "userhidden" in rev.attrib:
        contributor.set("deleted", "deleted")
    elif user and anonymous_contributor(rev, user):
        ET.SubElement(contributor, "ip").text = user
    else:
        ET.SubElement(contributor, "username").text = user
        ET.SubElement(contributor, "id").text = rev.get("userid")

    ET.SubElement(dump_rev, "comment").text = rev.get("comment")
    ET.SubElement(dump_rev, "model").text = slot.get("contentmodel")
    ET.SubElement(dump_rev, "format").text = slot.get("contentformat")
    ET.SubElement(dump_rev, "text", {XML_SPACE: "preserve", "bytes": slot.get("size", "")}).text = source
    return dump_page


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("response")
    parser.add_argument("--title", required=True)
    parser.add_argument("--revision", required=True)
    parser.add_argument("--wiki", required=True)
    args = parser.parse_args()
    try:
        dump_page = revision_element(ET.parse(args.response).getroot(), args.title, args.revision, args.wiki)
        ET.ElementTree(dump_page).write(sys.stdout.buffer, encoding="utf-8")
    except (ET.ParseError, OSError, ValueError, subprocess.CalledProcessError) as error:
        sys.exit(str(error))


if __name__ == "__main__":
    main()
