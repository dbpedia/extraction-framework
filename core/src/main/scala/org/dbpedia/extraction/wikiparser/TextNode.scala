package org.dbpedia.extraction.wikiparser

/**
 * Represents plain text.
 *
 * @param text The text
 * @param line The source line number where this text begins
 * @param languageTag The declared language of the text, if present
 */
case class TextNode(text : String, override val line : Int, languageTag: Option[String] = None) extends Node(List.empty, line)
{
    def toWikiText: String = text
    
    def toPlainText: String = text

    /**
     * Returns the text denoted by this node.
     */
    override protected def retrieveText(recurse: Boolean) = Some(text)

    override def equals(obj: scala.Any): Boolean = obj match {

        case otherTextNode : TextNode => otherTextNode.text.trim == text.trim // && otherTextNode.line == line)
        case _ => false

    }

}
