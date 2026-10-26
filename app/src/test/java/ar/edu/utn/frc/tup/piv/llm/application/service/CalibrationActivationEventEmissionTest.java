package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunTargets;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ChallengeCalibrationAssignmentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationHierarchyPort;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CalibrationActivationEventEmissionTest {

  @Test
  void activatesTheRunBeforeMigratingItsAssignments() {
    var workflow = mock(CalibrationWorkflowService.class);
    var assignments = mock(ChallengeCalibrationAssignmentRepository.class);
    var audit = mock(AuditRepository.class);
    var runs = mock(CalibrationRunRepository.class);
    var hierarchy = mock(CalibrationHierarchyPort.class);
    var confirmations = new CalibrationMigrationConfirmation();
    UUID courseId = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    UUID challengeId = UUID.randomUUID();
    CallerIdentity actor =
        new CallerIdentity("courses-service", UUID.randomUUID(), "req-7", "trace-7");
    String token = confirmations.issue(courseId, runId, Set.of(challengeId));
    when(assignments.migrate(courseId, runId, Set.of(challengeId))).thenReturn(1);
    when(runs.findTargets(courseId, runId))
        .thenReturn(Optional.of(new CalibrationRunTargets(UUID.randomUUID(), UUID.randomUUID())));
    when(runs.find(courseId, runId)).thenReturn(Optional.of(run(courseId, runId)));

    service(workflow, assignments, confirmations, audit, runs, hierarchy)
        .activateAndMigrate(courseId, runId, actor, token, Set.of(challengeId));

    var order = org.mockito.Mockito.inOrder(workflow, assignments);
    order.verify(workflow).activate(courseId, runId, actor);
    order.verify(assignments).migrate(courseId, runId, Set.of(challengeId));
  }

  @Test
  void freshConfirmationsRepresentDistinctActivationCommands() {
    var workflow = mock(CalibrationWorkflowService.class);
    var assignments = mock(ChallengeCalibrationAssignmentRepository.class);
    var audit = mock(AuditRepository.class);
    var runs = mock(CalibrationRunRepository.class);
    var hierarchy = mock(CalibrationHierarchyPort.class);
    var confirmations = new CalibrationMigrationConfirmation();
    UUID courseId = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    UUID challengeId = UUID.randomUUID();
    CallerIdentity actor =
        new CallerIdentity("courses-service", UUID.randomUUID(), "req-9", "trace-9");
    String firstToken = confirmations.issue(courseId, runId, Set.of(challengeId));
    String retryToken = confirmations.issue(courseId, runId, Set.of(challengeId));
    when(assignments.migrate(courseId, runId, Set.of(challengeId))).thenReturn(1);
    when(runs.findTargets(courseId, runId))
        .thenReturn(Optional.of(new CalibrationRunTargets(UUID.randomUUID(), UUID.randomUUID())));
    when(runs.find(courseId, runId)).thenReturn(Optional.of(run(courseId, runId)));
    var service =
        service(workflow, assignments, confirmations, audit, runs, hierarchy);

    service.activateAndMigrate(courseId, runId, actor, firstToken, Set.of(challengeId));
    service.activateAndMigrate(courseId, runId, actor, retryToken, Set.of(challengeId));

    verify(workflow, times(2)).activate(courseId, runId, actor);
    verify(assignments, times(2)).migrate(courseId, runId, Set.of(challengeId));
  }

  @Test
  void doesNotActivateWhenTheConfirmationTokenIsRejected() {
    var workflow = mock(CalibrationWorkflowService.class);
    var assignments = mock(ChallengeCalibrationAssignmentRepository.class);
    var audit = mock(AuditRepository.class);
    var runs = mock(CalibrationRunRepository.class);
    var hierarchy = mock(CalibrationHierarchyPort.class);
    var confirmations = new CalibrationMigrationConfirmation();
    UUID courseId = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    CallerIdentity actor =
        new CallerIdentity("courses-service", UUID.randomUUID(), "req-8", "trace-8");

    assertThatThrownBy(
            () ->
                service(workflow, assignments, confirmations, audit, runs, hierarchy)
                    .activateAndMigrate(
                        courseId, runId, actor, "unknown-token", Set.of(UUID.randomUUID())))
        .isInstanceOf(IllegalStateException.class);
    verify(workflow, org.mockito.Mockito.never()).activate(any(), any(), any());
  }

  private CalibrationActivationService service(
      CalibrationWorkflowService workflow,
      ChallengeCalibrationAssignmentRepository assignments,
      CalibrationMigrationConfirmation confirmations,
      AuditRepository audit,
      CalibrationRunRepository runs,
      CalibrationHierarchyPort hierarchy) {
    return new CalibrationActivationService(
        workflow,
        new CalibrationChallengeMigration(assignments, confirmations),
        audit,
        mock(CalibrationSkillsVersions.class),
        mock(CalibrationExpirationService.class),
        new CalibrationBaselinePersistence(
            runs, hierarchy, mock(ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationActivationEventPort.class)));
  }

  private CalibrationRunRepository.Run run(UUID courseId, UUID runId) {
    return new CalibrationRunRepository.Run(
        new CalibrationRunRepository.RunIdentity(runId, courseId, "COURSE"),
        new CalibrationRunRepository.RunProgress("PASSED", 100),
        new CalibrationRunRepository.RunTargets(UUID.randomUUID(), UUID.randomUUID(),
            UUID.randomUUID()),
        new CalibrationRunRepository.RunMetrics(null, null),
        new CalibrationRunRepository.RunAudit(
            "MANUAL", java.time.Instant.now(), null, null, null, null));
  }
}
