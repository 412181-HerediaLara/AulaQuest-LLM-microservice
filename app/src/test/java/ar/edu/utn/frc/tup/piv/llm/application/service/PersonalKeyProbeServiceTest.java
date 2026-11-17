package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyProbePort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** "Probar" resuelve la activación del dueño, hace la inferencia real y devuelve el estado final. */
class PersonalKeyProbeServiceTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID TEACHER = UUID.randomUUID();
  private static final UUID CREDENTIAL = UUID.randomUUID();
  private static final CallerIdentity ACTOR = CallerIdentity.ofUser(TEACHER, "probe", "trace");

  private final PersonalKeyActivationService activations = mock(PersonalKeyActivationService.class);
  private final PersonalKeyProbePort port = mock(PersonalKeyProbePort.class);
  private final PersonalKeyProbeService service = new PersonalKeyProbeService(activations, port);

  @Test
  void probesTheOwnersKeyAndReturnsTheActivationAsItStays() {
    var entry = new PersonalKeyActivationService.Entry(PersonalKeyUse.TUTOR, TEACHER, true, "ACTIVE", null, null,
        Instant.EPOCH, null, null, null);
    when(activations.probeTarget(COURSE, PersonalKeyUse.TUTOR, TEACHER))
        .thenReturn(new PersonalKeyActivationService.ProbeTarget(CREDENTIAL, "m"));
    when(activations.entryOf(COURSE, PersonalKeyUse.TUTOR, TEACHER)).thenReturn(Optional.of(entry));

    assertThat(service.probe(COURSE, PersonalKeyUse.TUTOR, ACTOR)).isEqualTo(entry);
    verify(port).probe(CREDENTIAL, "m", ACTOR);
  }

  @Test
  void aSuccessfulProbeWakesWhatThePolicyWasHoldingInTheCourseAndAFailedOneDoesNot() {
    var wakeup = mock(ar.edu.utn.frc.tup.piv.llm.application.worker.AiHoldWakeup.class);
    service.setHoldWakeup(wakeup);
    var entry = new PersonalKeyActivationService.Entry(PersonalKeyUse.TUTOR, TEACHER, true, "ACTIVE", null, null,
        Instant.EPOCH, null, null, null);
    when(activations.probeTarget(COURSE, PersonalKeyUse.TUTOR, TEACHER))
        .thenReturn(new PersonalKeyActivationService.ProbeTarget(CREDENTIAL, "m"));
    when(activations.entryOf(COURSE, PersonalKeyUse.TUTOR, TEACHER)).thenReturn(Optional.of(entry));

    service.probe(COURSE, PersonalKeyUse.TUTOR, ACTOR);

    verify(wakeup).wake(COURSE);
    doThrow(new ProviderException("PROVIDER_HTTP_500", "rechazada", null, ProviderFailure.http(500)))
        .when(port).probe(eq(CREDENTIAL), eq("m"), any());
    assertThatThrownBy(() -> service.probe(COURSE, PersonalKeyUse.TUTOR, ACTOR)).isInstanceOf(ProviderException.class);
    verify(wakeup, org.mockito.Mockito.times(1)).wake(COURSE);
  }

  @Test
  void anActivationThatDisappearedDuringTheProbeIsNotA500() {
    when(activations.probeTarget(COURSE, PersonalKeyUse.TUTOR, TEACHER))
        .thenReturn(new PersonalKeyActivationService.ProbeTarget(CREDENTIAL, "m"));
    when(activations.entryOf(COURSE, PersonalKeyUse.TUTOR, TEACHER)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.probe(COURSE, PersonalKeyUse.TUTOR, ACTOR))
        .isInstanceOf(CodedException.class)
        .hasMessageContaining("ya no existe");
  }

  @Test
  void aFailedProbePropagatesAndTheActivationIsNotReadAgain() {
    when(activations.probeTarget(COURSE, PersonalKeyUse.TUTOR, TEACHER))
        .thenReturn(new PersonalKeyActivationService.ProbeTarget(CREDENTIAL, "m"));
    var failure = new ProviderException("PROVIDER_HTTP_500", "rechazada", null, ProviderFailure.http(500));
    doThrow(failure).when(port).probe(eq(CREDENTIAL), eq("m"), any());

    assertThatThrownBy(() -> service.probe(COURSE, PersonalKeyUse.TUTOR, ACTOR)).isSameAs(failure);
    verify(activations, never()).entryOf(any(), any(), any());
  }
}
