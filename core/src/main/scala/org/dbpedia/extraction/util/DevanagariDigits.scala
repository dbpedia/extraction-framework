package org.dbpedia.extraction.util

/**
 * Devanagari digits (U+0966 to U+096F, ० to ९) are used for numbers and dates in
 * Nepali, Hindi, Marathi and other Wikipedias. The date regexes in DateTimeParser
 * only match ASCII digits, so such dates are converted to ASCII digits first.
 */
object DevanagariDigits
{
    private val Zero = '०'
    private val Nine = '९'

    def containsDevanagariDigit(input: String): Boolean =
        input.exists(c => c >= Zero && c <= Nine)

    /** Replaces every Devanagari digit with the ASCII digit of the same value. */
    def toAscii(input: String): String =
    {
        if (input == null || !containsDevanagariDigit(input)) input
        else input.map(c => if (c >= Zero && c <= Nine) ('0' + (c - Zero)).toChar else c)
    }
}
