package ar.edu.utn.frc.tup.piv.llm.domain.notebook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;

/** Lo que fija el ADMIN siempre queda dentro de los techos de los docentes. */
class NotebookInstitutionPolicyTest {
  private static final long MB = NotebookFileLimits.BYTES_PER_MB;
  static final Map<InteractionPeriod, Integer> CEILINGS =
      Map.of(InteractionPeriod.DAILY, 200, InteractionPeriod.WEEKLY, 1000, InteractionPeriod.MONTHLY, 3000);
  static final Map<InteractionPeriod, Integer> DEFAULTS =
      Map.of(InteractionPeriod.DAILY, 40, InteractionPeriod.WEEKLY, 200, InteractionPeriod.MONTHLY, 800);

  static NotebookInstitutionPolicy.Bounds bounds() {
    return new NotebookInstitutionPolicy.Bounds(new NotebookFileLimits(24 * MB, 50), CEILINGS, DEFAULTS);
  }

  static NotebookCoursePolicy defaults(int limit, InteractionPeriod period) {
    return new NotebookCoursePolicy(new NotebookFileLimits(20 * MB, 10), new NotebookInteractionRule(limit, period));
  }

  private static NotebookInstitutionPolicy policy(NotebookCoursePolicy defaults, NotebookResetTime reset, long price) {
    return new NotebookInstitutionPolicy(new NotebookInstitutionPolicy.Switches(true, false), defaults, reset,
        bounds(), price);
  }

  @Test
  void itKeepsWhatTheAdminChose() {
    var policy = policy(defaults(200, InteractionPeriod.WEEKLY), new NotebookResetTime(1, 0, 0), 50);

    assertThat(policy.questionPriceCredits()).isEqualTo(50);
    assertThat(policy.bounds().interactionCeilings()).containsEntry(InteractionPeriod.WEEKLY, 1000);
    assertThat(policy.bounds().admits(defaults(1000, InteractionPeriod.WEEKLY))).isTrue();
    assertThat(policy.bounds().admits(defaults(1001, InteractionPeriod.WEEKLY))).isFalse();
  }

  @Test
  void aNegativePriceOrValuesAboveTheCeilingsAreRejected() {
    var reset = new NotebookResetTime(1, 0, 0);
    assertThatThrownBy(() -> policy(defaults(200, InteractionPeriod.WEEKLY), reset, -1))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> policy(defaults(1001, InteractionPeriod.WEEKLY), reset, 0))
        .isInstanceOf(IllegalArgumentException.class);
    var tooManyFiles = new NotebookCoursePolicy(new NotebookFileLimits(MB, 51),
        new NotebookInteractionRule(1, InteractionPeriod.WEEKLY));
    assertThatThrownBy(() -> policy(tooManyFiles, reset, 0)).isInstanceOf(IllegalArgumentException.class);
    var tooBig = new NotebookCoursePolicy(new NotebookFileLimits(25 * MB, 1),
        new NotebookInteractionRule(1, InteractionPeriod.WEEKLY));
    assertThatThrownBy(() -> policy(tooBig, reset, 0)).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void theResetDayHasToFitThePeriod() {
    assertThatThrownBy(() -> policy(defaults(40, InteractionPeriod.DAILY), new NotebookResetTime(1, 0, 0), 0))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void boundsNeedEveryPeriodAndDefaultsBelowTheCeilings() {
    var files = new NotebookFileLimits(MB, 1);
    assertThatThrownBy(() -> new NotebookInstitutionPolicy.Bounds(files, Map.of(InteractionPeriod.DAILY, 1), DEFAULTS))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new NotebookInstitutionPolicy.Bounds(files, CEILINGS,
        Map.of(InteractionPeriod.DAILY, 201, InteractionPeriod.WEEKLY, 1, InteractionPeriod.MONTHLY, 1)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new NotebookInstitutionPolicy.Bounds(files, CEILINGS,
        Map.of(InteractionPeriod.DAILY, 0, InteractionPeriod.WEEKLY, 1, InteractionPeriod.MONTHLY, 1)))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
