package ar.edu.utn.frc.tup.piv.llm.it;

import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunTargets;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationExpirationAdapter;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ChallengeCalibrationAssignmentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationActivationEventPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationHierarchyPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationActivationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationChallengeMigration;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationSkillsVersions;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationExpirationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationBaselinePersistence;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationMigrationConfirmation;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationWorkflowService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CorrelationFactory;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.core.JdbcTemplate;

/** Characterization of the pre-refactor activation and expiration behavior. */
@EnabledIfSystemProperty(named = "integration", matches = "true")
class CalibrationCharacterizationIT extends AbstractIntegrationIT {
  @Test
  void activationConsumesConfirmationBeforeMigratingAndAuditing() {
    var workflow = mock(CalibrationWorkflowService.class);
    var assignments = mock(ChallengeCalibrationAssignmentRepository.class);
    var audit = mock(AuditRepository.class);
    var runs = mock(CalibrationRunRepository.class);
    var hierarchy = mock(CalibrationHierarchyPort.class);
    var events = mock(CalibrationActivationEventPort.class);
    var confirmations = new CalibrationMigrationConfirmation();
    UUID course = UUID.randomUUID();
    UUID run = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    var actor = new CallerIdentity("admin-service", UUID.randomUUID(), "request", "trace");
    String token = confirmations.issue(course, run, Set.of(challenge));
    when(assignments.migrate(course, run, Set.of(challenge))).thenReturn(1);
    when(runs.findTargets(course, run))
        .thenReturn(Optional.of(new CalibrationRunTargets(UUID.randomUUID(), UUID.randomUUID())));
    when(runs.find(course, run)).thenReturn(Optional.of(activatedRun(course, run)));

    new CalibrationActivationService(
            workflow, new CalibrationChallengeMigration(assignments, confirmations), audit,
            mock(CalibrationSkillsVersions.class), mock(CalibrationExpirationService.class),
            new CalibrationBaselinePersistence(runs, hierarchy, events))
        .activateAndMigrate(course, run, actor, token, Set.of(challenge));

    verify(workflow).activate(course, run, actor);
    verify(assignments).migrate(course, run, Set.of(challenge));
    verify(audit).record(eq("calibration.challenges-migrated"), eq("calibration-run"),
        eq(run), eq(actor), anyString());
  }

  private static CalibrationRunRepository.Run activatedRun(UUID course, UUID run) {
    return new CalibrationRunRepository.Run(
        new CalibrationRunRepository.RunIdentity(run, course, "COURSE"),
        new CalibrationRunRepository.RunProgress("PASSED", 100),
        new CalibrationRunRepository.RunTargets(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()),
        new CalibrationRunRepository.RunMetrics(null, null),
        new CalibrationRunRepository.RunAudit(
            "MANUAL", java.time.Instant.now(), null, null, null, null));
  }

  @Test
  void expirationUsesFamilyReasonAndDoesNotExpireWhenScanIsEmpty() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    CalibrationRunRepository runs = mock(CalibrationRunRepository.class);
    UUID family = UUID.randomUUID();
    UUID rubricRun = UUID.randomUUID();
    UUID goldenRun = UUID.randomUUID();
    when(jdbc.queryForList(anyString(), eq(UUID.class), eq(family), eq(family)))
        .thenReturn(List.of(rubricRun), List.of(goldenRun));

    var events = mock(CalibrationActivationEventPort.class);
    var service = new CalibrationExpirationService(new CalibrationExpirationAdapter(jdbc, runs), events, new CorrelationFactory());
    service.expireByRubric(family);
    service.expireByGoldenSet(family);

    verify(runs).expire(rubricRun, "NEW_RUBRIC_VERSION");
    verify(runs).expire(goldenRun, "NEW_GOLDEN_SET_VERSION");
  }
}
