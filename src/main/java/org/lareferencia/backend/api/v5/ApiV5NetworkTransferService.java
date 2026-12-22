package org.lareferencia.backend.api.v5;

import static org.lareferencia.core.transfer.NetworkTransferDtos.*;

import java.io.IOException;

import org.lareferencia.core.domain.Network;
import org.lareferencia.core.repository.jpa.NetworkRepository;
import org.lareferencia.core.repository.jpa.TransformerRepository;
import org.lareferencia.core.repository.jpa.ValidatorRepository;
import org.lareferencia.core.task.ApplicationActionCatalogService;
import org.lareferencia.core.task.NetworkActionConfigurationService;
import org.lareferencia.core.task.NetworkActionkManager;
import org.lareferencia.core.transfer.NetworkXlsxTransfer;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.fasterxml.jackson.databind.ObjectMapper;

/** Adapts the shared workbook to API v5 and the running Harvester. */
@Service
public class ApiV5NetworkTransferService extends NetworkXlsxTransfer {
    private final ApiV5ManagementService management;
    private final NetworkActionkManager manager;

    public ApiV5NetworkTransferService(NetworkRepository networks, ValidatorRepository validators,
            TransformerRepository transformers, ApiV5ManagementService management, ApiV5AttributeProfileService profiles,
            NetworkActionConfigurationService policies, ApplicationActionCatalogService catalog,
            NetworkActionkManager manager, ObjectMapper json) {
        super(networks, validators, transformers, profiles, policies, catalog, json);
        this.management = management;
        this.manager = manager;
    }

    @Transactional(readOnly = true)
    public byte[] exportXlsx() {
        return exportWorkbook(manager.getEngineType());
    }

    public ImportValidationResponse validate(MultipartFile file, ImportMode mode) {
        return preview(contents(file), mode, manager.getEngineType());
    }

    @Transactional
    public ImportResult importXlsx(MultipartFile file, ImportMode mode, String username) {
        return importWorkbook(contents(file), mode, manager.getEngineType(), username);
    }

    @Override
    protected void beforeUpdate(Network network) {
        management.ensureNotActive(network);
    }

    @Override
    protected void afterSave(Network network, boolean created, boolean cronChanged) {
        if (created) management.afterSourceCreated(network);
        else if (cronChanged) management.rescheduleAfterCommit(network);
    }

    private byte[] contents(MultipartFile file) {
        if (file == null || file.isEmpty()) throw invalid("NETWORK_IMPORT_FILE_REQUIRED", "An XLSX file is required");
        if (file.getSize() > MAX_FILE_BYTES) throw invalid("NETWORK_IMPORT_FILE_TOO_LARGE", "The XLSX must be at most 10 MiB");
        try {
            return file.getBytes();
        } catch (IOException error) {
            throw invalid("NETWORK_IMPORT_XLSX_INVALID", "Could not read XLSX: " + error.getMessage());
        }
    }

    @Override
    protected ApiV5Exception invalid(String code, String message) {
        HttpStatus status = switch (code) {
            case "NETWORK_IMPORT_FILE_REQUIRED" -> HttpStatus.BAD_REQUEST;
            case "NETWORK_IMPORT_FILE_TOO_LARGE", "NETWORK_IMPORT_ROWS_TOO_MANY" -> HttpStatus.PAYLOAD_TOO_LARGE;
            case "NETWORK_EXPORT_FAILED" -> HttpStatus.INTERNAL_SERVER_ERROR;
            default -> HttpStatus.UNPROCESSABLE_ENTITY;
        };
        return new ApiV5Exception(status, code, message);
    }
}
