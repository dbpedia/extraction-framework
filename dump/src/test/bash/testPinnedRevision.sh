#!/bin/sh
set -eu

cd "$(dirname "$0")"
work_dir=$(mktemp -d "${TMPDIR:-/tmp}/test-pinned-revision.XXXXXX")
trap 'rm -rf "$work_dir"' EXIT

mkdir "$work_dir/bin"
cat > "$work_dir/bin/curl" <<'EOF'
#!/bin/sh
set -eu
title=
revision=
download=
while [ "$#" -gt 0 ]; do
    case "$1" in
        titles=*) title=${1#titles=} ;;
        rvstartid=*) revision=${1#rvstartid=} ;;
        redirects|redirects=*) exit 1 ;;
        -o) shift; download=$1 ;;
        *Special:Export*) exit 1 ;;
    esac
    shift
done
if [ -n "$download" ]; then
    [ "$revision" = 1002913352 ] && [ "$title" = Democratic_Republic_of_Afghanistan ]
    printf '%s\n' '<api><query><pages><page title="Democratic Republic of Afghanistan" ns="0" pageid="10"><revisions><rev revid="1002913352"><slots><slot role="main" contentmodel="wikitext">#REDIRECT [[berlin]]</slot></slots></rev></revisions></page></pages><normalized><n from="Democratic_Republic_of_Afghanistan" to="Democratic Republic of Afghanistan"/></normalized></query></api>' > "$download"
else
    case "$title" in
        'Democratic_Republic_of_Afghanistan|democratic_Republic_of_Afghanistan')
            lowercase=
            if [ "${FAIL_ARTICLE_NORMALIZATION:-0}" = 0 ]; then
                lowercase='<n from="democratic_Republic_of_Afghanistan" to="Democratic Republic of Afghanistan"/>'
            fi
            printf '%s%s%s\n' '<api><query><normalized><n from="Democratic_Republic_of_Afghanistan" to="Democratic Republic of Afghanistan"/>' \
                "$lowercase" '</normalized><pages><page title="Democratic Republic of Afghanistan" pageid="10"/></pages></query></api>'
            exit 0
            ;;
        'Data:Case|Data:case|data:case')
            printf '%s\n' '<api><query><normalized><n from="data:case" to="Data:case"/></normalized><pages><page title="Data:Case" pageid="11" redirect=""/><page title="Data:case" pageid="12"/></pages></query></api>'
            exit 0
            ;;
        berlin)
            [ "${FAIL_NORMALIZATION:-0}" = 0 ] || exit 1
            title=Berlin
            ;;
        'file:missing picture') title='File:Missing picture' ;;
    esac
    escaped=$(printf '%s' "$title" | sed 's/&/\&amp;/g; s/"/\&quot;/g; s/</\&lt;/g; s/>/\&gt;/g')
    printf '<api><query><pages><page missing="" title="%s"/></pages></query></api>\n' "$escaped"
fi
EOF
chmod +x "$work_dir/bin/curl"
export PATH="$work_dir/bin:$PATH"
wiki=https://en.wikipedia.org

response() {
    cat <<EOF
<api>
  <query>
    <normalized><n from="example_Page" to="Example Page"/></normalized>
    <pages>
      <page title="$1" pageid="10" ns="0" redirect="">
        <revisions><rev revid="123" $2>$3</rev></revisions>
      </page>
    </pages>
    <magicwords>
      <magicword name="redirect">
        <aliases>
          <alias>#WEITERLEITUNG</alias>
          <alias>#OMDIRIGER</alias>
          <alias>#OMDIRIGERING</alias>
          <alias>#REDIRECCIÓN</alias>
        </aliases>
      </magicword>
    </magicwords>
  </query>
</api>
EOF
}

transform() {
    python3 pinned_revision.py "$work_dir/response.xml" --title=example_Page --revision=123 --wiki="$wiki"
}

assert_export() {
    actual=$(xmlstarlet sel -T -t -v "$1" "$work_dir/page.xml")
    if [ "$actual" != "$2" ]; then
        printf 'Expected %s for %s, got %s\n' "$2" "$1" "$actual" >&2
        exit 1
    fi
}

assert_rejected() {
    response "$1" "$2" "$3" > "$work_dir/response.xml"
    if transform > "$work_dir/page.xml" 2> "$work_dir/error"; then
        printf 'Accepted invalid pinned response: %s\n' "$4" >&2
        exit 1
    fi
}

slot_with_text() {
    escaped=$(printf '%s' "$1" | sed 's/&/\&amp;/g; s/</\&lt;/g; s/>/\&gt;/g')
    printf '<slots><slot role="main" contentmodel="wikitext" xml:space="preserve">%s</slot></slots>' "$escaped"
}

assert_redirect() {
    response 'Example Page' '' "$(slot_with_text "$1")" > "$work_dir/response.xml"
    transform > "$work_dir/page.xml"
    assert_export '/page/redirect/@title' "$2"
    assert_export '/page/revision/text' "$1"
}

redirect='#weiterleitung: [[Historical_target#Section|label]]'
empty='<slots><slot role="main" contentmodel="wikitext" size="0" xml:space="preserve"/></slots>'

response 'Example Page' '' "$(slot_with_text "$redirect")" > "$work_dir/response.xml"
transform > "$work_dir/page.xml"
assert_export '/page/title' 'Example Page'
assert_export '/page/revision/id' '123'
assert_export '/page/redirect/@title' 'Historical target'
assert_export '/page/revision/text' "$redirect"

assert_redirect '#OMDIRIGER [[Short directive]]' 'Short directive'
assert_redirect '#OMDIRIGERING [[Mål]]' 'Mål'
assert_redirect '#reDiRecCión [[P%C3%A1gina_de_destino]]' 'Página de destino'
assert_redirect '#REDIRECT [[berlin]]' 'Berlin'
assert_redirect '#REDIRECT [[berlin#History]]' 'Berlin'
assert_redirect '#REDIRECT [[O&#39;Brien#History]]' "O'Brien"
assert_redirect '#REDIRECT [[O&#x27;Brien]]' "O'Brien"
assert_redirect '#REDIRECT [[berlin&#35;History]]' 'Berlin'
assert_redirect '#REDIRECT [[A &not B]]' 'A &not B'
assert_redirect '#REDIRECT [[A &notit; B]]' 'A &notit; B'
assert_redirect '#REDIRECT [[A &not; B]]' 'A ¬ B'
# Incomplete numeric references leave the literal # available as a fragment delimiter.
assert_redirect '#REDIRECT [[A &#65 B]]' 'A &'
assert_redirect '#REDIRECT [[A &#x41 B]]' 'A &'
assert_redirect '#REDIRECT [[A &#128; B]]' 'A � B'
assert_redirect '#REDIRECT [[A %26not%3B B]]' 'A &not; B'
assert_redirect '#REDIRECT [[file:missing_picture#Details]]' 'File:Missing picture'
assert_redirect '#REDIRECT [[#Section]]' 'Example Page'

response 'Example Page' '' "$(slot_with_text '#OMDIRIGERINGTYPO [[Not a redirect]]')" > "$work_dir/response.xml"
transform > "$work_dir/page.xml"
assert_export 'count(/page/redirect)' '0'

response 'Example Page' '' "$empty" > "$work_dir/response.xml"
transform > "$work_dir/page.xml"
assert_export 'count(/page/redirect)' '0'
assert_export 'string-length(/page/revision/text)' '0'
assert_export '/page/revision/text/@bytes' '0'

response 'Example Page' 'anon="" user="2001:db8::1" userid="0"' "$empty" > "$work_dir/response.xml"
transform > "$work_dir/page.xml"
assert_export '/page/revision/contributor/ip' '2001:db8::1'
assert_export 'count(/page/revision/contributor/*)' '1'

response 'Example Page' 'user="192.0.2.1" userid="0"' "$empty" > "$work_dir/response.xml"
transform > "$work_dir/page.xml"
assert_export '/page/revision/contributor/ip' '192.0.2.1'
assert_export 'count(/page/revision/contributor/*)' '1'

response 'Example Page' 'user="Registered editor" userid="42"' "$empty" > "$work_dir/response.xml"
transform > "$work_dir/page.xml"
assert_export '/page/revision/contributor/username' 'Registered editor'
assert_export '/page/revision/contributor/id' '42'

response 'Example Page' 'anon="" userhidden="" user="2001:db8::1" userid="0"' "$empty" > "$work_dir/response.xml"
transform > "$work_dir/page.xml"
assert_export '/page/revision/contributor/@deleted' 'deleted'
assert_export 'count(/page/revision/contributor/*)' '0'

response '-Article' '' "$empty" > "$work_dir/response.xml"
python3 pinned_revision.py "$work_dir/response.xml" --title=-Article --revision=123 --wiki="$wiki" > "$work_dir/page.xml"
assert_export '/page/title' '-Article'

assert_rejected 'Other Page' '' "$empty" 'different article'
assert_rejected 'Example Page' '' '' 'missing main slot'
assert_rejected 'Example Page' '' '<slots><slot role="main" size="0"/></slots>' 'missing main-slot content'
assert_rejected 'Example Page' 'texthidden=""' "$empty" 'hidden revision text'
assert_rejected 'Example Page' '' '<slots><slot role="main" suppressed="" xml:space="preserve"/></slots>' 'suppressed main slot'

# Equivalent URL spellings must use the same pin and produce one archive entry.
mkdir "$work_dir/bash"
cp createMinidump.sh createMinidump_custom_sample.sh head.xml minidump_articles.py pinned-revisions.tsv pinned_revision.py "$work_dir/bash/"
cd "$work_dir/bash"
printf '%s\n' "$wiki/wiki/democratic_Republic_of_Afghanistan" \
    'https://EN.WIKIPEDIA.ORG/wiki/Democratic%20Republic%20of%20Afghanistan' \
    "$wiki/wiki/%64emocratic%20Republic_of_Afghanistan" \
    "$wiki/wiki/Democratic Republic of Afghanistan" > custom.lst
cp custom.lst original.lst
./createMinidump_custom_sample.sh -f custom.lst
cmp original.lst custom.lst
bzip2 -dc ../resources/minidumps/en/wiki.xml.bz2 > "$work_dir/page.xml"
assert_export 'count(/*/*[local-name()="page"])' '1'
assert_export '//*[local-name()="revision"]/*[local-name()="id"]' '1002913352'
assert_export '//*[local-name()="redirect"]/@title' 'Berlin'
[ "$(grep -c 'oldid=1002913352' minidump-overview.md)" = 1 ]

# A list containing only the lowercase alias also selects the manifest's pin.
printf '%s\n' "$wiki/wiki/democratic_Republic_of_Afghanistan" > alias.lst
./createMinidump_custom_sample.sh -f alias.lst
bzip2 -dc ../resources/minidumps/en/wiki.xml.bz2 > "$work_dir/page.xml"
assert_export 'count(/*/*[local-name()="page"])' '1'
assert_export '//*[local-name()="revision"]/*[local-name()="id"]' '1002913352'

# Respect the mock namespace's case sensitivity and keep redirects as their own pages.
printf '%s\n' "$wiki/wiki/Data:Case" "$wiki/wiki/data:case" 'https://wikidata.org/wiki/Q1' > titles.lst
printf '%s\t%s\n' "$wiki/wiki/Data:case" 123 > title-pins.tsv
printf '%s\t%s\t%s\n' en "$wiki/wiki/Data:Case" - en "$wiki/wiki/Data:case" 123 \
    - 'https://wikidata.org/wiki/Q1' - > expected.tsv
python3 minidump_articles.py titles.lst title-pins.tsv > actual.tsv
cmp expected.tsv actual.tsv

printf '%s\t%s\n' "$wiki/wiki/data:case" 456 >> title-pins.tsv
if python3 minidump_articles.py titles.lst title-pins.tsv > actual.tsv 2> "$work_dir/conflicting-pins.log"; then
    printf 'Accepted conflicting pins for a canonical title.\n' >&2
    exit 1
fi
grep -q 'Conflicting revision pins' "$work_dir/conflicting-pins.log"
[ ! -s actual.tsv ]

cp ../resources/minidumps/en/wiki.xml.bz2 previous.xml.bz2
cp minidump-overview.md previous-overview.md
if FAIL_ARTICLE_NORMALIZATION=1 ./createMinidump_custom_sample.sh -f custom.lst > "$work_dir/preflight.log" 2>&1; then
    printf 'Published an archive after incomplete title normalization.\n' >&2
    exit 1
fi
grep -q 'Could not normalize title' "$work_dir/preflight.log"
if grep -q '^PAGE:' "$work_dir/preflight.log"; then
    printf 'Downloaded pages after incomplete title normalization.\n' >&2
    exit 1
fi
cmp previous.xml.bz2 ../resources/minidumps/en/wiki.xml.bz2
cmp previous-overview.md minidump-overview.md

if FAIL_NORMALIZATION=1 ./createMinidump_custom_sample.sh -f custom.lst > "$work_dir/failed.log" 2>&1; then
    printf 'Published a pinned redirect whose target could not be normalized.\n' >&2
    exit 1
fi
cmp previous.xml.bz2 ../resources/minidumps/en/wiki.xml.bz2
cmp previous-overview.md minidump-overview.md

printf 'Pinned revision checks passed.\n'
