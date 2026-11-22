package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuditRecordPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunTargetsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ChallengeSubcalibrationPort;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Una corrida de desafío aprobada rige solo a su desafío; congelado, queda registrada sin reemplazarlo. */
class ChallengeRunActivationServiceTest {
  private final ChallengeSubcalibrationPort subcalibrations = mock(ChallengeSubcalibrationPort.class);
  private final CalibrationRunTargetsPort runs = mock(CalibrationRunTargetsPort.class);
  private final AuditRecordPort audit = mock(AuditRecordPort.class);
  private final ChallengeRunActivationService service =
      new ChallengeRunActivationService(subcalibrations, runs, audit);

  private final UUID course = UUID.randomUUID();
  private final UUID challenge = UUID.randomUUID();
  private final UUID run = UUID.randomUUID();
  private final UUID creator = UUID.randomUUID();

  @Test
  void handlesOnlyTheRunsThatBelongToAChallenge() {
    when(runs.isChallengeRun(course, run)).thenReturn(true);
    when(subcalibrations.challengeOfRun(run)).thenReturn(Optional.of(challenge));

    assertThat(service.handles(course, run)).isTrue();
    assertThat(service.handles(course, UUID.randomUUID())).isFalse();
  }

  @Test
  void anApprovedRunGovernsItsChallengeAsTheSystemAndIsAudited() {
    when(subcalibrations.challengeOfRun(run)).thenReturn(Optional.of(challenge));
    when(runs.createdBy(course, run)).thenReturn(Optional.of(creator));
    when(subcalibrations.govern(course, challenge, run)).thenReturn(true);

    assertThat(service.activateApproved(course, run)).isTrue();

    var order = inOrder(subcalibrations, audit);
    order.verify(subcalibrations).govern(course, challenge, run);
    order.verify(subcalibrations).activeSlot(course, challenge, run);
    ArgumentCaptor<CallerIdentity> actor = ArgumentCaptor.forClass(CallerIdentity.class);
    order.verify(audit).record(eq("calibration.challenge-activated"), eq("calibration-run"), eq(run),
        actor.capture(), any());
    assertThat(actor.getValue().serviceId()).isEqualTo(CalibrationActivationService.SYSTEM_SERVICE_ID);
    assertThat(actor.getValue().delegatedUserId()).isEqualTo(creator);
  }

  @Test
  void aFrozenChallengeIsNotReplacedAndTheRunIsLeftApprovedAndAudited() {
    when(subcalibrations.challengeOfRun(run)).thenReturn(Optional.of(challenge));
    when(runs.createdBy(course, run)).thenReturn(Optional.of(creator));
    when(subcalibrations.govern(course, challenge, run)).thenReturn(false);

    assertThat(service.activateApproved(course, run)).isFalse();

    verify(subcalibrations).markPassed(run);
    verify(subcalibrations, never()).activeSlot(any(), any(), any());
    ArgumentCaptor<String> details = ArgumentCaptor.forClass(String.class);
    verify(audit).record(eq("calibration.challenge-activation-skipped"), eq("calibration-run"), eq(run), any(),
        details.capture());
    assertThat(details.getValue()).contains("CHALLENGE_LOCKED").contains(challenge.toString());
  }

  @Test
  void aRunThatIsNotAChallengeRunIsLeftAlone() {
    when(subcalibrations.challengeOfRun(run)).thenReturn(Optional.empty());

    assertThat(service.activateApproved(course, run)).isFalse();

    verify(subcalibrations, never()).govern(any(), any(), any());
    verify(audit, never()).record(any(), any(), any(), any(), any());
  }

  @Test
  void aRunThatDoesNotBelongToTheCourseIsAnError() {
    when(subcalibrations.challengeOfRun(run)).thenReturn(Optional.of(challenge));
    when(runs.createdBy(course, run)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.activateApproved(course, run)).isInstanceOf(IllegalStateException.class);
  }
}
