package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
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
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.NotebookSettings;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookLabelService;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookSourceService;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookLabel;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSource;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSourceKind;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSourceState;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/** El cuaderno lo abre solo el alumno activo del curso, por sí mismo, y solo
 * donde el agente responde y el cuaderno está encendido. */
class NotebookControllerTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();
  private static final OffsetDateTime AT = OffsetDateTime.parse("2026-11-16T12:00:00Z");

  private final AgentChatService chat = mock(AgentChatService.class);
  private final ActiveStudentAuthorization courses = mock(ActiveStudentAuthorization.class);
  private final AgentEnablementPort enablementPort = mock(AgentEnablementPort.class);
  private final CourseAiGuard guard = mock(CourseAiGuard.class);
  private final NotebookSourceService own = mock(NotebookSourceService.class);
  private final NotebookLabelService labels = mock(NotebookLabelService.class);
  private NotebookController controller;

  @BeforeEach
  void setUp() {
    controller = controller(true, true);
    when(courses.require(eq(COURSE), any())).thenAnswer(call -> call.getArgument(1));
    when(enablementPort.setting(COURSE)).thenReturn(Optional.empty());
    when(guard.allows(COURSE)).thenReturn(true);
  }

  private NotebookController controller(boolean notebook, boolean agentChat) {
    var settings = new NotebookSettings(notebook, agentChat, 10, 20L * 1024 * 1024);
    var access = new NotebookAccess(courses, new AgentEnablementService(enablementPort, "all"), guard, settings);
    return new NotebookController(chat, access, settings, own, labels);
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
    return new AgentChatPort.Message(UUID.randomUUID(), role, text,
        new AgentChatPort.MessageDetails(kind, List.of()), AT, null);
  }

  @Test
  void theInfoTellsTheAvailabilityTheQuestionsLeftAndTheLimits() {
    signIn();
    when(chat.remainingQuestions(STUDENT)).thenReturn(33);
    when(chat.dailyQuota(STUDENT)).thenReturn(40);

    var info = controller.info(COURSE);

    assertThat(info.available()).isTrue();
    assertThat(info.remainingQuestions()).isEqualTo(33);
    assertThat(info.dailyQuota()).isEqualTo(40);
    assertThat(info.limits().maxOwnSources()).isEqualTo(10);
    assertThat(info.limits().maxFileBytes()).isEqualTo(20L * 1024 * 1024);
    assertThat(info.limits().acceptedTypes()).contains("application/pdf", "text/markdown")
        .doesNotContain("image/png").isSorted();
    verify(courses).require(eq(COURSE), any(CallerIdentity.class));
  }

  @Test
  void theWireNamesAreSnakeCase() throws Exception {
    signIn();
    when(chat.remainingQuestions(STUDENT)).thenReturn(1);
    when(chat.dailyQuota(STUDENT)).thenReturn(40);

    String json = new ObjectMapper().writeValueAsString(controller.info(COURSE));

    assertThat(json).contains("\"remaining_questions\":1", "\"daily_quota\":40", "\"max_own_sources\":10",
        "\"max_file_bytes\":20971520", "\"accepted_types\"")
        .doesNotContain("remainingQuestions", "dailyQuota", "maxOwnSources");
  }

  @Test
  void theSourcesAreTheCourseOnesByUnitAndAlwaysReady() {
    signIn();
    UUID doc = UUID.randomUUID();
    when(chat.sources(eq(COURSE), any())).thenReturn(List.of(
        new AgentChatSources.Source(doc, "Pilas.pdf", "Unidad 1", "file"),
        new AgentChatSources.Source(UUID.randomUUID(), "Clase", null, "video")));

    var sources = controller.sources(COURSE);

    assertThat(sources.labels()).isEmpty();
    assertThat(sources.items()).extracting(NotebookController.SourceView::name).containsExactly("Pilas.pdf", "Clase");
    var first = sources.items().get(0);
    assertThat(first.id()).isEqualTo(doc);
    assertThat(first.origin()).isEqualTo("course");
    assertThat(first.kind()).isEqualTo("file");
    assertThat(first.unit()).isEqualTo("Unidad 1");
    assertThat(first.state()).isEqualTo("ready");
    assertThat(first.labels()).isEmpty();
    assertThat(first.failure()).isNull();
    assertThat(sources.items().get(1).unit()).isNull();
    assertThat(sources.items().get(1).kind()).isEqualTo("video");
  }

  @Test
  void theOwnSourcesComeAfterTheCourseOnesWithTheirStateAndAPlainFailure() {
    signIn();
    when(chat.sources(eq(COURSE), any())).thenReturn(List.of(
        new AgentChatSources.Source(UUID.randomUUID(), "Pilas.pdf", "Unidad 1", "file")));
    var ready = new NotebookSource(UUID.randomUUID(), COURSE, STUDENT, NotebookSourceKind.LINK, "example.com/a",
        "https://example.com/a", NotebookSourceState.READY, null, AT);
    var failed = new NotebookSource(UUID.randomUUID(), COURSE, STUDENT, NotebookSourceKind.FILE, "x.pdf", null,
        NotebookSourceState.FAILED, "DOCUMENT_PASSWORD_PROTECTED", AT);
    when(own.list(eq(COURSE), any())).thenReturn(List.of(ready, failed));

    var items = controller.sources(COURSE).items();

    assertThat(items).extracting(NotebookController.SourceView::origin).containsExactly("course", "own", "own");
    assertThat(items.get(1).kind()).isEqualTo("link");
    assertThat(items.get(1).state()).isEqualTo("ready");
    assertThat(items.get(1).failure()).isNull();
    assertThat(items.get(2).state()).isEqualTo("failed");
    assertThat(items.get(2).failure().message()).contains("contraseña");
    assertThat(items.get(2).failure().retryable()).isFalse();
    assertThat(items.get(2).unit()).isNull();
  }

  @Test
  void askingGoesToTheAgentAsTheNotebook() {
    signIn();
    UUID key = UUID.randomUUID();
    UUID doc = UUID.randomUUID();
    when(chat.ask(eq(COURSE), any(), eq(new AgentChatService.Ask("¿Qué es una cola?", List.of(doc), null, true)), eq(key)))
        .thenReturn(new AgentChatPort.Turn(message(AgentChatPort.STUDENT, "¿Qué es una cola?", null),
            message(AgentChatPort.AGENT, "Es FIFO.", "material")));

    var turn = controller.ask(COURSE, key, new AgentChatController.Question("¿Qué es una cola?", List.of(doc)));

    assertThat(turn.question().role()).isEqualTo("student");
    assertThat(turn.reply().text()).isEqualTo("Es FIFO.");
    verify(chat, never()).ask(any(), any(), any(String.class), any(), any());
  }

  @Test
  void withoutAKeyItAsksWithAllTheSources() {
    signIn();
    when(chat.ask(eq(COURSE), any(), eq(new AgentChatService.Ask("hola", null, null, true)), isNull()))
        .thenReturn(new AgentChatPort.Turn(message(AgentChatPort.STUDENT, "hola", null),
            message(AgentChatPort.AGENT, "Hola", "small_talk")));

    assertThat(controller.ask(COURSE, null, new AgentChatController.Question("hola", null)).reply().kind())
        .isEqualTo("small_talk");
  }

  @Test
  void itDoesNotAnswerWhenTheNotebookIsOffTheChatIsOffTheAgentIsOffOrTheCourseHasNoAi() {
    signIn();
    var question = new AgentChatController.Question("hola", null);

    assertThat(controller(false, true).info(COURSE).available()).isFalse();
    assertThat(controller(true, false).info(COURSE).available()).isFalse();
    assertThatThrownBy(() -> controller(false, true).ask(COURSE, null, question)).isInstanceOfSatisfying(
        CodedException.class, e -> assertThat(e.code()).isEqualTo(LlmErrorCode.LLM_AGENT_CHAT_UNAVAILABLE.name()));
    assertThatThrownBy(() -> controller(false, true).sources(COURSE)).isInstanceOf(CodedException.class);

    when(guard.allows(COURSE)).thenReturn(false);
    assertThat(controller.info(COURSE).available()).isFalse();
    assertThatThrownBy(() -> controller.ask(COURSE, null, question)).isInstanceOf(CodedException.class);

    when(guard.allows(COURSE)).thenReturn(true);
    when(enablementPort.setting(COURSE)).thenReturn(Optional.of(new AgentEnablementPort.Setting(false, AT, "d")));
    assertThat(controller.info(COURSE).available()).isFalse();
    assertThatThrownBy(() -> controller.sources(COURSE)).isInstanceOf(CodedException.class);

    verify(chat, never()).sources(any(), any());
    verify(chat, never()).ask(any(), any(), any(AgentChatService.Ask.class), any());
  }

  @Test
  void theOwnSourcesCarryTheirLabelsAndTheNotebookListsThem() {
    signIn();
    var ready = new NotebookSource(UUID.randomUUID(), COURSE, STUDENT, NotebookSourceKind.FILE, "x.pdf", null,
        NotebookSourceState.READY, null, AT);
    var label = new NotebookLabel(UUID.randomUUID(), COURSE, STUDENT, "parcial", "#f00", AT);
    when(own.list(eq(COURSE), any())).thenReturn(List.of(ready));
    when(labels.labelNamesBySources(eq(COURSE), any(), eq(List.of(ready.id()))))
        .thenReturn(Map.of(ready.id(), List.of("parcial")));
    when(labels.list(eq(COURSE), any())).thenReturn(List.of(label));

    var sources = controller.sources(COURSE);

    assertThat(sources.items()).hasSize(1);
    assertThat(sources.items().get(0).labels()).containsExactly("parcial");
    assertThat(sources.labels()).extracting(NotebookController.LabelView::name).containsExactly("parcial");
    assertThat(sources.labels().get(0).color()).isEqualTo("#f00");
  }

  @Test
  void askingSendsTheChosenOwnSourcesToTheNotebook() {
    signIn();
    UUID key = UUID.randomUUID();
    UUID doc = UUID.randomUUID();
    UUID ownSource = UUID.randomUUID();
    var ask = new AgentChatService.Ask("¿Qué es una cola?", List.of(doc), List.of(ownSource), true);
    when(chat.ask(eq(COURSE), any(), eq(ask), eq(key)))
        .thenReturn(new AgentChatPort.Turn(message(AgentChatPort.STUDENT, "¿Qué es una cola?", null),
            message(AgentChatPort.AGENT, "Es FIFO.", "material")));

    var turn = controller.ask(COURSE, key,
        new AgentChatController.Question("¿Qué es una cola?", List.of(doc), List.of(ownSource)));

    assertThat(turn.reply().text()).isEqualTo("Es FIFO.");
  }

  @Test
  void labelsAreCreatedUpdatedAndDeleted() {
    signIn();
    var label = new NotebookLabel(UUID.randomUUID(), COURSE, STUDENT, "parcial", "#f00", AT);
    var renamed = new NotebookLabel(label.id(), COURSE, STUDENT, "final", "#0f0", AT);
    when(labels.create(eq(COURSE), any(), eq("parcial"), eq("#f00"))).thenReturn(label);
    when(labels.update(eq(COURSE), any(), eq(label.id()), eq("final"), eq("#0f0"))).thenReturn(renamed);

    assertThat(controller.createLabel(COURSE,
            new NotebookController.CreateLabelRequest("parcial", "#f00")).getBody().name()).isEqualTo("parcial");
    assertThat(controller.updateLabel(COURSE, label.id(),
            new NotebookController.UpdateLabelRequest("final", "#0f0")).name()).isEqualTo("final");
    assertThat(controller.deleteLabel(COURSE, label.id()).getStatusCode())
        .isEqualTo(org.springframework.http.HttpStatus.NO_CONTENT);

    verify(labels).delete(eq(COURSE), any(), eq(label.id()));
  }

  @Test
  void onlyAPersonWhoIsAnActiveStudentOpensTheNotebook() {
    var question = new AgentChatController.Question("hola", null);
    assertThatThrownBy(() -> controller.info(COURSE)).isInstanceOf(CodedException.class);
    assertThatThrownBy(() -> controller.ask(COURSE, null, question)).isInstanceOf(CodedException.class);

    signIn();
    when(courses.require(eq(COURSE), any()))
        .thenThrow(LlmErrorCode.LLM_STUDENT_NOT_ACTIVE.exception("no es alumno"));
    assertThatThrownBy(() -> controller.info(COURSE)).isInstanceOf(CodedException.class);
    assertThatThrownBy(() -> controller.sources(COURSE)).isInstanceOf(CodedException.class);
    verify(chat, never()).remainingQuestions(any());
    verify(chat, never()).sources(any(), any());
  }
}
