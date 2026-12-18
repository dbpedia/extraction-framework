# Minidump Generation

Run `./createMinidump.sh` from this directory to regenerate the Wikipedia
fixtures listed in `uris.lst`. The script uses Python 3, `curl`, `xmlstarlet`,
and either `lbzip2` or `bzip2`. Use `./createMinidump_custom_sample.sh -f FILE`
for a custom article list.

Keep article URLs in `uris.lst` and put revision pins in
`pinned-revisions.tsv`, with the article URL followed by a tab and revision ID.
Both generators fetch that exact revision whenever the article is in the
input list. Equivalent URL spellings with spaces, underscores, or percent
escapes share a pin and produce one page per wiki. The pinned revision must
belong to that article and have visible main-slot content. For pinned redirects,
the generator reads the destination from the pinned text and asks the wiki
to normalize the title.
The generators stage the archives and overview until every download succeeds.
The overview links to the same pinned revisions as the archives.

Run `sh testPinnedRevision.sh` to check the revision response conversion
without network access.
