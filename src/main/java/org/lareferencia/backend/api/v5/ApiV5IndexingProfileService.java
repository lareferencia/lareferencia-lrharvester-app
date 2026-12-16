package org.lareferencia.backend.api.v5;

import org.lareferencia.backend.api.v5.ApiV5WorkerConfigurationDtos.WorkerConfigurationResponse;
import org.lareferencia.core.task.ApplicationActionCatalogService;
import org.lareferencia.core.task.ApplicationActionPolicyException;
import org.lareferencia.core.task.ApplicationWorkerConfigurationService;
import org.lareferencia.core.task.NetworkActionkManager;
import org.lareferencia.core.worker.indexing.SolrIndexProfile;
import org.lareferencia.core.worker.indexing.SolrIndexProfiles;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.constraints.NotNull;

/** A duplicate is a new profile with prefilled settings. No source policies or results are involved. */
@Service
public class ApiV5IndexingProfileService {
    public record ProfileRequest(String identifier, String name, @NotNull JsonNode configuration) { }

    private final NetworkActionkManager manager;
    private final SolrIndexProfiles profiles;
    private final ApplicationWorkerConfigurationService workers;
    private final ApplicationActionCatalogService catalog;

    public ApiV5IndexingProfileService(NetworkActionkManager manager, SolrIndexProfiles profiles,
            ApplicationWorkerConfigurationService workers, ApplicationActionCatalogService catalog) {
        this.manager = manager;
        this.profiles = profiles;
        this.workers = workers;
        this.catalog = catalog;
    }

    @Transactional
    public WorkerConfigurationResponse create(ProfileRequest request, String user) {
        return save(null, request, user);
    }

    @Transactional
    public WorkerConfigurationResponse replace(String key, ProfileRequest request, String user) {
        return save(key, request, user);
    }

    private WorkerConfigurationResponse save(String key, ProfileRequest request, String user) {
        String engine = manager.getEngineType();
        if (!"legacy".equals(engine)) {
            throw new ApplicationActionPolicyException("INDEX_PROFILE_UNAVAILABLE", "Requires the legacy engine.");
        }
        var profile = profiles.custom(request.identifier(), request.name());
        boolean creating = key == null;
        if (!creating) {
            var current = workers.require(engine, key);
            if (!key.equals(profile.getKey()) || !current.isAvailable() || !SolrIndexProfiles.isCustom(current.getDefinition())) {
                throw new ApplicationActionPolicyException("INDEX_PROFILE_INVALID", "Profile identity cannot be changed.");
            }
        }
        checkIdentity(engine, key, profile);
        var saved = workers.saveProfile(engine, profile, request.configuration(), user);
        catalog.saveProfileActions(engine, profiles.actions(profile), creating, user);
        return ApiV5WorkerConfigurationService.response(saved);
    }

    private void checkIdentity(String engine, String currentKey, SolrIndexProfile profile) {
        for (var row : workers.list(engine)) {
            if (row.getWorkerKey().equals(currentKey)) continue;
            JsonNode definition = row.getDefinition();
            String result = definition.path("resultKey").asText(definition.path("beanName").asText());
            if (profile.getKey().equalsIgnoreCase(row.getWorkerKey()) || profile.resultKey().equalsIgnoreCase(result)
                    || profile.getProfile().name().equalsIgnoreCase(definition.path("profile").path("name").asText(""))) {
                throw new ApplicationActionPolicyException("INDEX_PROFILE_CONFLICT", "Profile identifier or name already in use.");
            }
        }
    }
}
