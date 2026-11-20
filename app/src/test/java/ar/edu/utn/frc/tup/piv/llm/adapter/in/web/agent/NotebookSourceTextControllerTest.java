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
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookSourceTextService;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookPageText;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSource;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSourceKind;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSourceState;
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

/** El texto leído de una fuente propia lo ve solo el alumno activo del curso,
 * donde el cuaderno responde, con el JSON que publica el contrato. */
class NotebookSourceTextControllerTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();

  private final ActiveStudentAuthorization courses = mock(ActiveStudentAuthorization.class);
  private final AgentEnablementPort enablementPort = mock(AgentEnablementPort.class);
  private final CourseAiGuard guard = mock(CourseAiGuard.class);
  private final NotebookSourceTextService texts = mock(NotebookSourceTextService.class);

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

  private NotebookSourceTextController controller(boolean enabled) {
    var access = new NotebookAccess(courses, new AgentEnablementService(enablementPort, "all"), guard,
        new NotebookSettings(enabled, true, 10, 1000));
    return new NotebookSourceTextController(access, texts);
  }

  @Test
  void theOwnerGetsTheTextPageByPageWithTheContractFields() throws Exception {
    var source = new NotebookSource(UUID.randomUUID(), COURSE, STUDENT, NotebookSourceKind.FILE, "pilas.pdf", null,
        NotebookSourceState.READY, null, OffsetDateTime.parse("2026-11-19T12:00:00Z"), false);
    when(texts.read(eq(COURSE), any(CallerIdentity.class), eq(source.id()))).thenReturn(
        new NotebookSourceTextService.SourceText(source, List.of(new NotebookPageText(3, "Una pila es LIFO."))));

    var view = controller(true).text(COURSE, source.id());
    var json = new ObjectMapper().readTree(new ObjectMapper().writeValueAsString(view));

    assertThat(json.fieldNames()).toIterable().containsExactlyInAnyOrder("id", "name", "kind", "state", "pages");
    assertThat(json.get("kind").asText()).isEqualTo("file");
    assertThat(json.get("state").asText()).isEqualTo("ready");
    assertThat(json.get("pages").get(0).get("page_number").asInt()).isEqualTo(3);
    assertThat(json.get("pages").get(0).get("text").asText()).isEqualTo("Una pila es LIFO.");
  }

  @Test
  void nothingIsReadWhereTheNotebookIsOff() {
    UUID id = UUID.randomUUID();
    var off = controller(false);

    assertThatThrownBy(() -> off.text(COURSE, id)).isInstanceOfSatisfying(CodedException.class,
        e -> assertThat(e.code()).isEqualTo(LlmErrorCode.LLM_AGENT_CHAT_UNAVAILABLE.name()));
    verify(texts, never()).read(any(), any(), any());
  }
}
