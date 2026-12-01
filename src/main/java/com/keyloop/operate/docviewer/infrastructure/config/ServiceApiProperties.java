package com.keyloop.operate.docviewer.infrastructure.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;

/**
 * Address of the Service mock. This is not an official Service System specification.
 */
@ConfigurationProperties(prefix = "docviewer.service")
public record ServiceApiProperties(URI baseUrl) {

    public ServiceApiProperties {
        baseUrl = HttpBaseUrl.require(baseUrl, "docviewer.service.base-url");
    }
}
