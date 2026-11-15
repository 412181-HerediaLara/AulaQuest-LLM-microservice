package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Regla de la ventana de disponibilidad de una sección (SDD 18): desde
 * inclusivo, hasta exclusivo y extremos nulos sin límite. */
class SectionAvailabilityWindowTest {
  private static final UUID COHORT = UUID.randomUUID();
  private static final UUID SECTION = UUID.randomUUID();
  private static final Instant FROM = Instant.parse("2026-11-15T10:00:00Z");
  private static final Instant UNTIL = Instant.parse("2026-11-15T10:02:00Z");
  private static final Instant CHANGED = Instant.parse("2026-11-15T09:00:00Z");

  private static SectionAvailabilityWindow window(Instant from, Instant until) {
    return new SectionAvailabilityWindow(COHORT, SECTION, from, until, CHANGED);
  }

  @Test
  void isClosedBeforeTheOpeningAndOpenFromItsExactInstant() {
    SectionAvailabilityWindow window = window(FROM, UNTIL);

    assertThat(window.isOpenAt(FROM.minusNanos(1))).isFalse();
    assertThat(window.isOpenAt(FROM)).isTrue();
    assertThat(window.isOpenAt(FROM.plusSeconds(60))).isTrue();
  }

  @Test
  void isOpenUntilTheInstantBeforeTheClosingAndClosedFromItsExactInstant() {
    SectionAvailabilityWindow window = window(FROM, UNTIL);

    assertThat(window.isOpenAt(UNTIL.minusNanos(1))).isTrue();
    assertThat(window.isOpenAt(UNTIL)).isFalse();
    assertThat(window.isOpenAt(UNTIL.plusSeconds(1))).isFalse();
  }

  @Test
  void aMissingEndDoesNotLimitThatSide() {
    assertThat(window(null, UNTIL).isOpenAt(Instant.EPOCH)).isTrue();
    assertThat(window(null, UNTIL).isOpenAt(UNTIL)).isFalse();
    assertThat(window(FROM, null).isOpenAt(Instant.parse("2099-01-01T00:00:00Z"))).isTrue();
    assertThat(window(FROM, null).isOpenAt(FROM.minusSeconds(1))).isFalse();
  }

  @Test
  void withoutEndsItIsUnboundedAndAlwaysOpen() {
    SectionAvailabilityWindow none = window(null, null);

    assertThat(none.isUnbounded()).isTrue();
    assertThat(none.isOpenAt(Instant.EPOCH)).isTrue();
    assertThat(window(FROM, null).isUnbounded()).isFalse();
    assertThat(window(null, UNTIL).isUnbounded()).isFalse();
  }

  @Test
  void rejectsAnEmptyOrInvertedWindow() {
    assertThatThrownBy(() -> window(FROM, FROM)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> window(UNTIL, FROM)).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void requiresCohortSectionAndChangeInstant() {
    assertThatThrownBy(() -> new SectionAvailabilityWindow(null, SECTION, FROM, UNTIL, CHANGED))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new SectionAvailabilityWindow(COHORT, null, FROM, UNTIL, CHANGED))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new SectionAvailabilityWindow(COHORT, SECTION, FROM, UNTIL, null))
        .isInstanceOf(NullPointerException.class);
  }
}
