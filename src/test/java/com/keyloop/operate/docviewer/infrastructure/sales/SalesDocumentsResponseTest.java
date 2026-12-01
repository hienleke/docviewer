package com.keyloop.operate.docviewer.infrastructure.sales;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SalesDocumentsResponseTest {

    private final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());

    @Test
    void readsTheMockContractFields() throws Exception {
        SalesDocumentsResponse response = mapper.readValue("""
                {
                  "salesDocuments": [
                    {
                      "documentId": "s-1",
                      "title": "Order",
                      "documentType": "CONTRACT",
                      "createdAt": "2024-05-01T10:15:30Z",
                      "externalReference": "SO-1",
                      "source": "SERVICE"
                    }
                  ]
                }
                """, SalesDocumentsResponse.class);

        assertThat(response.salesDocuments()).containsExactly(new SalesDocumentResponse(
                "s-1",
                "Order",
                "CONTRACT",
                Instant.parse("2024-05-01T10:15:30Z"),
                "SO-1"));
    }

    @Test
    void readsAnEmptyDocumentArray() throws Exception {
        SalesDocumentsResponse response = mapper.readValue(
                "{\"salesDocuments\":[]}", SalesDocumentsResponse.class);
        assertThat(response.salesDocuments()).isEqualTo(List.of());
    }
}
