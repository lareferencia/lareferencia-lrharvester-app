package org.lareferencia.backend.app;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.lareferencia.core.domain.ApplicationAction;
import org.lareferencia.core.domain.Network;
import org.lareferencia.core.domain.NetworkActionConfiguration;
import org.lareferencia.core.repository.jpa.NetworkActionConfigurationRepository;
import org.lareferencia.core.task.ApplicationActionCatalogService;
import org.lareferencia.core.task.NetworkAction;
import org.lareferencia.core.task.NetworkActionConfigurationService;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.beans.factory.xml.XmlBeanDefinitionReader;
import org.springframework.core.io.FileSystemResource;

import com.fasterxml.jackson.databind.ObjectMapper;

class IndexingScheduleConfigurationTest {
    static Stream<Arguments> schedules() {
        return Stream.of("frontend", "thesis", "rcaap").flatMap(portal -> Stream.of(
                Arguments.of(portal, false, false), Arguments.of(portal, false, true),
                Arguments.of(portal, true, false), Arguments.of(portal, true, true)));
    }

    @ParameterizedTest(name = "{0} selected={1}, full text={2}")
    @MethodSource("schedules")
    void onlyPortalSelectionSeedsTheSchedule(String portal, boolean selected, boolean fullText) {
        var action = loadAction(portal);
        var network = new Network();
        network.getProperties().put("INDEX_" + portal.toUpperCase(Locale.ROOT), selected);
        network.getProperties().put("INDEX_FULLTEXT", fullText);
        var catalog = mock(ApplicationActionCatalogService.class);
        var application = new ApplicationAction();
        application.setId(1L);
        when(catalog.require("legacy", action.getName())).thenReturn(application);
        var repository = mock(NetworkActionConfigurationRepository.class);
        var mapper = new ObjectMapper();
        var policies = new NetworkActionConfigurationService(repository, catalog, mapper);

        assertEquals(selected, policies.canSchedule(network, "legacy", action));
        policies.reconcile(network, "legacy", List.of(action));
        var saved = ArgumentCaptor.forClass(NetworkActionConfiguration.class);
        verify(repository).save(saved.capture());
        var row = saved.getValue();
        assertEquals(selected, row.isScheduleEnabled());
        assertEquals(fullText, row.getConfiguration().get("INDEX_FULLTEXT").booleanValue());

        // Simulate an operator changing both settings before the next startup.
        row.setId(2L);
        row.setScheduleEnabled(!selected);
        row.setConfiguration(mapper.createObjectNode().put("INDEX_FULLTEXT", !fullText));
        when(repository.findByNetworkIdAndApplicationActionId(network.getId(), application.getId()))
                .thenReturn(Optional.of(row));
        policies.reconcile(network, "legacy", List.of(action));
        assertEquals(!selected, policies.canSchedule(network, "legacy", action));
        assertEquals(!fullText, row.getConfiguration().get("INDEX_FULLTEXT").booleanValue());
    }

    // Load the shipped descriptor without starting Solr or activating a legacy installation.
    private NetworkAction loadAction(String portal) {
        var beans = new DefaultListableBeanFactory();
        String file = portal.equals("thesis") ? "index.frontend.thesis" : "index." + portal + ".actions";
        new XmlBeanDefinitionReader(beans).loadBeanDefinitions(new FileSystemResource("config/beans/" + file + ".xml"));
        return beans.getBean(portal + "IndexingNetworkAction", NetworkAction.class);
    }
}
