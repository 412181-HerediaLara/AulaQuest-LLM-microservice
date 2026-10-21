package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiModePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseCalibrationPermissionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationDependencyUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiDisabledException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseCohortNotFoundException;
import java.util.UUID;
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
  void aForcedDemoCohortCalibratesWithoutAskingCourses() {
    var forced = new CourseAiModePort() {
      @Override
      public CourseAiMode modeOf(UUID courseCohortId) {
        return CourseAiMode.AI_ENABLED;
      }

      @Override
      public boolean forcesAi(UUID courseCohortId) {
        return true;
      }
    };
    CourseCalibrationPermissionPort courses = id -> {
      throw new AssertionError("no debe consultar a Cursos");
    };

    var guard = new CourseAiGuard(forced, courses);

    assertThat(guard.calibrationPermission(COHORT)).isEqualTo(CalibrationPermission.ALLOWED);
    guard.requireCalibration(COHORT, AiCallDomain.PLATFORM);
  }

  @Test
  void aCohortThatIsNotForcedStillAsksCourses() {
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
}
