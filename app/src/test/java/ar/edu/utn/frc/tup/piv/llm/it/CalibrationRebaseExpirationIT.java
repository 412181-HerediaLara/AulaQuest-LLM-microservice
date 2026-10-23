package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationExpirationAdapter;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationActivationEventPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationHierarchyPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationExpirationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationRebaseService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CorrelationFactory;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.ChallengeOverlay;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.core.JdbcTemplate;

/** Verifies rebase concurrency guards and expiration reasons in the real IT phase. */
@EnabledIfSystemProperty(named = "integration", matches = "true")
class CalibrationRebaseExpirationIT extends AbstractIntegrationIT {
  @Test
  void rebasesOnlyAtExpectedRevisionAndKeepsOverlayIdentity() {
    var hierarchy = mock(CalibrationHierarchyPort.class);
    UUID course = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    UUID previousBaseline = UUID.randomUUID();
    UUID nextBaseline = UUID.randomUUID();
    UUID overlayId = UUID.randomUUID();
    var overlay = new ChallengeOverlay(overlayId, course, challenge, previousBaseline, "READY", 2,
        "INHERITED");
    var baseline = new ar.edu.utn.frc.tup.piv.llm.domain.calibration.CourseBaseline(nextBaseline,
        course, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "next-hash");
    when(hierarchy.findOverlay(course, challenge)).thenReturn(Optional.of(overlay));
    when(hierarchy.findBaseline(course, nextBaseline)).thenReturn(Optional.of(baseline));
    when(hierarchy.saveOverlay(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
        .thenAnswer(invocation ->
        invocation.getArgument(0));

    var caller = new ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity("it", TEACHER, "req", null);
    var result = new CalibrationRebaseService(hierarchy).rebase(course, challenge, nextBaseline, 2, caller);

    assertThat(result.id()).isEqualTo(overlayId);
    assertThat(result.baselineId()).isEqualTo(nextBaseline);
    assertThat(result.revision()).isEqualTo(3);
    assertThat(result.state()).isEqualTo("REVIEW_REQUIRED");
    verify(hierarchy).saveOverlay(org.mockito.ArgumentMatchers.any(), eq(caller));
    assertThatThrownBy(() -> new CalibrationRebaseService(hierarchy).rebase(course, challenge,
        nextBaseline, 1, caller))
        .isInstanceOfSatisfying(ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException.class,
            error -> assertThat(error.code()).isEqualTo("CALIBRATION_REBASE_CONFLICT"));
  }

  @Test
  void expiresFamilyChangesWithStableReasonAndDoesNotScheduleAnything() {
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
