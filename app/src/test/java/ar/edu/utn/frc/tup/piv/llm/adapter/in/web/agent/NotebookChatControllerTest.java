package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.ActiveStudentAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentEnablementPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentEnablementService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.NotebookSettings;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookChatService;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookTurnService;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/** Cancelar y limpiar responden 204, solo para el alumno activo y donde el
 * cuaderno responde; una pregunta que ya terminó o una conversación ajena
 * responden con su propio error. */
class NotebookChatControllerTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();
  private static final UUID KEY = UUID.randomUUID();
  private static final UUID CONVERSATION = UUID.randomUUID();

  private final ActiveStudentAuthorization courses = mock(ActiveStudentAuthorization.class);
  private final AgentEnablementPort enablementPort = mock(AgentEnablementPort.class);
  private final CourseAiGuard guard = mock(CourseAiGuard.class);
  private final NotebookTurnService turns = mock(NotebookTurnService.class);
  private final NotebookChatService chat = mock(NotebookChatService.class);

  @BeforeEach
  void setUp() {
    when(courses.require(eq(COURSE), any())).thenAnswer(call -> call.getArgument(1));
    when(enablementPort.isEnabled(COURSE)).thenReturn(true);
    when(guard.allows(COURSE)).thenReturn(true);
    var token = UsernamePasswordAuthenticationToken.authenticated(STUDENT.toString(), null, List.of());
    token.setDetails(new GatewayCallerDetails(STUDENT.toString(), "req-1", null, Set.of(), Set.of("STUDENT")));
    SecurityContextHolder.getContext().setAuthentication(token);
  }

  @AfterEach
  void clearSecurity() {
    SecurityContextHolder.clearContext();
  }

  private NotebookChatController controller(boolean enabled) {
    var access = new NotebookAccess(courses, new AgentEnablementService(enablementPort, "all"), guard,
        new NotebookSettings(enabled, true, 10, 1000));
    return new NotebookChatController(access, turns, chat);
  }

  @Test
  void cancellingAnswers204() {
    var response = controller(true).cancel(COURSE, KEY);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
    verify(turns).cancel(eq(COURSE), any(CallerIdentity.class), eq(KEY));
  }

  @Test
  void aQuestionThatAlreadyFinishedIsAConflict() {
    doThrow(new CodedException(CatalogCodes.LLM_NOTEBOOK_TURN_ALREADY_COMPLETED, "La pregunta ya terminó"))
        .when(turns).cancel(eq(COURSE), any(), eq(KEY));

    assertThatThrownBy(() -> controller(true).cancel(COURSE, KEY)).isInstanceOfSatisfying(CodedException.class,
        e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_NOTEBOOK_TURN_ALREADY_COMPLETED));
  }

  @Test
  void clearingTheChatAnswers204ForTheConversationOrTheDefaultOne() {
    assertThat(controller(true).clear(COURSE, CONVERSATION).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
    assertThat(controller(true).clear(COURSE, null).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

    verify(chat).clear(eq(COURSE), any(CallerIdentity.class), eq(CONVERSATION));
    verify(chat).clear(eq(COURSE), any(CallerIdentity.class), eq(null));
  }

  @Test
  void aConversationOfSomeoneElseIsNotFound() {
    doThrow(new CodedException(CatalogCodes.LLM_NOTEBOOK_SOURCE_NOT_FOUND, "Conversación no encontrada"))
        .when(chat).clear(eq(COURSE), any(), eq(CONVERSATION));

    assertThatThrownBy(() -> controller(true).clear(COURSE, CONVERSATION)).isInstanceOfSatisfying(
        CodedException.class, e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_NOTEBOOK_SOURCE_NOT_FOUND));
  }

  @Test
  void whereTheNotebookIsOffNeitherCancelsNorClears() {
    assertThatThrownBy(() -> controller(false).cancel(COURSE, KEY)).isInstanceOf(CodedException.class);
    assertThatThrownBy(() -> controller(false).clear(COURSE, null)).isInstanceOf(CodedException.class);
    verify(turns, never()).cancel(any(), any(), any());
    verify(chat, never()).clear(any(), any(), any());
  }
}
