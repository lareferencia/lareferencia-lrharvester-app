package org.lareferencia.backend.api.v5;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.lareferencia.backend.security.LocalAuthorizationService;
import org.lareferencia.core.domain.Network;
import org.lareferencia.core.domain.NetworkSnapshot;
import org.lareferencia.core.repository.jpa.NetworkRepository;
import org.lareferencia.core.repository.jpa.NetworkSnapshotRepository;
import org.lareferencia.core.service.validation.IValidationStatisticsService;
import org.lareferencia.core.util.date.DateHelper;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;

class ApiV5DashboardCompatibilityControllerTest {
    private final NetworkRepository networks = mock(NetworkRepository.class);
    private final NetworkSnapshotRepository snapshots = mock(NetworkSnapshotRepository.class);
    private final IValidationStatisticsService statistics = mock(IValidationStatisticsService.class);
    private final LocalAuthorizationService authorization = mock(LocalAuthorizationService.class);
    private final Authentication authentication = mock(Authentication.class);
    private final ApiV5DashboardCompatibilityController controller =
            new ApiV5DashboardCompatibilityController(networks, snapshots, statistics, authorization, new DateHelper(), null, null);

    @Test
    void listFiltersBeforePaging() {
        Network network = mock(Network.class);
        when(network.getId()).thenReturn(2L);
        when(network.getAcronym()).thenReturn("TWO");
        PageRequest page = PageRequest.of(0, 1, org.springframework.data.domain.Sort.by("name", "id"));
        when(authorization.readableNetworkIds(authentication)).thenReturn(List.of(2L));
        when(networks.findByIdIn(List.of(2L), page)).thenReturn(new PageImpl<>(List.of(network), page, 1));

        var result = controller.sources(page, "", null, authentication);

        assertEquals(1, result.getTotalElements());
        assertEquals("TWO", result.getContent().get(0).acronym());
        verify(networks).findByIdIn(List.of(2L), page);
        verify(networks, never()).findAll(page);
    }

    @Test
    void directNetworkReadChecksGrant() {
        Network network = mock(Network.class);
        when(network.getId()).thenReturn(2L);
        when(networks.findByAcronym("TWO")).thenReturn(network);
        org.mockito.Mockito.doThrow(new ApiV5Exception(HttpStatus.FORBIDDEN, "NETWORK_ACCESS_DENIED", "denied"))
                .when(authorization).requireNetworkRead(authentication, 2L);

        assertEquals(HttpStatus.FORBIDDEN,
                assertThrows(ApiV5Exception.class, () -> controller.source("TWO", authentication)).getStatus());
    }

    @Test
    void validationChecksSnapshotBeforeQuery() {
        org.mockito.Mockito.doThrow(new ApiV5Exception(HttpStatus.FORBIDDEN, "NETWORK_ACCESS_DENIED", "denied"))
                .when(authorization).requireSnapshotRead(authentication, 9L);

        assertEquals(HttpStatus.FORBIDDEN,
                assertThrows(ApiV5Exception.class, () -> controller.summary("TWO", 9L, null, authentication)).getStatus());
        verify(snapshots, never()).findById(9L);
    }

    @Test
    void validationRejectsAcronymMismatch() throws Exception {
        Network network = new Network();
        network.setAcronym("ONE");
        NetworkSnapshot snapshot = new NetworkSnapshot();
        snapshot.setNetwork(network);
        when(snapshots.findById(9L)).thenReturn(Optional.of(snapshot));

        assertEquals(HttpStatus.NOT_FOUND,
                assertThrows(ApiV5Exception.class, () -> controller.summary("TWO", 9L, null, authentication)).getStatus());
        verify(statistics, never()).queryValidatorRulesStatsBySnapshot(snapshot, List.of());
    }

    @Test
    void dateRangeAndSnapshotStateApplyToPointReads() {
        Network network = new Network();
        network.setAcronym("PA");
        NetworkSnapshot row = new NetworkSnapshot();
        row.setNetwork(network);
        row.setStatus(org.lareferencia.core.domain.SnapshotStatus.VALID);
        var day = java.time.LocalDate.of(2026, 10, 4);
        row.setEndTime(day.atTime(23, 59));
        when(snapshots.findById(4L)).thenReturn(Optional.of(row));
        assertEquals(day.atTime(23, 59), controller.harvest("PA", 4, day, day, authentication).endTime());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ApiV5Exception.class,
                () -> controller.harvest("PA", 4, day.plusDays(1), null, authentication)).getStatus());
        row.setDeleted(true);
        assertEquals(true, controller.harvest("PA", 4, day, day, authentication).isDeleted());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ApiV5Exception.class,
                () -> controller.summary("PA", 4L, null, authentication)).getStatus());
        org.mockito.Mockito.verifyNoInteractions(statistics);
    }

    @Test
    void dateRangeOnlyHidesDeletedSnapshotsWhenRequested() {
        var dates = new DateHelper();
        dates.setDateTimeFormatters(java.util.Set.of(new org.lareferencia.core.util.date.YearMonthDayDateFormatter()));
        var api = new ApiV5DashboardCompatibilityController(networks, snapshots, statistics, authorization, dates, null, null);
        Network network = mock(Network.class);
        when(network.getId()).thenReturn(1L);
        when(networks.findByAcronym("BR")).thenReturn(network);
        var day = java.time.LocalDate.of(2026, 12, 1);
        var from = day.atStartOfDay();
        var to = day.atTime(java.time.LocalTime.MAX);
        var page = PageRequest.of(0, 10, org.springframework.data.domain.Sort.by("endTime").descending());
        var valid = org.lareferencia.core.domain.SnapshotStatus.VALID;
        var available = new NetworkSnapshot();
        available.setStatus(valid);
        var deleted = new NetworkSnapshot();
        deleted.setStatus(valid);
        deleted.setDeleted(true);
        when(snapshots.findByNetworkAndStatusAndDeletedFalseAndEndTimeBetween(network, valid, from, to, page))
                .thenReturn(new PageImpl<>(List.of(available)));
        when(snapshots.findByNetworkAndStatusAndEndTimeBetween(network, valid, from, to, page))
                .thenReturn(new PageImpl<>(List.of(available, deleted)));
        assertEquals(1, api.historyBetween("BR", day.toString(), day.toString(), page, true, authentication).getTotalElements());
        assertEquals(2, api.historyBetween("BR", day.toString(), day.toString(), page, false, authentication).getTotalElements());
    }

    @Test
    void legacyBooleanPropertyNamesArePreserved() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        var source = new ApiV5DashboardCompatibilityController.Source(1L, "Name", "ONE", null, null,
                java.util.Map.of(), true);
        var harvest = new ApiV5DashboardCompatibilityController.Harvest(2L, null, null, "VALID", 0, 0, 0, false);

        assertEquals(true, mapper.readTree(mapper.writeValueAsString(source)).get("public").asBoolean());
        assertEquals(false, mapper.readTree(mapper.writeValueAsString(harvest)).get("deleted").asBoolean());
    }
}
