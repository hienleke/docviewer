package com.keyloop.operate.docviewer.infrastructure.service;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;

/**
 * One item in the Service mock payload. This is not a domain document and not an official Service schema.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ServiceRepairOrderResponse(
        @JsonProperty("orderId") String orderId,
        @JsonProperty("description") String description,
        @JsonProperty("category") String category,
        @JsonProperty("openedAt") Instant openedAt,
        @JsonProperty("documentKey") String documentKey) {
}
