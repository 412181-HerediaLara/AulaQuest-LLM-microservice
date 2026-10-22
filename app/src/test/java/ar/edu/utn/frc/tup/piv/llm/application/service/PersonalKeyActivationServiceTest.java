package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseModelAssignmentPort.Candidate;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseModelAssignmentPort.CandidateKey;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort.Activation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort.Model;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderAvailabilityPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class PersonalKeyActivationServiceTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID TEACHER = UUID.randomUUID();
  private static final UUID OTHER = UUID.randomUUID();
  private static final UUID DEPLOYMENT = UUID.randomUUID();
  private static final UUID CREDENTIAL = UUID.randomUUID();
  private static final Instant NOW = Instant.parse("2026-10-21T12:00:00Z");

  private final PersonalKeyActivationPort activations = mock(PersonalKeyActivationPort.class);
  private final CourseModelAssignmentPort models = mock(CourseModelAssignmentPort.class);
  private final ProviderAvailabilityPort providers = mock(ProviderAvailabilityPort.class);
  private final PersonalKeyActivationService service =
      new PersonalKeyActivationService(activations, models, providers, Clock.fixed(NOW, ZoneOffset.UTC));

  @BeforeEach
  void installedProvider() {
    when(providers.isInstalled("fake")).thenReturn(true);
  }

  @Test
  void theOwnerSeesTheirModelAndLastFailureAndOthersOnlyWhoseTutorItIs() {
    when(activations.generator(COURSE, TEACHER)).thenReturn(Optional.of(activation(PersonalKeyUse.GENERATOR)));
    when(activations.tutor(COURSE)).thenReturn(Optional.of(activation(PersonalKeyUse.TUTOR)));
    Instant failed = NOW.minusSeconds(60);
    when(activations.lastFailure(COURSE, CREDENTIAL, NOW.minusSeconds(24 * 3600))).thenReturn(Optional.of(failed));

    var mine = service.view(COURSE, TEACHER);
    var theirs = service.view(COURSE, OTHER);

    assertThat(mine).extracting(PersonalKeyActivationService.Entry::use)
        .containsExactly(PersonalKeyUse.GENERATOR, PersonalKeyUse.TUTOR);
    assertThat(mine).allSatisfy(entry -> {
      assertThat(entry.mine()).isTrue();
      assertThat(entry.status()).isEqualTo("ACTIVE");
      assertThat(entry.model().credentialName()).isEqualTo("Mi Groq");
      assertThat(entry.lastFailureAt()).isEqualTo(failed);
    });
    assertThat(theirs).singleElement().satisfies(entry -> {
      assertThat(entry.use()).isEqualTo(PersonalKeyUse.TUTOR);
      assertThat(entry.owner()).isEqualTo(TEACHER);
      assertThat(entry.mine()).isFalse();
      assertThat(entry.model()).isNull();
      assertThat(entry.lastFailureAt()).isNull();
    });
    assertThat(service.view(COURSE, null)).singleElement()
        .satisfies(entry -> assertThat(entry.use()).isEqualTo(PersonalKeyUse.TUTOR));
  }

  @Test
  void activatesAModelOfOneOfTheTeachersOwnKeys() {
    when(models.candidates(List.of(DEPLOYMENT))).thenReturn(List.of(candidate(TEACHER, true, "chat")));
    when(activations.tutor(COURSE)).thenReturn(Optional.of(activation(PersonalKeyUse.TUTOR)));
    when(activations.generator(COURSE, TEACHER)).thenReturn(Optional.of(activation(PersonalKeyUse.GENERATOR)));

    var tutor = service.activate(COURSE, PersonalKeyUse.TUTOR, DEPLOYMENT, TEACHER);
    var generator = service.activate(COURSE, PersonalKeyUse.GENERATOR, DEPLOYMENT, TEACHER);

    assertThat(tutor.use()).isEqualTo(PersonalKeyUse.TUTOR);
    assertThat(generator.use()).isEqualTo(PersonalKeyUse.GENERATOR);
    verify(activations).put(TEACHER, COURSE, PersonalKeyUse.TUTOR, DEPLOYMENT);
    verify(activations).put(TEACHER, COURSE, PersonalKeyUse.GENERATOR, DEPLOYMENT);
  }

  @Test
  void rejectsSomeoneElsesKeyAPlatformKeyAndUnusableOrNonChatModels() {
    assertRejected(List.of(), "no existe");
    assertRejected(List.of(candidate(OTHER, true, "chat")), "tus keys personales");
    assertRejected(List.of(candidate(null, true, "chat")), "tus keys personales");
    assertRejected(List.of(candidate(TEACHER, false, "chat")), "no está habilitado");
    assertRejected(List.of(candidate(TEACHER, true, "embedding")), "modelo de chat");
    assertRejected(List.of(candidate(TEACHER, true, "moderation")), "modelo de chat");
    when(providers.isInstalled("fake")).thenReturn(false);
    assertRejected(List.of(candidate(TEACHER, true, "chat")), "no está habilitado");
    verify(activations, never()).put(any(), any(), any(), any());
  }

  @Test
  void anActivationThatWasNotSavedIsAConflict() {
    when(models.candidates(List.of(DEPLOYMENT))).thenReturn(List.of(candidate(TEACHER, true, "chat")));
    when(activations.tutor(COURSE)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.activate(COURSE, PersonalKeyUse.TUTOR, DEPLOYMENT, TEACHER))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void deactivatesThroughThePort() {
    when(activations.delete(COURSE, PersonalKeyUse.TUTOR, OTHER)).thenReturn(true);

    assertThat(service.deactivate(COURSE, PersonalKeyUse.TUTOR, OTHER)).isTrue();
    assertThat(service.deactivate(COURSE, PersonalKeyUse.GENERATOR, TEACHER)).isFalse();
  }

  @Test
  void aKeyThatStoppedBeingUsableShowsAsUnavailable() {
    var disabled = new Activation(TEACHER, COURSE, PersonalKeyUse.TUTOR,
        new Model(new ModelDeploymentSummary(DEPLOYMENT, "fake", "m", "1", "ENABLED"), true, CREDENTIAL, "Mi Groq",
            "ACTIVE", TEACHER), NOW);
    when(activations.tutor(COURSE)).thenReturn(Optional.of(disabled));

    assertThat(service.view(COURSE, OTHER)).singleElement()
        .satisfies(entry -> assertThat(entry.status()).isEqualTo("UNAVAILABLE"));
  }

  private void assertRejected(List<Candidate> found, String message) {
    when(models.candidates(List.of(DEPLOYMENT))).thenReturn(found);
    assertThatThrownBy(() -> service.activate(COURSE, PersonalKeyUse.GENERATOR, DEPLOYMENT, TEACHER))
        .isInstanceOf(CodedException.class).hasMessageContaining(message);
  }

  private static Candidate candidate(UUID owner, boolean usable, String kind) {
    return new Candidate(DEPLOYMENT, usable, new CandidateKey(CREDENTIAL, null, owner), kind, "fake");
  }

  private static Activation activation(PersonalKeyUse use) {
    return new Activation(TEACHER, COURSE, use, new Model(new ModelDeploymentSummary(DEPLOYMENT, "fake", "m", "1",
        "ENABLED"), false, CREDENTIAL, "Mi Groq", "ACTIVE", TEACHER), NOW);
  }
}
