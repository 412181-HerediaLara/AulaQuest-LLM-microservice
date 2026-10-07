package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** Lo guardado sigue en BAJA/MEDIA/ALTA (CHECK de V60); en el cable viaja LOW/MEDIUM/HIGH. */
class ModerationSeverityWireTest {

    @Test
    void translatesStoredValuesToTheWire() {
        assertThat(ModerationSeverity.toWire("BAJA")).isEqualTo("LOW");
        assertThat(ModerationSeverity.toWire("MEDIA")).isEqualTo("MEDIUM");
        assertThat(ModerationSeverity.toWire("ALTA")).isEqualTo("HIGH");
    }

    /** PENDING has no severity: it stays null, never a made-up value. */
    @Test
    void nullStaysNull() {
        assertThat(ModerationSeverity.toWire(null)).isNull();
    }

    @Test
    void anUnknownStoredValueIsABugNotALowSeverity() {
        assertThatThrownBy(() -> ModerationSeverity.toWire("ENORME")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void everyValueHasItsWireName() {
        assertThat(ModerationSeverity.BAJA.wire()).isEqualTo("LOW");
        assertThat(ModerationSeverity.MEDIA.wire()).isEqualTo("MEDIUM");
        assertThat(ModerationSeverity.ALTA.wire()).isEqualTo("HIGH");
    }
}
