package org.lareferencia.backend.api.v5;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
    private final DarkLevel1MetadataService builtIn = new DarkLevel1MetadataService();
    private final TransformerRepository repository = mock(TransformerRepository.class);
    private final RuleSerializer serializer = new RuleSerializer();
    private DarkL1TransformerService profiles;

    @BeforeEach void configureHarvester() {
        properties.setMetadataSchema("xoai");
        properties.setAuthorityId("test");
        var validator = new ValidationService();
        setField(validator, "serializer", serializer);
        profiles = new DarkL1TransformerService(repository, validator, builtIn);
    }

    private Long importPackagedBaseProfile() throws Exception {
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
        try (var input = getClass().getResourceAsStream("/transformers/dark-l1-base-v1.json")) {
            assertNotNull(input);
            return admin.importTransformer(json.readTree(input)).id();
        }
    }

    private Map<String, Object> transformXml(String xml) throws Exception {
        var profile = profiles.load(importPackagedBaseProfile());
        var record = OAIRecord.create(ID, null, "source", false);
        return profiles.transform(profile, new SnapshotMetadata(6L), record, new OAIRecordMetadata(ID, xml), null);
    }

    @Test void packagedRulesAcceptXmlWithOnlyATitleAndNoTarget() throws Exception {
        var result = transformXml("""
                <metadata><element name="dc">
                  <element name="title"><field name="value">Sólo un título</field></element>
                </element></metadata>
                """);
        assertEquals(Map.of("title", "Sólo un título"), result);
    }

    @Test void packagedRulesPrepareDeclaredAuthorsPublicationYearTypeAndRights() throws Exception {
        var result = transformXml("""
                <metadata><element name="dc">
                  <element name="title"><element name="none"><field name="value">Atlas</field></element></element>
                  <element name="creator"><field name="value">Ana|||0000</field></element>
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

    @Test void builtInMappingPreviewsAndSendsWithoutAuthorsOrYear() throws Exception {
        assertNull(properties.getL1TransformerId());
        assertPreviewsAndSends(Map.of("title", "Sólo un título",
                "alternate_identifiers", List.of(Map.of("schema", "oai", "value", ID))));
        verifyNoInteractions(repository);
    }

    private void assertPreviewsAndSends(Map<String, Object> expectedL1) throws Exception {
        var payloads = new DarkStagePayloadService(properties, new DarkOriginalMetadataTransformerService(),
                new UrlExtractionService(), builtIn, profiles);
        var snapshot = new SnapshotMetadata(6L);
        var snapshots = mock(ISnapshotStore.class);
        when(snapshots.getSnapshotMetadata(6L)).thenReturn(snapshot);
        var xmlStore = mock(IMetadataStore.class);
        when(xmlStore.getMetadata(snapshot, "source")).thenReturn(XML);
        var catalog = mock(CatalogDatabaseManager.class);
        var network = new Network();
        network.setAttributes(Map.of("ark_naan", "12345"));
        var rows = mock(DarkTrackingRepository.class);
        var tracked = new DarkTrackingRecord();
        tracked.setId(DarkTrackingRecordId.of("12345", ID));
        tracked.setArk(ARK);
        tracked.setState(DarkTrackingState.RESERVED);
        when(rows.findById(tracked.getId())).thenReturn(Optional.of(tracked));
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
        assertEquals(XML, preview.originalMetadata());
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
            invokeMethod(worker, "configureAttemptTransactions", mock(PlatformTransactionManager.class));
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
            invokeMethod(worker, "preRun");
            worker.prePage();
            worker.processItem(OAIRecord.create(ID, null, "source", false));
            worker.postPage();

            assertNotNull(received.get(), "Expected a metadata PUT to the test minter");
            JsonNode sent = json.readTree(received.get());
            assertEquals(json.valueToTree(preview.minimalMetadata()), sent.get("minimal_metadata"));
            assertEquals(preview.targetUrl(), sent.get("target").asText());
            assertEquals(preview.originalMetadata(), sent.get("original_metadata").asText());
            assertEquals(preview.payloadBytes().intValue(), received.get().length);
            assertEquals(DarkTrackingState.PUBLISHED, tracked.getState());
        } finally {
            minter.stop(0);
        }
    }
}
