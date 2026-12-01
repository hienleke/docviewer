package com.keyloop.operate.docviewer.infrastructure.sales;

import com.keyloop.operate.docviewer.application.port.out.SalesDocumentPort;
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
 * SalesDocumentPort backed by the Sales mock. A payload field that names a source is ignored.
 */
@Component
public final class SalesDocumentAdapter implements SalesDocumentPort {

    private final SalesDocumentClient client;

    public SalesDocumentAdapter(@Qualifier("salesRestClient") RestClient salesRestClient) {
        this.client = new SalesDocumentClient(salesRestClient);
    }

    @Override
    public List<Document> findByVin(Vin vin) {
        SalesDocumentsResponse response = client.findByVin(vin);
        if (response == null) {
            throw new SourceFailureException("sales returned an empty body");
        }
        return DocumentResponses.map("sales", response.salesDocuments(), this::toDocument);
    }

    private Document toDocument(SalesDocumentResponse item) {
        if (item == null) {
            throw new SourceFailureException("sales returned an empty document");
        }
        return new Document(
                item.documentId(),
                item.title(),
                item.documentType(),
                item.createdAt(),
                item.externalReference(),
                DocumentSource.SALES);
    }
}
