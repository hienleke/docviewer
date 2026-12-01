package com.keyloop.operate.docviewer.infrastructure.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * Shared timeouts for the Sales and Service mocks. Each client still has its own base URL.
 */
@ConfigurationProperties(prefix = "docviewer.external")
public record ExternalApiProperties(Duration connectTimeout, Duration responseTimeout) {

    public ExternalApiProperties {
        connectTimeout = positive(connectTimeout, Duration.ofSeconds(1), "docviewer.external.connect-timeout");
        responseTimeout = positive(responseTimeout, Duration.ofMillis(1_500), "docviewer.external.response-timeout");
    }

    private static Duration positive(Duration value, Duration fallback, String property) {
        Duration resolved = value == null ? fallback : value;
        if (resolved.isZero() || resolved.isNegative()) {
            throw new IllegalArgumentException(property + " must be positive");
        }
        return resolved;
    }
}
