package org.lareferencia.backend.api.v5;

import java.io.StringReader;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import javax.xml.parsers.DocumentBuilderFactory;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.lareferencia.core.metadata.OAIRecordMetadata;
import org.lareferencia.core.util.PathUtils;
import org.lareferencia.core.worker.validation.ITransformerRule;
import org.lareferencia.core.worker.validation.IValidatorRule;
import org.lareferencia.core.worker.validation.SQLiteEnrichmentEdition;
import org.lareferencia.core.worker.validation.transformer.ImportEnrichments;
import org.lareferencia.core.worker.validation.validator.ContentValidatorResult;
import org.lareferencia.core.worker.validation.xpath.XPathOccurrenceSelector;
import org.lareferencia.core.worker.validation.xpath.XPathEvaluation;
import org.lareferencia.core.worker.validation.xpath.XPathEvaluator;
import org.lareferencia.core.worker.validation.xpath.XPathRuleException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.xml.sax.InputSource;

@Service
public class RulePreviewService {
    public record Request(@NotBlank String identifier, @NotNull RuleSampleService.Version version,
            @NotBlank String hash, @NotBlank String typeId, @NotNull JsonNode configuration,
            Boolean mandatory, String quantifier) {}

    public record ConditionRequest(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "OAI-PMH identifier of the loaded record.")
            @NotBlank String identifier, @NotNull RuleSampleService.Version version,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Hash returned when the XML sample was loaded.")
            @NotBlank String hash,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, example = "boolean(//dc:title)",
                    description = "A nonblank XPath 1.0 expression that returns a boolean. "
                            + "An omitted or blank condition returns HTTP 422 with code XPATH_CONDITION_REQUIRED.")
            String applyWhen, Map<String, String> namespaces) {}
    public record ConditionResult(
            @Schema(description = "True when the selected record satisfies applyWhen.") boolean applies) {}

    public sealed interface Result permits Validation, Transformation {}
    public record Validation(boolean valid, boolean applicable, List<ContentValidatorResult> occurrences,
            @JsonInclude(JsonInclude.Include.NON_NULL) XPathEvaluation xpath) implements Result {}
    public record Transformation(String xml, boolean xmlChanged, String identifier) implements Result {}

    private final RuleSampleService samples;
    private final ApiV5ManagementService rules;
    private final Path store;

    public RulePreviewService(RuleSampleService samples, ApiV5ManagementService rules,
            @Value("${store.basepath:/tmp/data/}") String store) {
        this.samples = samples;
        this.rules = rules;
        this.store = Path.of(store);
    }

    public Result run(long snapshotId, Request request) {
        var input = samples.loadForPreview(snapshotId, request.identifier(), request.version(), request.hash());
        Object rule = rules.instantiateDraft(request.typeId(), request.configuration(), request.mandatory(), request.quantifier());
        OAIRecordMetadata metadata = parse(input);
        try {
            if (rule instanceof IValidatorRule validator) {
                var result = validator.validate(metadata);
                return new Validation(result.getValid(), result.isApplicable(), result.getResults(), result.getXPathEvaluation());
            }
            String before = metadata.toString();
            apply((ITransformerRule) rule, input, metadata);
            String after = metadata.toString();
            boolean changed = !Objects.equals(before, after);
            return new Transformation(changed ? after : input.xml(), changed, input.record().getIdentifier());
        } catch (XPathRuleException e) {
            throw e;
        } catch (Exception e) {
            throw new ApiV5Exception(HttpStatus.UNPROCESSABLE_ENTITY, "RULE_EXECUTION_FAILED",
                    "Could not execute the rule" + (e.getMessage() == null ? "." : ": " + e.getMessage()));
        }
    }

    /** Evaluate the scope of an unfinished rule against the exact XML selected in the editor. */
    public ConditionResult previewCondition(long snapshotId, ConditionRequest request) {
        if (request.applyWhen() == null || request.applyWhen().isBlank()) {
            throw new XPathRuleException("XPATH_CONDITION_REQUIRED", "applyWhen", "Enter an XPath condition to test.");
        }
        var input = samples.loadForPreview(snapshotId, request.identifier(), request.version(), request.hash());
        var evaluator = new XPathEvaluator(request.namespaces() == null ? Map.of() : request.namespaces());
        var condition = evaluator.booleanExpression(request.applyWhen(), "applyWhen");
        return new ConditionResult(condition.test(parse(input).getDOMDocument()));
    }

    public record SelectionRequest(@NotBlank String identifier, @NotNull RuleSampleService.Version version,
            @NotBlank String hash, @NotBlank String expression, Map<String, String> namespaces) {}
    public record SelectionResult(int count, List<String> sample) {}

    /** Show the selected elements independently of the unfinished rule's other settings. */
    public SelectionResult previewSelection(long snapshotId, SelectionRequest request) {
        var input = samples.loadForPreview(snapshotId, request.identifier(), request.version(), request.hash());
        var selector = new XPathOccurrenceSelector();
        selector.setExpression(request.expression());
        selector.setNamespaces(request.namespaces());
        var nodes = selector.select(parse(input), true);
        return new SelectionResult(nodes.size(), nodes.stream().limit(10).map(node -> {
            String text = node.getTextContent();
            int end = text.offsetByCodePoints(0, Math.min(160, text.codePointCount(0, text.length())));
            return end < text.length() ? text.substring(0, end) + "…" : text;
        }).toList());
    }

    private static OAIRecordMetadata parse(RuleSampleService.PreviewInput input) {
        try {
            var factory = DocumentBuilderFactory.newDefaultNSInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            var dom = factory.newDocumentBuilder().parse(new InputSource(new StringReader(input.xml())));
            return new OAIRecordMetadata(input.record().getIdentifier(), dom);
        } catch (Exception e) {
            throw new ApiV5Exception(HttpStatus.UNPROCESSABLE_ENTITY, "SAMPLE_XML_INVALID", "Cannot parse the selected XML.");
        }
    }

    private void apply(ITransformerRule rule, RuleSampleService.PreviewInput input, OAIRecordMetadata metadata) throws Exception {
        if (rule instanceof ImportEnrichments enrichment) {
            // The worker pins a read-only edition per run. A preview owns it for this request.
            String network = input.snapshot().getNetwork().getAcronym();
            var file = store.resolve(PathUtils.sanitizeNetworkAcronym(network)).resolve("enrichments").resolve(enrichment.getFilename());
            try (var edition = new SQLiteEnrichmentEdition(file, network)) {
                enrichment.bind(edition);
                enrichment.transform(input.snapshot(), input.record(), metadata);
            }
        } else {
            rule.transform(input.snapshot(), input.record(), metadata);
        }
    }
}
