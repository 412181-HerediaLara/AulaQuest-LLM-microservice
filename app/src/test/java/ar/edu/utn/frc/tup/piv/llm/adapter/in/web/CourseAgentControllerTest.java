package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentEnablementPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentEnablementService;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/** El switch del agente reporta la preferencia y, además, si es efectiva con el modo del curso;
 * cualquier persona del curso lee si lo puede mencionar. */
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

  @AfterEach
  void clearSecurity() {
    SecurityContextHolder.clearContext();
  }

  private CourseAgentController controller(boolean enabled) {
    var enablement = new AgentEnablementService(course -> enabled, "per-course");
    return new CourseAgentController(enablement, mock(GoldenSetAuthorization.class),
        mock(CourseAuthorization.class), guard);
  }

  private static void signIn() {
    SecurityContextHolder.getContext().setAuthentication(
        new UsernamePasswordAuthenticationToken(UUID.randomUUID().toString(), null, List.of()));
  }

  @Test
  void aPersonOfTheCourseCanMentionAnEnabledAgentInACourseWithAi() {
    signIn();
    when(guard.allows(COURSE)).thenReturn(true);

    assertThat(controller(true).availability(COURSE).available()).isTrue();
  }

  @Test
  void theAgentCannotBeMentionedWhenTheTeacherTurnedItOffOrTheCourseHasNoAi() {
    signIn();
    when(guard.allows(COURSE)).thenReturn(true);
    assertThat(controller(false).availability(COURSE).available()).isFalse();

    when(guard.allows(COURSE)).thenReturn(false);
    assertThat(controller(true).availability(COURSE).available()).isFalse();
  }

  @Test
  void onlyAPersonReadsTheAvailability() {
    assertThatThrownBy(() -> controller(true).availability(COURSE))
        .isInstanceOf(CodedException.class);
  }
}
