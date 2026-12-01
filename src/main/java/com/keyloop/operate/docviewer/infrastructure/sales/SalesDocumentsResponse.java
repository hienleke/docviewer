package com.keyloop.operate.docviewer.infrastructure.sales;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * Sales mock body. {@code salesDocuments} is the only list this client reads.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record SalesDocumentsResponse(
        @JsonProperty("salesDocuments") List<SalesDocumentResponse> salesDocuments) {
}
