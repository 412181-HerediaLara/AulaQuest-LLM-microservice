package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort.Membership;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeyCatalog;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.FunctionMode;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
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
import ar.edu.utn.frc.tup.piv.llm.support.FunctionModeSeed;
import ar.edu.utn.frc.tup.piv.llm.support.GatewayHeaders;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Los interruptores de las keys de alumnos: el de la organización y el de cada proveedor, con el
 * turno real del asistente, de punta a punta contra Postgres y un proveedor simulado. */
@TestPropertySource(properties = "llm.student-keys.admitted-providers=openai,gemini,chatgpt-codex")
class StudentKeySwitchesIT extends AbstractIntegrationIT {
  private static final String SETTINGS = "/api/llm/admin/student-keys/settings";
  private static final String PROVIDERS = "/api/llm/admin/student-keys/providers";
  private static final String BYOK_MODELS = "/api/llm/admin/byok-models";
  private static final String BYOK_CATALOG = "/api/llm/admin/byok-models/catalog";
  private static final String STEPS = "/api/llm/assistant/steps";
  private static final String MY_KEY = "/api/llm/me/assistant-key";
  private static final String MY_COURSES = "/api/llm/me/assistant-key/courses";
  private static final String LOCKED = "STUDENT_KEYS_LOCKED_BY_CODE_AGENT";
  private static final String STUDENT_SECRET = "sk-student-RAWSECRET-0123456789abcdef";
  private static final String SYSTEM_SECRET = "sk-system-RAWSECRET-fedcba9876543210";
  private static final String SOLUTION = "int total = values.stream().mapToInt(Integer::intValue).sum();";
  private static final String CHAT = "/v1/chat/completions";
  private static final String ADMIN_BYOK = "{\"models\":[]}";
  private static final String CODEX_MODEL = "{\"provider\":\"chatgpt-codex\",\"model_id\":\"gpt-5-codex\"}";

  /** Base URL of the simulated provider that serves the fixed OpenAI address; each IT that imports
   * {@link FixedStudentEndpointServedByWireMock} sets it to its own server before the tests run. */
  static volatile String servedBy;
  private static final WireMockServer PROVIDER = new WireMockServer(
      WireMockConfiguration.wireMockConfig().bindAddress("127.0.0.1").dynamicPort());

  /**
   * Desde L13 una key de alumno solo sale a la dirección fija de OpenAI ({@code api.openai.com}), así
   * que la credencial STUDENT de estas pruebas la lleva tal cual y el gateway la acepta como en
   * producción. Este adaptador, que solo existe en el contexto de test, atiende esa dirección con el
   * proveedor simulado: las credenciales del sistema y todo lo demás pasan sin tocarse.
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

  @MockitoBean private CourseMembershipPort memberships;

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

  @BeforeAll
  static void startProvider() {
    PROVIDER.start();
    servedBy = PROVIDER.baseUrl();
  }

  @AfterAll
  static void stopProvider() {
    PROVIDER.stop();
  }

  @BeforeEach
  void fixture() throws Exception {
    PROVIDER.resetAll();
    jdbc.update("delete from llm.student_key_settings where organization_id = ?", TestOrganization.ID);
    jdbc.update("delete from llm.student_key_provider_setting where organization_id = ?", TestOrganization.ID);
    jdbc.update("delete from llm.function_availability_policy where organization_id = ?", TestOrganization.ID);
    ownCourse(course);
    systemChain();
    catalogOffer();
    studentKey();
    policy("STUDENT_THEN_SYSTEM");
    chat(SYSTEM_SECRET, 200, "Pensá en recorrer la lista y acumular.");
    chat(STUDENT_SECRET, 200, "Probá con un acumulador.");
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
    jdbc.update("delete from llm.byok_enabled_model where organization_id = ? and deployment_id in (?, ?)",
        TestOrganization.ID, pinnedDeployment, catalogDeployment);
    jdbc.update("delete from llm.model_deployments where id in (?, ?, ?)", systemDeployment, pinnedDeployment,
        catalogDeployment);
    jdbc.update("delete from llm.provider_credentials where id in (?, ?, ?)", systemCredential, studentCredential,
        catalogCredential);
    jdbc.update("delete from llm.course_organizations where course_id = ?", course);
    jdbc.update("delete from llm.student_key_settings where organization_id = ?", TestOrganization.ID);
    jdbc.update("delete from llm.student_key_provider_setting where organization_id = ?", TestOrganization.ID);
    jdbc.update("delete from llm.function_availability_policy where organization_id = ?", TestOrganization.ID);
  }

  // Fixtures

  private void systemChain() throws Exception {
    var secret = crypto.encrypt("{\"apiKey\":\"" + SYSTEM_SECRET + "\"}");
    jdbc.update("insert into llm.provider_credentials(organization_id,id,provider_key,display_name,"
        + "public_configuration,encrypted_secrets,secret_nonce,secret_mask,created_by_user_id,state)"
        + " values (?,?,'openai-compatible',?,?::jsonb,?,?,'sk-s...3210',?,'ACTIVE')",
        TestOrganization.ID, systemCredential, "Sistema " + systemCredential, providerConfiguration(),
        secret.value(), secret.nonce(), TEACHER);
    deployment(systemDeployment, systemCredential, "sys-model");
    deployment(pinnedDeployment, systemCredential, "pinned-model");
    for (String function : List.of("tutor", "code_agent")) {
      jdbc.update("insert into llm.course_function_model_config(course_cohort_id,function,model_deployment_id)"
          + " values (?,?,?)", course, function, systemDeployment);
    }
  }

  private void catalogOffer() {
    vaultCredential(catalogCredential, "{\"baseUrl\":\"" + StudentKeyCatalog.OPENAI_BASE_URL + "\"}");
    deployment(catalogDeployment, catalogCredential, "gpt-4.1-mini");
    jdbc.update("insert into llm.byok_enabled_model(organization_id,deployment_id,tutor_enabled,code_agent_enabled,"
        + "updated_by,updated_at,accepted_for_assisted_levels,accepted_by,accepted_at)"
        + " values (?,?,false,true,?,now(),true,?,now())", TestOrganization.ID, catalogDeployment, TEACHER,
        TEACHER);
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
        + "status,last_failure_reason,last_failure_at,consent_version,consent_accepted_at,created_at)"
        + " values (?,?,?,'openai',?,'ACTIVE',null,null,'byok-v1',now(),now())", UUID.randomUUID(),
        TestOrganization.ID, student, studentCredential);
  }

  private void vaultCredential(UUID id, String configuration) {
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

  private void policy(String mode) {
    jdbc.update("delete from llm.course_student_key_policy where course_cohort_id = ?", course);
    jdbc.update("delete from llm.course_student_key_model where course_cohort_id = ?", course);
    jdbc.update("insert into llm.course_student_key_policy(organization_id,course_cohort_id,practice_mode,"
        + "assessment_mode,updated_by,updated_at) values (?,?,?,'SYSTEM_ONLY',?,now())",
        TestOrganization.ID, course, mode, TEACHER);
    jdbc.update("insert into llm.course_student_key_model(organization_id,course_cohort_id,provider,function,"
        + "model_id,deployment_id,position) values (?,?,'openai','code_agent','pinned-model',?,0)",
        TestOrganization.ID, course, pinnedDeployment);
    jdbc.update("insert into llm.byok_enabled_model(organization_id,deployment_id,tutor_enabled,code_agent_enabled,"
        + "updated_by,updated_at,accepted_for_assisted_levels,accepted_by,accepted_at)"
        + " values (?,?,false,true,?,now(),true,?,now()) on conflict do nothing", TestOrganization.ID,
        pinnedDeployment, TEACHER, TEACHER);
  }

  private void enableStudentKeys() {
    jdbc.update("insert into llm.student_key_settings(organization_id,enabled,updated_at) values (?, true, now())"
        + " on conflict (organization_id) do update set enabled = true, disabled_reason = NULL",
        TestOrganization.ID);
  }

  private String providerConfiguration() throws Exception {
    return json.writeValueAsString(Map.of("baseUrl", PROVIDER.baseUrl() + "/v1"));
  }

  private void chat(String secret, int status, String content) throws Exception {
    String body = json.writeValueAsString(Map.of("choices",
        List.of(Map.of("message", Map.of("role", "assistant", "content", content), "finish_reason", "stop")),
        "usage", Map.of("prompt_tokens", 100, "completion_tokens", 20)));
    PROVIDER.stubFor(WireMock.post(WireMock.urlEqualTo(CHAT))
        .withHeader("Authorization", WireMock.equalTo("Bearer " + secret))
        .willReturn(WireMock.aResponse().withStatus(status).withHeader("Content-Type", "application/json")
            .withBody(body)));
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
    // La membresía es un mock en este IT: sin esta respuesta devuelve null y la ruta del docente da 500.
    when(memberships.membership(any(), eq(professor), any())).thenReturn(new Membership("PROFESSOR", "ACTIVE"));
    return GatewayHeaders.humanAs(professor, "PROFESSOR").apply(request)
        .header("X-Organization-Id", TestOrganization.ID.toString()).contentType(MediaType.APPLICATION_JSON);
  }

  private JsonNode call(MockHttpServletRequestBuilder request, int status) throws Exception {
    var response = mvc.perform(request).andReturn().getResponse();
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
    String content = response.getContentAsString();
    return content.isEmpty() ? json.nullNode() : json.readTree(content);
  }

  private String policyUri() {
    return "/api/llm/courses/" + course + "/student-key-policy";
  }

  private String body(String assistance, String turnId) throws Exception {
    Map<String, Object> context = new java.util.LinkedHashMap<>();
    context.put("attempt_id", attempt);
    context.put("student_id", student);
    context.put("course_id", course);
    context.put("attempt_mode", "PRACTICE");
    context.put("language", "java");
    context.put("turn_id", turnId);
    context.put("student_key_mode", "STUDENT_THEN_SYSTEM");
    return json.writeValueAsString(Map.of("assistance", assistance, "expected_solution", SOLUTION,
        "messages", List.of(Map.of("role", "system", "content", "nota del IDE"),
            Map.of("role", "user", "content", "¿Cómo sumo una lista?")),
        "tools", List.of(), "attempt_context", context));
  }

  private JsonNode practice(String turnId) throws Exception {
    MockHttpServletResponse response = mvc.perform(post(STEPS)
        .header("X-Principal-Type", "service").header("X-Service-Id", "practical-challenge-service")
        .header("X-Service-Scopes", "MS,llm.assistant.step")
        .header("Idempotency-Key", UUID.randomUUID().toString())
        .header("X-Organization-Id", TestOrganization.ID.toString()).contentType(MediaType.APPLICATION_JSON)
        .content(body("ASSISTED", turnId))).andReturn().getResponse();
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(200);
    assertThat(response.getContentAsString()).doesNotContain(STUDENT_SECRET).doesNotContain(SYSTEM_SECRET);
    return json.readTree(response.getContentAsString());
  }

  private List<LoggedRequest> calls(String secret) {
    return PROVIDER.findAll(WireMock.postRequestedFor(WireMock.urlEqualTo(CHAT))
        .withHeader("Authorization", WireMock.equalTo("Bearer " + secret)));
  }

  private static JsonNode findProvider(JsonNode listing, String provider) {
    for (JsonNode item : listing.get("providers")) {
      if (provider.equals(item.get("provider").asText())) {
        return item;
      }
    }
    return null;
  }

  // Tests

  @Test
  void organizationWithoutSettingsKeepsStudentKeysOff() throws Exception {
    JsonNode settings = call(admin(get(SETTINGS)), 200);

    assertThat(settings.get("enabled").asBoolean()).isFalse();
    assertThat(settings.get("locked").asBoolean()).isFalse();
    assertThat(settings.get("locked_reason").isNull()).isTrue();
    assertThat(settings.get("disabled_reason").isNull()).isTrue();
    assertThat(settings.get("updated_at").isNull()).isTrue();
    assertThat(settings.get("updated_by").isNull()).isTrue();

    JsonNode turn = practice("turn-off");

    assertThat(turn.get("credential_scope").asText()).isEqualTo("SYSTEM");
    assertThat(calls(STUDENT_SECRET)).isEmpty();
  }

  @Test
  void enablingWithTheCodeAgentInOrganizationUsesTheStudentKey() throws Exception {
    JsonNode saved = call(admin(put(SETTINGS).content("{\"enabled\":true}")), 200);

    assertThat(saved.get("enabled").asBoolean()).isTrue();
    assertThat(saved.get("locked").asBoolean()).isFalse();
    assertThat(saved.get("disabled_reason").isNull()).isTrue();
    assertThat(saved.get("updated_by").asText()).isEqualTo(GatewayHeaders.ADMIN.toString());
    assertThat(jdbc.queryForObject("select enabled from llm.student_key_settings where organization_id = ?",
        Boolean.class, TestOrganization.ID)).isTrue();

    assertThat(practice("turn-on").get("credential_scope").asText()).isEqualTo("STUDENT");
    assertThat(calls(STUDENT_SECRET)).hasSize(1);
  }

  @Test
  void enablingWithTheCodeAgentInTeacherKeyOnlyIsAccepted() throws Exception {
    FunctionModeSeed.set(jdbc, TestOrganization.ID, ModelFunction.CODE_AGENT, FunctionMode.TEACHER_KEY_ONLY);

    JsonNode saved = call(admin(put(SETTINGS).content("{\"enabled\":true}")), 200);

    assertThat(saved.get("enabled").asBoolean()).isTrue();
    assertThat(saved.get("locked").asBoolean()).isFalse();
  }

  @Test
  void theEffectiveCodeAgentOffTurnsTheSwitchOffAndLocksIt() throws Exception {
    enableStudentKeys();
    FunctionModeSeed.set(jdbc, TestOrganization.ID, ModelFunction.CODE_AGENT, FunctionMode.OFF);

    JsonNode settings = call(admin(get(SETTINGS)), 200);

    assertThat(settings.get("enabled").asBoolean()).isFalse();
    assertThat(settings.get("locked").asBoolean()).isTrue();
    assertThat(settings.get("locked_reason").asText()).isEqualTo("CODE_AGENT_OFF");
    assertThat(settings.get("disabled_reason").asText()).isEqualTo("CODE_AGENT_OFF");
    assertThat(settings.get("updated_by").isNull()).isTrue();
    Map<String, Object> row = jdbc.queryForMap("select enabled, disabled_reason, updated_by"
        + " from llm.student_key_settings where organization_id = ?", TestOrganization.ID);
    assertThat(row.get("enabled")).isEqualTo(false);
    assertThat(row.get("disabled_reason")).isEqualTo("CODE_AGENT_OFF");
    assertThat(row.get("updated_by")).isNull();
  }

  @Test
  void aLockedSwitchRejectsEveryChange() throws Exception {
    enableStudentKeys();
    FunctionModeSeed.set(jdbc, TestOrganization.ID, ModelFunction.CODE_AGENT, FunctionMode.OFF);
    call(admin(get(SETTINGS)), 200);

    JsonNode enabling = call(admin(put(SETTINGS).content("{\"enabled\":true}")), 409);
    assertThat(enabling.get("code").asText()).isEqualTo(LOCKED);
    assertThat(enabling.get("detail").asText()).isEqualTo(
        "Prendé el Agente de código de la organización para usar keys de alumnos.");

    assertThat(call(admin(put(SETTINGS).content("{\"enabled\":false}")), 200).get("enabled").asBoolean())
        .isFalse();
    assertThat(call(admin(put(PROVIDERS + "/openai").content("{\"enabled\":false}")), 409).get("code").asText())
        .isEqualTo(LOCKED);
    assertThat(call(admin(put(BYOK_MODELS).content(ADMIN_BYOK)), 409).get("code").asText()).isEqualTo(LOCKED);
    assertThat(call(admin(post(BYOK_CATALOG).content(CODEX_MODEL)), 409).get("code").asText()).isEqualTo(LOCKED);
    assertThat(call(admin(delete(BYOK_CATALOG + "/" + UUID.randomUUID())), 409).get("code").asText())
        .isEqualTo(LOCKED);
  }

  @Test
  void afterTheCodeAgentComesBackTheSwitchStaysOffUntilTheAdminEnablesIt() throws Exception {
    enableStudentKeys();
    FunctionModeSeed.set(jdbc, TestOrganization.ID, ModelFunction.CODE_AGENT, FunctionMode.OFF);
    assertThat(call(admin(get(SETTINGS)), 200).get("locked").asBoolean()).isTrue();

    jdbc.update("delete from llm.function_availability_policy where organization_id = ? and function = 'code_agent'",
        TestOrganization.ID);
    JsonNode back = call(admin(get(SETTINGS)), 200);

    assertThat(back.get("enabled").asBoolean()).isFalse();
    assertThat(back.get("locked").asBoolean()).isFalse();
    assertThat(back.get("disabled_reason").asText()).isEqualTo("CODE_AGENT_OFF");

    JsonNode enabled = call(admin(put(SETTINGS).content("{\"enabled\":true}")), 200);

    assertThat(enabled.get("enabled").asBoolean()).isTrue();
    assertThat(enabled.get("disabled_reason").isNull()).isTrue();
  }

  @Test
  void aDisabledProviderIsNotOfferedToStudents() throws Exception {
    enableStudentKeys();

    JsonNode provider = call(admin(put(PROVIDERS + "/openai").content("{\"enabled\":false}")), 200);

    assertThat(provider.get("provider").asText()).isEqualTo("openai");
    assertThat(provider.get("enabled").asBoolean()).isFalse();
    assertThat(provider.get("models_total").asInt()).isPositive();
    assertThat(provider.get("models_enabled").asInt()).isPositive();
    JsonNode listed = findProvider(call(admin(get(PROVIDERS)), 200), "openai");
    assertThat(listed).isNotNull();
    assertThat(listed.get("enabled").asBoolean()).isFalse();

    JsonNode turn = practice("turn-no-provider");

    assertThat(turn.get("credential_scope").asText()).isEqualTo("SYSTEM");
    assertThat(calls(STUDENT_SECRET)).isEmpty();
  }

  @Test
  void theCodexProviderWithoutModelsAppearsWhenTheServerRuleAdmitsIt() throws Exception {
    JsonNode codex = findProvider(call(admin(get(PROVIDERS)), 200), "chatgpt-codex");

    assertThat(codex).isNotNull();
    assertThat(codex.get("provider_label").asText()).isEqualTo("ChatGPT (Codex)");
    assertThat(codex.get("enabled").asBoolean()).isTrue();
    assertThat(codex.get("models_total").asInt()).isZero();
    assertThat(codex.get("models_enabled").asInt()).isZero();
  }

  @Test
  void theCoursePolicyWithTheOrganizationOffOffersNothing() throws Exception {
    JsonNode policy = call(professor(get(policyUri())), 200);

    assertThat(policy.get("organization_enabled").asBoolean()).isFalse();
    assertThat(policy.get("organization_locked_reason").isNull()).isTrue();
    assertThat(policy.get("admitted_providers")).isEmpty();
    assertThat(policy.get("available_models")).isEmpty();
    for (JsonNode level : policy.get("effective")) {
      assertThat(level.get("byok_applicable").asBoolean()).isFalse();
    }
  }

  @Test
  void theStudentOverviewReportsWhetherTheOrganizationAllowsStudentKeys() throws Exception {
    assertThat(myKey().get("student_keys_enabled").asBoolean()).isFalse();

    enableStudentKeys();

    assertThat(myKey().get("student_keys_enabled").asBoolean()).isTrue();
  }

  @Test
  void theStudentCoursesShowSystemOnlyWhenTheOrganizationIsOff() throws Exception {
    when(memberships.membership(any(), eq(student), any())).thenReturn(new Membership("STUDENT", "ACTIVE"));

    JsonNode view = call(GatewayHeaders.humanAs(student, "STUDENT").apply(get(MY_COURSES))
        .param("course_ids", course.toString())
        .header("X-Organization-Id", TestOrganization.ID.toString()).contentType(MediaType.APPLICATION_JSON), 200);

    JsonNode item = view.get("courses").get(0);
    assertThat(item.get("practice_mode").asText()).isEqualTo("SYSTEM_ONLY");
    assertThat(item.get("configured_practice_mode").asText()).isEqualTo("STUDENT_THEN_SYSTEM");
    assertThat(item.get("byok_available").asBoolean()).isFalse();
    assertThat(item.get("admitted_providers")).isEmpty();
  }

  private JsonNode myKey() throws Exception {
    return call(GatewayHeaders.humanAs(student, "STUDENT").apply(get(MY_KEY))
        .header("X-Organization-Id", TestOrganization.ID.toString()), 200);
  }
}
