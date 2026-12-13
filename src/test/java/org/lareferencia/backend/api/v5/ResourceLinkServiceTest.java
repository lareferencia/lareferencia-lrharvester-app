package org.lareferencia.backend.api.v5;

import java.util.Map;
import org.lareferencia.core.metadata.ResourceLinkSelectors;
import org.junit.jupiter.api.Test;
import org.lareferencia.core.domain.Network;
import org.lareferencia.core.domain.NetworkSnapshot;
import org.lareferencia.core.metadata.SnapshotMetadata;
import org.lareferencia.core.worker.harvesting.HarvestingConfigurationStore;
import org.springframework.mock.env.MockEnvironment;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ResourceLinkServiceTest {
    private final MockEnvironment environment = new MockEnvironment();
    private final RuleSampleService samples = mock(RuleSampleService.class);
    private final HarvestingConfigurationStore harvests = mock(HarvestingConfigurationStore.class);
    private final ResourceLinkService links = new ResourceLinkService(environment, harvests, samples);

    @Test
    void resolvesHistoricalFormatWithSourceThenInstallationThenBuiltInPrecedence() throws Exception {
        Network source = new Network();
        source.setMetadataStoreSchema("xoai");
        var snapshot = mock(NetworkSnapshot.class);
        when(snapshot.getNetwork()).thenReturn(source);
        when(snapshot.getId()).thenReturn(10L);
        when(harvests.storedSchema(any(SnapshotMetadata.class))).thenReturn("xoai_openaire");
        String xml = """
                <metadata xmlns="http://www.lyncode.com/xoai"><element name="datacite">
                  <element name="identifier"><field name="value">10.1234/abc</field></element>
                  <element name="identifier"><field name="value"> http://first.example/item </field></element>
                  <element name="identifier"><field name="value">https://</field></element>
                  <element name="identifier"><field name="value">http://first.example/item</field></element>
                  <element name="identifier"><field name="value">https://second.example/item</field></element>
                  <element name="relatedIdentifier"><field name="value">https://related.example/</field></element>
                </element></metadata>
                """;
        when(samples.sample(10L, "id", RuleSampleService.Version.ORIGINAL)).thenReturn(
                new RuleSampleService.Sample("id", false, false, "hash", xml));
        assertThat(links.resolve(snapshot, "id")).containsExactly("http://first.example/item", "https://second.example/item");
        environment.setProperty("metadata.resource-link.xpath.xoai_openaire", "//xoai:element[@name='relatedIdentifier']/xoai:field");
        assertThat(links.resolve(snapshot, "id")).containsExactly("https://related.example/");
        source.setResourceLinkXpaths(Map.of("xoai_openaire", "//xoai:absent"));
        assertThat(links.resolve(snapshot, "id")).isEmpty();
    }

    @Test
    void omissionPreservesAnOverrideAndExplicitBlankRemovesIt() {
        String key = "resource_link_xpath_xoai";
        var existing = Map.of("xoai", "//xoai:field");
        assertThat(ResourceLinkSelectors.forUpdate(existing, null, Map.of("city", "Faro"))).isEqualTo(existing);
        assertThat(ResourceLinkSelectors.forUpdate(existing, Map.of(), Map.of())).isEmpty();
        assertThat(ResourceLinkSelectors.forUpdate(existing, null, Map.of(key, ""))).isEmpty();
        assertThat(ResourceLinkSelectors.profileAttributes(Map.of(key, "//field", "city", "Faro")))
                .containsOnly(entry("city", "Faro"));
        assertThatThrownBy(() -> ResourceLinkSelectors.forUpdate(existing, Map.of("xoai", "count(//*)"), null))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
