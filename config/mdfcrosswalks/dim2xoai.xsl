<!--
  Copyright (c) 2026. LA Referencia / Red CLARA and others

  This program is free software: you can redistribute it and/or modify
  it under the terms of the GNU Affero General Public License as published by
  the Free Software Foundation, either version 3 of the License, or
  (at your option) any later version.
-->

<!--
  DSpace Intermediate Metadata (DIM) to XOAI.

  DSpace XOAI stores values under schema.element[.qualifier].language.
  Only the language level uses "none" when absent. A missing qualifier
  contributes no level, including for local metadata schemas.
-->
<xsl:stylesheet version="2.0"
    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
    xmlns:xs="http://www.w3.org/2001/XMLSchema"
    xmlns:dim="http://www.dspace.org/xmlns/dspace/dim"
    xmlns="http://www.lyncode.com/xoai"
    xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
    exclude-result-prefixes="xs dim">

    <xsl:output method="xml" indent="yes" encoding="UTF-8"/>

    <!-- Set by OCLCBasedHarvesterImpl from the OAI-PMH record header. -->
    <xsl:param name="timestamp" as="xs:string"/>
    <xsl:param name="identifier" as="xs:string"/>

    <xsl:strip-space elements="*"/>

    <xsl:template match="dim:dim">
        <metadata xsi:schemaLocation="http://www.lyncode.com/xoai http://www.lyncode.com/xsd/xoai.xsd">
            <xsl:for-each-group
                select="dim:field[normalize-space(@mdschema) != '' and normalize-space(@element) != '' and normalize-space(.) != '']"
                group-by="normalize-space(@mdschema)">
                <element name="{current-grouping-key()}">
                    <xsl:for-each-group select="current-group()" group-by="normalize-space(@element)">
                        <element name="{current-grouping-key()}">
                            <xsl:for-each-group select="current-group()" group-by="normalize-space(@qualifier)">
                                <xsl:choose>
                                    <xsl:when test="current-grouping-key() != ''">
                                        <element name="{current-grouping-key()}">
                                            <xsl:call-template name="language-values"/>
                                        </element>
                                    </xsl:when>
                                    <xsl:otherwise>
                                        <xsl:call-template name="language-values"/>
                                    </xsl:otherwise>
                                </xsl:choose>
                            </xsl:for-each-group>
                        </element>
                    </xsl:for-each-group>
                </element>
            </xsl:for-each-group>

            <element name="bundles"/>
            <element name="others">
                <field name="handle"/>
                <field name="identifier"><xsl:value-of select="$identifier"/></field>
                <field name="lastModifyDate">
                    <xsl:choose>
                        <xsl:when test="$timestamp castable as xs:dateTime">
                            <xsl:value-of select="format-dateTime(xs:dateTime($timestamp), '[Y0001]-[M01]-[D01]T[H01]:[m01]:[s01]Z')"/>
                        </xsl:when>
                        <xsl:otherwise><xsl:value-of select="$timestamp"/></xsl:otherwise>
                    </xsl:choose>
                </field>
            </element>
            <element name="repository">
                <field name="mail"/>
                <field name="name"/>
            </element>
        </metadata>
    </xsl:template>

    <xsl:template name="language-values">
        <!-- Keep the original value order even when languages alternate. -->
        <xsl:for-each-group select="current-group()"
            group-adjacent="if (normalize-space(@lang)) then normalize-space(@lang) else 'none'">
            <element name="{current-grouping-key()}">
                <xsl:for-each select="current-group()">
                    <field name="value"><xsl:value-of select="."/></field>
                </xsl:for-each>
            </element>
        </xsl:for-each-group>
    </xsl:template>
</xsl:stylesheet>
