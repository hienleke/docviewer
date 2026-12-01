package com.keyloop.operate.docviewer.domain.model;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class DocumentSearchResultTest {

    private static final Instant SEARCHED_AT = Instant.parse("2024-05-01T10:15:30Z");

    private final Vin vin = Vin.parse("1HGCM82633A004352");

    @Test
    void bothSourcesSuccessfulIsSuccessAndKeepsSalesBeforeService() {
        DocumentSearchResult result = result(
                SourceResult.success(DocumentSource.SALES, List.of(sales("sal-1"), sales("sal-2"))),
                SourceResult.success(DocumentSource.SERVICE, List.of(service("svc-9"))));

        assertThat(result.aggregationStatus()).isEqualTo(AggregationStatus.SUCCESS);
        assertThat(result.searchedAt()).isEqualTo(SEARCHED_AT);
        assertThat(result.documents()).extracting(Document::id).containsExactly("sal-1", "sal-2", "svc-9");
        assertThat(result.documents()).extracting(Document::source)
                .containsExactly(DocumentSource.SALES, DocumentSource.SALES, DocumentSource.SERVICE);
    }

    @Test
    void bothEmptySuccessesRemainSuccess() {
        DocumentSearchResult result = result(
                SourceResult.success(DocumentSource.SALES, List.of()),
                SourceResult.success(DocumentSource.SERVICE, List.of()));

        assertThat(result.aggregationStatus()).isEqualTo(AggregationStatus.SUCCESS);
        assertThat(result.documents()).isEmpty();
    }

    @Test
    void oneFailedOrTimedOutSourceIsPartialAndContributesNoDocuments() {
        assertThat(result(SourceResult.success(DocumentSource.SALES, List.of(sales("sal-1"))),
                SourceResult.failure(DocumentSource.SERVICE)).aggregationStatus())
                .isEqualTo(AggregationStatus.PARTIAL_SUCCESS);
        assertThat(result(SourceResult.failure(DocumentSource.SALES),
                SourceResult.success(DocumentSource.SERVICE, List.of(service("svc-9")))).documents())
                .extracting(Document::id)
                .containsExactly("svc-9");
        assertThat(result(SourceResult.timeout(DocumentSource.SALES),
                SourceResult.success(DocumentSource.SERVICE, List.of(service("svc-9")))).aggregationStatus())
                .isEqualTo(AggregationStatus.PARTIAL_SUCCESS);
        assertThat(result(SourceResult.success(DocumentSource.SALES, List.of(sales("sal-1"))),
                SourceResult.timeout(DocumentSource.SERVICE)).documents())
                .extracting(Document::id)
                .containsExactly("sal-1");
    }

    @Test
    void bothFailedOrTimedOutIsFailedWithNoDocuments() {
        DocumentSearchResult failed = result(
                SourceResult.failure(DocumentSource.SALES),
                SourceResult.failure(DocumentSource.SERVICE));
        DocumentSearchResult timedOut = result(
                SourceResult.timeout(DocumentSource.SALES),
                SourceResult.timeout(DocumentSource.SERVICE));

        assertThat(failed.aggregationStatus()).isEqualTo(AggregationStatus.FAILED);
        assertThat(timedOut.aggregationStatus()).isEqualTo(AggregationStatus.FAILED);
        assertThat(failed.documents()).isEmpty();
        assertThat(timedOut.documents()).isEmpty();
        assertThat(timedOut.sales().status()).isEqualTo(SourceStatus.TIMED_OUT);
        assertThat(failed.service().status()).isEqualTo(SourceStatus.FAILED);
    }

    private DocumentSearchResult result(SourceResult sales, SourceResult service) {
        return new DocumentSearchResult(vin, sales, service, SEARCHED_AT);
    }

    private static Document sales(String id) {
        return new Document(id, "Vehicle order", "ORDER", Instant.parse("2024-05-01T00:00:00Z"), "sales:" + id, DocumentSource.SALES);
    }

    private static Document service(String id) {
        return new Document(id, "Invoice", "INVOICE", Instant.parse("2024-06-02T08:00:00Z"), "service:" + id, DocumentSource.SERVICE);
    }
}
