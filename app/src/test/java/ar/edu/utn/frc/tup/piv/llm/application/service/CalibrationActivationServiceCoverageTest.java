package ar.edu.utn.frc.tup.piv.llm.application.service;

import org.springframework.http.HttpStatus;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunTargets;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ChallengeCalibrationAssignmentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationActivationEventPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationHierarchyPort;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CourseBaseline;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;

class CalibrationActivationServiceCoverageTest {
  @Test
  void propagatesAnInvalidConfirmationTokenWithoutActivating() {
    var workflow = mock(CalibrationWorkflowService.class);
    var assignments = mock(ChallengeCalibrationAssignmentRepository.class);
    var audit = mock(AuditRepository.class);
    var runs = mock(CalibrationRunRepository.class);
    var hierarchy = mock(CalibrationHierarchyPort.class);
    var events = mock(CalibrationActivationEventPort.class);
    var confirmations = new CalibrationMigrationConfirmation();
    var skillsVersions = mock(CalibrationSkillsVersions.class);
    var expiration = mock(CalibrationExpirationService.class);
    UUID courseId = UUID.randomUUID(), runId = UUID.randomUUID();
    CallerIdentity actor = new CallerIdentity("courses-service", UUID.randomUUID(), "req", "trace");

    assertThatThrownBy(
            () ->
                new CalibrationActivationService(
                        workflow, new CalibrationChallengeMigration(assignments, confirmations),
                        audit, skillsVersions, expiration,
                        new CalibrationBaselinePersistence(runs, hierarchy, events))
                    .activateAndMigrate(
                        courseId, runId, actor, "wrong-token", Set.of(UUID.randomUUID())))
        .isInstanceOf(IllegalStateException.class);
    verify(workflow, never()).activate(eq(courseId), eq(runId), eq(actor));
    verify(hierarchy, never()).saveBaseline(org.mockito.ArgumentMatchers.any(), eq(actor));
  }

  @Test
  void auditsTheMigratedChallengeCount() {
    var workflow = mock(CalibrationWorkflowService.class);
    var assignments = mock(ChallengeCalibrationAssignmentRepository.class);
    var audit = mock(AuditRepository.class);
    var runs = mock(CalibrationRunRepository.class);
    var hierarchy = mock(CalibrationHierarchyPort.class);
    var events = mock(CalibrationActivationEventPort.class);
    var confirmations = new CalibrationMigrationConfirmation();
    var skillsVersions = mock(CalibrationSkillsVersions.class);
    var expiration = mock(CalibrationExpirationService.class);
    UUID courseId = UUID.randomUUID(), runId = UUID.randomUUID();
    UUID first = UUID.randomUUID(), second = UUID.randomUUID();
    CallerIdentity actor =
        new CallerIdentity("courses-service", UUID.randomUUID(), "req-2", "trace-2");
    String token = confirmations.issue(courseId, runId, Set.of(first, second));
    when(assignments.migrate(courseId, runId, Set.of(first, second))).thenReturn(2);
    when(runs.findTargets(courseId, runId))
        .thenReturn(Optional.of(new CalibrationRunTargets(UUID.randomUUID(), UUID.randomUUID())));
    when(runs.find(courseId, runId)).thenReturn(Optional.of(run(courseId, runId)));

    new CalibrationActivationService(
            workflow, new CalibrationChallengeMigration(assignments, confirmations), audit,
            skillsVersions, expiration, new CalibrationBaselinePersistence(runs, hierarchy, events))
        .activateAndMigrate(courseId, runId, actor, token, Set.of(first, second));

    verify(workflow).activate(courseId, runId, actor);
    verify(audit)
        .record(
            eq("calibration.challenges-migrated"),
            eq("calibration-run"),
            eq(runId),
            eq(actor),
            anyString());
  }

  @Test
  void rejectsAndExpiresARunCalibratedWithOtherSkills() {
    var workflow = mock(CalibrationWorkflowService.class);
    var assignments = mock(ChallengeCalibrationAssignmentRepository.class);
    var audit = mock(AuditRepository.class);
    var runs = mock(CalibrationRunRepository.class);
    var hierarchy = mock(CalibrationHierarchyPort.class);
    var events = mock(CalibrationActivationEventPort.class);
    var confirmations = new CalibrationMigrationConfirmation();
    var skillsVersions = mock(CalibrationSkillsVersions.class);
    var expiration = mock(CalibrationExpirationService.class);
    UUID courseId = UUID.randomUUID(), runId = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    CallerIdentity actor = new CallerIdentity("courses-service", UUID.randomUUID(), "req", "trace");
    String token = confirmations.issue(courseId, runId, Set.of(challenge));
    when(skillsVersions.isOutdated(runId, courseId)).thenReturn(true);

    assertThatThrownBy(
            () ->
                new CalibrationActivationService(
                        workflow, new CalibrationChallengeMigration(assignments, confirmations),
                        audit, skillsVersions, expiration,
                        new CalibrationBaselinePersistence(runs, hierarchy, events))
                    .activateAndMigrate(courseId, runId, actor, token, Set.of(challenge)))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("otro conjunto de skills");

    var order = inOrder(skillsVersions);
    order.verify(skillsVersions).lockCourse(courseId);
    order.verify(skillsVersions).isOutdated(runId, courseId);
    verify(expiration).expireRunBySkills(runId);
    verify(workflow, never()).activate(eq(courseId), eq(runId), eq(actor));
    verify(assignments, never())
        .migrate(eq(courseId), eq(runId), ArgumentMatchers.<Set<UUID>>any());
  }

  @Test
  void persistsBaselineWithRunTargetsAndAuthenticatedActor() {
    var workflow = mock(CalibrationWorkflowService.class);
    var assignments = mock(ChallengeCalibrationAssignmentRepository.class);
    var audit = mock(AuditRepository.class);
    var runs = mock(CalibrationRunRepository.class);
    var hierarchy = mock(CalibrationHierarchyPort.class);
    var skillsVersions = mock(CalibrationSkillsVersions.class);
    var expiration = mock(CalibrationExpirationService.class);
    var events = mock(CalibrationActivationEventPort.class);
    var confirmations = new CalibrationMigrationConfirmation();
    UUID courseId = UUID.randomUUID(), runId = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    UUID rubric = UUID.randomUUID(), golden = UUID.randomUUID();
    CallerIdentity actor =
        new CallerIdentity("courses-service", UUID.randomUUID(), "req-3", "trace-3");
    String token = confirmations.issue(courseId, runId, Set.of(challenge));
    when(assignments.migrate(courseId, runId, Set.of(challenge))).thenReturn(1);
    when(runs.findTargets(courseId, runId))
        .thenReturn(Optional.of(new CalibrationRunTargets(rubric, golden)));
    when(runs.find(courseId, runId)).thenReturn(Optional.of(run(courseId, runId, rubric, golden)));

    new CalibrationActivationService(
            workflow, new CalibrationChallengeMigration(assignments, confirmations), audit,
            skillsVersions, expiration, new CalibrationBaselinePersistence(runs, hierarchy, events))
        .activateAndMigrate(courseId, runId, actor, token, Set.of(challenge));

    ArgumentCaptor<CourseBaseline> baseline = ArgumentCaptor.forClass(CourseBaseline.class);
    verify(hierarchy).saveBaseline(baseline.capture(), eq(actor));
    assertThat(baseline.getValue().courseId()).isEqualTo(courseId);
    assertThat(baseline.getValue().calibrationRunId()).isEqualTo(runId);
    assertThat(baseline.getValue().rubricVersionId()).isEqualTo(rubric);
    assertThat(baseline.getValue().goldenSetVersionId()).isEqualTo(golden);
    assertThat(baseline.getValue().id()).isNotNull();
  }

  @Test
  void failsWhenTheActivatedRunHasNoTargets() {
    var workflow = mock(CalibrationWorkflowService.class);
    var assignments = mock(ChallengeCalibrationAssignmentRepository.class);
    var audit = mock(AuditRepository.class);
    var runs = mock(CalibrationRunRepository.class);
    var hierarchy = mock(CalibrationHierarchyPort.class);
    var skillsVersions = mock(CalibrationSkillsVersions.class);
    var expiration = mock(CalibrationExpirationService.class);
    var events = mock(CalibrationActivationEventPort.class);
    var confirmations = new CalibrationMigrationConfirmation();
    UUID courseId = UUID.randomUUID(), runId = UUID.randomUUID();
    CallerIdentity actor =
        new CallerIdentity("courses-service", UUID.randomUUID(), "req-4", "trace-4");
    String token = confirmations.issue(courseId, runId, Set.of());

    assertThatThrownBy(
            () ->
                new CalibrationActivationService(
                        workflow, new CalibrationChallengeMigration(assignments, confirmations),
                        audit, skillsVersions, expiration,
                        new CalibrationBaselinePersistence(runs, hierarchy, events))
                    .activateAndMigrate(courseId, runId, actor, token, Set.of()))
        .satisfies(error -> assertCoded(error, "CALIBRATION_RUN_NOT_FOUND", HttpStatus.CONFLICT));
    verify(hierarchy, never()).saveBaseline(org.mockito.ArgumentMatchers.any(), eq(actor));
  }

  private CalibrationRunRepository.Run run(UUID courseId, UUID runId) {
    return run(courseId, runId, UUID.randomUUID(), UUID.randomUUID());
  }

  private CalibrationRunRepository.Run run(UUID courseId, UUID runId, UUID rubric, UUID golden) {
    return new CalibrationRunRepository.Run(
        new CalibrationRunRepository.RunIdentity(runId, courseId, "COURSE"),
        new CalibrationRunRepository.RunProgress("PASSED", 100),
        new CalibrationRunRepository.RunTargets(rubric, golden, UUID.randomUUID()),
        new CalibrationRunRepository.RunMetrics(null, null),
        new CalibrationRunRepository.RunAudit(
            "MANUAL", java.time.Instant.now(), null, null, null, null));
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
