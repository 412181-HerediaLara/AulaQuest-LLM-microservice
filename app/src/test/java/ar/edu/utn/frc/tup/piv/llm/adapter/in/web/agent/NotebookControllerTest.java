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
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentChatConversationPort.Conversation;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookConversationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookLabelService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentChatAllowance;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookKeyChoice;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookSourceService;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookStatusService;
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
  private final NotebookConversationService conversations = mock(NotebookConversationService.class);
  private final NotebookStatusService status = mock(NotebookStatusService.class);
  private NotebookController controller;

  @BeforeEach
  void setUp() {
    controller = controller(true, true);
    when(courses.require(eq(COURSE), any())).thenAnswer(call -> call.getArgument(1));
    when(enablementPort.setting(COURSE)).thenReturn(Optional.empty());
    when(guard.allows(COURSE)).thenReturn(true);
    when(own.fileLimits(COURSE)).thenReturn(
        new ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookFileLimits(20L * 1024 * 1024, 10, 10));
    when(status.status(eq(COURSE), any())).thenReturn(new NotebookStatusService.Status(
        new NotebookKeyChoice(null, NotebookKeyChoice.SWITCH_OFF, List.of(), false),
        new AgentChatAllowance.Usage(40, 7, "DAILY", AT.plusDays(1),
            ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort.Lane.COURSE), new NotebookStatusService.Credits("OFF", null)));
  }

  private NotebookController controller(boolean notebook, boolean agentChat) {
    var settings = new NotebookSettings(notebook, agentChat, 10, 20L * 1024 * 1024);
    var access = new NotebookAccess(courses, new AgentEnablementService(enablementPort, "all"), guard, settings);
    when(status.settings()).thenReturn(settings);
    return new NotebookController(chat, access, status, own, labels, conversations);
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

    var info = controller.info(COURSE);

    assertThat(info.available()).isTrue();
    assertThat(info.remainingQuestions()).isEqualTo(33);
    assertThat(info.dailyQuota()).isEqualTo(40);
    // Total: 10 archivos (del curso) más 10 links y notas.
    assertThat(info.limits().maxOwnSources()).isEqualTo(20);
    assertThat(info.limits().maxLinksAndNotes()).isEqualTo(10);
    assertThat(info.limits().maxFileBytes()).isEqualTo(20L * 1024 * 1024);
    assertThat(info.limits().maxFiles()).isEqualTo(10);
    assertThat(info.limits().acceptedTypes()).contains("application/pdf", "text/markdown")
        .doesNotContain("image/png").isSorted();
    verify(courses).require(eq(COURSE), any(CallerIdentity.class));
  }

  @Test
  void withTheStudentKeyTheInfoSaysUnlimitedAndHidesCountersAndCredits() throws Exception {
    signIn();
    var use = new ar.edu.utn.frc.tup.piv.llm.application.service.agent.StudentKeyUse(
        new ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService.StudentCall(UUID.randomUUID(),
            UUID.randomUUID()), "openai");
    when(status.status(eq(COURSE), any())).thenReturn(new NotebookStatusService.Status(
        new NotebookKeyChoice(use, null, List.of("openai"), true),
        new AgentChatAllowance.Usage(300, 12, "DAILY", AT.plusDays(1),
            ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort.Lane.STUDENT_KEY), null, 300));

    String json = new ObjectMapper().findAndRegisterModules().writeValueAsString(controller.info(COURSE));

    // Sin límite del curso ni créditos, pero con el techo antiabuso a la vista.
    assertThat(json).contains("\"remaining_questions\":null", "\"daily_quota\":null", "\"unlimited\":true",
        "\"lane\":\"STUDENT_KEY\"", "\"limit\":300", "\"remaining\":288",
        "\"credits\":null", "\"source\":\"student\"", "\"applicable\":true", "\"course_providers\":[\"openai\"]",
        "\"choice\":\"student\"", "\"student_daily_limit\":300");
  }

  @Test
  void withTheCourseKeyTheInfoTellsInteractionsWhenTheyResetAndWhyNotTheStudentKey() throws Exception {
    signIn();

    String json = new ObjectMapper().findAndRegisterModules().writeValueAsString(controller.info(COURSE));

    assertThat(json).contains("\"unlimited\":false", "\"limit\":40", "\"used\":7", "\"remaining\":33",
        "\"period\":\"DAILY\"", "\"resets_at\"", "\"enforcement\":\"OFF\"", "\"source\":\"course\"",
        "\"reason\":\"SWITCH_OFF\"", "\"choice\":\"course\"", "\"student_daily_limit\":null");
  }

  @Test
  void theMessagesWithTheStudentKeySayNullRemaining() throws Exception {
    signIn();
    when(status.remaining(eq(COURSE), any())).thenReturn(null);
    when(chat.history(eq(COURSE), any(), isNull())).thenReturn(List.of());

    String json = new ObjectMapper().findAndRegisterModules().writeValueAsString(controller.messages(COURSE, null));

    assertThat(json).contains("\"remaining_questions\":null");
  }

  @Test
  void theWireNamesAreSnakeCase() throws Exception {
    signIn();

    String json = new ObjectMapper().findAndRegisterModules().writeValueAsString(controller.info(COURSE));

    assertThat(json).contains("\"remaining_questions\":33", "\"daily_quota\":40", "\"max_own_sources\":20", "\"max_links_and_notes\":10",
        "\"max_file_bytes\":20971520", "\"accepted_types\"", "\"max_files\":10")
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
  void aCourseSourceExposesItsContentIdAndAnOwnOrOldOneExposesNull() {
    signIn();
    when(chat.sources(eq(COURSE), any())).thenReturn(List.of(
        new AgentChatSources.Source(UUID.randomUUID(), "Pilas.pdf", "Unidad 1", "file", "content-42"),
        new AgentChatSources.Source(UUID.randomUUID(), "Vieja.pdf", "Unidad 1", "file", null)));
    when(own.list(eq(COURSE), any())).thenReturn(List.of(new NotebookSource(UUID.randomUUID(), COURSE, STUDENT,
        NotebookSourceKind.NOTE, "Mi nota", null, NotebookSourceState.READY, null, AT, false)));

    var items = controller.sources(COURSE).items();

    assertThat(items).extracting(NotebookController.SourceView::contentId).containsExactly("content-42", null, null);
  }

  @Test
  void theSourceKeepsItsFlatJsonAndAddsContentIdWithoutExposingStorageData() throws Exception {
    signIn();
    when(chat.sources(eq(COURSE), any())).thenReturn(List.of(
        new AgentChatSources.Source(UUID.randomUUID(), "Pilas.pdf", "Unidad 1", "file", "content-42")));
    when(own.list(eq(COURSE), any())).thenReturn(List.of());

    var json = new ObjectMapper().readTree(new ObjectMapper().writeValueAsString(controller.sources(COURSE)))
        .get("items").get(0);

    assertThat(json.fieldNames()).toIterable().containsExactlyInAnyOrder("id", "name", "origin", "kind", "unit",
        "content_id", "url", "state", "labels", "failure", "generated", "has_original", "page_count",
        "download_url");
    assertThat(json.get("content_id").asText()).isEqualTo("content-42");
    assertThat(json.get("has_original").asBoolean()).isFalse();
    // SDD 22: solo un PDF generado lleva hojas y descarga.
    assertThat(json.get("page_count").isNull()).isTrue();
    assertThat(json.get("download_url").isNull()).isTrue();
    assertThat(json.get("url").isNull()).isTrue();
    assertThat(json.get("origin").asText()).isEqualTo("course");
    assertThat(json.get("state").asText()).isEqualTo("ready");
    assertThat(json.toString()).doesNotContain("object_ref", "source_url", "identity", "placement", "status\"");
  }

  @Test
  void theOwnSourcesComeAfterTheCourseOnesWithTheirStateAndAPlainFailure() {
    signIn();
    when(chat.sources(eq(COURSE), any())).thenReturn(List.of(
        new AgentChatSources.Source(UUID.randomUUID(), "Pilas.pdf", "Unidad 1", "file")));
    var ready = new NotebookSource(UUID.randomUUID(), COURSE, STUDENT, NotebookSourceKind.LINK, "example.com/a",
        "https://example.com/a", NotebookSourceState.READY, null, AT, false);
    var failed = new NotebookSource(UUID.randomUUID(), COURSE, STUDENT, NotebookSourceKind.FILE, "x.pdf", null,
        NotebookSourceState.FAILED, "DOCUMENT_PASSWORD_PROTECTED", AT, false);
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
    assertThat(items.get(1).url()).isEqualTo("https://example.com/a");
    assertThat(items.get(2).url()).isNull();
  }

  @Test
  void onlyAnOwnLinkOrVideoShowsItsAddress() {
    signIn();
    when(chat.sources(eq(COURSE), any())).thenReturn(List.of());
    var video = new NotebookSource(UUID.randomUUID(), COURSE, STUDENT, NotebookSourceKind.VIDEO, "Clase",
        "https://www.youtube.com/watch?v=abc", NotebookSourceState.READY, null, AT, false);
    var note = new NotebookSource(UUID.randomUUID(), COURSE, STUDENT, NotebookSourceKind.NOTE, "Nota",
        "https://example.com/no", NotebookSourceState.READY, null, AT, false);
    when(own.list(eq(COURSE), any())).thenReturn(List.of(video, note));

    assertThat(controller.sources(COURSE).items()).extracting(NotebookController.SourceView::url)
        .containsExactly("https://www.youtube.com/watch?v=abc", null);
  }

  @Test
  void askingGoesToTheAgentAsTheNotebook() {
    signIn();
    UUID key = UUID.randomUUID();
    UUID doc = UUID.randomUUID();
    when(chat.ask(eq(COURSE), any(), eq(new AgentChatService.Ask("¿Qué es una cola?", List.of(doc), null, true, null)), eq(key)))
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
    when(chat.ask(eq(COURSE), any(), eq(new AgentChatService.Ask("hola", null, null, true, null)), isNull()))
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
        NotebookSourceState.READY, null, AT, false);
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
    var ask = new AgentChatService.Ask("¿Qué es una cola?", List.of(doc), List.of(ownSource), true, null);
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
    verify(status, never()).status(any(), any());
    verify(chat, never()).sources(any(), any());
  }

  @Test
  void aQuestionInAConversationChecksItBelongsToTheStudentAndSavesTheTurnThere() {
    signIn();
    UUID conversation = UUID.randomUUID();
    var turn = new AgentChatPort.Turn(message("student", "¿Qué es una pila?", null),
        message("agent", "Una pila es LIFO.", "material"));
    when(conversations.resolve(eq(COURSE), any(), eq(conversation))).thenReturn(conversation);
    when(chat.ask(eq(COURSE), any(), any(AgentChatService.Ask.class), isNull())).thenReturn(turn);

    controller.ask(COURSE, null,
        new AgentChatController.Question("¿Qué es una pila?", null, null, conversation));

    verify(conversations).resolve(eq(COURSE), any(CallerIdentity.class), eq(conversation));
    var ask = org.mockito.ArgumentCaptor.forClass(AgentChatService.Ask.class);
    verify(chat).ask(eq(COURSE), any(), ask.capture(), isNull());
    assertThat(ask.getValue().conversationId()).isEqualTo(conversation);
    assertThat(ask.getValue().notebook()).isTrue();
  }

  @Test
  void aQuestionInAForeignConversationIsRejectedBeforeAskingTheModel() {
    signIn();
    UUID conversation = UUID.randomUUID();
    org.mockito.Mockito.doThrow(new CodedException("LLM_NOTEBOOK_SOURCE_NOT_FOUND", "no"))
        .when(conversations).resolve(eq(COURSE), any(), eq(conversation));

    assertThatThrownBy(() -> controller.ask(COURSE, null,
        new AgentChatController.Question("hola", null, null, conversation)))
        .isInstanceOf(CodedException.class);

    verify(chat, never()).ask(any(), any(), any(AgentChatService.Ask.class), any());
  }

  @Test
  void theMessagesOfAConversationAreItsOwnHistory() {
    signIn();
    UUID conversation = UUID.randomUUID();
    when(status.remaining(eq(COURSE), any())).thenReturn(7);
    when(conversations.resolve(eq(COURSE), any(), eq(conversation))).thenReturn(conversation);
    when(chat.history(eq(COURSE), any(), eq(conversation)))
        .thenReturn(List.of(message("student", "hola", null), message("agent", "¡Hola!", "small_talk")));

    var view = controller.messages(COURSE, conversation);

    assertThat(view.remainingQuestions()).isEqualTo(7);
    assertThat(view.messages()).extracting(AgentChatController.MessageView::text).containsExactly("hola", "¡Hola!");
    verify(conversations).resolve(eq(COURSE), any(CallerIdentity.class), eq(conversation));
  }

  @Test
  void withoutAConversationTheMessagesAreTheMostRecentOnes() {
    signIn();
    UUID recent = UUID.randomUUID();
    when(conversations.resolve(eq(COURSE), any(), isNull())).thenReturn(recent);
    when(chat.history(eq(COURSE), any(), eq(recent))).thenReturn(List.of(message("student", "hola", null)));

    assertThat(controller.messages(COURSE, null).messages()).hasSize(1);
  }

  @Test
  void theConversationsAreListedCreatedRenamedAndDeletedForTheStudentOnly() {
    signIn();
    UUID id = UUID.randomUUID();
    var created = new Conversation(id, "Parcial 1", AT, AT);
    when(conversations.list(eq(COURSE), any())).thenReturn(List.of(created));
    when(conversations.create(eq(COURSE), any(), eq("Parcial 1"))).thenReturn(created);
    when(conversations.rename(eq(COURSE), any(), eq(id), eq("Final"))).thenReturn(
        new Conversation(id, "Final", AT, AT));

    assertThat(controller.listConversations(COURSE)).extracting(NotebookController.ConversationView::title)
        .containsExactly("Parcial 1");
    var response = controller.createConversation(COURSE, new NotebookController.ConversationRequest("Parcial 1"));
    assertThat(response.getStatusCode().value()).isEqualTo(201);
    assertThat(response.getBody().id()).isEqualTo(id);
    assertThat(controller.renameConversation(COURSE, id, new NotebookController.ConversationRequest("Final")).title())
        .isEqualTo("Final");
    assertThat(controller.deleteConversation(COURSE, id).getStatusCode().value()).isEqualTo(204);
    verify(conversations).delete(eq(COURSE), any(CallerIdentity.class), eq(id));
  }

  @Test
  void theConversationRoutesAnswer409WhenTheNotebookIsOff() {
    signIn();
    var off = controller(false, true);

    assertThatThrownBy(() -> off.listConversations(COURSE)).isInstanceOf(RuntimeException.class);
    assertThatThrownBy(() -> off.messages(COURSE, null)).isInstanceOf(RuntimeException.class);
    verify(conversations, never()).list(any(), any());
  }

  @Test
  void theConversationWireNamesAreSnakeCase() throws Exception {
    var mapper = new ObjectMapper().findAndRegisterModules();
    var view = new NotebookController.ConversationView(UUID.randomUUID(), "t", AT, AT, AT);

    assertThat(mapper.writeValueAsString(view)).contains("\"created_at\"", "\"updated_at\"", "\"pinned_at\"")
        .doesNotContain("createdAt");
    assertThat(mapper.writeValueAsString(new AgentChatController.Question("x", null, null, UUID.randomUUID())))
        .contains("\"conversation_id\"");
  }

  // SDD 22: los resúmenes llevan su plan; los PDF, sus hojas y su descarga; la info, los límites del PDF.
  @Test
  void summariesCarryTheirPlanPdfsTheirPagesAndTheInfoThePdfLimits() {
    signIn();
    var plans = mock(ar.edu.utn.frc.tup.piv.llm.application.service.notebook.SummaryPlanService.class);
    var pdfs = mock(ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookPdfService.class);
    var settings = new NotebookSettings(true, true, 10, 20L * 1024 * 1024);
    var access = new NotebookAccess(courses, new AgentEnablementService(enablementPort, "all"), guard, settings);
    var withPdfs = new NotebookController(chat, access, status, own, labels, conversations);
    withPdfs.usePlans(plans);
    withPdfs.usePdfs(pdfs);
    var summary = message(AgentChatPort.AGENT, "## Micro", "summary");
    var question = message(AgentChatPort.STUDENT, "un resumen", null);
    var plan = new ar.edu.utn.frc.tup.piv.llm.domain.notebook.SummaryPlan("Micro", "", null,
        List.of(new ar.edu.utn.frc.tup.piv.llm.domain.notebook.SummaryPlan.Section("s1", "A", "", null, false,
            false)), List.of(), List.of());
    when(plans.plans(eq(COURSE), eq(STUDENT), eq(List.of(summary.id())))).thenReturn(java.util.Map.of(summary.id(),
        new ar.edu.utn.frc.tup.piv.llm.application.port.out.SummaryPlanPort.Stored(summary.id(), plan, 1, AT)));
    when(chat.history(eq(COURSE), any(), any())).thenReturn(List.of(question, summary));
    var pdf = new NotebookSource(UUID.randomUUID(), COURSE, STUDENT, NotebookSourceKind.PDF, "Micro", null,
        NotebookSourceState.READY, null, AT, true);
    when(own.list(eq(COURSE), any())).thenReturn(List.of(pdf));
    when(pdfs.pages(eq(COURSE), eq(STUDENT), eq(List.of(pdf.id())))).thenReturn(java.util.Map.of(pdf.id(), 4));
    when(pdfs.status(eq(COURSE), any())).thenReturn(
        new ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookPdfService.Status(true, null, 100, 2));

    var history = withPdfs.messages(COURSE, null).messages();
    var item = withPdfs.sources(COURSE).items().get(0);
    var info = withPdfs.info(COURSE);

    assertThat(history.get(0).plan()).isNull();
    assertThat(history.get(1).plan().sections().get(0).id()).isEqualTo("s1");
    assertThat(item.download().pageCount()).isEqualTo(4);
    assertThat(item.download().downloadUrl()).isEqualTo("sources/" + pdf.id() + "/file");
    assertThat(item.generated()).isTrue();
    assertThat(info.pdf().enabled()).isTrue();
    assertThat(info.pdf().maxPages()).isNull();
    assertThat(info.pdf().pagesPerInteraction()).isEqualTo(2);
  }
}
