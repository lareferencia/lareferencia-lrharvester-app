package org.lareferencia.backend.api.v5;

import java.io.StringReader;
import javax.xml.parsers.DocumentBuilderFactory;
import org.springframework.http.HttpStatus;
import org.w3c.dom.Document;
import org.xml.sax.InputSource;

/** Parses the stored metadata document used by record previews and resource links. */
final class StoredMetadataXml {
    private StoredMetadataXml() {}

    static Document parse(String xml) {
        try {
            var factory = DocumentBuilderFactory.newDefaultNSInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            return factory.newDocumentBuilder().parse(new InputSource(new StringReader(xml)));
        } catch (Exception e) {
            throw new ApiV5Exception(HttpStatus.UNPROCESSABLE_ENTITY, "SAMPLE_XML_INVALID", "Cannot parse the selected XML.");
        }
    }
}
