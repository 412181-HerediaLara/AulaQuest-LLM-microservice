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
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService.StudentCall;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentEnablementService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.NotebookSettings;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.StudentKeyUse;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookKeyChoice;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookKeyResolver;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookPinnedKeys;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookPinnedKeys.Option;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookKeySource;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/** El alumno activo del curso ve y elige, por sí mismo, el modelo con el que le
 * responde el cuaderno con su key, entre los que el curso fijó. */
class NotebookKeyModelControllerTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();
  private static final UUID GROQ_A = UUID.randomUUID();
  private static final UUID GROQ_B = UUID.randomUUID();
  private static final UUID OPENAI = UUID.randomUUID();
  private static final Option GROQ_A_OPTION = new Option("groq", "Groq", GROQ_A, "llama-a", "Llama A");
  private static final Option GROQ_B_OPTION = new Option("groq", "Groq", GROQ_B, "llama-b", "llama-b");
  private static final Option OPENAI_OPTION = new Option("openai", "OpenAI", OPENAI, "gpt", "gpt");

  private final ActiveStudentAuthorization courses = mock(ActiveStudentAuthorization.class);
  private final AgentEnablementPort enablementPort = mock(AgentEnablementPort.class);
  private final CourseAiGuard guard = mock(CourseAiGuard.class);
  private final NotebookKeyResolver resolver = mock(NotebookKeyResolver.class);
  private final NotebookPinnedKeys pinned = mock(NotebookPinnedKeys.class);
  private NotebookKeyModelController controller;

  @BeforeEach
  void setUp() {
    controller = controller(true);
    when(courses.require(eq(COURSE), any())).thenAnswer(call -> call.getArgument(1));
    when(enablementPort.setting(COURSE)).thenReturn(Optional.empty());
    when(guard.allows(COURSE)).thenReturn(true);
    when(pinned.usable(COURSE)).thenReturn(List.of(GROQ_A_OPTION, GROQ_B_OPTION, OPENAI_OPTION));
    when(pinned.forStudent(COURSE, STUDENT)).thenReturn(List.of(GROQ_A_OPTION, GROQ_B_OPTION));
    answersWith(GROQ_A);
  }

  private NotebookKeyModelController controller(boolean notebook) {
    var settings = new NotebookSettings(notebook, true, 10, 20L * 1024 * 1024);
    var access = new NotebookAccess(courses, new AgentEnablementService(enablementPort, "all"), guard, settings);
    return new NotebookKeyModelController(access, resolver, pinned);
  }

  private void answersWith(UUID deployment) {
    var choice = deployment == null
        ? new NotebookKeyChoice(null, NotebookKeyChoice.CHOSEN_COURSE, List.of("openai"), true,
            NotebookKeySource.COURSE, null)
        : new NotebookKeyChoice(new StudentKeyUse(new StudentCall(UUID.randomUUID(), deployment), "groq"), null,
            List.of("openai"), true, NotebookKeySource.STUDENT, null);
    when(resolver.resolve(eq(COURSE), any(CallerIdentity.class))).thenReturn(choice);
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

  @Test
  void theModelsAreThePinsOfItsKeysAndTheSelectedOneIsTheOneThatAnswers() {
    signIn();

    var json = new ObjectMapper().valueToTree(controller.models(COURSE));

    assertThat(json.get("pinned_providers")).hasSize(2);
    assertThat(json.get("pinned_providers").get(0).asText()).isEqualTo("groq");
    assertThat(json.get("pinned_providers").get(1).asText()).isEqualTo("openai");
    assertThat(json.get("models")).hasSize(2);
    var first = json.get("models").get(0);
    assertThat(first.get("deployment_id").asText()).isEqualTo(GROQ_A.toString());
    assertThat(first.get("model_id").asText()).isEqualTo("llama-a");
    assertThat(first.get("display_name").asText()).isEqualTo("Llama A");
    assertThat(first.get("provider").asText()).isEqualTo("groq");
    assertThat(first.get("provider_label").asText()).isEqualTo("Groq");
    assertThat(json.get("selected_deployment_id").asText()).isEqualTo(GROQ_A.toString());
    // Sin preferencia responde el predeterminado y no hay modelo elegido, pero el campo viaja igual.
    assertThat(json.has("chosen_deployment_id")).isTrue();
    assertThat(json.get("chosen_deployment_id").isNull()).isTrue();
  }

  @Test
  void aSavedPreferenceThatIsStillOfferedIsTheChosenOne() {
    signIn();
    when(pinned.preference(COURSE, STUDENT)).thenReturn(Optional.of(GROQ_B));
    answersWith(GROQ_B);

    var view = controller.models(COURSE);

    assertThat(view.chosenDeploymentId()).isEqualTo(GROQ_B);
    assertThat(view.selectedDeploymentId()).isEqualTo(GROQ_B);
  }

  @Test
  void aSavedPreferenceThatIsNoLongerOfferedIsNotChosenAndTheDefaultAnswers() {
    signIn();
    // OPENAI es un modelo fijado del curso, pero no está entre los que ofrecen sus keys.
    when(pinned.preference(COURSE, STUDENT)).thenReturn(Optional.of(OPENAI));

    var view = controller.models(COURSE);

    assertThat(view.chosenDeploymentId()).isNull();
    assertThat(view.selectedDeploymentId()).isEqualTo(GROQ_A);
  }

  @Test
  void withoutPinsOrAnsweringWithTheCourseKeyNothingIsSelected() {
    signIn();
    when(pinned.usable(COURSE)).thenReturn(List.of());
    when(pinned.forStudent(COURSE, STUDENT)).thenReturn(List.of());
    answersWith(null);

    var json = new ObjectMapper().valueToTree(controller.models(COURSE));

    assertThat(json.get("pinned_providers")).isEmpty();
    assertThat(json.get("models")).isEmpty();
    assertThat(json.has("selected_deployment_id")).isTrue();
    assertThat(json.get("selected_deployment_id").isNull()).isTrue();
    assertThat(json.has("chosen_deployment_id")).isTrue();
    assertThat(json.get("chosen_deployment_id").isNull()).isTrue();
  }

  @Test
  void withTheSwitchOffBothListsAreEmpty() {
    signIn();
    when(pinned.preference(COURSE, STUDENT)).thenReturn(Optional.of(GROQ_A));
    when(resolver.resolve(eq(COURSE), any(CallerIdentity.class)))
        .thenReturn(new NotebookKeyChoice(null, NotebookKeyChoice.SWITCH_OFF, List.of(), true));

    var view = controller.models(COURSE);

    assertThat(view.pinnedProviders()).isEmpty();
    assertThat(view.models()).isEmpty();
    assertThat(view.selectedDeploymentId()).isNull();
    assertThat(view.chosenDeploymentId()).isNull();
    assertThatThrownBy(() -> controller.choose(COURSE, new NotebookKeyModelController.ModelRequest(GROQ_A)))
        .isInstanceOf(CodedException.class);
    verify(pinned, never()).choose(any(), any(), any());
  }

  @Test
  void choosingAnOfferedModelSavesItAndAnswersWithTheView() {
    signIn();
    answersWith(GROQ_B);

    var view = controller.choose(COURSE, new NotebookKeyModelController.ModelRequest(GROQ_B));

    verify(pinned).choose(COURSE, STUDENT, GROQ_B);
    assertThat(view.selectedDeploymentId()).isEqualTo(GROQ_B);
  }

  @Test
  void theRequestRequiresTheFieldButAllowsAnExplicitNull() throws Exception {
    var json = new ObjectMapper();

    assertThatThrownBy(() -> json.readValue("{}", NotebookKeyModelController.ModelRequest.class))
        .isInstanceOf(JsonProcessingException.class);
    assertThat(json.readValue("{\"deployment_id\":null}", NotebookKeyModelController.ModelRequest.class)
        .deploymentId()).isNull();
  }

  @Test
  void choosingNullOrNoBodyClearsThePreference() {
    signIn();

    controller.choose(COURSE, new NotebookKeyModelController.ModelRequest(null));
    var view = controller.choose(COURSE, null);

    verify(pinned, org.mockito.Mockito.times(2)).clear(COURSE, STUDENT);
    assertThat(view.models()).hasSize(2);
    verify(pinned, never()).choose(any(), any(), any());
  }

  @Test
  void aModelThatIsNotOfferedIs422WithTheFieldAndTheReason() {
    signIn();

    for (var wanted : new UUID[] {OPENAI, UUID.randomUUID()}) {
      assertThatThrownBy(() -> controller.choose(COURSE, new NotebookKeyModelController.ModelRequest(wanted)))
          .isInstanceOfSatisfying(CodedException.class, e -> {
            assertThat(e.code()).isEqualTo(CatalogCodes.VALIDATION_ERROR);
            assertThat(e.httpStatus()).isEqualTo(422);
            assertThat(e.errors().getFirst().get("field")).isEqualTo("deployment_id");
            assertThat(e.errors().getFirst().get("params"))
                .isEqualTo(java.util.Map.of("reason", "MODEL_NOT_AVAILABLE"));
          });
    }
    verify(pinned, never()).choose(any(), any(), any());
  }

  @Test
  void onlyAnActiveStudentOfAnAvailableNotebookSeesOrChooses() {
    var request = new NotebookKeyModelController.ModelRequest(GROQ_A);
    assertThatThrownBy(() -> controller.models(COURSE)).isInstanceOf(CodedException.class);
    assertThatThrownBy(() -> controller.choose(COURSE, request)).isInstanceOf(CodedException.class);

    signIn();
    assertThatThrownBy(() -> controller(false).models(COURSE)).isInstanceOf(CodedException.class);
    assertThatThrownBy(() -> controller(false).choose(COURSE, request)).isInstanceOf(CodedException.class);
    when(courses.require(eq(COURSE), any())).thenThrow(LlmErrorCode.LLM_STUDENT_NOT_ACTIVE.exception("no es alumno"));
    assertThatThrownBy(() -> controller.choose(COURSE, request)).isInstanceOf(CodedException.class);

    verify(pinned, never()).choose(any(), any(), any());
    verify(pinned, never()).clear(any(), any());
  }
}
