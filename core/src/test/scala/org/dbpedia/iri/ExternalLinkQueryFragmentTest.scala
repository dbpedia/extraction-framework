package org.dbpedia.iri

import org.scalatest.FunSuite

/**
  * External links must keep their query ("?") and fragment ("#") delimiters.
  * Before the fix, UriUtils.createURI escaped them as %3F / %23 (WikiUtil.iriReplacements is for page names),
  * which broke about 2.1M dbo:wikiPageExternalLink objects on dbpedia.org.
  */
class ExternalLinkQueryFragmentTest extends FunSuite {

  private def roundTrip(link: String): String =
    UriUtils.cleanLink(UriUtils.createExternalURI(link).get).get

  private val unchanged = List(
    "https://books.google.com/books?id=p2QnPijAEmEC&client=firefox-a",
    "https://www.tnm.jp/modules/r_free_page/index.php?id=476",
    "https://www.youtube.com/watch?v=zqXUpCnJ47M",
    "http://www.shilohs.org/about/index.htm?tab=1#TabbedPanels1",
    "https://en.wikipedia.org/wiki/Tokyo#History",
    "http://kotobank.jp/search/result?q=%E5%A4%A7%E8%B0%B7%E9%AC%BC%E6%AC%A1&t=0&x=0&y=0",
    "http://example.com/a?b=c?d#frag?x"
  )

  for (link <- unchanged) {
    test("keeps ? and # in " + link) {
      assert(roundTrip(link) === link)
    }
  }

  test("a second # (not allowed in a URI) is escaped in the fragment") {
    assert(roundTrip("http://example.com/p?q=1#a#b") === "http://example.com/p?q=1#a%23b")
  }

  test("other unwise characters are still escaped") {
    assert(roundTrip("http://example.com/p?q=[1]|{2}") === "http://example.com/p?q=%5B1%5D%7C%7B2%7D")
  }

  test("a query or fragment ending in '&' or an empty fragment survives cleanLink") {
    // IRI.toString drops a query/fragment that IRIBuilder does not validate (e.g. a trailing '&'),
    // so external links are turned into strings with UriUtils.cleanLink, never with toString.
    for (link <- List("http://example.com/p?a=1&", "http://example.com/p?a=1&#f", "http://example.com/p#x&", "http://example.com/p/#"))
      assert(roundTrip(link) === link)
  }

  test("createURI is unchanged for page-name style input") {
    assert(UriUtils.createURI("http://dbpedia.org/resource/What?").get.toString === "http://dbpedia.org/resource/What%3F")
  }
}
