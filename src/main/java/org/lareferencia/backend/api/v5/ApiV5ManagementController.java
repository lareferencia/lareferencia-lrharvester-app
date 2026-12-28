package org.lareferencia.backend.api.v5;

import static org.lareferencia.backend.api.v5.ApiV5Dtos.*;

import org.lareferencia.core.transfer.NetworkAttributeProfiles.AttributeProfileResponse;
import java.util.List;
import java.util.Locale;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import jakarta.validation.Valid;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Validator;
import org.lareferencia.backend.security.LocalAuthorizationService;

@RestController
@RequestMapping(path = "/api/v5", produces = MediaType.APPLICATION_JSON_VALUE)
public class ApiV5ManagementController {
    private final ApiV5ManagementService service;
    private final ObjectMapper objectMapper;
    private final ApiV5NetworkSummaryService summaries;
    private final ApiV5AttributeProfileService attributeProfiles;
    private final Validator requestValidator;
    private final LocalAuthorizationService authorization;

    public ApiV5ManagementController(ApiV5ManagementService service, ObjectMapper objectMapper) {
        this(service, objectMapper, null, null, null, null);
    }

    public ApiV5ManagementController(ApiV5ManagementService service, ObjectMapper objectMapper,
            ApiV5NetworkSummaryService summaries, ApiV5AttributeProfileService attributeProfiles) {
        this(service, objectMapper, summaries, attributeProfiles, null, null);
    }

    public ApiV5ManagementController(ApiV5ManagementService service, ObjectMapper objectMapper,
            ApiV5NetworkSummaryService summaries, ApiV5AttributeProfileService attributeProfiles,
            Validator requestValidator) {
        this(service, objectMapper, summaries, attributeProfiles, requestValidator, null);
    }

    public ApiV5ManagementController(ApiV5ManagementService service, ObjectMapper objectMapper,
            ApiV5NetworkSummaryService summaries, ApiV5AttributeProfileService attributeProfiles,
            Validator requestValidator, LocalAuthorizationService authorization) {
        this(service, objectMapper, summaries, attributeProfiles, requestValidator, authorization, null);
    }

    @Autowired
    public ApiV5ManagementController(ApiV5ManagementService service, ObjectMapper objectMapper,
            ApiV5NetworkSummaryService summaries, ApiV5AttributeProfileService attributeProfiles,
            Validator requestValidator, LocalAuthorizationService authorization, ApiV5NetworkTagQueryService tagQueries) {
        this.tagQueries = tagQueries;
        this.service = service;
        this.objectMapper = objectMapper;
        this.summaries = summaries;
        this.attributeProfiles = attributeProfiles;
        this.requestValidator = requestValidator;
        this.authorization = authorization;
    }

    private final ApiV5NetworkTagQueryService tagQueries;

    @GetMapping("/network-tags")
    @PreAuthorize("isAuthenticated()")
    public List<String> networkTags(Authentication authentication) {
        return tagQueries.vocabulary(authorization == null ? null : authorization.readableNetworkIds(authentication));
    }

    @GetMapping("/network-indexers")
    @PreAuthorize("isAuthenticated()")
    public List<String> networkIndexers(Authentication authentication) {
        return summaries.indexers(authorization == null ? null : authorization.readableNetworkIds(authentication));
    }

    @GetMapping("/capabilities")
    @PreAuthorize("hasRole('ADMIN')")
    public CapabilityResponse capabilities() { return service.capabilities(); }

    @GetMapping("/networks")
    @PreAuthorize("isAuthenticated()")
    public PageResponse<NetworkResponse> networks(@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size,
            @RequestParam(required = false, name = "tag") List<String> tags,
            @RequestParam(required = false) String tagMode, Authentication authentication) {
        List<Long> allowed = authorization == null ? null : authorization.readableNetworkIds(authentication);
        return tags == null && tagMode == null ? service.listNetworks(validPage(page), validSize(size), allowed)
                : tagQueries.list(validPage(page), validSize(size), allowed, tags, tagMode);
    }

    @GetMapping("/network-summaries")
    @PreAuthorize("isAuthenticated()")
    public PageResponse<NetworkSummaryResponse> networkSummaries(@RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size, @RequestParam(defaultValue = "id,asc") String sort,
            @RequestParam(required = false) String q, @RequestParam(required = false) String acronym,
            @RequestParam(required = false) String name, @RequestParam(required = false) String institutionName,
            @RequestParam(required = false) Boolean published, @RequestParam(required = false) String snapshotStatus,
            @RequestParam(required = false) String indexStatus, @RequestParam(required = false, name = "tag") List<String> tags,
            @RequestParam(required = false) String tagMode,
            @RequestParam(required = false) List<String> harvestState, @RequestParam(required = false) List<String> indexState,
            @RequestParam(required = false) String validHarvest, @RequestParam(required = false) String indexer,
            @RequestParam(defaultValue = "false") boolean failuresOnly, Authentication authentication) {
        List<Long> allowed = authorization == null ? null : authorization.readableNetworkIds(authentication);
        if (harvestState != null || indexState != null || validHarvest != null || indexer != null || failuresOnly)
            return summaries.list(validPage(page), validSize(size), sort, q, acronym, name, institutionName, published,
                    snapshotStatus, indexStatus, allowed, tags, tagMode,
                    new ApiV5NetworkSummaryQuery.Filters(harvestState, indexState, validHarvest, indexer, failuresOnly));
        return summaries.list(validPage(page), validSize(size), sort, q, acronym, name, institutionName, published,
                snapshotStatus, indexStatus, allowed, tags, tagMode);
    }


    @GetMapping("/attribute-profiles")
    @PreAuthorize("hasRole('ADMIN')")
    public List<AttributeProfileResponse> attributeProfiles() { return attributeProfiles.list(); }

    @GetMapping("/attribute-profiles/{typeId}")
    @PreAuthorize("hasRole('ADMIN')")
    public AttributeProfileResponse attributeProfile(@PathVariable String typeId) { return attributeProfiles.get(typeId); }

    @PostMapping(path = "/networks", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<NetworkResponse> createNetwork(@Valid @RequestBody NetworkRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.createNetwork(request));
    }

    @GetMapping("/networks/{id}")
    @PreAuthorize("isAuthenticated()")
    public NetworkResponse network(@PathVariable Long id, Authentication authentication) {
        if (authorization != null) authorization.requireNetworkRead(authentication, id);
        return service.network(id);
    }

    @PutMapping(path = "/networks/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasRole('ADMIN')")
    public NetworkResponse replaceNetwork(@PathVariable Long id, @Valid @RequestBody NetworkRequest request) { return service.replaceNetwork(id, request); }

    @PatchMapping(path = "/networks/{id}", consumes = { "application/merge-patch+json", MediaType.APPLICATION_JSON_VALUE })
    @PreAuthorize("hasRole('ADMIN')")
    public NetworkResponse patchNetwork(@PathVariable Long id, @RequestBody JsonNode patch) {
        ObjectNode current = objectMapper.valueToTree(service.network(id));
        merge(current, patch);
        return service.replaceNetwork(id, patchedRequest(current, NetworkRequest.class));
    }

    @DeleteMapping("/networks/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<CommandReceipt> deleteNetwork(@PathVariable Long id,
            @RequestHeader(value = "X-Confirm-Network-Deletion", required = false) String confirmation) {
        return ResponseEntity.accepted().body(service.deleteNetwork(id, confirmation));
    }

    @GetMapping("/networks/{id}/snapshots")
    @PreAuthorize("isAuthenticated()")
    public PageResponse<SnapshotResponse> snapshots(@PathVariable Long id, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size, Authentication authentication) {
        if (authorization != null) authorization.requireNetworkRead(authentication, id);
        return service.networkSnapshots(id, validPage(page), validSize(size));
    }

    @GetMapping("/networks/{id}/snapshots/latest")
    @PreAuthorize("isAuthenticated()")
    public SnapshotResponse latest(@PathVariable Long id, @RequestParam(defaultValue = "valid") String status, Authentication authentication) {
        if (authorization != null) authorization.requireNetworkRead(authentication, id);
        return service.latestSnapshot(id, status);
    }

    @GetMapping("/runtime/executions")
    @PreAuthorize("hasRole('ADMIN')")
    public List<org.lareferencia.core.task.TaskManager.ExecutionSnapshot> executions() { return service.executions(); }

    @GetMapping("/networks/{id}/runtime")
    @PreAuthorize("hasRole('ADMIN')")
    public List<RuntimeProcessResponse> networkRuntime(@PathVariable Long id) { return service.networkRuntime(id); }

    @PostMapping("/networks/{id}/metadata-cleanup/preview")
    @PreAuthorize("hasRole('ADMIN')")
    public MetadataCleanupPreviewResponse previewMetadataCleanup(@PathVariable Long id) {
        return service.previewMetadataCleanup(id);
    }

    @PostMapping(path = "/networks/{id}/commands", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<CommandReceipt> command(@PathVariable Long id, @Valid @RequestBody CommandRequest request) {
        return ResponseEntity.accepted().body(service.command(id, request));
    }

    @PostMapping(path = "/network-command-batches", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<BatchCommandReceipt> batch(@Valid @RequestBody BatchCommandRequest request) {
        return ResponseEntity.accepted().body(service.batch(request));
    }

    @GetMapping("/validators")
    @PreAuthorize("hasRole('ADMIN')")
    public PageResponse<ValidatorResponse> validators(@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) { return service.listValidators(validPage(page), validSize(size)); }

    @PostMapping(path = "/validators", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ValidatorResponse> createValidator(@Valid @RequestBody ValidatorRequest request) { return ResponseEntity.status(HttpStatus.CREATED).body(service.createValidator(request)); }

    @GetMapping("/validators/{id}") @PreAuthorize("hasRole('ADMIN')") public ValidatorResponse validator(@PathVariable Long id) { return service.validator(id); }
    @GetMapping("/validators/{id}/export") @PreAuthorize("hasRole('ADMIN')") public ConfigurationExport exportValidator(@PathVariable Long id) { return service.exportValidator(id); }
    @PostMapping(path = "/validators/import", consumes = MediaType.APPLICATION_JSON_VALUE) @PreAuthorize("hasRole('ADMIN')") public ResponseEntity<ValidatorResponse> importValidator(@RequestBody JsonNode request) { return ResponseEntity.status(HttpStatus.CREATED).body(service.importValidator(request)); }
    @PutMapping(path = "/validators/{id}", consumes = MediaType.APPLICATION_JSON_VALUE) @PreAuthorize("hasRole('ADMIN')") public ValidatorResponse replaceValidator(@PathVariable Long id, @Valid @RequestBody ValidatorRequest request) { return service.replaceValidator(id, request); }
    @PutMapping(path = "/validators/{id}/metadata", consumes = MediaType.APPLICATION_JSON_VALUE) @PreAuthorize("hasRole('ADMIN')") public ValidatorResponse updateValidatorMetadata(@PathVariable Long id, @Valid @RequestBody ConfigurationMetadataRequest request) { return service.updateValidatorMetadata(id, request); }
    @PatchMapping(path = "/validators/{id}", consumes = { "application/merge-patch+json", MediaType.APPLICATION_JSON_VALUE }) @PreAuthorize("hasRole('ADMIN')") public ValidatorResponse patchValidator(@PathVariable Long id, @RequestBody JsonNode patch) { ObjectNode current = objectMapper.valueToTree(service.validator(id)); merge(current, patch); return service.replaceValidator(id, patchedRequest(current, ValidatorRequest.class)); }
    @PostMapping("/validators/{id}/clone") @PreAuthorize("hasRole('ADMIN')") public ResponseEntity<ValidatorResponse> cloneValidator(@PathVariable Long id) { return ResponseEntity.status(HttpStatus.CREATED).body(service.cloneValidator(id)); }
    @DeleteMapping("/validators/{id}") @PreAuthorize("hasRole('ADMIN')") public ResponseEntity<Void> deleteValidator(@PathVariable Long id) { service.deleteValidator(id); return ResponseEntity.noContent().build(); }
    @GetMapping("/validators/{id}/usage") @PreAuthorize("hasRole('ADMIN')") public UsageResponse validatorUsage(@PathVariable Long id) { return service.validatorUsage(id); }
    @GetMapping("/validators/{id}/rules") @PreAuthorize("hasRole('ADMIN')") public List<RuleResponse> validatorRules(@PathVariable Long id) { return service.validatorRules(id); }
    @GetMapping("/validators/{id}/rules/{ruleId}") @PreAuthorize("hasRole('ADMIN')") public RuleResponse validatorRule(@PathVariable Long id, @PathVariable Long ruleId) { return service.validatorRule(id, ruleId); }
    @PostMapping(path = "/validators/{id}/rules", consumes = MediaType.APPLICATION_JSON_VALUE) @PreAuthorize("hasRole('ADMIN')") public ResponseEntity<RuleResponse> addValidatorRule(@PathVariable Long id, @Valid @RequestBody RuleRequest request) { return ResponseEntity.status(HttpStatus.CREATED).body(service.addValidatorRule(id, request)); }
    @PutMapping(path = "/validators/{id}/rules/{ruleId}", consumes = MediaType.APPLICATION_JSON_VALUE) @PreAuthorize("hasRole('ADMIN')") public RuleResponse updateValidatorRule(@PathVariable Long id, @PathVariable Long ruleId, @Valid @RequestBody RuleRequest request) { return service.updateValidatorRule(id, ruleId, request); }
    @DeleteMapping("/validators/{id}/rules/{ruleId}") @PreAuthorize("hasRole('ADMIN')") public ResponseEntity<Void> deleteValidatorRule(@PathVariable Long id, @PathVariable Long ruleId) { service.deleteValidatorRule(id, ruleId); return ResponseEntity.noContent().build(); }

    @PostMapping("/validators/{id}/rules/copies")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<List<RuleResponse>> copyValidatorRules(@PathVariable Long id, @Valid @RequestBody RuleCopiesRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.copyValidatorRules(id, request.rules()));
    }

    @PostMapping("/validators/{id}/rules/delete")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Void> deleteValidatorRules(@PathVariable Long id, @Valid @RequestBody RuleSelectionRequest request) {
        service.deleteValidatorRules(id, request.ruleIds());
        return ResponseEntity.noContent().build();
    }

    @PutMapping(path = "/validators/{id}/rules/order", consumes = MediaType.APPLICATION_JSON_VALUE) @PreAuthorize("hasRole('ADMIN')") public List<RuleResponse> reorderValidatorRules(@PathVariable Long id, @Valid @RequestBody RuleOrderRequest request) { return service.reorderValidatorRules(id, request); }

    @GetMapping("/transformers") @PreAuthorize("hasRole('ADMIN')") public PageResponse<TransformerResponse> transformers(@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) { return service.listTransformers(validPage(page), validSize(size)); }
    @PostMapping(path = "/transformers", consumes = MediaType.APPLICATION_JSON_VALUE) @PreAuthorize("hasRole('ADMIN')") public ResponseEntity<TransformerResponse> createTransformer(@Valid @RequestBody TransformerRequest request) { return ResponseEntity.status(HttpStatus.CREATED).body(service.createTransformer(request)); }
    @GetMapping("/transformers/{id}") @PreAuthorize("hasRole('ADMIN')") public TransformerResponse transformer(@PathVariable Long id) { return service.transformer(id); }
    @GetMapping("/transformers/{id}/export") @PreAuthorize("hasRole('ADMIN')") public ConfigurationExport exportTransformer(@PathVariable Long id) { return service.exportTransformer(id); }
    @PostMapping(path = "/transformers/import", consumes = MediaType.APPLICATION_JSON_VALUE) @PreAuthorize("hasRole('ADMIN')") public ResponseEntity<TransformerResponse> importTransformer(@RequestBody JsonNode request) { return ResponseEntity.status(HttpStatus.CREATED).body(service.importTransformer(request)); }
    @PutMapping(path = "/transformers/{id}", consumes = MediaType.APPLICATION_JSON_VALUE) @PreAuthorize("hasRole('ADMIN')") public TransformerResponse replaceTransformer(@PathVariable Long id, @Valid @RequestBody TransformerRequest request) { return service.replaceTransformer(id, request); }
    @PutMapping(path = "/transformers/{id}/metadata", consumes = MediaType.APPLICATION_JSON_VALUE) @PreAuthorize("hasRole('ADMIN')") public TransformerResponse updateTransformerMetadata(@PathVariable Long id, @Valid @RequestBody ConfigurationMetadataRequest request) { return service.updateTransformerMetadata(id, request); }
    @PatchMapping(path = "/transformers/{id}", consumes = { "application/merge-patch+json", MediaType.APPLICATION_JSON_VALUE }) @PreAuthorize("hasRole('ADMIN')") public TransformerResponse patchTransformer(@PathVariable Long id, @RequestBody JsonNode patch) { ObjectNode current = objectMapper.valueToTree(service.transformer(id)); merge(current, patch); return service.replaceTransformer(id, patchedRequest(current, TransformerRequest.class)); }
    @PostMapping("/transformers/{id}/clone") @PreAuthorize("hasRole('ADMIN')") public ResponseEntity<TransformerResponse> cloneTransformer(@PathVariable Long id) { return ResponseEntity.status(HttpStatus.CREATED).body(service.cloneTransformer(id)); }
    @DeleteMapping("/transformers/{id}") @PreAuthorize("hasRole('ADMIN')") public ResponseEntity<Void> deleteTransformer(@PathVariable Long id) { service.deleteTransformer(id); return ResponseEntity.noContent().build(); }
    @GetMapping("/transformers/{id}/usage") @PreAuthorize("hasRole('ADMIN')") public UsageResponse transformerUsage(@PathVariable Long id) { return service.transformerUsage(id); }
    @GetMapping("/transformers/{id}/rules") @PreAuthorize("hasRole('ADMIN')") public List<RuleResponse> transformerRules(@PathVariable Long id) { return service.transformerRules(id); }
    @GetMapping("/transformers/{id}/rules/{ruleId}") @PreAuthorize("hasRole('ADMIN')") public RuleResponse transformerRule(@PathVariable Long id, @PathVariable Long ruleId) { return service.transformerRule(id, ruleId); }
    @PostMapping(path = "/transformers/{id}/rules", consumes = MediaType.APPLICATION_JSON_VALUE) @PreAuthorize("hasRole('ADMIN')") public ResponseEntity<RuleResponse> addTransformerRule(@PathVariable Long id, @Valid @RequestBody RuleRequest request) { return ResponseEntity.status(HttpStatus.CREATED).body(service.addTransformerRule(id, request)); }
    @PutMapping(path = "/transformers/{id}/rules/{ruleId}", consumes = MediaType.APPLICATION_JSON_VALUE) @PreAuthorize("hasRole('ADMIN')") public RuleResponse updateTransformerRule(@PathVariable Long id, @PathVariable Long ruleId, @Valid @RequestBody RuleRequest request) { return service.updateTransformerRule(id, ruleId, request); }
    @DeleteMapping("/transformers/{id}/rules/{ruleId}") @PreAuthorize("hasRole('ADMIN')") public ResponseEntity<Void> deleteTransformerRule(@PathVariable Long id, @PathVariable Long ruleId) { service.deleteTransformerRule(id, ruleId); return ResponseEntity.noContent().build(); }

    @PostMapping("/transformers/{id}/rules/copies")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<List<RuleResponse>> copyTransformerRules(@PathVariable Long id, @Valid @RequestBody RuleCopiesRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.copyTransformerRules(id, request.rules()));
    }

    @PostMapping("/transformers/{id}/rules/delete")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Void> deleteTransformerRules(@PathVariable Long id, @Valid @RequestBody RuleSelectionRequest request) {
        service.deleteTransformerRules(id, request.ruleIds());
        return ResponseEntity.noContent().build();
    }

    @PutMapping(path = "/transformers/{id}/rules/order", consumes = MediaType.APPLICATION_JSON_VALUE) @PreAuthorize("hasRole('ADMIN')") public List<RuleResponse> reorderTransformerRules(@PathVariable Long id, @Valid @RequestBody RuleOrderRequest request) { return service.reorderTransformerRules(id, request); }

    @GetMapping("/rule-types") @PreAuthorize("hasRole('ADMIN')") public List<RuleTypeResponse> ruleTypes(@RequestParam(required = false) String kind, @RequestParam(required = false) String locale) { return service.ruleTypes(kind, locale == null ? Locale.ROOT : Locale.forLanguageTag(locale)); }
    @GetMapping("/rule-types/{typeId}") @PreAuthorize("hasRole('ADMIN')") public RuleTypeResponse ruleType(@PathVariable String typeId, @RequestParam(required = false) String locale) { return service.ruleType(typeId, locale == null ? Locale.ROOT : Locale.forLanguageTag(locale)); }
    @PostMapping(path = "/rule-types/{typeId}/validate", consumes = MediaType.APPLICATION_JSON_VALUE) @PreAuthorize("hasRole('ADMIN')") public RuleConfigurationValidationResponse validateRuleConfiguration(@PathVariable String typeId, @Valid @RequestBody RuleConfigurationValidationRequest request) { return service.validateRuleConfiguration(typeId, request); }
    @GetMapping("/snapshots/{id}") @PreAuthorize("isAuthenticated()") public SnapshotResponse snapshot(@PathVariable Long id, Authentication authentication) {
        if (authorization != null) authorization.requireSnapshotRead(authentication, id);
        return service.snapshot(id);
    }
    @GetMapping("/runtime/summary") @PreAuthorize("hasRole('ADMIN')") public RuntimeSummaryResponse runtime() { return service.runtime(); }

    private int validPage(int page) { if (page < 0) throw new ApiV5Exception(HttpStatus.BAD_REQUEST, "PAGE_INVALID", "page must be zero or greater"); return page; }
    private int validSize(int size) { if (size < 1 || size > 200) throw new ApiV5Exception(HttpStatus.BAD_REQUEST, "SIZE_INVALID", "size must be between 1 and 200"); return size; }
    private void merge(ObjectNode target, JsonNode patch) { if (!patch.isObject()) throw new ApiV5Exception(HttpStatus.UNPROCESSABLE_ENTITY, "PATCH_INVALID", "Merge patch must be an object"); patch.fields().forEachRemaining(field -> { if (field.getValue().isNull()) target.putNull(field.getKey()); else target.set(field.getKey(), field.getValue()); }); }
    private <T> T patchedRequest(ObjectNode source, Class<T> type) {
        T request = objectMapper.convertValue(source, type);
        if (requestValidator != null) {
            java.util.Set<ConstraintViolation<T>> violations = requestValidator.validate(request);
            if (!violations.isEmpty()) throw new ConstraintViolationException(violations);
        }
        return request;
    }
}
