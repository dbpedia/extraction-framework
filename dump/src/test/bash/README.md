# Minidump Generation

Run `./createMinidump.sh` from this directory to regenerate the Wikipedia
fixtures listed in `uris.lst`. The script uses Python 3, `curl`, `xmlstarlet`,
and either `lbzip2` or `bzip2`. Use `./createMinidump_custom_sample.sh -f FILE`
for a custom article list.

Keep article URLs in `uris.lst` and put revision pins in
`pinned-revisions.tsv`, with the article URL followed by a tab and revision ID.
Both generators fetch that exact revision whenever the article is in the
input list. Before downloading, they ask each Wikipedia to normalize its
article titles and revision pins in batches. URL spellings the wiki recognizes
as the same title share a pin and produce one page. Redirects are exported as
separate pages. The pinned revision must belong to that article and have visible
main-slot content. For pinned redirects, the generator reads the destination
from the pinned text and asks the wiki to normalize the title.
The generators stage the archives and overview until title normalization and
all downloads succeed.
The overview links to the same pinned revisions as the archives.

Run `sh testPinnedRevision.sh` to check title normalization and pinned revision
conversion without network access.
