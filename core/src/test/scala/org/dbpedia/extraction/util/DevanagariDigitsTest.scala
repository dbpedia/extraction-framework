package org.dbpedia.extraction.util

import org.scalatest.{FlatSpec, Matchers}
import org.scalatest.junit.JUnitRunner
import org.junit.runner.RunWith

@RunWith(classOf[JUnitRunner])
class DevanagariDigitsTest extends FlatSpec with Matchers
{
    "DevanagariDigits" should "convert all ten Devanagari digits" in
    {
        DevanagariDigits.toAscii("०१२३४५६७८९") should equal ("0123456789")
    }

    it should "convert only the digits and keep the rest of the text" in
    {
        DevanagariDigits.toAscii("१२ जनवरी १९२७") should equal ("12 जनवरी 1927")
    }

    it should "leave text without Devanagari digits unchanged" in
    {
        DevanagariDigits.toAscii("12 January 1927") should equal ("12 January 1927")
        DevanagariDigits.containsDevanagariDigit("12 January 1927") should equal (false)
    }

    it should "accept null" in
    {
        DevanagariDigits.toAscii(null) should equal (null)
    }
}
