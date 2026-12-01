package com.keyloop.operate.docviewer.api;

import com.keyloop.operate.docviewer.domain.model.AggregationStatus;
import com.keyloop.operate.docviewer.domain.model.SourceStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * A search whose aggregation status is {@link AggregationStatus#SUCCESS} or
 * {@link AggregationStatus#PARTIAL_SUCCESS}. A total failure is a problem response, not this record.
 */
@Schema(description = "Documents returned when at least one source succeeded.")
public record DocumentSearchResponse(
        @Schema(description = "Canonical VIN, with letters in uppercase.", example = "1HGCM82633A004352")
        String vin,
        @Schema(description = "SUCCESS when both sources succeed, including empty lists. PARTIAL_SUCCESS when one source succeeds.")
        AggregationStatus aggregationStatus,
        @Schema(description = "Outcome of the Sales call: SUCCESS, FAILED, or TIMED_OUT.")
        SourceStatus salesStatus,
        @Schema(description = "Outcome of the Service call: SUCCESS, FAILED, or TIMED_OUT.")
        SourceStatus serviceStatus,
        @Schema(description = "Sales documents first, then Service documents. A failed source contributes none.")
        List<DocumentResponse> documents) {
}
