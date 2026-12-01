package com.keyloop.operate.docviewer.infrastructure.sales;

import com.keyloop.operate.docviewer.domain.model.Vin;
import com.keyloop.operate.docviewer.infrastructure.ExternalSourceCall;
import org.springframework.web.client.RestClient;

import java.util.Objects;

/**
 * HTTP call to the Sales mock. The response type stays in this package.
 */
final class SalesDocumentClient {

    private final RestClient restClient;

    SalesDocumentClient(RestClient restClient) {
        this.restClient = Objects.requireNonNull(restClient, "restClient");
    }

    SalesDocumentsResponse findByVin(Vin vin) {
        Objects.requireNonNull(vin, "vin");
        return ExternalSourceCall.get("sales", () -> restClient.get()
                .uri("/vehicles/{vin}/documents", vin.value())
                .retrieve()
                .body(SalesDocumentsResponse.class));
    }

}
