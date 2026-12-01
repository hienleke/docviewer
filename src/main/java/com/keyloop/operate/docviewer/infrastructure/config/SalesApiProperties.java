package com.keyloop.operate.docviewer.infrastructure.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;

/**
 * Address of the Sales mock. This is not an official Sales System specification.
 */
@ConfigurationProperties(prefix = "docviewer.sales")
public record SalesApiProperties(URI baseUrl) {

    public SalesApiProperties {
        baseUrl = HttpBaseUrl.require(baseUrl, "docviewer.sales.base-url");
    }
}
