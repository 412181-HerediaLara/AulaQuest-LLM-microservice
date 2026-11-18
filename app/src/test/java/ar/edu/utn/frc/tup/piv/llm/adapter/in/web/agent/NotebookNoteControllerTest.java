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
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookLabelService;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookNoteService;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookNoteService.Edited;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NoteFormat;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookNote;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSource;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSourceKind;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSourceState;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/** Las notas propias las maneja solo el alumno activo del curso, y solo donde
 * el cuaderno responde: escribirlas y corregirlas responde 202 con la fuente en
 * cola, y abrirlas devuelve el texto tal como se escribió. */
class NotebookNoteControllerTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();
  private static final OffsetDateTime AT = OffsetDateTime.parse("2026-11-16T12:00:00Z");
  private static final String TEXT = "Una pila es una estructura de datos LIFO. ".repeat(5);

  private final ActiveStudentAuthorization courses = mock(ActiveStudentAuthorization.class);
  private final AgentEnablementPort enablementPort = mock(AgentEnablementPort.class);
  private final CourseAiGuard guard = mock(CourseAiGuard.class);
  private final NotebookNoteService notes = mock(NotebookNoteService.class);
  private final NotebookLabelService labels = mock(NotebookLabelService.class);
  private NotebookNoteController controller;

  @BeforeEach
  void setUp() {
    controller = controller(true);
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

  private NotebookNoteController controller(boolean enabled) {
    var access = new NotebookAccess(courses, new AgentEnablementService(enablementPort, "all"), guard,
        new NotebookSettings(enabled, true, 10, 1000));
    return new NotebookNoteController(access, notes, labels);
  }

  private static NotebookSource source(NotebookSourceState state) {
    return new NotebookSource(UUID.randomUUID(), COURSE, STUDENT, NotebookSourceKind.NOTE, "Pilas", null, state,
        state == NotebookSourceState.FAILED ? "NOTE_TOO_SHORT" : null, AT, false);
  }

  @Test
  void writingANoteAnswers202WithTheSourceQueuedAsANote() {
    var queued = source(NotebookSourceState.QUEUED);
    when(notes.create(eq(COURSE), any(CallerIdentity.class), eq(new NotebookNoteService.NoteDraft("Pilas", TEXT, "md")))).thenReturn(queued);

    var response = controller.create(COURSE, new NotebookNoteController.NoteRequest("Pilas", TEXT, "md"));

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
    assertThat(response.getBody().origin()).isEqualTo("own");
    assertThat(response.getBody().kind()).isEqualTo("note");
    assertThat(response.getBody().state()).isEqualTo("queued");
    assertThat(response.getBody().labels()).isEmpty();
  }

  @Test
  void openingANoteReturnsItsTextFormatLabelsAndStateForTheEditor() {
    var ready = source(NotebookSourceState.READY);
    when(notes.get(eq(COURSE), any(CallerIdentity.class), eq(ready.id())))
        .thenReturn(new NotebookNote(ready, NoteFormat.HTML, "<h1>Pilas</h1>"));
    when(labels.labelNamesBySources(eq(COURSE), any(), eq(List.of(ready.id()))))
        .thenReturn(Map.of(ready.id(), List.of("parcial")));

    var view = controller.get(COURSE, ready.id());

    assertThat(view.id()).isEqualTo(ready.id());
    assertThat(view.title()).isEqualTo("Pilas");
    assertThat(view.content()).isEqualTo("<h1>Pilas</h1>");
    assertThat(view.format()).isEqualTo("html");
    assertThat(view.state()).isEqualTo("ready");
    assertThat(view.labels()).containsExactly("parcial");
    assertThat(view.failure()).isNull();
  }

  @Test
  void aFailedNoteShowsItsReasonInPlainLanguage() {
    var failed = source(NotebookSourceState.FAILED);
    when(notes.get(eq(COURSE), any(CallerIdentity.class), eq(failed.id())))
        .thenReturn(new NotebookNote(failed, NoteFormat.TXT, "poco"));
    when(labels.labelNamesBySources(any(), any(), any())).thenReturn(Map.of());

    var view = controller.get(COURSE, failed.id());

    assertThat(view.state()).isEqualTo("failed");
    assertThat(view.failure().message()).contains("nota");
    assertThat(view.failure().retryable()).isFalse();
    assertThat(view.labels()).isEmpty();
  }

  @Test
  void editingAnswers202WhenItWasQueuedAgainAnd200WhenOnlyTheTitleChanged() {
    var queued = source(NotebookSourceState.QUEUED);
    var ready = source(NotebookSourceState.READY);
    var request = new NotebookNoteController.NoteRequest("Pilas", TEXT, "txt");
    when(notes.update(eq(COURSE), any(CallerIdentity.class), eq(queued.id()), eq(new NotebookNoteService.NoteDraft("Pilas", TEXT, "txt"))))
        .thenReturn(new Edited(queued, true));
    when(notes.update(eq(COURSE), any(CallerIdentity.class), eq(ready.id()), eq(new NotebookNoteService.NoteDraft("Pilas", TEXT, "txt"))))
        .thenReturn(new Edited(ready, false));
    when(labels.labelNamesBySources(any(), any(), any())).thenReturn(Map.of());

    var requeued = controller.update(COURSE, queued.id(), request);
    var renamed = controller.update(COURSE, ready.id(), request);

    assertThat(requeued.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
    assertThat(requeued.getBody().state()).isEqualTo("queued");
    assertThat(renamed.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(renamed.getBody().state()).isEqualTo("ready");
  }

  @Test
  void aServiceErrorSuchAsANoteNotFoundIsNotSwallowed() {
    var id = UUID.randomUUID();
    when(notes.get(eq(COURSE), any(CallerIdentity.class), eq(id)))
        .thenThrow(new CodedException(CatalogCodes.LLM_NOTEBOOK_SOURCE_NOT_FOUND, "no"));

    assertThatThrownBy(() -> controller.get(COURSE, id)).isInstanceOfSatisfying(CodedException.class,
        e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_NOTEBOOK_SOURCE_NOT_FOUND));
  }

  @Test
  void nothingWorksWhereTheNotebookIsOffAndNobodyElseCanUseIt() {
    var request = new NotebookNoteController.NoteRequest("Pilas", TEXT, "md");
    assertThatThrownBy(() -> controller(false).create(COURSE, request)).isInstanceOfSatisfying(CodedException.class,
        e -> assertThat(e.code()).isEqualTo(LlmErrorCode.LLM_AGENT_CHAT_UNAVAILABLE.name()));
    assertThatThrownBy(() -> controller(false).get(COURSE, UUID.randomUUID())).isInstanceOf(CodedException.class);
    assertThatThrownBy(() -> controller(false).update(COURSE, UUID.randomUUID(), request))
        .isInstanceOf(CodedException.class);
    verify(notes, never()).create(any(), any(), any());

    SecurityContextHolder.clearContext();
    assertThatThrownBy(() -> controller.create(COURSE, request)).isInstanceOf(CodedException.class);

    var token = UsernamePasswordAuthenticationToken.authenticated(STUDENT.toString(), null, List.of());
    token.setDetails(new GatewayCallerDetails(STUDENT.toString(), "req-1", null, Set.of(), Set.of("STUDENT")));
    SecurityContextHolder.getContext().setAuthentication(token);
    when(courses.require(eq(COURSE), any())).thenThrow(LlmErrorCode.LLM_STUDENT_NOT_ACTIVE.exception("no"));
    assertThatThrownBy(() -> controller.get(COURSE, UUID.randomUUID())).isInstanceOf(CodedException.class);
    verify(notes, never()).get(any(), any(), any());
  }
}
