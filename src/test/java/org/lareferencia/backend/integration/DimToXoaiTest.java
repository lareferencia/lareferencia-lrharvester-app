package org.lareferencia.backend.integration;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lareferencia.core.metadata.OAIRecordMetadata;
import org.lareferencia.core.metadata.XsltMDFormatTransformer;
import org.lareferencia.core.worker.validation.validator.FieldExpressionEvaluator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DimToXoaiTest {
    private static final String ID = "oai:example.org:6000";

    private OAIRecordMetadata convert(String fields) throws Exception {
        var source = new OAIRecordMetadata(ID,
                "<dim:dim xmlns:dim=\"http://www.dspace.org/xmlns/dspace/dim\">" + fields + "</dim:dim>");
        var transformer = new XsltMDFormatTransformer("dim", "xoai", "config/mdfcrosswalks/dim2xoai.xsl");
        transformer.setParameter("identifier", ID);
        transformer.setParameter("timestamp", "2024-07-12T20:12:41Z");
        return new OAIRecordMetadata(ID, transformer.transform(source.getDOMDocument()));
    }

    private OAIRecordMetadata openAire(String fields) throws Exception {
        var transformer = new XsltMDFormatTransformer("xoai", "xoai_openaire",
                "config/mdfcrosswalks/xoai2xoai_openaire.xsl");
        return new OAIRecordMetadata(ID, transformer.transform(convert(fields).getDOMDocument()));
    }

    @Test
    void preservesQualifiedSubjectsAccessAndDateMeaningInOpenAire() throws Exception {
        var result = openAire("""
                <dim:field mdschema="dc" element="subject">Science</dim:field>
                <dim:field mdschema="dc" element="subject" qualifier="armarc" lang="spa">Salud</dim:field>
                <dim:field mdschema="dc" element="subject" qualifier="armarc" lang="spa">Medicina</dim:field>
                <dim:field mdschema="dc" element="rights" qualifier="license">CC BY</dim:field>
                <dim:field mdschema="dc" element="rights" qualifier="coar">http://purl.org/coar/access_right/c_abf2</dim:field>
                <dim:field mdschema="dc" element="type" qualifier="coar">http://purl.org/coar/resource_type/c_2df8fbb1</dim:field>
                <dim:field mdschema="dc" element="date" qualifier="issued">2021</dim:field>
                <dim:field mdschema="dc" element="date" qualifier="accepted">2020</dim:field>
                """);
        assertEquals(List.of("Science", "Salud", "Medicina"), result.getFieldOcurrences("datacite.subjects.subject"));
        assertEquals(List.of("open access"), result.getFieldOcurrences("datacite.rights"));
        assertEquals(List.of("research article"), result.getFieldOcurrences("oaire.resourceType"));
        assertEquals(List.of("2021"), result.getFieldOcurrences("datacite.dates.date.Issued"));
        assertEquals(List.of("2020"), result.getFieldOcurrences("datacite.dates.date.Accepted"));
    }

    @Test
    void doesNotInferAccessTypeOrAcceptanceFromUnrelatedFields() throws Exception {
        var result = openAire("""
                <dim:field mdschema="dc" element="rights" qualifier="license">open access</dim:field>
                <dim:field mdschema="dc" element="type" qualifier="version">publishedVersion</dim:field>
                <dim:field mdschema="dc" element="date" qualifier="issued">2021</dim:field>
                """);
        assertEquals(List.of(), result.getFieldOcurrences("datacite.rights"));
        assertEquals(List.of(), result.getFieldOcurrences("oaire.resourceType"));
        assertEquals(List.of(), result.getFieldOcurrences("datacite.dates.date.Accepted"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"vufind5", "vufind5lr", "vufind5_ibict"})
    void indexesUnqualifiedIdentifiersAndSourcesRegardlessOfLanguage(String profile) throws Exception {
        var record = convert("""
                <dim:field mdschema="dc" element="identifier" lang="es_ES">Nivel 4 - RED</dim:field>
                <dim:field mdschema="dc" element="identifier" lang="es_ES">Nivel 4 - RED</dim:field>
                <dim:field mdschema="dc" element="identifier">Local</dim:field>
                <dim:field mdschema="dc" element="identifier" qualifier="canvas" lang="es_ES">213</dim:field>
                <dim:field mdschema="dc" element="identifier" lang="spa">https://example.org/1</dim:field>
                <dim:field mdschema="dc" element="source" lang="pt_BR">Revista</dim:field>
                <dim:field mdschema="dc" element="source" qualifier="issue">42</dim:field>
                """);
        var transformer = new XsltMDFormatTransformer("xoai", profile,
                "config/mdfcrosswalks/xoai2" + profile + ".xsl");
        var fields = transformer.transform(record.getDOMDocument()).getElementsByTagName("field");
        var values = new java.util.HashMap<String, List<String>>();
        for (int i = 0; i < fields.getLength(); i++) {
            var field = (org.w3c.dom.Element) fields.item(i);
            values.computeIfAbsent(field.getAttribute("name"), key -> new java.util.ArrayList<>())
                    .add(field.getTextContent());
        }
        assertEquals(List.of("Nivel 4 - RED", "Local"), values.get("identifier_str_mv"));
        assertEquals(List.of("https://example.org/1"), values.get("url"));
        assertEquals(profile.equals("vufind5_ibict") ? List.of("Revista") : List.of(),
                values.getOrDefault("source_reference_txt_mv", List.of()));
    }

    @Test
    void distinguishesQualifiersFromLanguagesAtBothDepths() throws Exception {
        var record = convert("""
                <dim:field mdschema="dc" element="title" lang="spa">Atlas</dim:field>
                <dim:field mdschema="dc" element="title" qualifier="alternative" lang="pt_BR">Mapa</dim:field>
                <dim:field mdschema="dc" element="publisher">Press</dim:field>
                <dim:field mdschema="dc" element="date" qualifier="issued">2018-05-28</dim:field>
                <dim:field mdschema="dc" element="identifier" qualifier="uri">https://example.org/1</dim:field>
                <dim:field mdschema="dc" element="language" qualifier="iso">spa</dim:field>
                <dim:field mdschema="dc" element="description" qualifier="abstract" lang="spa">Resumen</dim:field>
                <dim:field mdschema="local" element="code" qualifier="es" lang=" ">A1</dim:field>
                """);

        assertEquals(List.of("Atlas"), record.getFieldOcurrences("dc.title.spa"));
        assertEquals(List.of("Mapa"), record.getFieldOcurrences("dc.title.alternative.pt_BR"));
        assertEquals(List.of("Press"), record.getFieldOcurrences("dc.publisher.none"));
        assertEquals(List.of("2018-05-28"), record.getFieldOcurrences("dc.date.issued.none"));
        assertEquals(List.of("https://example.org/1"), record.getFieldOcurrences("dc.identifier.uri.none"));
        assertEquals(List.of("spa"), record.getFieldOcurrences("dc.language.iso.none"));
        assertEquals(List.of("Resumen"), record.getFieldOcurrences("dc.description.abstract.spa"));
        assertEquals(List.of("A1"), record.getFieldOcurrences("local.code.es.none"));
        assertEquals(List.of(ID), record.getFieldOcurrences("others:identifier"));
        assertEquals(List.of("2024-07-12T20:12:41Z"), record.getFieldOcurrences("others:lastModifyDate"));
    }

    @Test
    void preservesRepeatedValuesAndTheirOrderAcrossLanguageChanges() throws Exception {
        var record = convert("""
                <dim:field mdschema="dc" element="contributor" qualifier="author">Ana</dim:field>
                <dim:field mdschema="dc" element="contributor" qualifier="author">Luis</dim:field>
                <dim:field mdschema="dc" element="contributor" qualifier="author" lang="es">Juan</dim:field>
                <dim:field mdschema="dc" element="contributor" qualifier="author">Ana</dim:field>
                <dim:field mdschema="dc" element="contributor" qualifier="author"> </dim:field>
                """);

        assertEquals(List.of("Ana", "Luis", "Juan", "Ana"), record.getFieldOcurrences("dc.contributor.author.*"));
        assertEquals(List.of("Ana", "Luis", "Ana"), record.getFieldOcurrences("dc.contributor.author.none"));
        assertEquals(List.of("Ana", "Luis", "Juan", "Ana"), record.getFieldOcurrences("dc.contributor.author"));
        assertEquals(List.of(), record.getFieldOcurrences("dc.contributor.author:value"));
    }

    @Test
    void thesisFilterMatchesTheLanguageLevelProducedByDim() throws Exception {
        var record = convert("""
                <dim:field mdschema="dc" element="type" qualifier="driver">info:eu-repo/semantics/doctoralThesis</dim:field>
                """);
        assertEquals(List.of(), record.getFieldOcurrences("dc.type.driver:value"));
        assertTrue(FieldExpressionEvaluator.compileFilter("dc.type.driver=='info:eu-repo/semantics/doctoralThesis'")
                .test(record));
    }
}
