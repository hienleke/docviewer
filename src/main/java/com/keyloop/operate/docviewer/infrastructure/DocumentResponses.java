package com.keyloop.operate.docviewer.infrastructure;

import com.keyloop.operate.docviewer.domain.exception.SourceFailureException;
import com.keyloop.operate.docviewer.domain.model.Document;

import java.util.List;
import java.util.function.Function;

/**
 * Maps one external list onto domain documents. A bad item fails the whole source.
 */
public final class DocumentResponses {

    public static final int MAX_DOCUMENTS = 100;

    private DocumentResponses() {
    }

    public static <T> List<Document> map(String source, List<T> items, Function<T, Document> mapper) {
        if (items == null) {
            throw new SourceFailureException(source + " returned no document list");
        }
        if (items.size() > MAX_DOCUMENTS) {
            throw new SourceFailureException(source + " returned more than " + MAX_DOCUMENTS + " documents");
        }
        try {
            return items.stream().map(mapper).toList();
        } catch (SourceFailureException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw new SourceFailureException(
                    source + " returned a document that is missing a required field", exception);
        }
    }
}
