package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.CourseChallengeCalibration;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseChallengeCalibrationPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.ChallengeGoverning;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotSession;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CourseChallengeCalibrationServiceTest {
  private static final UUID ORG = UUID.fromString("a0000000-0000-4000-8000-000000000001");
  private final CourseChallengeCalibrationPort calibrations = mock(CourseChallengeCalibrationPort.class);
  private final CopilotSessionStore sessions = mock(CopilotSessionStore.class);
  private final CourseChallengeCalibrationService service =
      new CourseChallengeCalibrationService(calibrations, sessions);
  private final UUID course = UUID.randomUUID();
  private final UUID teacher = UUID.randomUUID();
  private final CallerIdentity actor = new CallerIdentity("gateway", teacher, "req", "trace");

  @Test
  void marksOnlyTheChallengesWhereTheCallerHasAnActiveCopilotSession() {
    UUID withSession = UUID.randomUUID(), without = UUID.randomUUID();
    when(calibrations.byCourse(course)).thenReturn(List.of(row(withSession), row(without)));
    when(sessions.findActive(ORG, teacher, course, withSession)).thenReturn(Optional.of(mock(CopilotSession.class)));
    when(sessions.findActive(ORG, teacher, course, without)).thenReturn(Optional.empty());

    try (var binding = new OrganizationScopeContext().bindOrganization(ORG)) {
      var items = service.list(course, actor);

      assertThat(items).extracting(CourseChallengeCalibrationService.Item::copilotSessionActive)
          .containsExactly(true, false);
      assertThat(items.get(0).calibration().challengeId()).isEqualTo(withSession);
    }
  }

  @Test
  void aCourseWithoutChallengesDoesNotLookForSessions() {
    when(calibrations.byCourse(course)).thenReturn(List.of());

    try (var binding = new OrganizationScopeContext().bindOrganization(ORG)) {
      assertThat(service.list(course, actor)).isEmpty();
    }
    verify(sessions, never()).findActive(any(), any(), any(), any());
  }

  @Test
  void aCallerWithoutDelegatedTeacherIsRejected() {
    try (var binding = new OrganizationScopeContext().bindOrganization(ORG)) {
      assertThatThrownBy(() -> service.list(course, new CallerIdentity("gateway", null, "req", "trace")))
          .isInstanceOf(NullPointerException.class).hasMessageContaining("docente delegado");
    }
  }

  @Test
  void aRequestWithoutOrganizationFailsInsteadOfAnsweringWithoutSessions() {
    assertThatThrownBy(() -> service.list(course, actor))
        .isInstanceOf(IllegalStateException.class).hasMessageContaining("organización");
  }

  private static CourseChallengeCalibration row(UUID challenge) {
    return new CourseChallengeCalibration(challenge, ChallengeGoverning.INHERITS, UUID.randomUUID(), "PASSED",
        null, false);
  }
}
