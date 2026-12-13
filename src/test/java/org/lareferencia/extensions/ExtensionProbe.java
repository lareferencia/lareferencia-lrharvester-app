package org.lareferencia.extensions;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import lombok.Getter;
import lombok.Setter;
import org.lareferencia.core.metadata.OAIRecordMetadata;
import org.lareferencia.core.worker.validation.AbstractValidatorFieldContentRule;
import org.lareferencia.core.worker.validation.SchemaProperty;
import org.lareferencia.core.worker.validation.ValidatorRuleMeta;
import org.lareferencia.core.worker.validation.ValidatorRuleMeta.Documentation;
import org.lareferencia.core.worker.validation.ValidatorRuleResult;
import org.lareferencia.core.worker.validation.validator.ContentValidatorResult;
import org.lareferencia.core.worker.validation.validator.XPathContentValidation;
import org.lareferencia.core.worker.validation.xpath.XPathOccurrenceSelector;
import org.lareferencia.core.worker.validation.xpath.XPathSelectedRule;

/** A test-classpath extension with no registration or installation message bundle. */
@ValidatorRuleMeta(category = "values", xoaiExample = "dc.title.*", documentation = {
        @Documentation(language = "es", name = "Prefijo de título", example = "Comprobá el comienzo de cada título."),
        @Documentation(language = "en", name = "Title prefix", example = "Check the beginning of each title."),
        @Documentation(language = "pt", name = "Prefixo do título", example = "Verifique o início de cada título.")
})
@JsonIgnoreProperties("fieldname")
@Getter
@Setter
public class ExtensionProbe extends AbstractValidatorFieldContentRule implements XPathSelectedRule {
    @JsonUnwrapped
    private XPathOccurrenceSelector selector = new XPathOccurrenceSelector();

    @SchemaProperty(required = true, documentation = @Documentation(language = "es", name = "Prefijo esperado"))
    private String prefix;

    @Override
    public ValidatorRuleResult validate(OAIRecordMetadata metadata) {
        return XPathContentValidation.evaluate(this, selector.select(metadata, false));
    }

    @Override
    public ContentValidatorResult validate(String value) {
        return new ContentValidatorResult(value.startsWith(prefix), value);
    }
}
