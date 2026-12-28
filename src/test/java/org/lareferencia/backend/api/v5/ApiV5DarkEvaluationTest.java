package org.lareferencia.backend.api.v5;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lareferencia.contrib.dark.services.*;
import org.lareferencia.core.domain.Network;
import org.lareferencia.core.metadata.*;
import org.lareferencia.core.repository.catalog.CatalogDatabaseManager;
import org.lareferencia.core.repository.jpa.NetworkRepository;
import org.lareferencia.core.util.PathUtils;
import org.lareferencia.core.worker.validation.ITransformer;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.util.ReflectionTestUtils.setField;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ApiV5DarkEvaluationTest {
    @TempDir Path directory;
    private final Network network = new Network();
    private final SnapshotMetadata snapshot = new SnapshotMetadata(6L);
    private final ISnapshotStore snapshots = mock(ISnapshotStore.class);
    private final IMetadataStore metadata = mock(IMetadataStore.class);
    private final DarkProperties settings = new DarkProperties();
    private final DarkLevel1MetadataService builtIn = new DarkLevel1MetadataService();
    private final DarkL1TransformerService profiles = spy(new DarkL1TransformerService(
            mock(org.lareferencia.core.repository.jpa.TransformerRepository.class),
            validation(), builtIn));
    private final AtomicReference<Runnable> scheduled = new AtomicReference<>();
    private JdbcTemplate catalog;
    private DarkCollectionEvaluations evaluations;

    private static org.lareferencia.core.service.validation.ValidationService validation() {
        var service = new org.lareferencia.core.service.validation.ValidationService();
        setField(service, "serializer", new org.lareferencia.core.worker.validation.RuleSerializer());
        return service;
    }

    @BeforeEach void setUp() throws Exception {
        setField(network, "id", 7L);
        network.setAcronym("COL");
        snapshot.setNetwork(network);
        when(snapshots.findLastHarvestingSnapshot(7L)).thenReturn(6L);
        when(snapshots.getSnapshotMetadata(6L)).thenReturn(snapshot);
        var networks = mock(NetworkRepository.class);
        when(networks.findById(7L)).thenReturn(Optional.of(network));
        var manager = new CatalogDatabaseManager();
        setField(manager, "basePath", directory.toString());
        Path file = Path.of(PathUtils.getSnapshotPath(directory.toString(), snapshot), "catalog", "catalog.db");
        Files.createDirectories(file.getParent());
        catalog = new JdbcTemplate(new DriverManagerDataSource("jdbc:sqlite:" + file));
        catalog.execute("create table oai_record(id text primary key, identifier text, datestamp text, original_metadata_hash text, deleted int)");
        settings.getStage().setL1TransformerId(8L);
        settings.getStage().setMaxPagesPerRun(1);
        var payloads = new DarkStagePayloadService(settings,
                new UrlExtractionService(), builtIn, profiles);
        var scheduler = mock(TaskScheduler.class);
        when(scheduler.schedule(any(Runnable.class), any(Instant.class))).thenAnswer(call -> {
            scheduled.set(call.getArgument(0));
            return mock(java.util.concurrent.ScheduledFuture.class);
        });
        evaluations = new DarkCollectionEvaluations(networks, new DarkCollectionEvaluator(snapshots, manager, metadata, payloads), scheduler);
    }

    @Test void apiEvaluatesATitleOnlyRecordWithTheDefaultTemplate() throws Exception {
        add("atlas", "original", false);
        when(metadata.getMetadata(snapshot, "original")).thenReturn(xml(
                field("title", "Atlas") + field("identifier", "https://example.org/atlas")));
        var mvc = MockMvcBuilders.standaloneSetup(new ApiV5DarkEvaluationController(evaluations)).build();
        String networkUrl = "/api/v5/dark/networks/7";
        mvc.perform(get(networkUrl + "/evaluation-source").accept(MediaType.APPLICATION_JSON)).andExpect(status().isOk())
                .andExpect(jsonPath("$.snapshotId").value(6)).andExpect(jsonPath("$.total").value(1));
        var started = mvc.perform(post(networkUrl + "/evaluations").accept(MediaType.APPLICATION_JSON).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"snapshotId\":6,\"transformerId\":null}"))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.state").value("RUNNING"))
                .andReturn().getResponse().getContentAsByteArray();
        String id = new ObjectMapper().readTree(started).get("id").asText();
        scheduled.get().run();
        mvc.perform(get("/api/v5/dark/evaluations/{id}", id).accept(MediaType.APPLICATION_JSON)).andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("COMPLETED")).andExpect(jsonPath("$.report.ready").value(1))
                .andExpect(jsonPath("$.report.targetSources.OTHER").value(1))
                .andExpect(jsonPath("$.report.coverage.authors").value(0)).andExpect(jsonPath("$.report.failures").isEmpty());
    }

    @Test void scansAllActivePagesAndCountsOnlyPreparedRecordsForCoverage() throws Exception {
        String title = field("title", "Atlas");
        String target = field("identifier", "https://example.org/atlas");
        for (int i = 0; i < 100; i++) add("minimal-" + i, "minimal", false);
        add("enriched", "rich", false);
        for (int i = 0; i < 6; i++) add("untitled-" + i, "untitled", false);
        add("undeliverable", "no-target", false);
        add("invalid", "invalid", false);
        add("missing", "missing", false);
        add("deleted", "deleted", true);
        when(metadata.getMetadata(snapshot, "minimal")).thenReturn(xml(title + target));
        when(metadata.getMetadata(snapshot, "rich")).thenReturn(xml(title + target + field("creator", "Ana")
                + field("publisher", "Press") + field("language", "spa") + field("identifier", "10.1234/atlas")
                + field("date", "2020") + field("type", "Local") + field("rights", "CC0")));
        when(metadata.getMetadata(snapshot, "untitled")).thenReturn(xml(target + field("creator", "Ana")));
        when(metadata.getMetadata(snapshot, "no-target")).thenReturn(xml(title));
        when(metadata.getMetadata(snapshot, "invalid")).thenReturn("<broken");

        assertEquals(110, evaluations.source(7L).total());
        var run = evaluations.start(7, 6, null);
        assertEquals("RUNNING", run.state());
        assertEquals("EVALUATION_BUSY", assertThrows(ApiV5Exception.class, () -> evaluations.start(7, 6, null)).getCode());
        scheduled.get().run();
        var result = evaluations.status(run.id());
        assertEquals("COMPLETED", result.state(), result.error());
        assertEquals(110, result.report().processed());
        assertEquals(101, result.report().ready());
        assertEquals(Map.of("title", 101L, "authors", 1L, "year", 1L, "rights", 1L, "resource_type", 0L,
                "language", 1L, "publisher", 1L, "alternate_identifiers", 1L), result.report().coverage());
        var failures = result.report().failures();
        assertEquals(4, failures.size());
        var titles = failures.stream().filter(f -> f.reason() == DarkPreparationException.Reason.MISSING_TITLE).findFirst().orElseThrow();
        assertEquals(6, titles.count());
        assertEquals(5, titles.examples().size());
        assertEquals(9, failures.stream().mapToLong(DarkCollectionEvaluator.Failure::count).sum());
        verify(metadata, never()).getMetadata(snapshot, "deleted");
        verify(profiles).packaged("xoai");
        verify(profiles, never()).load(8L);
        assertEquals(8L, settings.getL1TransformerId());
    }

    @Test void temporaryTransformerChangesResultAndLeavesSavedProfileAlone() throws Exception {
        add("unmapped", "unmapped", false);
        when(metadata.getMetadata(snapshot, "unmapped")).thenReturn(xml(field("identifier", "https://example.org/item") + field("subject", "Atlas")));
        var profile = mock(ITransformer.class);
        doReturn(profile).when(profiles).load(99L);
        when(profile.transform(eq(snapshot), any(), any())).thenAnswer(call -> {
            OAIRecordMetadata working = call.getArgument(2);
            working.addFieldOcurrence("dark.title", working.getFieldOcurrences("dc.subject").get(0));
            working.addFieldOcurrence("dark.rights", "CC0");
            working.addFieldOcurrence("dark.target", "https://repo.org/custom");
            return true;
        });
        var evaluated = evaluations.start(7, 6, 99L);
        scheduled.get().run();
        assertEquals(1, evaluations.status(evaluated.id()).report().ready());
        assertEquals(1, evaluations.status(evaluated.id()).report().coverage().get("rights"));
        assertEquals(1L, evaluations.status(evaluated.id()).report().targetSources().get(UrlExtractionService.Source.TRANSFORMER));
        assertEquals(8L, settings.getL1TransformerId());
        var builtIn = evaluations.start(7, 6, null);
        scheduled.get().run();
        assertEquals(0, evaluations.status(builtIn.id()).report().ready());
        assertEquals(1, evaluations.status(evaluated.id()).report().ready());
    }

    @Test void rejectsStaleSourceAndReportsJobFailuresSeparatelyFromRecordFailures() {
        assertEquals("SNAPSHOT_CHANGED", assertThrows(ApiV5Exception.class, () -> evaluations.start(7, 1, null)).getCode());
        doThrow(new IllegalStateException("Transformer no longer exists")).when(profiles).load(9L);
        var failed = evaluations.start(7, 6, 9L);
        scheduled.get().run();
        assertEquals("FAILED", evaluations.status(failed.id()).state());
        assertEquals(0, evaluations.status(failed.id()).report().processed());
        var empty = evaluations.start(7, 6, null);
        scheduled.get().run();
        assertEquals("COMPLETED", evaluations.status(empty.id()).state());
        assertEquals(0, evaluations.status(empty.id()).report().ready());
        when(snapshots.findLastHarvestingSnapshot(7L)).thenReturn(null);
        assertEquals("NO_SNAPSHOT", assertThrows(ApiV5Exception.class, () -> evaluations.source(7)).getCode());
    }

    private void add(String id, String hash, boolean deleted) {
        catalog.update("insert into oai_record values (?, ?, null, ?, ?)", id, "oai:test:" + id, hash, deleted ? 1 : 0);
    }

    private static String field(String name, String value) {
        return "<element name=\"" + name + "\"><field name=\"value\">" + value + "</field></element>";
    }

    private static String xml(String fields) {
        return "<metadata><element name=\"dc\">" + fields + "</element></metadata>";
    }
}
