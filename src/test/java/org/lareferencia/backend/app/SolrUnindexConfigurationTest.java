package org.lareferencia.backend.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.Properties;

import org.apache.solr.client.solrj.impl.HttpSolrClient;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lareferencia.core.worker.indexing.FullUnindexerWorker;
import org.lareferencia.core.worker.indexing.IndexerWorker;
import org.springframework.beans.BeanWrapperImpl;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.beans.factory.xml.XmlBeanDefinitionReader;
import org.springframework.context.support.PropertySourcesPlaceholderConfigurer;
import org.springframework.core.io.FileSystemResource;
import org.springframework.test.util.ReflectionTestUtils;

/** Resolve the production XML without contacting Solr or starting the application. */
class SolrUnindexConfigurationTest {
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void deleteWorkersTargetTheirPublishers(boolean separateCores) throws Exception {
        var beans = new DefaultListableBeanFactory();
        var reader = new XmlBeanDefinitionReader(beans);
        for (String file : new String[]{"index.frontend.actions", "index.frontend.semantic", "xoai.actions", "xoai.rcaap.actions"}) {
            reader.loadBeanDefinitions(new FileSystemResource("config/beans/" + file + ".xml"));
        }
        var properties = new Properties();
        String root = "http://localhost:8983/solr/";
        properties.setProperty("frontend.solr.url", root + "biblio");
        properties.setProperty("xoai.solr.url", root + "oai");
        if (separateCores) {
            properties.setProperty("semantic.solr.url", root + "semantic");
            properties.setProperty("indexing.embeddings.solr-url", root + "vectors");
        }
        var placeholders = new PropertySourcesPlaceholderConfigurer();
        placeholders.setProperties(properties);
        placeholders.postProcessBeanFactory(beans);

        var publishers = Map.of("frontendIndexerWorker", root + "biblio",
                "semanticIndexerWorker", root + (separateCores ? "semantic" : "biblio"),
                "semanticDbIndexerWorker", root + (separateCores ? "vectors" : "biblio"));
        check(beans, "frontendDeleteWorker", publishers.get("frontendIndexerWorker"), publishers);
        check(beans, "semanticDeleteWorker", publishers.get("semanticIndexerWorker"), publishers);
        check(beans, "semanticDbDeleteWorker", publishers.get("semanticDbIndexerWorker"), publishers);
        checkXoai(beans, "xoaiDeleteWorker", "xoaiIndexerWorker", root + "oai");
        checkXoai(beans, "rcaapXoaiDeleteWorker", "rcaapXoaiIndexerWorker", root + "oai");
    }

    /** Exercise the settings that an older installation replays after loading its XML. */
    private void checkXoai(DefaultListableBeanFactory beans, String name, String publisher, String url)
            throws Exception {
        var worker = beans.getBean(name, IndexerWorker.class);
        try (var client = (HttpSolrClient) ReflectionTestUtils.getField(worker, "solrClient")) {
            assertEquals(url, worker.getSolrUrl());
            assertEquals("item.collections", worker.getSolrNetworkIDField());
            assertEquals("identifier", worker.getSolrRecordIDValue());
            assertTrue(worker.isExecuteDeletion());
            assertFalse(worker.isExecuteIndexing());
            assertEquals(Map.of(publisher, url), ReflectionTestUtils.getField(worker, "indexerUrls"));
            new BeanWrapperImpl(worker).setPropertyValues(Map.of("pageSize", 175, "executeDeletion", true,
                    "executeIndexing", false, "solrRecordIDValue", "identifier",
                    "indexDeletedRecords", false, "indexNetworkAttributes", false));
            assertEquals(175, worker.getPageSize());
        }
    }

    private void check(DefaultListableBeanFactory beans, String name, String url, Map<String, String> publishers)
            throws Exception {
        var worker = beans.getBean(name, FullUnindexerWorker.class);
        try (var client = (HttpSolrClient) ReflectionTestUtils.getField(worker, "solrClient")) {
            assertEquals(url, worker.getSolrUrl());
            assertEquals(publishers, ReflectionTestUtils.getField(worker, "indexerUrls"));
        }
    }
}
