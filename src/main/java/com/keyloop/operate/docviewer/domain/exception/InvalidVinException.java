package com.keyloop.operate.docviewer.domain.exception;

/**
 * The supplied VIN failed validation. The rejected text is omitted so it cannot leak to an API client.
 */
public final class InvalidVinException extends RuntimeException {

    public InvalidVinException() {
        super("VIN must be 17 characters from A-Z and 0-9, excluding I, O, and Q");
    }
}
