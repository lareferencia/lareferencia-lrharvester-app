package org.lareferencia.backend.integration;

import javax.xml.xpath.XPathConstants;
import javax.xml.xpath.XPathFactory;
import org.junit.jupiter.api.Test;
import org.lareferencia.core.metadata.OAIRecordMetadata;
import org.lareferencia.core.metadata.XsltMDFormatTransformer;
import org.w3c.dom.NodeList;

import static org.junit.jupiter.api.Assertions.assertEquals;

class XoaiToProviderTest {
    @Test
    void excludesAdministrativeNotesFromDescriptionsAndKeepsTheFullRecord() throws Exception {
        String xml = """
                <metadata xmlns="http://www.lyncode.com/xoai">
                  <element name="dc"><element name="description">
                    <element name="none"><field name="value">Description</field></element>
                    <element name="provenance"><field name="value">Legacy note</field></element>
                    <element name="provenance"><element name="none"><field name="value">Nested note</field></element></element>
                    <element name="abstract"><element name="es"><field name="value">Resumen</field></element></element>
                  </element></element>
                </metadata>""";
        var source = new OAIRecordMetadata("oai:example:1", xml);
        var transformer = new XsltMDFormatTransformer("xoai", "provider", "config/mdfcrosswalks/xoai2provider.xsl");
        transformer.setParameter("timestamp", "2026-01-01T00:00:00Z");
        transformer.setParameter("metadata", xml);

        var document = transformer.transform(source.getDOMDocument());
        var xpath = XPathFactory.newInstance().newXPath();
        var descriptions = (NodeList) xpath.evaluate("/doc/field[@name='metadata.dc.description']",
                document, XPathConstants.NODESET);
        assertEquals(2, descriptions.getLength());
        assertEquals("Description", descriptions.item(0).getTextContent());
        assertEquals("Resumen", descriptions.item(1).getTextContent());
        assertEquals(xml, xpath.evaluate("/doc/field[@name='item.compile']", document));
    }
}
