package com.keyloop.operate.docviewer.application;

/**
 * The MDC key shared by the servlet thread and the search executor.
 */
public final class RequestIds {

    public static final String MDC_KEY = "requestId";

    private RequestIds() {
    }
}
