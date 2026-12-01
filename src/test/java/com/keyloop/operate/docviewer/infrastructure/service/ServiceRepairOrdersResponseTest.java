package com.keyloop.operate.docviewer.infrastructure.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ServiceRepairOrdersResponseTest {

    private final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());

    @Test
    void readsTheMockContractFields() throws Exception {
        ServiceRepairOrdersResponse response = mapper.readValue("""
                {
                  "repairOrders": [
                    {
                      "orderId": "r-1",
                      "description": "Brake service",
                      "category": "REPAIR",
                      "openedAt": "2024-05-01T10:15:30Z",
                      "documentKey": "RO-1",
                      "source": "SALES"
                    }
                  ]
                }
                """, ServiceRepairOrdersResponse.class);

        assertThat(response.repairOrders()).containsExactly(new ServiceRepairOrderResponse(
                "r-1",
                "Brake service",
                "REPAIR",
                Instant.parse("2024-05-01T10:15:30Z"),
                "RO-1"));
    }

    @Test
    void readsAnEmptyDocumentArray() throws Exception {
        ServiceRepairOrdersResponse response = mapper.readValue(
                "{\"repairOrders\":[]}", ServiceRepairOrdersResponse.class);
        assertThat(response.repairOrders()).isEqualTo(List.of());
    }
}
