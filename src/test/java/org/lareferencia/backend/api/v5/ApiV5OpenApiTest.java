package org.lareferencia.backend.api.v5;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.lareferencia.backend.security.LocalAuthorizationService;
import org.lareferencia.core.repository.jpa.NetworkRepository;
import org.lareferencia.core.repository.jpa.NetworkSnapshotRepository;
import org.lareferencia.core.service.validation.IValidationStatisticsService;
import org.lareferencia.core.util.date.DateHelper;
import org.springdoc.core.configuration.SpringDocConfiguration;
import org.springdoc.core.configuration.SpringDocPageableConfiguration;
import org.springdoc.core.configuration.SpringDocSortConfiguration;
import org.springdoc.core.properties.SpringDocConfigProperties;
import org.springdoc.webmvc.core.configuration.SpringDocWebMvcConfiguration;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest
@AutoConfigureMockMvc(addFilters = false)
@ContextConfiguration(classes = {RuleSampleController.class, ApiV5DashboardCompatibilityController.class,
        ApiV5OpenApiConfiguration.class})
@TestPropertySource(locations = "file:config/application.properties.d/10-api-v5.properties")
@ImportAutoConfiguration({SpringDocConfigProperties.class, SpringDocConfiguration.class,
        SpringDocPageableConfiguration.class, SpringDocSortConfiguration.class, SpringDocWebMvcConfiguration.class})
@MockitoBean(types = {RuleSampleService.class, RulePreviewService.class, NetworkRepository.class,
        NetworkSnapshotRepository.class, IValidationStatisticsService.class, LocalAuthorizationService.class,
        DateHelper.class, ResourceLinkService.class, ApiV5DiagnosticsService.class})
class ApiV5OpenApiTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;

    @Test
    void generatesConditionPreviewContractAlongsidePageableDashboardEndpoints() throws Exception {
        byte[] response = mvc.perform(get("/api/v5/openapi")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        JsonNode document = mapper.readTree(response);
        JsonNode paths = document.path("paths");
        // The dashboard's Pageable model exercises the Swagger parameter annotations during schema generation.
        assertThat(paths.path("/api/v5/dashboard/harvesting/source/list").has("get")).isTrue();
        JsonNode operation = paths.path("/api/v5/rule-samples/snapshots/{id}/preview-condition").path("post");
        JsonNode request = resolve(document, operation.at("/requestBody/content/application~1json/schema"));
        JsonNode properties = request.path("properties");
        assertThat(mapper.convertValue(request.path("required"), String[].class))
                .containsExactlyInAnyOrder("identifier", "version", "hash", "applyWhen");
        for (String name : new String[] {"identifier", "hash", "applyWhen"}) {
            assertThat(properties.path(name).path("type").asText()).as(name).isEqualTo("string");
        }
        JsonNode version = resolve(document, properties.path("version"));
        assertThat(mapper.convertValue(version.path("enum"), String[].class))
                .containsExactlyInAnyOrder("ORIGINAL", "PUBLISHED");
        assertThat(properties.at("/namespaces/additionalProperties/type").asText()).isEqualTo("string");

        JsonNode result = resolve(document, operation.at("/responses/200/content/application~1json/schema"));
        assertThat(result.at("/properties/applies/type").asText()).isEqualTo("boolean");
    }

    private static JsonNode resolve(JsonNode document, JsonNode schema) {
        return schema.has("$ref") ? document.at(schema.get("$ref").asText().substring(1)) : schema;
    }
}
