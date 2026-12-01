package com.keyloop.operate.docviewer.application.exception;

/**
 * The search pool refused the work. The message is fixed so pool internals stay off the API.
 */
public final class SearchOverloadedException extends RuntimeException {

    public SearchOverloadedException() {
        super("The search could not be accepted.");
    }
}
