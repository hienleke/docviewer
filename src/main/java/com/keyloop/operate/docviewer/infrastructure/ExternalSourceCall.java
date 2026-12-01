package com.keyloop.operate.docviewer.infrastructure;

import com.keyloop.operate.docviewer.domain.exception.SourceFailureException;
import com.keyloop.operate.docviewer.domain.exception.SourceTimeoutException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.function.Supplier;

/**
 * Turns a RestClient failure into a domain exception. The message does not include the response body.
 */
public final class ExternalSourceCall {

    private ExternalSourceCall() {
    }

    public static <T> T get(String source, Supplier<T> call) {
        try {
            return call.get();
        } catch (SourceFailureException | SourceTimeoutException exception) {
            throw exception;
        } catch (RestClientResponseException exception) {
            int status = exception.getStatusCode().value();
            throw new SourceFailureException(
                    source + " returned HTTP " + status, "http_status", status, exception);
        } catch (ResourceAccessException exception) {
            if (timedOut(exception)) {
                throw new SourceTimeoutException(source + " timed out", exception);
            }
            throw new SourceFailureException(
                    source + " could not be reached", "unreachable", null, exception);
        } catch (RestClientException exception) {
            throw new SourceFailureException(
                    source + " returned a body that cannot be read", "unreadable_body", null, exception);
        }
    }

    private static boolean timedOut(Throwable exception) {
        for (Throwable current = exception; current != null; current = current.getCause()) {
            if (current instanceof HttpTimeoutException || current instanceof SocketTimeoutException) {
                return true;
            }
        }
        return false;
    }
}
