package org.lareferencia.backend.api.v5;

import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v5/dark")
@PreAuthorize("hasRole('ADMIN')")
public class ApiV5DarkEvaluationController {
    public record Request(Long snapshotId, Long transformerId) {}

    private final DarkCollectionEvaluations evaluations;

    public ApiV5DarkEvaluationController(DarkCollectionEvaluations evaluations) {
        this.evaluations = evaluations;
    }

    @GetMapping("/networks/{networkId}/evaluation-source")
    public DarkCollectionEvaluations.Source source(@PathVariable long networkId) {
        return evaluations.source(networkId);
    }

    @PostMapping("/networks/{networkId}/evaluations")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public DarkCollectionEvaluations.Status start(@PathVariable long networkId, @RequestBody Request request) {
        if (request.snapshotId() == null || request.snapshotId() <= 0
                || (request.transformerId() != null && request.transformerId() <= 0)) {
            throw new ApiV5Exception(HttpStatus.BAD_REQUEST, "INVALID_EVALUATION_SELECTION", "Invalid snapshot or transformer ID");
        }
        return evaluations.start(networkId, request.snapshotId(), request.transformerId());
    }

    @GetMapping("/evaluations/{id}")
    public DarkCollectionEvaluations.Status status(@PathVariable UUID id) {
        return evaluations.status(id);
    }
}
