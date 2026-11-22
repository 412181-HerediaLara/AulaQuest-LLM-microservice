package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.Credential;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialSecrets;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialStatus;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyRouting;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyNotAllowedException;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** La key de un alumno solo sale en el asistente, para su dueño y mientras siga siendo su key. */
class GatewayStudentKeyTest {
  private static final UUID CREDENTIAL = UUID.randomUUID();
  private static final UUID ORGANIZATION = UUID.randomUUID();
  private static final UUID ANA = UUID.randomUUID();
  private static final UUID BETO = UUID.randomUUID();
  private static final UUID COURSE = UUID.randomUUID();

  private final ProviderCredentialPort credentials = mock(ProviderCredentialPort.class);
  private final PersonalKeyRouting personalKeys = mock(PersonalKeyRouting.class);
  private final StudentAssistantKeyPort studentKeys = mock(StudentAssistantKeyPort.class);
  private final OrganizationScopeContext organizations = mock(OrganizationScopeContext.class);
  private GatewayTargetRevision revisions;

  @BeforeEach
  void gateway() {
    when(credentials.get(CREDENTIAL)).thenReturn(Optional.of(studentCredential(ANA)));
    when(organizations.organizationId()).thenReturn(Optional.of(ORGANIZATION));
    when(studentKeys.ownsCredential(ORGANIZATION, ANA, CREDENTIAL)).thenReturn(true);
    revisions = new GatewayTargetRevision(credentials, Optional.of(personalKeys));
    revisions.setStudentKeys(studentKeys, organizations);
  }

  @Test
  void theOwnerCallsFromTheAssistantAsAPersonalCallWithoutThePersonalKeyActivation() {
    var attribution = new AiCallAttribution(AiCallDomain.ASSISTANT, COURSE, ANA);

    String active = dispatch(revisions, spec(attribution, ModelFunction.CODE_AGENT),
        resolved -> String.valueOf(PersonalKeyCall.active()));

    assertThat(active).isEqualTo("true");
    verify(personalKeys, never()).admits(any(), any(), any(), any());
  }

  @Test
  void bothFunctionsOfTheAssistantAreAdmitted() {
    var attribution = new AiCallAttribution(AiCallDomain.ASSISTANT, COURSE, ANA);

    assertThat(resolve(revisions, spec(attribution, ModelFunction.TUTOR))).isNotNull();
    assertThat(resolve(revisions, spec(attribution, ModelFunction.CODE_AGENT))).isNotNull();
  }

  @Test
  void theKeyOfAnotherStudentIsRejected() {
    var attribution = new AiCallAttribution(AiCallDomain.ASSISTANT, COURSE, BETO);

    assertThatThrownBy(() -> resolve(revisions, spec(attribution, ModelFunction.CODE_AGENT)))
        .isInstanceOf(PersonalKeyNotAllowedException.class);
    assertThatThrownBy(() -> dispatch(revisions, spec(attribution, ModelFunction.CODE_AGENT), resolved -> "never"))
        .isInstanceOf(PersonalKeyNotAllowedException.class);
  }

  @Test
  void aCallWithoutAUserIsRejected() {
    var attribution = new AiCallAttribution(AiCallDomain.ASSISTANT, COURSE, null);

    assertThatThrownBy(() -> resolve(revisions, spec(attribution, ModelFunction.CODE_AGENT)))
        .isInstanceOf(PersonalKeyNotAllowedException.class);
  }

  @Test
  void theKeyNeverLeavesTheAssistantDomain() {
    for (AiCallDomain domain : AiCallDomain.values()) {
      if (domain == AiCallDomain.ASSISTANT) {
        continue;
      }
      var attribution = new AiCallAttribution(domain, COURSE, ANA);
      assertThatThrownBy(() -> resolve(revisions, spec(attribution, ModelFunction.TUTOR)))
          .as(domain.name()).isInstanceOf(PersonalKeyNotAllowedException.class);
    }
  }

  @Test
  void theKeyNeverServesOtherFunctionsOfTheAssistantDomain() {
    var attribution = new AiCallAttribution(AiCallDomain.ASSISTANT, COURSE, ANA);

    for (ModelFunction function : ModelFunction.values()) {
      if (function == ModelFunction.TUTOR || function == ModelFunction.CODE_AGENT) {
        continue;
      }
      assertThatThrownBy(() -> resolve(revisions, spec(attribution, function)))
          .as(function.name()).isInstanceOf(PersonalKeyNotAllowedException.class);
    }
  }

  @Test
  void aKeyThatIsNoLongerTheStudentKeyOfThatOrganizationIsRejected() {
    when(studentKeys.ownsCredential(ORGANIZATION, ANA, CREDENTIAL)).thenReturn(false);
    var attribution = new AiCallAttribution(AiCallDomain.ASSISTANT, COURSE, ANA);

    assertThatThrownBy(() -> resolve(revisions, spec(attribution, ModelFunction.CODE_AGENT)))
        .isInstanceOf(PersonalKeyNotAllowedException.class);
  }

  @Test
  void withoutAnOrganizationOrWithoutTheStudentKeysTheKeyIsRejected() {
    var attribution = new AiCallAttribution(AiCallDomain.ASSISTANT, COURSE, ANA);
    when(organizations.organizationId()).thenReturn(Optional.empty());
    assertThatThrownBy(() -> resolve(revisions, spec(attribution, ModelFunction.CODE_AGENT)))
        .isInstanceOf(PersonalKeyNotAllowedException.class);

    var bare = new GatewayTargetRevision(credentials, Optional.of(personalKeys));
    assertThatThrownBy(() -> resolve(bare, spec(attribution, ModelFunction.CODE_AGENT)))
        .isInstanceOf(PersonalKeyNotAllowedException.class);
  }

  @Test
  void aTeacherPersonalKeyStillNeverServesTheAssistant() {
    when(credentials.get(CREDENTIAL)).thenReturn(Optional.of(teacherCredential(ANA)));
    var attribution = new AiCallAttribution(AiCallDomain.ASSISTANT, COURSE, ANA);

    assertThatThrownBy(() -> resolve(revisions, spec(attribution, ModelFunction.CODE_AGENT)))
        .isInstanceOf(PersonalKeyNotAllowedException.class);
    verify(studentKeys, never()).ownsCredential(any(), any(), any());
  }

  @Test
  void aKeyOutsideAPracticeAttemptIsRejectedForEveryCondition() {
    var attribution = new AiCallAttribution(AiCallDomain.ASSISTANT, COURSE, ANA);
    var other = UUID.randomUUID();
    var spec = spec(attribution, ModelFunction.TUTOR);
    var wrong = java.util.List.of(
        new GatewayTargetRevision.StudentTurn("ASSESSMENT", ATTEMPT, ATTEMPT),
        new GatewayTargetRevision.StudentTurn(null, ATTEMPT, ATTEMPT),
        new GatewayTargetRevision.StudentTurn("PRACTICE", other, ATTEMPT),
        new GatewayTargetRevision.StudentTurn("PRACTICE", null, null),
        new GatewayTargetRevision.StudentTurn("PRACTICE", ATTEMPT, null));
    for (var turn : wrong) {
      assertThatThrownBy(() -> GatewayTargetRevision.StudentTurn.with(turn, () -> revisions.resolve(spec)))
          .as(String.valueOf(turn)).isInstanceOf(PersonalKeyNotAllowedException.class);
    }
    assertThatThrownBy(() -> revisions.resolve(spec)).isInstanceOf(PersonalKeyNotAllowedException.class);
  }

  @Test
  void theTurnScopeIsRestoredWhenItEnds() {
    var attribution = new AiCallAttribution(AiCallDomain.ASSISTANT, COURSE, ANA);
    var spec = spec(attribution, ModelFunction.TUTOR);
    var practice = new GatewayTargetRevision.StudentTurn("PRACTICE", ATTEMPT, ATTEMPT);
    GatewayTargetRevision.StudentTurn.with(practice, () -> {
      GatewayTargetRevision.StudentTurn.with(new GatewayTargetRevision.StudentTurn("ASSESSMENT", ATTEMPT, ATTEMPT),
          () -> assertThatThrownBy(() -> revisions.resolve(spec)).isInstanceOf(PersonalKeyNotAllowedException.class));
      return assertThat(revisions.resolve(spec)).isNotNull();
    });
    assertThatThrownBy(() -> revisions.resolve(spec)).isInstanceOf(PersonalKeyNotAllowedException.class);
  }

  @Test
  void aKeyOutsideTheAssistantDomainIsRejectedEvenInAPracticeAttempt() {
    var attribution = new AiCallAttribution(AiCallDomain.EVALUATOR, COURSE, ANA);

    assertThatThrownBy(() -> resolve(revisions, spec(attribution, ModelFunction.TUTOR)))
        .isInstanceOf(PersonalKeyNotAllowedException.class);
  }

  @Test
  void theOwnerCallsFromTheirNotebookWithTheAgent() {
    var attribution = new AiCallAttribution(AiCallDomain.AGENT, COURSE, ANA);

    assertThat(inNotebook(COURSE, ANA, () -> revisions.resolve(spec(attribution, ModelFunction.AGENT)))).isNotNull();
    verify(personalKeys, never()).admits(any(), any(), any(), any());
  }

  @Test
  void theAgentOutsideTheNotebookOfThatStudentAndCourseIsRejected() {
    var attribution = new AiCallAttribution(AiCallDomain.AGENT, COURSE, ANA);
    var spec = spec(attribution, ModelFunction.AGENT);

    // El agente del curso y las menciones llaman con AGENT sin abrir el cuaderno.
    assertThatThrownBy(() -> revisions.resolve(spec)).isInstanceOf(PersonalKeyNotAllowedException.class);
    assertThatThrownBy(() -> resolve(revisions, spec)).isInstanceOf(PersonalKeyNotAllowedException.class);
    assertThatThrownBy(() -> inNotebook(UUID.randomUUID(), ANA, () -> revisions.resolve(spec)))
        .isInstanceOf(PersonalKeyNotAllowedException.class);
    assertThatThrownBy(() -> inNotebook(COURSE, BETO, () -> revisions.resolve(spec)))
        .isInstanceOf(PersonalKeyNotAllowedException.class);
    var tutor = spec(attribution, ModelFunction.TUTOR);
    assertThatThrownBy(() -> inNotebook(COURSE, ANA, () -> revisions.resolve(tutor)))
        .isInstanceOf(PersonalKeyNotAllowedException.class);
    var assistant = spec(new AiCallAttribution(AiCallDomain.ASSISTANT, COURSE, ANA), ModelFunction.AGENT);
    assertThatThrownBy(() -> inNotebook(COURSE, ANA, () -> revisions.resolve(assistant)))
        .isInstanceOf(PersonalKeyNotAllowedException.class);
  }

  @Test
  void inTheNotebookTheKeyOfAnotherStudentOrWithoutOwnerIsRejected() {
    var beto = spec(new AiCallAttribution(AiCallDomain.AGENT, COURSE, BETO), ModelFunction.AGENT);
    assertThatThrownBy(() -> inNotebook(COURSE, BETO, () -> revisions.resolve(beto)))
        .isInstanceOf(PersonalKeyNotAllowedException.class);

    var ana = spec(new AiCallAttribution(AiCallDomain.AGENT, COURSE, ANA), ModelFunction.AGENT);
    when(studentKeys.ownsCredential(ORGANIZATION, ANA, CREDENTIAL)).thenReturn(false);
    assertThatThrownBy(() -> inNotebook(COURSE, ANA, () -> revisions.resolve(ana)))
        .isInstanceOf(PersonalKeyNotAllowedException.class);

    when(credentials.get(CREDENTIAL)).thenReturn(Optional.of(studentCredential(null)));
    assertThatThrownBy(() -> inNotebook(COURSE, ANA, () -> revisions.resolve(ana)))
        .isInstanceOf(PersonalKeyNotAllowedException.class);
  }

  @Test
  void theNotebookScopeIsRestoredWhenItEnds() {
    var spec = spec(new AiCallAttribution(AiCallDomain.AGENT, COURSE, ANA), ModelFunction.AGENT);

    inNotebook(COURSE, ANA, () -> inNotebook(COURSE, BETO,
        () -> assertThatThrownBy(() -> revisions.resolve(spec)).isInstanceOf(PersonalKeyNotAllowedException.class)));
    assertThatThrownBy(() -> revisions.resolve(spec)).isInstanceOf(PersonalKeyNotAllowedException.class);
  }

  @Test
  void theScopeLabelsAreTheOnesTheClientSees() {
    assertThat(revisions.scopeLabel(CREDENTIAL)).isEqualTo("STUDENT");
    when(credentials.get(CREDENTIAL)).thenReturn(Optional.of(globalCredential()));
    assertThat(revisions.scopeLabel(CREDENTIAL)).isEqualTo("SYSTEM");
    assertThat(revisions.scopeLabel(null)).isNull();
  }

  private static final UUID ATTEMPT = UUID.randomUUID();

  private static GatewayExecutor.Spec<String> resolve(GatewayTargetRevision gate, GatewayExecutor.Spec<String> spec) {
    return GatewayTargetRevision.StudentTurn.with(new GatewayTargetRevision.StudentTurn("PRACTICE", ATTEMPT, ATTEMPT),
        () -> gate.resolve(spec));
  }

  private static <T> T inNotebook(UUID course, UUID student, java.util.function.Supplier<T> body) {
    return GatewayTargetRevision.StudentNotebook.with(new GatewayTargetRevision.StudentNotebook(course, student), body);
  }

  private static String dispatch(GatewayTargetRevision gate, GatewayExecutor.Spec<String> spec,
      java.util.function.Function<GatewayExecutor.Spec<String>, String> body) {
    return GatewayTargetRevision.StudentTurn.with(new GatewayTargetRevision.StudentTurn("PRACTICE", ATTEMPT, ATTEMPT),
        () -> gate.dispatch(spec, body));
  }

  private static GatewayExecutor.Spec<String> spec(AiCallAttribution attribution, ModelFunction function) {
    return new GatewayExecutor.Spec<>(new GatewayExecutor.Target(function, "fake", "m", CREDENTIAL, null),
        new GatewayExecutor.Execution<>(1, Duration.ofSeconds(1),
            new GatewayExecutor.Callbacks<>(() -> "ok", text -> new int[] {1, 1}, text -> { })),
        new GatewayExecutor.FailurePolicy("timeout", "falló", ModelTimeoutException::new, false), attribution);
  }

  private static Credential studentCredential(UUID owner) {
    return new Credential(new CredentialIdentity(CREDENTIAL, "fake", "Asistente", ORGANIZATION, "STUDENT"),
        new CredentialSecrets(null, null, "****", "tpi/g03/llm-providers/students/x", 1),
        new CredentialStatus(Map.of(), "ACTIVE", Instant.EPOCH, null, null, owner));
  }

  private static Credential teacherCredential(UUID owner) {
    return new Credential(new CredentialIdentity(CREDENTIAL, "fake", "Mi key"),
        new CredentialSecrets(null, null, "****", "tpi/g03/llm-providers/users/x", 1),
        new CredentialStatus(Map.of(), "ACTIVE", Instant.EPOCH, null, null, owner));
  }

  private static Credential globalCredential() {
    return new Credential(new CredentialIdentity(CREDENTIAL, "fake", "Sistema"),
        new CredentialSecrets(null, null, "****", "tpi/g03/llm-providers/global/x", 1),
        new CredentialStatus(Map.of(), "ACTIVE", Instant.EPOCH, null, null, null));
  }
}
