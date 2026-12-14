package org.dbpedia.extraction.wikiparser


import org.dbpedia.extraction.dataparser.{ParseResult, StringParser}
import org.dbpedia.extraction.mappings.Redirects
import org.dbpedia.extraction.ontology.datatypes.UnitDatatype
import org.dbpedia.extraction.wikiparser._
import org.dbpedia.extraction.sources.MemorySource
import org.dbpedia.extraction.util.Language
import org.scalatest.FlatSpec
import org.scalatest.Matchers
import org.scalatest.matchers.{BeMatcher, MatchResult}

import scala.math._
import org.dbpedia.extraction.ontology.{Ontology, OntologyDatatypes}
import org.junit.runner.RunWith
import org.scalatest.junit.JUnitRunner

@RunWith(classOf[JUnitRunner])
class TemplateTransformParserTest extends FlatSpec with Matchers
{


  it should "unwrap {{Unbulleted list | [[Arthur D. Levinson]] ([[Chairman]]) }}" in
    {
      parse("en", "{{Unbulleted list | [[Arthur D. Levinson]] ([[Chairman]])}}") should be (Some("<br />[[Arthur D. Levinson|Arthur D. Levinson]] ([[Chairman|Chairman]])<br />"))
    }

  it should "unwrap {{FlattList...}}" in
    {
      parse("en",
        """{{Plainlist|
          |*[[item1]]
          |**[[Item 11]]
          |*Item 1 string
          |*[[item1]]
          |*Item 3 string
          |}}
          |""".stripMargin.trim) should be (Some(
        """
          |<br /><br />[[Item1|item1]]
          |<br /><br />[[Item 11|Item 11]]
          |<br />Item 1 string
          |<br />[[Item1|item1]]
          |<br />Item 3 string
          |<br />
          |""".stripMargin.trim))

    }


  it should "unwrap {{URL|https://www.dji.com DJI.com}}" in
    {
      parse("en", "{{url|https://www.dji.com DJI.com}}") should be (Some("[https://www.dji.com]"))
    }

  it should "keep the text and surrounding emphasis together when unwrapping a lang template" in
    {
      parse("en", "'''{{lang|prs|جمهوری دمکراتی افغانستان}}'''") should be (Some("'''جمهوری دمکراتی افغانستان'''"))
    }

  it should "preserve literal dollar signs and backslashes in lang template text" in
    {
      parse("en", "{{lang|en|$50}}") should be (Some("$50"))
      parse("en", "{{lang|en|US$1}}") should be (Some("US$1"))
      parse("en", "{{lang|en|A\\B}}") should be (Some("A\\B"))
    }

  it should "use the link label and declared language in an infobox name" in
    {
      parseName("'''{{lang|DE|[[Berlin S-Bahn|S-Bahn]]|italic=no}}'''") should be (
        List(ParseResult("S-Bahn", Some("de"))))
    }

  it should "retain language tags without a matching Wikipedia edition" in
    {
      parseName("'''{{lang|prs|جمهوری دمکراتی افغانستان}}'''") should be (
        List(ParseResult("جمهوری دمکراتی افغانستان", Some("prs"))))
      parseName("{{lang|zh-Hant-TW|臺灣}}") should be (List(ParseResult("臺灣", Some("zh-hant-tw"))))
    }

  it should "use the article language for mixed text or a malformed language tag" in
    {
      parseName("Line {{lang|de|S-Bahn}}") should be (List(ParseResult("Line S-Bahn")))
      parseName("{{lang|unrecognized|Example}}") should be (List(ParseResult("Example")))
    }

  it should "extract names on opposite sides of a horizontal rule separately" in
    {
      parseName("'''{{lang|ps|د افغانستان جمهوریت}}'''<hr/>Republic of Afghanistan") should be (
        List(ParseResult("د افغانستان جمهوریت", Some("ps")), ParseResult("Republic of Afghanistan")))
    }

  it should "remove paired emphasis that spans a horizontal rule" in
    {
      parseName("'''First<hr/>Second'''") should be (List(ParseResult("First"), ParseResult("Second")))
      parseName("'''''[[First|First name]]<hr/>{{lang|ps|Second}}'''''") should be (
        List(ParseResult("First name"), ParseResult("Second", Some("ps"))))
    }


  private val wikiParser = WikiParser.getInstance()

  private def parseName(input: String): List[ParseResult[_]] = {
    val title = WikiTitle.parse("TestPage", Language.English)
    val page = wikiParser(new WikiPage(title, "{{Infobox country|name=" + input + "}}")).get
    val name = page.children.collectFirst {
      case template: TemplateNode => template.property("name").get
    }.get
    StringParser.parsePropertyNode(name, split = true)
  }

  private def parse(language : String, input : String, inconvertible : Boolean = false) : Option[String] =
  {
    val lang = Language(language)


    val page = new WikiPage(WikiTitle.parse("TestPage", lang), input)
    wikiParser(page).map(_.toWikiText)
  }
}