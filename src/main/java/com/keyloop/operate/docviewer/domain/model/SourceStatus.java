package com.keyloop.operate.docviewer.domain.model;

/**
 * Outcome of one external call. {@link #SUCCESS} includes a response that contains no documents.
 */
public enum SourceStatus {
    SUCCESS,
    FAILED,
    TIMED_OUT
}
