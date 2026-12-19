package org.dbpedia.extraction.dump

import java.io.IOException
import java.net.{InetSocketAddress, URL}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.Files
import java.nio.file.attribute.{PosixFileAttributeView, PosixFilePermissions}

import com.sun.net.httpserver.{HttpExchange, HttpHandler, HttpServer}
import org.dbpedia.extraction.util.WikiDownloader
import org.dbpedia.extraction.wikiparser.Namespace
import org.scalatest.FunSuite

import scala.xml.XML

class WikiDownloaderTest extends FunSuite {
  test("download follows a symbolic link and preserves the target's permissions") {
    val directory = Files.createTempDirectory("wiki-downloader-test-")
    val snapshot = directory.resolve("ontology.xml")
    val link = directory.resolve("current.xml")
    try {
      assume(Files.getFileStore(directory).supportsFileAttributeView(classOf[PosixFileAttributeView]))
      val relativeTarget = snapshot.getFileName
      Files.createSymbolicLink(link, relativeTarget)
      val downloader = new WikiDownloader("unused")

      downloader.download(link.toFile)
      assert(Files.readSymbolicLink(link) == relativeTarget)
      assert(XML.loadFile(snapshot.toFile).label == "mediawiki")

      val permissions = PosixFilePermissions.fromString("rw-r-----")
      Files.write(snapshot, "previous snapshot".getBytes(UTF_8))
      Files.setPosixFilePermissions(snapshot, permissions)
      downloader.download(link.toFile)

      assert(Files.readSymbolicLink(link) == relativeTarget)
      assert(XML.loadFile(snapshot.toFile).label == "mediawiki")
      assert(Files.getPosixFilePermissions(snapshot) == permissions)
    } finally {
      Files.deleteIfExists(link)
      Files.deleteIfExists(snapshot)
      Files.delete(directory)
    }
  }

  test("a failed continuation preserves the snapshot and a complete download replaces it") {
    val directory = Files.createTempDirectory("wiki-downloader-test-")
    val snapshot = directory.resolve("ontology.xml")
    val previous = "<mediawiki><page><title>Previous</title></page></mediawiki>".getBytes(UTF_8)
    val server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0)
    server.createContext("/", new HttpHandler {
      override def handle(exchange: HttpExchange): Unit = {
        try {
          val continuation = exchange.getRequestURI.getQuery.contains("gapcontinue=Second")
          if (continuation && exchange.getRequestURI.getPath == "/fail") {
            exchange.sendResponseHeaders(503, -1)
          } else {
            val title = if (continuation) "Second" else "First"
            val next = if (continuation) "" else """<continue gapcontinue="Second"/>"""
            val response =
              s"""<api>$next<query><pages><page title="$title" ns="200" pageid="1"><revisions><rev revid="1" timestamp="2020-01-01T00:00:00Z">content</rev></revisions></page></pages></query></api>""".getBytes(UTF_8)
            exchange.sendResponseHeaders(200, response.length)
            exchange.getResponseBody.write(response)
          }
        } finally exchange.close()
      }
    })
    server.start()

    try {
      Files.write(snapshot, previous)
      val endpoint = s"http://127.0.0.1:${server.getAddress.getPort}"
      def downloader(path: String): WikiDownloader = new WikiDownloader(s"$endpoint/$path") {
        override def buildURL(namespace: Namespace, gapcontinue: String): URL = {
          // The fixture's HTTP server requires encoded pipes in the query string.
          val url = super.buildURL(namespace, gapcontinue)
          new URL(url.toExternalForm.replace("|", "%7C"))
        }
      }
      val failure = intercept[IOException] {
        downloader("fail").download(snapshot.toFile, Namespace.OntologyClass)
      }
      assert(failure.getMessage.contains("503"))
      assert(Files.readAllBytes(snapshot).sameElements(previous))
      assert(directory.toFile.list().toSeq == Seq("ontology.xml"))

      downloader("ok").download(snapshot.toFile, Namespace.OntologyClass)
      val titles = XML.loadFile(snapshot.toFile) \ "page" \ "title"
      assert(titles.map(_.text) == Seq("First", "Second"))
    } finally {
      server.stop(0)
      Files.deleteIfExists(snapshot)
      Files.delete(directory)
    }
  }
}
