package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseCalibrationPermissionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationDependencyUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiDisabledException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseCohortNotFoundException;
import java.util.UUID;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** Permiso de calibración: los cuatro estados y su traducción a excepciones. */
class CourseAiGuardCalibrationTest {

  private static final UUID COHORT = UUID.randomUUID();

  private static CourseAiGuard guard(CalibrationPermission permission) {
    return new CourseAiGuard(id -> CourseAiMode.NO_AI, id -> permission);
  }

  @Test
  void allowedDoesNotThrow() {
    guard(CalibrationPermission.ALLOWED)
        .requireCalibration(COHORT, AiCallDomain.PLATFORM);
  }

  @Test
  void deniedIsAnAiDisabledConflict() {
    assertThatThrownBy(() -> guard(CalibrationPermission.DENIED)
        .requireCalibration(COHORT, AiCallDomain.PLATFORM))
        .isInstanceOf(CourseAiDisabledException.class);
  }

  @Test
  void notFoundIsItsOwnException() {
    assertThatThrownBy(() -> guard(CalibrationPermission.NOT_FOUND)
        .requireCalibration(COHORT, AiCallDomain.PLATFORM))
        .isInstanceOf(CourseCohortNotFoundException.class)
        .satisfies(error -> assertThat(
            ((CourseCohortNotFoundException) error).courseCohortId()).isEqualTo(COHORT));
  }

  @Test
  void unavailableIsADependencyException() {
    assertThatThrownBy(() -> guard(CalibrationPermission.UNAVAILABLE)
        .requireCalibration(COHORT, AiCallDomain.PLATFORM))
        .isInstanceOf(CalibrationDependencyUnavailableException.class)
        .satisfies(error -> assertThat(
            ((CalibrationDependencyUnavailableException) error).courseCohortId())
            .isEqualTo(COHORT));
  }

  @Test
  void aNullCohortIsUnavailable() {
    assertThat(guard(CalibrationPermission.ALLOWED).calibrationPermission(null))
        .isEqualTo(CalibrationPermission.UNAVAILABLE);
  }

  @Test
  void aFailingPortIsUnavailable() {
    CourseCalibrationPermissionPort failing = id -> {
      throw new IllegalStateException("Cursos caído");
    };
    var guard = new CourseAiGuard(id -> CourseAiMode.AI_ENABLED, failing);

    assertThat(guard.calibrationPermission(COHORT))
        .isEqualTo(CalibrationPermission.UNAVAILABLE);
  }

  @Test
  void theLegacyConstructorDeniesCalibration() {
    var guard = new CourseAiGuard(id -> CourseAiMode.AI_ENABLED);

    assertThat(guard.calibrationPermission(COHORT))
        .isEqualTo(CalibrationPermission.DENIED);
  }

  @Test
  void aCohortAsksCoursesForCalibration() {
    var guard = new CourseAiGuard(id -> CourseAiMode.AI_ENABLED, id -> CalibrationPermission.DENIED);

    assertThat(guard.calibrationPermission(COHORT)).isEqualTo(CalibrationPermission.DENIED);
  }

  @ParameterizedTest
  @EnumSource(value = CalibrationPermission.class, names = {"ALLOWED", "UNAVAILABLE"})
  void aRunInProgressContinuesUnlessCoursesRevokesIt(CalibrationPermission permission) {
    guard(permission).requireCalibrationNotRevoked(COHORT, AiCallDomain.PLATFORM);
  }

  @Test
  void aRunInProgressStopsWhenThePermissionIsRevoked() {
    assertThatThrownBy(() -> guard(CalibrationPermission.DENIED)
        .requireCalibrationNotRevoked(COHORT, AiCallDomain.PLATFORM))
        .isInstanceOf(CourseAiDisabledException.class);
  }

  @Test
  void aRunInProgressStopsWhenTheCohortNoLongerExists() {
    assertThatThrownBy(() -> guard(CalibrationPermission.NOT_FOUND)
        .requireCalibrationNotRevoked(COHORT, AiCallDomain.PLATFORM))
        .isInstanceOf(CourseCohortNotFoundException.class);
  }

  @Test
  void otherDomainsStillOnlyLookAtAiEnabled() {
    var guard = new CourseAiGuard(
        id -> CourseAiMode.NO_AI, id -> CalibrationPermission.ALLOWED);

    assertThat(guard.allows(COHORT)).isFalse();
    assertThatThrownBy(() -> guard.requireAi(COHORT, AiCallDomain.TUTOR))
        .isInstanceOf(CourseAiDisabledException.class);
  }

  private static AiCallAttribution generator() {
    return new AiCallAttribution(AiCallDomain.GENERATOR, COHORT, null);
  }

  @Test
  void generatorCallsStillRequireAiOutsideCalibrationAuthoring() {
    var guard = guard(CalibrationPermission.ALLOWED);

    assertThatThrownBy(() -> guard.requireForCall(generator()))
        .isInstanceOf(CourseAiDisabledException.class);
  }

  @Test
  void calibrationAuthoringCallsFollowTheCalibrationPermissionInsteadOfAiEnabled() {
    AiCallScope.withCalibrationAuthoring(() -> {
      guard(CalibrationPermission.ALLOWED).requireForCall(generator());
      return null;
    });
  }

  @Test
  void calibrationAuthoringStillStopsWhenCoursesRevokesThePermission() {
    AiCallScope.withCalibrationAuthoring(() -> {
      assertThatThrownBy(() -> guard(CalibrationPermission.DENIED).requireForCall(generator()))
          .isInstanceOf(CourseAiDisabledException.class);
      assertThatThrownBy(() -> guard(CalibrationPermission.NOT_FOUND).requireForCall(generator()))
          .isInstanceOf(CourseCohortNotFoundException.class);
      return null;
    });
  }

  @Test
  void aCoursesOutageStopsCalibrationAuthoringCalls() {
    AiCallScope.withCalibrationAuthoring(() -> {
      assertThatThrownBy(() -> guard(CalibrationPermission.UNAVAILABLE).requireForCall(generator()))
          .isInstanceOf(CalibrationDependencyUnavailableException.class);
      return null;
    });
  }
}
