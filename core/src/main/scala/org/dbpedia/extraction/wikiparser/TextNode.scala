package org.dbpedia.extraction.wikiparser

import org.dbpedia.extraction.util.Language

/** Visible text, or an empty span for omitted markup, before adjacent text nodes are merged. */
private[extraction] case class TextSpan(text: String, languageTag: Option[String] = None)

private[extraction] object TextSpan {
    val Rendered = new AnnotationKey[Vector[TextSpan]]
    val Omitted = TextSpan("")

    def from(node: Node): Vector[TextSpan] =
        node.getAnnotation(Rendered).getOrElse(node match {
            case text: TextNode => Vector(TextSpan(text.text, text.getLanguage.map(_.isoCode)))
            case _: TemplateNode | _: TableNode => Vector(Omitted)
            case _ => node.children.toVector.flatMap(from)
        })
}

/**
 * Represents plain text.
 *
 * @param text The text
 * @param line The source line number where this text begins
 */
case class TextNode(text : String, override val line : Int, lang: Language = null) extends Node(List.empty, line)
{
    def toWikiText: String = text
    
    def toPlainText: String = text

    def getLanguage: Option[Language] = Option(lang)
    /**
     * Returns the text denoted by this node.
     */
    override protected def retrieveText(recurse: Boolean) = Some(text)

    override def equals(obj: scala.Any): Boolean = obj match {

        case otherTextNode : TextNode => otherTextNode.text.trim == text.trim // && otherTextNode.line == line)
        case _ => false

    }

}
