package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ChallengeCalibrationAssignmentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunTargets;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationActivationEventPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationHierarchyPort;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Activación automática de una corrida de curso aprobada. */
class CalibrationAutoActivationTest {
  /** Activa la corrida como calibración vigente del curso. */
  private final CalibrationWorkflowService workflow = mock(CalibrationWorkflowService.class);
  /** Asignaciones calibración↔desafío: la automática no debe migrar ninguna. */
  private final ChallengeCalibrationAssignmentRepository assignments =
      mock(ChallengeCalibrationAssignmentRepository.class);
  /** Auditoría de la activación. */
  private final AuditRepository audit = mock(AuditRepository.class);
  /** Corridas: de acá salen el creador y los targets de la baseline. */
  private final CalibrationRunRepository runs = mock(CalibrationRunRepository.class);
  /** Baseline inmutable del curso. */
  private final CalibrationHierarchyPort hierarchy = mock(CalibrationHierarchyPort.class);
  /** Publicador del evento CALIBRATION_ACTIVATED. */
  private final CalibrationActivationEventPort events = mock(CalibrationActivationEventPort.class);
  /** Versiones de skills del curso. */
  private final CalibrationSkillsVersions skillsVersions = mock(CalibrationSkillsVersions.class);
  /** Expiración de calibraciones. */
  private final CalibrationExpirationService expiration = mock(CalibrationExpirationService.class);

  private final UUID course = UUID.randomUUID();
  private final UUID run = UUID.randomUUID();
  private final UUID creator = UUID.randomUUID();

  private CalibrationActivationService service() {
    return new CalibrationActivationService(
        workflow,
        new CalibrationChallengeMigration(assignments, new CalibrationMigrationConfirmation()),
        audit,
        skillsVersions,
        expiration,
        new CalibrationBaselinePersistence(runs, hierarchy, events));
  }

  @Test
  void aPassedCourseRunBecomesTheCourseCalibrationAsTheSystemWithoutMigratingChallenges() {
    when(runs.createdBy(course, run)).thenReturn(Optional.of(creator));
    when(runs.findTargets(course, run))
        .thenReturn(Optional.of(new CalibrationRunTargets(UUID.randomUUID(), UUID.randomUUID())));

    assertThat(service().activateIfCurrent(course, run)).isTrue();

    ArgumentCaptor<CallerIdentity> actor = ArgumentCaptor.forClass(CallerIdentity.class);
    verify(workflow).activate(eq(course), eq(run), actor.capture());
    assertThat(actor.getValue().serviceId()).isEqualTo(CalibrationActivationService.SYSTEM_SERVICE_ID);
    assertThat(actor.getValue().user()).isFalse();
    assertThat(actor.getValue().delegatedUserId()).isEqualTo(creator);
    verify(hierarchy).saveBaseline(any(), eq(actor.getValue()));
    verify(assignments, never()).migrate(any(), any(), any());
  }

  @Test
  void aRunOutdatedBySkillsIsNotActivated() {
    when(skillsVersions.isOutdated(run, course)).thenReturn(true);

    assertThat(service().activateIfCurrent(course, run)).isFalse();

    verify(workflow, never()).activate(any(), any(), any());
    verify(hierarchy, never()).saveBaseline(any(), any());
  }

  @Test
  void aChallengeRunIsNeverActivatedAsTheCourseCalibration() {
    when(runs.isChallengeRun(course, run)).thenReturn(true);

    assertThat(service().activateIfCurrent(course, run)).isFalse();

    verify(workflow, never()).activate(any(), any(), any());
    verify(hierarchy, never()).saveBaseline(any(), any());
    verify(skillsVersions, never()).alignToRun(any(), any());
  }

  @Test
  void theManualActivationOfAChallengeRunIsRejectedAsConflict() {
    when(runs.isChallengeRun(course, run)).thenReturn(true);
    var actor = new CallerIdentity("bff", creator, null, null, true);

    org.assertj.core.api.Assertions.assertThatThrownBy(
        () -> service().activateAndMigrate(course, run, actor, "token", java.util.Set.of()))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.application.exception.CalibrationConflictException.class)
        .hasMessageContaining("calibración propia de un desafío");

    verify(workflow, never()).activate(any(), any(), any());
  }
}
