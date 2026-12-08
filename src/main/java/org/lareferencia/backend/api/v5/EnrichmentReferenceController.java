package org.lareferencia.backend.api.v5;

import org.lareferencia.core.util.PathUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.nio.file.*;
import java.sql.*;
import java.util.*;

@RestController
@RequestMapping("/api/v5/enrichment-references")
@PreAuthorize("hasRole('ADMIN')")
public class EnrichmentReferenceController {
    public record Reference(long id, String acronym, List<String> files) {}
    public record Property(String producer, String target, String property, String example) {}
    public record Example(long snapshot, String identifier) {}

    private final RuleSampleService samples;
    private final Path store;

    public EnrichmentReferenceController(RuleSampleService samples, @Value("${store.basepath:/tmp/data/}") String store) {
        this.samples = samples;
        this.store = Path.of(store);
    }

    private Path networkDir(String acronym) {
        return store.resolve(PathUtils.sanitizeNetworkAcronym(acronym));
    }

    private static boolean sqlite(Path path) {
        return path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".sqlite") && Files.isRegularFile(path);
    }

    @GetMapping
    public List<Reference> references() throws IOException {
        var result = new ArrayList<Reference>();
        for (var source : samples.sources()) {
            var dir = networkDir(source.acronym()).resolve("enrichments");
            if (!Files.isDirectory(dir)) continue;
            try (var entries = Files.list(dir)) {
                var files = entries.filter(EnrichmentReferenceController::sqlite)
                        .map(p -> p.getFileName().toString()).sorted().toList();
                if (!files.isEmpty()) result.add(new Reference(source.id(), source.acronym(), files));
            }
        }
        return result;
    }

    private RuleSampleService.Source source(long id) {
        return samples.sources().stream().filter(s -> s.id() == id).findFirst().orElseThrow(() ->
                new ApiV5Exception(HttpStatus.NOT_FOUND, "NETWORK_UNAVAILABLE", "Reference network unavailable"));
    }

    private Connection open(RuleSampleService.Source source, String filename) throws SQLException, IOException {
        Path dir = networkDir(source.acronym()).resolve("enrichments");
        if (filename.isBlank() || filename.contains("/") || filename.contains("\\") || filename.indexOf(0) >= 0)
            throw unavailable();
        Path file = dir.resolve(filename);
        if (!sqlite(file) || !file.toRealPath().getParent().equals(dir.toRealPath())) throw unavailable();
        Connection db = DriverManager.getConnection("jdbc:sqlite:" + file.toUri() + "?mode=ro&immutable=1");
        try (var stmt = db.createStatement()) {
            try (var version = stmt.executeQuery("PRAGMA user_version")) {
                if (!version.next() || version.getInt(1) != 1) throw unavailable();
            }
            try (var pkg = stmt.executeQuery("SELECT network, version, variant FROM package")) {
                if (!pkg.next() || !source.acronym().equals(pkg.getString(1)) || pkg.getInt(2) != 1
                        || !"original".equals(pkg.getString(3))) throw unavailable();
            }
            return db;
        } catch (Exception e) {
            db.close();
            throw unavailable();
        }
    }

    private static ApiV5Exception unavailable() {
        return new ApiV5Exception(HttpStatus.UNPROCESSABLE_ENTITY, "EDITION_UNAVAILABLE", "Invalid enrichment edition for this network");
    }

    @GetMapping("/{id}/properties")
    public List<Property> properties(@PathVariable long id, @RequestParam String filename) throws Exception {
        try (var db = open(source(id), filename); var stmt = db.createStatement();
             var rows = stmt.executeQuery("""
                SELECT used.producer, o.target, j.key, substr(min(CAST(j.value AS TEXT)),1,100)
                FROM (SELECT DISTINCT r.producer, l.occurrence FROM results r
                      JOIN result_occurrences l ON l.result=r.id) used
                JOIN occurrences o ON o.id=used.occurrence JOIN json_each(o.content) j
                WHERE j.type IN ('integer','real','text','true','false')
                GROUP BY used.producer,o.target,j.key ORDER BY used.producer,o.target,j.key
                """)) {
            var result = new ArrayList<Property>();
            while (rows.next()) result.add(new Property(rows.getString(1), rows.getString(2), rows.getString(3), rows.getString(4)));
            return result;
        }
    }

    @GetMapping("/{id}/example")
    public Optional<Example> example(@PathVariable long id, @RequestParam String filename,
                                     @RequestParam String producer, @RequestParam String target) throws Exception {
        var source = source(id);
        try (var db = open(source, filename)) {
            for (var harvest : samples.harvests(id)) {
                var catalog = networkDir(source.acronym()).resolve("snapshots/snapshot_" + harvest.id() + "/catalog/catalog.db");
                if (!Files.isRegularFile(catalog)) continue;
                try (var attach = db.prepareStatement("ATTACH DATABASE ? AS catalog")) {
                    attach.setString(1, catalog.toUri() + "?mode=ro");
                    attach.execute();
                }
                try (var query = db.prepareStatement("""
                        SELECT c.identifier FROM results r JOIN items i ON i.id=r.item
                        JOIN catalog.oai_record c ON c.id=i.catalog_id AND c.original_metadata_hash=i.metadata_hash
                        WHERE c.deleted=0 AND r.producer=? AND EXISTS
                          (SELECT 1 FROM result_occurrences l JOIN occurrences o ON o.id=l.occurrence
                           WHERE l.result=r.id AND o.target=?) LIMIT 1
                        """)) {
                    query.setString(1, producer);
                    query.setString(2, target);
                    try (var rows = query.executeQuery()) {
                        if (rows.next()) return Optional.of(new Example(harvest.id(), rows.getString(1)));
                    }
                }
                try (var stmt = db.createStatement()) { stmt.execute("DETACH DATABASE catalog"); }
            }
        }
        return Optional.empty();
    }
}
