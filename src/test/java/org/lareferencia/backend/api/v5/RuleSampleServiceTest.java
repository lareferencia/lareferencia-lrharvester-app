package org.lareferencia.backend.api.v5;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.lareferencia.backend.api.v5.RuleSampleService.Version.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import org.lareferencia.core.worker.validation.RuleSerializer;
import org.lareferencia.core.worker.validation.ValidatorRuleSchemaService;
import org.springframework.context.support.StaticMessageSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lareferencia.core.domain.Network;
import org.lareferencia.core.domain.NetworkSnapshot;
import org.lareferencia.core.domain.SnapshotStatus;
import org.lareferencia.core.metadata.IMetadataStore;
import org.lareferencia.core.repository.catalog.CatalogDatabaseManager;
import org.lareferencia.core.repository.catalog.OAIRecordCatalogRepository;
import org.lareferencia.core.repository.validation.RecordValidationRepository;
import org.lareferencia.core.repository.validation.ValidationDatabaseManager;
import org.springframework.test.util.ReflectionTestUtils;

class RuleSampleServiceTest {
    @TempDir Path store;
    private RuleSampleService samples;
    private final IMetadataStore xml = mock(IMetadataStore.class);
    private final ObjectMapper mapper = new ObjectMapper();
    private final NetworkSnapshot snapshot = new NetworkSnapshot();

    @BeforeEach void setUp() throws Exception {
        var network = new Network();
        network.setAcronym("FIX");
        ReflectionTestUtils.setField(snapshot, "id", 1L);
        snapshot.setNetwork(network);
        snapshot.setStatus(SnapshotStatus.VALID);
        var entities = mock(EntityManager.class);
        when(entities.find(NetworkSnapshot.class, 1L)).thenReturn(snapshot);
        var databases = new CatalogDatabaseManager();
        var validation = new ValidationDatabaseManager();
        ReflectionTestUtils.setField(databases, "basePath", store.toString());
        ReflectionTestUtils.setField(validation, "basePath", store.toString());
        var catalog = new OAIRecordCatalogRepository();
        var records = new RecordValidationRepository();
        ReflectionTestUtils.setField(catalog, "dbManager", databases);
        ReflectionTestUtils.setField(records, "dbManager", validation);
        when(xml.getMetadata(any(), eq("before"))).thenReturn("<original/>");
        when(xml.getMetadata(any(), eq("after"))).thenReturn("<published/>");
        samples = new RuleSampleService(entities, catalog, records, xml);
        database("catalog", "CREATE TABLE oai_record (id TEXT PRIMARY KEY, identifier TEXT UNIQUE, datestamp TEXT, original_metadata_hash TEXT, deleted INTEGER)",
                "INSERT INTO oai_record VALUES ('0','removed',NULL,'before',1),('1','oai:test:10',NULL,'before',0),('2','oai:test:1',NULL,'before',0)");
    }

    private void database(String name, String... commands) throws Exception {
        Path directory = Files.createDirectories(store.resolve("FIX/snapshots/snapshot_1").resolve(name));
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + directory.resolve(name + ".db"));
                var statement = connection.createStatement()) {
            for (String command : commands) statement.execute(command);
        }
    }

    @Test void linksOriginalAndPublishedByStableKeyEvenAfterIdentifierRewrite() throws Exception {
        // Historical databases may have no deleted column.
        database("validation", "CREATE TABLE record_validation (identifier_hash TEXT PRIMARY KEY, identifier TEXT, published_metadata_hash TEXT)",
                "INSERT INTO record_validation VALUES ('2','renamed','after'),('1','oai:test:10','before')");
        assertEquals("oai:test:10", samples.sample(1, null, null).identifier());
        assertTrue(samples.sample(1, null, null).identical());
        assertEquals("<original/>", samples.sample(1, "oai:test:1", ORIGINAL).xml());
        assertEquals("<published/>", samples.sample(1, "oai:test:1", PUBLISHED).xml());
        assertThrows(ApiV5Exception.class, () -> samples.sample(1, "oai:test:", null));
        assertThrows(ApiV5Exception.class, () -> samples.sample(1, "removed", null));
    }

    @Test void originalAvailableBeforeValidationAndAfterPublicationTombstone() throws Exception {
        snapshot.setStatus(SnapshotStatus.HARVESTING_FINISHED_VALID);
        assertFalse(samples.sample(1, null, ORIGINAL).publishedAvailable());
        assertThrows(ApiV5Exception.class, () -> samples.sample(1, null, PUBLISHED));
        database("validation", "CREATE TABLE record_validation (identifier_hash TEXT PRIMARY KEY, published_metadata_hash TEXT, deleted INTEGER)",
                "INSERT INTO record_validation VALUES ('1','after',1)");
        snapshot.setStatus(SnapshotStatus.VALID);
        assertFalse(samples.sample(1, null, ORIGINAL).publishedAvailable());
        snapshot.setDeleted(true);
        assertThrows(ApiV5Exception.class, () -> samples.sample(1, null, ORIGINAL));
    }

    private RulePreviewService previews() {
        var schemas = new ValidatorRuleSchemaService();
        ReflectionTestUtils.setField(schemas, "messageSource", new StaticMessageSource());
        schemas.init();
        var management = new ApiV5ManagementService(null, null, null, null, null, null, null, null,
                schemas, new RuleSerializer(), mapper, null, null);
        return new RulePreviewService(samples, management, store.toString());
    }

    @Test void validatesThePublishedXmlWithTheUnsavedLimitsEvenForAnOptionalRule() throws Exception {
        database("validation", "CREATE TABLE record_validation (identifier_hash TEXT PRIMARY KEY, published_metadata_hash TEXT)",
                "INSERT INTO record_validation VALUES ('2','after')");
        when(xml.getMetadata(any(), eq("after"))).thenReturn("""
                <metadata><element name="dc"><element name="title"><element name="none">
                <field name="value">Test</field></element></element></element></metadata>
                """);
        var service = previews();
        var config = mapper.createObjectNode().put("fieldname", "dc.title.none").put("maxLength", 4);
        var draft = new RulePreviewService.Request("oai:test:1", PUBLISHED, "after",
                "validator--content-length-field-content-validator-rule", config, false, "ONE_OR_MORE");
        var pass = (RulePreviewService.Validation) service.run(1, draft);
        assertTrue(pass.valid());
        assertEquals("Test | 4", pass.occurrences().get(0).getReceivedValue());
        config.put("maxLength", 3);
        assertFalse(((RulePreviewService.Validation) service.run(1, draft)).valid());
        assertEquals("SAMPLE_CHANGED", assertThrows(ApiV5Exception.class,
                () -> samples.loadForPreview(1, "oai:test:1", PUBLISHED, "before")).getCode());
    }

    @Test void distinguishesMissingFieldsFromMetadataContainingTheLegacyMessage() throws Exception {
        snapshot.setStatus(SnapshotStatus.HARVESTING_FINISHED_VALID);
        when(xml.getMetadata(any(), eq("before"))).thenReturn("""
                <metadata><element name="dc"><element name="title"><element name="none">
                <field name="value">no_occurrences_found</field></element></element></element></metadata>
                """);
        var config = mapper.createObjectNode().put("fieldname", "dc.subject.none").put("regexString", "^accepted$");
        var draft = new RulePreviewService.Request("oai:test:1", ORIGINAL, "before",
                "validator--regex-field-content-validator-rule", config, false, "ONE_OR_MORE");
        var service = previews();
        var missing = mapper.valueToTree(service.run(1, draft)).at("/occurrences/0");
        assertEquals("NO_OCCURRENCES", missing.path("diagnostic").asText());
        assertEquals("no_occurrences_found", missing.path("receivedValue").asText());

        config.put("fieldname", "dc.title.none");
        var literal = mapper.valueToTree(service.run(1, draft)).at("/occurrences/0");
        assertFalse(literal.has("diagnostic"));
        assertEquals(missing.get("receivedValue"), literal.get("receivedValue"));
    }

    @Test void repeatedTransformationsAlwaysStartFromTheStoredXml() throws Exception {
        snapshot.setStatus(SnapshotStatus.HARVESTING_FINISHED_VALID);
        when(xml.getMetadata(any(), eq("before"))).thenReturn("<metadata/>");
        var config = mapper.createObjectNode().put("targetFieldName", "dc.subject.none").put("value", "preview only");
        var draft = new RulePreviewService.Request("oai:test:1", ORIGINAL, "before",
                "transformer--field-add-rule", config, null, null);
        var service = previews();
        var output = (RulePreviewService.Transformation) service.run(1, draft);
        assertTrue(output.xmlChanged());
        assertTrue(output.xml().contains(">preview only<"));
        assertEquals(output, service.run(1, draft));
        assertEquals("<metadata/>", samples.sample(1, "oai:test:1", ORIGINAL).xml());
    }
}
