package com.keyloop.operate.docviewer.api;

import com.keyloop.operate.docviewer.domain.model.DocumentSource;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;

/**
 * One document in the search response. Field names follow the domain document.
 */
@Schema(description = "One document. The source is assigned by this service.")
public record DocumentResponse(
        @Schema(example = "sales-1")
        String id,
        @Schema(example = "Order form")
        String name,
        @Schema(example = "PDF")
        String type,
        @Schema(description = "ISO-8601 instant.", example = "2024-01-01T00:00:00Z")
        Instant createdAt,
        @Schema(example = "sales-1-ref")
        String reference,
        @Schema(description = "SALES or SERVICE.")
        DocumentSource source) {
}
