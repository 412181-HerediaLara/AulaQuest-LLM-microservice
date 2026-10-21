package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CourseAiModeServiceTest {

  private static final UUID COHORT = UUID.randomUUID();

  @Test
  void aCohortWithAiResolvesAiEnabled() {
    var service = new CourseAiModeService(id -> Optional.of(true));

    assertThat(service.modeOf(COHORT)).isEqualTo(CourseAiMode.AI_ENABLED);
    assertThat(service.modeOf(COHORT).allowsAiSpend()).isTrue();
  }

  @Test
  void aCohortWithoutAiResolvesNoAiAndNeverAllowsSpend() {
    var service = new CourseAiModeService(id -> Optional.of(false));

    assertThat(service.modeOf(COHORT)).isEqualTo(CourseAiMode.NO_AI);
    assertThat(service.modeOf(COHORT).allowsAiSpend()).isFalse();
  }

  @Test
  void noDataResolvesUnknownAndNeverAllowsSpend() {
    var service = new CourseAiModeService(id -> Optional.empty());

    assertThat(service.modeOf(COHORT)).isEqualTo(CourseAiMode.UNKNOWN);
    assertThat(service.modeOf(COHORT).allowsAiSpend()).isFalse();
  }

  @Test
  void aFailingSourceResolvesUnknownInsteadOfThrowing() {
    var service =
        new CourseAiModeService(
            id -> {
              throw new IllegalStateException("courses caído");
            });

    assertThat(service.modeOf(COHORT)).isEqualTo(CourseAiMode.UNKNOWN);
  }

  @Test
  void aMissingCohortResolvesUnknown() {
    var service = new CourseAiModeService(id -> Optional.of(true));

    assertThat(service.modeOf(null)).isEqualTo(CourseAiMode.UNKNOWN);
  }

  @Test
  void aNullOptionalIsTreatedAsNoData() {
    assertThat(CourseAiMode.fromEnabled(null)).isEqualTo(CourseAiMode.UNKNOWN);
  }

  @Test
  void aForcedCohortResolvesAiEnabledEvenWhenCoursesSaysNoAi() {
    var service = new CourseAiModeService(id -> Optional.of(false), COHORT.toString());

    assertThat(service.modeOf(COHORT)).isEqualTo(CourseAiMode.AI_ENABLED);
  }

  @Test
  void aForcedCohortResolvesAiEnabledWithoutAskingAFailingCourses() {
    var service =
        new CourseAiModeService(
            id -> {
              throw new IllegalStateException("courses caído");
            },
            COHORT.toString());

    assertThat(service.modeOf(COHORT)).isEqualTo(CourseAiMode.AI_ENABLED);
  }

  @Test
  void aCohortOutsideTheForcedListStillAsksCourses() {
    var service = new CourseAiModeService(id -> Optional.of(false), COHORT.toString());

    assertThat(service.modeOf(UUID.randomUUID())).isEqualTo(CourseAiMode.NO_AI);
  }

  @Test
  void theForcedListToleratesSpacesBlanksAndInvalidIds() {
    UUID other = UUID.randomUUID();
    var service =
        new CourseAiModeService(
            id -> Optional.empty(), " " + COHORT + " ,, no-es-uuid ," + other);

    assertThat(service.modeOf(COHORT)).isEqualTo(CourseAiMode.AI_ENABLED);
    assertThat(service.modeOf(other)).isEqualTo(CourseAiMode.AI_ENABLED);
    assertThat(service.modeOf(UUID.randomUUID())).isEqualTo(CourseAiMode.UNKNOWN);
  }

  @Test
  void aBlankOrNullForcedListForcesNothing() {
    assertThat(new CourseAiModeService(id -> Optional.empty(), "  ").modeOf(COHORT))
        .isEqualTo(CourseAiMode.UNKNOWN);
    assertThat(new CourseAiModeService(id -> Optional.empty(), null).modeOf(COHORT))
        .isEqualTo(CourseAiMode.UNKNOWN);
  }

  @Test
  void anAsteriskForcesEveryCohortWithoutAskingCourses() {
    var service =
        new CourseAiModeService(
            id -> {
              throw new IllegalStateException("courses caído");
            },
            " * ");

    assertThat(service.modeOf(COHORT)).isEqualTo(CourseAiMode.AI_ENABLED);
    assertThat(service.modeOf(UUID.randomUUID())).isEqualTo(CourseAiMode.AI_ENABLED);
    assertThat(service.modeOf(null)).isEqualTo(CourseAiMode.UNKNOWN);
  }

  @Test
  void aForcedListDoesNotTurnAMissingCohortIntoAi() {
    var service = new CourseAiModeService(id -> Optional.of(true), COHORT.toString());

    assertThat(service.modeOf(null)).isEqualTo(CourseAiMode.UNKNOWN);
  }

  @Test
  void forcesAiReportsOnlyTheForcedCohorts() {
    var listed = new CourseAiModeService(id -> Optional.of(false), COHORT.toString());
    var all = new CourseAiModeService(id -> Optional.of(false), "*");
    var none = new CourseAiModeService(id -> Optional.of(true));

    assertThat(listed.forcesAi(COHORT)).isTrue();
    assertThat(listed.forcesAi(UUID.randomUUID())).isFalse();
    assertThat(all.forcesAi(UUID.randomUUID())).isTrue();
    assertThat(all.forcesAi(null)).isFalse();
    assertThat(none.forcesAi(COHORT)).isFalse();
  }
}
