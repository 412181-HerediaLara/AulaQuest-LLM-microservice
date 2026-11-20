package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudget;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Caracterización T1.5: un intento congelado en STUDENT_ONLY, sin key del alumno, en un curso que no
 * ofrece el modo vivo (política SYSTEM_ONLY, interruptor de la organización apagado o sin fila de
 * política), se atiende con la key del sistema. Usa solo lo que ya existe en {@code 9559096d3}: debe
 * pasar igual antes y después del cambio del modo en vivo. */
@org.springframework.context.annotation.Import(StudentKeyAssistantIT.FixedStudentEndpointServedByWireMock.class)
@org.springframework.test.context.TestPropertySource(properties = {"llm.student-keys.admitted-providers=",
    "llm.student-keys.allow-insecure-http=true"})
class StudentKeyLiveModeCharacterizationIT extends AbstractIntegrationIT {
  private static final String STEPS = "/api/llm/assistant/steps";
  private static final String SYSTEM_SECRET = "sk-system-RAWSECRET-0011223344556677";
  private static final String CHAT = "/v1/chat/completions";
  private static final String ONLY = "STUDENT_ONLY";
  private static final WireMockServer PROVIDER = new WireMockServer(
      WireMockConfiguration.wireMockConfig().bindAddress("127.0.0.1").dynamicPort());

  @Autowired GatewayBudget budget;
  private final UUID course = UUID.randomUUID();
  private final UUID student = UUID.randomUUID();
  private final UUID attempt = UUID.randomUUID();
  private final UUID systemCredential = UUID.randomUUID();
  private final UUID systemDeployment = UUID.randomUUID();

  @BeforeAll
  static void startProvider() {
    PROVIDER.start();
    StudentKeyAssistantIT.servedBy = PROVIDER.baseUrl();
  }

  @AfterAll
  static void stopProvider() {
    PROVIDER.stop();
  }

  @BeforeEach
  void fixture() throws Exception {
    budget.restore(List.of());
    PROVIDER.resetAll();
    jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)"
        + " on conflict (course_id) do nothing", course, TestOrganization.ID);
    var system = crypto.encrypt("{\"apiKey\":\"" + SYSTEM_SECRET + "\"}");
    jdbc.update("insert into llm.provider_credentials(organization_id,id,provider_key,display_name,"
        + "public_configuration,encrypted_secrets,secret_nonce,secret_mask,created_by_user_id,state)"
        + " values (?,?,'openai-compatible',?,?::jsonb,?,?,'sk-s...6677',?,'ACTIVE')", TestOrganization.ID,
        systemCredential, "Sistema " + systemCredential,
        json.writeValueAsString(Map.of("baseUrl", PROVIDER.baseUrl() + "/v1")), system.value(), system.nonce(),
        TEACHER);
    jdbc.update("insert into llm.model_deployments(id,credential_id,provider_key,adapter_version,model_id,"
        + "model_version,capabilities,evaluator_state) values (?,?,'openai-compatible','1','sys-model','1',"
        + "'{}'::jsonb,'CANDIDATE')", systemDeployment, systemCredential);
    for (String function : List.of("tutor", "code_agent")) {
      jdbc.update("insert into llm.course_function_model_config(course_cohort_id,function,model_deployment_id)"
          + " values (?,?,?)", course, function, systemDeployment);
    }
    ByokCatalogSeed.enableStudentKeys(jdbc, TestOrganization.ID);
    String reply = json.writeValueAsString(Map.of("choices",
        List.of(Map.of("message", Map.of("role", "assistant", "content", "Pensá en recorrer la lista."),
            "finish_reason", "stop")),
        "usage", Map.of("prompt_tokens", 100, "completion_tokens", 20)));
    PROVIDER.stubFor(WireMock.post(WireMock.urlEqualTo(CHAT))
        .withHeader("Authorization", WireMock.equalTo("Bearer " + SYSTEM_SECRET))
        .willReturn(WireMock.aResponse().withStatus(200).withHeader("Content-Type", "application/json")
            .withBody(reply)));
  }

  @AfterEach
  void cleanUp() {
    jdbc.update("delete from llm.assistant_turn_credential where student_id = ?", student);
    jdbc.update("delete from llm.assistant_usage_daily where learner_id = ?", student);
    jdbc.update("delete from llm.course_student_key_policy where course_cohort_id = ?", course);
    purgeCallLog("user_id = ?", student);
    jdbc.update("delete from llm.course_function_model_config where course_cohort_id = ?", course);
    jdbc.update("delete from llm.model_deployments where id = ?", systemDeployment);
    jdbc.update("delete from llm.provider_credentials where id = ?", systemCredential);
    jdbc.update("delete from llm.course_organizations where course_id = ?", course);
    // El interruptor queda prendido, como lo deja el resto de los IT de keys de alumno.
    ByokCatalogSeed.enableStudentKeys(jdbc, TestOrganization.ID);
  }

  private void policy(String mode) {
    jdbc.update("insert into llm.course_student_key_policy(organization_id,course_cohort_id,practice_mode,"
        + "assessment_mode,updated_by,updated_at) values (?,?,?,'SYSTEM_ONLY',?,now())",
        TestOrganization.ID, course, mode, TEACHER);
  }

  private JsonNode askFrozenStudentOnly() throws Exception {
    Map<String, Object> context = new LinkedHashMap<>();
    context.put("attempt_id", attempt);
    context.put("student_id", student);
    context.put("course_id", course);
    context.put("attempt_mode", "PRACTICE");
    context.put("language", "java");
    context.put("turn_id", "turn-1");
    context.put("student_key_mode", ONLY);
    String body = json.writeValueAsString(Map.of("assistance", "ASSISTED",
        "messages", List.of(Map.of("role", "user", "content", "¿Cómo sumo una lista?")),
        "tools", List.of(), "attempt_context", context));
    MockHttpServletRequestBuilder request = post(STEPS).header("X-Principal-Type", "service")
        .header("X-Service-Id", "practical-challenge-service")
        .header("X-Service-Scopes", "MS,llm.assistant.step").header("Idempotency-Key", UUID.randomUUID().toString())
        .header("X-Organization-Id", TestOrganization.ID.toString()).contentType(MediaType.APPLICATION_JSON)
        .content(body);
    MockHttpServletResponse response = mvc.perform(request).andReturn().getResponse();
    String text = response.getContentAsString();
    assertThat(response.getStatus()).as(text).isEqualTo(200);
    assertThat(text).doesNotContain(SYSTEM_SECRET);
    return json.readTree(text);
  }

  // Un paso ASSISTED deja más de una fila de log (respuesta y clasificador), pero una sola llamada
  // HTTP al proveedor: todas las filas salen ORG y toda llamada lleva la key del sistema.
  private void assertServedBySystemKey() {
    List<String> reasons = jdbc.queryForList("select routing_reason from llm.ai_call_log where user_id = ?",
        String.class, student);
    assertThat(reasons).isNotEmpty().containsOnly("ORG");
    assertThat(PROVIDER.findAll(WireMock.postRequestedFor(WireMock.urlEqualTo(CHAT))
        .withHeader("Authorization", WireMock.equalTo("Bearer " + SYSTEM_SECRET)))).hasSize(1);
    assertThat(PROVIDER.findAll(WireMock.postRequestedFor(WireMock.urlEqualTo(CHAT))
        .withHeader("Authorization", WireMock.notMatching("Bearer " + SYSTEM_SECRET)))).isEmpty();
  }

  @Test
  void aSystemOnlyCourseServesAFrozenStudentOnlyAttemptWithTheSystemKey() throws Exception {
    policy("SYSTEM_ONLY");
    askFrozenStudentOnly();
    assertServedBySystemKey();
  }

  @Test
  void aSwitchedOffOrganizationServesAFrozenStudentOnlyAttemptWithTheSystemKey() throws Exception {
    policy("STUDENT_THEN_SYSTEM");
    jdbc.update("update llm.student_key_settings set enabled = false where organization_id = ?",
        TestOrganization.ID);
    askFrozenStudentOnly();
    assertServedBySystemKey();
  }

  @Test
  void aCourseWithoutPolicyServesAFrozenStudentOnlyAttemptWithTheSystemKey() throws Exception {
    askFrozenStudentOnly();
    assertServedBySystemKey();
  }
}
