package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiEnabledPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CourseAiModeServiceTest {

  private static final UUID COHORT = UUID.randomUUID();

  private static CourseAiEnabledPort fixed(boolean aiEnabled, String calibrationStatus) {
    return new CourseAiEnabledPort() {
      @Override
      public Optional<Boolean> findAiEnabled(UUID courseCohortId) {
        return Optional.of(aiEnabled);
      }

      @Override
      public Optional<CourseAiStatus> findStatus(UUID courseCohortId) {
        return Optional.of(new CourseAiStatus(aiEnabled, calibrationStatus));
      }
    };
  }

  private static CourseAiEnabledPort empty() {
    return new CourseAiEnabledPort() {
      @Override
      public Optional<Boolean> findAiEnabled(UUID courseCohortId) {
        return Optional.empty();
      }

      @Override
      public Optional<CourseAiStatus> findStatus(UUID courseCohortId) {
        return Optional.empty();
      }
    };
  }

  @Test
  void aCohortWithAiAndApprovedCalibrationResolvesAiEnabled() {
    var port = fixed(true, "APPROVED");
    assertThat(port.findAiEnabled(COHORT)).contains(true);
    var service = new CourseAiModeService(port);

    assertThat(service.modeOf(COHORT)).isEqualTo(CourseAiMode.AI_ENABLED);
    assertThat(service.modeOf(COHORT).allowsAiSpend()).isTrue();
  }

  @Test
  void defaultServiceWithoutStrictFlagAllowsAiForPendingCohort() {
    var service = new CourseAiModeService(fixed(true, "PENDING"));

    // Sin flag activo (default false), la intención del docente preserva AI_ENABLED
    // para habilitar autoría de consignas y armado de rúbricas antes de calibrar.
    assertThat(service.modeOf(COHORT)).isEqualTo(CourseAiMode.AI_ENABLED);
    assertThat(service.modeOf(COHORT).allowsAiSpend()).isTrue();
  }

  @Test
  void strictServiceRequiresApprovedCalibrationForAiEnabled() {
    var service = new CourseAiModeService(fixed(true, "PENDING"), true);
    assertThat(service.modeOf(COHORT)).isEqualTo(CourseAiMode.NO_AI);
    assertThat(service.modeOf(COHORT).allowsAiSpend()).isFalse();

    var rejectedService = new CourseAiModeService(fixed(true, "REJECTED"), true);
    assertThat(rejectedService.modeOf(COHORT)).isEqualTo(CourseAiMode.NO_AI);

    var approvedService = new CourseAiModeService(fixed(true, "APPROVED"), true);
    assertThat(approvedService.modeOf(COHORT)).isEqualTo(CourseAiMode.AI_ENABLED);
  }

  @Test
  void aCohortWithoutAiResolvesNoAiAndNeverAllowsSpend() {
    var service = new CourseAiModeService(fixed(false, "APPROVED"));

    assertThat(service.modeOf(COHORT)).isEqualTo(CourseAiMode.NO_AI);
    assertThat(service.modeOf(COHORT).allowsAiSpend()).isFalse();
  }

  @Test
  void noDataResolvesUnknownAndNeverAllowsSpend() {
    var port = empty();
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
    var service = new CourseAiModeService(fixed(true, "APPROVED"));

    assertThat(service.modeOf(null)).isEqualTo(CourseAiMode.UNKNOWN);
  }

  @Test
  void nullStatusFromPortResolvesUnknown() {
    CourseAiEnabledPort nullStatusPort = new CourseAiEnabledPort() {
      @Override
      public Optional<Boolean> findAiEnabled(UUID id) {
        return Optional.of(true);
      }

      @Override
      public Optional<CourseAiStatus> findStatus(UUID id) {
        return null;
      }
    };
    var service = new CourseAiModeService(nullStatusPort);
    assertThat(service.modeOf(COHORT)).isEqualTo(CourseAiMode.UNKNOWN);
  }

  @Test
  void aNullOptionalIsTreatedAsNoData() {
    assertThat(CourseAiMode.fromEnabled(null)).isEqualTo(CourseAiMode.UNKNOWN);
    assertThat(CourseAiMode.fromEnabled(Optional.empty())).isEqualTo(CourseAiMode.UNKNOWN);
    assertThat(CourseAiMode.fromCohortState(null, "APPROVED")).isEqualTo(CourseAiMode.UNKNOWN);
    assertThat(CourseAiMode.fromCohortState(Optional.empty(), "APPROVED")).isEqualTo(CourseAiMode.UNKNOWN);
  }

  @Test
  void fromEnabledTranslatesBooleanToAiMode() {
    assertThat(CourseAiMode.fromEnabled(Optional.of(true))).isEqualTo(CourseAiMode.AI_ENABLED);
    assertThat(CourseAiMode.fromEnabled(Optional.of(false))).isEqualTo(CourseAiMode.NO_AI);
  }

  @Test
  void fromCohortStateRequiresBothAiEnabledAndApprovedStatus() {
    assertThat(CourseAiMode.fromCohortState(Optional.of(false), "APPROVED")).isEqualTo(CourseAiMode.NO_AI);
    assertThat(CourseAiMode.fromCohortState(Optional.of(true), null)).isEqualTo(CourseAiMode.NO_AI);
    assertThat(CourseAiMode.fromCohortState(Optional.of(true), "PENDING")).isEqualTo(CourseAiMode.NO_AI);
    assertThat(CourseAiMode.fromCohortState(Optional.of(true), "REJECTED")).isEqualTo(CourseAiMode.NO_AI);
    assertThat(CourseAiMode.fromCohortState(Optional.of(true), "APPROVED")).isEqualTo(CourseAiMode.AI_ENABLED);
    assertThat(CourseAiMode.fromCohortState(Optional.of(true), "approved")).isEqualTo(CourseAiMode.AI_ENABLED);
  }

  @Test
  void allowsAiSpendOnlyForAiEnabled() {
    assertThat(CourseAiMode.AI_ENABLED.allowsAiSpend()).isTrue();
    assertThat(CourseAiMode.NO_AI.allowsAiSpend()).isFalse();
    assertThat(CourseAiMode.UNKNOWN.allowsAiSpend()).isFalse();
  }

  @Test
  void courseAiModeValuesEnum() {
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
  void legacyPortOnlyImplementingFindAiEnabledDefaultsToUnknownCalibration() {
    CourseAiEnabledPort legacyPort = id -> Optional.of(true);
    Optional<CourseAiEnabledPort.CourseAiStatus> status = legacyPort.findStatus(COHORT);

    assertThat(status).isPresent();
    assertThat(status.get().aiEnabled()).isTrue();
    assertThat(status.get().calibrationStatus()).isEqualTo("UNKNOWN");
    assertThat(status.get().isEffective()).isFalse();

    var serviceDefault = new CourseAiModeService(legacyPort);
    assertThat(serviceDefault.modeOf(COHORT)).isEqualTo(CourseAiMode.AI_ENABLED);

    var serviceStrict = new CourseAiModeService(legacyPort, true);
    assertThat(serviceStrict.modeOf(COHORT)).isEqualTo(CourseAiMode.NO_AI);
  }

  @Test
  void legacyPortWithEmptyReturnsEmptyStatus() {
    CourseAiEnabledPort emptyPort = id -> Optional.empty();
    assertThat(emptyPort.findStatus(COHORT)).isEmpty();

    CourseAiEnabledPort nullPort = id -> null;
    assertThat(nullPort.findStatus(COHORT)).isEmpty();
  }
}
