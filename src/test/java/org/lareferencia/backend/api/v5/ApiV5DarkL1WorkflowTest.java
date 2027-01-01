package org.lareferencia.backend.api.v5;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lareferencia.contrib.dark.client.DarkMinterClient;
import org.lareferencia.contrib.dark.domain.DarkTrackingRecord;
import org.lareferencia.contrib.dark.domain.DarkTrackingRecordId;
import org.lareferencia.contrib.dark.domain.DarkTrackingState;
import org.lareferencia.contrib.dark.repositories.DarkTrackingRepository;
import org.lareferencia.contrib.dark.services.*;
import org.lareferencia.contrib.dark.worker.DarkManualRunningContext;
import org.lareferencia.contrib.dark.worker.DarkStageWorker;
import org.lareferencia.core.domain.Network;
import org.lareferencia.core.domain.Transformer;
import org.lareferencia.core.metadata.IMetadataStore;
import org.lareferencia.core.metadata.ISnapshotStore;
import org.lareferencia.core.metadata.OAIRecordMetadata;
import org.lareferencia.core.metadata.SnapshotMetadata;
import org.lareferencia.core.repository.catalog.CatalogDatabaseManager;
import org.lareferencia.core.repository.catalog.OAIRecord;
import org.lareferencia.core.repository.jpa.TransformerRepository;
import org.lareferencia.core.service.validation.ValidationService;
import org.lareferencia.core.worker.validation.RuleSerializer;
import org.lareferencia.core.worker.validation.ValidatorRuleSchemaService;
import org.springframework.context.support.StaticMessageSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.PlatformTransactionManager;

import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.util.ReflectionTestUtils.*;

class ApiV5DarkL1WorkflowTest {
    private static final String ID = "oai:test:1";
    private static final String ARK = "ark:12345/l1";
    private static final String XML = """
            <metadata><element name="dc">
              <element name="title"><element name="none"><field name="value">Sólo un título</field></element></element>
              <element name="identifier"><field name="value">https://repository.example/item/1</field></element>
            </element></metadata>
            """;

    private final ObjectMapper json = new ObjectMapper();
    private final DarkProperties properties = new DarkProperties();
    private final DarkLevel1MetadataService outputReader = new DarkLevel1MetadataService();
    private final TransformerRepository repository = mock(TransformerRepository.class);
    private final RuleSerializer serializer = new RuleSerializer();
    private DarkL1TransformerService profiles;

    @BeforeEach void configureHarvester() {
        properties.setAuthorityId("test");
        var validator = new ValidationService();
        setField(validator, "serializer", serializer);
        profiles = new DarkL1TransformerService(repository, validator, outputReader);
    }

    private Long importPackagedBaseProfile() throws Exception {
        return importProfile("dark-l1-base-v1.json");
    }

    private Long importProfile(String filename) throws Exception {
        var schemas = new ValidatorRuleSchemaService();
        setField(schemas, "messageSource", new StaticMessageSource());
        schemas.init();
        var admin = new ApiV5ManagementService(null, null, null, repository, null, null, null, null,
                schemas, serializer, json, null, null);
        when(repository.save(any(Transformer.class))).thenAnswer(call -> {
            Transformer imported = call.getArgument(0);
            imported.setId(42L);
            when(repository.findById(42L)).thenReturn(Optional.of(imported));
            return imported;
        });
        try (var input = getClass().getResourceAsStream("/transformers/" + filename)) {
            assertNotNull(input);
            return admin.importTransformer(json.readTree(input)).id();
        }
    }

    private Map<String, Object> transformXml(String xml) throws Exception {
        var profile = profiles.load(importPackagedBaseProfile());
        var record = OAIRecord.create(ID, null, "source", false);
        return profiles.transform(profile, new SnapshotMetadata(6L), record, new OAIRecordMetadata(ID, xml));
    }

    @Test void dictionariesFillMissingTypesWithoutOverridingKnownConcepts() throws Exception {
        var profile = profiles.load(importPackagedBaseProfile());
        var record = OAIRecord.create(ID, null, "source", false);
        var snapshot = new SnapshotMetadata(6L);
        var input = new OAIRecordMetadata(ID, XML);
        input.addFieldOcurrence("dc.type.por", "Artigo de evento");
        input.addFieldOcurrence("dc.rights.none", "Acesso aberto");
        var result = profiles.transform(profile, snapshot, record, input);
        assertEquals("http://purl.org/coar/resource_type/c_5794", result.get("resource_type"));
        assertEquals("http://purl.org/coar/access_right/c_abf2", result.get("rights"));

        var mixed = new OAIRecordMetadata(ID, XML);
        mixed.addFieldOcurrence("dc.type.none", "Videograbación");
        mixed.addFieldOcurrence("dc.type.driver", "info:eu-repo/semantics/bachelorThesis");
        assertEquals("http://purl.org/coar/resource_type/c_7a1f",
                profiles.transform(profile, snapshot, record, mixed).get("resource_type"));

        var unknown = new OAIRecordMetadata(ID, XML);
        unknown.addFieldOcurrence("dc.type.none", "Archivos comprimidos");
        assertFalse(profiles.transform(profile, snapshot, record, unknown).containsKey("resource_type"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", ".none", ".spa"})
    void fallsBackToEditionThenCitationOnlyForAnUnambiguousYear(String suffix) throws Exception {
        var profile = profiles.load(importPackagedBaseProfile());
        var record = OAIRecord.create(ID, null, "source", false);
        var snapshot = new SnapshotMetadata(6L);
        for (String[] sample : List.of(
                new String[]{"2017", "Año 2019", "Autor (2018).", "2017"},
                new String[]{"%0-%12-%01", "Núm. 39, Año 2019:", "Autor (2018).", "2019"},
                new String[]{"252", "Núm. 2022", "Autor (2018).", "2018"},
                new String[]{"23-02-14", "Año 2019 / 2020", "Autor (2018) y (2019)", ""})) {
            var input = new OAIRecordMetadata(ID, XML);
            input.addFieldOcurrence("dc.date.issued" + suffix, sample[0]);
            input.addFieldOcurrence("dc.relation.citationedition" + suffix, sample[1]);
            input.addFieldOcurrence("dc.identifier.citation" + suffix, sample[2]);
            input.addFieldOcurrence("dc.date.accessioned", "2024");
            input.addFieldOcurrence("dc.rights", "Copyright 2023");
            var result = profiles.transform(profile, snapshot, record, input);
            assertEquals(sample[3], result.getOrDefault("year", "").toString());
        }
    }

    @Test void openAireProfileUsesNativeFieldsAndPreservesDepositXml() throws Exception {
        var payloads = new DarkStagePayloadService(properties,
                new UrlExtractionService(), outputReader, profiles);
        var profile = profiles.load(importProfile("dark-l1-xoai-openaire.json"));
        String xml = """
                <metadata><element name="datacite">
                  <element name="titles"><element name="title"><field name="value">Native title</field></element></element>
                  <element name="identifier"><field name="value">https://hdl.handle.net/123/45</field></element>
                  <element name="rights"><field name="rightsURI">http://purl.org/coar/access_right/c_abf2</field></element>
                </element>
                <element name="oaire"><element name="resourceType">
                  <field name="uri">http://purl.org/coar/resource_type/c_bdcc</field>
                </element></element>
                <element name="dc">
                  <element name="publisher"><field name="value">Press</field></element>
                  <element name="language"><field name="value">por</field></element>
                </element></metadata>
                """;
        var request = payloads.prepare(new DarkStagePayloadService.Profile(profile, null), new SnapshotMetadata(6L), OAIRecord.create(ID, null, "source", false),
                xml, "xoai_openaire");
        var packaged = payloads.prepare(payloads.loadProfile(null, "xoai_openaire"), new SnapshotMetadata(6L),
                OAIRecord.create(ID, null, "source", false), xml, "xoai_openaire");
        assertEquals(request.getMinimalMetadata(), packaged.getMinimalMetadata());
        assertEquals(request.getTarget(), packaged.getTarget());
        assertEquals("http://purl.org/coar/resource_type/c_bdcc", request.getMinimalMetadata().get("resource_type"));
        assertEquals("http://purl.org/coar/access_right/c_abf2", request.getMinimalMetadata().get("rights"));
        assertEquals("pt", request.getMinimalMetadata().get("language"));
        assertEquals("Press", request.getMinimalMetadata().get("publisher"));
        assertEquals("Native title", request.getMinimalMetadata().get("title"));
        assertEquals("https://hdl.handle.net/123/45", request.getTarget());
        assertEquals(xml, request.getOriginalMetadata());
        assertEquals("xoai_openaire", request.getMetadataSchema());
    }

    @Test void packagedProfileSelectsTheLandingPageAndKeepsTheDoi() throws Exception {
        var payloads = new DarkStagePayloadService(properties,
                new UrlExtractionService(), outputReader, profiles);
        var profile = profiles.load(importPackagedBaseProfile());
        var record = OAIRecord.create(ID, null, "source", false);
        var snapshot = new SnapshotMetadata(6L);
        String input = XML.replace("<element name=\"identifier\">", """
                <element name="identifier">
                  <element name="doi"><field name="value">https://doi.org/10.1234/abc</field></element>
                  <element name="uri"><field name="value">https://repo.org/handle/1/2</field></element>
                """);
        var request = payloads.prepare(new DarkStagePayloadService.Profile(profile, null), snapshot, record, input, "xoai");
        var packaged = payloads.prepare(payloads.loadProfile(null, "xoai"), new SnapshotMetadata(6L),
                OAIRecord.create(ID, null, "source", false), input, "xoai");
        assertEquals(request.getMinimalMetadata(), packaged.getMinimalMetadata());
        assertEquals(request.getTarget(), packaged.getTarget());
        assertEquals("https://repo.org/handle/1/2", request.getTarget());
        assertEquals(input, request.getOriginalMetadata());
        assertEquals("xoai", request.getMetadataSchema());
        var identifiers = (List<?>) request.getMinimalMetadata().get("alternate_identifiers");
        assertTrue(identifiers.contains(Map.of("schema", "doi", "value", "10.1234/abc")));
        assertTrue(identifiers.contains(Map.of("schema", "handle", "value", "hdl:1/2")));
    }

    @Test void invalidTargetFallsBackEvenWhenTheProfileRemovesTheIdentifier() throws Exception {
        var payloads = new DarkStagePayloadService(properties,
                new UrlExtractionService(), outputReader, profiles);
        var profile = mock(org.lareferencia.core.worker.validation.ITransformer.class);
        when(profile.transform(any(), any(), any())).thenAnswer(call -> {
            OAIRecordMetadata working = call.getArgument(2);
            working.removeFieldOcurrence("dc.identifier");
            working.addFieldOcurrence("dark.title", "Atlas");
            working.addFieldOcurrence("dark.target", "https://");
            return true;
        });
        var request = payloads.prepare(new DarkStagePayloadService.Profile(profile, profiles.packaged("xoai")), new SnapshotMetadata(6L),
                OAIRecord.create(ID, null, "source", false), XML, "xoai");
        assertEquals("https://repository.example/item/1", request.getTarget());
    }

    @Test void packagedRulesAcceptXmlWithOnlyATitleAndNoTarget() throws Exception {
        var result = transformXml("""
                <metadata><element name="dc">
                  <element name="title"><field name="value">Sólo un título</field></element>
                </element></metadata>
                """);
        assertEquals(Map.of("title", "Sólo un título"), result);
    }

    @Test void packagedRulesPreferDirectTitleAndExcludeAccessionDateAndVersion() throws Exception {
        var result = transformXml("""
                <metadata><element name="dc">
                  <element name="title">
                    <element name="alternative"><field name="value">Alternative</field></element>
                    <field name="value">Atlas</field>
                  </element>
                  <element name="date"><element name="accessioned"><field name="value">2024</field></element></element>
                  <element name="type"><element name="version"><field name="value">article</field></element></element>
                </element></metadata>
                """);
        assertEquals(Map.of("title", "Atlas"), result);
    }

    @Test void packagedRulesPrepareDeclaredAuthorsPublicationYearTypeAndRights() throws Exception {
        var result = transformXml("""
                <metadata><element name="dc">
                  <element name="title"><element name="none"><field name="value">Atlas</field></element></element>
                  <element name="creator">
                    <element name="pt_BR"><field name="value">Ana|||0000</field></element>
                    <element name="ID"><field name="value">1234</field></element>
                  </element>
                  <element name="contributor">
                    <element name="corpauthor"><field name="value">Instituto</field></element>
                    <element name="editor"><field name="value">Editor</field></element>
                  </element>
                  <element name="date">
                    <element name="accessioned"><field name="value">2026-03-01</field></element>
                    <element name="issued"><field name="value">2018-07-01</field></element>
                  </element>
                  <element name="type">
                    <element name="driver"><field name="value">info:eu-repo/semantics/book</field></element>
                    <element name="version"><field name="value">publishedVersion</field></element>
                  </element>
                  <element name="rights">
                    <element name="none"><field name="value">Instituto</field></element>
                    <element name="uri"><field name="value">https://creativecommons.org/licenses/by/4.0/</field></element>
                  </element>
                </element></metadata>
                """);
        assertEquals(Map.of("title", "Atlas", "authors", List.of("Ana", "Instituto"), "year", 2018,
                "resource_type", "http://purl.org/coar/resource_type/c_2f33",
                "rights", "https://creativecommons.org/licenses/by/4.0/"), result);
    }

    @Test void importsBaseProfileAndSendsExactlyThePreviewedTitleOnlyL1() throws Exception {
        properties.getStage().setL1TransformerId(importPackagedBaseProfile());
        assertPreviewsAndSends(Map.of("title", "Sólo un título"));
    }

    @Test void convertsOnlyL2WithTheRegisteredOpenAireCrosswalk() throws Exception {
        var formats = new org.lareferencia.core.metadata.MDFormatTransformerService();
        formats.setTransformers(List.of(new org.lareferencia.core.metadata.XsltMDFormatTransformer(
                "xoai", "xoai_openaire", "config/mdfcrosswalks/xoai2xoai_openaire.xsl")));
        var crosswalks = new DarkCrosswalks(formats);
        assertEquals(Map.of("xoai", List.of("xoai_openaire")), crosswalks.available());
        assertFalse(crosswalks.supports("xoai", "vufind5"));
        properties.getStage().setL2FormatsBySchema(Map.of("xoai", "xoai_openaire"));
        assertPreviewsAndSends(Map.of("title", "Sólo un título"), crosswalks);
    }

    @Test void defaultTemplatePreviewsAndSendsWithoutAuthorsOrYear() throws Exception {
        assertNull(properties.getL1TransformerId());
        assertPreviewsAndSends(Map.of("title", "Sólo un título"));
        verifyNoInteractions(repository);
    }

    private void assertPreviewsAndSends(Map<String, Object> expectedL1) throws Exception {
        assertPreviewsAndSends(expectedL1, null);
    }

    private void assertPreviewsAndSends(Map<String, Object> expectedL1, DarkCrosswalks crosswalks) throws Exception {
        var payloads = new DarkStagePayloadService(properties,
                new UrlExtractionService(), outputReader, profiles);
        var snapshot = new SnapshotMetadata(6L);
        var snapshots = mock(ISnapshotStore.class);
        when(snapshots.getSnapshotMetadata(6L)).thenReturn(snapshot);
        var xmlStore = mock(IMetadataStore.class);
        setField(payloads, "crosswalks", crosswalks);
        String input = crosswalks == null ? XML : XML.replace("<metadata>", "<metadata xmlns='http://www.lyncode.com/xoai'>");
        when(xmlStore.getMetadata(snapshot, "source")).thenReturn(input);
        var catalog = mock(CatalogDatabaseManager.class);
        var network = new Network();
        network.setAttributes(Map.of("ark_naan", "12345"));
        var rows = mock(DarkTrackingRepository.class);
        var tracked = new DarkTrackingRecord();
        tracked.setId(DarkTrackingRecordId.of("12345", ID));
        tracked.setArk(ARK);
        tracked.setState(DarkTrackingState.RESERVED);
        when(rows.findById(tracked.getId())).thenReturn(Optional.of(tracked));
        when(rows.findByIdArkNaanAndIdOaiIdIn("12345", List.of(ID))).thenReturn(List.of(tracked));
        when(rows.findByIdArkNaanAndIdOaiId("12345", ID)).thenReturn(Optional.of(tracked));
        var ds = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "");
        var db = new JdbcTemplate(ds);
        db.execute("create table oai_record(id varchar, identifier varchar, datestamp varchar, original_metadata_hash varchar, deleted int)");
        db.update("insert into oai_record values ('1', ?, null, 'source', 0)", ID);
        when(catalog.getDataSource(6L)).thenReturn(ds);

        var preview = new DarkPreviewService(snapshots, catalog, xmlStore, properties, payloads, rows)
                .preview(network, 6L, List.of(ID)).get(0);
        assertTrue(preview.valid(), preview.error());
        assertEquals(expectedL1, preview.minimalMetadata());
        assertEquals("https://repository.example/item/1", preview.targetUrl());
        if (crosswalks == null) {
            assertEquals(XML, preview.originalMetadata());
            assertNull(preview.sourceXml());
        } else {
            assertEquals(input, preview.sourceXml());
            assertEquals("xoai_openaire", preview.metadataSchema());
            assertTrue(preview.originalMetadata().contains("datacite"));
            assertTrue(preview.originalMetadata().contains("Sólo un título"));
            assertFalse(preview.originalMetadata().contains("name=\"dark\""));
        }
        verify(rows, never()).save(any());

        var received = new AtomicReference<byte[]>();
        var minter = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        minter.createContext("/api/v1/arks/" + ARK, exchange -> {
            if ("PUT".equals(exchange.getRequestMethod())) received.set(exchange.getRequestBody().readAllBytes());
            byte[] response = json.writeValueAsBytes(Map.of("ark", ARK, "state", received.get() == null ? "R" : "P"));
            exchange.sendResponseHeaders(200, response.length);
            try (var out = exchange.getResponseBody()) { out.write(response); }
        });
        minter.start();
        try {
            properties.getMinter().setBaseUrl("http://127.0.0.1:" + minter.getAddress().getPort());
            var worker = new DarkStageWorker();
            var transactions = mock(PlatformTransactionManager.class);
            invokeMethod(worker, "configureAttemptTransactions", transactions);
            setField(worker, "transactionManager", transactions);
            setField(worker, "runningContext", new DarkManualRunningContext("command", network, 6L,
                    "admin", DarkManualRunningContext.Action.STAGE, List.of(ID)));
            setField(worker, "snapshotStore", snapshots);
            setField(worker, "metadataStore", xmlStore);
            setField(worker, "catalogDatabaseManager", catalog);
            setField(worker, "darkProperties", properties);
            setField(worker, "darkNetworkSettingsResolver", new DarkNetworkSettingsResolver());
            setField(worker, "payloads", payloads);
            setField(worker, "darkTrackingRepository", rows);
            setField(worker, "darkMinterClient", new DarkMinterClient(properties, null, mock(DarkAttemptTracking.class)));
            worker.run();
            verify(rows).findByIdArkNaanAndIdOaiIdIn("12345", List.of(ID));

            assertNotNull(received.get(), "Expected a metadata PUT to the test minter");
            JsonNode sent = json.readTree(received.get());
            assertEquals(json.valueToTree(preview.minimalMetadata()), sent.get("minimal_metadata"));
            assertEquals(preview.targetUrl(), sent.get("target").asText());
            assertEquals(preview.metadataSchema(), sent.get("metadata_schema").asText());
            assertEquals(preview.originalMetadata(), sent.get("original_metadata").asText());
            assertEquals(preview.payloadBytes().intValue(), received.get().length);
            assertEquals(DarkTrackingState.PUBLISHED, tracked.getState());
        } finally {
            minter.stop(0);
        }
    }
}
