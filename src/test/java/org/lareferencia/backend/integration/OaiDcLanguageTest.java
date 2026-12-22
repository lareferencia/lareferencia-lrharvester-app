package org.lareferencia.backend.integration;

import java.util.List;
import javax.xml.xpath.XPathFactory;
import org.junit.jupiter.api.Test;
import org.lareferencia.core.metadata.OAIRecordMetadata;
import org.lareferencia.core.metadata.XsltMDFormatTransformer;
import org.w3c.dom.Document;

import static org.junit.jupiter.api.Assertions.assertEquals;

class OaiDcLanguageTest {
    private static final String ID = "oai:example:1";
    private static final String INPUT = """
            <oai_dc:dc xmlns:oai_dc="http://www.openarchives.org/OAI/2.0/oai_dc/"
                       xmlns:dc="http://purl.org/dc/elements/1.1/" xml:lang="es">
              <dc:title>Uno</dc:title>
              <dc:title xml:lang="">Two</dc:title>
              <dc:title xml:lang="pt-BR">Três</dc:title>
              <dc:title>Cuatro</dc:title>
              <dc:creator>Ana</dc:creator>
              <dc:identifier>Local</dc:identifier>
              <dc:source>Revista</dc:source>
              <dc:publisher>Editorial</dc:publisher>
              <dc:language>spa</dc:language>
            </oai_dc:dc>""";

    private Document convert(String from, String to, OAIRecordMetadata source) throws Exception {
        var transformer = new XsltMDFormatTransformer(from, to, "config/mdfcrosswalks/" + from + "2" + to + ".xsl");
        transformer.setParameter("timestamp", "2026-01-01T00:00:00Z");
        transformer.setParameter("identifier", ID);
        transformer.setParameter("metadata", source.toString());
        return transformer.transform(source.getDOMDocument());
    }

    private OAIRecordMetadata harvest(String prefix) throws Exception {
        return new OAIRecordMetadata(ID, convert(prefix, "xoai", new OAIRecordMetadata(ID, INPUT)));
    }

    @Test
    void preservesOrderAndInheritedLanguageIncludingAnExplicitReset() throws Exception {
        var record = harvest("oai_dc");
        assertEquals(List.of("Uno", "Two", "Três", "Cuatro"), record.getFieldOcurrences("dc.title.none"));
        assertEquals(List.of("Uno", "Cuatro"), record.getFieldOcurrences("dc.title.none.es"));
        assertEquals(List.of("Two"), record.getFieldOcurrences("dc.title.none:value"));
        assertEquals(List.of("Três"), record.getFieldOcurrences("dc.title.none.pt-BR"));
        assertEquals(List.of("spa"), record.getFieldOcurrences("dc.language.none.es"));
        assertEquals(List.of("Uno", "Two", "Três", "Cuatro"), harvest("imf").getFieldOcurrences("dc.title.none:value"));
    }

    @Test
    void providerKeepsAllCreatorsAndDoesNotMoveUnlabelledTitlesFirst() throws Exception {
        var record = harvest("oai_dc");
        var doc = convert("xoai", "provider", record);
        var xpath = XPathFactory.newInstance().newXPath();
        assertEquals("Uno", xpath.evaluate("/doc/field[@name='metadata.dc.title'][1]", doc));
        assertEquals("Two", xpath.evaluate("/doc/field[@name='metadata.dc.title'][2]", doc));
        assertEquals("4", xpath.evaluate("count(/doc/field[@name='metadata.dc.title'])", doc));
        assertEquals("Ana", xpath.evaluate("/doc/field[@name='metadata.dc.creator']", doc));
        assertEquals(record.toString(), xpath.evaluate("/doc/field[@name='item.compile']", doc));
    }

    @Test
    void openAireAndVuFindKeepUnqualifiedValuesUnderNone() throws Exception {
        var record = harvest("oai_dc");
        var openAire = new OAIRecordMetadata(ID, convert("xoai", "xoai_openaire", record));
        assertEquals(List.of("Uno", "Two", "Três", "Cuatro"), openAire.getFieldOcurrences("datacite.titles.title"));
        assertEquals(List.of("Editorial"), openAire.getFieldOcurrences("dc.publisher"));
        assertEquals(List.of("spa"), openAire.getFieldOcurrences("dc.language"));
        var xpath = XPathFactory.newInstance().newXPath();
        for (String profile : List.of("vufind5", "vufind5lr", "vufind5_ibict")) {
            var doc = convert("xoai", profile, record);
            assertEquals("Uno", xpath.evaluate("/doc/field[@name='title']", doc));
            assertEquals("Local", xpath.evaluate("/doc/field[@name='identifier_str_mv']", doc));
            if (profile.equals("vufind5_ibict")) {
                assertEquals("Revista", xpath.evaluate("/doc/field[@name='source_reference_txt_mv']", doc));
            }
        }
    }
}
