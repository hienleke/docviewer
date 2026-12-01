package com.keyloop.operate.docviewer.domain.model;

/**
 * Outcome of the whole VIN search. A source call uses {@link SourceStatus#SUCCESS}, including when its document list is empty.
 */
public enum AggregationStatus {
    SUCCESS,
    PARTIAL_SUCCESS,
    FAILED
}
