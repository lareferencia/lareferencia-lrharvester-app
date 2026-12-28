package org.lareferencia.backend.integration;

import java.util.List;
import java.util.Properties;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.lareferencia.core.metadata.MDFormatTransformerService;
import org.lareferencia.core.metadata.OAIRecordMetadata;
import org.springframework.context.support.GenericXmlApplicationContext;
import org.springframework.context.support.PropertySourcesPlaceholderConfigurer;
import org.lareferencia.contrib.dark.services.DarkCrosswalks;

import static org.junit.jupiter.api.Assertions.assertEquals;

class XoaiOpenAireToXoaiTest {
    private static final String ID = "oai:example:1";

    private static DarkCrosswalks crosswalks;

    @BeforeAll
    static void loadInstalledFormats() {
        try (var context = new GenericXmlApplicationContext()) {
            var paths = new Properties();
            paths.setProperty("config.dir.path", "config");
            var placeholders = new PropertySourcesPlaceholderConfigurer();
            placeholders.setProperties(paths);
            context.addBeanFactoryPostProcessor(placeholders);
            context.load("file:config/beans/mdformats.xml");
            context.refresh();
            crosswalks = new DarkCrosswalks(context.getBean(MDFormatTransformerService.class));
        }
    }

    @Test
    void offersBothDirectionsForL2() {
        var available = crosswalks.available();
        assertEquals(List.of("xoai"), available.get("xoai_openaire"));
        assertEquals(List.of("xoai_openaire"), available.get("xoai"));
    }

    private OAIRecordMetadata convert(String groups) throws Exception {
        String input = "<metadata xmlns=\"http://www.lyncode.com/xoai\">" + groups + "</metadata>";
        return new OAIRecordMetadata(ID, crosswalks.convert("xoai_openaire", "xoai", ID, input));
    }

    @Test
    void groupsByQualifierAndLanguageWithoutDroppingRepeatedValues() throws Exception {
        var record = convert("""
                <element name="dc">
                  <element name="description"><field name="lang">pt_PT</field><field name="value">Resumo</field></element>
                  <element name="description"><field name="value">Abstract</field></element>
                  <element name="language"><field name="value">por</field></element>
                </element>
                <element name="datacite">
                  <element name="titles">
                    <element name="title"><field name="lang">por</field><field name="value">Título</field></element>
                    <element name="title"><field name="titleType">AlternativeTitle</field><field name="value">Title</field></element>
                  </element>
                  <element name="subjects">
                    <element name="subject"><field name="lang">spa</field><field name="value">Mar</field></element>
                    <element name="subject"><field name="value">Sea</field></element>
                    <element name="subject"><field name="lang">spa</field><field name="value">Mar</field></element>
                  </element>
                  <element name="dates"><element name="date">
                    <element name="Issued"><field name="value">2021</field></element>
                    <element name="Available"><field name="value">2022</field><field name="value">2023</field></element>
                  </element></element>
                </element>
                """);
        assertEquals(List.of("Título"), record.getFieldOcurrences("dc.title.por"));
        assertEquals(List.of("Title"), record.getFieldOcurrences("dc.title.alternative.none"));
        assertEquals(List.of("Resumo"), record.getFieldOcurrences("dc.description.abstract.pt_PT"));
        assertEquals(List.of("Abstract"), record.getFieldOcurrences("dc.description.abstract.none"));
        assertEquals(List.of("por"), record.getFieldOcurrences("dc.language.iso.none"));
        assertEquals(List.of("Mar", "Sea", "Mar"), record.getFieldOcurrences("dc.subject.*"));
        assertEquals(List.of("2021"), record.getFieldOcurrences("dc.date.issued.none"));
        assertEquals(List.of("2022", "2023"), record.getFieldOcurrences("dc.date.available.none"));
    }

    @Test
    void separatesAuthorsAndRecordIdentifiersFromOtherNamesAndRelatedResources() throws Exception {
        var record = convert("""
                <element name="datacite">
                  <element name="creators"><element name="creator">
                    <element name="creatorName"><field name="value">Silva, Ana</field></element>
                    <element name="nameIdentifier"><field name="value">ORCID-1</field></element>
                  </element></element>
                  <element name="identifier"><field name="identifierType">Handle</field><field name="value">https://example.org/1</field></element>
                  <element name="alternateIdentifiers"><element name="alternateIdentifier">
                    <field name="alternateIdentifierType">DOI</field><field name="value">10.1234/1</field>
                  </element></element>
                  <element name="relatedIdentifiers"><element name="relatedIdentifier">
                    <field name="relationType">IsPartOf</field><field name="value">10.1234/parent</field>
                  </element></element>
                </element>
                """);
        assertEquals(List.of("ORCID-1"), record.getFieldOcurrences("local.creator.identifier.none"));
        assertEquals(List.of("Silva, Ana"), record.getFieldOcurrences("dc.contributor.author.none"));
        assertEquals(List.of("https://example.org/1"), record.getFieldOcurrences("dc.identifier.uri.none"));
        assertEquals(List.of("10.1234/1"), record.getFieldOcurrences("dc.identifier.doi.none"));
        assertEquals(List.of("10.1234/parent"), record.getFieldOcurrences("dc.relation.ispartof.none"));
    }

    @Test
    void normalizesBothFileLayoutsAndKeepsUnknownValues() throws Exception {
        var record = convert("""
                <element name="oaire">
                  <element name="file"><field name="value">one</field><field name="mimeType">application/pdf</field></element>
                  <element name="files"><element name="file">
                    <field name="value">two</field><field name="mimeType">application/pdf</field>
                  </element></element>
                  <element name="extension"><field name="code">custom</field></element>
                </element>
                """);
        assertEquals(List.of("one", "two"), record.getFieldOcurrences("dc.relation.haspart.none"));
        assertEquals(List.of("application/pdf", "application/pdf"), record.getFieldOcurrences("dc.format.mimetype.none"));
        assertEquals(List.of("custom"), record.getFieldOcurrences("local.oaire.extension_code.none"));
    }

    @Test
    void exposesBibliographicValuesWhileKeepingTechnicalDetailsLocal() throws Exception {
        var record = convert("""
                <element name="oaire">
                  <element name="citation">
                    <element name="citationTitle"><field name="value">Marine Science</field></element>
                    <element name="citationVolume"><field name="value">12</field></element>
                  </element>
                  <element name="fundingReferences"><element name="fundingReference">
                    <element name="funderName"><field name="value">FCT</field></element>
                    <element name="awardNumber"><field name="awardURI">urn:project:1</field><field name="value">001</field></element>
                  </element></element>
                  <element name="file"><field name="accessRightsURI">urn:access:open</field></element>
                  <element name="resourceType"><field name="resourceTypeGeneral">literature</field></element>
                </element>
                """);
        assertEquals(List.of("Marine Science"), record.getFieldOcurrences("dc.source.none"));
        assertEquals(List.of("12"), record.getFieldOcurrences("dc.source.volume.none"));
        assertEquals(List.of("FCT"), record.getFieldOcurrences("dc.description.sponsorship.none"));
        assertEquals(List.of("urn:project:1"), record.getFieldOcurrences("dc.relation.project.none"));
        assertEquals(List.of("001"), record.getFieldOcurrences("local.funding.awardNumber.none"));
        assertEquals(List.of("urn:access:open"), record.getFieldOcurrences("dc.rights.access.none"));
        assertEquals(List.of("literature"), record.getFieldOcurrences("dc.type.general.none"));
    }
}
