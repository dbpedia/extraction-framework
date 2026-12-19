package org.dbpedia.extraction.sources

import java.io.StringReader

import org.dbpedia.extraction.util.Language
import org.junit.runner.RunWith
import org.scalatest.junit.JUnitRunner
import org.scalatest.{FlatSpec, Matchers}

@RunWith(classOf[JUnitRunner])
class XMLSourceTest extends FlatSpec with Matchers {

  "XMLSource" should "read anonymous and registered contributors consistently from trees and streams" in {
    val dump =
      <mediawiki>
        <page>
          <title>Example</title><ns>0</ns><id>1</id>
          <revision>
            <id>10</id><timestamp>2021-01-01T00:00:00Z</timestamp>
            <contributor><ip>192.0.2.1</ip></contributor>
            <text>Example</text>
          </revision>
        </page>
        <page>
          <title>Another</title><ns>0</ns><id>2</id>
          <revision>
            <id>11</id><timestamp>2021-01-01T00:00:00Z</timestamp>
            <contributor><username>Editor</username><id>42</id></contributor>
            <text>Another</text>
          </revision>
        </page>
      </mediawiki>

    val sources = Seq(XMLSource.fromReader(() => new StringReader(dump.toString), Language.English),
                      XMLSource.fromXML(dump, Language.English))
    for (source <- sources) {
      source.toList.map(page => (page.contributorID, page.contributorName)) should
        equal(List((0L, "192.0.2.1"), (42L, "Editor")))
    }
  }
}
