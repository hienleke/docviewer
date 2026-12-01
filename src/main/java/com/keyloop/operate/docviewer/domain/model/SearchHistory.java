package com.keyloop.operate.docviewer.domain.model;

import java.time.Instant;
import java.util.Objects;

/**
 * The business record of one completed search. It has no database identity or storage annotations.
 * The repository assigns an identifier when the record is stored.
 */
public record SearchHistory(
        Vin vin,
        Instant searchedAt,
        SourceStatus salesStatus,
        SourceStatus serviceStatus,
        int documentCount) {

    public SearchHistory {
        Objects.requireNonNull(vin, "vin");
        Objects.requireNonNull(searchedAt, "searchedAt");
        Objects.requireNonNull(salesStatus, "salesStatus");
        Objects.requireNonNull(serviceStatus, "serviceStatus");
        if (documentCount < 0) {
            throw new IllegalArgumentException("documentCount cannot be negative");
        }
        if (salesStatus != SourceStatus.SUCCESS
                && serviceStatus != SourceStatus.SUCCESS
                && documentCount != 0) {
            throw new IllegalArgumentException("a search with no successful source cannot record documents");
        }
    }

    public static SearchHistory from(DocumentSearchResult result) {
        return new SearchHistory(
                result.vin(),
                result.searchedAt(),
                result.sales().status(),
                result.service().status(),
                result.documents().size());
    }
}
