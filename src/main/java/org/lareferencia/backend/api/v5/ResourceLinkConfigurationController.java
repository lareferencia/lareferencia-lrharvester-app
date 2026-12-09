package org.lareferencia.backend.api.v5;

import java.util.List;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.lareferencia.core.repository.jpa.NetworkSnapshotRepository;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v5/resource-link-settings")
@PreAuthorize("hasRole('ADMIN')")
public class ResourceLinkConfigurationController {
    private final ResourceLinkService links;
    private final NetworkSnapshotRepository snapshots;

    ResourceLinkConfigurationController(ResourceLinkService links, NetworkSnapshotRepository snapshots) {
        this.links = links;
        this.snapshots = snapshots;
    }

    @GetMapping
    public List<ResourceLinkService.Selector> defaults() {
        return links.defaults();
    }

    public record Preview(long snapshotId, long networkId, String identifier, @NotBlank String format,
                          @NotBlank String xpath) {
        public Preview {
            // The catalog selects the first active record when no identifier is supplied.
            identifier = identifier == null || identifier.isBlank() ? null : identifier.strip();
        }
    }

    @PostMapping("/preview")
    public List<String> preview(@Valid @RequestBody Preview request) {
        var snapshot = snapshots.findById(request.snapshotId())
                .filter(row -> !Boolean.TRUE.equals(row.isDeleted()) && row.getNetwork().getId() == request.networkId())
                .orElseThrow(() -> new ApiV5Exception(HttpStatus.NOT_FOUND, "SNAPSHOT_NOT_FOUND", "Snapshot not found."));
        if (!request.format().equals(links.format(snapshot)))
            throw new ApiV5Exception(HttpStatus.UNPROCESSABLE_ENTITY, "RESOURCE_FORMAT_MISMATCH",
                    "Choose a snapshot with the selected storage format.");
        return links.preview(snapshot.getId(), request.identifier(), request.xpath());
    }
}
