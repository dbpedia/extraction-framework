package org.dbpedia.extraction.wikiparser

import java.util.Locale

/** Recognize complete tags without interpreting markup in attributes, comments or literal bodies. */
private[extraction] object WikiMarkup {
    private val possibleLiteral = """(?i)<(?:nowiki|pre)(?=[\s/>])""".r
    private val literalEnds = Map("nowiki" -> """(?i:</nowiki\s*+>)""".r, "pre" -> """(?i:</pre\s*+>)""".r)
    val skippedExtensions = Set("ref", "math", "code", "source")
    private val markup = """(?ix)
        \n | <!-- (?s:.*?) (?: --> | \z )
        | < (/?) ([a-z][a-z0-9:_-]*+) (?=[\s/>])
            (?: [^<>"']++ | "[^"]*+ (?:"|\z) | '[^']*+ (?:'|\z) )*+
            (?: (>) | (?=<) | \z )
        """.r

    case class Token(start: Int, end: Int, name: String, closing: Boolean = false, literal: Option[String] = None)

    def foreach(text: String, skipExtensionBodies: Boolean = false)(consume: Token => Unit): Unit = {
        val matcher = markup.pattern.matcher(text)
        var offset = 0
        var availableEnds = literalEnds
        while (offset < text.length && matcher.find(offset)) {
            val start = matcher.start()
            val end = matcher.end()
            offset = end
            val extension = if (skipExtensionBodies && matcher.group(2) != null)
                skippedExtensions.find(name => text.startsWith("<" + name, start))
            else None
            if (extension.isDefined) {
                val name = extension.get
                offset = skipExtension(text, start + name.length + 1, name)
            } else if (matcher.group(2) == null) {
                consume(Token(start, end, if (text.charAt(start) == '\n') "\n" else "!--"))
            } else if (matcher.group(3) != null) {
                val closing = matcher.group(1).nonEmpty
                val name = matcher.group(2).toLowerCase(Locale.ROOT)
                val literalEnd = if (closing || text.charAt(end - 2) == '/') None else availableEnds.get(name)
                literalEnd match {
                    case Some(pattern) =>
                        val close = pattern.pattern.matcher(text)
                        if (close.find(end)) {
                            offset = close.end()
                            consume(Token(start, offset, name, literal = Some(text.substring(end, close.start()))))
                        } else {
                            // No later opener can match either. Avoid rescanning the same suffix.
                            availableEnds -= name
                            consume(Token(start, end, name))
                        }
                    case None => consume(Token(start, end, name, closing))
                }
            }
        }
    }

    /** The simple parser skips an extension's raw body. Literal markup in that
      * body cannot hide its closing tag or mask syntax after the extension. */
    def skipExtension(text: String, from: Int, name: String): Int = {
        var pos = from
        while (pos < text.length && text.charAt(pos) != '<' && !text.startsWith("/>", pos))
            pos += 1
        if (pos == text.length) pos
        else if (text.startsWith("/>", pos)) pos + 2
        else {
            val closing = "</" + name + ">"
            val end = text.indexOf(closing, pos)
            if (end < 0) text.length else end + closing.length
        }
    }

    /** Match wiki delimiters against a same-length view. Source still reads the original
      * characters and line numbers, including pipes and braces inside literal bodies. */
    def maskLiterals(text: String): String = {
        if (possibleLiteral.findFirstIn(text).isEmpty) return text
        val masked = text.toCharArray
        foreach(text, skipExtensionBodies = true) { token =>
            if (token.literal.isDefined) java.util.Arrays.fill(masked, token.start, token.end, '_')
        }
        new String(masked)
    }

    // List separators inside a tag, comment or literal body are part of its text.
    def replaceOutsideTags(text: String, separator: String, replacement: String): String = {
        if (!text.contains(separator)) return text
        val result = new StringBuilder()
        var start = 0
        foreach(text) { token =>
            if (token.name != "\n") {
                result.append(text.substring(start, token.start).replace(separator, replacement))
                result.append(text.substring(token.start, token.end))
                start = token.end
            }
        }
        result.append(text.substring(start).replace(separator, replacement)).toString()
    }
}
