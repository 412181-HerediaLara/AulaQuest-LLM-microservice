package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.springframework.http.HttpStatus;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationHierarchyPort;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.ChallengeOverlay;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CourseBaseline;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Covers rebase optimistic-concurrency and missing-baseline guards. */
class CalibrationRebaseServiceTest {
  @Test
  void rejectsStaleRevision() {
    CalibrationHierarchyPort hierarchy = mock(CalibrationHierarchyPort.class);
    UUID course = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    UUID baseline = UUID.randomUUID();
    CallerIdentity caller = new CallerIdentity("test", UUID.randomUUID(), "req", null);
    when(hierarchy.findOverlay(course, challenge)).thenReturn(Optional.of(
        new ChallengeOverlay(UUID.randomUUID(), course, challenge, baseline, "READY", 2, "INHERITED")));

    assertThatThrownBy(() -> new CalibrationRebaseService(hierarchy).rebase(course, challenge,
        baseline, 1, caller))
        .satisfies(error -> {
          assertCoded(error, "CALIBRATION_REBASE_CONFLICT", HttpStatus.CONFLICT);
          assertThat(((CodedException) error).params()).containsEntry("expectedRevision", 1L);
        });
  }

  @Test
  void rejectsUnknownOverlay() {
    CalibrationHierarchyPort hierarchy = mock(CalibrationHierarchyPort.class);
    UUID course = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    when(hierarchy.findOverlay(course, challenge)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> new CalibrationRebaseService(hierarchy).rebase(course, challenge,
        UUID.randomUUID(), 1, new CallerIdentity("test", UUID.randomUUID(), "req", null)))
        .satisfies(error -> assertCoded(error, "CALIBRATION_REBASE_CONFLICT", HttpStatus.CONFLICT));
  }

  private static ChallengeOverlay rebased(String mode, UUID currentGoldenSet, UUID newBaselineGoldenSet,
      CallerIdentity caller) {
    CalibrationHierarchyPort hierarchy = mock(CalibrationHierarchyPort.class);
    UUID course = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    UUID run = UUID.randomUUID();
    var stored = new ChallengeOverlay(UUID.randomUUID(), course, challenge, UUID.randomUUID(), "READY", 2, mode,
        List.of(), List.of(), currentGoldenSet);
    when(hierarchy.findOverlay(course, challenge)).thenReturn(Optional.of(stored));
    when(hierarchy.findBaseline(course, run)).thenReturn(Optional.of(
        new CourseBaseline(UUID.randomUUID(), course, run, UUID.randomUUID(), newBaselineGoldenSet, "hash")));
    when(hierarchy.saveOverlay(any(), any())).thenAnswer(invocation -> invocation.getArgument(0));
    var service = new CalibrationRebaseService(hierarchy);
    var result = service.rebase(course, challenge, run, 2, caller);
    verify(hierarchy).saveOverlay(any(), org.mockito.ArgumentMatchers.eq(caller));
    return result;
  }

  @Test
  void anInheritedGoldenSetFollowsTheNewBaseline() {
    UUID oldSet = UUID.randomUUID();
    UUID newSet = UUID.randomUUID();

    assertThat(rebased("INHERITED", oldSet, newSet,
        new CallerIdentity("llm-service", UUID.randomUUID(), "r1", null)).goldenSetVersionId())
        .isEqualTo(newSet);
    assertThat(rebased("INHERITED", oldSet, newSet,
        new CallerIdentity("llm-service", UUID.randomUUID(), "r2", null)).goldenSetVersionId())
        .isEqualTo(newSet);
  }

  @Test
  void aReplacedGoldenSetIsTheTeachersChoiceAndStays() {
    UUID chosen = UUID.randomUUID();
    UUID newSet = UUID.randomUUID();

    assertThat(rebased("REPLACED", chosen, newSet,
        new CallerIdentity("llm-service", UUID.randomUUID(), "r1", null)).goldenSetVersionId())
        .isEqualTo(chosen);
    assertThat(rebased("REPLACED", chosen, newSet,
        new CallerIdentity("llm-service", UUID.randomUUID(), "r2", null)).goldenSetVersionId())
        .isEqualTo(chosen);
  }

  private static void assertCoded(Throwable error, String code, HttpStatus status) {
    assertThat(error).isInstanceOfSatisfying(CodedException.class, coded -> {
      assertThat(coded.code()).isEqualTo(code);
      assertThat(LlmErrorCode.statusOf(coded)).isEqualTo(status);
      assertThat(coded.getMessage())
          .isEqualTo("La operación de verificación de calibración no pudo completarse.");
    });
  }
}
