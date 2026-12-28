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

    private static final String MIXED = """
            <metadata xmlns="http://www.lyncode.com/xoai"><element name="dc">
              <element name="title">
                <field name="value">First</field>
                <element name="none"><element name="es"><field name="value">Segundo</field></element></element>
                <field name="value">Third</field>
                <field name="other">Hidden</field>
              </element>
              <element name="creator"><field name="value">Ana</field></element>
              <element name="type"><field name="value">info:eu-repo/semantics/doctoralThesis</field></element>
              <element name="rights"><field name="value">info:eu-repo/semantics/openAccess</field></element>
              <element name="identifier">
                <field name="value">Local</field>
                <element name="none"><field name="value">Local</field></element>
                <field name="value">Other</field>
                <field name="value">https://example.org/1</field>
              </element>
              <element name="language"><field name="value">spa</field></element>
              <element name="subject"><field name="value">Maps</field></element>
              <element name="source"><field name="value">Journal</field></element>
              <element name="publisher"><field name="value">Press</field></element>
              <element name="description">
                <field name="value">Public</field>
                <element name="provenance"><field name="value">Internal</field></element>
              </element>
            </element></metadata>""";

    @Test
    void providerIndexesDirectValuesForFilteringAndKeepsTheOriginalXml() throws Exception {
        var record = new OAIRecordMetadata(ID, MIXED);
        var doc = convert("xoai", "provider", record);
        var xpath = XPathFactory.newInstance().newXPath();
        assertEquals("First", xpath.evaluate("/doc/field[@name='metadata.dc.title'][1]", doc));
        assertEquals("Segundo", xpath.evaluate("/doc/field[@name='metadata.dc.title'][2]", doc));
        assertEquals("Third", xpath.evaluate("/doc/field[@name='metadata.dc.title'][3]", doc));
        assertEquals("3", xpath.evaluate("count(/doc/field[@name='metadata.dc.title'])", doc));
        assertEquals("info:eu-repo/semantics/doctoralThesis", xpath.evaluate("/doc/field[@name='metadata.dc.type']", doc));
        assertEquals("Public", xpath.evaluate("/doc/field[@name='metadata.dc.description']", doc));
        assertEquals("1", xpath.evaluate("count(/doc/field[@name='metadata.dc.description'])", doc));
        assertEquals(record.toString(), xpath.evaluate("/doc/field[@name='item.compile']", doc));
    }

    @Test
    void entitiesKeepTheOrderOfDirectAndNestedValues() throws Exception {
        var doc = convert("xoai", "oaidc_entities", new OAIRecordMetadata(ID, MIXED));
        var xpath = XPathFactory.newInstance().newXPath();
        assertEquals("First", xpath.evaluate("//entity/field[@name='dc.title'][1]/@value", doc));
        assertEquals("Segundo", xpath.evaluate("//entity/field[@name='dc.title'][2]/@value", doc));
        assertEquals("Third", xpath.evaluate("//entity/field[@name='dc.title'][3]/@value", doc));
        assertEquals("3", xpath.evaluate("count(//entity/field[@name='dc.title'])", doc));
    }

    @Test
    void openAireBuildsStructuredValuesWithoutInventingLanguages() throws Exception {
        var doc = convert("xoai", "xoai_openaire", new OAIRecordMetadata(ID, MIXED));
        var result = new OAIRecordMetadata(ID, doc);
        assertEquals(List.of("First", "Segundo", "Third"), result.getFieldOcurrences("datacite.titles.title"));
        assertEquals(List.of("spa"), result.getFieldOcurrences("datacite.titles.title:lang"));
        assertEquals(List.of("Ana"), result.getFieldOcurrences("datacite.creators.creator.creatorName"));
        assertEquals(List.of("Maps"), result.getFieldOcurrences("datacite.subjects.subject"));
        assertEquals(List.of(), result.getFieldOcurrences("datacite.subjects.subject:lang"));
        assertEquals(List.of("Press"), result.getFieldOcurrences("dc.publisher"));
        assertEquals(List.of("spa"), result.getFieldOcurrences("dc.language"));
        assertEquals(List.of("Journal"), result.getFieldOcurrences("dc.source"));
        assertEquals(List.of("open access"), result.getFieldOcurrences("datacite.rights"));
        assertEquals(List.of("doctoral thesis"), result.getFieldOcurrences("oaire.resourceType"));
        assertEquals("0", XPathFactory.newInstance().newXPath().evaluate(
                "count(//*[local-name()='element']/text()[normalize-space()])", doc));
    }

    @Test
    void openAirePrefersQualifiedCoarValuesOverDirectFallbacks() throws Exception {
        var record = new OAIRecordMetadata(ID, MIXED);
        record.addFieldOcurrence("dc.type.coar.none", "http://purl.org/coar/resource_type/c_2df8fbb1");
        record.addFieldOcurrence("dc.rights.coar.none", "http://purl.org/coar/access_right/c_16ec");
        var result = new OAIRecordMetadata(ID, convert("xoai", "xoai_openaire", record));
        assertEquals(List.of("research article"), result.getFieldOcurrences("oaire.resourceType"));
        assertEquals(List.of("restricted access"), result.getFieldOcurrences("datacite.rights"));
    }

    @Test
    void vuFindSeparatesDirectIdentifiersFromUrlsAndKeepsIbictReferences() throws Exception {
        var record = new OAIRecordMetadata(ID, MIXED);
        var xpath = XPathFactory.newInstance().newXPath();
        for (String profile : List.of("vufind5", "vufind5lr", "vufind5_ibict")) {
            var doc = convert("xoai", profile, record);
            assertEquals("First", xpath.evaluate("/doc/field[@name='title']", doc));
            assertEquals("2", xpath.evaluate("count(/doc/field[@name='identifier_str_mv'])", doc));
            assertEquals("Local", xpath.evaluate("/doc/field[@name='identifier_str_mv'][1]", doc));
            assertEquals("Other", xpath.evaluate("/doc/field[@name='identifier_str_mv'][2]", doc));
            assertEquals("https://example.org/1", xpath.evaluate("/doc/field[@name='url']", doc));
            assertEquals(profile.equals("vufind5_ibict") ? "Journal" : "",
                    xpath.evaluate("/doc/field[@name='source_reference_txt_mv']", doc));
        }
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
