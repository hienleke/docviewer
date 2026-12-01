package com.keyloop.operate.docviewer.domain.model;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SearchHistoryTest {

    private static final Instant SEARCHED_AT = Instant.parse("2024-05-01T10:15:30Z");
    private static final Vin VIN = Vin.parse("1HGCM82633A004352");

    @Test
    void copiesTheSearchResultWithoutAddingADocumentCountForATotalFailure() {
        DocumentSearchResult result = new DocumentSearchResult(
                VIN,
                SourceResult.failure(DocumentSource.SALES),
                SourceResult.timeout(DocumentSource.SERVICE),
                SEARCHED_AT);

        SearchHistory history = SearchHistory.from(result);

        assertThat(history.vin()).isEqualTo(VIN);
        assertThat(history.searchedAt()).isEqualTo(SEARCHED_AT);
        assertThat(history.salesStatus()).isEqualTo(SourceStatus.FAILED);
        assertThat(history.serviceStatus()).isEqualTo(SourceStatus.TIMED_OUT);
        assertThat(history.documentCount()).isZero();
    }

    @Test
    void rejectsDocumentsWhenNeitherSourceSucceeded() {
        assertThatThrownBy(() -> new SearchHistory(VIN, SEARCHED_AT, SourceStatus.FAILED, SourceStatus.TIMED_OUT, 1))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
