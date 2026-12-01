package com.keyloop.operate.docviewer.infrastructure.config;

import java.net.URI;

/**
 * Checks a configured base URL before it is given to a client.
 */
final class HttpBaseUrl {

    private HttpBaseUrl() {
    }

    static URI require(URI baseUrl, String property) {
        if (baseUrl == null || !baseUrl.isAbsolute() || !isHttp(baseUrl.getScheme())) {
            throw new IllegalArgumentException(property + " must be an absolute http or https URL");
        }
        return baseUrl;
    }

    private static boolean isHttp(String scheme) {
        return "http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme);
    }
}
