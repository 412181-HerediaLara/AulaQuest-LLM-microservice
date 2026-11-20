package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.ActiveStudentAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentChatConversationPort.Conversation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentEnablementPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentEnablementService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.NotebookSettings;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookConversationService;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/** Fijar y quitar de fijados lo hace solo el alumno activo del curso, donde el
 * cuaderno responde, y la respuesta trae cuándo se fijó. */
class NotebookConversationPinControllerTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();
  private static final UUID ID = UUID.randomUUID();
  private static final OffsetDateTime AT = OffsetDateTime.parse("2026-11-20T12:00:00Z");

  private final ActiveStudentAuthorization courses = mock(ActiveStudentAuthorization.class);
  private final AgentEnablementPort enablementPort = mock(AgentEnablementPort.class);
  private final CourseAiGuard guard = mock(CourseAiGuard.class);
  private final NotebookConversationService conversations = mock(NotebookConversationService.class);

  @BeforeEach
  void setUp() {
    when(courses.require(eq(COURSE), any())).thenAnswer(call -> call.getArgument(1));
    when(enablementPort.setting(COURSE)).thenReturn(Optional.empty());
    when(guard.allows(COURSE)).thenReturn(true);
    var token = UsernamePasswordAuthenticationToken.authenticated(STUDENT.toString(), null, List.of());
    token.setDetails(new GatewayCallerDetails(STUDENT.toString(), "req-1", null, Set.of(), Set.of("STUDENT")));
    SecurityContextHolder.getContext().setAuthentication(token);
  }

  @AfterEach
  void clearSecurity() {
    SecurityContextHolder.clearContext();
  }

  private NotebookConversationPinController controller(boolean enabled) {
    var access = new NotebookAccess(courses, new AgentEnablementService(enablementPort, "all"), guard,
        new NotebookSettings(enabled, true, 10, 1000));
    return new NotebookConversationPinController(access, conversations);
  }

  @Test
  void pinningAndUnpinningAnswerTheConversationWithPinnedAt() throws Exception {
    when(conversations.pin(eq(COURSE), any(CallerIdentity.class), eq(ID), eq(true)))
        .thenReturn(new Conversation(ID, "Parcial", AT, AT, AT));
    when(conversations.pin(eq(COURSE), any(CallerIdentity.class), eq(ID), eq(false)))
        .thenReturn(new Conversation(ID, "Parcial", AT, AT));

    var pinned = controller(true).pin(COURSE, ID);
    var json = new ObjectMapper().findAndRegisterModules().readTree(
        new ObjectMapper().findAndRegisterModules().writeValueAsString(pinned));

    assertThat(pinned.pinnedAt()).isEqualTo(AT);
    assertThat(json.has("pinned_at")).isTrue();
    assertThat(controller(true).unpin(COURSE, ID).pinnedAt()).isNull();
  }

  @Test
  void nothingIsPinnedWhereTheNotebookIsOff() {
    var off = controller(false);

    assertThatThrownBy(() -> off.pin(COURSE, ID)).isInstanceOfSatisfying(CodedException.class,
        e -> assertThat(e.code()).isEqualTo(LlmErrorCode.LLM_AGENT_CHAT_UNAVAILABLE.name()));
    verify(conversations, never()).pin(any(), any(), any(), anyBoolean());
  }
}
