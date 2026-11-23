package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ApiExceptionHandler;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent.NotebookAccess;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent.NotebookController;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent.NotebookKeyModelController;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.ActiveStudentAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseAgentSettingsRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentChatService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentEnablementService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.NotebookSettings;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookConversationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookCourseSettingsService;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookKeyChoice;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookKeyResolver;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookPinnedKeys;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookRuntime;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeyCatalog;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** Curso con modelo del cuaderno de Gemini y alumno con key de OpenAI: con un
 * modelo de OpenAI fijado para la ayuda de código, el cuaderno llama a OpenAI
 * con la key del alumno y el modelo fijado, y el alumno puede cambiarlo. */
@Import(StudentKeyAssistantIT.FixedStudentEndpointServedByWireMock.class)
@TestPropertySource(properties = {"llm.agent.notebook.enabled=true", "llm.agent.notebook.student-key-default=true",
    "llm.agent.notebook.worker-delay-ms=3600000", "llm.agent.notebook.reindex-delay-ms=3600000"})
class AgentNotebookPinnedKeysIT extends AbstractIntegrationIT {
  private static final String SECRET = "sk-student-pinned-0123456789";
  private static final String CHAT = "/v1/chat/completions";
  private static final String MINI = "gpt-4.1-mini";
  private static final String NANO = "gpt-4.1-nano";
  private static final WireMockServer PROVIDER = new WireMockServer(
      WireMockConfiguration.wireMockConfig().bindAddress("127.0.0.1").dynamicPort());
  private final UUID course = UUID.randomUUID();
  private final UUID student = UUID.randomUUID();
  private final UUID credential = UUID.randomUUID();
  private final UUID source = UUID.randomUUID();
  private UUID courseModel;
  private UUID mini;
  private UUID nano;
  private MockMvc notebook;
  @Autowired AgentChatService chat;
  @Autowired CourseAgentSettingsRepository settings;
  @Autowired CourseAiGuard guard;
  @Autowired NotebookCourseSettingsService courseSettings;
  @Autowired NotebookConversationService conversations;
  @Autowired NotebookKeyResolver keyResolver;
  @Autowired NotebookPinnedKeys pinnedKeys;
  @MockitoSpyBean NotebookRuntime runtime;

  @BeforeAll
  static void start() {
    PROVIDER.start();
    StudentKeyAssistantIT.servedBy = PROVIDER.baseUrl();
  }

  @AfterAll
  static void stop() {
    PROVIDER.stop();
  }

  @BeforeEach
  void fixture() throws Exception {
    PROVIDER.resetAll();
    ownCourse(course);
    courseModel = ByokCatalogSeed.offer(jdbc, TEACHER, "gemini", "{}", "gemini-2.5-flash");
    String openAi = json.writeValueAsString(Map.of("baseUrl", StudentKeyCatalog.OPENAI_BASE_URL));
    mini = ByokCatalogSeed.offer(jdbc, TEACHER, "openai-compatible", openAi, MINI);
    nano = ByokCatalogSeed.offer(jdbc, TEACHER, "openai-compatible", openAi, NANO);
    ByokCatalogSeed.enableStudentKeys(jdbc, TestOrganization.ID);
    var secret = crypto.encrypt(json.writeValueAsString(Map.of("apiKey", SECRET)));
    jdbc.update("insert into llm.provider_credentials(organization_id,id,provider_key,display_name,"
        + "public_configuration,encrypted_secrets,secret_nonce,secret_mask,created_by_user_id,state,scope,"
        + "owner_user_id) values (?,?,'openai-compatible','Alumno',?::jsonb,?,?,'sk-test',?,'ACTIVE','STUDENT',?)",
        TestOrganization.ID, credential, openAi, secret.value(), secret.nonce(), student, student);
    jdbc.update("insert into llm.student_assistant_key(id,organization_id,student_id,provider,credential_id,"
        + "status,consent_version,consent_accepted_at,created_at) values (?,?,?,'openai',?,'ACTIVE','byok-v1',now(),now())",
        UUID.randomUUID(), TestOrganization.ID, student, credential);
    jdbc.update("insert into llm.course_function_model_config(course_cohort_id,function,model_deployment_id)"
        + " values (?,'agent',?)", course, courseModel);
    doReturn(Set.of(source)).when(runtime).readySourceIds(eq(course), any());
    doReturn(new NotebookRuntime.Retrieved(List.of(), List.of())).when(runtime)
        .retrieve(eq(course), any(), any(), any(), any());
    doReturn(null).when(runtime).classify(any(), any());
    var courses = mock(ActiveStudentAuthorization.class);
    when(courses.require(eq(course), any())).thenAnswer(call -> call.getArgument(1));
    var access = new NotebookAccess(courses, new AgentEnablementService(settings, "all"), guard,
        new NotebookSettings(true, true, 10, 20L * 1024 * 1024), courseSettings);
    notebook = MockMvcBuilders.standaloneSetup(new NotebookController(chat, access, null, null, null, conversations),
            new NotebookKeyModelController(access, keyResolver, pinnedKeys))
        .setControllerAdvice(new ApiExceptionHandler()).addPlaceholderValue("app.api.private-path", "/api/llm").build();
    var token = UsernamePasswordAuthenticationToken.authenticated(student.toString(), null, List.of());
    token.setDetails(new GatewayCallerDetails(student.toString(), "req-it", null, Set.of(), Set.of("STUDENT")));
    SecurityContextHolder.getContext().setAuthentication(token);
    PROVIDER.stubFor(WireMock.post(WireMock.urlEqualTo(CHAT)).willReturn(WireMock.okJson(
        "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"Repasemos el tema.\"},"
            + "\"finish_reason\":\"stop\"}],\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":5}}")));
  }

  @AfterEach
  void cleanup() {
    SecurityContextHolder.clearContext();
    jdbc.update("delete from llm.notebook_model_preference where course_cohort_id = ?", course);
    jdbc.update("delete from llm.course_student_key_model where course_cohort_id = ?", course);
    jdbc.update("delete from llm.course_student_key_policy where course_cohort_id = ?", course);
    jdbc.update("delete from llm.course_function_model_config where course_cohort_id = ?", course);
    jdbc.update("delete from llm.student_assistant_key where student_id = ?", student);
    purgeCallLog("user_id = ?", student);
    jdbc.update("delete from llm.provider_credentials where id = ?", credential);
    ByokCatalogSeed.withdraw(jdbc, mini);
    ByokCatalogSeed.withdraw(jdbc, nano);
    ByokCatalogSeed.withdraw(jdbc, courseModel);
  }

  private void pin(UUID... deployments) {
    jdbc.update("insert into llm.course_student_key_policy(organization_id,course_cohort_id,practice_mode,"
        + "assessment_mode,updated_by,updated_at) values (?,?,'STUDENT_THEN_SYSTEM','SYSTEM_ONLY',?,now())",
        TestOrganization.ID, course, TEACHER);
    for (int position = 0; position < deployments.length; position++) {
      String model = deployments[position].equals(mini) ? MINI : NANO;
      jdbc.update("insert into llm.course_student_key_model(organization_id,course_cohort_id,provider,model_id,"
          + "deployment_id,position,function) values (?,?,'openai',?,?,?,'code_agent')", TestOrganization.ID,
          course, model, deployments[position], position);
    }
  }

  private ResultActions ask() throws Exception {
    return notebook.perform(post("/api/llm/courses/" + course + "/agent/notebook/messages")
        .contentType(MediaType.APPLICATION_JSON).content("{\"text\":\"Explicame el tema\"}"));
  }

  private void verifyStudentCallWith(String model) {
    PROVIDER.verify(1, WireMock.postRequestedFor(WireMock.urlEqualTo(CHAT))
        .withHeader("Authorization", WireMock.equalTo("Bearer " + SECRET))
        .withRequestBody(WireMock.matchingJsonPath("$.model", WireMock.equalTo(model))));
  }

  @Test
  void withoutAPinTheKeyOfAnotherProviderIsStillAMismatch() throws Exception {
    var choice = keyResolver.resolve(course, CallerIdentity.ofUser(student, "req-it", null));

    assertThat(choice.use()).isNull();
    assertThat(choice.reason()).isEqualTo(NotebookKeyChoice.PROVIDER_MISMATCH);
    notebook.perform(get("/api/llm/courses/" + course + "/agent/notebook/key/model"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.pinned_providers").isEmpty())
        .andExpect(jsonPath("$.models").isEmpty()).andExpect(jsonPath("$.selected_deployment_id").isEmpty());
  }

  @Test
  void withAPinTheNotebookCallsTheOtherProviderWithTheStudentKeyAndThePinnedModel() throws Exception {
    pin(mini, nano);
    var choice = keyResolver.resolve(course, CallerIdentity.ofUser(student, "req-it", null));
    assertThat(choice.use().call().credentialId()).isEqualTo(credential);
    assertThat(choice.use().call().deploymentId()).isEqualTo(mini);
    assertThat(choice.courseProviders()).containsExactly("gemini");

    ask().andExpect(status().isOk());

    verifyStudentCallWith(MINI);
  }

  @Test
  void choosingAnotherPinnedModelChangesTheModelSent() throws Exception {
    pin(mini, nano);
    String base = "/api/llm/courses/" + course + "/agent/notebook/key/model";
    notebook.perform(get(base)).andExpect(status().isOk())
        .andExpect(jsonPath("$.pinned_providers[0]").value("openai"))
        .andExpect(jsonPath("$.models.length()").value(2))
        .andExpect(jsonPath("$.selected_deployment_id").value(mini.toString()))
        .andExpect(jsonPath("$.chosen_deployment_id").value(nullValue()));

    notebook.perform(put(base).contentType(MediaType.APPLICATION_JSON)
            .content("{\"deployment_id\":\"" + nano + "\"}"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.selected_deployment_id").value(nano.toString()))
        .andExpect(jsonPath("$.chosen_deployment_id").value(nano.toString()));
    notebook.perform(get(base)).andExpect(status().isOk())
        .andExpect(jsonPath("$.selected_deployment_id").value(nano.toString()))
        .andExpect(jsonPath("$.chosen_deployment_id").value(nano.toString()));
    ask().andExpect(status().isOk());
    verifyStudentCallWith(NANO);

    // An omitted field must not clear the saved choice; only an explicit null resets it.
    notebook.perform(put(base).contentType(MediaType.APPLICATION_JSON).content("{}"))
        .andExpect(status().isBadRequest());
    notebook.perform(get(base)).andExpect(status().isOk())
        .andExpect(jsonPath("$.selected_deployment_id").value(nano.toString()))
        .andExpect(jsonPath("$.chosen_deployment_id").value(nano.toString()));

    notebook.perform(put(base).contentType(MediaType.APPLICATION_JSON)
            .content("{\"deployment_id\":\"" + courseModel + "\"}"))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.errors[0].field").value("deployment_id"))
        .andExpect(jsonPath("$.errors[0].params.reason").value("MODEL_NOT_AVAILABLE"));
    // Un deployment_id que no es UUID no llega a la validación del modelo.
    notebook.perform(put(base).contentType(MediaType.APPLICATION_JSON).content("{\"deployment_id\":\"no-es-uuid\"}"))
        .andExpect(status().isBadRequest());
    // Fijar a propósito el predeterminado queda como elección; null vuelve al predeterminado sin elección.
    notebook.perform(put(base).contentType(MediaType.APPLICATION_JSON)
            .content("{\"deployment_id\":\"" + mini + "\"}"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.selected_deployment_id").value(mini.toString()))
        .andExpect(jsonPath("$.chosen_deployment_id").value(mini.toString()));
    notebook.perform(put(base).contentType(MediaType.APPLICATION_JSON).content("{\"deployment_id\":null}"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.selected_deployment_id").value(mini.toString()))
        .andExpect(jsonPath("$.chosen_deployment_id").value(nullValue()));
    notebook.perform(get(base)).andExpect(status().isOk())
        .andExpect(jsonPath("$.selected_deployment_id").value(mini.toString()))
        .andExpect(jsonPath("$.chosen_deployment_id").value(nullValue()));
  }
}
