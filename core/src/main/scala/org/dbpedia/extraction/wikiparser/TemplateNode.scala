package org.dbpedia.extraction.wikiparser

import org.dbpedia.extraction.config.transform.TemplateTransformConfig

/**
 * Represents a template.
 *
 * @param title The title of the page, where this template is defined
 * @param children The properties of this template
 * @param line The source line number of this property
 */
case class TemplateNode (
    title : WikiTitle,
    override val children : List[PropertyNode],
    override val line : Int,
    titleParsed : List[Node] = List())
  extends Node(children, line)
{
    private val propertyMap : Map[String, PropertyNode] = Map.empty ++ (for(property <- children) yield (property.key, property))
    
    /**
     * Retrieves a property by its key.
     * As in Wikipedia the search is case insensitive in the first character and case sensitive in the rest.
     *
     * @param key The key of the wanted property.
     * @return PropertyNode The propertyNode or None if no property with a given key has been found.
     */
    def property(key : String) : Option[PropertyNode] =
    {
        propertyMap.get(key)
    }

    def keySet :  scala.collection.Set[String] = propertyMap.keySet

    def toWikiText: String = "{{" + title.decoded + (if(children.isEmpty) "" else "|") + children.map(_.toWikiText).mkString("|") + "}}"
    
    // templates are skipped for plain text
    def toPlainText = ""

    override def equals(obj: scala.Any): Boolean = obj match {

        case otherTemplateNode : TemplateNode =>
            otherTemplateNode.title == title &&
          otherTemplateNode.line == line &&
          NodeUtil.filterEmptyTextNodes(otherTemplateNode.children) == NodeUtil.filterEmptyTextNodes(children)
        case _ => false
    }
}

/**
 *
 */
object TemplateNode {

    def transform(node: TemplateNode) : List[Node] = {

      val result = TemplateTransformConfig(node, node.title.language)
      // The inline lang transform discards argument 1. Keep it alongside the visible
      // argument for consumers that need language information, including when Sweble
      // leaves the lowercase template intact. A tag such as prs need not be a wiki.
      if (node.title.decoded == "Lang" || node.title.decoded == "lang") {
        for (body <- node.property("2"); rendered <- result.headOption) {
          val tag = node.property("1").map(_.propertyNodeValueToPlainText.trim).filter { code =>
            code.nonEmpty && scala.util.Try(new java.util.Locale.Builder().setLanguageTag(code)).isSuccess
          }
          val spans = TextSpan.from(body).map(span => span.copy(languageTag = span.languageTag.orElse(tag)))
          rendered.setAnnotation(TextSpan.Rendered, spans)
        }
      }
      result
    }
}
