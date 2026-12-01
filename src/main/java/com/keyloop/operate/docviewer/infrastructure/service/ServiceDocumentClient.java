package com.keyloop.operate.docviewer.infrastructure.service;

import com.keyloop.operate.docviewer.domain.model.Vin;
import com.keyloop.operate.docviewer.infrastructure.ExternalSourceCall;
import org.springframework.web.client.RestClient;

import java.util.Objects;

/**
 * HTTP call to the Service mock. The response type stays in this package.
 */
final class ServiceDocumentClient {

    private final RestClient restClient;

    ServiceDocumentClient(RestClient restClient) {
        this.restClient = Objects.requireNonNull(restClient, "restClient");
    }

    ServiceRepairOrdersResponse findByVin(Vin vin) {
        Objects.requireNonNull(vin, "vin");
        return ExternalSourceCall.get("service", () -> restClient.get()
                .uri("/vehicles/{vin}/repair-orders", vin.value())
                .retrieve()
                .body(ServiceRepairOrdersResponse.class));
    }
}
