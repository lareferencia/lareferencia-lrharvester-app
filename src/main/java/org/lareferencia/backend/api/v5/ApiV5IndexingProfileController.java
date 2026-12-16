package org.lareferencia.backend.api.v5;

import java.util.List;

import org.lareferencia.backend.api.v5.ApiV5IndexingProfileService.ProfileRequest;
import org.lareferencia.backend.api.v5.ApiV5WorkerConfigurationDtos.WorkerConfigurationResponse;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/v5/indexing-profiles")
@PreAuthorize("hasRole('ADMIN')")
public class ApiV5IndexingProfileController {
    private final ApiV5IndexingProfileService profiles;
    private final ApiV5WorkerConfigurationService workers;

    public ApiV5IndexingProfileController(ApiV5IndexingProfileService profiles, ApiV5WorkerConfigurationService workers) {
        this.profiles = profiles;
        this.workers = workers;
    }

    @GetMapping
    public List<WorkerConfigurationResponse> list() {
        return workers.list().stream()
                .filter(row -> "SOLR_INDEX".equals(row.definition().path("profile").path("type").asText())).toList();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public WorkerConfigurationResponse create(@Valid @RequestBody ProfileRequest request, Authentication authentication) {
        return profiles.create(request, authentication.getName());
    }

    @PutMapping("/{key}")
    public WorkerConfigurationResponse replace(@PathVariable String key, @Valid @RequestBody ProfileRequest request,
            Authentication authentication) {
        return profiles.replace(key, request, authentication.getName());
    }
}
