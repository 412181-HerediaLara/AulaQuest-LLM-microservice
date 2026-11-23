package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.DeploymentToolCallingController;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ToolCallingProbePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ToolCallingVerificationPort;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ToolCallingVerificationServiceTest {
  private final ToolCallingProbePort probe = mock(ToolCallingProbePort.class);
  private final ToolCallingVerificationPort verifications = mock(ToolCallingVerificationPort.class);
  private final ToolCallingVerificationService service = new ToolCallingVerificationService(probe, verifications);
  private final UUID id = UUID.randomUUID();

  @Test
  void aPassingProbeIsRecorded() {
    when(probe.probe(id)).thenReturn(Optional.of(new ToolCallingProbePort.Outcome(true, null, "fp")));
    when(verifications.markVerified(id, "fp")).thenReturn(true);

    assertThat(service.verify(id).verified()).isTrue();
    verify(verifications).markVerified(id, "fp");
  }

  @Test
  void aConfigurationChangedWhileProbingIsNotSealed() {
    when(probe.probe(id)).thenReturn(Optional.of(new ToolCallingProbePort.Outcome(true, null, "old")));
    when(verifications.markVerified(id, "old")).thenReturn(false);

    var outcome = service.verify(id);

    assertThat(outcome.verified()).isFalse();
    assertThat(outcome.reason()).isEqualTo("CONFIG_CHANGED");
  }

  @Test
  void aFailingProbeIsNotRecorded() {
    when(probe.probe(id)).thenReturn(Optional.of(new ToolCallingProbePort.Outcome(false, "NO_TOOL_CALL")));

    assertThat(service.verify(id).reason()).isEqualTo("NO_TOOL_CALL");
    verify(verifications, never()).markVerified(org.mockito.ArgumentMatchers.eq(id), org.mockito.ArgumentMatchers.any());
  }

  @Test
  void aMissingDeploymentIsNotFound() {
    when(probe.probe(id)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.verify(id)).isInstanceOf(ResourceNotFoundException.class);
    verify(verifications, never()).markVerified(org.mockito.ArgumentMatchers.eq(id), org.mockito.ArgumentMatchers.any());
  }

  @Test
  void theControllerAuthorizesHumansAndServicesTheirOwnWayAndReturnsTheOutcome() {
    var auth = mock(GoldenSetAuthorization.class);
    var controller = new DeploymentToolCallingController(service, auth);
    when(probe.probe(id)).thenReturn(Optional.of(new ToolCallingProbePort.Outcome(false, "WRONG_TOOL")));

    when(auth.isHumanCaller()).thenReturn(true);
    var human = controller.verify(id);
    verify(auth).requirePermittedAccount();

    when(auth.isHumanCaller()).thenReturn(false);
    controller.verify(id);
    verify(auth).require();

    assertThat(human.deploymentId()).isEqualTo(id);
    assertThat(human.toolCallsVerified()).isFalse();
    assertThat(human.reason()).isEqualTo("WRONG_TOOL");
  }
}
