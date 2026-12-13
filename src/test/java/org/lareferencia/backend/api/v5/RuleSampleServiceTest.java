package org.lareferencia.backend.api.v5;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.lareferencia.backend.api.v5.RuleSampleService.Version.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.List;
import org.lareferencia.core.worker.validation.xpath.XPathRuleException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import org.lareferencia.core.worker.validation.RuleSerializer;
import org.lareferencia.core.worker.validation.ValidatorRuleSchemaService;
import org.springframework.context.support.StaticMessageSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.lareferencia.core.domain.Network;
import org.lareferencia.core.domain.NetworkSnapshot;
import org.lareferencia.core.domain.SnapshotStatus;
import org.lareferencia.core.metadata.IMetadataStore;
import org.lareferencia.core.repository.jpa.ValidatorRepository;
import org.lareferencia.core.repository.jpa.NetworkSnapshotRepository;
import org.lareferencia.core.worker.harvesting.HarvestingConfigurationStore;
import org.springframework.mock.env.MockEnvironment;
import org.lareferencia.core.repository.catalog.CatalogDatabaseManager;
import org.lareferencia.core.repository.catalog.OAIRecordCatalogRepository;
import org.lareferencia.core.repository.validation.RecordValidationRepository;
import org.lareferencia.core.repository.validation.ValidationDatabaseManager;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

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

    private ApiV5ManagementService management() {
        return management(null);
    }

    @Test void resourceLinkPreviewUsesFirstActiveRecordOnlyForAnUnspecifiedIdentifier() throws Exception {
        snapshot.setStatus(SnapshotStatus.HARVESTING_FINISHED_VALID);
        ReflectionTestUtils.setField(snapshot.getNetwork(), "id", 1L);
        var snapshots = mock(NetworkSnapshotRepository.class);
        when(snapshots.findById(1L)).thenReturn(java.util.Optional.of(snapshot));
        var harvests = mock(HarvestingConfigurationStore.class);
        when(harvests.storedSchema(any())).thenReturn("xoai");
        database("catalog", "UPDATE oai_record SET original_metadata_hash='second' WHERE id='2'");
        when(xml.getMetadata(any(), eq("before"))).thenReturn("<url>https://example.org/first</url>");
        when(xml.getMetadata(any(), eq("second"))).thenReturn("<url>https://example.org/second</url>");
        var controller = new ResourceLinkConfigurationController(
                new ResourceLinkService(new MockEnvironment(), harvests, samples), snapshots);
        var mvc = MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new ApiV5ExceptionHandler()).build();
        var draft = mapper.createObjectNode().put("snapshotId", 1L).put("networkId", 1L)
                .put("format", "xoai").put("xpath", "/url");
        String path = "/api/v5/resource-link-settings/preview";
        for (String identifier : java.util.Arrays.asList(null, "", "   ", " oai:test:1 ")) {
            if (identifier != null) draft.put("identifier", identifier);
            String expected = identifier == null || identifier.isBlank() ? "first" : "second";
            mvc.perform(post(path).accept(MediaType.APPLICATION_JSON).contentType(MediaType.APPLICATION_JSON).content(draft.toString()))
                    .andExpect(status().isOk()).andExpect(jsonPath("$[0]").value("https://example.org/" + expected));
        }
        draft.put("identifier", "oai:test:unknown");
        mvc.perform(post(path).accept(MediaType.APPLICATION_JSON).contentType(MediaType.APPLICATION_JSON).content(draft.toString()))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("SAMPLE_NOT_FOUND"));
    }

    private ApiV5ManagementService management(ValidatorRepository validators) {
        var schemas = new ValidatorRuleSchemaService();
        ReflectionTestUtils.setField(schemas, "messageSource", new StaticMessageSource());
        schemas.init();
        return new ApiV5ManagementService(null, null, validators, null, null, null, null, null,
                schemas, new RuleSerializer(), mapper, null, null);
    }

    private RulePreviewService previews() {
        return new RulePreviewService(samples, management(), store.toString());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '"', value = {
        "NOT campoMalEscrito|FIELD_EXPRESSION_OPERAND|campoMalEscrito|5",
        "dc.title=%'['|FIELD_EXPRESSION_REGEX|dc.title=%'['|1"
    })
    void invalidFieldExpressionsReportTheSameFragmentOnPreviewAndSave(
            String expression, String code, String fragment, int position) throws Exception {
        var validators = mock(ValidatorRepository.class);
        var profile = new org.lareferencia.core.domain.Validator();
        var stored = new org.lareferencia.core.domain.ValidatorRule();
        stored.setId(5L);
        String original = mapper.createObjectNode().put("expression", "dc.type=='book'").toString();
        stored.setJsonserialization(original);
        profile.getRules().add(stored);
        when(validators.findById(1L)).thenReturn(java.util.Optional.of(profile));
        var management = management(validators);
        var preview = new RuleSampleController(samples, new RulePreviewService(samples, management, store.toString()));
        var mvc = MockMvcBuilders.standaloneSetup(preview, new ApiV5ManagementController(management, mapper))
                .setControllerAdvice(new ApiV5ExceptionHandler()).build();

        var rule = mapper.createObjectNode().put("typeId", "validator--field-expression-validator-rule");
        rule.putObject("configuration").put("expression", expression);
        var run = rule.deepCopy().put("identifier", "oai:test:1").put("version", "ORIGINAL").put("hash", "before");
        var save = rule.deepCopy().put("name", "Draft");
        for (var request : List.of(post("/api/v5/rule-samples/snapshots/1/preview").content(run.toString()),
                post("/api/v5/validators/1/rules").content(save.toString()),
                put("/api/v5/validators/1/rules/5").content(save.toString()))) {
            mvc.perform(request.contentType(MediaType.APPLICATION_JSON))
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(jsonPath("$.field").value("expression"))
                    .andExpect(jsonPath("$.code").value(code))
                    .andExpect(jsonPath("$.parameters.fragment").value(fragment))
                    .andExpect(jsonPath("$.parameters.position").value(position));
        }
        assertEquals(1, profile.getRules().size());
        assertEquals(original, stored.getJsonserialization());
        verify(validators, never()).save(any());
        verify(validators, never()).flush();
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

    @Test void returnsExplanationAndOccurrenceReferencesForTheUnsavedDraft() throws Exception {
        snapshot.setStatus(SnapshotStatus.HARVESTING_FINISHED_VALID);
        when(xml.getMetadata(any(), eq("before"))).thenReturn("""
                <metadata><element name="dc"><element name="type"><element name="none">
                <field name="value">book</field></element></element></element></metadata>
                """);
        var config = mapper.createObjectNode().put("expression",
                "dc.type.*=='book' AND (dc.type.*=='article' OR NOT dc.editor.*=%'.+')");
        var draft = new RulePreviewService.Request("oai:test:1", ORIGINAL, "before",
                "validator--field-expression-validator-rule", config, true, "ONE_OR_MORE");
        var response = mapper.valueToTree(previews().run(1, draft));
        assertTrue(response.path("valid").asBoolean());
        assertEquals("AND", response.at("/explanation/label").asText());
        assertEquals(1, response.at("/explanation/children/1/children/0/values/offset").intValue());
        assertEquals("book", response.at("/occurrences/1/receivedValue").asText());
        assertFalse(response.at("/occurrences/1/valid").asBoolean());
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

    @Test void previewsXPathNodeSelectionAndSkippedRulesOnTheSameRecord() throws Exception {
        snapshot.setStatus(SnapshotStatus.HARVESTING_FINISHED_VALID);
        when(xml.getMetadata(any(), eq("before"))).thenReturn("<record><title>Title</title></record>");
        var config = mapper.createObjectNode().put("mode", "NODE_COUNT")
                .put("applyWhen", "boolean(/record)").put("expression", "/record/title");
        var request = new RulePreviewService.Request("oai:test:1", ORIGINAL, "before",
                "validator--xpath-validator-rule", config, true, "ONE_ONLY");
        var service = previews();
        var passed = (RulePreviewService.Validation) service.run(1, request);
        assertTrue(passed.valid());
        assertTrue(passed.applicable());
        assertEquals(1, passed.xpath().nodeCount());
        assertEquals(List.of("Title"), passed.xpath().sample());

        config.put("applyWhen", "false()");
        var skipped = (RulePreviewService.Validation) service.run(1, request);
        assertFalse(skipped.applicable());
        assertEquals(false, skipped.xpath().condition());
        assertNull(skipped.xpath().nodeCount());
        assertTrue(skipped.xpath().sample().isEmpty());
    }

    @Test void rejectsInvalidXPathBeforeSavingAndIdentifiesTheInputField() {
        var config = mapper.createObjectNode().put("mode", "BOOLEAN").put("applyWhen", "boolean(")
                .put("expression", "true()");
        var rule = new ApiV5Dtos.RuleRequest(null, "validator--xpath-validator-rule", null, "Title", null,
                true, "ONE_OR_MORE", null, config);
        var profile = new ApiV5Dtos.ValidatorRequest("Test profile", null, List.of(rule));
        var error = assertThrows(XPathRuleException.class, () -> management().createValidator(profile));
        var response = new ApiV5ExceptionHandler().ruleConfiguration(error);
        assertEquals(422, response.getStatusCode().value());
        assertEquals("applyWhen", response.getBody().getProperties().get("field"));
        assertEquals("XPATH_INVALID_EXPRESSION", response.getBody().getProperties().get("code"));
    }

    @Test void previewsOnlyTheConditionAgainstTheRequestedXmlVersion() throws Exception {
        database("validation", "CREATE TABLE record_validation (identifier_hash TEXT PRIMARY KEY, published_metadata_hash TEXT)",
                "INSERT INTO record_validation VALUES ('2','after')");
        when(xml.getMetadata(any(), eq("before"))).thenReturn("<record xmlns='urn:fixture'><type>book</type></record>");
        when(xml.getMetadata(any(), eq("after"))).thenReturn("<record xmlns='urn:fixture'><type>article</type></record>");
        var mvc = MockMvcBuilders.standaloneSetup(new RuleSampleController(samples, previews()))
                .setControllerAdvice(new ApiV5ExceptionHandler()).build();
        String path = "/api/v5/rule-samples/snapshots/1/preview-condition";
        var draft = mapper.createObjectNode().put("identifier", "oai:test:1").put("version", "ORIGINAL")
                .put("hash", "before").put("applyWhen", "/m:record/m:type = 'book'");
        draft.putObject("namespaces").put("m", "urn:fixture");
        mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(draft.toString()))
                .andExpect(status().isOk()).andExpect(content().json("{\"applies\":true}", JsonCompareMode.STRICT));

        draft.put("version", "PUBLISHED");
        mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(draft.toString()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SAMPLE_CHANGED"));
        draft.put("hash", "after");
        mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(draft.toString()))
                .andExpect(status().isOk()).andExpect(content().json("{\"applies\":false}", JsonCompareMode.STRICT));
    }

    @ParameterizedTest
    @CsvSource(value = {
            " | XPATH_CONDITION_REQUIRED",
            "boolean( | XPATH_INVALID_EXPRESSION",
            "boolean(/unknown:record) | XPATH_INVALID_EXPRESSION",
            "/record | XPATH_RESULT_TYPE"
    }, delimiter = '|')
    void identifiesErrorsInTheStandaloneCondition(String condition, String code) {
        snapshot.setStatus(SnapshotStatus.HARVESTING_FINISHED_VALID);
        var request = new RulePreviewService.ConditionRequest("oai:test:1", ORIGINAL, "before", condition, null);
        var error = assertThrows(XPathRuleException.class, () -> previews().previewCondition(1, request));
        assertEquals(code, error.getCode());
        assertEquals("applyWhen", error.getField());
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
