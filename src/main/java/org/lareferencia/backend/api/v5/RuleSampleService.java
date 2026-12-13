package org.lareferencia.backend.api.v5;

import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.persistence.EntityManager;
import org.lareferencia.core.domain.NetworkSnapshot;
import org.lareferencia.core.domain.SnapshotStatus;
import org.lareferencia.core.metadata.IMetadataStore;
import org.lareferencia.core.metadata.MetadataRecordStoreException;
import org.lareferencia.core.metadata.SnapshotMetadata;
import org.lareferencia.core.repository.catalog.OAIRecord;
import org.lareferencia.core.repository.catalog.OAIRecordCatalogRepository;
import org.lareferencia.core.repository.validation.RecordValidationRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class RuleSampleService {
    public enum Version { ORIGINAL, PUBLISHED }
    public record Source(Long id, String acronym, String name) {}
    public record Harvest(Long id, @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd'T'HH:mm:ss'Z'") LocalDateTime date) {}
    public record Sample(String identifier, boolean publishedAvailable, boolean identical, String hash, String xml) {}

    record PreviewInput(SnapshotMetadata snapshot, OAIRecord record, String xml) {}
    private record Selection(NetworkSnapshot harvest, SnapshotMetadata snapshot, OAIRecord record, String publishedHash) {
        String hash(Version version) {
            String hash = version == Version.PUBLISHED ? publishedHash : record.getOriginalMetadataHash();
            if (hash == null) throw missing("XML_UNAVAILABLE", "The selected XML version is unavailable");
            return hash;
        }
    }

    // Validation failures still leave a completed harvest available for inspecting originals.
    private static final Set<SnapshotStatus> HARVESTED = Set.of(SnapshotStatus.HARVESTING_FINISHED_VALID,
            SnapshotStatus.VALID, SnapshotStatus.VALIDATION_FINISHED_ERROR, SnapshotStatus.VALIDATION_STOPPED);
    private final EntityManager entities;
    private final OAIRecordCatalogRepository catalog;
    private final RecordValidationRepository validation;
    private final IMetadataStore metadata;

    public RuleSampleService(EntityManager entities, OAIRecordCatalogRepository catalog,
            RecordValidationRepository validation, IMetadataStore metadata) {
        this.entities = entities;
        this.catalog = catalog;
        this.validation = validation;
        this.metadata = metadata;
    }

    public List<Source> sources() {
        return entities.createQuery("""
                select distinct n.id, n.acronym, n.name from NetworkSnapshot s join s.network n
                where s.deleted = false and s.status in :statuses order by n.acronym, n.id
                """, Source.class).setParameter("statuses", HARVESTED).getResultList();
    }

    public List<Harvest> harvests(long networkId) {
        return entities.createQuery("""
                select s.id, s.endTime from NetworkSnapshot s
                where s.network.id = :network and s.deleted = false and s.status in :statuses
                order by s.endTime desc, s.id desc
                """, Harvest.class).setParameter("network", networkId)
                .setParameter("statuses", HARVESTED).getResultList();
    }

    public Sample sample(long snapshotId, String identifier, Version version) {
        Selection selected = select(snapshotId, identifier);
        String published = selected.publishedHash();
        String hash = version == null ? null : selected.hash(version);
        return new Sample(selected.record().getIdentifier(), published != null,
                published != null && published.equals(selected.record().getOriginalMetadataHash()),
                hash, hash == null ? null : readXml(selected.snapshot(), hash));
    }

    public PreviewInput loadForPreview(long snapshotId, String identifier, Version version, String expectedHash) {
        Selection selected = select(snapshotId, identifier);
        if (!selected.hash(version).equals(expectedHash)) {
            throw new ApiV5Exception(HttpStatus.CONFLICT, "SAMPLE_CHANGED", "The sample has changed. Reload the XML.");
        }
        // The catalog returns a detached record. A rule can rewrite its identifier in memory.
        return new PreviewInput(new SnapshotMetadata(selected.harvest()), selected.record(), readXml(selected.snapshot(), expectedHash));
    }

    private Selection select(long snapshotId, String identifier) {
        NetworkSnapshot snapshot = entities.find(NetworkSnapshot.class, snapshotId);
        if (snapshot == null || snapshot.isDeleted() || !HARVESTED.contains(snapshot.getStatus())) {
            throw missing("SNAPSHOT_UNAVAILABLE", "The harvested snapshot is unavailable");
        }
        var context = new SnapshotMetadata(snapshotId);
        context.setNetwork(snapshot.getNetwork());
        try {
            var record = catalog.findActiveRecord(context, identifier).orElseThrow(() ->
                    missing("SAMPLE_NOT_FOUND", "No matching active record in this harvest"));
            String published = snapshot.getStatus() == SnapshotStatus.VALID
                    ? validation.publishedHash(context, record.getId()) : null;
            return new Selection(snapshot, context, record, published);
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot read the sample catalog for snapshot " + snapshotId, e);
        }
    }

    private String readXml(SnapshotMetadata snapshot, String hash) {
        try {
            String xml = metadata.getMetadata(snapshot, hash);
            if (xml == null || xml.isBlank()) throw missing("XML_UNAVAILABLE", "The XML is unavailable");
            return xml;
        } catch (MetadataRecordStoreException e) {
            throw missing("XML_UNAVAILABLE", "The stored XML is unavailable");
        }
    }

    private static ApiV5Exception missing(String code, String message) {
        return new ApiV5Exception(HttpStatus.NOT_FOUND, code, message);
    }
}
