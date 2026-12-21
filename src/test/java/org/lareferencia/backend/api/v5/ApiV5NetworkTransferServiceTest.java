package org.lareferencia.backend.api.v5;

import static org.junit.jupiter.api.Assertions.*;
import static org.lareferencia.backend.api.v5.ApiV5NetworkTransferDtos.ImportMode.UPSERT;
import static org.mockito.Mockito.*;

import java.io.ByteArrayOutputStream;
import java.util.List;

import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.lareferencia.core.domain.ApplicationAction;
import org.lareferencia.core.repository.jpa.NetworkRepository;
import org.lareferencia.core.repository.jpa.TransformerRepository;
import org.lareferencia.core.repository.jpa.ValidatorRepository;
import org.lareferencia.core.task.ApplicationActionCatalogService;
import org.lareferencia.core.task.NetworkActionConfigurationService;
import org.lareferencia.core.task.NetworkActionkManager;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;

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

    private void register(String key, boolean manualOnly) {
        var action = new ApplicationAction();
        action.setDefinition(json.createObjectNode().put("manualOnly", manualOnly));
        when(catalog.require("legacy", key)).thenReturn(action);
    }

    private MockMultipartFile spreadsheet(boolean scheduleDeletion) throws Exception {
        try (var book = new XSSFWorkbook(); var bytes = new ByteArrayOutputStream()) {
            var sheet = book.createSheet("Fuentes");
            var header = sheet.createRow(0);
            var columns = List.of("acronym", "name", "institutionName", "originUrl", "actionsJson");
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
            }
            book.write(bytes);
            return new MockMultipartFile("file", "sources.xlsx",
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", bytes.toByteArray());
        }
    }
}
