package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** El corte por ventana de disponibilidad no toca las consultas mientras está
 * apagado (SDD 18, D4). */
class SectionAvailabilityFilterTest {

  @Test
  void disabledAddsNothingToTheQueries() {
    SectionAvailabilityFilter filter = SectionAvailabilityFilter.disabled();

    assertThat(filter.andOpen()).isEmpty();
    assertThat(filter.orClosed()).isEmpty();
  }

  @Test
  void enabledExcludesClosedDocumentsReadingTheWindowsAgainstNow() {
    SectionAvailabilityFilter filter = new SectionAvailabilityFilter(true);

    assertThat(filter.andOpen()).startsWith(" and not (").contains("llm.rag_section_availability")
        .contains("now() < a.available_from or now() >= a.available_until");
    assertThat(filter.orClosed()).startsWith(" or (").contains("s.unit_section_id");
  }
}
