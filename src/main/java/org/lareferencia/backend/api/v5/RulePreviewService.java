package org.lareferencia.backend.api.v5;

import java.io.StringReader;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import javax.xml.parsers.DocumentBuilderFactory;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.lareferencia.core.metadata.OAIRecordMetadata;
import org.lareferencia.core.util.PathUtils;
import org.lareferencia.core.worker.validation.ITransformerRule;
import org.lareferencia.core.worker.validation.IValidatorRule;
import org.lareferencia.core.worker.validation.SQLiteEnrichmentEdition;
import org.lareferencia.core.worker.validation.transformer.ImportEnrichments;
import org.lareferencia.core.worker.validation.validator.ContentValidatorResult;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.xml.sax.InputSource;

@Service
public class RulePreviewService {
    public record Request(@NotBlank String identifier, @NotNull RuleSampleService.Version version,
            @NotBlank String hash, @NotBlank String typeId, @NotNull JsonNode configuration,
            Boolean mandatory, String quantifier) {}

    public sealed interface Result permits Validation, Transformation {}
    public record Validation(boolean valid, List<ContentValidatorResult> occurrences) implements Result {}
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
                return new Validation(result.getValid(), result.getResults());
            }
            String before = metadata.toString();
            apply((ITransformerRule) rule, input, metadata);
            String after = metadata.toString();
            boolean changed = !Objects.equals(before, after);
            return new Transformation(changed ? after : input.xml(), changed, input.record().getIdentifier());
        } catch (Exception e) {
            throw new ApiV5Exception(HttpStatus.UNPROCESSABLE_ENTITY, "RULE_EXECUTION_FAILED",
                    "Could not execute the rule" + (e.getMessage() == null ? "." : ": " + e.getMessage()));
        }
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
