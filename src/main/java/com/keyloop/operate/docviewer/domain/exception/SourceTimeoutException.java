package com.keyloop.operate.docviewer.domain.exception;

import com.keyloop.operate.docviewer.domain.model.SourceStatus;

/**
 * An external source did not answer within its deadline.
 * The search records {@link SourceStatus#TIMED_OUT} for that source only.
 */
public final class SourceTimeoutException extends RuntimeException {

    public SourceTimeoutException(String message, Throwable cause) {
        super(message, cause);
    }
}
