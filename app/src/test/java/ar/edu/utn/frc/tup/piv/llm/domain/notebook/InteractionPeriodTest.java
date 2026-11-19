package ar.edu.utn.frc.tup.piv.llm.domain.notebook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;

/** Cada período empieza y se restablece a las 00:00 de la zona del curso. */
class InteractionPeriodTest {
  private static final ZoneId CORDOBA = ZoneId.of("America/Argentina/Cordoba");
  /** Miércoles. */
  private static final LocalDate TODAY = LocalDate.of(2026, 11, 18);

  @Test
  void aDayStartsTodayAndResetsTomorrowAtMidnight() {
    assertThat(InteractionPeriod.DAILY.start(TODAY)).isEqualTo(TODAY);
    assertThat(InteractionPeriod.DAILY.nextReset(TODAY, CORDOBA).toString())
        .isEqualTo("2026-11-19T00:00-03:00[America/Argentina/Cordoba]");
  }

  @Test
  void aWeekStartsOnMondayAndResetsTheNextMonday() {
    assertThat(InteractionPeriod.WEEKLY.start(TODAY)).isEqualTo(LocalDate.of(2026, 11, 16));
    assertThat(InteractionPeriod.WEEKLY.start(LocalDate.of(2026, 11, 16))).isEqualTo(LocalDate.of(2026, 11, 16));
    assertThat(InteractionPeriod.WEEKLY.nextReset(TODAY, CORDOBA).toLocalDate()).isEqualTo(LocalDate.of(2026, 11, 23));
  }

  @Test
  void aMonthStartsOnTheFirstAndResetsTheNextFirst() {
    assertThat(InteractionPeriod.MONTHLY.start(TODAY)).isEqualTo(LocalDate.of(2026, 11, 1));
    assertThat(InteractionPeriod.MONTHLY.nextReset(LocalDate.of(2026, 12, 31), CORDOBA).toLocalDate())
        .isEqualTo(LocalDate.of(2027, 1, 1));
  }

  @Test
  void theRuleTakesOnlyWhatTheTeacherSet() {
    var rule = new NotebookInteractionRule(40, InteractionPeriod.DAILY);

    assertThat(rule.overriddenBy(null)).isSameAs(rule);
    assertThat(rule.overriddenBy(NotebookInteractionRule.Overrides.NONE)).isEqualTo(rule);
    assertThat(rule.overriddenBy(new NotebookInteractionRule.Overrides(5, null)))
        .isEqualTo(new NotebookInteractionRule(5, InteractionPeriod.DAILY));
    assertThat(rule.overriddenBy(new NotebookInteractionRule.Overrides(null, InteractionPeriod.WEEKLY)))
        .isEqualTo(new NotebookInteractionRule(40, InteractionPeriod.WEEKLY));
    assertThatThrownBy(() -> new NotebookInteractionRule(0, InteractionPeriod.DAILY))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new NotebookInteractionRule.Overrides(-1, null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void theCoursePolicyCombinesFilesAndInteractions() {
    var policy = new NotebookCoursePolicy(new NotebookFileLimits(10, 2),
        new NotebookInteractionRule(40, InteractionPeriod.DAILY));

    assertThat(policy.overriddenBy(null)).isSameAs(policy);
    assertThat(policy.overriddenBy(new NotebookCoursePolicy.Overrides(new NotebookFileLimits.Overrides(null, 5),
        new NotebookInteractionRule.Overrides(3, null))))
        .isEqualTo(new NotebookCoursePolicy(new NotebookFileLimits(10, 5),
            new NotebookInteractionRule(3, InteractionPeriod.DAILY)));
  }
}
