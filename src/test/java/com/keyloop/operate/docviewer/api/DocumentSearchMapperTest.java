package com.keyloop.operate.docviewer.api;

import com.keyloop.operate.docviewer.domain.model.AggregationStatus;
import com.keyloop.operate.docviewer.domain.model.Document;
import com.keyloop.operate.docviewer.domain.model.DocumentSearchResult;
import com.keyloop.operate.docviewer.domain.model.DocumentSource;
import com.keyloop.operate.docviewer.domain.model.SourceResult;
import com.keyloop.operate.docviewer.domain.model.SourceStatus;
import com.keyloop.operate.docviewer.domain.model.Vin;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class DocumentSearchMapperTest {

    private static final Vin VIN = Vin.parse("1HGCM82633A004352");
    private static final Instant SEARCHED_AT = Instant.parse("2024-05-01T10:15:30Z");
    private static final Instant CREATED_AT = Instant.parse("2024-01-01T00:00:00Z");

    private final DocumentSearchMapper mapper = new DocumentSearchMapper();

    @Test
    void mapsEveryFieldAndKeepsSalesDocumentsAheadOfServiceDocuments() {
        DocumentSearchResult result = new DocumentSearchResult(
                VIN,
                SourceResult.success(DocumentSource.SALES, List.of(
                        document("sales-1", "Order form", "PDF", "sales-1-ref", DocumentSource.SALES),
                        document("sales-2", "Invoice", "PDF", "sales-2-ref", DocumentSource.SALES))),
                SourceResult.success(DocumentSource.SERVICE, List.of(
                        document("service-1", "Repair order", "PDF", "service-1-ref", DocumentSource.SERVICE))),
                SEARCHED_AT);

        DocumentSearchResponse response = mapper.toResponse(result);

        assertThat(response.vin()).isEqualTo("1HGCM82633A004352");
        assertThat(response.aggregationStatus()).isEqualTo(AggregationStatus.SUCCESS);
        assertThat(response.salesStatus()).isEqualTo(SourceStatus.SUCCESS);
        assertThat(response.serviceStatus()).isEqualTo(SourceStatus.SUCCESS);
        assertThat(response.documents()).containsExactly(
                new DocumentResponse("sales-1", "Order form", "PDF", CREATED_AT, "sales-1-ref", DocumentSource.SALES),
                new DocumentResponse("sales-2", "Invoice", "PDF", CREATED_AT, "sales-2-ref", DocumentSource.SALES),
                new DocumentResponse("service-1", "Repair order", "PDF", CREATED_AT, "service-1-ref", DocumentSource.SERVICE));
    }

    @Test
    void mapsAPartialResultWithoutDroppingTheSuccessfulDocuments() {
        DocumentSearchResult result = new DocumentSearchResult(
                VIN,
                SourceResult.failure(DocumentSource.SALES),
                SourceResult.success(DocumentSource.SERVICE, List.of(
                        document("service-1", "Repair order", "PDF", "service-1-ref", DocumentSource.SERVICE))),
                SEARCHED_AT);

        DocumentSearchResponse response = mapper.toResponse(result);

        assertThat(response.aggregationStatus()).isEqualTo(AggregationStatus.PARTIAL_SUCCESS);
        assertThat(response.salesStatus()).isEqualTo(SourceStatus.FAILED);
        assertThat(response.serviceStatus()).isEqualTo(SourceStatus.SUCCESS);
        assertThat(response.documents()).containsExactly(
                new DocumentResponse("service-1", "Repair order", "PDF", CREATED_AT, "service-1-ref", DocumentSource.SERVICE));
    }

    @Test
    void anEmptySuccessStaysAnEmptySuccess() {
        DocumentSearchResult result = new DocumentSearchResult(
                VIN,
                SourceResult.success(DocumentSource.SALES, List.of()),
                SourceResult.success(DocumentSource.SERVICE, List.of()),
                SEARCHED_AT);

        DocumentSearchResponse response = mapper.toResponse(result);

        assertThat(response.aggregationStatus()).isEqualTo(AggregationStatus.SUCCESS);
        assertThat(response.salesStatus()).isEqualTo(SourceStatus.SUCCESS);
        assertThat(response.serviceStatus()).isEqualTo(SourceStatus.SUCCESS);
        assertThat(response.documents()).isEmpty();
    }

    private static Document document(
            String id, String name, String type, String reference, DocumentSource source) {
        return new Document(id, name, type, CREATED_AT, reference, source);
    }
}
