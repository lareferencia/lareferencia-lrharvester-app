package org.lareferencia.backend.integration;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lareferencia.backend.api.v5.ApiV5ManagementController;
import org.lareferencia.backend.api.v5.ApiV5ExceptionHandler;
import org.lareferencia.backend.app.MainApp;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

@SpringBootTest(classes = MainApp.class)
@WithMockUser(roles = "ADMIN")
class RuleCopyIntegrationTest extends BaseIntegrationTest {
    @Autowired ApiV5ManagementController controller;
    @Autowired ObjectMapper mapper;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new ApiV5ExceptionHandler()).build();
    }

    @ParameterizedTest
    @ValueSource(strings = {"validators", "transformers"})
    void editingCopiedDraftPreservesStoredSource(String kind) throws Exception {
        boolean transformer = kind.equals("transformers");
        String base = "/api/v5/" + kind;
        ObjectNode rule = mapper.createObjectNode().put("name", "Stored");
        ObjectNode config = rule.putObject("configuration");
        if (transformer) {
            rule.put("typeId", "transformer--field-add-rule").put("runOrder", 9);
            config.put("targetFieldName", "dc.title").put("value", "Stored title");
        } else {
            rule.put("typeId", "validator--content-length-field-content-validator-rule")
                    .put("mandatory", false).put("quantifier", "ONE_OR_MORE");
            config.put("fieldname", "dc.title").put("minLength", 5);
        }
        ObjectNode profile = mapper.createObjectNode().put("name", "Source");
        profile.putArray("rules").add(rule);
        JsonNode source = request(post(base), profile, 201);
        JsonNode destination = request(post(base), profile.put("name", "Destination"), 201);
        String target = base + "/" + destination.get("id");
        ObjectNode draft = rule.deepCopy().put("name", "Draft");
        draft.remove("runOrder");
        if (transformer) {
            draft.withObject("/configuration").put("value", "Unsaved title");
        } else {
            draft.put("mandatory", true).put("quantifier", "ALL");
            draft.withObject("/configuration").put("minLength", 12);
        }
        ObjectNode batch = mapper.createObjectNode();
        batch.putArray("rules").add(draft).add(draft.deepCopy().put("name", "Second draft"));
        JsonNode copies = request(post(target + "/rules/copies"), batch, 201);
        assertEquals(2, copies.size());
        assertTrue(copies.get(0).get("id").isIntegralNumber());
        assertTrue(copies.get(1).get("id").isIntegralNumber());
        if (transformer) assertEquals(11, copies.get(1).get("runOrder").asInt());
        JsonNode rows = request(get(target), null, 200).get("rules");
        assertEquals(3, rows.size());
        JsonNode copy = java.util.stream.StreamSupport.stream(rows.spliterator(), false)
                .filter(row -> row.get("name").asText().equals("Draft")).findFirst().orElseThrow();
        assertNotEquals(source.at("/rules/0/id"), copy.get("id"));
        assertTrue(copy.get("id").isIntegralNumber());
        if (transformer) {
            assertEquals(10, copy.get("runOrder").asInt());
            assertEquals("Unsaved title", copy.at("/configuration/value").asText());
            draft.put("runOrder", 10);
            draft.withObject("/configuration").put("value", "Edited copy");
        } else {
            assertTrue(copy.get("mandatory").asBoolean());
            assertEquals("ALL", copy.get("quantifier").asText());
            assertEquals(12, copy.at("/configuration/minLength").asInt());
            draft.withObject("/configuration").put("minLength", 30);
        }
        String copyUrl = target + "/rules/" + copy.get("id");
        JsonNode edited = request(put(copyUrl), draft.put("name", "Edited copy"), 200);
        assertEquals(edited, request(get(copyUrl), null, 200));
        assertEquals("Edited copy", edited.get("name").asText());
        assertEquals(source, request(get(base + "/" + source.get("id")), null, 200));
        JsonNode beforeFailedBatch = request(get(target), null, 200);
        ObjectNode invalidBatch = batch.deepCopy();
        ((ObjectNode) invalidBatch.at("/rules/1")).put("typeId", "unknown-rule");
        request(post(target + "/rules/copies"), invalidBatch, 422);
        assertEquals(beforeFailedBatch, request(get(target), null, 200));

        ObjectNode selection = mapper.createObjectNode();
        var ids = selection.putArray("ruleIds").add(copy.get("id")).add(source.at("/rules/0/id"));
        request(post(target + "/rules/delete"), selection, 404);
        assertEquals(beforeFailedBatch, request(get(target), null, 200));
        ids.set(1, copies.at("/1/id"));
        request(post(target + "/rules/delete"), selection, 204);
        assertEquals(destination, request(get(target), null, 200));
        assertEquals(source, request(get(base + "/" + source.get("id")), null, 200));
    }

    private JsonNode request(MockHttpServletRequestBuilder request, JsonNode body, int expectedStatus) throws Exception {
        if (body != null) request.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsBytes(body));
        byte[] response = mvc.perform(request)
                .andExpect(status().is(expectedStatus)).andReturn().getResponse().getContentAsByteArray();
        return mapper.readTree(response);
    }
}
