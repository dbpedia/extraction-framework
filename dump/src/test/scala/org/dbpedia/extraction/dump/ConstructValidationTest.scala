package org.dbpedia.extraction.dump

import org.apache.jena.graph
import org.apache.jena.rdf.model
import org.apache.jena.rdf.model.impl.StatementImpl
import org.apache.jena.rdf.model.StmtIterator

import java.io.{File, FileInputStream, FileOutputStream}
import java.net.URI
import org.apache.jena.rdf.model.{Alt, Bag, Literal, Model, ModelFactory, Property, RDFNode, RSIterator, ReifiedStatement, Resource, ResourceF, Statement, StmtIterator}
import org.apache.jena.riot.{RDFDataMgr, RDFLanguages}
import org.apache.spark.sql.SQLContext
import org.dbpedia.extraction.dump.TestConfig.{XSDCITestFile, ciTestFile, classLoader, date, mappingsConfig, sparkSession}
import org.dbpedia.extraction.dump.tags.ConstructValidationTestTag
import org.dbpedia.validation.construct.model.Construct
import org.dbpedia.validation.construct.model.validators.VocabValidator
import org.dbpedia.validation.construct.report.ReportWriter
import org.dbpedia.validation.construct.report.formats.ReportFormat
import org.dbpedia.validation.construct.tests.TestSuiteFactory
import org.dbpedia.validation.construct.tests.generators.NTripleTestGenerator
import org.dbpedia.validation.construct.tests.suites.NTripleTestSuite
import org.scalatest.{DoNotDiscover, FunSuite, Tag}
import org.apache.jena.rdf.model.RDFNode

import java.util.function.Consumer

@DoNotDiscover
class ConstructValidationTest extends FunSuite {

  private lazy val ciTestModel: Model = {
    val model = ModelFactory.createDefaultModel()
    val ciTestInput = new FileInputStream(ciTestFile)
    try RDFDataMgr.read(model, ciTestInput, RDFLanguages.TURTLE)
    finally ciTestInput.close()

    val oneOfVocab = model.createProperty("http://dev.vocab.org/oneOfVocab")
    val localVocabularies = Map(
      "foaf" -> "ci-tests/foaf-0.99.rdf",
      "georss" -> "ci-tests/geo_2007.owl"
    )
    localVocabularies.foreach { case (validatorName, resourcePath) =>
      val resource = Option(classLoader.getResource(resourcePath)).getOrElse {
        fail(s"Missing vocabulary test resource: $resourcePath")
      }
      val validator = model.createResource(s"http://dev.vocab.org/validator/$validatorName")
      val localVocabulary = model.createResource(resource.toURI.toASCIIString)
      model.getRequiredProperty(validator, oneOfVocab).changeObject(localVocabulary)
    }
    model
  }

  test("FOAF vocabulary validation uses a local vocabulary", Tag("FoafVocabularyRegressionTest")) {
    val validator = localVocabularyValidator("FOAF", "foaf")
    val foafNamespace = "http://xmlns.com/foaf/0.1/"

    assert(validator.run(Construct(foafNamespace + "name")), "Expected foaf:name to be accepted")
    assert(validator.run(Construct(foafNamespace + "Person")), "Expected foaf:Person to be accepted")
    assert(!validator.run(Construct(foafNamespace + "undefinedRegressionTerm")),
      "Expected an undefined FOAF term to be rejected")
  }

  test("GeoRSS vocabulary validation uses a local vocabulary", Tag("GeoRssVocabularyRegressionTest")) {
    val validator = localVocabularyValidator("GeoRSS", "georss")
    val geoRssNamespace = "http://www.georss.org/georss/"

    assert(validator.run(Construct(geoRssNamespace + "point")), "Expected georss:point to be accepted")
    assert(!validator.run(Construct(geoRssNamespace + "undefinedRegressionTerm")),
      "Expected an undefined GeoRSS term to be rejected")
  }

  private def localVocabularyValidator(vocabulary: String, validatorName: String): VocabValidator = {
    val validatorResource = ciTestModel.createResource(s"http://dev.vocab.org/validator/$validatorName")
    val oneOfVocab = ciTestModel.createProperty("http://dev.vocab.org/oneOfVocab")
    val validatorModel = ModelFactory.createDefaultModel()
    validatorModel.add(ciTestModel.listStatements(validatorResource, null, null: RDFNode))

    val vocabSources = validatorModel.listObjectsOfProperty(validatorResource, oneOfVocab).toList
    assert(vocabSources.size() == 1, s"Expected one $vocabulary vocabulary source, found $vocabSources")
    val vocabSource = vocabSources.get(0)
    assert(vocabSource.isURIResource, s"Expected a $vocabulary vocabulary URI, found $vocabSource")
    val vocabUri = new URI(vocabSource.asResource().getURI)
    assert(vocabUri.getScheme == "file" && vocabUri.getAuthority == null,
      s"Expected a local $vocabulary vocabulary URI, found $vocabUri")

    val (validators, _) = NTripleTestGenerator.generateValidators(validatorModel)
    val vocabValidators = validators.collect { case validator: VocabValidator => validator }
    assert(vocabValidators.length == 1, s"Expected one $vocabulary vocabulary validator, found ${vocabValidators.length}")
    vocabValidators.head
  }

  test("IRI Coverage Tests. Productive group tests", ConstructValidationTestTag) {
    val SQLContext: SQLContext = sparkSession.sqlContext
    val testModel = ModelFactory.createDefaultModel()
    testModel.add(ciTestModel)
    testModel.read(XSDCITestFile)
    val groupKeys = Utils.loadTestGroupsKeys(Utils.getGroup("cvTestGroup"), "cv-test-groups.csv", "no")
    val selectValues = groupKeys.map(x => s"<https://github.com/dbpedia/extraction-framework$x> ").toSet
      .mkString("\n")

    val iterator = testModel.listStatements()
    val testGeneratorURI = "http://dev.vocab.org/TestGenerator"

    while (iterator.hasNext) {
      val statement = iterator.nextStatement
      val rdfSubject = statement.getSubject.asResource()
      val rdfObject = statement.getObject
      if (rdfSubject.isURIResource && selectValues.contains(rdfSubject.getURI) && rdfObject.toString.equals(testGeneratorURI)) {
        iterator.remove()
      }
    }

    val testSuite = TestSuiteFactory.create(testModel, TestSuiteFactory.TestSuiteType.NTriples).asInstanceOf[NTripleTestSuite]

    val testScores = testSuite.test(s"${mappingsConfig.dumpDir.getAbsolutePath}/*/$date/*.ttl.bz2")(SQLContext)
    new File("target/testreports/").mkdirs()
    val htmlOS = new FileOutputStream(s"./target/testreports/minidump.html", false)
    ReportWriter.write("DIEF Minidump NTriple Test Cases", testScores(0), testSuite, ReportFormat.HTML, htmlOS)
    htmlOS.close()
    println("Wrote: " + s"./target/testreports/minidump.html")
  }
}
