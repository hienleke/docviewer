package com.keyloop.operate.docviewer.domain.model;

import java.time.Instant;
import java.util.Objects;

/**
 * One document in the unified list. {@code source} identifies which system it came from.
 */
public record Document(
        String id,
        String name,
        String type,
        Instant createdAt,
        String reference,
        DocumentSource source) {

    public Document {
        id = required(id, "id");
        name = required(name, "name");
        type = required(type, "type");
        reference = required(reference, "reference");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(source, "source");
    }

    public Document withSource(DocumentSource source) {
        Objects.requireNonNull(source, "source");
        if (this.source == source) {
            return this;
        }
        return new Document(id, name, type, createdAt, reference, source);
    }

    private static String required(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " is required");
        }
        return value;
    }
}
