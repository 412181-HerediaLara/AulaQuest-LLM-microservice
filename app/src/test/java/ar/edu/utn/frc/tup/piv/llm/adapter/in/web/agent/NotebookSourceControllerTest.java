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
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentEnablementPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentEnablementService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.NotebookSettings;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookLabelService;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookSourceService;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSource;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSourceKind;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSourceState;
import java.io.IOException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/** Las fuentes propias las maneja solo el alumno activo del curso, y solo
 * donde el cuaderno responde; sumar una responde 202 con la fuente en cola. */
class NotebookSourceControllerTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();
  private static final OffsetDateTime AT = OffsetDateTime.parse("2026-11-16T12:00:00Z");

  private final ActiveStudentAuthorization courses = mock(ActiveStudentAuthorization.class);
  private final AgentEnablementPort enablementPort = mock(AgentEnablementPort.class);
  private final CourseAiGuard guard = mock(CourseAiGuard.class);
  private final NotebookSourceService sources = mock(NotebookSourceService.class);
  private final NotebookLabelService labels = mock(NotebookLabelService.class);
  private NotebookSourceController controller;

  @BeforeEach
  void setUp() {
    controller = controller(true);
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

  private NotebookSourceController controller(boolean enabled) {
    var access = new NotebookAccess(courses, new AgentEnablementService(enablementPort, "all"), guard,
        new NotebookSettings(enabled, true, 10, 1000));
    return new NotebookSourceController(access, sources, labels);
  }

  private static NotebookSource source(NotebookSourceState state) {
    return new NotebookSource(UUID.randomUUID(), COURSE, STUDENT, NotebookSourceKind.FILE, "a.pdf", null, state,
        state == NotebookSourceState.FAILED ? "SOURCE_UNREACHABLE" : null, AT, false);
  }

  @Test
  void addingAFileOrALinkAnswers202WithTheSourceQueued() throws IOException {
    var queued = source(NotebookSourceState.QUEUED);
    when(sources.addFile(eq(COURSE), any(CallerIdentity.class), eq("a.pdf"), any())).thenReturn(queued);
    when(sources.addLink(eq(COURSE), any(CallerIdentity.class), eq("https://example.com/a"))).thenReturn(queued);

    var file = controller.addFile(COURSE, new MockMultipartFile("file", "a.pdf", "application/pdf", new byte[] {1}));
    var link = controller.addLink(COURSE, new NotebookSourceController.LinkRequest("https://example.com/a"));

    for (var response : List.of(file, link)) {
      assertThat(response.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
      assertThat(response.getBody().origin()).isEqualTo("own");
      assertThat(response.getBody().state()).isEqualTo("queued");
      assertThat(response.getBody().labels()).isEmpty();
    }
  }

  @Test
  void aFailedSourceShowsItsReasonInPlainLanguage() {
    var failed = source(NotebookSourceState.FAILED);
    when(sources.get(eq(COURSE), any(CallerIdentity.class), eq(failed.id()))).thenReturn(failed);

    var view = controller.get(COURSE, failed.id());

    assertThat(view.state()).isEqualTo("failed");
    assertThat(view.failure().message()).contains("enlace");
    assertThat(view.failure().retryable()).isTrue();
  }

  @Test
  void renamingRetryingAndDeletingGoToTheService() {
    var done = source(NotebookSourceState.READY);
    var queued = source(NotebookSourceState.QUEUED);
    when(sources.rename(eq(COURSE), any(CallerIdentity.class), eq(done.id()), eq("Resumen"))).thenReturn(done);
    when(sources.retry(eq(COURSE), any(CallerIdentity.class), eq(queued.id()))).thenReturn(queued);

    assertThat(controller.rename(COURSE, done.id(), new NotebookSourceController.UpdateSourceRequest("Resumen"))
        .state()).isEqualTo("ready");
    assertThat(controller.retry(COURSE, queued.id()).getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
    assertThat(controller.delete(COURSE, done.id()).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
    verify(sources).delete(eq(COURSE), any(CallerIdentity.class), eq(done.id()));
  }

  // SDD 22: un PDF que falló al generarse vuelve a su cola de PDF; lo demás, a la de lectura.
  @Test
  void aPdfThatFailedToGenerateIsRetriedInItsOwnQueue() {
    var pdfs = mock(ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookPdfService.class);
    controller.usePdfs(pdfs);
    var pdf = source(NotebookSourceState.QUEUED);
    var other = source(NotebookSourceState.QUEUED);
    when(pdfs.retryGeneration(eq(COURSE), any(CallerIdentity.class), eq(pdf.id()))).thenReturn(true);
    when(sources.get(eq(COURSE), any(CallerIdentity.class), eq(pdf.id()))).thenReturn(pdf);
    when(sources.retry(eq(COURSE), any(CallerIdentity.class), eq(other.id()))).thenReturn(other);

    assertThat(controller.retry(COURSE, pdf.id()).getBody().id()).isEqualTo(pdf.id());
    assertThat(controller.retry(COURSE, other.id()).getBody().id()).isEqualTo(other.id());
    verify(sources, org.mockito.Mockito.never()).retry(eq(COURSE), any(CallerIdentity.class), eq(pdf.id()));
  }

  @Test
  void renamingWithLabelsAssignsThemAndShowsTheNames() {
    var done = source(NotebookSourceState.READY);
    UUID labelId = UUID.randomUUID();
    when(sources.get(eq(COURSE), any(CallerIdentity.class), eq(done.id()))).thenReturn(done);
    when(labels.labelNamesBySources(eq(COURSE), any(), eq(List.of(done.id()))))
        .thenReturn(Map.of(done.id(), List.of("parcial")));

    var view = controller.rename(COURSE, done.id(),
        new NotebookSourceController.UpdateSourceRequest(null, List.of(labelId)));

    assertThat(view.labels()).containsExactly("parcial");
    verify(labels).assign(eq(COURSE), any(CallerIdentity.class), eq(done.id()), eq(List.of(labelId)));
    verify(sources, never()).rename(any(), any(), any(), any());
  }

  @Test
  void nothingWorksWhereTheNotebookIsOffAndNobodyElseCanUseIt() {
    var request = new NotebookSourceController.LinkRequest("https://example.com/a");
    assertThatThrownBy(() -> controller(false).addLink(COURSE, request)).isInstanceOfSatisfying(CodedException.class,
        e -> assertThat(e.code()).isEqualTo(LlmErrorCode.LLM_AGENT_CHAT_UNAVAILABLE.name()));
    assertThatThrownBy(() -> controller(false).delete(COURSE, UUID.randomUUID())).isInstanceOf(CodedException.class);
    verify(sources, never()).addLink(any(), any(), any());

    SecurityContextHolder.clearContext();
    assertThatThrownBy(() -> controller.addLink(COURSE, request)).isInstanceOf(CodedException.class);

    var token = UsernamePasswordAuthenticationToken.authenticated(STUDENT.toString(), null, List.of());
    token.setDetails(new GatewayCallerDetails(STUDENT.toString(), "req-1", null, Set.of(), Set.of("STUDENT")));
    SecurityContextHolder.getContext().setAuthentication(token);
    when(courses.require(eq(COURSE), any())).thenThrow(LlmErrorCode.LLM_STUDENT_NOT_ACTIVE.exception("no"));
    assertThatThrownBy(() -> controller.get(COURSE, UUID.randomUUID())).isInstanceOf(CodedException.class);
  }
}
