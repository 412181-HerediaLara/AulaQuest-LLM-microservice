package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiEnabledPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CourseAiModeServiceTest {

  private static final UUID COHORT = UUID.randomUUID();

  @Test
  void aCohortWithAiAndApprovedCalibrationResolvesAiEnabled() {
    var port = CourseAiEnabledPort.fixed(true, "APPROVED");
    assertThat(port.findAiEnabled(COHORT)).contains(true);
    var service = new CourseAiModeService(port);

    assertThat(service.modeOf(COHORT)).isEqualTo(CourseAiMode.AI_ENABLED);
    assertThat(service.modeOf(COHORT).allowsAiSpend()).isTrue();
  }

  @Test
  void aCohortWithAiAndPendingCalibrationResolvesNoAi() {
    var service = new CourseAiModeService(CourseAiEnabledPort.fixed(true, "PENDING"));

    assertThat(service.modeOf(COHORT)).isEqualTo(CourseAiMode.NO_AI);
    assertThat(service.modeOf(COHORT).allowsAiSpend()).isFalse();
  }

  @Test
  void aCohortWithAiAndRejectedCalibrationResolvesNoAi() {
    var service = new CourseAiModeService(CourseAiEnabledPort.fixed(true, "REJECTED"));

    assertThat(service.modeOf(COHORT)).isEqualTo(CourseAiMode.NO_AI);
  }

  @Test
  void aCohortWithoutAiResolvesNoAiAndNeverAllowsSpend() {
    var service = new CourseAiModeService(CourseAiEnabledPort.fixed(false, "APPROVED"));

    assertThat(service.modeOf(COHORT)).isEqualTo(CourseAiMode.NO_AI);
    assertThat(service.modeOf(COHORT).allowsAiSpend()).isFalse();
  }

  @Test
  void noDataResolvesUnknownAndNeverAllowsSpend() {
    var port = CourseAiEnabledPort.empty();
    assertThat(port.findAiEnabled(COHORT)).isEmpty();
    var service = new CourseAiModeService(port);

    assertThat(service.modeOf(COHORT)).isEqualTo(CourseAiMode.UNKNOWN);
    assertThat(service.modeOf(COHORT).allowsAiSpend()).isFalse();
  }

  @Test
  void aFailingSourceResolvesUnknownInsteadOfThrowing() {
    CourseAiEnabledPort failing = new CourseAiEnabledPort() {
      @Override
      public Optional<Boolean> findAiEnabled(UUID courseCohortId) {
        throw new IllegalStateException("courses caído");
      }

      @Override
      public Optional<CourseAiStatus> findStatus(UUID courseCohortId) {
        throw new IllegalStateException("courses caído");
      }
    };
    var service = new CourseAiModeService(failing);

    assertThat(service.modeOf(COHORT)).isEqualTo(CourseAiMode.UNKNOWN);
  }

  @Test
  void aMissingCohortResolvesUnknown() {
    var service = new CourseAiModeService(CourseAiEnabledPort.fixed(true, "APPROVED"));

    assertThat(service.modeOf(null)).isEqualTo(CourseAiMode.UNKNOWN);
  }

  @Test
  void aNullOptionalIsTreatedAsNoData() {
    assertThat(CourseAiMode.fromEnabled(null)).isEqualTo(CourseAiMode.UNKNOWN);
    assertThat(CourseAiMode.fromEnabled(Optional.empty())).isEqualTo(CourseAiMode.UNKNOWN);
    assertThat(CourseAiMode.fromEnabled(Optional.of(true))).isEqualTo(CourseAiMode.AI_ENABLED);
    assertThat(CourseAiMode.fromEnabled(Optional.of(false))).isEqualTo(CourseAiMode.NO_AI);

    assertThat(CourseAiMode.fromCohortState(null, "APPROVED")).isEqualTo(CourseAiMode.UNKNOWN);
    assertThat(CourseAiMode.fromCohortState(Optional.empty(), "APPROVED")).isEqualTo(CourseAiMode.UNKNOWN);
    assertThat(CourseAiMode.fromCohortState(Optional.of(false), "APPROVED")).isEqualTo(CourseAiMode.NO_AI);
    assertThat(CourseAiMode.fromCohortState(Optional.of(true), null)).isEqualTo(CourseAiMode.NO_AI);
    assertThat(CourseAiMode.fromCohortState(Optional.of(true), "PENDING")).isEqualTo(CourseAiMode.NO_AI);
    assertThat(CourseAiMode.fromCohortState(Optional.of(true), "APPROVED")).isEqualTo(CourseAiMode.AI_ENABLED);

    assertThat(CourseAiMode.AI_ENABLED.allowsAiSpend()).isTrue();
    assertThat(CourseAiMode.NO_AI.allowsAiSpend()).isFalse();
    assertThat(CourseAiMode.UNKNOWN.allowsAiSpend()).isFalse();
    assertThat(CourseAiMode.values()).containsExactly(
        CourseAiMode.AI_ENABLED, CourseAiMode.NO_AI, CourseAiMode.UNKNOWN);
  }

  @Test
  void courseAiStatusRecordEvaluatesEffectiveness() {
    var statusApproved = new CourseAiEnabledPort.CourseAiStatus(true, "APPROVED");
    assertThat(statusApproved.isEffective()).isTrue();

    var statusPending = new CourseAiEnabledPort.CourseAiStatus(true, "PENDING");
    assertThat(statusPending.isEffective()).isFalse();

    var statusDisabled = new CourseAiEnabledPort.CourseAiStatus(false, "APPROVED");
    assertThat(statusDisabled.isEffective()).isFalse();
  }

  @Test
  void legacyPortOnlyImplementingFindAiEnabledDefaultsToUnknownCalibrationAndNoAi() {
    CourseAiEnabledPort legacyPort = id -> Optional.of(true);
    Optional<CourseAiEnabledPort.CourseAiStatus> status = legacyPort.findStatus(COHORT);

    assertThat(status).isPresent();
    assertThat(status.get().aiEnabled()).isTrue();
    assertThat(status.get().calibrationStatus()).isEqualTo("UNKNOWN");
    assertThat(status.get().isEffective()).isFalse();

    var service = new CourseAiModeService(legacyPort);
    assertThat(service.modeOf(COHORT)).isEqualTo(CourseAiMode.NO_AI);
  }

  @Test
  void legacyPortWithEmptyReturnsEmptyStatus() {
    CourseAiEnabledPort emptyPort = id -> Optional.empty();
    assertThat(emptyPort.findStatus(COHORT)).isEmpty();

    CourseAiEnabledPort nullPort = id -> null;
    assertThat(nullPort.findStatus(COHORT)).isEmpty();
  }
}
