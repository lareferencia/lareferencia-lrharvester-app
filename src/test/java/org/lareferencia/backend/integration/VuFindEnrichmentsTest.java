package org.lareferencia.backend.integration;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.lareferencia.core.metadata.OAIRecordMetadata;
import org.lareferencia.core.metadata.XsltMDFormatTransformer;
import org.w3c.dom.Element;

import static org.junit.jupiter.api.Assertions.*;

class VuFindEnrichmentsTest {
    private Map<String, List<String>> index(String content) throws Exception {
        var source = new OAIRecordMetadata("oai:example:1", """
                <metadata xmlns="http://www.lyncode.com/xoai"><element name="dc">
                %s
                </element></metadata>
                """.formatted(content));
        var transformer = new XsltMDFormatTransformer("xoai", "vufind5lr",
                "config/mdfcrosswalks/xoai2vufind5lr.xsl");
        var fields = transformer.transform(source.getDOMDocument()).getElementsByTagName("field");
        var result = new HashMap<String, List<String>>();
        for (int i = 0; i < fields.getLength(); i++) {
            var field = (Element) fields.item(i);
            result.computeIfAbsent(field.getAttribute("name"), k -> new ArrayList<>()).add(field.getTextContent());
        }
        return result;
    }

    @Test
    void pairsOnlyScoresFromTheSameOccurrence() throws Exception {
        var result = index("""
                <element name="subject">
                    <element name="none"><field name="value">School</field></element>
                    <element name="prd_ods"><field name="value">ODS-04</field><field name="probability">0.81</field></element>
                    <element name="prd_ods"><field name="value">ODS-03</field></element>
                    <element name="prd_ods"><field name="value">ODS-16</field><field name="probability">0.38</field></element>
                    <element name="prd_ods"><field name="value">ODS-16</field><field name="probability">1.2</field></element>
                    <element name="prd_ods"><field name="probability">0.99</field></element>
                </element>
                """);
        assertEquals(List.of("ODS-04", "ODS-03", "ODS-16"), result.get("prd_ods_str_mv"));
        assertEquals(List.of("ODS-04|0.81", "ODS-16|0.38"), result.get("prd_ods_prob_str_mv"));
        assertEquals(List.of("School"), result.get("topic"));
        assertFalse(result.getOrDefault("allfields", List.of()).toString().contains("ODS-"));
    }

    @Test
    void supportsFlatSnapshotsAndRightsStatements() throws Exception {
        var result = index("""
                <element name="subject">
                    <element name="prd_ford_area_prob"><field name="value">0.75</field></element>
                    <element name="prd_ford_area_adv"><field name="value">0.33</field></element>
                    <element name="prd_ods"><field name="value">ODS-04</field></element>
                </element>
                <element name="rights">
                    <element name="enr_license_l1"><field name="value">RE_INC</field></element>
                    <element name="enr_jurisdiction"><field name="value">AR</field></element>
                    <element name="enr_copyright"><field name="value">Notice</field></element>
                </element>
                """);
        assertEquals(List.of("0.75"), result.get("prd_ford_area_prob_f"));
        assertEquals(List.of("0.33"), result.get("prd_ford_area_adv_f"));
        assertEquals(List.of("ODS-04"), result.get("prd_ods_str_mv"));
        assertFalse(result.containsKey("prd_ods_prob_str_mv"));
        assertEquals(List.of("RE_INC"), result.get("enr_rights_statement_str_mv"));
        assertEquals(List.of("NO_LICENSE"), result.get("enr_license_l1_str_mv"));
        assertEquals(List.of("AR"), result.get("enr_jurisdiction_str_mv"));
        assertEquals(List.of("copyright_present"), result.get("enr_has_copyright_str_mv"));
    }

    @Test
    void prefersStructuredPropertiesWithoutDuplicatingFields() throws Exception {
        var result = index("""
                <element name="subject">
                    <element name="prd_ford_field"><field name="value">5.3</field>
                        <field name="probability">0.35</field><field name="advantage">0.16</field>
                    </element>
                    <element name="prd_ford_field_prob"><field name="value">0.90</field></element>
                </element>
                <element name="rights">
                    <element name="enr_license_l2"><field name="value">CC_BY_2.5_CO</field>
                        <field name="jurisdiction">CO</field>
                    </element>
                    <element name="enr_jurisdiction"><field name="value">AR</field></element>
                </element>
                """);
        assertEquals(List.of("0.35"), result.get("prd_ford_field_prob_f"));
        assertEquals(List.of("0.16"), result.get("prd_ford_field_adv_f"));
        assertEquals(List.of("CO"), result.get("enr_jurisdiction_str_mv"));
        assertFalse(result.containsKey("prd_ford_field_prob_str_mv"));
    }
}
