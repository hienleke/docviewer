package com.keyloop.operate.docviewer.domain.exception;

import com.keyloop.operate.docviewer.domain.model.SourceStatus;

import java.util.Objects;

/**
 * An external source responded with an error or a body that cannot be read.
 * The search records {@link SourceStatus#FAILED} for that source only.
 */
public final class SourceFailureException extends RuntimeException {

    private final String category;
    private final Integer httpStatus;

    public SourceFailureException(String message) {
        this(message, "invalid_payload", null, null);
    }

    public SourceFailureException(String message, Throwable cause) {
        this(message, "invalid_payload", null, cause);
    }

    public SourceFailureException(String message, String category, Integer httpStatus, Throwable cause) {
        super(message, cause);
        this.category = Objects.requireNonNull(category, "category");
        this.httpStatus = httpStatus;
    }

    public String category() {
        return category;
    }

    public Integer httpStatus() {
        return httpStatus;
    }
}
