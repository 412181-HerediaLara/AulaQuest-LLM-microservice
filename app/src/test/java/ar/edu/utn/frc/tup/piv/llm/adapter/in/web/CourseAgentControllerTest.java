package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentEnablementPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** El switch del agente reporta la preferencia y, además, si es efectiva con el modo del curso. */
class CourseAgentControllerTest {

  private static final UUID COURSE = UUID.randomUUID();
  private static final OffsetDateTime UPDATED_AT = OffsetDateTime.now();

  private final CourseAiGuard guard = mock(CourseAiGuard.class);

  @Test
  void anEnabledAgentInACourseWithAiIsEffective() {
    when(guard.allows(COURSE)).thenReturn(true);

    var view = CourseAgentController.view(
        new AgentEnablementPort.Setting(true, UPDATED_AT, "docente"), COURSE, guard);

    assertThat(view.enabled()).isTrue();
    assertThat(view.effective()).isTrue();
    assertThat(view.reason()).isNull();
    assertThat(view.updatedAt()).isEqualTo(UPDATED_AT);
    assertThat(view.updatedBy()).isEqualTo("docente");
  }

  @Test
  void anEnabledAgentInACourseWithoutAiIsNotEffective() {
    when(guard.allows(COURSE)).thenReturn(false);

    var view = CourseAgentController.view(
        new AgentEnablementPort.Setting(true, UPDATED_AT, "docente"), COURSE, guard);

    assertThat(view.enabled()).isTrue();
    assertThat(view.effective()).isFalse();
    assertThat(view.reason()).isEqualTo("AI_DISABLED");
  }

  @Test
  void aDisabledAgentIsNotEffectiveEvenWithAi() {
    when(guard.allows(COURSE)).thenReturn(true);

    var view = CourseAgentController.view(
        new AgentEnablementPort.Setting(false, null, null), COURSE, guard);

    assertThat(view.enabled()).isFalse();
    assertThat(view.effective()).isFalse();
    assertThat(view.reason()).isEqualTo("AGENT_DISABLED");
  }
}
