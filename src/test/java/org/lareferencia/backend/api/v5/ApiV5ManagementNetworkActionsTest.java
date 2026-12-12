package org.lareferencia.backend.api.v5;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.lareferencia.core.domain.Network;
import org.lareferencia.core.metadata.ISnapshotStore;
import org.lareferencia.core.metadata.SnapshotMetadata;
import org.lareferencia.core.metadata.MetadataOrphanAnalysisService;
import org.lareferencia.core.repository.jpa.NetworkRepository;
import org.lareferencia.core.task.NetworkActionkManager;
import org.springframework.test.util.ReflectionTestUtils;
import com.fasterxml.jackson.databind.ObjectMapper;

class ApiV5ManagementNetworkActionsTest {
    @Test
    void cleanupPreviewUsesBothProtectedSnapshotsAndRequiresAValidBaseline() throws Exception {
        var networks = mock(NetworkRepository.class);
        var snapshots = mock(ISnapshotStore.class);
        var orphans = mock(MetadataOrphanAnalysisService.class);
        var network = new Network();
        network.setAcronym("TEST");
        ReflectionTestUtils.setField(network, "id", 7L);
        when(networks.findById(7L)).thenReturn(java.util.Optional.of(network));
        var service = new ApiV5ManagementService(networks, null, null, null, null, null,
                null, null, null, null, new ObjectMapper(), null, null, snapshots, orphans);
        when(snapshots.findLastGoodKnownSnapshot(7L)).thenReturn(null, 10L);
        var error = org.junit.jupiter.api.Assertions.assertThrows(ApiV5Exception.class,
                () -> service.previewMetadataCleanup(7L));
        assertEquals("METADATA_CLEANUP_NO_LGK", error.getCode());
        verifyNoInteractions(orphans);

        when(snapshots.findLastHarvestingSnapshot(7L)).thenReturn(11L);
        var selected = List.of(new SnapshotMetadata(10L), new SnapshotMetadata(11L));
        for (var snapshot : selected) {
            snapshot.setNetwork(network);
            when(snapshots.getSnapshotMetadata(snapshot.getSnapshotId())).thenReturn(snapshot);
        }
        when(orphans.analyze(selected)).thenReturn(new MetadataOrphanAnalysisService.MetadataOrphanAnalysis(
                List.of(10L, 11L), 4, 3, 10, 3, 0.01));
        assertEquals(List.of(10L, 11L), service.previewMetadataCleanup(7L).protectedSnapshotIds());
        verify(orphans).analyze(selected);
        verifyNoMoreInteractions(orphans);
    }

    @Test
    void creatingNetworkReconcilesItsPerNetworkActionConfiguration() {
        NetworkRepository networks = mock(NetworkRepository.class);
        NetworkActionkManager actions = mock(NetworkActionkManager.class);
        ApiV5AttributeProfileService profiles = mock(ApiV5AttributeProfileService.class);
        when(networks.save(any(Network.class))).thenAnswer(invocation -> {
            Network saved = invocation.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", 26L);
            return saved;
        });
        ApiV5ManagementService service = new ApiV5ManagementService(networks, null, null, null, null, null,
                actions, null, null, null, new ObjectMapper(), null, profiles, null, null);

        var created = service.createNetwork(new ApiV5Dtos.NetworkRequest("PY", "Paraguay", "Institution",
                "INST", true, "https://example.org/oai", "xoai", "xoai", List.of(), null, null,
                null, null, null, null, null, List.of(), null));

        assertEquals(26L, created.id());
        var saved = org.mockito.ArgumentCaptor.forClass(Network.class);
        verify(networks).save(saved.capture());
        verify(actions).reconcileNetwork(saved.getValue());
    }
}
