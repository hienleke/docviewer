package com.keyloop.operate.docviewer.domain.model;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SourceResultTest {

    @Test
    void successMayContainDocumentsAndKeepsAnImmutableCopy() {
        List<Document> documents = new ArrayList<>();
        documents.add(sales("sal-1"));

        SourceResult result = SourceResult.success(DocumentSource.SALES, documents);
        documents.clear();

        assertThat(result.status()).isEqualTo(SourceStatus.SUCCESS);
        assertThat(result.documents()).extracting(Document::id).containsExactly("sal-1");
        assertThatThrownBy(() -> result.documents().add(sales("sal-2")))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void successMayBeEmpty() {
        SourceResult result = SourceResult.success(DocumentSource.SERVICE, List.of());

        assertThat(result.status()).isEqualTo(SourceStatus.SUCCESS);
        assertThat(result.documents()).isEmpty();
    }

    @Test
    void failureAndTimeoutCarryNoDocuments() {
        assertThat(SourceResult.failure(DocumentSource.SALES).status()).isEqualTo(SourceStatus.FAILED);
        assertThat(SourceResult.timeout(DocumentSource.SERVICE).status()).isEqualTo(SourceStatus.TIMED_OUT);
        assertThat(SourceResult.failure(DocumentSource.SALES).documents()).isEmpty();
        assertThatThrownBy(() -> new SourceResult(
                DocumentSource.SALES, SourceStatus.FAILED, List.of(sales("sal-1"))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SourceResult(
                DocumentSource.SERVICE, SourceStatus.TIMED_OUT, List.of(service("svc-1"))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsADocumentFromAnotherSource() {
        assertThatThrownBy(() -> SourceResult.success(DocumentSource.SALES, List.of(service("svc-1"))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static Document sales(String id) {
        return new Document(id, "Vehicle order", "ORDER", Instant.parse("2024-05-01T00:00:00Z"), "sales:" + id, DocumentSource.SALES);
    }

    private static Document service(String id) {
        return new Document(id, "Invoice", "INVOICE", Instant.parse("2024-06-02T08:00:00Z"), "service:" + id, DocumentSource.SERVICE);
    }
}
