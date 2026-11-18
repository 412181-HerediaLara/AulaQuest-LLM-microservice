package ar.edu.utn.frc.tup.piv.llm.application.service.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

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
  void withoutACourseNothingIsLookedUp() {
    assertThat(keys.activated(ModelFunction.CODE_AGENT, null, student)).isFalse();
    verifyNoInteractions(routing);
  }
}
