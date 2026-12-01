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

    public static final int MAX_TEXT_LENGTH = 500;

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
        if (value.length() > MAX_TEXT_LENGTH) {
            throw new IllegalArgumentException(field + " exceeds " + MAX_TEXT_LENGTH + " characters");
        }
        if (containsControl(value)) {
            throw new IllegalArgumentException(field + " contains a control character");
        }
        return value;
    }

    private static boolean containsControl(String value) {
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (character <= 0x1F || character == 0x7F) {
                return true;
            }
        }
        return false;
    }
}
