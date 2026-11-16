package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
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
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort.Deactivated;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort.Model;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort.Settings;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderAvailabilityPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyActivationService.Options;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Fase 3: términos, tope por alumno, reemplazo y desactivación por rol de la activación docente. */
class PersonalKeyActivationLifecycleTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID TEACHER = UUID.randomUUID();
  private static final UUID OTHER = UUID.randomUUID();
  private static final UUID DEPLOYMENT = UUID.randomUUID();
  private static final UUID CREDENTIAL = UUID.randomUUID();
  private static final Instant NOW = Instant.parse("2026-11-10T12:00:00Z");
  private static final String RECOMMENDED = "openai/gpt-oss-120b";

  private final PersonalKeyActivationPort activations = mock(PersonalKeyActivationPort.class);
  private final CourseModelAssignmentPort models = mock(CourseModelAssignmentPort.class);
  private final ProviderAvailabilityPort providers = mock(ProviderAvailabilityPort.class);
  private final PersonalKeyOrganization organizations = mock(PersonalKeyOrganization.class);
  private final PersonalKeyActivationService service = new PersonalKeyActivationService(activations, models,
      providers, organizations, new PersonalKeyTerms(""), Clock.fixed(NOW, ZoneOffset.UTC));

  @BeforeEach
  void aUsableRecommendedModelOfTheTeacher() {
    when(providers.isInstalled("fake")).thenReturn(true);
    when(organizations.credentialInCourseOrganization(any(), any())).thenReturn(true);
    when(models.candidates(java.util.List.of(DEPLOYMENT))).thenReturn(java.util.List.of(
        new Candidate(DEPLOYMENT, true, new CandidateKey(CREDENTIAL, null, TEACHER), "chat", "fake", RECOMMENDED)));
    // Lo que se lee de vuelta después de guardar.
    when(activations.find(COURSE, PersonalKeyUse.TUTOR, TEACHER))
        .thenReturn(Optional.of(held(TEACHER, PersonalKeyUse.TUTOR)));
    when(activations.find(COURSE, PersonalKeyUse.GENERATOR, TEACHER))
        .thenReturn(Optional.of(held(TEACHER, PersonalKeyUse.GENERATOR)));
  }

  @Test
  void withoutAcceptingTheTermsNothingIsActivated() {
    assertTermsRequired(Options.accepting(null));
    assertTermsRequired(Options.accepting(""));
    verify(activations, never()).put(any(), any(), any(), any(), any());
  }

  @Test
  void anOldTermsVersionIsRejectedAndTheCurrentOneIsReported() {
    assertThatThrownBy(() -> service.activate(COURSE, PersonalKeyUse.TUTOR, DEPLOYMENT, TEACHER,
        Options.accepting("v1"))).isInstanceOfSatisfying(CodedException.class, error -> {
          assertThat(error.code()).isEqualTo("LLM_PERSONAL_KEY_TERMS_REQUIRED");
          assertThat(error.params()).containsEntry("requiredVersion", "v2");
        });
    verify(activations, never()).put(any(), any(), any(), any(), any());
  }

  @Test
  void theCurrentTermsVersionAndTheMomentOfAcceptanceAreSaved() {
    service.activate(COURSE, PersonalKeyUse.TUTOR, DEPLOYMENT, TEACHER, Options.accepting(" v2 "));

    verify(activations).put(TEACHER, COURSE, PersonalKeyUse.TUTOR, DEPLOYMENT,
        new Settings(null, null, "v2", NOW));
  }

  @Test
  void theStudentCapTravelsWithItsPeriod() {
    service.activate(COURSE, PersonalKeyUse.TUTOR, DEPLOYMENT, TEACHER,
        new Options("v2", new BigDecimal("2.50"), "WEEK", false));

    verify(activations).put(TEACHER, COURSE, PersonalKeyUse.TUTOR, DEPLOYMENT,
        new Settings(new BigDecimal("2.50"), "WEEK", "v2", NOW));
  }

  @Test
  void anInvalidStudentCapIsRejectedBeforeSavingAnything() {
    assertCapRejected(PersonalKeyUse.TUTOR, new BigDecimal("-1"), "WEEK", "VALIDATION_OUT_OF_RANGE");
    assertCapRejected(PersonalKeyUse.TUTOR, new BigDecimal("100000000"), "WEEK", "VALIDATION_OUT_OF_RANGE");
    assertCapRejected(PersonalKeyUse.TUTOR, BigDecimal.ONE, null, "VALIDATION_REQUIRED");
    assertCapRejected(PersonalKeyUse.TUTOR, BigDecimal.ONE, "YEAR", "VALIDATION_INVALID_VALUE");
    assertCapRejected(PersonalKeyUse.GENERATOR, BigDecimal.ONE, "WEEK", "VALIDATION_INVALID_VALUE");
    verify(activations, never()).put(any(), any(), any(), any(), any());
  }

  @Test
  void replacingTheKeyOfAnotherTeacherNeedsConfirmation() {
    when(activations.find(COURSE, PersonalKeyUse.TUTOR, null))
        .thenReturn(Optional.of(held(OTHER, PersonalKeyUse.TUTOR)));

    assertThatThrownBy(() -> service.activate(COURSE, PersonalKeyUse.TUTOR, DEPLOYMENT, TEACHER,
        Options.accepting("v2"))).isInstanceOfSatisfying(CodedException.class, error -> {
          assertThat(error.code()).isEqualTo("LLM_PERSONAL_KEY_REPLACE_CONFIRMATION_REQUIRED");
          assertThat(error.params()).containsEntry("ownerUserId", OTHER);
        });
    verify(activations, never()).put(any(), any(), any(), any(), any());
  }

  @Test
  void withTheConfirmationTheKeyOfAnotherTeacherIsReplaced() {
    when(activations.find(COURSE, PersonalKeyUse.TUTOR, null))
        .thenReturn(Optional.of(held(OTHER, PersonalKeyUse.TUTOR)));

    service.activate(COURSE, PersonalKeyUse.TUTOR, DEPLOYMENT, TEACHER, new Options("v2", null, null, true));

    verify(activations).put(eq(TEACHER), eq(COURSE), eq(PersonalKeyUse.TUTOR), eq(DEPLOYMENT), any());
  }

  @Test
  void myOwnKeyIsChangedWithoutConfirmationAndTheGeneratorIsNeverReplaced() {
    when(activations.find(COURSE, PersonalKeyUse.TUTOR, null))
        .thenReturn(Optional.of(held(TEACHER, PersonalKeyUse.TUTOR)));
    when(activations.find(COURSE, PersonalKeyUse.GENERATOR, null))
        .thenReturn(Optional.of(held(OTHER, PersonalKeyUse.GENERATOR)));

    service.activate(COURSE, PersonalKeyUse.TUTOR, DEPLOYMENT, TEACHER, Options.accepting("v2"));
    service.activate(COURSE, PersonalKeyUse.GENERATOR, DEPLOYMENT, TEACHER, Options.accepting("v2"));

    verify(activations).put(eq(TEACHER), eq(COURSE), eq(PersonalKeyUse.TUTOR), eq(DEPLOYMENT), any());
    verify(activations).put(eq(TEACHER), eq(COURSE), eq(PersonalKeyUse.GENERATOR), eq(DEPLOYMENT), any());
  }

  @Test
  void theOwnerDeactivatesTheirKeyWithoutAskingForTheirRole() {
    when(activations.find(COURSE, PersonalKeyUse.TUTOR, TEACHER))
        .thenReturn(Optional.of(held(TEACHER, PersonalKeyUse.TUTOR)));
    when(activations.delete(COURSE, PersonalKeyUse.TUTOR, TEACHER)).thenReturn(true);

    assertThat(service.deactivate(COURSE, PersonalKeyUse.TUTOR, TEACHER, () -> {
      throw new AssertionError("el dueño no necesita ser GESTOR");
    })).isTrue();
  }

  @Test
  void theCourseManagerDeactivatesTheKeyOfAnotherTeacherWithAReason() {
    when(activations.find(COURSE, PersonalKeyUse.TUTOR, OTHER))
        .thenReturn(Optional.of(held(TEACHER, PersonalKeyUse.TUTOR)));
    when(activations.deactivateAs(COURSE, PersonalKeyUse.TUTOR, TEACHER, OTHER, "DEACTIVATED_BY_COURSE_MANAGER"))
        .thenReturn(Optional.of(new Deactivated(COURSE, "tutor", TEACHER, NOW, OTHER, "x")));

    assertThat(service.deactivate(COURSE, PersonalKeyUse.TUTOR, OTHER, () -> true)).isTrue();

    verify(activations, never()).delete(any(), any(), any());
  }

  @Test
  void anotherTeacherWhoIsNotTheManagerCannotDeactivateIt() {
    when(activations.find(COURSE, PersonalKeyUse.TUTOR, OTHER))
        .thenReturn(Optional.of(held(TEACHER, PersonalKeyUse.TUTOR)));

    assertThatThrownBy(() -> service.deactivate(COURSE, PersonalKeyUse.TUTOR, OTHER, () -> false))
        .isInstanceOfSatisfying(CodedException.class,
            error -> assertThat(error.code()).isEqualTo("LLM_PERSONAL_KEY_DEACTIVATION_FORBIDDEN"));
    verify(activations, never()).delete(any(), any(), any());
    verify(activations, never()).deactivateAs(any(), any(), any(), any(), any());
  }

  @Test
  void theGeneratorIsDeactivatedOnlyByItsOwnerEvenForTheManager() {
    // find(generator, actor) solo ve la activación del propio actor: la de otro docente ni se toca.
    when(activations.find(COURSE, PersonalKeyUse.GENERATOR, OTHER)).thenReturn(Optional.empty());

    assertThat(service.deactivate(COURSE, PersonalKeyUse.GENERATOR, OTHER, () -> true)).isFalse();

    verify(activations, never()).delete(any(), any(), any());
    verify(activations, never()).deactivateAs(any(), any(), any(), any(), any());
  }

  @Test
  void onlyTheOwnerChangesTheStudentCap() {
    when(activations.find(COURSE, PersonalKeyUse.TUTOR, OTHER))
        .thenReturn(Optional.of(held(TEACHER, PersonalKeyUse.TUTOR)));

    assertThatThrownBy(() -> service.updateStudentCap(COURSE, PersonalKeyUse.TUTOR, OTHER, BigDecimal.ONE, "MONTH"))
        .isInstanceOfSatisfying(CodedException.class,
            error -> assertThat(error.code()).isEqualTo("FORBIDDEN"));
    verify(activations, never()).updateStudentCap(any(), any(), any(), any(), any());
  }

  @Test
  void theOwnerSetsAndRemovesTheStudentCap() {
    var mine = held(TEACHER, PersonalKeyUse.TUTOR);
    when(activations.find(COURSE, PersonalKeyUse.TUTOR, TEACHER)).thenReturn(Optional.of(mine));

    service.updateStudentCap(COURSE, PersonalKeyUse.TUTOR, TEACHER, new BigDecimal("3"), "COURSE");
    service.updateStudentCap(COURSE, PersonalKeyUse.TUTOR, TEACHER, null, "COURSE");

    verify(activations).updateStudentCap(COURSE, PersonalKeyUse.TUTOR, TEACHER, new BigDecimal("3"), "COURSE");
    verify(activations).updateStudentCap(COURSE, PersonalKeyUse.TUTOR, TEACHER, null, null);
  }

  @Test
  void changingTheCapOfAnAbsentActivationIsNotFound() {
    assertThatThrownBy(() -> service.updateStudentCap(COURSE, PersonalKeyUse.AGENT, TEACHER, BigDecimal.ONE, "MONTH"))
        .isInstanceOfSatisfying(CodedException.class,
            error -> assertThat(error.code()).isEqualTo("LLM_DEPLOYMENT_NOT_FOUND"));
  }

  @Test
  void theAdminDeactivatesWithAReasonAndTheGeneratorNeedsItsOwner() {
    var done = new Deactivated(COURSE, "tutor", TEACHER, NOW, OTHER, "Uso indebido");
    when(activations.deactivateAs(COURSE, PersonalKeyUse.TUTOR, null, OTHER, "Uso indebido"))
        .thenReturn(Optional.of(done));

    assertThat(service.adminDeactivate(COURSE, PersonalKeyUse.TUTOR, null, OTHER, "Uso indebido")).isEqualTo(done);
    assertThatThrownBy(() -> service.adminDeactivate(COURSE, PersonalKeyUse.GENERATOR, null, OTHER, "x"))
        .isInstanceOfSatisfying(CodedException.class,
            error -> assertThat(error.code()).isEqualTo("VALIDATION_ERROR"));
    assertThatThrownBy(() -> service.adminDeactivate(COURSE, PersonalKeyUse.AGENT, null, OTHER, "x"))
        .isInstanceOfSatisfying(CodedException.class,
            error -> assertThat(error.code()).isEqualTo("LLM_DEPLOYMENT_NOT_FOUND"));
  }

  private void assertTermsRequired(Options options) {
    assertThatThrownBy(() -> service.activate(COURSE, PersonalKeyUse.TUTOR, DEPLOYMENT, TEACHER, options))
        .isInstanceOfSatisfying(CodedException.class,
            error -> assertThat(error.code()).isEqualTo("LLM_PERSONAL_KEY_TERMS_REQUIRED"));
  }

  private void assertCapRejected(PersonalKeyUse use, BigDecimal usd, String period, String fieldCode) {
    assertThatThrownBy(() -> service.activate(COURSE, use, DEPLOYMENT, TEACHER, new Options("v2", usd, period, false)))
        .isInstanceOfSatisfying(CodedException.class, error -> {
          assertThat(error.code()).isEqualTo("VALIDATION_ERROR");
          assertThat(error.errors()).singleElement().satisfies(field -> assertThat(field).containsEntry("code", fieldCode));
        });
  }

  private static Activation held(UUID owner, PersonalKeyUse use) {
    return new Activation(owner, COURSE, use, new Model(new ModelDeploymentSummary(DEPLOYMENT, "fake", "m", "1",
        "ENABLED"), false, CREDENTIAL, "Mi Groq", "ACTIVE", owner), NOW);
  }
}
