package org.dbpedia.extraction.mappings

import org.dbpedia.extraction.config.provenance.DBpediaDatasets
import org.dbpedia.extraction.transform.Quad
import org.dbpedia.extraction.wikiparser._
import org.dbpedia.extraction.config.mappings.GenderExtractorConfig
import org.dbpedia.extraction.ontology.Ontology
import org.dbpedia.extraction.util.Language
import util.matching.Regex
import org.dbpedia.extraction.ontology.datatypes.Datatype
import scala.language.reflectiveCalls

/**
 * Extracts the grammatical gender of people using a heuristic.
 */
class GenderExtractor( 
  context : {
    def mappings : Mappings
    def ontology : Ontology
    def language : Language
    def redirects : Redirects 
  } 
) 
extends MappingExtractor(context)
{
  private val language = context.language.wikiCode

  private val pronounMap: Map[String, String] = GenderExtractorConfig.pronounsMap.getOrElse(language, Map())

  // FIXME: don't use string constant, use context.ontology (or at least RdfNamespace.FOAF)
  private val genderProperty = "http://xmlns.com/foaf/0.1/gender"
  // FIXME: don't use string constant, use context.ontology (or at least RdfNamespace.RDF)
  private val typeProperty = "http://www.w3.org/1999/02/22-rdf-syntax-ns#type"
  // FIXME: don't use string constant, use context.ontology (or at least DBpediaNamespace.ONTOLOGY)
  private val personUri = "http://dbpedia.org/ontology/Person"

  override val datasets = Set(DBpediaDatasets.Genders)

  override def extract(node : PageNode, subjectUri : String) : Seq[Quad] =
  {
    // no pronouns configured for this language (see pronounMap above) -- nothing to
    // count, so skip the mapping pass below instead of running it just to find zero pronouns
    if (pronounMap.isEmpty) return Seq.empty

    // apply mappings
    // FIXME: To find out if it's a person, we extract all mapped properties a second time and throw them away.
    // Find a better solution. For example: Make sure that this extractor runs after the
    // MappingExtractor. In the MappingExtractor, set the page type as an attriute.
    // Even better: in the first extraction pass, extract all types. Use them in the second pass.
    val mappingGraph = super.extract(node, subjectUri)

    // if this page is not mapped onto Person, there's nothing to count
    if (!mappingGraph.exists(q => q.predicate == typeProperty && q.value == personUri))
      return Seq.empty

    determineGender(node.toWikiText, subjectUri, node.sourceIri).toSeq
  }

  /**
   * Counts gender pronouns in the given wiki text and, if one gender is a clear
   * enough majority (per GenderExtractorConfig.minCount/minDifference), returns
   * the triple for it.
   */
  private def determineGender(wikiText : String, subjectUri : String, sourceIri : String) : Option[Quad] =
  {
    // count gender pronouns
    var genderCounts: Map[String, Int] = Map()
    for ((pronoun, gender) <- pronounMap)
    {
      val regex = new Regex("\\W" + pronoun + "\\W")
      val count = regex.findAllIn(wikiText).size
      val oldCount = genderCounts.getOrElse(gender, 0)
      genderCounts = genderCounts.updated(gender, oldCount + count)
    }

    // get maximum gender
    var maxGender = ""
    var maxCount = 0
    var secondCount = 0.0
    for ((gender, count) <- genderCounts)
    {
      if (count > maxCount)
      {
        secondCount = maxCount.toDouble
        maxCount = count
        maxGender = gender
      }
    }

    // output triple for maximum gender
    if (maxGender != "" && maxCount > GenderExtractorConfig.minCount && maxCount/secondCount > GenderExtractorConfig.minDifference)
      Some(new Quad(context.language, DBpediaDatasets.Genders, subjectUri, genderProperty, maxGender, sourceIri, new Datatype("rdf:langString")))
    else
      None
  }

}
