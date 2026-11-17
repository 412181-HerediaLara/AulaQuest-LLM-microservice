package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.ActiveStudentAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentEnablementPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentEnablementService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.NotebookSettings;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookSummaryService;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSource;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSourceKind;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSourceState;
import jakarta.validation.Validation;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/** El alfiler guarda un resumen como nota: responde 202 con la nota marcada
 * como generada, solo para el alumno activo y donde el cuaderno responde. */
class NotebookSummaryControllerTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();
  private static final UUID MESSAGE = UUID.randomUUID();

  private final ActiveStudentAuthorization courses = mock(ActiveStudentAuthorization.class);
  private final AgentEnablementPort enablementPort = mock(AgentEnablementPort.class);
  private final CourseAiGuard guard = mock(CourseAiGuard.class);
  private final NotebookSummaryService summaries = mock(NotebookSummaryService.class);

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

  private NotebookSummaryController controller(boolean enabled) {
    var access = new NotebookAccess(courses, new AgentEnablementService(enablementPort, "all"), guard,
        new NotebookSettings(enabled, true, 10, 1000));
    return new NotebookSummaryController(access, summaries);
  }

  @Test
  void savingAnswers202WithTheGeneratedNoteQueued() {
    var note = new NotebookSource(UUID.randomUUID(), COURSE, STUDENT, NotebookSourceKind.NOTE, "Microservicios",
        null, NotebookSourceState.QUEUED, null, OffsetDateTime.now(), true);
    when(summaries.saveAsNote(eq(COURSE), any(CallerIdentity.class), eq(MESSAGE), eq("Para el parcial")))
        .thenReturn(note);

    var response = controller(true).saveAsNote(COURSE, MESSAGE,
        new NotebookSummaryController.SaveRequest("Para el parcial"));

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
    assertThat(response.getBody().kind()).isEqualTo("note");
    assertThat(response.getBody().state()).isEqualTo("queued");
    assertThat(response.getBody().generated()).isTrue();
  }

  @Test
  void withoutABodyTheTitleOfTheSummaryIsUsed() {
    var note = new NotebookSource(UUID.randomUUID(), COURSE, STUDENT, NotebookSourceKind.NOTE, "Microservicios",
        null, NotebookSourceState.QUEUED, null, OffsetDateTime.now(), true);
    when(summaries.saveAsNote(eq(COURSE), any(CallerIdentity.class), eq(MESSAGE), eq(null))).thenReturn(note);

    assertThat(controller(true).saveAsNote(COURSE, MESSAGE, null).getBody().name()).isEqualTo("Microservicios");
  }

  @Test
  void aTitleLongerThanAllowedIsRejected() {
    var validator = Validation.buildDefaultValidatorFactory().getValidator();

    assertThat(validator.validate(new NotebookSummaryController.SaveRequest("a".repeat(256)))).hasSize(1);
    assertThat(validator.validate(new NotebookSummaryController.SaveRequest(null))).isEmpty();
  }

  @Test
  void whereTheNotebookIsOffNothingIsSaved() {
    assertThatThrownBy(() -> controller(false).saveAsNote(COURSE, MESSAGE, null)).isInstanceOf(CodedException.class);
    verify(summaries, never()).saveAsNote(any(), any(), any(), any());
  }
}
