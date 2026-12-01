package com.keyloop.operate.docviewer.infrastructure.service;

import com.keyloop.operate.docviewer.application.port.out.ServiceDocumentPort;
import com.keyloop.operate.docviewer.domain.exception.SourceFailureException;
import com.keyloop.operate.docviewer.domain.model.Document;
import com.keyloop.operate.docviewer.domain.model.DocumentSource;
import com.keyloop.operate.docviewer.domain.model.Vin;
import com.keyloop.operate.docviewer.infrastructure.DocumentResponses;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.List;

/**
 * ServiceDocumentPort backed by the Service mock. A payload field that names a source is ignored.
 */
@Component
public final class ServiceDocumentAdapter implements ServiceDocumentPort {

    private final ServiceDocumentClient client;

    public ServiceDocumentAdapter(@Qualifier("serviceRestClient") RestClient serviceRestClient) {
        this.client = new ServiceDocumentClient(serviceRestClient);
    }

    @Override
    public List<Document> findByVin(Vin vin) {
        ServiceRepairOrdersResponse response = client.findByVin(vin);
        if (response == null) {
            throw new SourceFailureException("service returned an empty body");
        }
        return DocumentResponses.map("service", response.repairOrders(), this::toDocument);
    }

    private Document toDocument(ServiceRepairOrderResponse item) {
        if (item == null) {
            throw new SourceFailureException("service returned an empty document");
        }
        return new Document(
                item.orderId(),
                item.description(),
                item.category(),
                item.openedAt(),
                item.documentKey(),
                DocumentSource.SERVICE);
    }
}
