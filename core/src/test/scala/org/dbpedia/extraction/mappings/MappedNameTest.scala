package org.dbpedia.extraction.mappings

import org.dbpedia.extraction.ontology.{Ontology, OntologyClass, OntologyDatatypeProperty}
import org.dbpedia.extraction.ontology.datatypes.Datatype
import org.dbpedia.extraction.transform.Quad
import org.dbpedia.extraction.util.Language
import org.dbpedia.extraction.wikiparser.{TemplateNode, WikiPage, WikiParser, WikiTitle}
import org.junit.runner.RunWith
import org.scalatest.junit.JUnitRunner
import org.scalatest.{FlatSpec, Matchers}

@RunWith(classOf[JUnitRunner])
class MappedNameTest extends FlatSpec with Matchers {

  private val context = new {
    val ontology = new Ontology(Map.empty, Map.empty, Map.empty, Map.empty, Map.empty, Map.empty)
    val redirects = new Redirects(Map.empty)
    val language = Language.English
  }

  private val parser = WikiParser.getInstance()
  private val parsers = List(parser, WikiParser.getInstance("sweble"))
  private val title = WikiTitle.parse("Example", Language.English)
  private val datatype = new Datatype("rdf:langString")
  private val domain = new OntologyClass("owl:Thing", Map.empty, Map.empty, Nil, Set.empty, Set.empty)

  "Mapped names" should "retain the language of a bold native name separated from an English name" in {
    val input = "'''{{lang|ps|دافغانستان دمکراتی جمهوریت}}'''</small><hr/><!--\n -->Republic of Afghanistan"
    for (wikiParser <- parsers) {
      extractQuads(input, wikiParser).map(quad => (quad.value, quad.language)) should
        equal(Seq(("دافغانستان دمکراتی جمهوریت", "ps"), ("Republic of Afghanistan", "en")))
    }
  }

  it should "ignore comments between horizontal rules" in {
    for (wikiParser <- parsers) {
      extract("First<hr/><!-- no name --><hr/>Second", wikiParser = wikiParser) should
        equal(Seq("First", "Second"))
      extract("""First<hr/><ref name="note">A citation</ref><hr/>Second<ref name="note" />""",
        wikiParser = wikiParser) should equal(Seq("First", "Second"))
    }
  }

  it should "keep explicit language tags local to the names they describe" in {
    for (wikiParser <- parsers) {
      val input = "'''{{Lang|prs|جمهوری افغانستان}}'''<br/>{{lang|ps|الف<hr/>ب}}<hr/>English"
      extractQuads(input, wikiParser).map(q => (q.value, q.language)) should
        equal(Seq(("جمهوری افغانستان", "prs"), ("الف", "ps"), ("ب", "ps"), ("English", "en")))
      extractQuads("Name ({{lang|fr|Nom}})<hr/>{{lang|bad tag|Other}}", wikiParser).map(_.language) should
        equal(Seq("en", "en"))
      extractQuads("{{lang|ps|<nowiki>کابل</nowiki>}}<hr/>Kabul", wikiParser).map(q => (q.value, q.language)) should
        equal(Seq(("کابل", "ps"), ("Kabul", "en")))
      extractQuads("{{lang|ff|𞤀𞤣𞤤𞤢𞤥}}<hr/>Adlam", wikiParser).map(_.language) should equal(Seq("ff", "en"))
    }
  }

  it should "infer language from the text that survives emphasis removal" in {
    extractQuads("{{lang|fr|'''}}{{lang|de|Name}}'''", parser).map(q => (q.value, q.language)) should
      equal(Seq(("Name", "de")))
    extractQuads("{{lang|fr|'''}}{{lang|de|One}}<hr/>{{lang|de|Two}}{{lang|fr|'''}}", parser)
      .map(q => (q.value, q.language)) should equal(Seq(("One", "de"), ("Two", "de")))
    extractQuads("{{lang|fr|'}}{{lang|de|Name}}", parser).map(q => (q.value, q.language)) should
      equal(Seq(("'Name", "en")))
    extractQuads("{{lang|fr|<nowiki>'</nowiki>}}{{lang|de|Name}}", parser)
      .map(q => (q.value, q.language)) should equal(Seq(("'Name", "en")))
  }

  for (parserName <- List("simple", "sweble")) {
    it should s"ignore empty small-text qualifiers when inferring language with the $parserName parser" in {
      val wikiParser = WikiParser.getInstance(parserName)
      extractQuads("{{lang|fr|<small>()</small>}}{{lang|ps|کابل}}", wikiParser).map(q => (q.value, q.language)) should
        equal(Seq(("کابل", "ps")))
      extractQuads("{{lang|fr|<small>()<hr/>?</small>}}{{lang|ps|کابل}}", wikiParser)
        .map(q => (q.value, q.language)) should equal(Seq(("(?)کابل", "en")))
      extractQuads("{{lang|fr|<small><nowiki>()</nowiki></small>}}{{lang|ps|کابل}}", wikiParser)
        .map(q => (q.value, q.language)) should equal(Seq(("(())کابل", "en")))
      extractQuads("<small>{{lang|de|Name}}<hr/>{{lang|fr|()}}</small>{{lang|ps|کابل}}", wikiParser)
        .map(q => (q.value, q.language)) should equal(Seq(("(Name)", "de"), ("کابل", "ps")))
    }
  }

  it should "recognize extension ends before masking literal tags within their bodies" in {
    for (tag <- List("source", "code", "math", "ref")) {
      extract(s"First<$tag><nowiki>hidden</$tag>Second</nowiki><hr/>Third") should
        equal(Seq("FirstSecond", "Third"))
      extractQuads(s"<$tag><nowiki>hidden</$tag>{{lang|fr|Nom}}</nowiki><hr/>Third", parser)
        .map(q => (q.value, q.language)) should equal(Seq(("Nom", "fr"), ("Third", "en")))
      extract(s"First<nowiki><$tag>[[A|B]]</$tag></nowiki><hr/>Second") should
        equal(Seq(s"First<$tag>[[A|B]]</$tag>", "Second"))
    }
  }

  it should "remove emphasis from names and skip fragments with only ignored templates" in {
    for (wikiParser <- parsers) {
      extract("'''{{small|A}}'''<br/>'''{{small|B}}'''<hr/>C", wikiParser = wikiParser) should equal(Seq("C"))
      extract("'''One<br/>Two'''<hr/>Three", wikiParser = wikiParser) should equal(Seq("One", "Two", "Three"))
    }
  }

  for (parserName <- List("simple", "sweble")) {
    it should s"remove empty bold formatting beside visible text with the $parserName parser" in {
      val input = "First '''{{small|A}}'''<br/>Second '''{{small|B}}'''"
      extract(input, wikiParser = WikiParser.getInstance(parserName)) should equal(Seq("First", "Second"))
    }

    it should s"remove empty italic formatting beside visible text with the $parserName parser" in {
      val input = "Main ''{{small|A}}''<br/>Other ''{{small|B}}''"
      extract(input, wikiParser = WikiParser.getInstance(parserName)) should equal(Seq("Main", "Other"))
    }

    for ((markup, first, second) <- List(
      ("comments", "<!-- note -->", "<!-- hidden -->"),
      ("references", "<ref>source</ref>", "<ref>source</ref>"),
      ("empty HTML tags", "<span></span>", "<span></span>"))) {
      it should s"remove emphasis emptied by $markup with the $parserName parser" in {
        val wikiParser = WikiParser.getInstance(parserName)
        extract(s"First '''$first'''<br/>Second '''$second'''", wikiParser = wikiParser) should
          equal(Seq("First", "Second"))
        extract(s"''$first'' ''''s-Hertogenbosch'''<hr/>'''One<br/>Two''' ''$second''", wikiParser = wikiParser) should
          equal(Seq("'s-Hertogenbosch", "One", "Two"))
      }
    }
  }

  it should "keep literal apostrophes next to bold delimiters" in {
    for (wikiParser <- parsers) {
      extract("''''s-Hertogenbosch'''<hr/>Second", wikiParser = wikiParser) should equal(Seq("'s-Hertogenbosch", "Second"))
      extract("'''Dumas''''<hr/>Second", wikiParser = wikiParser) should equal(Seq("Dumas'", "Second"))
      extract("''{{small|A}}'' ''''s-Hertogenbosch'''<br/>'''Dumas'''' ''{{small|B}}''", wikiParser = wikiParser) should
        equal(Seq("'s-Hertogenbosch", "Dumas'"))
    }
  }

  it should "preserve list item order and language in both parsers" in {
    for (wikiParser <- parsers) {
      extractQuads("{{Plainlist|* {{lang|fr|Nom}}\n* Name}}", wikiParser).map(q => (q.value, q.language)) should
        equal(Seq(("Nom", "fr"), ("Name", "en")))
      extractQuads("{{Hlist|{{Lang|ps|کابل}}|Kabul}}", wikiParser).map(q => (q.value, q.language)) should
        equal(Seq(("کابل", "ps"), ("Kabul", "en")))
      extract("{{Plainlist|* <nowiki>A*B</nowiki>\n* Other}}", wikiParser = wikiParser) should equal(Seq("A*B", "Other"))
    }
  }

  it should "ignore untagged literal punctuation and compare tags case insensitively" in {
    for (wikiParser <- parsers) {
      extractQuads("{{lang|fr|Jean}}<nowiki>-</nowiki>{{lang|fr|Pierre}}", wikiParser).map(q => (q.value, q.language)) should
        equal(Seq(("Jean-Pierre", "fr")))
      extractQuads("{{lang|zh-Hant|香港}}{{lang|zh-hant|大學}}", wikiParser).map(q => (q.value, q.language)) should
        equal(Seq(("香港大學", "zh-Hant")))
    }
  }

  it should "remove paired emphasis across a horizontal rule and keep literal apostrophes" in {
    extract("""'''''[[Example|O'Connor]]<HR style="width: 80%" title="A > B" />D’Arcy'''''<br />Third""") should
      equal(Seq("O'Connor", "D’Arcy", "Third"))
  }

  it should "keep existing line breaks and skip empty parts around horizontal rules" in {
    extract("<hr>First\nSecond<br />Third<hr />") should equal(Seq("First", "Second", "Third"))
  }

  it should "keep encoded horizontal rules as text" in {
    extract("First&lt;hr&gt;Second<hr/>Third") should equal(Seq("First&lt;hr&gt;Second", "Third"))
  }

  it should "keep horizontal rule markup inside nowiki in one literal" in {
    extract("Example <nowiki><hr /></nowiki> text") should equal(Seq("Example <hr /> text"))
  }

  it should "keep wiki links and templates inside nowiki as literal text" in {
    for (wikiParser <- parsers) {
      extract("<nowiki>[[A|B]]<hr/></nowiki><hr/>Second", wikiParser = wikiParser) should
        equal(Seq("[[A|B]]<hr/>", "Second"))
      extract("<nowiki>{{xyz}}</nowiki>", wikiParser = wikiParser) should equal(Seq("{{xyz}}"))
      extract("[[Foo|<nowiki>{{x}}</nowiki>]]<hr/>Second", wikiParser = wikiParser) should equal(Seq("{{x}}", "Second"))
    }
  }

  it should "strip complete HTML tags when quoted attributes contain horizontal rule markup" in {
    extract("""<span title="<hr /> and >">Example</span> <span title='before > <hr>'>text</span>""") should
      equal(Seq("Example text"))
  }

  it should "split only at the actual horizontal rule when literal and attribute markup are present" in {
    extract("""<span title="<hr />">First</span> <nowiki><hr></nowiki><hr/>Second""") should
      equal(Seq("First <hr>", "Second"))
  }

  it should "split at a horizontal rule whose attributes span multiple parser nodes" in {
    extract("""First<hr title="{{lang|en|Text}}" />Second""") should equal(Seq("First", "Second"))
    extract("""First<hr title="https://example.org " />Second""") should equal(Seq("First", "Second"))
  }

  it should "split rendered link labels at horizontal rules in both parsers" in {
    for (wikiParser <- List(parser, WikiParser.getInstance("sweble"))) {
      extract("Main [[Example|Name<hr/>Alias]]<hr/>Third", wikiParser = wikiParser) should
        equal(Seq("Main Name", "Alias", "Third"))
      extract("[https://example.org Name<hr/>Alias]", wikiParser = wikiParser) should
        equal(Seq("Name", "Alias"))
    }
  }

  it should "split line breaks within rendered link labels" in {
    for (wikiParser <- parsers) {
      extract("[[Title|One<br/>Two]]<hr/>Three", wikiParser = wikiParser) should equal(Seq("One", "Two", "Three"))
      extract("[[Title|One<br/>Two]]", wikiParser = wikiParser) should equal(Seq("One", "Two"))
      extract("[[Title|One<!-- hidden --><br/>Two]]<hr/>Three", wikiParser = wikiParser) should
        equal(Seq("One", "Two", "Three"))
      extractQuads("[[Title|{{lang|ps|کابل}}<br/>Kabul]]<hr/>Three", wikiParser).map(q => (q.value, q.language)) should
        equal(Seq(("کابل", "ps"), ("Kabul", "en"), ("Three", "en")))
    }
  }

  it should "keep horizontal rules and line breaks inside preformatted text in one name" in {
    for (wikiParser <- List(parser, WikiParser.getInstance("sweble"))) {
      extract("First<pre><hr />\nText</pre>Second<hr/>Third", wikiParser = wikiParser) should
        equal(Seq("First<hr />\nTextSecond", "Third"))
    }
  }

  it should "preserve small-text qualifiers across separators" in {
    extract("Main <small>Alt A<hr/>Alt B</small>") should equal(Seq("Main (Alt A)", "(Alt B)"))
    extract("<small>Alt A<hr/><hr/>Alt B</small><hr/>Third") should equal(Seq("(Alt A)", "(Alt B)", "Third"))
    extract("<small>Alt A<hr/><nowiki>&nbsp;</nowiki><hr/>Alt B</small>") should equal(Seq("(Alt A)", "(Alt B)"))
    extract("<small>Date<br/>Language</small><hr/>Third") should equal(Seq("Date", "Language", "Third"))
    extract("<small>Outer <small>Alt A<hr/>Alt B</small> text</small>") should
      equal(Seq("(Outer Alt A)", "(Alt B text)"))
    for (wikiParser <- parsers) {
      extract("<small>First (old)<hr/>Second (new)</small>", wikiParser = wikiParser) should
        equal(Seq("(First (old))", "(Second (new))"))
      extract("<small>(One) or (Two)<hr/>(Three (new))</small>", wikiParser = wikiParser) should
        equal(Seq("((One) or (Two))", "(Three (new))"))
    }
  }

  it should "normalize nonbreaking spaces while preserving literal nowiki formatting" in {
    extract("First<nowiki>&nbsp;</nowiki>Last") should equal(Seq("First Last"))
    extract("First<nowiki>&nbsp;''Last''</nowiki><hr/>Third") should equal(Seq("First ''Last''", "Third"))
  }

  it should "recognize separators after a URL in a quoted HTML attribute in both parsers" in {
    val input = """First<span title="https://example.org">Middle</span> <br/>Second<hr/>Third"""
    val names = Seq("FirstMiddle", "Second", "Third")
    extract(input) should equal(names)
    extract(input, wikiParser = WikiParser.getInstance("sweble")) should equal(names)
    extract("""First<span title="https://example.org">Middle</span><br/>Second<hr/>Third""") should equal(names)
  }

  it should "preserve literal nowiki apostrophes alongside wiki emphasis" in {
    extract("First<nowiki>''</nowiki> End<br/>''Middle''<hr/>Second") should
      equal(Seq("First'' End", "Middle", "Second"))
  }

  it should "preserve literal small tags while formatting actual small tags" in {
    extract("First<nowiki><small>literal</small></nowiki><br/>Second <small>formatted</small><hr/>Third") should
      equal(Seq("First<small>literal</small>", "Second (formatted)", "Third"))
  }

  it should "keep nowiki text inside the surrounding small-text qualifier" in {
    for (wikiParser <- List(parser, WikiParser.getInstance("sweble"))) {
      extract("Main <small><nowiki>Alt</nowiki></small><hr/>Second <nowiki>Literal</nowiki>", wikiParser = wikiParser) should
        equal(Seq("Main (Alt)", "Second Literal"))
      extract("""Main <small><nowiki>$1</nowiki> and <nowiki>\Alt</nowiki></small><hr/>Second <nowiki>\$2</nowiki>""",
        wikiParser = wikiParser) should equal(Seq("""Main ($1 and \Alt)""", """Second \$2"""))
    }
  }

  it should "preserve nowiki text when a line break is the only separator" in {
    extract("First<nowiki>''<small>literal</small></nowiki> End<br/>''Second''") should
      equal(Seq("First''<small>literal</small> End", "Second"))
    extract("<small><nowiki></nowiki></small><br/>Second") should equal(Seq("Second"))
  }

  it should "treat an unterminated horizontal rule as text" in {
    val text = "Example <hr" + (" " * 4096) + "text"
    extract("First<hr/>" + text) should equal(Seq("First", text))
  }

  it should "respect the mapped property's split policy" in {
    extract("First<hr/>Second", propertyName = "description") should equal(Seq("FirstSecond"))
    extract("First<hr/>Second", functional = true) should equal(Seq("FirstSecond"))
  }

  it should "apply mapping affixes only to names with content in both parsers" in {
    for (wikiParser <- List(parser, WikiParser.getInstance("sweble"))) {
      extract("First<hr/> <hr/>Second", wikiParser = wikiParser, prefix = "(", suffix = ")") should
        equal(Seq("(First)", "(Second)"))
      extract("<hr/> First<hr/><hr/>Second<hr/> ", wikiParser = wikiParser, prefix = "(", suffix = ")") should
        equal(Seq("(First)", "(Second)"))
      extract("First<br/> <br/>Second", wikiParser = wikiParser, prefix = "(", suffix = ")") should
        equal(Seq("(First)", "(Second)"))
      extract("First<hr/>\u00a0<hr/>Second", wikiParser = wikiParser, prefix = "(", suffix = ")") should
        equal(Seq("(First)", "(Second)"))
    }
  }

  it should "apply affixes once per rendered name after resolving links and literal qualifiers" in {
    extract("Main [[Example|Name]] <small><nowiki>Alt</nowiki></small><hr/>&nbsp;<hr/>Second <nowiki>Literal</nowiki>",
      prefix = "[", suffix = "]") should equal(Seq("[Main Name (Alt)]", "[Second Literal]"))
  }

  it should "clean formatting in mapping affixes without reinterpreting literal markup" in {
    extract("First<hr/> <hr/><nowiki><b>Literal</b></nowiki>", prefix = "<small>", suffix = "</small>") should
      equal(Seq("(First)", "(<b>Literal</b>)"))
  }

  private def extract(input: String, propertyName: String = "foaf:name", functional: Boolean = false,
                      wikiParser: WikiParser = parser, prefix: String = null, suffix: String = null): Seq[String] =
    extractQuads(input, wikiParser, propertyName, functional, prefix, suffix).map(_.value)

  private def extractQuads(input: String, wikiParser: WikiParser, propertyName: String = "foaf:name",
                           functional: Boolean = false, prefix: String = null, suffix: String = null): Seq[Quad] = {
    val page = new WikiPage(title, "{{Infobox country|name=" + input + "}}")
    val template = wikiParser(page).get.children.collectFirst { case node: TemplateNode => node }.get
    val property = new OntologyDatatypeProperty(propertyName, Map.empty, Map.empty, domain, datatype, functional)
    val mapping = new SimplePropertyMapping("name", property, null, prefix, suffix, null, null, null, 1.0, context)
    mapping.extract(template, title.resourceIri)
  }
}
