<?xml version="1.0" encoding="UTF-8" ?>

<!--
  ~   Copyright (c) 2013-2022. LA Referencia / Red CLARA and others
  ~
  ~   This program is free software: you can redistribute it and/or modify
  ~   it under the terms of the GNU Affero General Public License as published by
  ~   the Free Software Foundation, either version 3 of the License, or
  ~   (at your option) any later version.
  ~
  ~   This program is distributed in the hope that it will be useful,
  ~   but WITHOUT ANY WARRANTY; without even the implied warranty of
  ~   MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
  ~   GNU Affero General Public License for more details.
  ~
  ~   You should have received a copy of the GNU Affero General Public License
  ~   along with this program.  If not, see <http://www.gnu.org/licenses/>.
  ~
  ~   This file is part of LA Referencia software platform LRHarvester v4.x
  ~   For any further information please contact Lautaro Matas <lmatas@gmail.com>
  -->

<xsl:stylesheet
	xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
	xmlns:doc="http://www.lyncode.com/xoai"
	xmlns:oai="http://www.openarchives.org/OAI/2.0/"
	xmlns:xs="http://www.w3.org/2001/XMLSchema"
	version="2.0">
	<xsl:output omit-xml-declaration="yes" method="xml" indent="yes" />
	
	<xsl:param name="networkAcronym" />
	<xsl:param name="networkName" />
	<xsl:param name="institutionName" />
	<xsl:param name="institutionAcronym" />
	
	
    <xsl:param name="metadata" />
	<xsl:param name="fingerprint" />
	<xsl:param name="identifier" />
	<xsl:param name="timestamp" />
	<xsl:param name="deleted" />
	<xsl:param name="record_id" />
	
	<!-- Params from Networks -->
	<!-- They have the prefix: "attr_"  -->
	<xsl:param name="attr_country"/>
	<xsl:param name="attr_tags"/>
	<!-- / -->
	
	<xsl:strip-space elements="*"/>
	
	<xsl:template match="/">
		<doc>
		
			<!-- ID es parámetro -->
            <field name="item.id"><xsl:value-of select="$record_id"/></field>
               
            <!-- ID es parámetro -->
            <field name="item.handle"><xsl:value-of select="$identifier"/></field>   
            
            <!-- Si existe el dato toma lastModifyDate sino currentDate 
            
            <xsl:choose>
		         <xsl:when test="doc:metadata/doc:element[@name='others']/doc:field[@name='lastModifyDate']">
		            <xsl:variable name="normalizedDate" select="xs:dateTime(replace(doc:metadata/doc:element[@name='others']/doc:field[@name='lastModifyDate'],' ', 'T'))"/>
	            <field name="item.lastmodified"><xsl:value-of  select="format-dateTime($normalizedDate, '[Y0001]-[M01]-[D01]T[H01]:[m01]:[s01]Z')"/></field>    
		         </xsl:when>
		         <xsl:otherwise>
            	<field name="item.lastmodified"><xsl:value-of  select="format-dateTime(current-dateTime(), '[Y0001]-[M01]-[D01]T[H01]:[m01]:[s01]Z')"/></field>    
		         </xsl:otherwise>
       		</xsl:choose> 
       		-->
            
            <field name="item.lastmodified"><xsl:value-of  select="format-dateTime(xs:dateTime($timestamp), '[Y0001]-[M01]-[D01]T[H01]:[m01]:[s01]Z')"/></field>               
            <field name="item.submitter">submitter</field>    
            
            <field name="item.deleted"><xsl:value-of select="$deleted"/></field>
            <field name="item.public">true</field>    
            
            <field name="item.collections"><xsl:value-of select="$networkAcronym"/></field>

			<!-- create a set for each country -->
			<xsl:if test="$attr_country and ($attr_country != '')">
				<field name="item.collections">
					<xsl:value-of select="$attr_country"/>
				</field>
			</xsl:if>
			<!-- create a set for each tag -->
			<xsl:if test="$attr_tags and $attr_tags/items">
				<xsl:for-each select="$attr_tags/items/item">
					<field name="item.collections">
						<xsl:value-of select="text()"/>
					</field>
				</xsl:for-each>
			</xsl:if>
            
            <field name="item.communities">com_<xsl:value-of select="$institutionAcronym"/></field>
			
            <!-- Read plain and language-bearing occurrences in document order. -->
            <xsl:for-each select="doc:metadata/doc:element[@name='dc']/doc:element[
                @name=('title', 'creator', 'contributor', 'subject', 'description',
                       'date', 'type', 'identifier', 'language', 'relation', 'rights',
                       'format', 'coverage', 'publisher', 'source')]">
                <xsl:variable name="term" select="@name"/>
                <xsl:for-each select="doc:field[@name='value'] | doc:element[not($term='description' and @name='provenance')]">
                    <xsl:variable name="author" select="$term='contributor' and @name='author'"/>
                    <xsl:for-each select="self::doc:field | doc:field[@name='value'] | doc:element/doc:field[@name='value']">
                        <!-- Keep the provider's existing mapping for nested contributor.author. -->
                        <xsl:variable name="output" select="if ($author and ancestor::doc:element[4]) then 'creator' else $term"/>
                        <field name="metadata.dc.{$output}"><xsl:value-of select="."/></field>
                    </xsl:for-each>
                </xsl:for-each>
            </xsl:for-each>
            <xsl:for-each select="doc:metadata/doc:element[@name='bitstreams']/doc:element[@name='bitstream']/doc:field[@name='format']">
                <field name="metadata.dc.format"><xsl:value-of select="."/></field>
            </xsl:for-each>

			<field name="item.compile"><xsl:value-of select="$metadata"/></field>
			
		</doc>
	</xsl:template>
</xsl:stylesheet>

