package org.lareferencia.backend.api.v5;

import static org.lareferencia.backend.api.v5.ApiV5NetworkActionDtos.*;

import java.util.Comparator;
import java.util.List;

import org.lareferencia.core.domain.Network;
import org.lareferencia.core.domain.NetworkActionConfiguration;
import org.lareferencia.core.repository.jpa.NetworkRepository;
import org.lareferencia.core.task.ApplicationActionCatalogService;
import org.lareferencia.core.task.NetworkActionConfigurationService;
import org.lareferencia.core.task.NetworkActionkManager;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ApiV5NetworkActionService {
    private final NetworkRepository networks;
    private final NetworkActionConfigurationService configurations;
    private final ApplicationActionCatalogService catalog;
    private final NetworkActionkManager manager;

    public ApiV5NetworkActionService(NetworkRepository networks, NetworkActionConfigurationService configurations,
            ApplicationActionCatalogService catalog, NetworkActionkManager manager) {
        this.networks = networks; this.configurations = configurations; this.catalog = catalog; this.manager = manager;
    }

    @Transactional
    public List<NetworkActionResponse> list(Long networkId) {
        Network network = network(networkId);
        manager.reconcileNetwork(network);
        return configurations.list(network).stream()
                .sorted(Comparator.comparingInt((NetworkActionConfiguration row) -> row.getApplicationAction().getExecutionOrder())
                        .thenComparing(row -> row.getApplicationAction().getActionKey()))
                .map(this::response).toList();
    }

    @Transactional
    public NetworkActionResponse get(Long networkId, String actionKey) {
        Network network = network(networkId);
        manager.reconcileNetwork(network);
        return response(configurations.require(network, manager.getEngineType(), actionKey));
    }

    public NetworkActionResponse replace(Long networkId, String actionKey, NetworkActionRequest request, String username) {
        return response(configurations.replace(network(networkId), manager.getEngineType(), actionKey, request.enabled(),
                request.scheduleEnabled(), request.configuration(), username));
    }

    private Network network(Long id) {
        return networks.findById(id).orElseThrow(() -> new ApiV5Exception(HttpStatus.NOT_FOUND, "NETWORK_NOT_FOUND", "Network was not found"));
    }

    private NetworkActionResponse response(NetworkActionConfiguration row) {
        var app = row.getApplicationAction();
        return new NetworkActionResponse(app.getActionKey(), app.getExecutionOrder(), catalog.state(app).name(),
                row.isEnabled(), configurations.effectiveScheduleEnabled(row),
                row.getConfiguration(), configurations.effectiveConfiguration(row), app.getDefinition().path("schema"),
                app.getDefinition().path("uiSchema"), List.of(), row.getUpdatedAt(), row.getUpdatedBy());
    }
}
