package org.lareferencia.backend.api.v5;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.lareferencia.core.repository.catalog.OAIRecord;
import org.lareferencia.core.worker.validation.RuleSerializer;
import org.lareferencia.core.worker.validation.ValidatorRuleMeta;
import org.lareferencia.core.worker.validation.ValidatorRuleSchemaService;
import org.lareferencia.core.worker.validation.xpath.XPathRuleException;
import org.lareferencia.extensions.ExtensionProbe;
import org.springframework.context.support.StaticMessageSource;
import org.springframework.test.util.ReflectionTestUtils;

class RuleExtensionDiscoveryTest {
    @Test void servesEachBundledRulesOwnInstructionsAndExampleInEveryCatalogLanguage() throws Exception {
        var schemas = new ValidatorRuleSchemaService();
        ReflectionTestUtils.setField(schemas, "messageSource", new StaticMessageSource());
        schemas.init();
        var rules = new ApiV5ManagementService(null, null, null, null, null, null, null, null, schemas,
                new RuleSerializer(), new ObjectMapper(), null, null);
        for (String kind : List.of("validator", "transformer")) {
            for (String language : List.of("es", "en", "pt")) {
                var entries = rules.ruleTypes(kind, Locale.forLanguageTag(language));
                assertFalse(entries.isEmpty());
                for (var entry : entries) {
                    var ruleClass = Class.forName(entry.className());
                    if (ruleClass == ExtensionProbe.class) continue; // This fixture exercises legacy guidance.
                    var doc = java.util.Arrays.stream(ruleClass.getAnnotation(ValidatorRuleMeta.class).documentation())
                            .filter(item -> item.language().equals(language)).findFirst().orElseThrow();
                    String context = entry.typeId() + " (" + language + ")";
                    assertFalse(doc.usage().isBlank(), context);
                    assertFalse(doc.example().isBlank(), context);
                    assertEquals(doc.usage(), entry.guide().usage(), context);
                    assertEquals(doc.example(), entry.guide().example(), context);
                }
            }
        }
    }

    @Test void discoversClassifiesAndPreviewsAnExtensionFromItsOwnDeclaration() {
        var schemas = new ValidatorRuleSchemaService();
        ReflectionTestUtils.setField(schemas, "messageSource", new StaticMessageSource());
        schemas.init();
        var mapper = new ObjectMapper();
        var rules = new ApiV5ManagementService(null, null, null, null, null, null, null, null, schemas,
                new RuleSerializer(), mapper, null, null);
        var type = rules.ruleTypes("validator", Locale.forLanguageTag("es")).stream()
                .filter(entry -> entry.className().equals(ExtensionProbe.class.getName())).findFirst().orElseThrow();
        assertEquals("Prefijo de título", type.name());
        assertEquals("Prefixo do título", rules.ruleType(type.typeId(), Locale.forLanguageTag("pt")).name());
        assertEquals("Title prefix", rules.ruleType(type.typeId(), Locale.ROOT).name());
        assertEquals("values", type.guide().task());
        assertEquals("dc.title.*", type.guide().xoaiField());
        assertEquals("Comprobá el comienzo de cada título.", type.guide().example());
        assertTrue(type.capabilities().occurrenceSelector());
        assertTrue(type.capabilities().individualValues());
        assertFalse(type.capabilities().xpathAssertion());
        assertEquals("Prefijo esperado", type.schema().at("/properties/prefix/title").asText());
        assertFalse(type.schema().path("properties").has("fieldname"));

        var samples = mock(RuleSampleService.class);
        var record = new OAIRecord();
        record.setIdentifier("oai:sample");
        var version = RuleSampleService.Version.ORIGINAL;
        when(samples.loadForPreview(1L, record.getIdentifier(), version, "stored")).thenReturn(
                new RuleSampleService.PreviewInput(null, record, "<record><title>Libro</title></record>"));
        var previews = new RulePreviewService(samples, rules, ".");
        var selection = new RulePreviewService.SelectionRequest(record.getIdentifier(), version, "stored", "//title", null);
        assertEquals(List.of("Libro"), previews.previewSelection(1, selection).sample());
        var settings = mapper.createObjectNode().put("expression", "//title").put("prefix", "Lib");
        var draft = new RulePreviewService.Request(record.getIdentifier(), version, "stored", type.typeId(), settings, true, "ALL");
        var accepted = assertInstanceOf(RulePreviewService.Validation.class, previews.run(1, draft));
        assertTrue(accepted.valid());
        assertEquals("Libro", accepted.occurrences().get(0).getReceivedValue());
        settings.put("prefix", "Tesis");
        assertFalse(assertInstanceOf(RulePreviewService.Validation.class, previews.run(1, draft)).valid());
    }

    @Test void previewsAndRemovesAnEntireXPathElementWithoutChangingValueSelection() {
        var schemas = new ValidatorRuleSchemaService();
        ReflectionTestUtils.setField(schemas, "messageSource", new StaticMessageSource());
        schemas.init();
        var mapper = new ObjectMapper();
        var rules = new ApiV5ManagementService(null, null, null, null, null, null, null, null, schemas,
                new RuleSerializer(), mapper, null, null);
        var removeType = rules.ruleType("transformer--remove-xml-elements-rule-xpath", Locale.forLanguageTag("es"));
        var keepFirstType = rules.ruleType("transformer--remove-all-but-first-occurrences-rule-xpath", Locale.ROOT);
        assertTrue(removeType.capabilities().elementSelector());
        assertFalse(removeType.capabilities().occurrenceSelector());
        assertFalse(keepFirstType.capabilities().elementSelector());
        assertTrue(keepFirstType.capabilities().occurrenceSelector());
        assertEquals("Eliminar elementos XML · XPath", removeType.name());
        assertEquals("Elementos a eliminar (XPath)", removeType.schema().at("/properties/expression/title").asText());

        var samples = mock(RuleSampleService.class);
        var record = new OAIRecord();
        record.setIdentifier("oai:sample");
        var version = RuleSampleService.Version.ORIGINAL;
        String xml = """
                <metadata><titles>
                  <title><value>Main title</value></title>
                  <title><titleType>AlternativeTitle</titleType><lang>eng</lang><value>Alternative</value></title>
                </titles></metadata>
                """;
        when(samples.loadForPreview(1L, record.getIdentifier(), version, "stored")).thenReturn(
                new RuleSampleService.PreviewInput(null, record, xml));
        var previews = new RulePreviewService(samples, rules, ".");
        String group = "//title[titleType='AlternativeTitle']";
        String overlapping = group + " | " + group + "/value";
        var selection = new RulePreviewService.SelectionRequest(record.getIdentifier(), version, "stored", overlapping, null, true);
        var matches = previews.previewSelection(1, selection);
        assertEquals(1, matches.count());
        assertTrue(matches.sample().get(0).contains("<titleType>AlternativeTitle</titleType>"));
        assertTrue(matches.sample().get(0).contains("<lang>eng</lang>"));

        var settings = mapper.createObjectNode().put("expression", overlapping);
        var remove = new RulePreviewService.Request(record.getIdentifier(), version, "stored", removeType.typeId(), settings, null, null);
        var removed = assertInstanceOf(RulePreviewService.Transformation.class, previews.run(1, remove));
        assertTrue(removed.xmlChanged());
        assertTrue(removed.xml().contains("<value>Main title</value>"));
        assertFalse(removed.xml().contains("Alternative"));
        assertFalse(removed.xml().contains("<lang>"));

        settings.put("expression", "//title[titleType='Missing']");
        var unchanged = assertInstanceOf(RulePreviewService.Transformation.class, previews.run(1, remove));
        assertFalse(unchanged.xmlChanged());
        assertEquals(xml, unchanged.xml());

        settings.put("expression", group + " | /*");
        var rejected = assertThrows(XPathRuleException.class,
                () -> previews.run(1, remove));
        assertEquals("XPATH_ELEMENT_TYPE", rejected.getCode());

        var valueSelection = new RulePreviewService.SelectionRequest(record.getIdentifier(), version, "stored", "//title/value", null);
        assertEquals(List.of("Main title", "Alternative"), previews.previewSelection(1, valueSelection).sample());
        settings.put("expression", "//title/value");
        var keepFirst = new RulePreviewService.Request(record.getIdentifier(), version, "stored", keepFirstType.typeId(),
                settings, null, null);
        var legacy = assertInstanceOf(RulePreviewService.Transformation.class, previews.run(1, keepFirst));
        assertTrue(legacy.xmlChanged());
        assertTrue(legacy.xml().contains("<value>Main title</value>"));
        assertTrue(legacy.xml().contains("<lang>eng</lang>"));
        assertFalse(legacy.xml().contains("<value>Alternative</value>"));
    }
}
