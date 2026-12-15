<?xml version="1.0" encoding="UTF-8"?>
<xsl:stylesheet
    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
    xmlns:doc="http://www.lyncode.com/xoai"
    xmlns:xs="http://www.w3.org/2001/XMLSchema"
    xmlns:lrf="urn:lareferencia:xslt:functions"
    exclude-result-prefixes="#all"
    version="2.0">

    <xsl:import href="xoai2vufind5.xsl"/>

    <!-- Requires the *_f dynamic field in the destination core. -->
    <xsl:variable name="enrichments" select="
        /doc:metadata/doc:element[@name='dc']/doc:element/doc:element[matches(@name, '^(prd|enr)_')]"/>

    <xsl:template name="emit-enrichments">
        <!-- Rights statements alone do not identify a license. -->
        <xsl:variable name="licenses" select="
            $enrichments[@name='enr_license_l1']//doc:field[@name='value']/lrf:clean(.)"/>
        <xsl:if test="empty($licenses[. != '' and not(starts-with(., 'RE_'))])">
            <field name="enr_license_l1_str_mv">NO_LICENSE</field>
        </xsl:if>
        <xsl:for-each-group select="$enrichments" group-by="@name">
            <xsl:variable name="qualifier" select="current-grouping-key()"/>
            <xsl:variable name="values" select="
                for $value in current-group()//doc:field[@name='value']
                return lrf:clean($value)"/>
            <xsl:choose>
                <!-- FORD has one prediction per level. Skip invalid or conflicting scores. -->
                <xsl:when test="matches($qualifier, '^prd_ford_(area|field)_(prob|adv)$')">
                    <xsl:variable name="scores" select="distinct-values(
                        for $value in $values[. castable as xs:double]
                        return xs:double($value))[. ge 0 and . le 1]"/>
                    <xsl:if test="count($scores) = 1">
                        <field name="{$qualifier}_f"><xsl:value-of select="$scores"/></field>
                    </xsl:if>
                </xsl:when>
                <xsl:otherwise>
                    <!-- Keep the original copyright notices and count each document once. -->
                    <xsl:if test="$qualifier = 'enr_copyright' and exists($values[. != ''])">
                        <field name="enr_has_copyright_str_mv">copyright_present</field>
                    </xsl:if>
                    <xsl:for-each select="distinct-values($values)[. != '']">
                        <xsl:variable name="target" select="
                            if ($qualifier = 'enr_license_l1' and starts-with(., 'RE_')) then 'enr_rights_statement'
                            else if ($qualifier = 'enr_license_l2' and starts-with(., 'RE_')) then 'enr_rights_statement_l2'
                            else $qualifier"/>
                        <field name="{$target}_str_mv"><xsl:value-of select="."/></field>
                    </xsl:for-each>
                </xsl:otherwise>
            </xsl:choose>
        </xsl:for-each-group>
    </xsl:template>
</xsl:stylesheet>
