#!/bin/sh
set -eu

articles=uris.lst
while getopts f: flag; do
    case "$flag" in
        f) articles=$OPTARG ;;
        *) exit 1 ;;
    esac
done

fetch_page() (
    article=$1
    revision=$2
    download=$3
    wiki=${article%%/wiki/*}
    title=${article#*/wiki/}
    user_agent='DBpedia Extraction Framework (https://github.com/dbpedia/extraction-framework)'

    if [ "$revision" != "-" ]; then
        title=$(python3 -c 'import sys; from urllib.parse import unquote; print(unquote(sys.argv[1], errors="strict"))' "$title") || exit 1
        curl -fsSL -A "$user_agent" -G "$wiki/w/api.php" \
            --data-urlencode 'action=query' --data-urlencode 'prop=revisions' \
            --data-urlencode "titles=$title" \
            --data-urlencode "rvstartid=$revision" --data-urlencode "rvendid=$revision" \
            --data-urlencode 'rvlimit=1' \
            --data-urlencode 'rvprop=ids|timestamp|user|userid|comment|content|contentmodel|size|slotsize' \
            --data-urlencode 'rvslots=main' \
            --data-urlencode 'meta=siteinfo' --data-urlencode 'siprop=magicwords' \
            --data-urlencode 'format=xml' -o "$download" &&
            python3 pinned_revision.py "$download" --title="$title" --revision="$revision" --wiki="$wiki"
    else
        curl -fsSL -A "$user_agent" "$wiki/wiki/Special:Export/$title" -o "$download" &&
            xmlstarlet sel -t -c '/*[local-name()="mediawiki"]/*[local-name()="page"]' "$download"
    fi
)

generate_language() (
    language=$1

    cp head.xml "$work_dir/wiki.xml"
    while IFS="$tab" read -r article_language article revision; do
        [ "$article_language" = "$language" ] || continue
        printf 'PAGE: %s\n' "$article"
        if ! fetch_page "$article" "$revision" "$work_dir/response.xml" > "$work_dir/page.xml" ||
            [ ! -s "$work_dir/page.xml" ]; then
            printf 'Could not export %s (pin: %s)\n' "$article" "$revision" >&2
            exit 1
        fi
        printf '\n' >> "$work_dir/wiki.xml"
        # Keep the exported page in the namespace declared in head.xml.
        sed '1s|xmlns="http://www.mediawiki.org/xml/export-0.11/"|xmlns="http://www.mediawiki.org/xml/export-0.10/"|' \
            "$work_dir/page.xml" >> "$work_dir/wiki.xml"
        printf '\n' >> "$work_dir/wiki.xml"
    done < "$work_dir/articles.tsv"
    printf '</mediawiki>\n' >> "$work_dir/wiki.xml"
    if command -v lbzip2 >/dev/null 2>&1; then
        lbzip2 < "$work_dir/wiki.xml" > "$work_dir/$language.xml.bz2"
    else
        bzip2 < "$work_dir/wiki.xml" > "$work_dir/$language.xml.bz2"
    fi
)

work_dir=$(mktemp -d './.minidump.XXXXXX')
trap 'rm -rf "$work_dir"' EXIT
trap 'exit 1' HUP INT TERM

tab=$(printf '\t')
python3 minidump_articles.py "$articles" pinned-revisions.tsv > "$work_dir/articles.tsv"
languages=$(awk -F '\t' '$1 != "-" {print $1}' "$work_dir/articles.tsv" | LC_ALL=C sort -u)

# Stage all archives and their overview before replacing published fixtures.
for language in $languages; do
    printf 'LANGUAGE %s\n' "$language"
    generate_language "$language"
done

{
    printf '\n## Included Articles\n\n\n'
    while IFS="$tab" read -r article_language article revision; do
        if [ "$revision" != "-" ]; then
            printf '* [%s (revision %s)](%s/w/index.php?oldid=%s)\n' \
                "$article" "$revision" "${article%%/wiki/*}" "$revision"
        else
            printf '* %s\n' "$article"
        fi
    done < "$work_dir/articles.tsv"
} > "$work_dir/minidump-overview.md"

for language in $languages; do
    mkdir -p "../resources/minidumps/$language"
done
for language in $languages; do
    mv "$work_dir/$language.xml.bz2" "../resources/minidumps/$language/wiki.xml.bz2"
done
mv "$work_dir/minidump-overview.md" minidump-overview.md
