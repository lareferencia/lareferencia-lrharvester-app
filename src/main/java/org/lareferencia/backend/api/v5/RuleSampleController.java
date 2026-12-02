package org.lareferencia.backend.api.v5;

import java.util.List;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v5/rule-samples")
@PreAuthorize("hasRole('ADMIN')")
public class RuleSampleController {
    private final RuleSampleService samples;

    private final RulePreviewService previews;

    public RuleSampleController(RuleSampleService samples, RulePreviewService previews) {
        this.samples = samples;
        this.previews = previews;
    }

    @GetMapping("/networks")
    public List<RuleSampleService.Source> networks() {
        return samples.sources();
    }

    @GetMapping("/networks/{id}/snapshots")
    public List<RuleSampleService.Harvest> harvests(@PathVariable long id) {
        return samples.harvests(id);
    }

    @GetMapping("/snapshots/{id}/record")
    public RuleSampleService.Sample sample(@PathVariable long id, @RequestParam(required = false) String identifier,
            @RequestParam(required = false) RuleSampleService.Version version) {
        return samples.sample(id, identifier, version);
    }

    @PostMapping("/snapshots/{id}/preview")
    public RulePreviewService.Result preview(@PathVariable long id, @Valid @RequestBody RulePreviewService.Request request) {
        return previews.run(id, request);
    }

    @PostMapping("/snapshots/{id}/preview-selection")
    public RulePreviewService.SelectionResult previewSelection(@PathVariable long id,
            @Valid @RequestBody RulePreviewService.SelectionRequest request) {
        return previews.previewSelection(id, request);
    }

    @Operation(summary = "Test the applicability condition of a draft XPath rule",
            description = "Evaluates applyWhen on the selected original or published XML. "
                    + "The result indicates whether the rule applies to that record.")
    @PostMapping(path = "/snapshots/{id}/preview-condition", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    public RulePreviewService.ConditionResult previewCondition(@PathVariable long id,
            @Valid @RequestBody RulePreviewService.ConditionRequest request) {
        return previews.previewCondition(id, request);
    }
}
