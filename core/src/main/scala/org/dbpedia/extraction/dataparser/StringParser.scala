package org.dbpedia.extraction.dataparser

import org.dbpedia.extraction.config.dataparser.DataParserConfig
import org.dbpedia.extraction.util.WikiUtil
import org.dbpedia.extraction.wikiparser._
import scala.util.matching.Regex.Match

/**
 * Parses a human-readable character string from a node. 
 */
object StringParser extends DataParser
{
    private val smallTagRegex = """<small[^>]*>\(?(.*?)\)?<\/small>""".r
    private val tagRegex = """\<.*?\>""".r
    override val splitPropertyNodeRegex: String =
        DataParserConfig.splitPropertyNodeRegex("en") + "|" + DataParserConfig.horizontalRuleRegex

    override protected def stripWikiEmphasisBeforeSplitting: Boolean = true

    override def parse(node : Node) : Option[ParseResult[String]] =
    {
        //Build text from node
        node match {
            case PropertyNode(_, List(TextNode(text, _, languageTag)), _) =>
                return Some(ParseResult(postProcess(text), languageTag))
            case _ =>
        }

        val nodes = textNodes(node).toVector

        //Clean text
        val text = postProcess(nodes.iterator.map(_.text).mkString)
        
        if(text.isEmpty)
        {
            None
        }
        else
        {
            val languageTags = nodes.iterator.flatMap(_.languageTag).toSet
            // Formatting around an inline lang template can be in untagged text nodes.
            val languageTag = languageTags.headOption.filter { _ =>
                languageTags.size == 1 &&
                    postProcess(nodes.iterator.filter(_.languageTag.isEmpty).map(_.text).mkString).isEmpty
            }
            Some(ParseResult(text, languageTag))
        }
    }

    // Replace text in <small></small> tags with an "equivalent" string representation
    // Simply extracting the content puts this data at the same level as other text appearing
    // in the node, which might not be the editor's semantics
    private def postProcess(input: String): String ={
        var text: String = input
        text = smallTagRegex.replaceAllIn(text, (m: Match) => if (m.group(1).nonEmpty) "($1)" else "")
        text = tagRegex.replaceAllIn(text, "") //strip tags
        text = WikiUtil.removeWikiEmphasis(text)
        text = text.replace("&nbsp;", " ")//TODO decode all html entities here
        text.trim
    }
  
    private def textNodes(node: Node): Iterator[TextNode] = node match {
        case textNode: TextNode => Iterator.single(textNode)
        case _: TemplateNode | _: TableNode => Iterator.empty
        case _ => node.children.iterator.flatMap(textNodes)
    }
}
