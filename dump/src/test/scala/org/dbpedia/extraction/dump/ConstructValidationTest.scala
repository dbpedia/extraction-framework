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
import org.scalatest.{BeforeAndAfterAll, DoNotDiscover, FunSuite, Tag}
import org.apache.jena.rdf.model.RDFNode

import java.util.function.Consumer

@DoNotDiscover
class ConstructValidationTest extends FunSuite with BeforeAndAfterAll {

  private val ciTestModel: Model = ModelFactory.createDefaultModel()

  override def beforeAll() {
    val foafResourcePath = "ci-tests/foaf-0.99.rdf"
    val foafResource = Option(classLoader.getResource(foafResourcePath)).getOrElse {
      fail(s"Missing FOAF vocabulary test resource: $foafResourcePath")
    }

    val ciTestInput = new FileInputStream(ciTestFile)
    try RDFDataMgr.read(ciTestModel, ciTestInput, RDFLanguages.TURTLE)
    finally ciTestInput.close()

    val foafValidator = ciTestModel.createResource("http://dev.vocab.org/validator/foaf")
    val oneOfVocab = ciTestModel.createProperty("http://dev.vocab.org/oneOfVocab")
    val localFoafVocabulary = ciTestModel.createResource(foafResource.toURI.toASCIIString)
    ciTestModel.getRequiredProperty(foafValidator, oneOfVocab).changeObject(localFoafVocabulary)

    // TODO move to TestConfig
    new File("./target/testreports/").mkdirs()
  }

  test("FOAF vocabulary validation uses a local vocabulary", Tag("FoafVocabularyRegressionTest")) {
    val foafValidator = ciTestModel.createResource("http://dev.vocab.org/validator/foaf")
    val oneOfVocab = ciTestModel.createProperty("http://dev.vocab.org/oneOfVocab")
    val foafModel = ModelFactory.createDefaultModel()
    foafModel.add(ciTestModel.listStatements(foafValidator, null, null: RDFNode))

    val vocabSources = foafModel.listObjectsOfProperty(foafValidator, oneOfVocab).toList
    assert(vocabSources.size() == 1, s"Expected one FOAF vocabulary source, found $vocabSources")
    val vocabSource = vocabSources.get(0)
    assert(vocabSource.isURIResource, s"Expected a FOAF vocabulary URI, found $vocabSource")
    val vocabUri = new URI(vocabSource.asResource().getURI)
    assert(vocabUri.getScheme == "file" && vocabUri.getAuthority == null,
      s"Expected a local FOAF vocabulary URI, found $vocabUri")

    val (validators, _) = NTripleTestGenerator.generateValidators(foafModel)
    val foafValidators = validators.collect { case validator: VocabValidator => validator }
    assert(foafValidators.length == 1, s"Expected one FOAF vocabulary validator, found ${foafValidators.length}")
    val validator = foafValidators.head
    val foafNamespace = "http://xmlns.com/foaf/0.1/"

    assert(validator.run(Construct(foafNamespace + "name")), "Expected foaf:name to be accepted")
    assert(validator.run(Construct(foafNamespace + "Person")), "Expected foaf:Person to be accepted")
    assert(!validator.run(Construct(foafNamespace + "undefinedRegressionTerm")),
      "Expected an undefined FOAF term to be rejected")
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
