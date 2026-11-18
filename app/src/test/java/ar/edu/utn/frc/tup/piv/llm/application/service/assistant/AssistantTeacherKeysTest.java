package ar.edu.utn.frc.tup.piv.llm.application.service.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.functiongate.FunctionGate;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyRouting;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;

/** La activación del docente en el curso se lee con el uso CODE_AGENT del asistente. */
class AssistantTeacherKeysTest {
  private final PersonalKeyRouting routing = mock(PersonalKeyRouting.class);
  private final AssistantTeacherKeys keys = new AssistantTeacherKeys(routing);
  private final UUID course = UUID.randomUUID();
  private final UUID student = UUID.randomUUID();

  @Test
  void anActivationInAnyStateCountsAndItsAbsenceDoesNot() {
    when(routing.inspect(eq(PersonalKeyUse.CODE_AGENT), ArgumentMatchers.argThat(attribution ->
        attribution.domain() == AiCallDomain.ASSISTANT && course.equals(attribution.courseCohortId())
            && student.equals(attribution.userId()))))
        .thenReturn(new PersonalKeyRouting.KeyCheck(PersonalKeyRouting.KeyState.STUDENT_CAP, null, null));
    assertThat(keys.activated(ModelFunction.CODE_AGENT, course, student)).isTrue();

    when(routing.inspect(any(), any())).thenReturn(PersonalKeyRouting.KeyCheck.ABSENT);
    assertThat(keys.activated(ModelFunction.CODE_AGENT, course, student)).isFalse();
  }

  @Test
  void theGateIsAskedAgainAsTheTeacherOnlyForATeacherOnlyRefusalOfTheAssistantWithAnActivation() {
    var gate = mock(FunctionGate.class);
    when(gate.inspect(any())).thenReturn(new FunctionGate.Decision(FunctionGate.Reason.ALLOWED));
    var assistant = new FunctionGate.Request(ModelFunction.CODE_AGENT, UUID.randomUUID(), course,
        AiCallDomain.ASSISTANT, FunctionGate.Source.SYSTEM);
    var tutor = new FunctionGate.Request(ModelFunction.TUTOR, UUID.randomUUID(), course,
        AiCallDomain.TUTOR, FunctionGate.Source.SYSTEM);
    var teacherOnly = FunctionGate.Reason.FUNCTION_TEACHER_KEY_ONLY;
    when(routing.inspect(any(), any())).thenReturn(PersonalKeyRouting.KeyCheck.ABSENT);

    assertThat(keys.withTeacherKey(gate, assistant, FunctionGate.Reason.FUNCTION_DISABLED))
        .isEqualTo(FunctionGate.Reason.FUNCTION_DISABLED);
    assertThat(keys.withTeacherKey(gate, tutor, teacherOnly)).isEqualTo(teacherOnly);
    assertThat(keys.withTeacherKey(gate, assistant, teacherOnly)).isEqualTo(teacherOnly);

    when(routing.inspect(any(), any())).thenReturn(
        new PersonalKeyRouting.KeyCheck(PersonalKeyRouting.KeyState.USABLE, null, null));
    assertThat(keys.withTeacherKey(gate, assistant, teacherOnly)).isEqualTo(FunctionGate.Reason.ALLOWED);
    verify(gate).inspect(ArgumentMatchers.argThat(request -> request.source() == FunctionGate.Source.TEACHER));
  }

  @Test
  void withoutACourseNothingIsLookedUp() {
    assertThat(keys.activated(ModelFunction.CODE_AGENT, null, student)).isFalse();
    verifyNoInteractions(routing);
  }
}
