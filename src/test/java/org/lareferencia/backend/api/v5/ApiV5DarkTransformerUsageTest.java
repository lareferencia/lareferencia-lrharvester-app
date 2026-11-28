package org.lareferencia.backend.api.v5;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.junit.jupiter.api.Test;
import org.lareferencia.contrib.dark.services.DarkRuntimeConfigurationService;
import org.lareferencia.core.domain.Transformer;
import org.lareferencia.core.repository.jpa.NetworkRepository;
import org.lareferencia.core.repository.jpa.TransformerRepository;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ApiV5DarkTransformerUsageTest {
    @Test void selectedTransformerIsInUseWithoutANetworkAndCanBeDeletedAfterClearingSelection() {
        var configuration = mock(DarkRuntimeConfigurationService.class);
        var networks = mock(NetworkRepository.class);
        var transformers = mock(TransformerRepository.class);
        var em = mock(EntityManager.class);
        var transformer = new Transformer();
        when(transformers.findById(10L)).thenReturn(Optional.of(transformer));
        when(em.find(Transformer.class, 10L, LockModeType.PESSIMISTIC_WRITE)).thenReturn(transformer);
        when(configuration.isL1TransformerSelected(10L)).thenReturn(true);
        var service = new ApiV5ManagementService(networks, null, null, transformers, null, null,
                null, null, null, null, null, null, null);
        ReflectionTestUtils.setField(service, "darkConfiguration", configuration);
        ReflectionTestUtils.setField(service, "entityManager", em);

        var usage = service.transformerUsage(10L);
        assertTrue(usage.used());
        assertTrue(usage.darkL1());
        assertTrue(usage.networks().isEmpty());
        assertThrows(ApiV5Exception.class, () -> service.deleteTransformer(10L));
        verify(transformers, never()).delete(any());
        when(configuration.isL1TransformerSelected(10L)).thenReturn(false);
        service.deleteTransformer(10L);
        verify(transformers).delete(transformer);
    }
}
