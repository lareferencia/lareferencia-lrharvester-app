package org.lareferencia.backend.api.v5;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Optional;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import org.junit.jupiter.api.Test;
import org.lareferencia.core.domain.Validator;
import org.lareferencia.core.metadata.OAIRecordMetadata;
import org.lareferencia.core.repository.jpa.ValidatorRepository;
import org.lareferencia.core.service.validation.ValidationService;
import org.lareferencia.core.worker.validation.*;
import org.springframework.context.support.StaticMessageSource;
import org.springframework.test.util.ReflectionTestUtils;

class ApiV5ProfileCompatibilityTest {
    @Test void enrichmentEditorRequiresProducerFirst() {
        var schemas = new ValidatorRuleSchemaService();
        ReflectionTestUtils.setField(schemas, "messageSource", new StaticMessageSource());
        schemas.init();
        var catalog = new ApiV5ManagementService(null, null, null, null, null, null, null, null,
                schemas, new RuleSerializer(), new ObjectMapper(), null, null);
        var mapping = catalog.ruleType("transformer--import-enrichments", Locale.ROOT)
                .schema().at("/properties/fields/items");
        var fields = new java.util.ArrayList<String>();
        mapping.path("properties").fieldNames().forEachRemaining(fields::add);
        assertEquals(java.util.List.of("producer", "source", "property", "destination", "condition"), fields);
        assertTrue(mapping.path("required").toString().contains("\"producer\""));
    }

    @Test void rejectsLegacyEnrichmentsOnImportAndPreviewWithProfileAndRuleNames() {
        var mapper = new ObjectMapper();
        var schemas = new ValidatorRuleSchemaService();
        ReflectionTestUtils.setField(schemas, "messageSource", new StaticMessageSource());
        schemas.init();
        var transformers = mock(org.lareferencia.core.repository.jpa.TransformerRepository.class);
        var management = new ApiV5ManagementService(null, null, null, transformers, null, null, null, null,
                schemas, new RuleSerializer(), mapper, null, null);
        var configuration = mapper.createObjectNode().put("filename", "edition.sqlite");
        configuration.putArray("mappings");
        String type = "transformer--import-enrichments";
        var export = mapper.createObjectNode().put("kind", "transformer");
        export.putObject("configuration").put("name", "National").putArray("rules").addObject()
                .put("name", "Rights").put("typeId", type).set("configuration", configuration);
        var importError = assertThrows(RuleConfigurationException.class, () -> management.importTransformer(export));
        var legacy = mapper.createObjectNode().put("name", "National");
        var serialized = configuration.deepCopy().put("@class",
                "org.lareferencia.core.worker.validation.transformer.ImportEnrichments");
        legacy.putArray("rules").addObject().put("name", "Rights").put("jsonserialization", serialized.toString());
        var legacyError = assertThrows(RuleConfigurationException.class, () -> management.importTransformer(legacy));
        verifyNoInteractions(transformers);
        var samples = mock(RuleSampleService.class);
        var preview = new RulePreviewService(samples, management, ".");
        var request = new RulePreviewService.Request("id", RuleSampleService.Version.ORIGINAL, "hash", type,
                configuration, null, null, "National", "Rights");
        var previewError = assertThrows(RuleConfigurationException.class, () -> preview.run(1, request));
        verifyNoInteractions(samples);
        for (var error : java.util.List.of(importError, legacyError, previewError)) {
            assertEquals("ENRICHMENT_LEGACY_FORMAT", error.getCode());
            assertEquals("National", error.getParameters().get("profile"));
            assertEquals("Rights", error.getParameters().get("rule"));
            assertEquals("mappings", error.getParameters().get("keys"));
        }
    }

    @Test void previousXPathClassNamesAndTypeIdsStillLoadWithoutDuplicateCatalogEntries() throws Exception {
        var mapper = new ObjectMapper();
        var schemas = new ValidatorRuleSchemaService();
        var labels = new org.springframework.context.support.ReloadableResourceBundleMessageSource();
        labels.setBasename("file:config/i18n/messages");
        labels.setFallbackToSystemLocale(false);
        labels.setDefaultEncoding("UTF-8");
        ReflectionTestUtils.setField(schemas, "messageSource", labels);
        schemas.init();
        var validators = mock(ValidatorRepository.class);
        var transformers = mock(org.lareferencia.core.repository.jpa.TransformerRepository.class);
        when(validators.save(any())).thenAnswer(call -> call.getArgument(0));
        when(transformers.save(any())).thenAnswer(call -> call.getArgument(0));
        var serializer = new RuleSerializer();
        var management = new ApiV5ManagementService(null, null, validators, transformers, null, null, null, null,
                schemas, serializer, mapper, null, null);
        var catalog = management.ruleTypes(null, Locale.ROOT);
        record OldRule(String kind, String classStem, String idStem) {}
        for (var old : java.util.List.of(
                new OldRule("validator", "ContentLengthValidatorRule", "content-length-validator-rule"),
                new OldRule("validator", "RegexContentValidatorRule", "regex-content-validator-rule"),
                new OldRule("transformer", "RemoveDuplicateOccurrencesRule", "remove-duplicate-occurrences-rule"),
                new OldRule("transformer", "RemoveEmptyOccurrencesRule", "remove-empty-occurrences-rule"))) {
            String classStem = "org.lareferencia.core.worker.validation." + old.kind() + "." + old.classStem();
            String idStem = old.kind() + "--" + old.idStem();
            var type = management.ruleType(idStem + "-v5", Locale.ROOT);
            assertEquals(idStem + "-xpath", type.typeId());
            assertEquals(classStem + "XPath", type.className());
            assertEquals(type.className(), schemas.getSchemaForClass(classStem + "V5", Locale.ROOT).getClassName());
            for (String language : java.util.List.of("es", "en", "pt")) {
                var localized = management.ruleType(type.typeId(), Locale.forLanguageTag(language));
                assertTrue(localized.name().endsWith(" · XPath"), localized.name());
            }
            assertEquals(1, catalog.stream().filter(entry -> entry.typeId().startsWith(idStem + "-")).count());

            var configuration = mapper.createObjectNode().put("expression", "//dc:title");
            if (old.classStem().startsWith("Regex")) configuration.put("regexString", ".+");
            var stored = configuration.deepCopy().put("@class", classStem + "V5").toString();
            boolean validator = old.kind().equals("validator");
            Object restored = validator ? serializer.deserializeValidatorFromJsonString(stored)
                    : serializer.deserializeTransformerFromJsonString(stored);
            assertEquals(type.className(), restored.getClass().getName());

            var export = mapper.createObjectNode().put("kind", old.kind());
            export.putObject("configuration").put("name", "Profile").putArray("rules").addObject()
                    .put("name", "Title").put("typeId", idStem + "-v5").put("className", classStem + "V5")
                    .set("configuration", configuration);
            var imported = validator ? management.importValidator(export).rules().get(0)
                    : management.importTransformer(export).rules().get(0);
            assertEquals(type.typeId(), imported.typeId());
            assertEquals(type.className(), imported.className());
            assertEquals(configuration, imported.configuration());
        }
    }

    @Test void roundTripsBothNodoCentralProfilesAndExecutesTheirDeclaredTitlePolicy() throws Exception {
        var mapper = new ObjectMapper();
        var schemas = new ValidatorRuleSchemaService();
        ReflectionTestUtils.setField(schemas, "messageSource", new StaticMessageSource());
        schemas.init();
        var repository = mock(ValidatorRepository.class);
        var serializer = new RuleSerializer();
        var management = new ApiV5ManagementService(null, null, repository, null, null, null, null, null,
                schemas, serializer, mapper, null, null);
        var stored = new java.util.concurrent.atomic.AtomicReference<Validator>();
        when(repository.save(any(Validator.class))).thenAnswer(call -> {
            Validator model = call.getArgument(0);
            model.setId(1L);
            long id = 0;
            for (var rule : model.getRules()) rule.setId(++id);
            stored.set(model);
            return model;
        });
        when(repository.findById(1L)).thenAnswer(call -> Optional.of(stored.get()));
        var service = new ValidationService();
        ReflectionTestUtils.setField(service, "serializer", serializer);
        for (boolean upgraded : new boolean[] {false, true}) {
            var export = mapper.readTree(Path.of("../validators/validator-1-2-with-vocabulary-rules.json").toFile());
            var rules = (ArrayNode) export.at("/configuration/rules");
            if (!upgraded) {
                for (int i = 0; i < rules.size(); i++) {
                    if ("Title — Presence".equals(rules.get(i).path("name").asText())) {
                        rules.remove(i);
                        break;
                    }
                }
            }
            var imported = management.importValidator(export);
            assertEquals(upgraded ? 17 : 16, imported.rules().size());
            var portable = mapper.valueToTree(management.exportValidator(1L));
            assertEquals(imported, management.importValidator(portable));
            var validator = service.createValidatorFromModel(stored.get());
            var xml = new OAIRecordMetadata("fixture", """
                <metadata><element name="dc"><element name="title"><element name="none">
                <field name="value"/></element></element></element></metadata>
                """);
            xml.addFieldOcurrence("dc.date.none", "2025");
            xml.addFieldOcurrence("dc.identifier.none", "https://example.org/item");
            xml.addFieldOcurrence("dc.creator.none", "Autor");
            xml.addFieldOcurrence("dc.rights.none", "info:eu-repo/semantics/openAccess");
            xml.addFieldOcurrence("dc.type.none", "info:eu-repo/semantics/article");
            assertEquals(!upgraded, validator.validate(xml, new ValidatorResult()).isValid());
            xml.removeFieldOcurrence("dc.title.*");
            assertEquals(!upgraded, validator.validate(xml, new ValidatorResult()).isValid());
            xml.addFieldOcurrence("dc.title.none", "Título");
            assertTrue(validator.validate(xml, new ValidatorResult()).isValid());
            xml.addFieldOcurrence("dc.title.none", "Title");
            assertTrue(validator.validate(xml, new ValidatorResult()).isValid());
        }
    }
    @Test void exportsAndReimportsLegacyTransformerWithoutRewritingItsSource() throws Exception {
        var mapper = new ObjectMapper();
        var schemas = new ValidatorRuleSchemaService();
        ReflectionTestUtils.setField(schemas, "messageSource", new StaticMessageSource());
        schemas.init();
        var repository = mock(org.lareferencia.core.repository.jpa.TransformerRepository.class);
        var serializer = new RuleSerializer();
        var management = new ApiV5ManagementService(null, null, null, repository, null, null, null, null,
                schemas, serializer, mapper, null, null);
        var source = new org.lareferencia.core.domain.Transformer();
        source.setName("Historical");
        var row = new org.lareferencia.core.domain.TransformerRule();
        row.setId(123L);
        row.setRunorder(7);
        row.setName("Normalize");
        String raw = """
                {"@class":"org.lareferencia.backend.validation.transformer.FieldContentNormalizeRule",
                "fieldName":"dc.type","removeInvalidOccurrences":true,
                "validationRule":{"@class":"org.lareferencia.backend.validation.validator.RegexFieldContentValidatorRule",
                "regexString":"org.lareferencia.backend.validation.validator.Literal"}}
                """;
        row.setJsonserialization(raw);
        source.getRules().add(row);
        when(repository.findById(8L)).thenReturn(Optional.of(source));
        when(repository.save(any())).thenAnswer(call -> call.getArgument(0));
        var portable = mapper.valueToTree(management.exportTransformer(8L));
        var restored = management.importTransformer(portable).rules().get(0);
        assertEquals("org.lareferencia.core.worker.validation.transformer.FieldContentNormalizeRule", restored.className());
        assertEquals(7, restored.runOrder());
        assertEquals("org.lareferencia.core.worker.validation.validator.RegexFieldContentValidatorRule",
                restored.configuration().at("/validationRule/@class").asText());
        assertEquals("org.lareferencia.backend.validation.validator.Literal",
                restored.configuration().at("/validationRule/regexString").asText());
        assertEquals(raw, row.getJsonserialization());
    }
}
