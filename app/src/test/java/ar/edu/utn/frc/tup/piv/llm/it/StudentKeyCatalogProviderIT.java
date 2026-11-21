package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.AiProviderAdapter;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.support.GatewayHeaders;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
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
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** De punta a punta, sin credencial de la organización: el ADMIN crea un proveedor "otro" y un modelo con la
 * retención aceptada, el profesor lo fija en el curso, el alumno guarda su key de ese proveedor y un turno del
 * Agente de código sale con su key contra la URL del catálogo. La URL es https (la base lo exige) y un adaptador
 * solo de test la atiende con un proveedor simulado compatible con OpenAI. */
@Import(StudentKeyCatalogProviderIT.CatalogUrlServedByWireMock.class)
@TestPropertySource(properties = {"llm.student-keys.admitted-providers=openai",
    "llm.student-keys.allow-insecure-http=true"})
class StudentKeyCatalogProviderIT extends AbstractIntegrationIT {
  private static final String CATALOG_URL = "https://catalog-llm.example.org/v1";
  private static final String PROVIDER_ID = "catalog-llm-example-org";
  private static final String STUDENT_SECRET = "sk-catalog-RAWSECRET-0123456789abcdef";
  private static final String SOLUTION = "int total = values.stream().mapToInt(Integer::intValue).sum();";
  private static final WireMockServer PROVIDER = new WireMockServer(
      WireMockConfiguration.wireMockConfig().bindAddress("127.0.0.1").dynamicPort());
  /** Dirección del proveedor simulado que atiende la URL del catálogo. */
  static volatile String servedBy;

  private final UUID course = UUID.randomUUID();
  private final UUID student = UUID.randomUUID();
  private UUID deployment;
  private UUID provider;

  /** Reescribe la URL del catálogo hacia WireMock; las demás credenciales pasan sin tocarse. */
  @TestConfiguration
  static class CatalogUrlServedByWireMock {
    @Bean
    static BeanPostProcessor catalogUrlToWireMock() {
      return new BeanPostProcessor() {
        @Override
        public Object postProcessAfterInitialization(Object bean, String beanName) {
          if (!(bean instanceof AiProviderAdapter adapter) || !"openai-compatible".equals(adapter.descriptor().key())) {
            return bean;
          }
          return Proxy.newProxyInstance(AiProviderAdapter.class.getClassLoader(),
              new Class<?>[] {AiProviderAdapter.class}, (proxy, method, args) -> {
                Object[] served = args == null ? null : args.clone();
                for (int i = 0; served != null && i < served.length; i++) {
                  if (served[i] instanceof ProviderCredentialMaterial credential) {
                    served[i] = served(credential);
                  }
                }
                try {
                  return method.invoke(bean, served);
                } catch (InvocationTargetException failure) {
                  throw failure.getCause();
                }
              });
        }
      };
    }

    private static ProviderCredentialMaterial served(ProviderCredentialMaterial credential) {
      if (!CATALOG_URL.equals(credential.configuration("baseUrl"))) {
        return credential;
      }
      Map<String, String> configuration = new HashMap<>(credential.configuration());
      configuration.put("baseUrl", servedBy + "/v1");
      return new ProviderCredentialMaterial(credential.providerKey(), configuration, credential.secrets());
    }
  }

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
    jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)"
        + " on conflict (course_id) do nothing", course, TestOrganization.ID);
    ByokCatalogSeed.enableStudentKeys(jdbc, TestOrganization.ID);
    PROVIDER.stubFor(WireMock.get(WireMock.urlEqualTo("/v1/models")).willReturn(WireMock.aResponse()
        .withHeader("Content-Type", "application/json").withBody("{\"data\":[{\"id\":\"catalog-model\"}]}")));
    PROVIDER.stubFor(WireMock.post(WireMock.urlEqualTo("/v1/chat/completions"))
        .withHeader("Authorization", WireMock.equalTo("Bearer " + STUDENT_SECRET))
        .willReturn(WireMock.aResponse().withHeader("Content-Type", "application/json").withBody(json.writeValueAsString(
            Map.of("choices", List.of(Map.of("message", Map.of("role", "assistant", "content", "Probá con un acumulador."),
                "finish_reason", "stop")), "usage", Map.of("prompt_tokens", 100, "completion_tokens", 20))))));
  }

  @AfterEach
  void cleanUp() {
    jdbc.update("delete from llm.assistant_turn_credential where student_id = ?", student);
    jdbc.update("delete from llm.assistant_usage_daily where learner_id = ?", student);
    jdbc.update("delete from llm.course_student_key_model where course_cohort_id = ?", course);
    jdbc.update("delete from llm.course_student_key_policy where course_cohort_id = ?", course);
    purgeCallLog("user_id = ?", student);
    jdbc.update("delete from llm.student_assistant_key where student_id = ?", student);
    jdbc.update("delete from llm.provider_credentials where owner_user_id = ?", student);
    if (deployment != null) {
      jdbc.update("delete from llm.byok_enabled_model where deployment_id = ?", deployment);
      jdbc.update("delete from llm.model_deployments where id = ?", deployment);
    }
    jdbc.update("delete from llm.byok_provider where organization_id = ? and provider = ?", TestOrganization.ID,
        PROVIDER_ID);
    jdbc.update("delete from llm.course_organizations where course_id = ?", course);
  }

  private JsonNode call(MockHttpServletRequestBuilder request, int status) throws Exception {
    var response = mvc.perform(request).andReturn().getResponse();
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
    assertThat(response.getContentAsString()).doesNotContain(STUDENT_SECRET);
    return response.getContentAsString().isEmpty() ? json.nullNode() : json.readTree(response.getContentAsString());
  }

  private static MockHttpServletRequestBuilder adminCall(MockHttpServletRequestBuilder request) {
    return GatewayHeaders.humanAs(GatewayHeaders.ADMIN, "ADMIN").apply(request)
        .header("X-Organization-Id", TestOrganization.ID.toString()).contentType(MediaType.APPLICATION_JSON);
  }

  private MockHttpServletRequestBuilder asStudent(MockHttpServletRequestBuilder request) {
    return GatewayHeaders.humanAs(student, "STUDENT").apply(request)
        .header("X-Organization-Id", TestOrganization.ID.toString()).contentType(MediaType.APPLICATION_JSON);
  }

  private MockHttpServletRequestBuilder step() throws Exception {
    Map<String, Object> context = new java.util.LinkedHashMap<>();
    context.put("attempt_id", UUID.randomUUID());
    context.put("student_id", student);
    context.put("course_id", course);
    context.put("attempt_mode", "PRACTICE");
    context.put("language", "java");
    context.put("turn_id", "turn-1");
    context.put("student_key_mode", "STUDENT_ONLY");
    String body = json.writeValueAsString(Map.of("assistance", "AGENT", "expected_solution", SOLUTION,
        "messages", List.of(Map.of("role", "user", "content", "¿Cómo sumo una lista?")), "tools", List.of(),
        "attempt_context", context));
    return post("/api/llm/assistant/steps").header("X-Principal-Type", "service")
        .header("X-Service-Id", "practical-challenge-service").header("X-Service-Scopes", "MS,llm.assistant.step")
        .header("Idempotency-Key", UUID.randomUUID().toString())
        .header("X-Organization-Id", TestOrganization.ID.toString()).contentType(MediaType.APPLICATION_JSON)
        .content(body);
  }

  @Test
  void aTurnOfTheCodeAgentLeavesWithTheStudentKeyAgainstTheCatalogUrlWithoutAnyOrganizationCredential()
      throws Exception {
    JsonNode created = call(adminCall(post("/api/llm/admin/byok-providers")
        .content("{\"label\":\"Catálogo\",\"base_url\":\"" + CATALOG_URL + "\"}")), 201);
    provider = UUID.fromString(created.get("id").asText());
    JsonNode model = call(adminCall(post("/api/llm/admin/byok-models/catalog").content("{\"provider\":\""
        + PROVIDER_ID + "\",\"model_id\":\"catalog-model\",\"accept_retention\":true}")), 201);
    deployment = UUID.fromString(model.get("deployment_id").asText());
    // El profesor lo fija en el curso (la política del curso tiene su propio IT).
    jdbc.update("insert into llm.course_student_key_policy(organization_id,course_cohort_id,practice_mode,"
        + "assessment_mode,updated_by,updated_at) values (?,?,'STUDENT_ONLY','SYSTEM_ONLY',?,now())",
        TestOrganization.ID, course, TEACHER);
    jdbc.update("insert into llm.course_student_key_model(organization_id,course_cohort_id,provider,function,"
        + "model_id,deployment_id,position) values (?,?,?,'code_agent','catalog-model',?,0)",
        TestOrganization.ID, course, PROVIDER_ID, deployment);

    JsonNode offered = call(asStudent(get("/api/llm/me/assistant-key")), 200);
    assertThat(offered.get("admitted_providers")).extracting(item -> item.get("provider").asText()).contains(PROVIDER_ID);
    call(asStudent(put("/api/llm/me/assistant-key/" + PROVIDER_ID).content("{\"api_key\":\"" + STUDENT_SECRET
        + "\",\"consent_version\":\"byok-v1\",\"consent_accepted\":true}")), 200);

    JsonNode answer = call(step(), 200);

    assertThat(answer.get("credential_scope").asText()).isEqualTo("STUDENT");
    assertThat(answer.get("model").asText()).isEqualTo("catalog-model");
    assertThat(PROVIDER.findAll(WireMock.postRequestedFor(WireMock.urlEqualTo("/v1/chat/completions"))
        .withHeader("Authorization", WireMock.equalTo("Bearer " + STUDENT_SECRET)))).hasSize(1);
    assertThat(jdbc.queryForObject("select count(*) from llm.provider_credentials where scope::text <> 'STUDENT'"
        + " and public_configuration->>'baseUrl' = ?", Integer.class, CATALOG_URL)).isZero();
    assertThat(jdbc.queryForObject("select count(*) from llm.model_deployments where id = ? and credential_id is null"
        + " and byok_provider_id = ?", Integer.class, deployment, provider)).isEqualTo(1);
  }
}
