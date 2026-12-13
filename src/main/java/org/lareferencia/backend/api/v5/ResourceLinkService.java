package org.lareferencia.backend.api.v5;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import org.lareferencia.core.metadata.ResourceLinkSelectors;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import javax.xml.xpath.XPathNodes;
import org.lareferencia.core.domain.NetworkSnapshot;
import org.lareferencia.core.metadata.SnapshotMetadata;
import org.lareferencia.core.metadata.XOAIXPATHHelper;
import org.lareferencia.core.worker.harvesting.HarvestingConfigurationStore;
import org.lareferencia.core.worker.validation.xpath.XPathEvaluator;
import org.lareferencia.core.worker.validation.xpath.XPathRuleException;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.w3c.dom.Node;

@Service
public class ResourceLinkService {
    private final Environment environment;
    private final HarvestingConfigurationStore harvests;
    private final RuleSampleService samples;

    ResourceLinkService(Environment environment, HarvestingConfigurationStore harvests, RuleSampleService samples) {
        this.environment = environment;
        this.harvests = harvests;
        this.samples = samples;
    }

    public record Selector(String format, String xpath, String origin) {}

    public List<Selector> defaults() {
        return ResourceLinkSelectors.DEFAULT_FIELDS.keySet().stream().sorted().map(this::installationSelector).toList();
    }

    private Selector installationSelector(String format) {
        String field = ResourceLinkSelectors.DEFAULT_FIELDS.get(format);
        if (field == null) throw new ApiV5Exception(HttpStatus.UNPROCESSABLE_ENTITY,
                "RESOURCE_FORMAT_UNKNOWN", "The historical storage format is unavailable or unsupported.");
        String property = environment.getProperty("metadata.resource-link.xpath." + format, "").strip();
        return property.isEmpty() ? new Selector(format, XOAIXPATHHelper.getXPATH(field), "platform")
                : new Selector(format, property, "installation");
    }

    private static ApiV5Exception invalid(String field) {
        return new ApiV5Exception(HttpStatus.UNPROCESSABLE_ENTITY, "RESOURCE_XPATH_INVALID",
                field + " must be an XPath 1.0 expression selecting nodes.");
    }

    private static Function<Node, XPathNodes> compile(String expression, String field) {
        try {
            return new XPathEvaluator(Map.of()).nodeSelection(expression, field);
        } catch (XPathRuleException e) {
            throw invalid(field);
        }
    }

    String format(NetworkSnapshot snapshot) {
        var context = new SnapshotMetadata(snapshot.getId());
        context.setNetwork(snapshot.getNetwork());
        try {
            return harvests.storedSchema(context);
        } catch (IOException e) {
            throw new ApiV5Exception(HttpStatus.UNPROCESSABLE_ENTITY, "RESOURCE_FORMAT_UNKNOWN",
                    "Historical storage format is unavailable.");
        }
    }

    List<String> resolve(NetworkSnapshot snapshot, String identifier) {
        String format = format(snapshot);
        Selector selector = installationSelector(format);
        String xpath = snapshot.getNetwork().getResourceLinkXpaths().getOrDefault(format, selector.xpath());
        return preview(snapshot.getId(), identifier, xpath);
    }

    List<String> preview(long snapshotId, String identifier, String xpath) {
        var selected = compile(xpath, "xpath");
        var sample = samples.sample(snapshotId, identifier, RuleSampleService.Version.ORIGINAL);
        return urls(selected.apply(StoredMetadataXml.parse(sample.xml())));
    }

    static List<String> urls(XPathNodes nodes) {
        var result = new LinkedHashSet<String>();
        for (Node node : nodes) {
            String value = node.getTextContent();
            if (value == null || value.isBlank()) continue;
            value = value.strip();
            try {
                URI uri = new URI(value).parseServerAuthority();
                if (("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                        && uri.getHost() != null && uri.getPort() <= 65535) result.add(value);
            } catch (URISyntaxException ignored) {
                // A metadata identifier may be free text or a non-resolvable identifier.
            }
        }
        return List.copyOf(result);
    }
}
