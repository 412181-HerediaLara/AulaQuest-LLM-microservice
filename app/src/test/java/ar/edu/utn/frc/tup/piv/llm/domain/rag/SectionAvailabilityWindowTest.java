package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Invariantes de la ventana de disponibilidad de una sección (SDD 18). La regla
 * de apertura y cierre vive en el SQL de {@code SectionAvailabilityFilter}. */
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
