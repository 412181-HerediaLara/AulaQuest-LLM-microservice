package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunTargets;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ChallengeCalibrationAssignmentRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository.Run;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository.RunAudit;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository.RunIdentity;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository.RunMetrics;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository.RunProgress;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository.RunTargets;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationActivationEventPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationHierarchyPort;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

/**
 * Cerrojo de caracterización del comportamiento actual de {@link CalibrationActivationService}
 * antes de que la Fase 7 (paquete 3) resuelva el deployment efectivo y las precondiciones
 * históricas. Fija el orden observado {@code consume -> activate -> migrate -> audit} y que un token
 * inválido no activa ni migra. El rollback transaccional real se caracteriza en
 * {@code CalibrationVerificationCharacterizationIT} contra PostgreSQL, porque en unitarios no hay
 * proxy de transacción.
 */
class CalibrationActivationServiceCharacterizationTest {

  @Test
  void validTokenActivatesMigratesAndAuditsAndIsConsumedOnlyOnce() {
    var workflow = mock(CalibrationWorkflowService.class);
    var assignments = mock(ChallengeCalibrationAssignmentRepository.class);
    var audit = mock(AuditRepository.class);
    var confirmations = new CalibrationMigrationConfirmation();
    UUID courseId = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    UUID first = UUID.randomUUID();
    UUID second = UUID.randomUUID();
    Set<UUID> selected = Set.of(first, second);
    CallerIdentity actor = new CallerIdentity("admin-service", UUID.randomUUID(), "req-1", "trace-1");
    String token = confirmations.issue(courseId, runId, selected);
    when(assignments.migrate(courseId, runId, selected)).thenReturn(2);
    var service = service(workflow, assignments, confirmations, audit, courseId, runId);

    service.activateAndMigrate(courseId, runId, actor, token, selected);

    verify(workflow, times(1)).activate(courseId, runId, actor);
    verify(assignments, times(1)).migrate(courseId, runId, selected);
    verify(audit, times(1))
        .record(
            eq("calibration.challenges-migrated"),
            eq("calibration-run"),
            eq(runId),
            eq(actor),
            anyString());

    assertThatThrownBy(() -> service.activateAndMigrate(courseId, runId, actor, token, selected))
        .as("el token de confirmación se consume una sola vez")
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void invalidTokenDoesNotActivateMigrateOrAudit() {
    var workflow = mock(CalibrationWorkflowService.class);
    var assignments = mock(ChallengeCalibrationAssignmentRepository.class);
    var audit = mock(AuditRepository.class);
    var confirmations = new CalibrationMigrationConfirmation();
    UUID courseId = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    CallerIdentity actor = new CallerIdentity("admin-service", UUID.randomUUID(), "req-2", "trace-2");
    var service = service(workflow, assignments, confirmations, audit, courseId, runId);

    assertThatThrownBy(
            () ->
                service.activateAndMigrate(
                    courseId, runId, actor, "token-inventado", Set.of(UUID.randomUUID())))
        .isInstanceOf(IllegalStateException.class);

    verify(workflow, never()).activate(any(), any(), any());
    verify(assignments, never()).migrate(any(), any(), any());
    verify(audit, never()).record(any(), any(), any(), any(), any());
  }

  @Test
  void activationOrderIsConsumeThenActivateThenMigrateThenAudit() {
    var confirmations = mock(CalibrationMigrationConfirmation.class);
    var workflow = mock(CalibrationWorkflowService.class);
    var assignments = mock(ChallengeCalibrationAssignmentRepository.class);
    var audit = mock(AuditRepository.class);
    UUID courseId = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    Set<UUID> selected = Set.of(challenge);
    String token = "token-orden";
    CallerIdentity actor = new CallerIdentity("admin-service", UUID.randomUUID(), "req-3", "trace-3");
    when(confirmations.consume(token, courseId, runId, selected)).thenReturn(selected);
    when(assignments.migrate(courseId, runId, selected)).thenReturn(1);

    service(workflow, assignments, confirmations, audit, courseId, runId)
        .activateAndMigrate(courseId, runId, actor, token, selected);

    InOrder order = inOrder(confirmations, workflow, assignments, audit);
    order.verify(confirmations).consume(token, courseId, runId, selected);
    order.verify(workflow).activate(courseId, runId, actor);
    order.verify(assignments).migrate(courseId, runId, selected);
    order
        .verify(audit)
        .record(
            eq("calibration.challenges-migrated"),
            eq("calibration-run"),
            eq(runId),
            eq(actor),
            anyString());
  }

  private static CalibrationActivationService service(
      CalibrationWorkflowService workflow,
      ChallengeCalibrationAssignmentRepository assignments,
      CalibrationMigrationConfirmation confirmations,
      AuditRepository audit,
      UUID courseId,
      UUID runId) {
    var runs = mock(CalibrationRunRepository.class);
    when(runs.findTargets(courseId, runId))
        .thenReturn(Optional.of(new CalibrationRunTargets(UUID.randomUUID(), UUID.randomUUID())));
    when(runs.find(courseId, runId))
        .thenReturn(
            Optional.of(
                new Run(
                    new RunIdentity(runId, courseId, "COURSE"),
                    new RunProgress("COMPLETED", 100),
                    new RunTargets(UUID.randomUUID(), UUID.randomUUID(), null),
                    new RunMetrics(null, null),
                    new RunAudit("MANUAL", Instant.now(), null, null, null, null))));
    return new CalibrationActivationService(
        workflow,
        new CalibrationChallengeMigration(assignments, confirmations),
        audit,
        mock(CalibrationSkillsVersions.class),
        mock(CalibrationExpirationService.class),
        new CalibrationBaselinePersistence(
            runs,
            mock(CalibrationHierarchyPort.class),
            mock(CalibrationActivationEventPort.class)));
  }
}
