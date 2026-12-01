package com.keyloop.operate.docviewer.infrastructure.sales;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;

/**
 * One item in the Sales mock payload. This is not a domain document and not an official Sales schema.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record SalesDocumentResponse(
        @JsonProperty("documentId") String documentId,
        @JsonProperty("title") String title,
        @JsonProperty("documentType") String documentType,
        @JsonProperty("createdAt") Instant createdAt,
        @JsonProperty("externalReference") String externalReference) {
}
