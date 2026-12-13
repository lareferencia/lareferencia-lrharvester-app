package org.lareferencia.backend.api.v5;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.lareferencia.contrib.dark.services.DarkCollectionEvaluator;
import org.lareferencia.contrib.dark.services.DarkCollectionEvaluator.Report;
import org.lareferencia.contrib.dark.services.DarkProperties;
import org.lareferencia.core.repository.jpa.NetworkRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Service;

@Service
public class DarkCollectionEvaluations {
    public record Source(long networkId, String network, long snapshotId, long total) {}
    public record Status(UUID id, Source source, Long transformerId, String state, Report report, String error) {}
    private static final Logger LOG = LoggerFactory.getLogger(DarkCollectionEvaluations.class);
    private final NetworkRepository networks;
    private final DarkCollectionEvaluator evaluator;
    private final DarkProperties properties;
    private final TaskScheduler scheduler;
    // One scan at a time, with a bounded set of immutable reports still available to open tabs.
    private final Map<UUID, Status> runs = new LinkedHashMap<>();
    private UUID active;

    public DarkCollectionEvaluations(NetworkRepository networks, DarkCollectionEvaluator evaluator,
            DarkProperties properties, TaskScheduler scheduler) {
        this.networks = networks;
        this.evaluator = evaluator;
        this.properties = properties;
        this.scheduler = scheduler;
    }

    private record Selection(Source info, DarkCollectionEvaluator.Source catalog) {}

    private Selection select(long networkId) {
        var network = networks.findById(networkId).orElseThrow(() ->
                new ApiV5Exception(HttpStatus.NOT_FOUND, "NETWORK_NOT_FOUND", "Network not found"));
        var catalog = evaluator.latest(network);
        if (catalog == null) throw new ApiV5Exception(HttpStatus.UNPROCESSABLE_ENTITY,
                "NO_SNAPSHOT", "This network has no completed harvest");
        return new Selection(new Source(networkId, network.getAcronym(), catalog.snapshot().getSnapshotId(),
                catalog.pages().getTotalCount()), catalog);
    }

    public Source source(long networkId) {
        return select(networkId).info();
    }

    public Status start(long networkId, long snapshotId, Long transformerId) {
        var selected = select(networkId);
        if (snapshotId != selected.info().snapshotId()) throw new ApiV5Exception(HttpStatus.CONFLICT,
                "SNAPSHOT_CHANGED", "The latest harvest changed. Review the new snapshot before evaluating.");
        String schema = properties.getMetadataSchema();
        UUID id = UUID.randomUUID();
        var run = new Status(id, selected.info(), transformerId, "RUNNING", new Report(0, 0, Map.of(), List.of()), null);
        synchronized (this) {
            if (active != null) throw new ApiV5Exception(HttpStatus.CONFLICT,
                    "EVALUATION_BUSY", "Another collection evaluation is in progress");
            if (runs.size() >= 10) runs.remove(runs.keySet().iterator().next());
            active = id;
            runs.put(id, run);
        }
        try {
            scheduler.schedule(() -> execute(run, selected.catalog(), schema), Instant.now());
        } catch (RuntimeException e) {
            synchronized (this) {
                active = null;
                runs.remove(id);
            }
            throw new ApiV5Exception(HttpStatus.SERVICE_UNAVAILABLE, "EVALUATION_UNAVAILABLE", "Could not schedule the evaluation");
        }
        return run;
    }

    private void execute(Status run, DarkCollectionEvaluator.Source catalog, String schema) {
        try {
            evaluator.evaluate(catalog, run.transformerId(), schema, report -> update(run, "RUNNING", report, null));
            update(run, "COMPLETED", status(run.id()).report(), null);
        } catch (Exception e) {
            LOG.warn("Collection evaluation {} failed for snapshot {}", run.id(), run.source().snapshotId(), e);
            update(run, "FAILED", status(run.id()).report(), e.getMessage() == null ? "Evaluation failed" : e.getMessage());
        }
    }

    private synchronized void update(Status run, String state, Report report, String error) {
        runs.put(run.id(), new Status(run.id(), run.source(), run.transformerId(), state, report, error));
        if (!"RUNNING".equals(state)) active = null;
    }

    public synchronized Status status(UUID id) {
        Status run = runs.get(id);
        if (run == null) throw new ApiV5Exception(HttpStatus.NOT_FOUND, "EVALUATION_NOT_FOUND", "Evaluation is no longer available");
        return run;
    }
}
