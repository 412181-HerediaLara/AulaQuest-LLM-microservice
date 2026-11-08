package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentEnablementPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentEnablementService;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/** El switch del agente reporta la preferencia y, además, si es efectiva con el modo del curso;
 * cualquier persona del curso lee si lo puede mencionar. */
class CourseAgentControllerTest {

  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID TEACHER_USER_ID = UUID.randomUUID();
  private static final OffsetDateTime UPDATED_AT = OffsetDateTime.now();

  private final CourseAiGuard guard = mock(CourseAiGuard.class);
  private final GoldenSetAuthorization authorization = mock(GoldenSetAuthorization.class);
  private final CourseAuthorization courses = mock(CourseAuthorization.class);
  private final AgentEnablementPort enablementPort = mock(AgentEnablementPort.class);

  private AgentEnablementService enablementService;
  private CourseAgentController controller;

  @BeforeEach
  void setUp() {
    enablementService = new AgentEnablementService(enablementPort, "per-course");
    controller = new CourseAgentController(enablementService, authorization, courses, guard);
  }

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

  private static void signIn() {
    SecurityContextHolder.getContext().setAuthentication(
        new UsernamePasswordAuthenticationToken(TEACHER_USER_ID.toString(), null, List.of()));
  }

  @Test
  void aPersonOfTheCourseCanMentionAnEnabledAgentInACourseWithAi() {
    signIn();
    when(guard.allows(COURSE)).thenReturn(true);
    when(enablementPort.isEnabled(COURSE)).thenReturn(true);

    assertThat(controller.availability(COURSE).available()).isTrue();
  }

  @Test
  void theAgentCannotBeMentionedWhenTheTeacherTurnedItOffOrTheCourseHasNoAi() {
    signIn();
    when(guard.allows(COURSE)).thenReturn(true);
    when(enablementPort.isEnabled(COURSE)).thenReturn(false);
    assertThat(controller.availability(COURSE).available()).isFalse();

    when(guard.allows(COURSE)).thenReturn(false);
    when(enablementPort.isEnabled(COURSE)).thenReturn(true);
    assertThat(controller.availability(COURSE).available()).isFalse();
  }

  @Test
  void onlyAPersonReadsTheAvailability() {
    assertThatThrownBy(() -> controller.availability(COURSE))
        .isInstanceOf(CodedException.class);
  }

  @Test
  void teacherReadsTheCurrentCourseSetting() {
    signIn();
    when(guard.allows(COURSE)).thenReturn(true);
    when(enablementPort.setting(COURSE))
        .thenReturn(Optional.of(new AgentEnablementPort.Setting(true, UPDATED_AT, "profesor-1")));

    var setting = controller.get(COURSE);

    assertThat(setting.enabled()).isTrue();
    assertThat(setting.effective()).isTrue();
    assertThat(setting.updatedBy()).isEqualTo("profesor-1");
    verify(courses).requireCourseManager(eq(COURSE), any());
  }

  @Test
  void onlyAPersonReadsTheCourseSetting() {
    assertThatThrownBy(() -> controller.get(COURSE))
        .isInstanceOf(CodedException.class);
  }

  @Test
  void teacherUpdatesTheCourseSetting() {
    signIn();
    var actor = new CallerIdentity("cursos-service", TEACHER_USER_ID, "req-1", "trace-1", true);
    when(courses.requireCourseEditor(eq(COURSE), any())).thenReturn(actor);
    when(guard.allows(COURSE)).thenReturn(true);
    when(enablementPort.setting(COURSE))
        .thenReturn(Optional.of(new AgentEnablementPort.Setting(false, UPDATED_AT, TEACHER_USER_ID.toString())));

    var request = new CourseAgentController.Change(false);
    assertThat(request.enabled()).isFalse();

    var updated = controller.put(COURSE, request);

    assertThat(updated.enabled()).isFalse();
    assertThat(updated.effective()).isFalse();
    verify(enablementPort).save(COURSE, false, TEACHER_USER_ID.toString());
  }

  @Test
  void onlyAPersonUpdatesTheCourseSetting() {
    var request = new CourseAgentController.Change(true);
    assertThatThrownBy(() -> controller.put(COURSE, request))
        .isInstanceOf(CodedException.class);
  }

  @Test
  void withMentionsOffTheChatAndTheForumsDoNotOfferTheAgent() {
    signIn();
    when(guard.allows(COURSE)).thenReturn(true);
    when(enablementPort.isEnabled(COURSE)).thenReturn(true);
    var mentionsOff = new CourseAgentController(
        new AgentEnablementService(enablementPort, "per-course", false), authorization, courses, guard);

    assertThat(mentionsOff.availability(COURSE).available()).isFalse();
  }
}
