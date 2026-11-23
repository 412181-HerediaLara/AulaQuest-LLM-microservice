package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ApiExceptionHandler;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent.NotebookAccess;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent.NotebookController;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.ActiveStudentAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseAgentSettingsRepository;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentChatService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentEnablementService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.NotebookSettings;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookConversationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookCourseSettingsService;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookKeyResolver;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookRuntime;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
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
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** El corte de AGENT también alcanza al cuaderno que usa la key del alumno. */
@Import(StudentKeyAssistantIT.FixedStudentEndpointServedByWireMock.class)
@TestPropertySource(properties = {"llm.agent.notebook.enabled=true", "llm.agent.notebook.student-key-default=true",
    "llm.agent.notebook.worker-delay-ms=3600000", "llm.agent.notebook.reindex-delay-ms=3600000"})
class AgentNotebookStudentPolicyIT extends AbstractIntegrationIT {
  private static final String SECRET = "sk-student-test-0123456789";
  private static final String CHAT = "/v1/chat/completions";
  private static final WireMockServer PROVIDER = new WireMockServer(
      WireMockConfiguration.wireMockConfig().bindAddress("127.0.0.1").dynamicPort());
  private final UUID course = UUID.randomUUID();
  private final UUID student = UUID.randomUUID();
  private final UUID credential = UUID.randomUUID();
  private final UUID source = UUID.randomUUID();
  private UUID deployment;
  private MockMvc notebook;
  @Autowired AgentChatService chat;
  @Autowired CourseAgentSettingsRepository settings;
  @Autowired CourseAiGuard guard;
  @Autowired NotebookCourseSettingsService courseSettings;
  @Autowired NotebookConversationService conversations;
  @Autowired NotebookKeyResolver keyResolver;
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
    // Modelo del sistema del curso (con credencial de la organización): la key del alumno se elige por su proveedor.
    deployment = ByokCatalogSeed.credentialModel(jdbc, TEACHER, TestOrganization.ID, "openai-compatible",
        "{\"baseUrl\":\"https://api.openai.com/v1\"}", "gpt-4.1-mini");
    ByokCatalogSeed.enableStudentKeys(jdbc, TestOrganization.ID);
    var secret = crypto.encrypt(json.writeValueAsString(Map.of("apiKey", SECRET)));
    jdbc.update("insert into llm.provider_credentials(organization_id,id,provider_key,display_name,"
        + "public_configuration,encrypted_secrets,secret_nonce,secret_mask,created_by_user_id,state,scope,"
        + "owner_user_id) values (?,?,'openai-compatible','Alumno',?::jsonb,?,?,'sk-test',?,'ACTIVE','STUDENT',?)",
        TestOrganization.ID, credential, json.writeValueAsString(Map.of("baseUrl", StudentKeyCatalog.OPENAI_BASE_URL)),
        secret.value(), secret.nonce(), student, student);
    jdbc.update("insert into llm.student_assistant_key(id,organization_id,student_id,provider,credential_id,"
        + "status,consent_version,consent_accepted_at,created_at) values (?,?,?,'openai',?,'ACTIVE','byok-v1',now(),now())",
        UUID.randomUUID(), TestOrganization.ID, student, credential);
    jdbc.update("insert into llm.course_function_model_config(course_cohort_id,function,model_deployment_id)"
        + " values (?,'agent',?)", course, deployment);
    var choice = keyResolver.resolve(course, CallerIdentity.ofUser(student, "req-it", null));
    assertThat(choice.use()).isNotNull();
    assertThat(choice.use().call().credentialId()).isEqualTo(credential);
    doReturn(Set.of(source)).when(runtime).readySourceIds(eq(course), any());
    doReturn(new NotebookRuntime.Retrieved(List.of(), List.of())).when(runtime)
        .retrieve(eq(course), any(), any(), any(), any());
    doReturn(null).when(runtime).classify(any(), any());
    var courses = mock(ActiveStudentAuthorization.class);
    when(courses.require(eq(course), any())).thenAnswer(call -> call.getArgument(1));
    var access = new NotebookAccess(courses, new AgentEnablementService(settings, "all"), guard,
        new NotebookSettings(true, true, 10, 20L * 1024 * 1024), courseSettings);
    notebook = MockMvcBuilders.standaloneSetup(new NotebookController(chat, access, null, null, null, conversations))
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
    jdbc.update("delete from llm.course_function_policy where course_cohort_id = ?", course);
    jdbc.update("delete from llm.course_function_model_config where course_cohort_id = ?", course);
    jdbc.update("delete from llm.student_assistant_key where student_id = ?", student);
    purgeCallLog("user_id = ?", student);
    jdbc.update("delete from llm.provider_credentials where id = ?", credential);
    UUID systemCredential = jdbc.queryForObject("select credential_id from llm.model_deployments where id = ?",
        UUID.class, deployment);
    ByokCatalogSeed.withdraw(jdbc, deployment);
    jdbc.update("delete from llm.provider_credentials where id = ?", systemCredential);
  }

  private org.springframework.test.web.servlet.ResultActions ask() throws Exception {
    return notebook.perform(post("/api/llm/courses/" + course + "/agent/notebook/messages")
        .contentType(MediaType.APPLICATION_JSON).content("{\"text\":\"Explicame el tema\"}"));
  }

  @Test
  void offCutsBeforeTheStudentCredentialReachesTheProvider() throws Exception {
    jdbc.update("insert into llm.course_function_policy (organization_id,course_cohort_id,function,mode)"
        + " values (?,?,'agent','OFF')", TestOrganization.ID, course);
    ask().andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("LLM_FUNCTION_OFF"));
    PROVIDER.verify(0, WireMock.postRequestedFor(WireMock.urlEqualTo(CHAT)));
  }

  @Test
  void enabledUsesTheStudentCredential() throws Exception {
    ask().andExpect(status().isOk());
    PROVIDER.verify(1, WireMock.postRequestedFor(WireMock.urlEqualTo(CHAT))
        .withHeader("Authorization", WireMock.equalTo("Bearer " + SECRET)));
  }
}
