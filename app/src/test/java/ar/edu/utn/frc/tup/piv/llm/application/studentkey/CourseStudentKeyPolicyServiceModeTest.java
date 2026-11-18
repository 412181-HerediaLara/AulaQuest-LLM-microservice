package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.functiongate.FunctionGate;
import ar.edu.utn.frc.tup.piv.llm.application.functiongate.FunctionGate.Reason;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseRosterPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort.Policy;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyRouting;
import ar.edu.utn.frc.tup.piv.llm.application.service.assistant.AssistantTeacherKeys;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.CourseStudentKeyPolicyService.LevelState;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Si el curso ofrece la key del alumno depende también del modo de cada función. */
class CourseStudentKeyPolicyServiceModeTest {
  private static final UUID ORG = UUID.randomUUID();
  private static final UUID COURSE = UUID.randomUUID();
  private static final Instant NOW = Instant.parse("2026-11-16T12:00:00Z");

  private final CourseStudentKeyPolicyPort policies = mock(CourseStudentKeyPolicyPort.class);
  private final FunctionGate gate = mock(FunctionGate.class);
  private final Map<ModelFunction, Reason> studentReason = new EnumMap<>(ModelFunction.class);
  private CourseStudentKeyPolicyService service;

  @BeforeEach
  void wire() {
    var organizations = mock(OrganizationScopeContext.class);
    when(organizations.requireOrganizationId()).thenReturn(ORG);
    when(gate.inspect(any())).thenAnswer(call -> {
      FunctionGate.Request request = call.getArgument(0);
      Reason reason = request.source() == FunctionGate.Source.STUDENT
          ? studentReason.getOrDefault(request.function(), Reason.ALLOWED) : Reason.ALLOWED;
      return new FunctionGate.Decision(reason);
    });
    service = new CourseStudentKeyPolicyService(policies, mock(StudentAssistantKeyPort.class),
        new StudentKeyCatalog("", "byok-v1", FakeByokModels.openAiAndGemini(), false), organizations,
        Clock.fixed(NOW, ZoneOffset.UTC), mock(CourseRosterPort.class), gate);
  }

  private void configured(String mode) {
    when(policies.find(ORG, COURSE)).thenReturn(Optional.of(new Policy(ORG, COURSE, mode, "SYSTEM_ONLY", List.of(),
        UUID.randomUUID(), NOW, List.of())));
  }

  @Test
  void withEveryFunctionOnTheConfiguredModeRules() {
    configured("STUDENT_THEN_SYSTEM");

    assertThat(service.effectivePracticeMode(COURSE)).isEqualTo("STUDENT_THEN_SYSTEM");
    assertThat(service.levels(COURSE)).allMatch(LevelState::byokApplicable);
  }

  @Test
  void withEveryFunctionInTeacherKeyOnlyOrOffAStudentModeIsUselessSoTheSystemModeRules() {
    configured("STUDENT_ONLY");
    studentReason.put(ModelFunction.TUTOR, Reason.FUNCTION_TEACHER_KEY_ONLY);
    studentReason.put(ModelFunction.CODE_AGENT, Reason.FUNCTION_DISABLED);

    assertThat(service.effectivePracticeMode(COURSE)).isEqualTo("SYSTEM_ONLY");
    assertThat(service.levels(COURSE)).noneMatch(LevelState::byokApplicable);
    assertThat(service.view(COURSE).effective()).extracting(LevelState::reason)
        .containsExactly("FUNCTION_TEACHER_KEY_ONLY", "FUNCTION_DISABLED", "FUNCTION_DISABLED");
    assertThat(service.view(COURSE).practiceMode()).isEqualTo("STUDENT_ONLY");
  }

  @Test
  void ifOneFunctionStillAcceptsTheKeyTheModeIsKeptAndEachLevelSaysWhy() {
    configured("STUDENT_THEN_SYSTEM");
    studentReason.put(ModelFunction.CODE_AGENT, Reason.FUNCTION_TEACHER_KEY_ONLY);

    assertThat(service.effectivePracticeMode(COURSE)).isEqualTo("STUDENT_THEN_SYSTEM");
    assertThat(service.levels(COURSE)).extracting(LevelState::assistance, LevelState::byokApplicable)
        .containsExactly(org.assertj.core.groups.Tuple.tuple("SOCRATIC_TUTOR", true),
            org.assertj.core.groups.Tuple.tuple("ASSISTED", false), org.assertj.core.groups.Tuple.tuple("AGENT", false));
  }

  @Test
  void underTeacherKeyOnlyTheCodeAgentAnswersOnlyWhenTheCourseActivatedATeacherKey() {
    configured("STUDENT_THEN_SYSTEM");
    studentReason.put(ModelFunction.CODE_AGENT, Reason.FUNCTION_TEACHER_KEY_ONLY);
    var routing = mock(PersonalKeyRouting.class);
    when(routing.inspect(any(), any())).thenReturn(PersonalKeyRouting.KeyCheck.ABSENT);
    service.setTeacherKeys(new AssistantTeacherKeys(routing));

    assertThat(service.levels(COURSE)).extracting(LevelState::assistance, LevelState::available, LevelState::reason)
        .containsExactly(org.assertj.core.groups.Tuple.tuple("SOCRATIC_TUTOR", true, null),
            org.assertj.core.groups.Tuple.tuple("ASSISTED", false, "FUNCTION_TEACHER_KEY_ONLY"),
            org.assertj.core.groups.Tuple.tuple("AGENT", false, "FUNCTION_TEACHER_KEY_ONLY"));

    when(routing.inspect(any(), any())).thenReturn(
        new PersonalKeyRouting.KeyCheck(PersonalKeyRouting.KeyState.USABLE, null, null));
    assertThat(service.levels(COURSE)).extracting(LevelState::assistance, LevelState::available,
            LevelState::byokApplicable)
        .containsExactly(org.assertj.core.groups.Tuple.tuple("SOCRATIC_TUTOR", true, true),
            org.assertj.core.groups.Tuple.tuple("ASSISTED", true, false),
            org.assertj.core.groups.Tuple.tuple("AGENT", true, false));
  }

  @Test
  void aCourseWithoutPolicyOrInSystemModeStaysInSystemMode() {
    when(policies.find(ORG, COURSE)).thenReturn(Optional.empty());
    assertThat(service.effectivePracticeMode(COURSE)).isEqualTo("SYSTEM_ONLY");

    configured("SYSTEM_ONLY");
    assertThat(service.effectivePracticeMode(COURSE)).isEqualTo("SYSTEM_ONLY");
    assertThat(service.practiceMode(COURSE)).isEqualTo("SYSTEM_ONLY");
  }
}
