package com.keyloop.operate.docviewer.api;

import com.keyloop.operate.docviewer.domain.model.Document;
import com.keyloop.operate.docviewer.domain.model.DocumentSearchResult;

import java.util.Objects;

/**
 * Copies a domain search result into the API response. It does not decide success or failure.
 */
public final class DocumentSearchMapper {

    public DocumentSearchResponse toResponse(DocumentSearchResult result) {
        Objects.requireNonNull(result, "result");
        return new DocumentSearchResponse(
                result.vin().value(),
                result.aggregationStatus(),
                result.sales().status(),
                result.service().status(),
                result.documents().stream().map(this::toDocument).toList());
    }

    private DocumentResponse toDocument(Document document) {
        return new DocumentResponse(
                document.id(),
                document.name(),
                document.type(),
                document.createdAt(),
                document.reference(),
                document.source());
    }
}
