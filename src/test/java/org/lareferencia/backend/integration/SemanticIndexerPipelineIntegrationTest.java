package org.lareferencia.backend.integration;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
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
import java.util.UUID;

import javax.xml.parsers.DocumentBuilderFactory;

import org.apache.solr.client.solrj.SolrQuery;
import org.apache.solr.client.solrj.impl.HttpSolrClient;
import org.apache.solr.client.solrj.request.schema.FieldTypeDefinition;
import org.apache.solr.client.solrj.request.schema.SchemaRequest;
import org.apache.solr.common.SolrInputDocument;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lareferencia.backend.app.MainApp;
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
import org.lareferencia.core.task.NetworkActionkManager;
import org.lareferencia.core.worker.NetworkRunningContext;
import org.lareferencia.core.worker.indexing.FullUnindexerWorker;
import org.lareferencia.core.worker.indexing.IndexerWorker;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.xml.sax.InputSource;

import com.fasterxml.jackson.databind.node.ObjectNode;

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
            var child = new NetworkSnapshot();
            child.setNetwork(network);
            child.setPreviousSnapshotId(snapshot.getId());
            child.setStatus(SnapshotStatus.VALID);
            child.setEndTime(snapshot.getEndTime().plusSeconds(1));
            child.setSize(1);
            child.setValidSize(1);
            child = snapshotRepository.saveAndFlush(child);
            var metadata = new SnapshotMetadata(child);
            validationDatabaseManager.copySnapshotDatabase(new SnapshotMetadata(snapshot), metadata);
            var manifest = new ValidatorFingerprint(2, "SHA-256", "validation-pipeline-v2", "test");
            manifest.setScope("INCREMENTAL");
            manifests.write(metadata, manifest);

            var delete = context.getBean("semanticDeleteWorker", FullUnindexerWorker.class);
            delete.setRunningContext(new NetworkRunningContext(network));
            delete.run();
            assertEquals("Completed", delete.getStatus());
            assertEquals(0L, client.query(query).getResults().getNumFound());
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
