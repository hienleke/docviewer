package com.keyloop.operate.docviewer.domain.model;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DocumentTest {

    @Test
    void acceptsACompleteDocumentAndKeepsItsSource() {
        Document document = sales("sal-1");

        assertThat(document.id()).isEqualTo("sal-1");
        assertThat(document.source()).isEqualTo(DocumentSource.SALES);
    }

    @Test
    void rejectsMissingMandatoryFields() {
        assertThatThrownBy(() -> sales(" "))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Document(
                "sal-1", "Order", "ORDER", Instant.parse("2024-05-01T00:00:00Z"), "sales:sal-1", null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void rejectsOversizedTextWithoutEchoingIt() {
        String oversized = "A".repeat(Document.MAX_TEXT_LENGTH + 1);

        assertThatThrownBy(() -> new Document(
                "sal-1", oversized, "ORDER", Instant.parse("2024-05-01T00:00:00Z"), "sales:sal-1", DocumentSource.SALES))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("name exceeds " + Document.MAX_TEXT_LENGTH + " characters")
                .hasMessageNotContaining(oversized);
    }

    @Test
    void rejectsControlCharactersWithoutEchoingThem() {
        assertThatThrownBy(() -> new Document(
                "sal-1", "Order\r\nX-Injected: yes", "ORDER",
                Instant.parse("2024-05-01T00:00:00Z"), "sales:sal-1", DocumentSource.SALES))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("name contains a control character")
                .hasMessageNotContaining("X-Injected");
    }

    @Test
    void withSourceReturnsANewDocumentAndLeavesTheOriginalUnchanged() {
        Document original = sales("sal-1");

        Document relabeled = original.withSource(DocumentSource.SERVICE);

        assertThat(original.source()).isEqualTo(DocumentSource.SALES);
        assertThat(relabeled.source()).isEqualTo(DocumentSource.SERVICE);
        assertThat(relabeled.id()).isEqualTo("sal-1");
    }

    private static Document sales(String id) {
        return new Document(id, "Vehicle order", "ORDER", Instant.parse("2024-05-01T00:00:00Z"), "sales:" + id, DocumentSource.SALES);
    }
}
