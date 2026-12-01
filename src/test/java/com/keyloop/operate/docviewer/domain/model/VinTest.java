package com.keyloop.operate.docviewer.domain.model;

import com.keyloop.operate.docviewer.domain.exception.InvalidVinException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class VinTest {

    @Test
    void acceptsASeventeenCharacterVin() {
        assertThat(Vin.parse("1HGCM82633A004352").value()).isEqualTo("1HGCM82633A004352");
    }

    @Test
    void normalizesCaseAndSurroundingSpaces() {
        assertThat(Vin.parse("  1hgcm82633a004352  ").value()).isEqualTo("1HGCM82633A004352");
    }

    @Test
    void acceptsALowercaseVin() {
        assertThat(Vin.parse("1hgcm82633a004352").value()).isEqualTo("1HGCM82633A004352");
    }

    @Test
    void trimsLeadingAndTrailingWhitespace() {
        assertThat(Vin.parse("  1HGCM82633A004352  ").value()).isEqualTo("1HGCM82633A004352");
    }

    @Test
    void rejectsNullBlankShortAndForbiddenCharacters() {
        assertThatThrownBy(() -> Vin.parse(null)).isInstanceOf(InvalidVinException.class);
        assertThatThrownBy(() -> Vin.parse("")).isInstanceOf(InvalidVinException.class);
        assertThatThrownBy(() -> Vin.parse("   ")).isInstanceOf(InvalidVinException.class);
        assertThatThrownBy(() -> new Vin(null)).isInstanceOf(InvalidVinException.class);
        assertThatThrownBy(() -> Vin.parse("1HGCM82633A00435")).isInstanceOf(InvalidVinException.class);
        assertThatThrownBy(() -> Vin.parse("1HGCM82633A0043521")).isInstanceOf(InvalidVinException.class);
        assertThatThrownBy(() -> Vin.parse("1HGCM82633A00435I")).isInstanceOf(InvalidVinException.class);
        assertThatThrownBy(() -> Vin.parse("1HGCM82633A00435O")).isInstanceOf(InvalidVinException.class);
        assertThatThrownBy(() -> Vin.parse("1HGCM82633A00435Q")).isInstanceOf(InvalidVinException.class);
        assertThatThrownBy(() -> Vin.parse("1HGCM82633A00435-")).isInstanceOf(InvalidVinException.class);
    }

    @Test
    void rejectionDoesNotEchoTheRejectedText() {
        assertThatThrownBy(() -> Vin.parse("not-a-vin"))
                .isInstanceOf(InvalidVinException.class)
                .hasMessageNotContaining("not-a-vin");
    }
}
