package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AssistantTurnCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort.FunctionPin;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort.Policy;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort.ModelRetention;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort.StoredKey;
import ar.edu.utn.frc.tup.piv.llm.application.service.StudentKeyRouting.ChoiceRequest;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.FakeByokModels;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.RetentionClass;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeyCatalog;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.Assistance;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** El turno usa el primer modelo habilitado del proveedor para la función. */
class StudentKeyModelPickTest {
  private static final Instant NOW = Instant.parse("2026-11-14T12:00:00Z");
  private static final UUID ORGANIZATION = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID ATTEMPT = UUID.randomUUID();
  private static final UUID CREDENTIAL = UUID.randomUUID();
  private static final String OPENAI = "openai";
  private static final String CODE_AGENT = CourseStudentKeyPolicyPort.CODE_AGENT;

  private final StudentAssistantKeyPort keys = mock(StudentAssistantKeyPort.class);
  private final CourseStudentKeyPolicyPort policies = mock(CourseStudentKeyPolicyPort.class);
  private final AssistantTurnCredentialPort turns = mock(AssistantTurnCredentialPort.class);
  private final StudentKeyCatalog catalog = new StudentKeyCatalog("", "byok-v1", FakeByokModels.openAiAndGemini(),
      false, ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeySettingsFixtures.allOn());
  private final UUID first = UUID.randomUUID();
  private final UUID second = UUID.randomUUID();

  @Test
  void picksTheFirstUsableModelInPolicyOrder() {
    assertThat(StudentKeyModelPicker.pickModel(pins(),
        OPENAI, CODE_AGENT, Set.of(first, second), null)).map(FunctionPin::deploymentId).contains(first);
  }

  @Test
  void skipsAModelThatTheAdminNoLongerEnables() {
    assertThat(StudentKeyModelPicker.pickModel(pins(),
        OPENAI, CODE_AGENT, Set.of(second), null)).map(FunctionPin::deploymentId).contains(second);
  }

  @Test
  void honoursAPreferredModelWhenItIsUsable() {
    assertThat(StudentKeyModelPicker.pickModel(pins(),
        OPENAI, CODE_AGENT, Set.of(first, second), second)).map(FunctionPin::deploymentId).contains(second);
  }

  @Test
  void ignoresAPreferredModelThatIsNotEnabled() {
    assertThat(StudentKeyModelPicker.pickModel(pins(),
        OPENAI, CODE_AGENT, Set.of(first), second)).map(FunctionPin::deploymentId).contains(first);
  }

  @Test
  void adoptsTheFirstUsableModelWhenTheTurnIsDecided() {
    when(keys.list(ORGANIZATION, STUDENT)).thenReturn(List.of(storedKey()));
    when(policies.find(ORGANIZATION, COURSE)).thenReturn(Optional.of(new Policy(ORGANIZATION, COURSE,
        "STUDENT_ONLY", "SYSTEM_ONLY", List.of(), UUID.randomUUID(), NOW, pins())));
    when(keys.enabledDeployments(ORGANIZATION, CODE_AGENT, List.of(first, second))).thenReturn(Set.of(second));
    when(keys.retentionOf(ORGANIZATION, List.of(first, second))).thenReturn(Map.of(second,
        new ModelRetention(RetentionClass.FORCED_NO_STORE, false)));
    StudentKeyChain chain = new StudentKeyChain(keys, policies, turns, catalog,
        ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeySettingsFixtures.allOn(),
        Clock.fixed(NOW, ZoneOffset.UTC), Duration.ofMinutes(30));

    var evaluation = chain.evaluate(request(), null).orElseThrow();

    assertThat(evaluation.pin().deploymentId()).isEqualTo(second);
  }

  private List<FunctionPin> pins() {
    return List.of(new FunctionPin(OPENAI, CODE_AGENT, first, "model-a"),
        new FunctionPin(OPENAI, CODE_AGENT, second, "model-b"));
  }

  private static StoredKey storedKey() {
    return new StoredKey(UUID.randomUUID(), ORGANIZATION, STUDENT, OPENAI, CREDENTIAL,
        StudentAssistantKeyPort.ACTIVE, null, null, "byok-v1", NOW, NOW, null, null, "sk-...MASK", 1, 0, 1, null);
  }

  private static ChoiceRequest request() {
    return new ChoiceRequest(ORGANIZATION, AiCallDomain.ASSISTANT, Assistance.ASSISTED,
        Assistance.ASSISTED.modelFunction(), STUDENT, ATTEMPT, COURSE, "PRACTICE", "STUDENT_ONLY", "turn-1");
  }
}
