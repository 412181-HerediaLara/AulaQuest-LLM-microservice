package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.ActiveStudentAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentEnablementPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentEnablementService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.NotebookSettings;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookKeyChoice;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookKeyPreferenceService;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookStatusService;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookKeySource;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/** El alumno activo del curso elige, por sí mismo, con qué key le responde el cuaderno. */
class NotebookKeyControllerTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();

  private final ActiveStudentAuthorization courses = mock(ActiveStudentAuthorization.class);
  private final AgentEnablementPort enablementPort = mock(AgentEnablementPort.class);
  private final CourseAiGuard guard = mock(CourseAiGuard.class);
  private final NotebookKeyPreferenceService preferences = mock(NotebookKeyPreferenceService.class);
  private final NotebookStatusService status = mock(NotebookStatusService.class);
  private NotebookKeyController controller;

  @BeforeEach
  void setUp() {
    controller = controller(true);
    when(courses.require(eq(COURSE), any())).thenAnswer(call -> call.getArgument(1));
    when(enablementPort.setting(COURSE)).thenReturn(Optional.empty());
    when(guard.allows(COURSE)).thenReturn(true);
  }

  private NotebookKeyController controller(boolean notebook) {
    var settings = new NotebookSettings(notebook, true, 10, 20L * 1024 * 1024);
    var access = new NotebookAccess(courses, new AgentEnablementService(enablementPort, "all"), guard, settings);
    return new NotebookKeyController(access, preferences, status);
  }

  @AfterEach
  void clearSecurity() {
    SecurityContextHolder.clearContext();
  }

  private static void signIn() {
    var token = UsernamePasswordAuthenticationToken.authenticated(STUDENT.toString(), null, List.of());
    token.setDetails(new GatewayCallerDetails(STUDENT.toString(), "req-1", null, Set.of(), Set.of("STUDENT")));
    SecurityContextHolder.getContext().setAuthentication(token);
  }

  @Test
  void choosingTheCourseKeyAnswersWithTheKeyStateAndTheChoice() {
    signIn();
    when(preferences.choose(eq(COURSE), any(CallerIdentity.class), eq(NotebookKeySource.COURSE)))
        .thenReturn(new NotebookKeyChoice(null, NotebookKeyChoice.CHOSEN_COURSE, List.of("openai"), true,
            NotebookKeySource.COURSE, null));
    when(status.studentDailyLimit(eq(COURSE), any(CallerIdentity.class))).thenReturn(200);

    var key = controller.choose(COURSE, new NotebookKeyController.KeyRequest(" Course "));

    var json = new ObjectMapper().valueToTree(key);
    assertThat(json.get("source").asText()).isEqualTo("course");
    assertThat(json.get("choice").asText()).isEqualTo("course");
    assertThat(json.get("reason").asText()).isEqualTo("CHOSEN_COURSE");
    assertThat(json.get("applicable").asBoolean()).isTrue();
    assertThat(json.get("has_key").asBoolean()).isTrue();
    assertThat(json.get("course_providers").get(0).asText()).isEqualTo("openai");
    assertThat(json.get("student_daily_limit").asInt()).isEqualTo(200);
    assertThat(json.has("chosen")).isFalse();
  }

  @Test
  void anUnknownOrMissingSourceIs422WithoutSaving() {
    signIn();

    for (var request : new NotebookKeyController.KeyRequest[] {new NotebookKeyController.KeyRequest("teacher"),
        new NotebookKeyController.KeyRequest(null), null}) {
      assertThatThrownBy(() -> controller.choose(COURSE, request)).isInstanceOfSatisfying(CodedException.class, e -> {
        assertThat(e.code()).isEqualTo(CatalogCodes.VALIDATION_ERROR);
        assertThat(e.httpStatus()).isEqualTo(422);
      });
    }
    verify(preferences, never()).choose(any(), any(), any());
  }

  @Test
  void onlyAnActiveStudentOfAnAvailableNotebookChooses() {
    var request = new NotebookKeyController.KeyRequest("student");
    assertThatThrownBy(() -> controller.choose(COURSE, request)).isInstanceOf(CodedException.class);

    signIn();
    assertThatThrownBy(() -> controller(false).choose(COURSE, request)).isInstanceOf(CodedException.class);
    when(courses.require(eq(COURSE), any())).thenThrow(LlmErrorCode.LLM_STUDENT_NOT_ACTIVE.exception("no es alumno"));
    assertThatThrownBy(() -> controller.choose(COURSE, request)).isInstanceOf(CodedException.class);

    verify(preferences, never()).choose(any(), any(), any());
  }
}
