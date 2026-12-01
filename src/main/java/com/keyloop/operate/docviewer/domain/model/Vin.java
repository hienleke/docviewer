package com.keyloop.operate.docviewer.domain.model;

import com.keyloop.operate.docviewer.domain.exception.InvalidVinException;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * A 17-character vehicle identification number. Letters are stored in upper
 * case.
 */
public record Vin(String value) {

    private static final Pattern VALID = Pattern.compile("^[A-HJ-NPR-Z0-9]{17}$");

    public Vin {
        if (value == null || !VALID.matcher(value).matches()) {
            throw new InvalidVinException();
        }
    }

    public static Vin parse(String raw) {
        if (raw == null) {
            throw new InvalidVinException();
        }
        return new Vin(raw.trim().toUpperCase(Locale.ROOT));
    }
}
