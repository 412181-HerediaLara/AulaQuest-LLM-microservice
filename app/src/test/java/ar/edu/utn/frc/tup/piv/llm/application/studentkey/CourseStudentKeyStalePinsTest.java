package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.functiongate.FunctionGate;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseRosterPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort.AvailableModel;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort.FunctionModel;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort.FunctionPin;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort.Policy;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.CourseStudentKeyPolicyService.Change;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.CourseStudentKeyPolicyService.ModelChoice;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Un modelo ya guardado en el curso que perdió la marca se conserva al guardar. */
class CourseStudentKeyStalePinsTest {
  private static final UUID ORGANIZATION = UUID.randomUUID();
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID ACTOR = UUID.randomUUID();
  private static final String OPENAI = "openai";
  private static final String CODE_AGENT = CourseStudentKeyPolicyPort.CODE_AGENT;

  private final CourseStudentKeyPolicyPort policies = mock(CourseStudentKeyPolicyPort.class);
  private final StudentKeyCatalog catalog = mock(StudentKeyCatalog.class);
  private final OrganizationScopeContext organizations = mock(OrganizationScopeContext.class);
  private final FunctionGate gate = mock(FunctionGate.class);
  private final CourseStudentKeyPolicyService service = new CourseStudentKeyPolicyService(policies,
      mock(StudentAssistantKeyPort.class), catalog, organizations,
      Clock.fixed(Instant.parse("2026-11-20T12:00:00Z"), ZoneOffset.UTC), mock(CourseRosterPort.class),
      new StudentKeyAvailability(gate, StudentKeySettingsFixtures.allOn()));

  private final UUID marked = UUID.randomUUID();
  private final UUID stale = UUID.randomUUID();
  private final UUID stale2 = UUID.randomUUID();
  private final UUID never = UUID.randomUUID();

  @BeforeEach
  void wire() {
    when(organizations.requireOrganizationId()).thenReturn(ORGANIZATION);
    when(catalog.admittedIds(ORGANIZATION, List.of(COURSE))).thenReturn(List.of(OPENAI));
    when(catalog.find(ORGANIZATION, OPENAI, List.of(COURSE))).thenReturn(Optional.of(new StudentKeyProvider(OPENAI, "OpenAI",
        "openai-compatible", Map.of(), "sk-", 20, 256, List.of("api.openai.com"), RetentionClass.FORCED_NO_STORE,
        "MODELS", null)));
    when(gate.inspect(any())).thenReturn(new FunctionGate.Decision(FunctionGate.Reason.ALLOWED));
    // El ADMIN solo dejó marcado "marked"; stale y never siguen en el catálogo del curso.
    when(policies.availableModels(ORGANIZATION, COURSE, List.of(OPENAI))).thenReturn(List.of(
        new AvailableModel(OPENAI, marked, "m", "m", "OpenAI"),
        new AvailableModel(OPENAI, stale, "s", "s", "OpenAI"),
        new AvailableModel(OPENAI, never, "n", "n", "OpenAI")));
    when(policies.availableByFunction(ORGANIZATION, COURSE, List.of(OPENAI))).thenReturn(List.of(
        new FunctionModel(OPENAI, CODE_AGENT, marked, "m", "m", "OpenAI", RetentionClass.FORCED_NO_STORE, false)));
    savedPins(pin(marked, "m"), pin(stale, "s"));
  }

  private void savedPins(FunctionPin... pins) {
    when(policies.find(ORGANIZATION, COURSE)).thenReturn(Optional.of(new Policy(ORGANIZATION, COURSE,
        "STUDENT_ONLY", "SYSTEM_ONLY", List.of(), ACTOR, Instant.EPOCH, List.of(pins))));
  }

  private static FunctionPin pin(UUID id, String model) {
    return new FunctionPin(OPENAI, CODE_AGENT, id, model);
  }

  private static ModelChoice choice(UUID id) {
    return new ModelChoice(OPENAI, CODE_AGENT, id);
  }

  private List<FunctionPin> saved() {
    ArgumentCaptor<Policy> captor = ArgumentCaptor.forClass(Policy.class);
    verify(policies).save(captor.capture());
    return captor.getValue().pins();
  }

  @Test
  void aSavedPinThatLostItsMarkIsKeptInRequestOrder() {
    service.replace(COURSE, new Change("STUDENT_ONLY", null, List.of(choice(marked), choice(stale))), ACTOR);

    assertThat(saved()).containsExactly(pin(marked, "m"), pin(stale, "s"));
  }

  @Test
  void aNewUnmarkedChoiceIsStillRejected() {
    assertThatThrownBy(() -> service.replace(COURSE,
        new Change("STUDENT_ONLY", null, List.of(choice(marked), choice(stale), choice(never))), ACTOR))
        .isInstanceOfSatisfying(CodedException.class, failure -> {
          assertThat(failure.httpStatus()).isEqualTo(422);
          assertThat(failure.errors()).extracting(error -> error.get("code"))
              .contains(CourseStudentKeyPolicyService.BYOK_MODEL_NOT_ENABLED);
        });
    verify(policies, never()).save(any());
  }

  @Test
  void aRepeatedKeptPinIsRejectedAsADuplicate() {
    assertThatThrownBy(() -> service.replace(COURSE,
        new Change("STUDENT_ONLY", null, List.of(choice(stale), choice(stale))), ACTOR))
        .isInstanceOfSatisfying(CodedException.class, failure -> {
          assertThat(failure.httpStatus()).isEqualTo(422);
          assertThat(failure.getMessage()).contains("El mismo modelo no puede repetirse.");
          assertThat(failure.errors()).extracting(error -> error.get("field")).contains("models");
        });
    verify(policies, never()).save(any());
  }

  @Test
  void leavingASavedPinOutRemovesIt() {
    service.replace(COURSE, new Change("STUDENT_ONLY", null, List.of(choice(marked))), ACTOR);

    assertThat(saved()).containsExactly(pin(marked, "m"));
  }

  @Test
  void everyPinStaleStillSavesAndSwitchesMode() {
    savedPins(pin(stale, "s"), pin(stale2, "s2"));

    service.replace(COURSE, new Change("STUDENT_THEN_SYSTEM", null, List.of(choice(stale), choice(stale2))), ACTOR);

    assertThat(saved()).containsExactly(pin(stale, "s"), pin(stale2, "s2"));
  }

  @Test
  void anEmptyRequestStillNeedsAModelOutsideSystemOnly() {
    assertThatThrownBy(() -> service.replace(COURSE, new Change("STUDENT_ONLY", null, List.of()), ACTOR))
        .isInstanceOfSatisfying(CodedException.class, failure -> assertThat(failure.httpStatus()).isEqualTo(422));
    verify(policies, never()).save(any());
  }

  @Test
  void aSavedPinWhoseProviderOrDeploymentIsNoLongerAvailableIsKept() {
    when(policies.availableModels(ORGANIZATION, COURSE, List.of(OPENAI))).thenReturn(List.of(
        new AvailableModel(OPENAI, marked, "m", "m", "OpenAI")));

    service.replace(COURSE, new Change("STUDENT_ONLY", null, List.of(choice(marked), choice(stale))), ACTOR);

    assertThat(saved()).containsExactly(pin(marked, "m"), pin(stale, "s"));
  }
}
