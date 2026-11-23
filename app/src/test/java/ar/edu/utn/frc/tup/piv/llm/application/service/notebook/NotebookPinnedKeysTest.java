package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort.AvailableModel;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort.FunctionPin;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort.Policy;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookModelPreferencePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort.ModelRetention;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort.StoredKey;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.RetentionClass;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeyCatalog;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** El cuaderno ve los modelos que el curso fijó para la ayuda de código con los
 * mismos filtros del agente: proveedor admitido, habilitado por el ADMIN y con
 * la retención aceptada; y elige uno según las keys activas del alumno. */
class NotebookPinnedKeysTest {
  private static final UUID ORG = UUID.randomUUID();
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();
  private static final UUID GROQ_A = UUID.randomUUID();
  private static final UUID GROQ_B = UUID.randomUUID();
  private static final UUID OPENAI = UUID.randomUUID();
  private static final UUID GROQ_CREDENTIAL = UUID.randomUUID();
  private static final UUID OPENAI_CREDENTIAL = UUID.randomUUID();
  private static final ModelRetention ACCEPTED = new ModelRetention(RetentionClass.FORCED_NO_STORE, false);

  private final CourseStudentKeyPolicyPort policies = mock(CourseStudentKeyPolicyPort.class);
  private final StudentKeyCatalog catalog = mock(StudentKeyCatalog.class);
  private final StudentAssistantKeyPort keys = mock(StudentAssistantKeyPort.class);
  private final NotebookModelPreferencePort preferences = mock(NotebookModelPreferencePort.class);
  private final OrganizationScopeContext organizations = mock(OrganizationScopeContext.class);
  private final Set<UUID> enabled = new HashSet<>(Set.of(GROQ_A, GROQ_B, OPENAI));
  private final Map<UUID, ModelRetention> retention = new HashMap<>(
      Map.of(GROQ_A, ACCEPTED, GROQ_B, ACCEPTED, OPENAI, ACCEPTED));
  private NotebookPinnedKeys pinned;

  @BeforeEach
  void setUp() {
    pinned = new NotebookPinnedKeys(policies, catalog, keys, preferences, organizations);
    when(organizations.requireOrganizationId()).thenReturn(ORG);
    when(catalog.admittedIds(ORG, List.of(COURSE))).thenReturn(List.of("groq", "openai"));
    when(keys.enabledDeployments(eq(ORG), eq(CourseStudentKeyPolicyPort.CODE_AGENT), any())).thenReturn(enabled);
    when(keys.retentionOf(eq(ORG), any())).thenReturn(retention);
    when(policies.availableModels(eq(ORG), eq(COURSE), anyList())).thenReturn(List.of(
        new AvailableModel("groq", GROQ_A, "llama-a", "Llama A", "Groq")));
    when(preferences.find(ORG, COURSE, STUDENT)).thenReturn(Optional.empty());
    pins(new FunctionPin("groq", CourseStudentKeyPolicyPort.CODE_AGENT, GROQ_A, "llama-a"),
        new FunctionPin("groq", CourseStudentKeyPolicyPort.CODE_AGENT, GROQ_B, "llama-b"),
        new FunctionPin("groq", CourseStudentKeyPolicyPort.TUTOR, UUID.randomUUID(), "tutor"),
        new FunctionPin("openai", CourseStudentKeyPolicyPort.CODE_AGENT, OPENAI, "gpt"));
  }

  private void pins(FunctionPin... functionPins) {
    when(policies.find(ORG, COURSE)).thenReturn(Optional.of(new Policy(ORG, COURSE, "practice", "assessment",
        List.of(), UUID.randomUUID(), Instant.EPOCH, List.of(functionPins))));
  }

  private static StoredKey key(String provider, UUID credential, String status) {
    return new StoredKey(UUID.randomUUID(), ORG, STUDENT, provider, credential, status, null, null, "v1",
        null, null, null, null, "sk-...1234", 0, 0, 1, null);
  }

  private static List<UUID> ids(List<NotebookPinnedKeys.Option> options) {
    return options.stream().map(NotebookPinnedKeys.Option::deploymentId).toList();
  }

  @Test
  void usableKeepsTheCodeAgentPinsInTheCourseOrderWithTheirLabels() {
    var options = pinned.usable(COURSE);

    assertThat(ids(options)).containsExactly(GROQ_A, GROQ_B, OPENAI);
    assertThat(options.getFirst()).isEqualTo(new NotebookPinnedKeys.Option("groq", "Groq", GROQ_A, "llama-a",
        "Llama A"));
    // Sin entrada en el catálogo usa el proveedor y el modelo.
    assertThat(options.get(1)).isEqualTo(new NotebookPinnedKeys.Option("groq", "groq", GROQ_B, "llama-b",
        "llama-b"));
  }

  @Test
  void withoutAPolicyOrPinsThereIsNothing() {
    when(policies.find(ORG, COURSE)).thenReturn(Optional.empty());
    assertThat(pinned.usable(COURSE)).isEmpty();

    pins();
    assertThat(pinned.usable(COURSE)).isEmpty();
    assertThat(pinned.pick(COURSE, STUDENT, List.of(key("groq", GROQ_CREDENTIAL, "ACTIVE")), false)).isEmpty();
  }

  @Test
  void aProviderThatIsNoLongerAdmittedIsLeftOut() {
    when(catalog.admittedIds(ORG, List.of(COURSE))).thenReturn(List.of("openai"));

    assertThat(ids(pinned.usable(COURSE))).containsExactly(OPENAI);
  }

  @Test
  void aModelTheAdminDidNotEnableIsLeftOut() {
    enabled.remove(GROQ_A);

    assertThat(ids(pinned.usable(COURSE))).containsExactly(GROQ_B, OPENAI);
  }

  @Test
  void aModelWithoutAcceptedRetentionIsLeftOut() {
    retention.put(GROQ_A, new ModelRetention(RetentionClass.UNKNOWN, false));
    retention.remove(GROQ_B);
    retention.put(OPENAI, new ModelRetention(RetentionClass.UNKNOWN, true));

    assertThat(ids(pinned.usable(COURSE))).containsExactly(OPENAI);
  }

  @Test
  void onlyActiveKeysOpenTheirProviderModels() {
    var stored = List.of(key("groq", GROQ_CREDENTIAL, StudentAssistantKeyPort.FAILING),
        key("openai", OPENAI_CREDENTIAL, StudentAssistantKeyPort.ACTIVE));

    assertThat(ids(pinned.forKeys(COURSE, stored))).containsExactly(OPENAI);
    var use = pinned.pick(COURSE, STUDENT, stored, false).orElseThrow();
    assertThat(use.provider()).isEqualTo("openai");
    assertThat(use.call().credentialId()).isEqualTo(OPENAI_CREDENTIAL);
    assertThat(use.call().deploymentId()).isEqualTo(OPENAI);
  }

  @Test
  void aSuspendedKeyAloneGivesNothing() {
    var stored = List.of(key("groq", GROQ_CREDENTIAL, StudentAssistantKeyPort.SUSPENDED));

    assertThat(pinned.forKeys(COURSE, stored)).isEmpty();
    assertThat(pinned.pick(COURSE, STUDENT, stored, false)).isEmpty();
  }

  @Test
  void withSeveralKeysTheFirstByPriorityWithAPinAnswers() {
    var stored = List.of(key("anthropic", UUID.randomUUID(), StudentAssistantKeyPort.ACTIVE),
        key("openai", OPENAI_CREDENTIAL, StudentAssistantKeyPort.ACTIVE),
        key("groq", GROQ_CREDENTIAL, StudentAssistantKeyPort.ACTIVE));

    var use = pinned.pick(COURSE, STUDENT, stored, false).orElseThrow();

    assertThat(use.call().deploymentId()).isEqualTo(OPENAI);
    assertThat(ids(pinned.forKeys(COURSE, stored))).containsExactly(GROQ_A, GROQ_B, OPENAI);
  }

  @Test
  void theDefaultIsTheFirstPinOfTheKeyProvider() {
    var stored = List.of(key("groq", GROQ_CREDENTIAL, StudentAssistantKeyPort.ACTIVE));

    assertThat(pinned.pick(COURSE, STUDENT, stored, false).orElseThrow().call().deploymentId()).isEqualTo(GROQ_A);
  }

  @Test
  void aValidSavedPreferenceIsTheModel() {
    var stored = List.of(key("groq", GROQ_CREDENTIAL, StudentAssistantKeyPort.ACTIVE));
    when(preferences.find(ORG, COURSE, STUDENT)).thenReturn(Optional.of(GROQ_B));

    var use = pinned.pick(COURSE, STUDENT, stored, true).orElseThrow();

    assertThat(use.call().deploymentId()).isEqualTo(GROQ_B);
    assertThat(use.call().credentialId()).isEqualTo(GROQ_CREDENTIAL);
  }

  @Test
  void aStaleOrMissingPreferenceGivesNothingWhenAskingForIt() {
    var stored = List.of(key("groq", GROQ_CREDENTIAL, StudentAssistantKeyPort.ACTIVE));
    assertThat(pinned.pick(COURSE, STUDENT, stored, true)).isEmpty();

    when(preferences.find(ORG, COURSE, STUDENT)).thenReturn(Optional.of(OPENAI));
    assertThat(pinned.pick(COURSE, STUDENT, stored, true)).isEmpty();

    when(preferences.find(ORG, COURSE, STUDENT)).thenReturn(Optional.of(GROQ_B));
    enabled.remove(GROQ_B);
    assertThat(pinned.pick(COURSE, STUDENT, stored, true)).isEmpty();
  }

  @Test
  void forStudentReadsTheStudentKeys() {
    when(keys.list(ORG, STUDENT)).thenReturn(List.of(key("openai", OPENAI_CREDENTIAL, "ACTIVE")));

    assertThat(ids(pinned.forStudent(COURSE, STUDENT))).containsExactly(OPENAI);
  }

  @Test
  void theChoiceIsSavedAndClearedThroughThePort() {
    pinned.choose(COURSE, STUDENT, GROQ_B);
    pinned.clear(COURSE, STUDENT);

    verify(preferences).save(ORG, COURSE, STUDENT, GROQ_B);
    verify(preferences).delete(ORG, COURSE, STUDENT);
  }
}
