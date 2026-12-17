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
    <xsl:variable name="fordLevels" select="('prd_ford_area', 'prd_ford_field')"/>

    <xsl:function name="lrf:scores" as="xs:double*">
        <xsl:param name="fields" as="element()*"/>
        <xsl:sequence select="distinct-values(
            for $field in $fields[. castable as xs:double]
            return xs:double($field))[. ge 0 and . le 1]"/>
    </xsl:function>

    <!-- Each FORD output is single-valued. Fall back per metric for older snapshots. -->
    <xsl:template name="emit-ford-scores">
        <xsl:for-each select="$fordLevels">
            <xsl:variable name="level" select="."/>
            <xsl:for-each select="('probability', 'advantage')">
                <xsl:variable name="metric" select="."/>
                <xsl:variable name="key" select="concat($level, if (. = 'probability') then '_prob' else '_adv')"/>
                <xsl:variable name="nested" select="$enrichments[@name=$level]/doc:field[@name=$metric]"/>
                <xsl:variable name="scores" select="lrf:scores(if (exists($nested)) then $nested
                    else $enrichments[@name=$key]//doc:field[@name='value'])"/>
                <xsl:if test="count($scores) = 1">
                    <field name="{$key}_f"><xsl:value-of select="$scores"/></field>
                </xsl:if>
            </xsl:for-each>
        </xsl:for-each>
    </xsl:template>

    <xsl:template name="emit-enrichments">
        <xsl:call-template name="emit-ford-scores"/>
        <!-- Rights statements alone do not identify a license. -->
        <xsl:variable name="licenses" select="
            $enrichments[@name='enr_license_l1']//doc:field[@name='value']/lrf:clean(.)"/>
        <xsl:if test="empty($licenses[. != '' and not(starts-with(., 'RE_'))])">
            <field name="enr_license_l1_str_mv">NO_LICENSE</field>
        </xsl:if>
        <xsl:variable name="jurisdictions" select="$enrichments[@name='enr_license_l2']/doc:field[@name='jurisdiction']"/>
        <xsl:for-each select="distinct-values($jurisdictions/lrf:clean(.))[. != '']">
            <field name="enr_jurisdiction_str_mv"><xsl:value-of select="."/></field>
        </xsl:for-each>
        <xsl:for-each-group select="$enrichments[not(matches(@name, '^prd_ford_(area|field)_(prob|adv)$'))]
            [not(@name='enr_jurisdiction' and exists($jurisdictions))]" group-by="@name">
            <xsl:variable name="qualifier" select="current-grouping-key()"/>
            <xsl:variable name="values" select="current-group()//doc:field[@name='value']/lrf:clean(.)"/>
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
            <!-- Pair within the same occurrence. Never infer associations by array position. -->
            <xsl:if test="starts-with($qualifier, 'prd_') and not($qualifier = $fordLevels)">
                <xsl:variable name="pairs" as="xs:string*">
                    <xsl:for-each select="current-group()[count(doc:field[@name='value']) = 1]">
                        <xsl:variable name="code" select="lrf:clean(doc:field[@name='value'])"/>
                        <xsl:variable name="score" select="lrf:scores(doc:field[@name='probability'])"/>
                        <xsl:if test="$code != '' and not(contains($code, '|')) and count($score) = 1">
                            <xsl:sequence select="concat($code, '|', $score)"/>
                        </xsl:if>
                    </xsl:for-each>
                </xsl:variable>
                <xsl:for-each select="distinct-values($pairs)">
                    <field name="{$qualifier}_prob_str_mv"><xsl:value-of select="."/></field>
                </xsl:for-each>
            </xsl:if>
        </xsl:for-each-group>
    </xsl:template>
</xsl:stylesheet>
