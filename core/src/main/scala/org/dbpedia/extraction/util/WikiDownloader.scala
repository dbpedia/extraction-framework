package org.dbpedia.extraction.util

import java.io.{File,IOException,InputStreamReader}
import java.net.URL
import java.nio.charset.Charset
import java.nio.file.{Files,NoSuchFileException,Path}
import java.nio.file.StandardCopyOption.{ATOMIC_MOVE,REPLACE_EXISTING}
import java.nio.file.attribute.PosixFileAttributeView

import org.dbpedia.extraction.wikiparser.Namespace

import javax.xml.stream.{XMLEventFactory,XMLInputFactory,XMLOutputFactory}

import org.dbpedia.extraction.util.RichStartElement.richStartElement

/**
 * Downloads all pages for a given list of namespaces from api.php and transforms them
 * into the format of the dump files (because XMLSource understands that format).
 * 
 * TODO: extend this class a bit and replace the XML-handling code in WikiApi.
 */
class WikiDownloader(val apiUrl : String) {
  
  // TODO: get the charset from the URL? Difficult - writing starts before reading.
  val charset: Charset = Charset.forName("UTF-8")
  
  // newInstance() is deprecated, but the newer methods don't exist in many JDK 6 versions
  val inFactory: XMLInputFactory = XMLInputFactory.newInstance
  val outFactory: XMLOutputFactory = XMLOutputFactory.newInstance
  val events: XMLEventFactory = XMLEventFactory.newInstance
  
  def buildURL(namespace : Namespace, gapcontinue : String) : URL = 
  {
    val sb = new StringBuilder
    sb append apiUrl
    sb append "?action=query&generator=allpages&prop=revisions&rvprop=ids|content|timestamp&format=xml"
    sb append "&gapnamespace=" append namespace.code append "&gaplimit=50"
    if (gapcontinue != null) sb append "&gapcontinue=" append gapcontinue.replace(' ', '_')
    // I'm not sure what kind of escaping URL is doing. Seems ok if we just replace spaces.
    new URL(sb.toString)
  }

  def download(file : File, namespaces : Namespace *) : Unit =
  {
    val target = resolveTarget(file.toPath.toAbsolutePath)
    val temporary = Files.createTempFile(target.getParent, ".wiki-download-", ".xml")
    try
    {
      val writer = Files.newBufferedWriter(temporary, charset)
      try
      {
        val xmlOut = outFactory.createXMLEventWriter(writer)
        try
        {
          val out = new XMLEventBuilder(xmlOut, events)
          out.document(charset.name){
            // TODO: the generated file is probably not valid according to this schema.
            out.elementNS("mediawiki", "http://www.mediawiki.org/xml/export-0.8/") {
              for (namespace <- namespaces) addPages(namespace, out)
            }
          }
        }
        finally xmlOut.close()
      }
      finally writer.close()

      val attributes = Files.getFileAttributeView(target, classOf[PosixFileAttributeView])
      if (attributes != null) {
        val permissions = try Some(attributes.readAttributes().permissions())
        catch { case _: NoSuchFileException => None }
        permissions.foreach(mode => Files.setPosixFilePermissions(temporary, mode))
      }
      Files.move(temporary, target, ATOMIC_MOVE, REPLACE_EXISTING)
    }
    finally Files.deleteIfExists(temporary)
  }

  private def resolveTarget(path : Path) : Path =
  {
    try path.toRealPath()
    catch {
      case _: NoSuchFileException =>
        // A dangling link can point to the file this download will create.
        val parent = path.getParent.toRealPath()
        val target = parent.resolve(path.getFileName)
        if (Files.isSymbolicLink(target)) resolveTarget(parent.resolve(Files.readSymbolicLink(target)))
        else target
    }
  }
    
  def addPages(namespace : Namespace, out : XMLEventBuilder) : Unit =
  {
    var gapcontinue = ""
    do
    {
      val url = buildURL(namespace, gapcontinue)
      gapcontinue = null
      
      val stream = url.openStream
      try
      {
        val reader = new InputStreamReader(stream, charset)
        val xmlIn = inFactory.createXMLEventReader(reader)
        val in = new XMLEventAnalyzer(xmlIn)
        in.document { _ =>
          in.element("api") { _ =>
            in.ifElement("error") { error => throw new IOException(error attr "info") }
            in.ifElement("query-continue") { _ => // deprecated element, MW uses `continue` now
              in.element("allpages") { allpages => gapcontinue = allpages attr "gapcontinue" }
            }
            in.ifElement("continue") { continue => gapcontinue = continue attr "gapcontinue"}
            in.ifElement("warnings") { _ =>
              in.ifElement("main") { _ => in.text { mainText => println("warning: (main)" + mainText) } }
              in.ifElement("revisions") { _ => in.text { mainText => println("warning: (revision)" + mainText) } }
            }
            in.ifElement("query") { _ => // note: there's no <query> element if the namespace contains no pages
              in.element("pages") { _ =>
                in.elements("page") { page =>
                  in.element("revisions") { _ =>
                    in.element("rev") { rev =>
                      in.text { text =>
                        out.element("page") {
                          out.element("title") { out.text( page attr "title" ) }
                          out.element("ns") { out.text( page attr "ns" ) }
                          out.element("id") { out.text( page attr "pageid" ) }
                          out.element ("revision") {
                            out.element ("id") { out.text( rev attr "revid" ) }
                            out.element ("timestamp") { out.text( rev attr "timestamp" ) }
                            out.element ("text") { out.text(text) }
                          }
                        }
                      }
                    }
                  }
                }
              }
            }
          }
        }
        xmlIn.close()
      }
      finally stream.close()
    } while (gapcontinue != null)
  }
  
}
