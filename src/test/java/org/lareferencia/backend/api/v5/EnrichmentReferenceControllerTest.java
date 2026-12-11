package org.lareferencia.backend.api.v5;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.sql.DriverManager;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class EnrichmentReferenceControllerTest {
    @TempDir Path store;

    @Test void discoversPropertiesAndFindsOnlyActiveMatchingRecords() throws Exception {
        var samples = mock(RuleSampleService.class);
        when(samples.sources()).thenReturn(List.of(new RuleSampleService.Source(1L, "QA", "QA")));
        when(samples.harvests(1)).thenReturn(List.of(new RuleSampleService.Harvest(6L, null)));
        var controller = new EnrichmentReferenceController(samples, store.toString());
        var dir = Files.createDirectories(store.resolve("QA/enrichments"));
        try (var db = DriverManager.getConnection("jdbc:sqlite:" + dir.resolve("qa.sqlite")); var sql = db.createStatement()) {
            sql.execute("PRAGMA user_version=1");
            sql.execute("CREATE TABLE package(network,version,variant)");
            sql.execute("INSERT INTO package VALUES('QA',1,'original')");
            sql.execute("CREATE TABLE results(id,item,producer)");
            sql.execute("INSERT INTO results VALUES(1,1,'ford'),(2,1,'rights')");
            sql.execute("CREATE TABLE items(id,catalog_id,metadata_hash)");
            sql.execute("INSERT INTO items VALUES(1,'id','hash')");
            sql.execute("CREATE TABLE occurrences(id,target,content)");
            sql.execute("""
                    INSERT INTO occurrences VALUES(1,'field','{"value":"5.8","advantage":0.45}'),
                        (2,'license','{"value":"BY"}'),(3,'license','{"value":"BY_CO","jurisdiction":"CO"}')
                    """);
            sql.execute("CREATE TABLE result_occurrences(result,occurrence)");
            sql.execute("INSERT INTO result_occurrences VALUES(1,1),(2,2),(2,3)");
        }
        var dir2 = Files.createDirectories(store.resolve("QA/snapshots/snapshot_6/catalog"));
        try (var db = DriverManager.getConnection("jdbc:sqlite:" + dir2.resolve("catalog.db")); var sql = db.createStatement()) {
            sql.execute("CREATE TABLE oai_record(id,original_metadata_hash,deleted,identifier)");
            sql.execute("INSERT INTO oai_record VALUES('id','older',0,'oai:test')");
            assertEquals("oai:test", controller.example(1, "qa.sqlite", "ford", "field").orElseThrow().identifier());
            sql.execute("UPDATE oai_record SET original_metadata_hash='hash',deleted=1");
            assertTrue(controller.example(1, "qa.sqlite", "rights", "license").isEmpty());
            sql.execute("UPDATE oai_record SET deleted=0");
            for (var pair : List.of(List.of("rights","license"), List.of("ford","field"))) {
                assertEquals(new EnrichmentReferenceController.Example(6,"oai:test"),
                        controller.example(1, "qa.sqlite", pair.get(0), pair.get(1)).orElseThrow());
            }
        }
        assertEquals(List.of("qa.sqlite"), controller.references().get(0).files());
        var properties = controller.properties(1, "qa.sqlite");
        assertTrue(properties.contains(new EnrichmentReferenceController.Property("rights","license","jurisdiction","CO")));
        assertTrue(properties.contains(new EnrichmentReferenceController.Property("ford","field","advantage","0.45")));
        assertThrows(ApiV5Exception.class, () -> controller.properties(1, "../qa.sqlite"));
    }
}
