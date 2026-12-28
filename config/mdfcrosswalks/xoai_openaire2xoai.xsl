<?xml version="1.0" encoding="UTF-8"?>
<!-- Map XOAI-OpenAIRE fields to DIM and reuse the DSpace language and qualifier layout. -->
<xsl:stylesheet version="2.0"
    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
    xmlns:x="http://www.lyncode.com/xoai"
    xmlns:dim="http://www.dspace.org/xmlns/dspace/dim"
    xmlns="http://www.lyncode.com/xoai"
    exclude-result-prefixes="x dim">

    <xsl:import href="dim2xoai.xsl"/>
    <xsl:param name="identifier" select="''"/>
    <xsl:param name="timestamp" select="''"/>

    <xsl:template match="/">
        <xsl:if test="not(x:metadata)">
            <xsl:message terminate="yes">Expected an XOAI-OpenAIRE metadata document</xsl:message>
        </xsl:if>
        <xsl:variable name="fields" as="element(dim:dim)">
            <dim:dim>
                <xsl:apply-templates select="x:metadata//x:field[normalize-space(.)]"/>
            </dim:dim>
        </xsl:variable>
        <xsl:apply-templates select="$fields"/>
    </xsl:template>

    <!-- Emit each source value once. A language tag belongs to its value, not to the document. -->
    <xsl:template match="x:field">
        <xsl:variable name="parts" select="for $e in ancestor::x:element return string($e/@name)"/>
        <xsl:variable name="path" select="string-join(($parts, @name), '.')"/>
        <xsl:variable name="kind" select="lower-case(normalize-space(../x:field[@name=('identifierType','alternateIdentifierType')][1]))"/>
        <xsl:variable name="lang" select="../x:field[@name='lang'][1]"/>
        <!-- Both file layouts represent the same fields. -->
        <xsl:variable name="key" select="replace($path, '^oaire[.]files[.]file[.]', 'oaire.file.')"/>
        <xsl:variable name="field">
            <xsl:choose>
                <xsl:when test="$path='dc.description.value'">description.abstract</xsl:when>
                <xsl:when test="$path='dc.language.value'">language.iso</xsl:when>
                <xsl:when test="$parts[1]='dc' and count($parts) le 3 and @name='value'">
                    <xsl:value-of select="string-join(subsequence($parts, 2), '.')"/>
                </xsl:when>
                <xsl:when test="$path='datacite.titles.title.value'">
                    <xsl:value-of select="if (../x:field[@name='titleType']='AlternativeTitle') then 'title.alternative' else 'title'"/>
                </xsl:when>
                <xsl:when test="$path='datacite.creators.creator.creatorName.value'">contributor.author</xsl:when>
                <xsl:when test="$path='datacite.contributors.contributor.contributorName.value'">contributor</xsl:when>
                <xsl:when test="$path='datacite.subjects.subject.value'">subject</xsl:when>
                <xsl:when test="starts-with($path,'datacite.dates.date.') and count($parts)=4 and @name='value'">
                    <xsl:value-of select="concat('date.', lower-case($parts[4]))"/>
                </xsl:when>
                <xsl:when test="$path=('datacite.identifier.value','datacite.alternateIdentifiers.alternateIdentifier.value')">
                    <xsl:value-of select="if ($kind=('url','uri','handle') or matches(., '^https?://', 'i'))
                        then 'identifier.uri' else if ($kind=('doi','isbn','issn','urn')) then concat('identifier.', $kind) else 'identifier.other'"/>
                </xsl:when>
                <!-- A related resource is never an identifier of the current record. -->
                <xsl:when test="$path='datacite.relatedIdentifiers.relatedIdentifier.value'">
                    <xsl:value-of select="if (../x:field[@name='relationType']='IsPartOf') then 'relation.ispartof' else 'relation'"/>
                </xsl:when>
                <xsl:when test="$path='datacite.rights.value'">rights</xsl:when>
                <xsl:when test="$path='datacite.rights.rightsURI'">rights.coar</xsl:when>
                <xsl:when test="$path='oaire.licenseCondition.uri'">rights.uri</xsl:when>
                <xsl:when test="$path='oaire.resourceType.value'">type</xsl:when>
                <xsl:when test="$path='oaire.resourceType.uri'">type.coar</xsl:when>
                <xsl:when test="$path='datacite.sizes.size.value'">format.extent</xsl:when>
                <xsl:when test="$key='oaire.file.value'">relation.haspart</xsl:when>
                <xsl:when test="$key='oaire.file.mimeType'">format.mimetype</xsl:when>
                <xsl:when test="$key='oaire.file.accessRightsURI'">rights.access</xsl:when>
                <xsl:when test="$key='oaire.fundingReferences.fundingReference.funderName.value'">description.sponsorship</xsl:when>
                <xsl:when test="$key='oaire.fundingReferences.fundingReference.awardNumber.awardURI'">relation.project</xsl:when>
                <xsl:when test="$key='oaire.citation.citationTitle.value'">source</xsl:when>
                <xsl:when test="$key='oaire.citation.citationVolume.value'">source.volume</xsl:when>
                <xsl:when test="$key='oaire.citation.citationIssue.value'">source.issue</xsl:when>
                <xsl:when test="$key='oaire.citation.citationStartPage.value'">source.startpage</xsl:when>
                <xsl:when test="$key='oaire.citation.citationEndPage.value'">source.endpage</xsl:when>
                <xsl:when test="$key='oaire.resourceType.resourceTypeGeneral'">type.general</xsl:when>
            </xsl:choose>
        </xsl:variable>
        <xsl:choose>
            <xsl:when test=". is $lang and ../x:field[@name='value'][normalize-space(.)]"/>
            <xsl:when test="string($field)!=''">
                <dim:field mdschema="dc" element="{substring-before(concat($field,'.'),'.')}"
                    qualifier="{substring-after($field,'.')}" lang="{$lang}"><xsl:value-of select="."/></dim:field>
            </xsl:when>
            <xsl:otherwise>
                <xsl:variable name="local">
                    <xsl:choose>
                        <xsl:when test="$key='datacite.creators.creator.creatorName.nameType'">creator.nameType</xsl:when>
                        <xsl:when test="$key='datacite.creators.creator.givenName.value'">creator.givenName</xsl:when>
                        <xsl:when test="$key='datacite.creators.creator.familyName.value'">creator.familyName</xsl:when>
                        <xsl:when test="$key='datacite.creators.creator.nameIdentifier.value'">creator.identifier</xsl:when>
                        <xsl:when test="$key='datacite.creators.creator.nameIdentifier.nameIdentifierScheme'">creator.scheme</xsl:when>
                        <xsl:when test="$key='datacite.creators.creator.nameIdentifier.schemeURI'">creator.schemeURI</xsl:when>
                        <xsl:when test="$key='datacite.contributors.contributor.contributorName.nameType'">contributor.nameType</xsl:when>
                        <xsl:when test="$key='datacite.contributors.contributor.givenName.value'">contributor.givenName</xsl:when>
                        <xsl:when test="$key='datacite.contributors.contributor.familyName.value'">contributor.familyName</xsl:when>
                        <xsl:when test="$key='datacite.contributors.contributor.nameIdentifier.value'">contributor.identifier</xsl:when>
                        <xsl:when test="$key='datacite.contributors.contributor.nameIdentifier.nameIdentifierScheme'">contributor.scheme</xsl:when>
                        <xsl:when test="$key='datacite.contributors.contributor.nameIdentifier.schemeURI'">contributor.schemeURI</xsl:when>
                        <xsl:when test="$key='datacite.contributors.contributor.contributorType'">contributor.role</xsl:when>
                        <xsl:when test="$key='datacite.identifier.identifierType'">identifier.type</xsl:when>
                        <xsl:when test="$key='datacite.alternateIdentifiers.alternateIdentifier.alternateIdentifierType'">identifier.alternateType</xsl:when>
                        <xsl:when test="$key='datacite.relatedIdentifiers.relatedIdentifier.relatedIdentifierType'">relation.identifierType</xsl:when>
                        <xsl:when test="$key='datacite.relatedIdentifiers.relatedIdentifier.relationType'">relation.type</xsl:when>
                        <xsl:when test="$key='datacite.titles.title.titleType'">title.type</xsl:when>
                        <xsl:when test="$key='oaire.licenseCondition.startDate'">license.startDate</xsl:when>
                        <xsl:when test="$key='oaire.file.objectType'">file.objectType</xsl:when>
                        <xsl:when test="$key='oaire.citation.citationConferencePlace.value'">citation.conferencePlace</xsl:when>
                        <xsl:when test="$key='oaire.citation.citationConferenceDate.value'">citation.conferenceDate</xsl:when>
                        <xsl:when test="$key='oaire.fundingReferences.fundingReference.awardNumber.value'">funding.awardNumber</xsl:when>
                        <xsl:when test="$key='oaire.fundingReferences.fundingReference.awardTitle.value'">funding.awardTitle</xsl:when>
                        <xsl:when test="$key='oaire.fundingReferences.fundingReference.funderIdentifier.value'">funding.funderId</xsl:when>
                        <xsl:when test="$key='oaire.fundingReferences.fundingReference.funderIdentifier.funderIdentifierType'">funding.funderIdType</xsl:when>
                        <xsl:when test="$key='oaire.fundingReferences.fundingReference.fundingStream.value'">funding.stream</xsl:when>
                        <xsl:otherwise>
                            <xsl:value-of select="concat($parts[1], '.', string-join((subsequence($parts,2), @name), '_'))"/>
                        </xsl:otherwise>
                    </xsl:choose>
                </xsl:variable>
                <dim:field mdschema="local" element="{substring-before($local,'.')}"
                    qualifier="{substring-after($local,'.')}"
                    lang="{if (@name='value') then $lang else ''}"><xsl:value-of select="."/></dim:field>
            </xsl:otherwise>
        </xsl:choose>
    </xsl:template>
</xsl:stylesheet>
