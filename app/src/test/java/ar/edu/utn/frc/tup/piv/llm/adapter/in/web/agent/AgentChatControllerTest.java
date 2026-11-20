package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.ActiveStudentAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentChatPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentEnablementPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentChatService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentChatSources;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentEnablementService;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookConversationService;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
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

/** El chat del agente lo abre solo el alumno activo del curso, por sí mismo,
 * y responde solo donde el agente está disponible. */
class AgentChatControllerTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();
  private static final OffsetDateTime AT = OffsetDateTime.parse("2026-11-05T12:00:00Z");
  private static final UUID CONVERSATION = UUID.randomUUID();

  private final AgentChatService chat = mock(AgentChatService.class);
  private final ActiveStudentAuthorization courses = mock(ActiveStudentAuthorization.class);
  private final AgentEnablementPort enablementPort = mock(AgentEnablementPort.class);
  private final CourseAiGuard guard = mock(CourseAiGuard.class);
  private final NotebookConversationService conversations = mock(NotebookConversationService.class);
  private AgentChatController controller;

  @BeforeEach
  void setUp() {
    controller = controller(true);
    when(courses.require(eq(COURSE), any())).thenAnswer(call -> call.getArgument(1));
    when(enablementPort.setting(COURSE)).thenReturn(Optional.empty());
    when(guard.allows(COURSE)).thenReturn(true);
    when(conversations.resolve(eq(COURSE), any(), isNull())).thenReturn(CONVERSATION);
  }

  private AgentChatController controller(boolean enabled) {
    return new AgentChatController(chat, courses, new AgentEnablementService(enablementPort, "all"), guard, enabled,
        conversations);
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

  private static AgentChatPort.Message message(String role, String text, String kind) {
    var citations = kind == null ? List.<AgentChatPort.Citation>of()
        : List.of(new AgentChatPort.Citation(UUID.randomUUID(), "Apunte.pdf", 2, "extracto"));
    return new AgentChatPort.Message(UUID.randomUUID(), role, text, new AgentChatPort.MessageDetails(kind, citations), AT, null);
  }

  @Test
  void theStudentReadsTheChatWithAvailabilityRemainingQuestionsAndHistory() {
    signIn();
    when(chat.remainingQuestions(COURSE, STUDENT)).thenReturn(29);
    when(chat.history(eq(COURSE), any(), eq(CONVERSATION))).thenReturn(List.of(
        message(AgentChatPort.STUDENT, "¿Qué es una pila?", null),
        message(AgentChatPort.AGENT, "Es LIFO.", "material")));

    var view = controller.get(COURSE);

    assertThat(view.available()).isTrue();
    assertThat(view.remainingQuestions()).isEqualTo(29);
    assertThat(view.messages()).extracting(AgentChatController.MessageView::text)
        .containsExactly("¿Qué es una pila?", "Es LIFO.");
    var reply = view.messages().get(1);
    assertThat(reply.kind()).isEqualTo("material");
    assertThat(reply.createdAt()).isEqualTo(AT);
    assertThat(reply.citations()).singleElement()
        .satisfies(citation -> {
          assertThat(citation.documentName()).isEqualTo("Apunte.pdf");
          assertThat(citation.pageNumber()).isEqualTo(2);
          assertThat(citation.excerpt()).isEqualTo("extracto");
        });
    verify(courses).require(eq(COURSE), any(CallerIdentity.class));
  }

  @Test
  void theStudentAsksAndGetsTheSavedTurn() {
    signIn();
    UUID key = UUID.randomUUID();
    when(chat.ask(eq(COURSE), any(), argThat((AgentChatService.Ask ask) -> "¿Qué es una cola?".equals(ask.text())
        && ask.documentIds() == null && !ask.notebook() && CONVERSATION.equals(ask.conversationId())), eq(key)))
        .thenReturn(new AgentChatPort.Turn(
        message(AgentChatPort.STUDENT, "¿Qué es una cola?", null),
        message(AgentChatPort.AGENT, "Es FIFO.", "material")));

    var turn = controller.ask(COURSE, key, new AgentChatController.Question("¿Qué es una cola?", null));

    assertThat(turn.question().role()).isEqualTo("student");
    assertThat(turn.reply().text()).isEqualTo("Es FIFO.");
  }

  @Test
  void theStudentListsTheSourcesAndAsksWithTheChosenOnes() {
    signIn();
    UUID doc = UUID.randomUUID();
    when(chat.sources(eq(COURSE), any())).thenReturn(List.of(
        new AgentChatSources.Source(doc, "Pilas.pdf", "Unidad 1"),
        new AgentChatSources.Source(UUID.randomUUID(), "Anexo.pdf", null)));
    when(chat.ask(eq(COURSE), any(), argThat((AgentChatService.Ask ask) -> "¿Qué es una pila?".equals(ask.text())
        && List.of(doc).equals(ask.documentIds()) && CONVERSATION.equals(ask.conversationId())), isNull())).thenReturn(
        new AgentChatPort.Turn(message(AgentChatPort.STUDENT, "¿Qué es una pila?", null),
            message(AgentChatPort.AGENT, "Es LIFO.", "material")));

    var sources = controller.materials(COURSE);
    var turn = controller.ask(COURSE, null, new AgentChatController.Question("¿Qué es una pila?", List.of(doc)));

    assertThat(sources.items()).extracting(AgentChatController.SourceView::name).containsExactly("Pilas.pdf", "Anexo.pdf");
    assertThat(sources.items().get(0).id()).isEqualTo(doc);
    assertThat(sources.items().get(0).unit()).isEqualTo("Unidad 1");
    assertThat(sources.items().get(1).unit()).isNull();
    assertThat(turn.reply().text()).isEqualTo("Es LIFO.");
    verify(courses, org.mockito.Mockito.times(2)).require(eq(COURSE), any(CallerIdentity.class));
  }

  @Test
  void theChatDoesNotAnswerWhenTheAgentIsOffTheCourseHasNoAiOrTheChatIsOff() {
    signIn();
    var question = new AgentChatController.Question("hola", null);
    when(guard.allows(COURSE)).thenReturn(false);
    assertThatThrownBy(() -> controller.ask(COURSE, null, question))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(LlmErrorCode.LLM_AGENT_CHAT_UNAVAILABLE.name()));
    // Tampoco ofrece fuentes para elegir.
    assertThatThrownBy(() -> controller.materials(COURSE))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(LlmErrorCode.LLM_AGENT_CHAT_UNAVAILABLE.name()));
    verify(chat, never()).sources(any(), any());
    assertThat(controller.get(COURSE).available()).isFalse();

    when(guard.allows(COURSE)).thenReturn(true);
    when(enablementPort.setting(COURSE)).thenReturn(Optional.of(new AgentEnablementPort.Setting(false, AT, "d")));
    assertThat(controller.get(COURSE).available()).isFalse();

    when(enablementPort.setting(COURSE)).thenReturn(Optional.empty());
    assertThat(controller(false).get(COURSE).available()).isFalse();
    assertThat(controller(false).get(COURSE).messages()).isEmpty();
    // Abrir la burbuja donde el agente no responde no crea una conversación.
    verify(conversations, never()).resolve(any(), any(), any());
    verify(chat, never()).ask(any(), any(), any(AgentChatService.Ask.class), any());
  }

  @Test
  void onlyAPersonOpensTheChat() {
    var question = new AgentChatController.Question("hola", null);
    assertThatThrownBy(() -> controller.get(COURSE)).isInstanceOf(CodedException.class);
    assertThatThrownBy(() -> controller.ask(COURSE, null, question)).isInstanceOf(CodedException.class);
    verify(chat, never()).history(any(), any(), any());
  }

  @Test
  void aPersonWhoIsNotAnActiveStudentIsRejected() {
    signIn();
    when(courses.require(eq(COURSE), any()))
        .thenThrow(LlmErrorCode.LLM_STUDENT_NOT_ACTIVE.exception("no es alumno"));

    assertThatThrownBy(() -> controller.get(COURSE)).isInstanceOf(CodedException.class);
    assertThatThrownBy(() -> controller.materials(COURSE)).isInstanceOf(CodedException.class);
    verify(chat, never()).history(any(), any(), any());
    verify(chat, never()).sources(any(), any());
  }
}
