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
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseOrganizationQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort.Activation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort.Model;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderAvailabilityPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.Credential;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialSecrets;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialStatus;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayTargetRevision;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyNotAllowedException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Una key personal de la organización A no se admite, no se activa ni se usa en un curso de la B
 * (fase 1a). Corre los servicios reales; solo los puertos están simulados. */
class PersonalKeyOrganizationIsolationTest {
  private static final PersonalKeyActivationService.Options ACCEPT =
      PersonalKeyActivationService.Options.accepting("v2");
  private static final UUID ORG_A = UUID.fromString("a0000000-0000-4000-8000-00000000000a");
  private static final UUID ORG_B = UUID.fromString("b0000000-0000-4000-8000-00000000000b");
  private static final UUID COURSE_A = UUID.randomUUID();
  private static final UUID COURSE_B = UUID.randomUUID();
  private static final UUID UNREGISTERED_COURSE = UUID.randomUUID();
  private static final UUID TEACHER = UUID.randomUUID();
  private static final UUID CREDENTIAL = UUID.randomUUID();
  private static final UUID DEPLOYMENT = UUID.randomUUID();

  private final CourseOrganizationQueryPort courses = mock(CourseOrganizationQueryPort.class);
  private final ProviderCredentialPort credentials = mock(ProviderCredentialPort.class);
  private final PersonalKeyActivationPort activations = mock(PersonalKeyActivationPort.class);
  private final CourseModelAssignmentPort models = mock(CourseModelAssignmentPort.class);
  private final ProviderAvailabilityPort providers = mock(ProviderAvailabilityPort.class);
  private final PersonalKeyOrganization organization =
      new PersonalKeyOrganization(courses, credentials, ORG_A.toString());
  private final PersonalKeyRouting routing = new PersonalKeyRouting(activations, organization);
  private final PersonalKeyActivationService service = new PersonalKeyActivationService(activations, models,
      providers, organization, new PersonalKeyTerms(""), Clock.fixed(Instant.parse("2026-11-09T12:00:00Z"), ZoneOffset.UTC));
  private final GatewayTargetRevision gateway = new GatewayTargetRevision(credentials, Optional.of(routing));

  PersonalKeyOrganizationIsolationTest() {
    when(courses.find(COURSE_A)).thenReturn(Optional.of(ORG_A));
    when(courses.find(COURSE_B)).thenReturn(Optional.of(ORG_B));
    when(courses.find(UNREGISTERED_COURSE)).thenReturn(Optional.empty());
    when(providers.isInstalled("fake")).thenReturn(true);
    // La activación existe en los dos cursos (dato viejo): solo la organización de la key decide.
    when(activations.find(any(), eq(PersonalKeyUse.TUTOR), any())).thenAnswer(call -> Optional.of(
        activation((UUID) call.getArgument(0))));
  }

  @Test
  void aKeyOfOrganizationAIsAdmittedInACourseOfAAndNeverInACourseOfB() {
    keyOf(ORG_A);

    assertThat(routing.admits(tutorCall(COURSE_A), ModelFunction.TUTOR, CREDENTIAL, TEACHER)).isTrue();
    assertThat(routing.admits(tutorCall(COURSE_B), ModelFunction.TUTOR, CREDENTIAL, TEACHER)).isFalse();
  }

  @Test
  void theGatewayRefusesTheKeyOfAnotherOrganizationAndLetsTheOwnOneThrough() {
    keyOf(ORG_A);

    assertThat(gateway.resolve(spec(tutorCall(COURSE_A))).credentialId()).isEqualTo(CREDENTIAL);
    assertThatThrownBy(() -> gateway.resolve(spec(tutorCall(COURSE_B))))
        .isInstanceOf(PersonalKeyNotAllowedException.class);
    assertThatThrownBy(() -> gateway.dispatch(spec(tutorCall(COURSE_B)), resolved -> "never"))
        .isInstanceOf(PersonalKeyNotAllowedException.class);
  }

  @Test
  void aKeyOfOrganizationAIsNotActivatedInACourseOfB() {
    keyOf(ORG_A);
    when(models.candidates(List.of(DEPLOYMENT))).thenReturn(List.of(
        new Candidate(DEPLOYMENT, true, new CandidateKey(CREDENTIAL, null, TEACHER), "chat", "fake", "m")));

    assertThatThrownBy(() -> service.activate(COURSE_B, PersonalKeyUse.TUTOR, DEPLOYMENT, TEACHER, ACCEPT))
        .isInstanceOfSatisfying(CodedException.class,
            error -> assertThat(error.code()).isEqualTo("LLM_DEPLOYMENT_FOREIGN_SCOPE"));
    verify(activations, never()).put(any(), any(), any(), any(), any());
  }

  @Test
  void aKeyWithoutOrganizationCannotBeActivatedOrUsedUntilItGetsOne() {
    keyOf(null);
    when(models.candidates(List.of(DEPLOYMENT))).thenReturn(List.of(
        new Candidate(DEPLOYMENT, true, new CandidateKey(CREDENTIAL, null, TEACHER), "chat", "fake", "m")));

    assertThatThrownBy(() -> service.activate(COURSE_A, PersonalKeyUse.TUTOR, DEPLOYMENT, TEACHER, ACCEPT))
        .isInstanceOf(CodedException.class);
    assertThat(routing.admits(tutorCall(COURSE_A), ModelFunction.TUTOR, CREDENTIAL, TEACHER)).isFalse();
  }

  @Test
  void aCourseWithoutARegistryRowBelongsToTheDefaultOrganization() {
    keyOf(ORG_A);
    assertThat(organization.credentialInCourseOrganization(CREDENTIAL, UNREGISTERED_COURSE)).isTrue();

    keyOf(ORG_B);
    assertThat(organization.credentialInCourseOrganization(CREDENTIAL, UNREGISTERED_COURSE)).isFalse();
    assertThat(organization.credentialInCourseOrganization(CREDENTIAL, COURSE_B)).isTrue();
  }

  @Test
  void withoutADefaultOrganizationAnUnregisteredCourseMatchesNothing() {
    var noDefault = new PersonalKeyOrganization(courses, credentials, " ");
    var invalid = new PersonalKeyOrganization(courses, credentials, "no-es-un-uuid");
    keyOf(ORG_A);

    assertThat(noDefault.credentialInCourseOrganization(CREDENTIAL, UNREGISTERED_COURSE)).isFalse();
    assertThat(invalid.credentialInCourseOrganization(CREDENTIAL, UNREGISTERED_COURSE)).isFalse();
    assertThat(noDefault.credentialInCourseOrganization(CREDENTIAL, COURSE_A)).isTrue();
    assertThat(noDefault.credentialInCourseOrganization(null, COURSE_A)).isFalse();
    assertThat(noDefault.credentialInCourseOrganization(CREDENTIAL, null)).isFalse();
    when(credentials.get(CREDENTIAL)).thenReturn(Optional.empty());
    assertThat(noDefault.credentialInCourseOrganization(CREDENTIAL, COURSE_A)).isFalse();
  }

  private void keyOf(UUID organizationId) {
    when(credentials.get(CREDENTIAL)).thenReturn(Optional.of(new Credential(
        new CredentialIdentity(CREDENTIAL, "fake", "Mi key", organizationId),
        new CredentialSecrets(null, null, "****", "tpi/g03/llm-providers/users/x", 1),
        new CredentialStatus(Map.of(), "ACTIVE", Instant.EPOCH, null, null, TEACHER))));
  }

  private static AiCallAttribution tutorCall(UUID course) {
    return new AiCallAttribution(AiCallDomain.TUTOR, course, UUID.randomUUID());
  }

  private static Activation activation(UUID course) {
    return new Activation(TEACHER, course, PersonalKeyUse.TUTOR, new Model(
        new ModelDeploymentSummary(DEPLOYMENT, "fake", "m", "1", "ENABLED"), false, CREDENTIAL, "Mi key", "ACTIVE",
        TEACHER), Instant.EPOCH);
  }

  private static GatewayExecutor.Spec<String> spec(AiCallAttribution attribution) {
    return new GatewayExecutor.Spec<>(
        new GatewayExecutor.Target(ModelFunction.TUTOR, "fake", "m", CREDENTIAL, null),
        new GatewayExecutor.Execution<>(1, Duration.ofSeconds(1),
            new GatewayExecutor.Callbacks<>(() -> "ok", text -> new int[] {1, 1}, text -> { })),
        new GatewayExecutor.FailurePolicy("timeout", "falló", ModelTimeoutException::new, false), attribution);
  }
}
