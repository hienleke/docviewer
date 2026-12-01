package com.keyloop.operate.docviewer.domain.model;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

/**
 * Combined result of one VIN search. Sales documents come first, then service documents.
 * A search with no successful source is a total failure and still carries both source statuses.
 */
public record DocumentSearchResult(Vin vin, SourceResult sales, SourceResult service, Instant searchedAt) {

    public DocumentSearchResult {
        Objects.requireNonNull(vin, "vin");
        Objects.requireNonNull(sales, "sales");
        Objects.requireNonNull(service, "service");
        Objects.requireNonNull(searchedAt, "searchedAt");
        if (sales.source() != DocumentSource.SALES) {
            throw new IllegalArgumentException("sales result must use the SALES source");
        }
        if (service.source() != DocumentSource.SERVICE) {
            throw new IllegalArgumentException("service result must use the SERVICE source");
        }
    }

    public List<Document> documents() {
        return Stream.concat(sales.documents().stream(), service.documents().stream()).toList();
    }

    public boolean anySourceSucceeded() {
        return sales.status() == SourceStatus.SUCCESS || service.status() == SourceStatus.SUCCESS;
    }

    /**
     * Both sources {@link SourceStatus#SUCCESS}, including empty lists: {@link AggregationStatus#SUCCESS}.
     * One source successful: {@link AggregationStatus#PARTIAL_SUCCESS}. Neither successful: {@link AggregationStatus#FAILED}.
     */
    public AggregationStatus aggregationStatus() {
        boolean salesOk = sales.status() == SourceStatus.SUCCESS;
        boolean serviceOk = service.status() == SourceStatus.SUCCESS;
        if (salesOk && serviceOk) {
            return AggregationStatus.SUCCESS;
        }
        if (salesOk || serviceOk) {
            return AggregationStatus.PARTIAL_SUCCESS;
        }
        return AggregationStatus.FAILED;
    }
}
