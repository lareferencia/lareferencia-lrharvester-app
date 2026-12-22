package org.lareferencia.backend.integration;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.StringReader;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import javax.xml.parsers.DocumentBuilderFactory;

import org.apache.solr.client.solrj.SolrQuery;
import org.apache.solr.client.solrj.impl.HttpSolrClient;
import org.apache.solr.client.solrj.request.schema.FieldTypeDefinition;
import org.apache.solr.client.solrj.request.schema.SchemaRequest;
import org.apache.solr.common.SolrInputDocument;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.lareferencia.backend.api.v5.ApiV5IndexingProfileController;
import org.lareferencia.backend.api.v5.ApiV5NetworkActionService;
import org.lareferencia.backend.api.v5.ApiV5ExceptionHandler;
import org.lareferencia.backend.api.v5.ApiV5WorkerConfigurationController;
import org.lareferencia.core.task.NetworkActionConfigurationService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import org.lareferencia.backend.app.MainApp;
import org.lareferencia.backend.api.v5.ApiV5NetworkSummaryService;
import org.lareferencia.core.domain.Network;
import org.lareferencia.core.domain.NetworkSnapshot;
import org.lareferencia.core.domain.SnapshotIndexStatus;
import org.lareferencia.core.domain.SnapshotStatus;
import org.lareferencia.core.embedding.IEmbeddingService;
import org.lareferencia.core.metadata.IMDFormatTransformer;
import org.lareferencia.core.metadata.IMetadataStore;
import org.lareferencia.core.metadata.MDFormatTransformerService;
import org.lareferencia.core.metadata.SnapshotMetadata;
import org.lareferencia.core.repository.jpa.NetworkRepository;
import org.lareferencia.core.repository.jpa.NetworkSnapshotRepository;
import org.lareferencia.core.repository.validation.RecordValidationRepository;
import org.lareferencia.core.repository.validation.ValidationDatabaseManager;
import org.lareferencia.core.repository.validation.ValidationRecord;
import org.lareferencia.core.service.management.SnapshotIndexingService;
import org.lareferencia.core.service.validation.ValidationManifestStore;
import org.lareferencia.core.service.validation.ValidatorFingerprint;
import org.lareferencia.core.task.ApplicationActionCatalogService;
import org.lareferencia.core.task.ApplicationActionPolicyException;
import org.lareferencia.core.task.ApplicationWorkerConfigurationService;
import org.lareferencia.core.task.NetworkAction;
import org.lareferencia.core.task.NetworkActionkManager;
import org.lareferencia.core.worker.NetworkRunningContext;
import org.lareferencia.core.worker.indexing.IndexerWorker;
import org.lareferencia.core.worker.validation.RuleConfigurationException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.xml.sax.InputSource;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@TestPropertySource(properties = "spring.jpa.hibernate.ddl-auto=update")
@SpringBootTest(classes = { MainApp.class,
        SemanticIndexerPipelineIntegrationTest.TestConfig.class }, properties = {
                "spring.main.allow-bean-definition-overriding=true"
        })
public class SemanticIndexerPipelineIntegrationTest extends BaseIntegrationTest {

    @TestConfiguration
    static class TestConfig {
        @Bean
        @Primary
        public MDFormatTransformerService metadataTransformerServiceMock() {
            return mock(MDFormatTransformerService.class);
        }
    }

    @Autowired
    private NetworkSnapshotRepository snapshotRepository;

    @Autowired
    private NetworkActionkManager networkActionManager;

    @Autowired
    private ValidationDatabaseManager validationDatabaseManager;

    @Autowired
    private IMetadataStore metadataStore;

    @Autowired
    private NetworkRepository networkRepository;

    @Autowired
    private RecordValidationRepository validationRepository;

    @Autowired
    private ApplicationActionCatalogService actionCatalog;

    @Autowired private ApplicationContext context;
    @Autowired private SnapshotIndexingService indexing;
    @Autowired private ApplicationWorkerConfigurationService workers;
    @Autowired private ApiV5NetworkSummaryService summaries;
    @Autowired private ValidationManifestStore manifests;

    private NetworkSnapshot snapshot;

    private static final String TITLE = "Semantic indexing integration fixture title";

    @MockitoBean
    private IEmbeddingService embeddingService;

    @Autowired
    private MDFormatTransformerService metadataTransformerService;

    @BeforeEach
    void setUp() throws Exception {
        Network network = new Network();
        network.setAcronym("TEST" + UUID.randomUUID().toString().substring(0, 8));
        network.setName("Semantic integration test");
        network.setInstitutionName("Test institution");
        network.setAttributes(new HashMap<>());
        network.getProperties().put("INDEX_SEMANTIC", true);
        network = networkRepository.saveAndFlush(network);
        ObjectNode actionConfiguration = (ObjectNode) actionCatalog
                .require("legacy", "SEMANTIC_INDEXING_ACTION").getConfiguration().deepCopy();
        actionCatalog.replace("legacy", "SEMANTIC_INDEXING_ACTION", true, actionConfiguration, "test");
        networkActionManager.reconcileNetwork(network);

        snapshot = new NetworkSnapshot();
        snapshot.setNetwork(network);
        snapshot.setStatus(SnapshotStatus.VALID);
        snapshot.setEndTime(LocalDateTime.now());
        snapshot.setSize(1);
        snapshot.setValidSize(1);
        snapshot = snapshotRepository.saveAndFlush(snapshot);
        SnapshotMetadata metadata = new SnapshotMetadata(snapshot);

        String xmlContent = "<metadata><element name=\"dc\"><element name=\"title\">"
                + "<element name=\"none\"><field name=\"value\">" + TITLE
                + "</field></element></element></element></metadata>";
        String hash = metadataStore.storeAndReturnHash(metadata, xmlContent);
        validationDatabaseManager.initializeSnapshot(metadata, Collections.emptyList());
        validationRepository.registerRuleIds(snapshot.getId(), Collections.emptyList());
        String identifier = "oai:test:semantic-fixture";
        String identifierHash = org.lareferencia.core.repository.catalog.OAIRecord.generateIdFromIdentifier(identifier);
        ValidationRecord record = new ValidationRecord(identifierHash, identifier, LocalDateTime.now(),
                true, false, hash, Collections.emptyMap());
        validationRepository.insertBatch(snapshot.getId(), List.of(record));

        setupMocks();
    }

    @BeforeAll
    static void configureSolr() throws Exception {
        // Declare the fields needed by this integration against Solr's default
        // configset. Production schema and external embedding APIs are independent.
        try (HttpSolrClient client = solrClient()) {
            FieldTypeDefinition vectorType = new FieldTypeDefinition();
            vectorType.setAttributes(Map.of("name", "test_vector_type", "class", "solr.DenseVectorField",
                    "vectorDimension", 768, "similarityFunction", "cosine"));
            new SchemaRequest.AddFieldType(vectorType).process(client);
            new SchemaRequest.AddField(Map.of("name", "test_vector", "type", "test_vector_type",
                    "stored", true, "indexed", true)).process(client);
            for (String field : List.of("network_acronym_str", "item.collections")) {
                new SchemaRequest.AddField(Map.of("name", field, "type", "string",
                        "stored", true, "indexed", true)).process(client);
            }
        }
    }

    private void setupMocks() throws Exception {
        // Return a mock vector matching the configured embedding dimension
        List<Float> mockVector = Collections.nCopies(768, 0.1f);
        when(embeddingService.embed(anyString())).thenReturn(Optional.of(mockVector));
        when(embeddingService.getEmbeddingDimension()).thenReturn(768);

        IMDFormatTransformer mockTrf = mock(IMDFormatTransformer.class);
        when(mockTrf.transform(any())).thenReturn(DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(new InputSource(new StringReader("<doc><field name=\"id\">semantic-fixture</field></doc>"))));
        when(metadataTransformerService.getMDTransformer(any(), any())).thenReturn(mockTrf);
    }

    private static HttpSolrClient solrClient() {
        return new HttpSolrClient.Builder("http://" + solr.getHost() + ":"
                + solr.getMappedPort(8983) + "/solr/biblio").build();
    }

    private HttpSolrClient createCollection(String name) throws Exception {
        var create = solr.execInContainer("solr", "create", "-c", name);
        assertEquals(0, create.getExitCode(), create.getStderr());
        var client = new HttpSolrClient.Builder("http://" + solr.getHost() + ":"
                + solr.getMappedPort(8983) + "/solr/" + name).build();
        new SchemaRequest.AddField(Map.of("name", "network_acronym_str", "type", "string",
                "stored", true, "indexed", true)).process(client);
        return client;
    }

    private void enableFrontendActions(Network network) {
        for (String action : List.of("FRONTEND_INDEXING_ACTION", "FRONTEND_DELETE_ACTION")) {
            actionCatalog.replace("legacy", action, true, actionCatalog.require("legacy", action).getConfiguration(), "test");
        }
        networkActionManager.reconcileNetwork(network);
    }

    @Test
    void frontendActionsShareTheConfiguredCollectionAndPreserveOtherNetworks() throws Exception {
        Network network = snapshot.getNetwork();
        String acronym = network.getAcronym();
        var transformer = metadataTransformerService.getMDTransformer(network.getMetadataStoreSchema(), "vufind5");
        when(transformer.transformToString(any())).thenReturn("<doc><field name='id'>" + acronym
                + "</field><field name='network_acronym_str'>" + acronym + "</field></doc>");
        enableFrontendActions(network);
        assertFalse(workers.isAvailable("legacy", "frontendDeleteWorker"));
        var original = (ObjectNode) workers.configuration("legacy", "frontendIndexer");
        assertFalse(original.has("executeIndexing"));
        assertFalse(original.has("executeDeletion"));

        // Override only the global publisher. The XML default remains a separate control collection.
        try (var control = solrClient(); var target = createCollection("frontend")) {
            workers.replace("legacy", "frontendIndexer", original.deepCopy().put("solrUrl", target.getBaseURL()), "test");
            addControlDocument(control, acronym);
            addControlDocument(target, acronym + "OTHER");
            var query = new SolrQuery("network_acronym_str:" + acronym);
            networkActionManager.executeAction("FRONTEND_INDEXING_ACTION", false, network);
            await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
                assertEquals(SnapshotIndexStatus.INDEXED, indexing.workerStatus(snapshot.getId(), "frontendIndexerWorker"));
                assertEquals(1L, target.query(query).getResults().getNumFound());
            });
            networkActionManager.executeAction("FRONTEND_DELETE_ACTION", false, network);
            await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
                assertEquals(0L, target.query(query).getResults().getNumFound());
                assertEquals(SnapshotIndexStatus.UNKNOWN, indexing.workerStatus(snapshot.getId(), "frontendIndexerWorker"));
            });
            assertEquals(1L, target.query(new SolrQuery("id:" + acronym + "OTHER")).getResults().getNumFound());
            assertEquals(1L, control.query(query).getResults().getNumFound());
        } finally {
            workers.replace("legacy", "frontendIndexer", original, "test");
        }
    }

    @Test
    void distinctLegacyDeleteDestinationRemainsActiveUntilAligned() throws Exception {
        Network network = snapshot.getNetwork();
        enableFrontendActions(network);
        String acronym = network.getAcronym();
        var original = (ObjectNode) workers.configuration("legacy", "frontendIndexer");
        var oldDelete = new NetworkAction();
        oldDelete.setName("FRONTEND_DELETE_ACTION");
        oldDelete.setWorkers(List.of("frontendDeleteWorker"));
        var earlierActions = networkActionManager.getActions().stream()
                .map(action -> action.getName().equals(oldDelete.getName()) ? oldDelete : action).toList();
        workers.reconcile("legacy", earlierActions, "old-installation");
        var oldSettings = (ObjectNode) workers.configuration("legacy", "frontendDeleteWorker");
        try (var publisher = solrClient(); var previous = createCollection("previous")) {
            workers.replace("legacy", "frontendDeleteWorker", oldSettings.deepCopy().put("solrUrl", previous.getBaseURL()), "test");
            networkActionManager.refreshActionCatalog("upgrade");
            assertTrue(workers.isAvailable("legacy", "frontendDeleteWorker"));
            addControlDocument(publisher, acronym);
            addControlDocument(previous, acronym);
            networkActionManager.executeAction("FRONTEND_DELETE_ACTION", false, network);
            var query = new SolrQuery("network_acronym_str:" + acronym);
            await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                    assertEquals(0L, previous.query(query).getResults().getNumFound()));
            assertEquals(1L, publisher.query(query).getResults().getNumFound());

            workers.replace("legacy", "frontendDeleteWorker", oldSettings, "test");
            networkActionManager.refreshActionCatalog("aligned");
            assertFalse(workers.isAvailable("legacy", "frontendDeleteWorker"));
            // A later publisher change must never revive the archived destination.
            workers.replace("legacy", "frontendIndexer", original.deepCopy().put("solrUrl", previous.getBaseURL()), "test");
            networkActionManager.refreshActionCatalog("refresh");
            assertFalse(workers.isAvailable("legacy", "frontendDeleteWorker"));
        } finally {
            workers.replace("legacy", "frontendIndexer", original, "test");
            if (workers.isAvailable("legacy", "frontendDeleteWorker")) {
                workers.replace("legacy", "frontendDeleteWorker", oldSettings, "test");
                networkActionManager.refreshActionCatalog("cleanup");
            }
        }
    }

    @ParameterizedTest
    @CsvSource({
            "XOAI, xoaiIndexer, xoaiDeleteWorker",
            "SEMANTIC, semanticIndexer, semanticDeleteWorker",
            "SEMANTIC_DB, semanticDbIndexerWorker, semanticDbDeleteWorker"
    })
    void removalKeepsLegacySettingsUntilAlignedThenFollowsThePublisher(
            String prefix, String publisher, String legacy) throws Exception {
        String removal = prefix + "_DELETE_ACTION";
        var network = snapshot.getNetwork();
        String acronym = network.getAcronym();
        var action = actionCatalog.require("legacy", removal);
        var original = (ObjectNode) workers.configuration("legacy", publisher);
        var oldDelete = new NetworkAction();
        oldDelete.setName(removal);
        oldDelete.setWorkers(List.of(legacy));
        var oldActions = networkActionManager.getActions().stream()
                .map(item -> item.getName().equals(removal) ? oldDelete : item).toList();
        workers.reconcile("legacy", oldActions, "old-installation");
        var oldSettings = (ObjectNode) workers.configuration("legacy", legacy);
        try (var client = solrClient()) {
            actionCatalog.replace("legacy", removal, true, action.getConfiguration(), "test");
            // Both operations use disposable Solr. Deliberately start with different network fields.
            var shared = original.deepCopy().put("solrUrl", client.getBaseURL())
                    .put("solrNetworkIDField", "network_acronym_str");
            workers.replace("legacy", publisher, shared, "test");
            var previous = oldSettings.deepCopy().put("solrUrl", client.getBaseURL())
                    .put("solrNetworkIDField", "item.collections");
            workers.replace("legacy", legacy, previous, "test");
            networkActionManager.refreshActionCatalog("upgrade");
            assertTrue(workers.isAvailable("legacy", legacy));
            assertEquals(legacy, actionCatalog.require("legacy", removal).getDefinition().path("workerKeys").get(0).asText());

            var oldDoc = new SolrInputDocument();
            oldDoc.addField("id", acronym + "_old");
            oldDoc.addField("item.collections", acronym);
            client.add(oldDoc);
            addControlDocument(client, acronym);
            addControlDocument(client, acronym + "OTHER");
            networkActionManager.executeAction(removal, false, network);
            awaitMissing(client, acronym + "_old");
            assertEquals(1L, client.query(new SolrQuery("id:" + acronym)).getResults().getNumFound());

            previous.put("solrNetworkIDField", "network_acronym_str").put("serialLaneId", 77);
            workers.replace("legacy", legacy, previous, "test");
            networkActionManager.refreshActionCatalog("different-lane");
            assertTrue(workers.isAvailable("legacy", legacy));

            previous.set("serialLaneId", shared.get("serialLaneId"));
            if (prefix.equals("XOAI")) {
                // Once aligned, even historical mode switches cannot turn UNINDEX into INDEX.
                previous.put("executeIndexing", true).put("executeDeletion", false);
            }
            workers.replace("legacy", legacy, previous, "test");
            networkActionManager.refreshActionCatalog("aligned");
            assertFalse(workers.isAvailable("legacy", legacy));
            assertEquals(previous, workers.configuration("legacy", legacy));
            var rejected = assertThrows(ApplicationActionPolicyException.class,
                    () -> workers.replace("legacy", legacy, previous, "test"));
            assertEquals("WORKER_CONFIGURATION_UNAVAILABLE", rejected.getCode());
            assertEquals(publisher, actionCatalog.require("legacy", removal).getDefinition().path("workerKeys").get(0).asText());
            assertFalse(shared.has("executeIndexing"));
            assertFalse(shared.has("executeDeletion"));

            // Neither the API embedding service nor a local vector package is needed to unindex.
            networkActionManager.executeAction(removal, false, network);
            awaitMissing(client, acronym);
            assertEquals(1L, client.query(new SolrQuery("id:" + acronym + "OTHER")).getResults().getNumFound());
            org.mockito.Mockito.verifyNoInteractions(embeddingService);
        } finally {
            workers.replace("legacy", publisher, original, "test");
            actionCatalog.replace("legacy", removal, action.isEnabled(), action.getConfiguration(), "test");
            networkActionManager.refreshActionCatalog("restart");
        }
        assertFalse(workers.isAvailable("legacy", legacy));
    }

    private void awaitMissing(HttpSolrClient client, String id) {
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                assertEquals(0L, client.query(new SolrQuery("id:" + id)).getResults().getNumFound()));
    }

    @Test
    void removalsRejectSchedulesAndIgnoreOldFlagsWithoutChangingStoredPolicies(
            @Autowired ApiV5NetworkActionService actions) {
        var network = snapshot.getNetwork();
        var descriptors = networkActionManager.getActions().stream()
                .collect(Collectors.toMap(NetworkAction::getName, action -> action));
        for (String key : List.of("FRONTEND_DELETE_ACTION", "THESIS_DELETE_ACTION", "XOAI_DELETE_ACTION",
                "SEMANTIC_DELETE_ACTION", "SEMANTIC_DB_DELETE_ACTION", "NETWORK_DELETE_ACTION",
                "METADATA_ORPHAN_CLEANUP_ACTION")) {
            var definition = actionCatalog.require("legacy", key).getDefinition();
            assertTrue(definition.path("manualOnly").asBoolean(), key);
            assertFalse(definition.path("schedulable").asBoolean(), key);
            var row = policies.require(network, "legacy", key);
            var error = assertThrows(ApplicationActionPolicyException.class, () ->
                    policies.replace(network, "legacy", key, true, true, row.getConfiguration(), "test"));
            assertEquals("ACTION_MANUAL_ONLY", error.getCode());

            // Simulate an existing installation with a schedule saved before the guard.
            jdbc.update("update network_action set schedule_enabled = true where id = ?", row.getId());
            assertFalse(policies.canSchedule(network, "legacy", descriptors.get(key)), key);
            assertTrue(policies.canExecute(network, "legacy", key), key);
            assertFalse(actions.get(network.getId(), key).scheduleEnabled(), key);
            assertTrue(policies.require(network, "legacy", key).isScheduleEnabled(), key);
        }

        for (String key : List.of("FRONTEND_INDEXING_ACTION", "NETWORK_CLEAN_ACTION")) {
            var settings = policies.require(network, "legacy", key).getConfiguration();
            policies.replace(network, "legacy", key, true, true, settings, "test");
            assertTrue(policies.canSchedule(network, "legacy", descriptors.get(key)), key);
        }
    }

    @Test
    void thesisStepsSelectPublishedTypesWithoutChangingTheFrontend() throws Exception {
        Network network = snapshot.getNetwork();
        enableFrontendActions(network);
        for (String action : List.of("THESIS_INDEXING_ACTION", "THESIS_DELETE_ACTION")) {
            var entry = actionCatalog.require("legacy", action);
            assertFalse(entry.isEnabled());
            assertEquals("thesisIndexer", entry.getDefinition().path("workerKeys").path(0).asText());
            actionCatalog.replace("legacy", action, true, entry.getConfiguration(), "test");
        }
        assertTrue(summaries.indexers(List.of()).contains("thesisIndexerWorker"));
        assertFalse(context.containsBean("thesisIndexerWorker"));
        assertFalse(context.containsBean("thesisDeleteWorker"));
        var original = (ObjectNode) workers.configuration("legacy", "thesisIndexer");
        var frontend = (ObjectNode) workers.configuration("legacy", "frontendIndexer");
        useFingerprintTransformer(network);
        try (var main = solrClient(); var thesis = createCollection("thesis")) {
            var profile = original.deepCopy().put("solrUrl", thesis.getBaseURL());
            assertThrows(ApplicationActionPolicyException.class, () -> workers.replace("legacy", "thesisIndexer",
                    profile.deepCopy().put("solrUrl", main.getBaseURL() + "/"), "test"));
            assertThrows(RuleConfigurationException.class, () -> workers.replace("legacy", "thesisIndexer",
                    profile.deepCopy().put("filterExpression", "NOT campoMalEscrito"), "test"));
            workers.replace("legacy", "thesisIndexer", profile.objectNode().put("solrUrl", thesis.getBaseURL()), "test");
            assertEquals(profile, workers.configuration("legacy", "thesisIndexer"));
            assertEquals(3, profile.path("serialLaneId").asInt());
            assertThrows(ApplicationActionPolicyException.class, () -> workers.replace("legacy", "frontendIndexer",
                    frontend.deepCopy().put("solrUrl", thesis.getBaseURL()), "test"));
            String master = publishType(snapshot, "semantic-fixture", "masterThesis", null);
            String doctor = publishType(snapshot, "doctor", "doctoralThesis", null);
            String bachelor = publishType(snapshot, "bachelor", "bachelorThesis", null);
            var all = Set.of(master, doctor, bachelor);
            snapshot.setSize(all.size());
            snapshot.setValidSize(all.size());
            publishAndCheck(snapshot, "FRONTEND_INDEXING_ACTION", "frontendIndexerWorker", main, all);
            var before = documentVersions(main, network);
            publishAndCheck(snapshot, "THESIS_INDEXING_ACTION", "thesisIndexerWorker", thesis, Set.of(master, doctor));
            assertEquals(before, documentVersions(main, network));

            var child = incrementalChild(snapshot);
            publishType(child, "semantic-fixture", "article", "U");
            publishAndCheck(child, "THESIS_INDEXING_ACTION", "thesisIndexerWorker", thesis, Set.of(doctor));
            assertEquals(before, documentVersions(main, network));

            // A filter edit does not turn an empty delta into a full publication.
            var unchanged = documentVersions(thesis, network);
            workers.replace("legacy", "thesisIndexer", profile.deepCopy().put("filterExpression",
                    "dc.type.driver=='info:eu-repo/semantics/bachelorThesis'"), "test");
            var next = incrementalChild(child);
            publishAndCheck(next, "FRONTEND_INDEXING_ACTION", "frontendIndexerWorker", main, all);
            var republished = documentVersions(main, network);
            publishAndCheck(next, "THESIS_INDEXING_ACTION", "thesisIndexerWorker", thesis, Set.of(doctor));
            assertEquals(unchanged, documentVersions(thesis, network));

            // Only the administrator's explicit full run re-evaluates unchanged records.
            var incrementalRun = indexing.workerResult(next.getId(), "thesisIndexerWorker");
            networkActionManager.executeAction("THESIS_INDEXING_ACTION", false, network);
            await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
                assertEquals(Set.of(bachelor), documentVersions(thesis, network).keySet());
                var fullRun = indexing.workerResult(next.getId(), "thesisIndexerWorker");
                assertTrue(fullRun.finishedAt().isAfter(incrementalRun.finishedAt()));
                assertEquals(SnapshotIndexStatus.INDEXED, fullRun.status());
            });
            assertEquals(republished, documentVersions(main, network));
            assertMissingThesisFilterBlocksPublication(network);
            assertEquals(Set.of(bachelor), documentVersions(thesis, network).keySet());

            // Withdrawal does not publish records and must remain available during review.
            networkActionManager.executeAction("THESIS_DELETE_ACTION", false, network);
            await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
                assertTrue(documentVersions(thesis, network).isEmpty());
                assertEquals(SnapshotIndexStatus.UNKNOWN, indexing.workerStatus(next.getId(), "thesisIndexerWorker"));
            });
            assertEquals(republished, documentVersions(main, network));
            assertEquals(SnapshotIndexStatus.INDEXED, indexing.workerStatus(next.getId(), "frontendIndexerWorker"));

            workers.replace("legacy", "thesisIndexer", profile.objectNode().put("filterExpression", ""), "test");
            networkActionManager.executeAction("THESIS_INDEXING_ACTION", false, network);
            await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                    assertEquals(all, documentVersions(thesis, network).keySet()));
        } finally {
            workers.replace("legacy", "thesisIndexer", original, "test");
            for (String action : List.of("THESIS_INDEXING_ACTION", "THESIS_DELETE_ACTION")) {
                actionCatalog.replace("legacy", action, false, actionCatalog.require("legacy", action).getConfiguration(), "test");
            }
        }
    }

    private void assertMissingThesisFilterBlocksPublication(Network network) {
        // Simulate a partial save from an earlier build. An unrelated edit must not repair it.
        assertEquals(1, jdbc.update("""
                update application_worker_configuration set configuration = configuration - 'filterExpression'
                where engine_type = 'legacy' and worker_key = 'thesisIndexer'
                """));
        workers.replace("legacy", "thesisIndexer", JsonNodeFactory.instance.objectNode().put("pageSize", 75), "test");
        assertFalse(workers.configuration("legacy", "thesisIndexer").has("filterExpression"));
        // Exercise a two-index plan without provisioning harvesting or validation workers.
        var planActions = Set.of("FRONTEND_INDEXING_ACTION", "THESIS_INDEXING_ACTION");
        for (var action : networkActionManager.getActions()) {
            boolean included = planActions.contains(action.getName());
            if (included || policies.canSchedule(network, "legacy", action)) {
                policies.replace(network, "legacy", action.getName(), true, included, JsonNodeFactory.instance.objectNode(), "test");
            }
        }
        var blocked = assertThrows(ApplicationActionPolicyException.class,
                () -> networkActionManager.executeAction("THESIS_INDEXING_ACTION", false, network));
        assertEquals("THESIS_FILTER_REQUIRED", blocked.getCode());
        var plan = assertThrows(ApplicationActionPolicyException.class, () -> networkActionManager.executeActions(network));
        assertEquals("THESIS_FILTER_REQUIRED", plan.getCode());
    }

    private void useFingerprintTransformer(Network network) throws Exception {
        var transformer = metadataTransformerService.getMDTransformer(network.getMetadataStoreSchema(), "vufind5");
        // Only the crosswalk is stubbed. Keep the actual fingerprint used for incremental removals.
        var id = new AtomicReference<String>();
        doAnswer(call -> {
            id.set(call.getArgument(1));
            return null;
        }).when(transformer).setParameter(eq("fingerprint"), anyString());
        when(transformer.transformToString(any())).thenAnswer(call -> "<doc><field name='id'>" + id.get()
                + "</field><field name='network_acronym_str'>" + network.getAcronym() + "</field></doc>");
    }

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ApiV5WorkerConfigurationController workerController;
    @Autowired private ApiV5IndexingProfileController profileController;
    @Autowired private NetworkActionConfigurationService policies;
    private static Long publishedSnapshotId;
    private static ApplicationContext firstContext;
    private static Map<String, Long> mainVersions;
    private static Map<String, Long> thesisVersions;

    @Test
    @WithMockUser(roles = "READER")
    void readerCannotManageProfiles() {
        assertThrows(org.springframework.security.access.AccessDeniedException.class, profileController::list);
        assertThrows(org.springframework.security.access.AccessDeniedException.class,
                () -> workerController.deleteUnavailable("frontendDeleteWorker"));
    }

    // Run these two phases last. PostgreSQL, the metadata store and Solr outlive the Spring context.
    @Test
    @Order(Integer.MAX_VALUE - 1)
    @DirtiesContext(methodMode = DirtiesContext.MethodMode.AFTER_METHOD)
    @WithMockUser(roles = "ADMIN")
    void createAndPublishIndependentCopy() throws Exception {
        firstContext = context;
        publishedSnapshotId = snapshot.getId();
        var network = snapshot.getNetwork();
        enableFrontendActions(network);
        useFingerprintTransformer(network);
        var mvc = MockMvcBuilders.standaloneSetup(profileController, workerController).setControllerAdvice(new ApiV5ExceptionHandler()).build();
        var admin = SecurityContextHolder.getContext().getAuthentication();
        String path = "/api/v5/indexing-profiles";
        var thesisSettings = (ObjectNode) workers.configuration("legacy", "thesisIndexer");
        try (var main = solrClient(); var thesis = createCollection("masters"); var articles = createCollection("articles")) {
            thesisSettings.put("solrUrl", thesis.getBaseURL());
            workers.replace("legacy", "thesisIndexer", thesisSettings, "test");
            var draft = thesisSettings.objectNode().put("identifier", "articles").put("name", "Articles");
            var frontend = (ObjectNode) workers.configuration("legacy", "frontendIndexer");
            frontend.put("pageSize", 75);
            var saved = workers.replace("legacy", "frontendIndexer", frontend, "test");
            assertFalse(saved.getDefinition().at("/schema/properties").has("filterExpression"));
            assertTrue(saved.getDefinition().at("/copyProperties").has("filterExpression"));
            assertFalse(saved.getConfiguration().has("filterExpression"));
            assertThrows(ApplicationActionPolicyException.class, () -> workers.replace("legacy", "frontendIndexer",
                    frontend.deepCopy().put("filterExpression", ""), "test"));
            var request = draft.putObject("configuration");
            mvc.perform(post(path).principal(admin).contentType("application/json").content(draft.toString()))
                    .andExpect(status().isConflict());
            request.put("solrUrl", frontend.path("solrUrl").asText());
            mvc.perform(post(path).principal(admin).contentType("application/json").content(draft.toString()))
                    .andExpect(status().isConflict());
            request.put("solrUrl", articles.getBaseURL()).put("filterExpression", "NOT campoMalEscrito");
            mvc.perform(post(path).principal(admin).contentType("application/json").content(draft.toString()))
                    .andExpect(status().isUnprocessableEntity());
            assertFalse(workers.isAvailable("legacy", "articlesIndexer"));
            request.remove("filterExpression");
            for (String reserved : List.of("frontend", "thesis", "semantic", "not-valid")) {
                mvc.perform(post(path).principal(admin).contentType("application/json")
                        .content(draft.deepCopy().put("identifier", reserved).toString())).andExpect(status().isConflict());
            }
            mvc.perform(post(path).principal(admin).contentType("application/json").content(draft.toString()))
                    .andExpect(status().isCreated());
            assertFalse(workers.require("legacy", "articlesIndexer").getDefinition()
                    .at("/schema/properties/solrUrl").has("default"));
            var settings = (ObjectNode) workers.configuration("legacy", "articlesIndexer");
            assertEquals("", settings.required("filterExpression").textValue());
            assertTrue(settings.required("indexNetworkAttributes").asBoolean());
            assertEquals(articles.getBaseURL(), settings.required("solrUrl").textValue());
            String workerPath = "/api/v5/worker-configurations/{key}";
            var patch = draft.objectNode();
            var changes = patch.putObject("configuration").putNull("filterExpression");
            mvc.perform(put(workerPath, "articlesIndexer").principal(admin).contentType("application/json")
                    .content(patch.toString())).andExpect(status().isUnprocessableEntity());
            assertEquals(settings, workers.configuration("legacy", "articlesIndexer"));
            changes.put("filterExpression", "dc.type.driver=='info:eu-repo/semantics/article'").put("serialLaneId", 7);
            mvc.perform(put(workerPath, "articlesIndexer").principal(admin).contentType("application/json")
                    .content(patch.toString())).andExpect(status().isOk());
            settings.setAll(changes);
            assertEquals(settings, workers.configuration("legacy", "articlesIndexer"));
            mvc.perform(get(path).principal(admin)).andExpect(status().isOk());
            mvc.perform(post(path).principal(admin).contentType("application/json").content(draft.toString()))
                    .andExpect(status().isConflict());
            assertThrows(ApplicationActionPolicyException.class, () ->
                    workers.replace("legacy", "articlesIndexer", thesisSettings, "test"));
            networkActionManager.reconcileNetwork(network);
            for (String action : List.of("ARTICLES_INDEXING_ACTION", "ARTICLES_DELETE_ACTION")) {
                var row = actionCatalog.require("legacy", action);
                assertFalse(row.isEnabled());
                assertFalse(policies.require(network, "legacy", action).isScheduleEnabled());
                actionCatalog.replace("legacy", action, true, row.getConfiguration(), "test");
            }
            policies.replace(network, "legacy", "ARTICLES_INDEXING_ACTION", true, true, draft.objectNode(), "test");
            assertThrows(ApplicationActionPolicyException.class, () -> policies.replace(network, "legacy",
                    "ARTICLES_DELETE_ACTION", true, true, draft.objectNode(), "test"));
            draft.putObject("configuration").put("pageSize", 75);
            settings.put("pageSize", 75);
            mvc.perform(put(path + "/articlesIndexer").principal(admin).contentType("application/json")
                    .content(draft.put("name", "Research articles").toString())).andExpect(status().isOk());
            assertEquals(thesisSettings, workers.configuration("legacy", "thesisIndexer"));
            assertEquals(frontend, workers.configuration("legacy", "frontendIndexer"));
            assertEquals(settings, workers.configuration("legacy", "articlesIndexer"));
            var index = actionCatalog.require("legacy", "THESIS_INDEXING_ACTION");
            actionCatalog.replace("legacy", index.getActionKey(), true, index.getConfiguration(), "test");
            String master = publishType(snapshot, "semantic-fixture", "masterThesis", null);
            String article = publishType(snapshot, "article", "article", null);
            snapshot.setSize(2);
            snapshot.setValidSize(2);
            publishAndCheck(snapshot, "FRONTEND_INDEXING_ACTION", "frontendIndexerWorker", main, Set.of(master, article));
            publishAndCheck(snapshot, "THESIS_INDEXING_ACTION", "thesisIndexerWorker", thesis, Set.of(master));
            mainVersions = documentVersions(main, network);
            thesisVersions = documentVersions(thesis, network);
            publishAndCheck(snapshot, "ARTICLES_INDEXING_ACTION", "articlesIndexerWorker", articles, Set.of(article));

            // Simulate an archived RC6 worker even when running this test independently.
            jdbc.update("""
                    insert into application_worker_configuration
                        (engine_type, worker_key, available, definition, configuration, created_at, updated_at)
                    values ('legacy', 'frontendDeleteWorker', false, '{}', '{}', now(), now())
                    on conflict (engine_type, worker_key) do nothing
                    """);
            var articleVersions = documentVersions(articles, network);
            mvc.perform(delete(workerPath, "frontendIndexer")).andExpect(status().isConflict());
            // A temporarily missing profile must remain recoverable after a restart.
            String availability = "update application_worker_configuration set available = ? "
                    + "where engine_type = 'legacy' and worker_key = 'articlesIndexer'";
            assertEquals(1, jdbc.update(availability, false));
            try {
                mvc.perform(delete(workerPath, "articlesIndexer")).andExpect(status().isConflict());
            } finally {
                jdbc.update(availability, true);
            }
            mvc.perform(delete(workerPath, "frontendDeleteWorker")).andExpect(status().isNoContent());
            mvc.perform(delete(workerPath, "frontendDeleteWorker")).andExpect(status().isNotFound());
            assertEquals(frontend, workers.configuration("legacy", "frontendIndexer"));
            assertEquals(thesisSettings, workers.configuration("legacy", "thesisIndexer"));
            assertEquals(settings, workers.configuration("legacy", "articlesIndexer"));
            assertEquals(articleVersions, documentVersions(articles, network));

            // RC6 rejects unknown properties when reading a snapshot through Hibernate.
            assertEquals(3L, jdbc.queryForObject("""
                    select count(*) from networksnapshot s, jsonb_each(s.indexing_results->'results') r
                    where s.id = ? and (r.value - array['status','actionName','finishedAt','error']) = '{}'::jsonb
                    """, Long.class, snapshot.getId()));
            assertEquals(mainVersions, documentVersions(main, network));
            assertEquals(thesisVersions, documentVersions(thesis, network));
        }
    }

    @Test
    @Order(Integer.MAX_VALUE)
    void restartRestoresBothActionsAndUnindexesOnlyTheCopy() throws Exception {
        org.junit.jupiter.api.Assertions.assertNotSame(firstContext, context);
        NetworkSnapshot published = snapshotRepository.findById(publishedSnapshotId).orElseThrow();
        Network network = networkRepository.findById(published.getNetwork().getId()).orElseThrow();
        assertEquals("Research articles", workers.require("legacy", "articlesIndexer").getDefinition().at("/profile/name").asText());
        assertTrue(policies.require(network, "legacy", "ARTICLES_INDEXING_ACTION").isScheduleEnabled());
        assertTrue(summaries.indexers(List.of()).contains("articlesIndexerWorker"));
        assertTrue(actionCatalog.require("legacy", "ARTICLES_DELETE_ACTION").isEnabled());
        networkActionManager.refreshActionCatalog("test");
        assertTrue(workers.list("legacy").stream().noneMatch(row -> row.getWorkerKey().equals("frontendDeleteWorker")));
        assertEquals(2, networkActionManager.getActions().stream().filter(a -> a.getName().startsWith("ARTICLES_")).count());
        try (var main = solrClient(); var thesis = configuredCollection("thesisIndexer");
                var articles = configuredCollection("articlesIndexer")) {
            var articleIds = documentVersions(articles, network).keySet();
            assertEquals(1, articleIds.size());
            networkActionManager.executeAction("ARTICLES_DELETE_ACTION", false, network);
            await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
                assertTrue(documentVersions(articles, network).isEmpty());
                assertEquals(SnapshotIndexStatus.UNKNOWN, indexing.workerStatus(publishedSnapshotId, "articlesIndexerWorker"));
            });
            useFingerprintTransformer(network);
            publishAndCheck(published, "ARTICLES_INDEXING_ACTION", "articlesIndexerWorker", articles, articleIds);
            assertEquals(mainVersions, documentVersions(main, network));
            assertEquals(thesisVersions, documentVersions(thesis, network));
        }
    }

    private HttpSolrClient configuredCollection(String key) {
        return new HttpSolrClient.Builder(workers.configuration("legacy", key).get("solrUrl").asText()).build();
    }

    private String publishType(NetworkSnapshot target, String suffix, String type, String change) throws Exception {
        String identifier = "oai:test:" + suffix;
        String hash = org.lareferencia.core.repository.catalog.OAIRecord.generateIdFromIdentifier(identifier);
        String xml = "<metadata><element name='dc'><element name='type'><element name='driver'>"
                + "<field name='value'>info:eu-repo/semantics/" + type + "</field></element></element></element></metadata>";
        String published = metadataStore.storeAndReturnHash(new SnapshotMetadata(target), xml);
        var record = new ValidationRecord(hash, identifier, LocalDateTime.now(), true, true, published, Map.of());
        record.setChangeType(change);
        validationRepository.insertBatch(target.getId(), List.of(record));
        return target.getNetwork().getAcronym() + "_" + hash;
    }

    private NetworkSnapshot incrementalChild(NetworkSnapshot parent) throws Exception {
        var child = new NetworkSnapshot();
        child.setNetwork(parent.getNetwork());
        child.setPreviousSnapshotId(parent.getId());
        child.setStatus(SnapshotStatus.VALID);
        child.setEndTime(parent.getEndTime().plusSeconds(1));
        child.setSize(parent.getSize());
        child.setValidSize(parent.getValidSize());
        child = snapshotRepository.saveAndFlush(child);
        var metadata = new SnapshotMetadata(child);
        validationDatabaseManager.copySnapshotDatabase(new SnapshotMetadata(parent), metadata);
        validationDatabaseManager.openSnapshotForRead(metadata);
        validationRepository.registerRuleIds(child.getId(), List.of());
        var manifest = new ValidatorFingerprint(2, "SHA-256", "validation-pipeline-v2", "test");
        manifest.setScope("INCREMENTAL");
        manifests.write(metadata, manifest);
        return child;
    }

    private void publishAndCheck(NetworkSnapshot target, String action, String key, HttpSolrClient client,
            Set<String> expected) {
        networkActionManager.executeAction(action, target.getPreviousSnapshotId() != null, target.getNetwork());
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            assertEquals(SnapshotIndexStatus.INDEXED, indexing.workerStatus(target.getId(), key));
            assertEquals(expected, documentVersions(client, target.getNetwork()).keySet());
        });
    }

    private Map<String, Long> documentVersions(HttpSolrClient client, Network network) throws Exception {
        var query = new SolrQuery("network_acronym_str:" + network.getAcronym()).setFields("id", "_version_");
        return client.query(query).getResults().stream().collect(Collectors.toMap(
                doc -> doc.getFieldValue("id").toString(), doc -> (Long) doc.getFieldValue("_version_")));
    }

    private static void addControlDocument(HttpSolrClient client, String acronym) throws Exception {
        var document = new SolrInputDocument();
        document.addField("id", acronym);
        document.addField("network_acronym_str", acronym);
        client.add(document);
        client.commit();
    }

    @Test
    void xoaiDeleteOnlyWorkerCommitsAndPreservesOtherNetworks() throws Exception {
        Network network = snapshot.getNetwork();
        String id = network.getAcronym() + "_xoai";
        var transformer = metadataTransformerService.getMDTransformer(network.getMetadataStoreSchema(), "provider");
        when(transformer.transformToString(any())).thenReturn("<doc><field name='id'>" + id
                + "</field><field name='item.collections'>" + network.getAcronym() + "</field></doc>");

        // Both workers use the disposable Solr collection, never a deployment URL.
        try (HttpSolrClient client = solrClient()) {
            var other = new SolrInputDocument();
            other.addField("id", id + "_other");
            other.addField("item.collections", network.getAcronym() + "OTHER");
            client.add(other);
            var publish = context.getBean("xoaiIndexerWorker", IndexerWorker.class);
            publish.setSolrUrl(client.getBaseURL());
            publish.setRunningContext(new NetworkRunningContext(network, "XOAI_INDEXING_ACTION", null));
            publish.run();
            var query = new SolrQuery("id:" + id);
            assertEquals(1L, client.query(query).getResults().getNumFound());
            assertEquals(SnapshotIndexStatus.INDEXED, indexing.workerStatus(snapshot.getId(), "xoaiIndexerWorker"));

            var delete = context.getBean("xoaiDeleteWorker", IndexerWorker.class);
            delete.setSolrUrl(client.getBaseURL());
            delete.setRunningContext(new NetworkRunningContext(network, "XOAI_DELETE_ACTION", null));
            delete.run();
            assertEquals(0L, client.query(query).getResults().getNumFound());
            assertEquals(1L, client.query(new SolrQuery("id:" + id + "_other")).getResults().getNumFound());
            assertEquals(SnapshotIndexStatus.UNKNOWN, indexing.workerStatus(snapshot.getId(), "xoaiIndexerWorker"));

            var retry = context.getBean("xoaiIndexerWorker", IndexerWorker.class);
            retry.setSolrUrl(client.getBaseURL());
            retry.setRunningContext(new NetworkRunningContext(network, "XOAI_INDEXING_ACTION", null));
            retry.setIncremental(true);
            retry.run();
            assertEquals(1L, client.query(query).getResults().getNumFound());
            assertEquals(SnapshotIndexStatus.INDEXED, indexing.workerStatus(snapshot.getId(), "xoaiIndexerWorker"));
        }
    }

    @Test
    void deletingTheSharedCoreForcesAnEmptyFrontendDeltaToRestoreTheInheritedRecord() throws Exception {
        Network network = snapshot.getNetwork();
        String id = network.getAcronym() + "_inherited";
        var transformer = metadataTransformerService.getMDTransformer(network.getMetadataStoreSchema(), "vufind5");
        when(transformer.transformToString(any())).thenReturn("<doc><field name='id'>" + id
                + "</field><field name='network_acronym_str'>" + network.getAcronym() + "</field></doc>");
        try (HttpSolrClient client = solrClient()) {
            var query = new SolrQuery("id:" + id);
            runFrontend(network, false);
            assertEquals(1L, client.query(query).getResults().getNumFound());
            assertEquals(SnapshotIndexStatus.INDEXED, indexing.workerStatus(snapshot.getId(), "frontendIndexerWorker"));

            // Validation advanced, but the latest snapshot has never been published.
            var child = incrementalChild(snapshot);

            var removal = actionCatalog.require("legacy", "SEMANTIC_DELETE_ACTION");
            actionCatalog.replace("legacy", removal.getActionKey(), true, removal.getConfiguration(), "test");
            try {
                networkActionManager.executeAction(removal.getActionKey(), false, network);
                awaitMissing(client, id);
            } finally {
                actionCatalog.replace("legacy", removal.getActionKey(), removal.isEnabled(), removal.getConfiguration(), "test");
            }
            assertEquals(SnapshotIndexStatus.UNKNOWN, indexing.workerStatus(snapshot.getId(), "frontendIndexerWorker"));

            runFrontend(network, true);
            assertEquals(1L, client.query(query).getResults().getNumFound());
            assertEquals(SnapshotIndexStatus.INDEXED, indexing.workerStatus(child.getId(), "frontendIndexerWorker"));
        }
    }

    private void runFrontend(Network network, boolean incremental) {
        var worker = context.getBean("frontendIndexerWorker", IndexerWorker.class);
        worker.setRunningContext(new NetworkRunningContext(network, "FRONTEND_INDEXING_ACTION", null));
        worker.setIncremental(incremental);
        worker.run();
    }

    @Test
    void testSemanticIndexingFlow() throws Exception {
        networkActionManager.executeAction("SEMANTIC_INDEXING_ACTION", false, snapshot.getNetwork());

        // Verify that the action pipeline invokes the embedding service.
        verify(embeddingService, timeout(15000)).embed(anyString());
        try (HttpSolrClient client = solrClient()) {
            await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
                var results = client.query(new SolrQuery("id:semantic-fixture")).getResults();
                assertEquals(1L, results.getNumFound());
                assertEquals(768, results.get(0).getFieldValues("test_vector").size());
            });
        }
    }
}
