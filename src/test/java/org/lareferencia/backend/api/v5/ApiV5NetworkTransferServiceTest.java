package org.lareferencia.backend.api.v5;

import static org.junit.jupiter.api.Assertions.*;
import static org.lareferencia.core.transfer.NetworkTransferDtos.ImportMode.UPSERT;
import static org.mockito.Mockito.*;

import java.io.ByteArrayOutputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.lareferencia.core.transfer.NetworkXlsxTransfer;
import org.lareferencia.core.domain.NetworkActionConfiguration;

import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lareferencia.core.domain.ApplicationAction;
import org.lareferencia.core.domain.Network;
import org.lareferencia.core.repository.jpa.NetworkRepository;
import org.lareferencia.core.repository.jpa.TransformerRepository;
import org.lareferencia.core.repository.jpa.ValidatorRepository;
import org.lareferencia.core.task.ApplicationActionCatalogService;
import org.lareferencia.core.task.NetworkActionConfigurationService;
import org.lareferencia.core.task.NetworkActionkManager;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

import com.fasterxml.jackson.databind.ObjectMapper;

class ApiV5NetworkTransferServiceTest {
    private final ObjectMapper json = new ObjectMapper();
    private final ApiV5ManagementService management = mock(ApiV5ManagementService.class);
    private final NetworkActionConfigurationService policies = mock(NetworkActionConfigurationService.class);
    private final ApplicationActionCatalogService catalog = mock(ApplicationActionCatalogService.class);
    private final NetworkActionkManager manager = mock(NetworkActionkManager.class);
    private final ApiV5NetworkTransferService service = new ApiV5NetworkTransferService(
            mock(NetworkRepository.class), mock(ValidatorRepository.class), mock(TransformerRepository.class),
            management, mock(ApiV5AttributeProfileService.class), policies, catalog, manager, json);

    @Test
    void prohibitedScheduleIdentifiesTheSourceAndStopsTheWholeImportBeforeWrites() throws Exception {
        when(manager.getEngineType()).thenReturn("legacy");
        register("FRONTEND_INDEXING_ACTION", false);
        register("NETWORK_DELETE_ACTION", true);
        var file = spreadsheet(true);

        var preview = service.validate(file, UPSERT);
        assertEquals(1, preview.invalidRows());
        assertTrue(preview.rows().get(0).valid());
        var invalid = preview.rows().get(1);
        assertEquals(3, invalid.row());
        assertEquals("UBA", invalid.acronym());
        assertEquals(1, invalid.errors().size());
        assertTrue(invalid.errors().get(0).contains("NETWORK_DELETE_ACTION"));
        assertTrue(invalid.errors().get(0).contains("scheduleEnabled to false"));

        var error = assertThrows(ApiV5Exception.class, () -> service.importXlsx(file, UPSERT, "admin"));
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, error.getStatus());
        assertEquals("NETWORK_IMPORT_INVALID", error.getCode());
        verifyNoInteractions(management, policies);
    }

    @Test
    void manualRemovalAndScheduledIndexingPassValidationTogether() throws Exception {
        when(manager.getEngineType()).thenReturn("legacy");
        register("FRONTEND_INDEXING_ACTION", false);
        register("NETWORK_DELETE_ACTION", true);
        assertEquals(2, service.validate(spreadsheet(false), UPSERT).validRows());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void newSchedulesWaitForAllSpreadsheetPoliciesAndAreDiscardedOnRollback(boolean failSecondRow) throws Exception {
        when(manager.getEngineType()).thenReturn("legacy");
        register("FRONTEND_INDEXING_ACTION", false);
        register("NETWORK_DELETE_ACTION", true);
        var networks = mock(NetworkRepository.class);
        var saved = new HashMap<Long, Network>();
        when(networks.save(any(Network.class))).thenAnswer(call -> {
            Network network = call.getArgument(0);
            long id = saved.size() + 1L;
            ReflectionTestUtils.setField(network, "id", id);
            saved.put(id, network);
            return network;
        });
        when(networks.findById(anyLong())).thenAnswer(call -> Optional.ofNullable(saved.get(call.getArgument(0))));
        var profiles = mock(ApiV5AttributeProfileService.class);
        var sources = new ApiV5ManagementService(networks, null, null, null, null, null,
                manager, catalog, null, null, json, null, profiles);
        var importer = new ApiV5NetworkTransferService(networks, null, null, sources, profiles, policies, catalog, manager, json);
        var file = spreadsheet(false);
        var tx = new TransactionTemplate(new DataSourceTransactionManager(
                new DriverManagerDataSource("jdbc:h2:mem:source_import", "sa", "")));
        if (failSecondRow) {
            // The first source already has a pending schedule when the second policy fails.
            when(policies.replace(any(), eq("legacy"), eq("NETWORK_DELETE_ACTION"), anyBoolean(),
                    anyBoolean(), any(), eq("admin"))).thenThrow(new IllegalStateException("Policy write failed"));
            var failure = assertThrows(IllegalStateException.class, () -> tx.executeWithoutResult(
                    status -> importer.importXlsx(file, UPSERT, "admin")));
            assertEquals("Policy write failed", failure.getMessage());
            verify(manager, never()).rescheduleNetwork(any());
            return;
        }

        tx.executeWithoutResult(status -> {
            importer.importXlsx(file, UPSERT, "admin");
            verify(policies, times(2)).replace(any(), eq("legacy"), anyString(), anyBoolean(), anyBoolean(), any(), eq("admin"));
            verify(manager, never()).rescheduleNetwork(any());
        });
        assertEquals(2, saved.size());
        for (var network : saved.values()) verify(manager).rescheduleNetwork(network);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void adminAndOfflineTransferRoundTripSourcePolicies(boolean exportFromAdmin) {
        var networks = mock(NetworkRepository.class);
        var profiles = mock(ApiV5AttributeProfileService.class);
        var admin = new ApiV5NetworkTransferService(networks, null, null, management, profiles, policies, catalog, manager, json);
        var offline = new NetworkXlsxTransfer(networks, null, null, profiles, policies, catalog, json);
        when(manager.getEngineType()).thenReturn("legacy");
        var network = new Network();
        network.setAcronym("ZZ");
        network.setInstitutionName("Institute");
        network.setName("Test");
        network.setOriginURL("https://example.org/oai");
        network.setTags(Set.of("pilot"));
        when(networks.findAll()).thenReturn(List.of(network));
        when(networks.save(any())).thenAnswer(call -> call.getArgument(0));
        var app = new ApplicationAction();
        app.setActionKey("HARVESTING_ACTION");
        app.setEngineType("legacy");
        app.setDefinition(json.createObjectNode());
        when(catalog.require("legacy", app.getActionKey())).thenReturn(app);
        var policy = new NetworkActionConfiguration();
        policy.setApplicationAction(app);
        policy.setEnabled(false);
        policy.setConfiguration(json.createObjectNode());
        when(policies.list(network)).thenReturn(List.of(policy));

        if (exportFromAdmin) {
            offline.importWorkbook(admin.exportXlsx(), UPSERT, "legacy", "shell");
            verifyNoInteractions(management);
        } else {
            var file = new MockMultipartFile("file", offline.exportWorkbook("legacy"));
            admin.importXlsx(file, UPSERT, "admin");
            verify(management).afterSourceCreated(any());
        }
        verify(policies).replace(argThat(n -> n.getTags().equals(Set.of("pilot"))), eq("legacy"),
                eq("HARVESTING_ACTION"), eq(false), eq(false), eq(json.createObjectNode()),
                eq(exportFromAdmin ? "shell" : "admin"));
    }

    private void register(String key, boolean manualOnly) {
        var action = new ApplicationAction();
        action.setDefinition(json.createObjectNode().put("manualOnly", manualOnly));
        when(catalog.require("legacy", key)).thenReturn(action);
    }

    private MockMultipartFile spreadsheet(boolean scheduleDeletion) throws Exception {
        try (var book = new XSSFWorkbook(); var bytes = new ByteArrayOutputStream()) {
            var sheet = book.createSheet("Fuentes");
            var header = sheet.createRow(0);
            var columns = List.of("acronym", "name", "institutionName", "originUrl", "actionsJson", "scheduleCronExpression");
            for (int i = 0; i < columns.size(); i++) header.createCell(i).setCellValue(columns.get(i));
            for (String acronym : List.of("UNC", "UBA")) {
                var row = sheet.createRow(sheet.getLastRowNum() + 1);
                row.createCell(0).setCellValue(acronym);
                row.createCell(1).setCellValue(acronym);
                row.createCell(2).setCellValue("University");
                row.createCell(3).setCellValue("https://example.org/oai");
                boolean deletion = acronym.equals("UBA");
                var action = new ApiV5NetworkTransferService.ActionRow(
                        deletion ? "NETWORK_DELETE_ACTION" : "FRONTEND_INDEXING_ACTION",
                        true, !deletion || scheduleDeletion, json.createObjectNode());
                row.createCell(4).setCellValue(json.writeValueAsString(List.of(action)));
                row.createCell(5).setCellValue("0 0 3 * * *");
            }
            book.write(bytes);
            return new MockMultipartFile("file", "sources.xlsx",
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", bytes.toByteArray());
        }
    }
}
