package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeyCatalog;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.AiProviderAdapter;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCapabilities;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderEmbeddingRequest;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderEmbeddings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderStreamListener;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ResponseFormat;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.StreamControl;
import ar.edu.utn.frc.tup.piv.llm.support.GatewayHeaders;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

/** El tutor socrático deja de usar keys de alumnos: la migración borra sus marcas y sus modelos de
 * curso, la API las rechaza y el turno sale con la cadena del sistema. */
class StudentKeyTutorRemovalIT extends AbstractIntegrationIT {
  private static final String BYOK_MODELS = "/api/llm/admin/byok-models";
  private static final String STEPS = "/api/llm/assistant/steps";
  private static final String TUTOR_NOT_ALLOWED = "BYOK_TUTOR_NOT_ALLOWED";
  private static final String STUDENT_SECRET = "sk-student-RAWSECRET-0123456789abcdef";
  private static final String SYSTEM_SECRET = "sk-system-RAWSECRET-fedcba9876543210";
  private static final String SOLUTION = "int total = values.stream().mapToInt(Integer::intValue).sum();";
  private static final String CHAT = "/v1/chat/completions";
  private static final String CLASSIFIER_MODEL = "mod-model";

  /** Base URL of the simulated provider that serves the fixed OpenAI address. */
  static volatile String servedBy;
  private static final WireMockServer PROVIDER = new WireMockServer(
      WireMockConfiguration.wireMockConfig().bindAddress("127.0.0.1").dynamicPort());

  /**
   * Una key de alumno solo sale a {@code api.openai.com}: este adaptador, que solo existe en el
   * contexto de test, atiende esa dirección con el proveedor simulado para que una llamada con la
   * key del alumno falle rápido y visible en vez de salir a la red.
   */
  @TestConfiguration
  static class FixedStudentEndpointServedByWireMock {
    @Bean
    static BeanPostProcessor studentEndpointToWireMock() {
      return new BeanPostProcessor() {
        @Override
        public Object postProcessAfterInitialization(Object bean, String beanName) {
          boolean openAi = bean instanceof AiProviderAdapter adapter
              && "openai-compatible".equals(adapter.descriptor().key());
          return openAi ? new ServedByWireMock((AiProviderAdapter) bean) : bean;
        }
      };
    }
  }

  static final class ServedByWireMock implements AiProviderAdapter {
    private final AiProviderAdapter delegate;

    ServedByWireMock(AiProviderAdapter delegateParam) {
      this.delegate = delegateParam;
    }

    private static ProviderCredentialMaterial served(ProviderCredentialMaterial credential) {
      if (!StudentKeyCatalog.OPENAI_BASE_URL.equals(credential.configuration("baseUrl"))) {
        return credential;
      }
      Map<String, String> configuration = new HashMap<>(credential.configuration());
      configuration.put("baseUrl", servedBy + "/v1");
      return new ProviderCredentialMaterial(credential.providerKey(), configuration, credential.secrets());
    }

    @Override
    public ProviderDescriptor descriptor() {
      return delegate.descriptor();
    }

    @Override
    public boolean isNonBillableLocalModel(String modelId) {
      return delegate.isNonBillableLocalModel(modelId);
    }

    @Override
    public void validate(ProviderCredentialMaterial credential) {
      delegate.validate(served(credential));
    }

    @Override
    public List<ModelDescriptor> discoverModels(ProviderCredentialMaterial credential) {
      return delegate.discoverModels(served(credential));
    }

    @Override
    public ProviderReply invoke(ProviderCredentialMaterial credential, ProviderInvocation invocation) {
      return delegate.invoke(served(credential), invocation);
    }

    @Override
    public ProviderReply invoke(ProviderCredentialMaterial credential, ProviderInvocation invocation,
        ResponseFormat format) {
      return delegate.invoke(served(credential), invocation, format);
    }

    @Override
    public ProviderReply stream(ProviderCredentialMaterial credential, ProviderInvocation invocation,
        ProviderStreamListener listener, StreamControl control) {
      return delegate.stream(served(credential), invocation, listener, control);
    }

    @Override
    public ProviderEmbeddings embed(ProviderCredentialMaterial credential, ProviderEmbeddingRequest request) {
      return delegate.embed(served(credential), request);
    }

    @Override
    public ProviderCapabilities capabilitiesFor(String modelId) {
      return delegate.capabilitiesFor(modelId);
    }

    @Override
    public boolean isRegistrable(Map<String, String> configuration, String modelId) {
      return delegate.isRegistrable(configuration, modelId);
    }

    @Override
    public boolean registersEmbeddings(Map<String, String> configuration) {
      return delegate.registersEmbeddings(configuration);
    }

    @Override
    public boolean embeddingOnly() {
      return delegate.embeddingOnly();
    }
  }

  private final UUID course = UUID.randomUUID();
  private final UUID student = UUID.randomUUID();
  private final UUID professor = UUID.randomUUID();
  private final UUID attempt = UUID.randomUUID();
  private final UUID systemCredential = UUID.randomUUID();
  private final UUID studentCredential = UUID.randomUUID();
  private final UUID catalogCredential = UUID.randomUUID();
  private final UUID systemDeployment = UUID.randomUUID();
  private final UUID pinnedDeployment = UUID.randomUUID();
  private final UUID catalogDeployment = UUID.randomUUID();
  private final UUID classifierDeployment = UUID.randomUUID();
  private final UUID byokMarkDeployment = UUID.randomUUID();

  @BeforeAll
  static void startProvider() {
    PROVIDER.start();
    servedBy = PROVIDER.baseUrl();
  }

  @AfterAll
  static void stopProvider() {
    PROVIDER.stop();
  }

  @AfterEach
  void cleanUp() {
    jdbc.update("delete from llm.assistant_turn_credential where student_id = ?", student);
    jdbc.update("delete from llm.assistant_usage_daily where learner_id = ?", student);
    jdbc.update("delete from llm.course_student_key_policy where course_cohort_id = ?", course);
    jdbc.update("delete from llm.course_student_key_model where course_cohort_id = ?", course);
    jdbc.update("delete from llm.student_assistant_key where student_id = ?", student);
    purgeCallLog("user_id = ?", student);
    jdbc.update("delete from llm.course_function_model_config where course_cohort_id = ?", course);
    jdbc.update("delete from llm.byok_enabled_model where organization_id = ? and deployment_id in (?, ?, ?)",
        TestOrganization.ID, pinnedDeployment, catalogDeployment, byokMarkDeployment);
    jdbc.update("delete from llm.model_deployments where id in (?, ?, ?, ?, ?)", systemDeployment, pinnedDeployment,
        catalogDeployment, classifierDeployment, byokMarkDeployment);
    jdbc.update("delete from llm.provider_credentials where id in (?, ?, ?)", systemCredential, studentCredential,
        catalogCredential);
    jdbc.update("delete from llm.course_organizations where course_id = ?", course);
    jdbc.update("delete from llm.student_key_settings where organization_id = ?", TestOrganization.ID);
    jdbc.update("delete from llm.student_key_provider_setting where organization_id = ?", TestOrganization.ID);
    jdbc.update("delete from llm.function_availability_policy where organization_id = ?", TestOrganization.ID);
  }

  // Tests

  @Test
  @Transactional
  void theAdminCannotMarkAModelForTheTutor() throws Exception {
    UUID credential = UUID.randomUUID();
    credential(credential, "{\"baseUrl\":\"" + StudentKeyCatalog.OPENAI_BASE_URL + "\"}");
    deployment(byokMarkDeployment, credential, "gpt-4.1-mini");

    JsonNode problem = call(admin(put(BYOK_MODELS).content("{\"models\":[{\"deployment_id\":\""
        + byokMarkDeployment + "\",\"tutor_enabled\":true,\"code_agent_enabled\":true}]}")), 422);

    assertThat(problem.get("code").asText()).isEqualTo("VALIDATION_ERROR");
    assertThat(problem.get("detail").asText()).isEqualTo("El tutor socrático no usa keys de alumnos.");
    assertThat(problem.get("errors").get(0).get("field").asText()).isEqualTo("models");
    assertThat(problem.get("errors").get(0).get("code").asText()).isEqualTo(TUTOR_NOT_ALLOWED);
    // El modelo referencia a la credencial: se borra primero para no violar la clave foránea.
    jdbc.update("delete from llm.model_deployments where id = ?", byokMarkDeployment);
    jdbc.update("delete from llm.provider_credentials where id = ?", credential);
  }

  @Test
  @Transactional
  void theProfessorCannotPinAModelForTheTutor() throws Exception {
    ownCourse(course);

    JsonNode problem = call(professor(put("/api/llm/courses/" + course + "/student-key-policy")
        .content("{\"practice_mode\":\"STUDENT_ONLY\",\"models\":[{\"provider\":\"openai\",\"function\":\"tutor\","
            + "\"deployment_id\":\"" + UUID.randomUUID() + "\"}]}")), 422);

    assertThat(problem.get("code").asText()).isEqualTo("VALIDATION_ERROR");
    assertThat(problem.get("detail").asText()).isEqualTo("El tutor socrático no usa keys de alumnos.");
    assertThat(problem.get("errors").get(0).get("field").asText()).isEqualTo("models");
    assertThat(problem.get("errors").get(0).get("code").asText()).isEqualTo(TUTOR_NOT_ALLOWED);
  }

  @Test
  void theSocraticTutorAnswersWithTheSystemEvenInAStudentOnlyCourse() throws Exception {
    teacherTutorOnlyFixture();

    JsonNode answer = step("turn-tutor");

    assertThat(answer.get("credential_scope").asText()).isEqualTo("SYSTEM");
    assertThat(answer.get("model").asText()).isEqualTo("sys-model");
    assertThat(calls(STUDENT_SECRET)).isEmpty();
    // El turno queda fijado al sistema (StudentKeyRouting.choose guarda su fila); nunca a la key del alumno.
    assertThat(jdbc.queryForList("select credential_scope from llm.assistant_turn_credential where student_id = ?",
        String.class, student)).containsExactly("SYSTEM");
    assertThat(jdbc.queryForObject("select last_used_at from llm.student_assistant_key where student_id = ?",
        java.sql.Timestamp.class, student)).isNull();
  }

  @Test
  void theMigrationLeavesNoTutorPinsAndTheChecksRejectThem() {
    assertThat(jdbc.queryForObject("select count(*) from llm.course_student_key_model where function = 'tutor'",
        Integer.class)).isZero();
    assertThat(jdbc.queryForObject("select count(*) from llm.byok_enabled_model where tutor_enabled",
        Integer.class)).isZero();

    ownCourse(course);
    jdbc.update("insert into llm.course_student_key_policy(organization_id,course_cohort_id,practice_mode,"
        + "assessment_mode,updated_by,updated_at) values (?,?,'STUDENT_ONLY','SYSTEM_ONLY',?,now())",
        TestOrganization.ID, course, TEACHER);
    credential(catalogCredential, "{}");
    deployment(catalogDeployment, catalogCredential, "gpt-4.1-mini");

    assertThatThrownBy(() -> jdbc.update("insert into llm.course_student_key_model(organization_id,course_cohort_id,"
        + "provider,function,model_id,deployment_id,position) values (?,?,'openai','tutor','gpt-4.1-mini',?,0)",
        TestOrganization.ID, course, catalogDeployment)).isInstanceOf(DataIntegrityViolationException.class);
    assertThatThrownBy(() -> jdbc.update("insert into llm.byok_enabled_model(organization_id,deployment_id,"
        + "tutor_enabled,code_agent_enabled,updated_by,updated_at,accepted_for_assisted_levels,accepted_by,"
        + "accepted_at) values (?,?,true,true,?,now(),true,?,now())", TestOrganization.ID, catalogDeployment,
        TEACHER, TEACHER)).isInstanceOf(DataIntegrityViolationException.class);
  }

  // Fixtures

  // Fixture del turno: todo como para que la key del alumno aplique a Asistido, y el curso en
  // STUDENT_ONLY, para que el tutor socrático tenga que responder igual con el sistema.
  private void teacherTutorOnlyFixture() throws Exception {
    provider();
    jdbc.update("delete from llm.student_key_settings where organization_id = ?", TestOrganization.ID);
    ownCourse(course);
    var secret = crypto.encrypt("{\"apiKey\":\"" + SYSTEM_SECRET + "\"}");
    jdbc.update("insert into llm.provider_credentials(organization_id,id,provider_key,display_name,"
        + "public_configuration,encrypted_secrets,secret_nonce,secret_mask,created_by_user_id,state)"
        + " values (?,?,'openai-compatible',?,?::jsonb,?,?,'sk-s...3210',?,'ACTIVE')",
        TestOrganization.ID, systemCredential, "Sistema " + systemCredential, providerConfiguration(),
        secret.value(), secret.nonce(), TEACHER);
    deployment(systemDeployment, systemCredential, "sys-model");
    deployment(pinnedDeployment, systemCredential, "pinned-model");
    deployment(classifierDeployment, systemCredential, CLASSIFIER_MODEL);
    for (String function : List.of("tutor", "code_agent")) {
      jdbc.update("insert into llm.course_function_model_config(course_cohort_id,function,model_deployment_id)"
          + " values (?,?,?)", course, function, systemDeployment);
    }
    jdbc.update("insert into llm.course_function_model_config(course_cohort_id,function,model_deployment_id)"
        + " values (?,'moderator',?)", course, classifierDeployment);
    credential(catalogCredential, "{\"baseUrl\":\"" + StudentKeyCatalog.OPENAI_BASE_URL + "\"}");
    deployment(catalogDeployment, catalogCredential, "gpt-4.1-mini");
    mark(catalogDeployment);
    mark(pinnedDeployment);
    studentKey();
    policy();
    jdbc.update("insert into llm.student_key_settings(organization_id,enabled,updated_at) values (?, true, now())"
        + " on conflict (organization_id) do update set enabled = true, disabled_reason = NULL",
        TestOrganization.ID);
    chat(SYSTEM_SECRET, "Pensá en recorrer la lista y acumular.", 5);
    chat(STUDENT_SECRET, "Probá con un acumulador.", 5);
    classifier();
  }

  private void provider() {
    PROVIDER.resetAll();
  }

  private String providerConfiguration() throws Exception {
    return json.writeValueAsString(Map.of("baseUrl", PROVIDER.baseUrl() + "/v1"));
  }

  private void credential(UUID id, String configuration) {
    jdbc.update("insert into llm.provider_credentials(organization_id,id,provider_key,display_name,"
        + "public_configuration,secret_mask,created_by_user_id,state,scope,secret_source,secret_ref,secret_version)"
        + " values (?,?,'openai-compatible',?,?::jsonb,'x',?,'ACTIVE','GLOBAL'::llm.provider_credential_scope,"
        + "'VAULT',?,1)", TestOrganization.ID, id, "Sistema " + id, configuration, TEACHER, "tpi/it/" + id);
  }

  private void deployment(UUID id, UUID credential, String model) {
    jdbc.update("insert into llm.model_deployments(id,credential_id,provider_key,adapter_version,model_id,"
        + "model_version,capabilities,evaluator_state) values (?,?,'openai-compatible','1',?,'1','{}'::jsonb,"
        + "'CANDIDATE')", id, credential, model);
  }

  private void mark(UUID deployment) {
    jdbc.update("insert into llm.byok_enabled_model(organization_id,deployment_id,tutor_enabled,code_agent_enabled,"
        + "updated_by,updated_at,accepted_for_assisted_levels,accepted_by,accepted_at)"
        + " values (?,?,false,true,?,now(),true,?,now()) on conflict do nothing", TestOrganization.ID,
        deployment, TEACHER, TEACHER);
  }

  private void studentKey() throws Exception {
    var secret = crypto.encrypt("{\"apiKey\":\"" + STUDENT_SECRET + "\"}");
    jdbc.update("insert into llm.provider_credentials(organization_id,id,provider_key,display_name,"
        + "public_configuration,encrypted_secrets,secret_nonce,secret_mask,created_by_user_id,state,scope,"
        + "owner_user_id) values (?,?,'openai-compatible','Asistente OpenAI',?::jsonb,?,?,'sk-s...cdef',?,'ACTIVE',"
        + "'STUDENT',?)", TestOrganization.ID, studentCredential,
        json.writeValueAsString(Map.of("baseUrl", StudentKeyCatalog.OPENAI_BASE_URL)), secret.value(),
        secret.nonce(), student, student);
    jdbc.update("insert into llm.student_assistant_key(id,organization_id,student_id,provider,credential_id,"
        + "status,consent_version,consent_accepted_at,created_at)"
        + " values (?,?,?,'openai',?,'ACTIVE','byok-v1',now(),now())", UUID.randomUUID(),
        TestOrganization.ID, student, studentCredential);
  }

  private void policy() {
    jdbc.update("insert into llm.course_student_key_policy(organization_id,course_cohort_id,practice_mode,"
        + "assessment_mode,updated_by,updated_at) values (?,?,'STUDENT_ONLY','SYSTEM_ONLY',?,now())",
        TestOrganization.ID, course, TEACHER);
    jdbc.update("insert into llm.course_student_key_model(organization_id,course_cohort_id,provider,function,"
        + "model_id,deployment_id,position) values (?,?,'openai','code_agent','pinned-model',?,0)",
        TestOrganization.ID, course, pinnedDeployment);
  }

  private void chat(String secret, String content, int priority) throws Exception {
    String body = json.writeValueAsString(Map.of("choices",
        List.of(Map.of("message", Map.of("role", "assistant", "content", content), "finish_reason", "stop")),
        "usage", Map.of("prompt_tokens", 100, "completion_tokens", 20)));
    PROVIDER.stubFor(WireMock.post(WireMock.urlEqualTo(CHAT)).atPriority(priority)
        .withHeader("Authorization", WireMock.equalTo("Bearer " + secret))
        .willReturn(WireMock.aResponse().withStatus(200).withHeader("Content-Type", "application/json")
            .withBody(body)));
  }

  private void classifier() throws Exception {
    String reply = json.writeValueAsString(Map.of("choices", List.of(Map.of("message", Map.of("role", "assistant",
        "content", "{\"intent\":\"legitimate\",\"confidence\":0.99}"), "finish_reason", "stop")),
        "usage", Map.of("prompt_tokens", 10, "completion_tokens", 5)));
    PROVIDER.stubFor(WireMock.post(WireMock.urlEqualTo(CHAT)).atPriority(1)
        .withHeader("Authorization", WireMock.equalTo("Bearer " + SYSTEM_SECRET))
        .withRequestBody(WireMock.matching(".*" + CLASSIFIER_MODEL + ".*"))
        .willReturn(WireMock.aResponse().withStatus(200).withHeader("Content-Type", "application/json")
            .withBody(reply)));
  }

  // Requests

  private MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder request) {
    return GatewayHeaders.humanAs(GatewayHeaders.ADMIN, "ADMIN").apply(request)
        .header("X-Organization-Id", TestOrganization.ID.toString()).contentType(MediaType.APPLICATION_JSON);
  }

  private MockHttpServletRequestBuilder professor(MockHttpServletRequestBuilder request) {
    IntegrationIdentityStubState.reset();
    CURSOS_DEL_DOCENTE.add(course);
    CURSOS_CON_PROFESSOR.add(course);
    return GatewayHeaders.humanAs(professor, "PROFESSOR").apply(request)
        .header("X-Organization-Id", TestOrganization.ID.toString()).contentType(MediaType.APPLICATION_JSON);
  }

  private JsonNode call(MockHttpServletRequestBuilder request, int status) throws Exception {
    var response = mvc.perform(request).andReturn().getResponse();
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
    String content = response.getContentAsString();
    return content.isEmpty() ? json.nullNode() : json.readTree(content);
  }

  private JsonNode step(String turnId) throws Exception {
    Map<String, Object> context = new java.util.LinkedHashMap<>();
    context.put("attempt_id", attempt);
    context.put("student_id", student);
    context.put("course_id", course);
    context.put("attempt_mode", "PRACTICE");
    context.put("language", "java");
    context.put("turn_id", turnId);
    context.put("student_key_mode", "STUDENT_ONLY");
    String body = json.writeValueAsString(Map.of("assistance", "SOCRATIC_TUTOR", "expected_solution", SOLUTION,
        "messages", List.of(Map.of("role", "system", "content", "nota del IDE"),
            Map.of("role", "user", "content", "¿Por qué falla mi suma?")),
        "tools", List.of(), "attempt_context", context));
    MockHttpServletResponse response = mvc.perform(post(STEPS)
        .header("X-Principal-Type", "service").header("X-Service-Id", "practical-challenge-service")
        .header("X-Service-Scopes", "MS,llm.assistant.step")
        .header("Idempotency-Key", UUID.randomUUID().toString())
        .header("X-Organization-Id", TestOrganization.ID.toString()).contentType(MediaType.APPLICATION_JSON)
        .content(body)).andReturn().getResponse();
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(200);
    assertThat(response.getContentAsString()).doesNotContain(STUDENT_SECRET).doesNotContain(SYSTEM_SECRET);
    return json.readTree(response.getContentAsString());
  }

  private List<com.github.tomakehurst.wiremock.verification.LoggedRequest> calls(String secret) {
    return PROVIDER.findAll(WireMock.postRequestedFor(WireMock.urlEqualTo(CHAT))
        .withHeader("Authorization", WireMock.equalTo("Bearer " + secret)));
  }
}
