package com.keyloop.operate.docviewer.domain.model;

import java.util.List;
import java.util.Objects;

/**
 * Outcome of one source. Failed and timed-out results contain no documents, so a failure cannot look like an empty success.
 */
public record SourceResult(DocumentSource source, SourceStatus status, List<Document> documents) {

    public SourceResult {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(documents, "documents");
        documents = List.copyOf(documents);
        if (status != SourceStatus.SUCCESS && !documents.isEmpty()) {
            throw new IllegalArgumentException("Only a successful source may contain documents");
        }
        for (Document document : documents) {
            if (document.source() != source) {
                throw new IllegalArgumentException("Document source must match " + source);
            }
        }
    }

    public static SourceResult success(DocumentSource source, List<Document> documents) {
        return new SourceResult(source, SourceStatus.SUCCESS, documents);
    }

    public static SourceResult failure(DocumentSource source) {
        return new SourceResult(source, SourceStatus.FAILED, List.of());
    }

    public static SourceResult timeout(DocumentSource source) {
        return new SourceResult(source, SourceStatus.TIMED_OUT, List.of());
    }
}
