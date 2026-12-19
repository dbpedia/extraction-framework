package org.dbpedia.extraction.dataparser

import java.util.Locale
import java.util.regex.Matcher.quoteReplacement

import org.dbpedia.extraction.util.{Language, WikiUtil}
import org.dbpedia.extraction.wikiparser._
import org.dbpedia.extraction.wikiparser.impl.simple.SimpleWikiParser

import scala.collection.mutable.ArrayBuffer
import scala.util.matching.Regex

/** Renders foaf:name from visible text and link labels. Language belongs to the
  * text that contributed to each name, independent of surrounding markup. */
private[extraction] object MappedNameParser extends DataParser {
    // Tags such as prs are valid RDF language tags even without a corresponding wiki.
    final class TaggedName(value: String, val tag: String) extends ParseResult[String](value, Language.get(tag))

    private val wikiLink = """\[(?:\[|(?=https?://|//))""".r
    private val lineBreak = splitPropertyNodeRegex.r
    // These controls cannot occur in Wikimedia XML. The letters around a reference
    // keep it intact when whitespace is trimmed from a qualifier.
    private val horizontalBoundary = '\u0000'
    private val lineBoundary = '\u0002'
    private val omittedMarkup = "\u0005"
    private val omittedMarkupPattern = omittedMarkup.r
    private val boundaries = s"[$horizontalBoundary$lineBoundary]".r
    private val markupReference = """M\x03([0-9]+)\x04M""".r
    private val linkedSpan = """(?s)S\x01([0-9]+)\x01S(.*?)(?=S\x01|\z)""".r
    private val wordCharacter = """[\p{L}\p{Nd}]""".r
    private val smallTags = """</?small>""".r
    private val smallTagsAndBoundaries = s"$smallTags|$boundaries".r

    private class ProtectedSpans {
        private val values = ArrayBuffer.empty[String]

        def protect(value: String): String = {
            val reference = "M\u0003" + values.size + "\u0004M"
            values += value
            reference
        }

        def restore(text: String): String =
            if (values.isEmpty) text
            else markupReference.replaceAllIn(text, m => quoteReplacement(values(m.group(1).toInt)))
    }

    // Distinguish characters that do not contribute a language from
    // characters contributing the page's default language.
    private type Contributor = Option[Option[String]]

    private class NameText {
        val text = new StringBuilder()
        val contributors = ArrayBuffer.empty[Contributor]

        def append(value: String, contributor: Contributor = None): Unit =
            append(value, Vector.fill(value.length)(contributor))

        def append(value: String, contributions: Seq[Contributor]): Unit = {
            text.append(value)
            contributors ++= contributions
        }

        def append(value: NameText): Unit =
            append(value.text.toString(), value.contributors)

        def appendRange(value: NameText, from: Int, until: Int): Unit =
            append(value.text.substring(from, until), value.contributors.slice(from, until))

        /** Retain only captured groups within each match, along with their contributors. */
        def retainGroups(pattern: Regex): NameText = {
            val source = text.toString()
            val matches = pattern.findAllMatchIn(source)
            if (!matches.hasNext) return this
            val result = new NameText
            var start = 0
            matches.foreach { m =>
                result.appendRange(this, start, m.start)
                for (group <- 1 to m.groupCount) result.appendRange(this, m.start(group), m.end(group))
                start = m.end
            }
            result.appendRange(this, start, source.length)
            result
        }
    }

    override def parse(node: Node): Option[ParseResult[String]] = StringParser.parse(node)

    override def parsePropertyNode(property: PropertyNode, split: Boolean, transformCmd: String,
                                   transformFunc: String => String): List[ParseResult[String]] = {
        val visible = TextSpan.from(property)
        val spans = if (visible.exists(span => wikiLink.findFirstIn(span.text).isDefined))
            renderRawLinks(visible, property.root.title.language)
        else visible
        val source = spans.iterator.map(_.text).mkString
        val literals = new ProtectedSpans
        val rendered = new NameText
        var fragment = new NameText
        var spanIndex = 0
        var spanEnd = 0

        // Walk the original language spans in step with the markup scanner. Only
        // visible text counts. An attribute or a previous name cannot supply a tag.
        def languageAt(pos: Int): Option[String] = {
            while (spanEnd <= pos) {
                spanEnd += spans(spanIndex).text.length
                spanIndex += 1
            }
            spans(spanIndex - 1).languageTag
        }

        def contributor(text: String, tag: Option[String]): Contributor = {
            // Untagged punctuation does not make a name multilingual.
            if (tag.isDefined && !isBlank(text) || wordCharacter.findFirstIn(text).isDefined)
                Some(tag)
            else None
        }

        def separateApostrophesAt(pos: Int): Unit = {
            if (pos < source.length && source.charAt(pos) == '\'' && fragment.text.nonEmpty && fragment.text.last == '\'')
                fragment.append(omittedMarkup)
        }

        def appendText(from: Int, until: Int): Unit = {
            var pos = from
            while (pos < until) {
                val tag = languageAt(pos)
                val end = math.min(spanEnd, until)
                val text = source.substring(pos, end).replace("&nbsp;", " ")
                val language = contributor(text, tag)
                // Keep source delimiters separate when the node between them contributed no text.
                val startsSpan = pos == spanEnd - spans(spanIndex - 1).text.length
                if (startsSpan && spanIndex > 1 && spans(spanIndex - 2).text.isEmpty)
                    separateApostrophesAt(pos)
                fragment.append(text, text.map(c => if (isBlankCharacter(c)) None else language))
                pos = end
            }
        }

        def finishFragment(): Unit = {
            rendered.append(stripLocalEmphasis(fragment))
            fragment = new NameText
        }

        var start = 0
        WikiMarkup.foreach(source) { token =>
            appendText(start, token.start)
            token.literal match {
                case Some("") => separateApostrophesAt(token.end)
                case Some(body) =>
                    val literal = body.replace("&nbsp;", " ")
                    if (isBlank(literal)) fragment.append(literal)
                    else {
                        fragment.append(literals.protect(literal), contributor(literal, languageAt(token.start)))
                    }
                case None if split && isBreak(source, token) =>
                    finishFragment()
                    rendered.append((if (token.name == "hr") horizontalBoundary else lineBoundary).toString)
                case None if token.name == "small" =>
                    fragment.append(if (token.closing) "</small>" else "<small>")
                case None if token.name == "\n" => fragment.append("\n")
                case _ => separateApostrophesAt(token.end)
            }
            start = token.end
        }
        appendText(start, source.length)
        finishFragment()

        // Only unmatched emphasis and open small-text scopes can now cross a separator.
        val withoutEmphasis = WikiUtil.wikiEmphasisPatterns.foldLeft(rendered) {
            (text, pattern) => text.retainGroups(pattern)
        }
        val visibleNames = renderSmallText(withoutEmphasis.retainGroups(omittedMarkupPattern))

        val languages = ArrayBuffer.empty[Option[String]]
        val tags = scala.collection.mutable.LinkedHashMap.empty[Option[String], Option[String]]
        def finishName(): Unit = {
            languages += (if (tags.size == 1) tags.values.head else None)
            tags.clear()
        }
        for (i <- visibleNames.text.indices) {
            val c = visibleNames.text.charAt(i)
            if (c == horizontalBoundary || c == lineBoundary) finishName()
            else visibleNames.contributors(i).foreach { tag =>
                tags.getOrElseUpdate(tag.map(_.toLowerCase(Locale.ROOT)), tag)
            }
        }
        finishName()
        val values = boundaries.pattern.split(visibleNames.text.toString(), -1)
        values.iterator.zip(languages.iterator).collect {
            case (raw, tag) if !isBlank(raw) =>
                val value = raw.trim
                val affixed = if (split) transformFunc(value) else value
                val cleaned = if (affixed == value) value else StringParser.postProcess(affixed)
                val name = literals.restore(cleaned).trim
                tag match {
                    case Some(code) => new TaggedName(name, code)
                    case None => ParseResult(name)
                }
        }.toList
    }

    private def isBreak(source: String, token: WikiMarkup.Token): Boolean =
        !token.closing && (token.name == "hr" || token.name == "\n" ||
            (token.name == "br" && lineBreak.pattern.matcher(source).region(token.start, token.end).matches()))

    private def isBlankCharacter(c: Char): Boolean =
        c.isWhitespace || Character.isSpaceChar(c)

    private def isBlank(value: String): Boolean =
        value.forall(isBlankCharacter)

    // A bold delimiter can touch one literal apostrophe on either side. Match
    // complete runs so an unmatched delimiter can still close across a break.
    private val localEmphasis = List(
        """(?s)(?<!')'''''((?!').*?)(?<!')'''''(?!')""".r,
        """(?s)(?<!')'''('?(?!').*?)(?<!')'''('?(?!'))""".r,
        """(?s)(?<!')''((?!').*?)(?<!')''(?!')""".r
    )

    private def stripLocalEmphasis(text: NameText): NameText = {
        // A fragment can consist entirely of adjacent opening and closing delimiters.
        // A run beside visible text can contain a literal apostrophe.
        val content = text.text.toString().replace("<small>", "").replace("</small>", "").trim
        if (content == "''''" || content == "''''''" || content == "''''''''''") text.retainGroups("'".r)
        else localEmphasis.foldLeft(text)((value, pattern) => value.retainGroups(pattern))
    }

    // Sweble may leave raw links in template arguments. Parse only the link syntax,
    // protecting literal bodies and HTML attributes from wiki expansion.
    private def renderRawLinks(spans: Vector[TextSpan], language: Language): Vector[TextSpan] = {
        // A link can enclose a comment, extension or language template. Resolve it as
        // one link, retaining the source span of each surviving piece of its label.
        val input = spans.iterator.zipWithIndex.map { case (span, i) =>
            "S\u0001" + i + "\u0001S" + span.text
        }.mkString
        val markupText = new ProtectedSpans
        val text = new StringBuilder()
        var start = 0
        WikiMarkup.foreach(input) { token =>
            if (token.name != "\n") {
                text.append(input.substring(start, token.start))
                text.append(markupText.protect(input.substring(token.start, token.end)))
                start = token.end
            }
        }
        text.append(input.substring(start))
        val protectedText = text.toString()
        if (wikiLink.findFirstIn(protectedText).isEmpty) return spans

        try {
            val nodes = SimpleWikiParser.parseInline(protectedText, language)
            val rendered = markupText.restore(nodes.iterator.flatMap(TextSpan.from).map(_.text).mkString)
            linkedSpan.findAllMatchIn(rendered).map(m => spans(m.group(1).toInt).copy(text = m.group(2))).toVector
        } catch {
            case _: WikiParserException => spans
        }
    }

    private case class SmallStart(offset: Int, rules: Int, lines: Int)

    private def hasOuterParentheses(text: String): Boolean = {
        if (!text.startsWith("(") || !text.endsWith(")")) return false
        var depth = 0
        var index = 0
        while (index < text.length - 1) {
            if (text.charAt(index) == '(') depth += 1
            if (text.charAt(index) == ')') depth -= 1
            if (depth == 0) return false
            index += 1
        }
        depth == 1
    }

    private def renderSmallText(input: NameText): NameText =
    {
        val text = input.text.toString()
        val opened = ArrayBuffer.empty[SmallStart]
        val qualifiers = ArrayBuffer.empty[(Int, Int)]
        var rules = 0
        var lines = 0
        smallTagsAndBoundaries.findAllMatchIn(text).foreach { m =>
            m.matched match {
                case "<small>" => opened += SmallStart(m.end, rules, lines)
                case "</small>" if opened.nonEmpty =>
                    val start = opened.remove(opened.size - 1)
                    // A scope with only legacy line breaks keeps the existing plain-text output.
                    if (start.rules != rules || start.lines == lines) {
                        while (qualifiers.nonEmpty && qualifiers.last._1 >= start.offset)
                            qualifiers.remove(qualifiers.size - 1)
                        qualifiers += ((start.offset, m.start))
                    }
                case "</small>" =>
                case separator if separator.charAt(0) == horizontalBoundary => rules += 1
                case _ => lines += 1
            }
        }

        if (qualifiers.isEmpty) return input.retainGroups(smallTags)

        def withoutSmallTags(from: Int, until: Int): NameText = {
            val fragment = new NameText
            fragment.appendRange(input, from, until)
            fragment.retainGroups(smallTags)
        }

        val rendered = new NameText
        var offset = 0
        qualifiers.foreach { case (start, end) =>
            rendered.append(withoutSmallTags(offset, start))
            val fragments = withoutSmallTags(start, end)
            val fragmentText = fragments.text.toString()
            def appendQualifier(from: Int, until: Int): Unit = {
                val qualifier = fragmentText.substring(from, until).trim
                if (!isBlank(qualifier) && qualifier != "()") {
                    val qualifierStart = fragmentText.indexOf(qualifier, from)
                    val wrap = !hasOuterParentheses(qualifier)
                    if (wrap) rendered.append("(")
                    rendered.appendRange(fragments, qualifierStart, qualifierStart + qualifier.length)
                    if (wrap) rendered.append(")")
                }
            }
            var fragmentStart = 0
            boundaries.findAllMatchIn(fragmentText).foreach { separator =>
                appendQualifier(fragmentStart, separator.start)
                rendered.append(horizontalBoundary.toString)
                fragmentStart = separator.end
            }
            appendQualifier(fragmentStart, fragmentText.length)
            offset = end
        }
        rendered.append(withoutSmallTags(offset, text.length))
        rendered
    }
}
