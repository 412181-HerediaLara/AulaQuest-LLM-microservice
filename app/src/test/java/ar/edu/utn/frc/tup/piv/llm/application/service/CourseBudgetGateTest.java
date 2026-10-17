package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CourseBudgetEntry;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiConsumptionQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiModePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** La compuerta de la bolsa del curso: cuándo corta y cuándo nunca lo hace (US #7901). */
class CourseBudgetGateTest {
  private final UUID course = UUID.randomUUID();
  private final CourseAiModePort modes = mock(CourseAiModePort.class);
  private final CourseBudgetPort budgets = mock(CourseBudgetPort.class);
  private final AiConsumptionQueryPort consumption = mock(AiConsumptionQueryPort.class);
  private final CourseBudgetGate on = new CourseBudgetGate(modes, budgets, consumption, true);

  private void totalOf(String usd) {
    when(budgets.latestBudget(course))
        .thenReturn(
            Optional.of(
                new CourseBudgetEntry(
                    UUID.randomUUID(), course, 1, new BigDecimal(usd), UUID.randomUUID(),
                    Instant.now())));
  }

  private void spent(String usd) {
    when(consumption.consumedInCourse(course, true)).thenReturn(new BigDecimal(usd));
  }

  @Test
  void aCourseThatSpentLessThanItsTotalIsNotExhausted() {
    when(modes.modeOf(course)).thenReturn(CourseAiMode.AI_ENABLED);
    totalOf("1.0000");
    spent("0.9999");

    assertThat(on.exhausted(course)).isFalse();
  }

  @Test
  void aCourseThatSpentItsWholeTotalIsExhausted() {
    when(modes.modeOf(course)).thenReturn(CourseAiMode.AI_ENABLED);
    totalOf("1.0000");
    spent("1.0000");

    assertThat(on.exhausted(course)).isTrue();
  }

  @Test
  void aCourseThatSpentMoreThanItsTotalIsExhausted() {
    when(modes.modeOf(course)).thenReturn(CourseAiMode.UNKNOWN);
    totalOf("0.0100");
    spent("0.5000");

    assertThat(on.exhausted(course)).as("sin dato de IA se aplica igual").isTrue();
  }

  @Test
  void aTotalOfZeroIsAnExplicitEmptyBudget() {
    when(modes.modeOf(course)).thenReturn(CourseAiMode.AI_ENABLED);
    totalOf("0.0000");
    spent("0.0000");

    assertThat(on.exhausted(course)).isTrue();
  }

  @Test
  void aCourseWithoutAFixedTotalHasNoCeiling() {
    when(modes.modeOf(course)).thenReturn(CourseAiMode.AI_ENABLED);
    when(budgets.latestBudget(course)).thenReturn(Optional.empty());

    assertThat(on.exhausted(course)).isFalse();
    verify(consumption, never()).consumedInCourse(any(), anyBoolean());
  }

  @Test
  void aCourseWithoutAiIsNeverCutAndNothingIsConsulted() {
    when(modes.modeOf(course)).thenReturn(CourseAiMode.NO_AI);

    assertThat(on.exhausted(course)).isFalse();
    verifyNoInteractions(budgets, consumption);
  }

  @Test
  void withTheSwitchOffNothingIsConsultedEvenWithASpentBudget() {
    var off = new CourseBudgetGate(modes, budgets, consumption, false);

    assertThat(off.exhausted(course)).isFalse();
    verifyNoInteractions(modes, budgets, consumption);
  }

  @Test
  void theDisabledGateNeverCutsAndNeverFails() {
    assertThat(CourseBudgetGate.disabled().exhausted(course)).isFalse();
    assertThat(CourseBudgetGate.disabled().exhausted(null)).isFalse();
  }

  @Test
  void aFailureReadingTheBudgetNeverLosesTheAttempt() {
    when(modes.modeOf(course)).thenReturn(CourseAiMode.AI_ENABLED);
    when(budgets.latestBudget(course)).thenThrow(new IllegalStateException("db caída"));

    assertThat(on.exhausted(course)).isFalse();
  }

  @Test
  void aFailureReadingTheConsumptionNeverLosesTheAttempt() {
    when(modes.modeOf(course)).thenReturn(CourseAiMode.AI_ENABLED);
    totalOf("1.0000");
    when(consumption.consumedInCourse(course, true)).thenThrow(new IllegalStateException("db caída"));

    assertThat(on.exhausted(course)).isFalse();
  }

  @Test
  void anAttemptWithoutCourseIsNeverCut() {
    assertThat(on.exhausted(null)).isFalse();
    verifyNoInteractions(modes, budgets, consumption);
  }
}
