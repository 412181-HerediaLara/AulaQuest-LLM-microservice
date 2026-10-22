package ar.edu.utn.frc.tup.piv.llm.domain.consumption;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CourseConsumptionQueryTest {
  @Test
  void scopeCannotBeGlobalAndRangeIsBoundedInclusively() {
    var start = LocalDate.of(2026, 1, 1);
    var filter = new ConsumptionFilter(start, start.plusDays(365), false);
    assertThat(new CourseConsumptionQuery(UUID.randomUUID(), filter, " FAKE ", AiCallDomain.TUTOR).provider())
        .isEqualTo("fake");
    assertThatThrownBy(() -> new CourseConsumptionQuery(null, filter, null, null)).isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new CourseConsumptionQuery(UUID.randomUUID(), null, null, null))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new CourseConsumptionQuery(UUID.randomUUID(),
        new ConsumptionFilter(start, start.plusDays(366), true), null, null))
        .isInstanceOf(InvalidConsumptionParameterException.class);
  }

  @Test
  void optionalProviderAndDomainAreValidatedWithoutGuessingAliases() {
    var date = LocalDate.of(2026, 10, 1);
    var filter = new ConsumptionFilter(date, date, true);
    assertThat(new CourseConsumptionQuery(UUID.randomUUID(), filter, null, null).provider()).isNull();
    assertThat(new CourseConsumptionQuery(UUID.randomUUID(), filter, " ", null).provider()).isNull();
    assertThatThrownBy(() -> new CourseConsumptionQuery(UUID.randomUUID(), filter, "';DROP", null))
        .isInstanceOf(InvalidConsumptionParameterException.class);
    assertThat(CourseConsumptionQuery.parseDomain(null)).isNull();
    assertThat(CourseConsumptionQuery.parseDomain(" ")).isNull();
    assertThat(CourseConsumptionQuery.parseDomain("rag")).isEqualTo(AiCallDomain.RAG);
    assertThatThrownBy(() -> CourseConsumptionQuery.parseDomain("made-up")).isInstanceOf(InvalidConsumptionParameterException.class);
  }
}
