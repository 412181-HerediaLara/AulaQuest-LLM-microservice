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
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentEnablementPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentEnablementService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.NotebookSettings;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookSelectionService;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSourceSelection;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Validation;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/** La selección de una conversación se lee y se guarda solo para el alumno
 * activo y donde el cuaderno responde; {@code default} es la conversación por
 * defecto y lo que no es una id es una conversación que no existe. */
class NotebookSelectionControllerTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();
  private static final UUID CONVERSATION = UUID.randomUUID();
  private static final UUID DOC = UUID.randomUUID();
  private static final UUID OWN = UUID.randomUUID();

  private final ActiveStudentAuthorization courses = mock(ActiveStudentAuthorization.class);
  private final AgentEnablementPort enablementPort = mock(AgentEnablementPort.class);
  private final CourseAiGuard guard = mock(CourseAiGuard.class);
  private final NotebookSelectionService selections = mock(NotebookSelectionService.class);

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

  private NotebookSelectionController controller(boolean enabled) {
    var access = new NotebookAccess(courses, new AgentEnablementService(enablementPort, "all"), guard,
        new NotebookSettings(enabled, true, 10, 1000));
    return new NotebookSelectionController(access, selections);
  }

  @Test
  void readingTheDefaultConversationAsksForTheImplicitOneAndKeepsNullAsAllTheMaterial() throws Exception {
    when(selections.get(eq(COURSE), any(CallerIdentity.class), eq(null))).thenReturn(NotebookSourceSelection.ALL);

    var view = controller(true).get(COURSE, "default");

    assertThat(view.documentIds()).isNull();
    assertThat(view.ownSourceIds()).isEmpty();
    var json = new ObjectMapper().readTree(new ObjectMapper().writeValueAsString(view));
    assertThat(json.fieldNames()).toIterable().containsExactlyInAnyOrder("document_ids", "own_source_ids");
    assertThat(json.get("document_ids").isNull()).isTrue();
  }

  @Test
  void savingStoresTheChosenSourcesOfThatConversation() {
    var saved = new NotebookSourceSelection(List.of(DOC), List.of(OWN));
    when(selections.save(eq(COURSE), any(CallerIdentity.class), eq(CONVERSATION), eq(saved))).thenReturn(saved);

    var view = controller(true).save(COURSE, CONVERSATION.toString(),
        new NotebookSelectionController.SelectionRequest(List.of(DOC), List.of(OWN)));

    assertThat(view.documentIds()).containsExactly(DOC);
    assertThat(view.ownSourceIds()).containsExactly(OWN);
  }

  @Test
  void somethingThatIsNeitherDefaultNorAnIdIsAConversationThatDoesNotExist() {
    assertThatThrownBy(() -> controller(true).get(COURSE, "otra"))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_NOTEBOOK_SOURCE_NOT_FOUND));
    verify(selections, never()).get(any(), any(), any());
  }

  @Test
  void theRequestAdmitsUpToTheLimitsAndRequiresTheOwnSources() {
    var validator = Validation.buildDefaultValidatorFactory().getValidator();
    List<UUID> tenOwn = IntStream.range(0, 10).mapToObj(i -> UUID.randomUUID()).toList();
    List<UUID> elevenOwn = IntStream.range(0, 11).mapToObj(i -> UUID.randomUUID()).toList();

    assertThat(validator.validate(new NotebookSelectionController.SelectionRequest(null, tenOwn))).isEmpty();
    assertThat(validator.validate(new NotebookSelectionController.SelectionRequest(null, elevenOwn))).hasSize(1);
    assertThat(validator.validate(new NotebookSelectionController.SelectionRequest(List.of(), null))).hasSize(1);
  }

  @Test
  void whereTheNotebookIsOffNothingIsReadNorSaved() {
    assertThatThrownBy(() -> controller(false).get(COURSE, "default")).isInstanceOf(CodedException.class);
    assertThatThrownBy(() -> controller(false).save(COURSE, "default",
        new NotebookSelectionController.SelectionRequest(null, List.of()))).isInstanceOf(CodedException.class);
    verify(selections, never()).get(any(), any(), any());
    verify(selections, never()).save(any(), any(), any(), any());
  }
}
