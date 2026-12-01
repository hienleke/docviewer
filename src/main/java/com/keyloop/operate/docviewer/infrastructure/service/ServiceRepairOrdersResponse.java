package com.keyloop.operate.docviewer.infrastructure.service;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * Service mock body. {@code repairOrders} is the only list this client reads.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ServiceRepairOrdersResponse(
        @JsonProperty("repairOrders") List<ServiceRepairOrderResponse> repairOrders) {
}
