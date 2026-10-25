package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

/**
 * Pruebas de integración de catálogo, registro y asignaciones de Jev (AC-1 a AC-5 y AC-6c).
 */
@Transactional
class JevCatalogAssignmentIT extends AbstractIntegrationIT {

  private static final String JEV_MODEL = "typesafe/jev-1.13";
  private static final String CHAT_MODEL = "openai/gpt-oss-20b";
  private static final String SAFEGUARD_MODEL = "openai/gpt-oss-safeguard-20b";
  private static final String ADMIN_BASE = "/api/llm/admin";
  private static final String SOCIAL_CANDIDATES = "/api/llm/model-assignments/social_moderation/candidates";
  private static final UUID ADMIN_ID = UUID.randomUUID();

  private HttpServer stubServer;
  private String stubBaseUrl;
  private final AtomicInteger decisionsCalls = new AtomicInteger();
  private final AtomicInteger chatCalls = new AtomicInteger();

  @BeforeEach
  void startStubServer() throws IOException {
    stubServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    String modelsResponse = "{\"data\":[{\"id\":\"" + JEV_MODEL + "\"},{\"id\":\"" + CHAT_MODEL + "\"}]}";

    stubServer.createContext("/api/v1/models", exchange -> replyJson(exchange, 200, modelsResponse));
    stubServer.createContext("/v1/models", exchange -> replyJson(exchange, 200, modelsResponse));

    stubServer.createContext("/api/alpha/decisions", exchange -> {
      decisionsCalls.incrementAndGet();
      replyJson(exchange, 200,
          "{\"answers\":{\"probe\":{\"choice\":\"yes\",\"confidence\":1.0}},"
              + "\"usage\":{\"input_tokens\":10,\"output_tokens\":1}}");
    });
    stubServer.createContext("/alpha/decisions", exchange -> {
      decisionsCalls.incrementAndGet();
      replyJson(exchange, 200,
          "{\"answers\":{\"probe\":{\"choice\":\"yes\",\"confidence\":1.0}},"
              + "\"usage\":{\"input_tokens\":10,\"output_tokens\":1}}");
    });

    stubServer.createContext("/api/v1/chat/completions", exchange -> {
      chatCalls.incrementAndGet();
      replyJson(exchange, 200,
          "{\"choices\":[{\"message\":{\"content\":\"hola\"}}],"
              + "\"usage\":{\"prompt_tokens\":3,\"completion_tokens\":4}}");
    });
    stubServer.createContext("/v1/chat/completions", exchange -> {
      chatCalls.incrementAndGet();
      replyJson(exchange, 200,
          "{\"choices\":[{\"message\":{\"content\":\"hola\"}}],"
              + "\"usage\":{\"prompt_tokens\":3,\"completion_tokens\":4}}");
    });

    stubServer.start();
    stubBaseUrl = "http://127.0.0.1:" + stubServer.getAddress().getPort() + "/api/v1";
  }

  @AfterEach
  void stopStubServer() {
    if (stubServer != null) {
      stubServer.stop(0);
    }
  }

  private static void replyJson(HttpExchange exchange, int statusCode, String body) throws IOException {
    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
    exchange.getResponseHeaders().add("Content-Type", "application/json");
    exchange.sendResponseHeaders(statusCode, bytes.length);
    exchange.getResponseBody().write(bytes);
    exchange.close();
  }

  private static MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder request) {
    return request.header("X-Principal-Type", "user")
        .header("X-User-Id", ADMIN_ID.toString())
        .header("X-User-Roles", "ADMIN")
        .header("Idempotency-Key", UUID.randomUUID().toString())
        .contentType(MediaType.APPLICATION_JSON);
  }

  private String createAdminCredential() throws Exception {
    String payload = "{\"provider_key\":\"openai-compatible\",\"display_name\":\"OpenRouter Local "
        + UUID.randomUUID() + "\",\"configuration\":{\"baseUrl\":\"" + stubBaseUrl
        + "\"},\"secrets\":{\"apiKey\":\"sk-test-key-123456\"}}";
    String response = mvc.perform(admin(post(ADMIN_BASE + "/provider-credentials").content(payload)))
        .andExpect(status().isOk())
        .andReturn().getResponse().getContentAsString();
    return json.readTree(response).get("id").asText();
  }

  private String createCourseCredential(UUID courseId) throws Exception {
    CURSOS_DEL_DOCENTE.add(courseId);
    CURSOS_CON_PROFESSOR.add(courseId);
    String payload = "{\"provider_key\":\"openai-compatible\",\"display_name\":\"OpenRouter Course "
        + UUID.randomUUID() + "\",\"configuration\":{\"baseUrl\":\"" + stubBaseUrl
        + "\"},\"secrets\":{\"apiKey\":\"sk-test-key-123456\"}}";
    String response = mvc.perform(admin(post("/api/llm/courses/" + courseId + "/provider-credentials").content(payload)))
        .andExpect(status().isOk())
        .andReturn().getResponse().getContentAsString();
    return json.readTree(response).get("id").asText();
  }

  private UUID createSafeguardDeployment() throws Exception {
    String credential = json.readTree(mvc.perform(admin(post(ADMIN_BASE + "/provider-credentials").content(
            "{\"provider_key\":\"fake\",\"display_name\":\"Safeguard Credential " + UUID.randomUUID()
                + "\",\"configuration\":{},\"secrets\":{\"apiKey\":\"gsk_abcdefghij1234a91F\"}}")))
        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get("id").asText();
    jdbc.update("update llm.provider_credentials set public_configuration=jsonb_build_object('baseUrl', ?)"
        + " where id=?", "https://api.groq.com/openai/v1", UUID.fromString(credential));
    String modelResp = mvc.perform(admin(post(
            ADMIN_BASE + "/provider-credentials/" + credential + "/models").content(
            "{\"model_id\":\"" + SAFEGUARD_MODEL + "\"}")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.kind").value("moderation"))
        .andReturn().getResponse().getContentAsString();
    return UUID.fromString(json.readTree(modelResp).get("id").asText());
  }

  @Test
  @DisplayName("AC-1: Descubrimiento y connection-test devuelven Jev con kind decision y recommended_for vacio")
  void ac01_discoverAndConnectionTestOfferJevAsDecisionWithEmptyRecommended() throws Exception {
    String credentialId = createAdminCredential();
    UUID courseId = UUID.randomUUID();
    String courseCredentialId = createCourseCredential(courseId);

    // 1. Admin discover-models
    mvc.perform(admin(post(ADMIN_BASE + "/provider-credentials/" + credentialId + "/discover-models")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[?(@.model_id == '" + JEV_MODEL + "')]").exists());

    // 2. Admin connection-test
    mvc.perform(admin(post(ADMIN_BASE + "/provider-credentials/" + credentialId + "/connection-test")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.models[?(@.model_id == '" + JEV_MODEL + "')].kind").value("decision"))
        .andExpect(jsonPath("$.models[?(@.model_id == '" + JEV_MODEL + "')].recommended_for").doesNotExist());

    // 3. Course connection-test
    mvc.perform(admin(post("/api/llm/courses/" + courseId + "/provider-credentials/"
            + courseCredentialId + "/connection-test")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.models[?(@.model_id == '" + JEV_MODEL + "')].kind").value("decision"))
        .andExpect(jsonPath("$.models[?(@.model_id == '" + JEV_MODEL + "')].recommended_for").doesNotExist());
  }

  @Test
  @DisplayName("AC-2: Registro de Jev como decision exitoso y rechazo de kinds incompatibles")
  void ac02_registerJevAsDecisionAndRejectIncompatibleKinds() throws Exception {
    String adminCredId = createAdminCredential();
    UUID courseId = UUID.randomUUID();
    String courseCredId = createCourseCredential(courseId);

    // 1. Registro exitoso en admin
    mvc.perform(admin(post(ADMIN_BASE + "/provider-credentials/" + adminCredId + "/models")
            .content("{\"model_id\":\"" + JEV_MODEL + "\"}")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.kind").value("decision"))
        .andExpect(jsonPath("$.model_id").value(JEV_MODEL));

    // 2. Registro exitoso en curso
    mvc.perform(admin(post("/api/llm/courses/" + courseId + "/provider-credentials/" + courseCredId + "/models")
            .content("{\"model_id\":\"" + JEV_MODEL + "\",\"kind\":\"decision\"}")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.kind").value("decision"))
        .andExpect(jsonPath("$.model_id").value(JEV_MODEL));

    // 3. Rechazo al pedir kind chat para Jev
    String otherAdminCredId = createAdminCredential();
    mvc.perform(admin(post(ADMIN_BASE + "/provider-credentials/" + otherAdminCredId + "/models")
            .content("{\"model_id\":\"" + JEV_MODEL + "\",\"kind\":\"chat\"}")))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
        .andExpect(jsonPath("$.detail").value(containsString("decisiones")));

    // 4. Rechazo al pedir kind moderation para Jev
    mvc.perform(admin(post(ADMIN_BASE + "/provider-credentials/" + otherAdminCredId + "/models")
            .content("{\"model_id\":\"" + JEV_MODEL + "\",\"kind\":\"moderation\"}")))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
        .andExpect(jsonPath("$.detail").value(containsString("decisiones")));

    // 5. Rechazo al pedir kind decision para un modelo que no es de decision
    mvc.perform(admin(post(ADMIN_BASE + "/provider-credentials/" + otherAdminCredId + "/models")
            .content("{\"model_id\":\"" + CHAT_MODEL + "\",\"kind\":\"decision\"}")))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
        .andExpect(jsonPath("$.detail").value(containsString("decisiones")));
  }

  @Test
  @DisplayName("AC-3: Listado de modelos de curso y admin devuelve Jev con kind decision")
  void ac03_listRegisteredModelsReturnsJevAsDecisionKind() throws Exception {
    String adminCredId = createAdminCredential();
    UUID courseId = UUID.randomUUID();
    String courseCredId = createCourseCredential(courseId);

    mvc.perform(admin(post(ADMIN_BASE + "/provider-credentials/" + adminCredId + "/models")
            .content("{\"model_id\":\"" + JEV_MODEL + "\"}")))
        .andExpect(status().isOk());

    String courseModelResp = mvc.perform(admin(post("/api/llm/courses/" + courseId
            + "/provider-credentials/" + courseCredId + "/models")
            .content("{\"model_id\":\"" + JEV_MODEL + "\"}")))
        .andExpect(status().isOk())
        .andReturn().getResponse().getContentAsString();
    String courseDeploymentId = json.readTree(courseModelResp).get("id").asText();

    // Listado de deployments del curso
    mvc.perform(admin(get("/api/llm/courses/" + courseId + "/model-deployments")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[?(@.id == '" + courseDeploymentId + "')].kind").value("decision"));

    // Listado de credenciales del admin
    mvc.perform(admin(get(ADMIN_BASE + "/provider-credentials")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[?(@.id == '" + adminCredId + "')].models[?(@.model_id == '"
            + JEV_MODEL + "')].kind").value("decision"));
  }

  @Test
  @DisplayName("AC-4: Asignacion de Jev a moderator global, curso y social_moderation permitida")
  void ac04_assignJevToModeratorAndSocialModerationAllowed() throws Exception {
    String adminCredId = createAdminCredential();
    String jevGlobalResp = mvc.perform(admin(post(ADMIN_BASE + "/provider-credentials/" + adminCredId + "/models")
            .content("{\"model_id\":\"" + JEV_MODEL + "\"}")))
        .andExpect(status().isOk())
        .andReturn().getResponse().getContentAsString();
    UUID jevGlobalDeployment = UUID.fromString(json.readTree(jevGlobalResp).get("id").asText());

    UUID courseId = UUID.randomUUID();
    String courseCredId = createCourseCredential(courseId);
    String jevCourseResp = mvc.perform(admin(post("/api/llm/courses/" + courseId
            + "/provider-credentials/" + courseCredId + "/models")
            .content("{\"model_id\":\"" + JEV_MODEL + "\"}")))
        .andExpect(status().isOk())
        .andReturn().getResponse().getContentAsString();
    UUID jevCourseDeployment = UUID.fromString(json.readTree(jevCourseResp).get("id").asText());

    UUID safeguardDeployment = createSafeguardDeployment();

    // 1. Asignacion global MODERATOR
    mvc.perform(admin(put("/api/llm/model-assignments/moderator")
            .content("{\"model_deployment_id\":\"" + jevGlobalDeployment + "\"}")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.model_deployment_id").value(jevGlobalDeployment.toString()));

    // 2. Asignacion por curso MODERATOR
    mvc.perform(admin(put("/api/llm/courses/" + courseId + "/model-assignments/moderator")
            .content("{\"principal_model_deployment_id\":\"" + jevCourseDeployment + "\"}")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.principal_model_deployment_id").value(jevCourseDeployment.toString()))
        .andExpect(jsonPath("$.source").value("COURSE"));

    // 3. Social moderation: Jev principal, Safeguard respaldo
    mvc.perform(admin(put(SOCIAL_CANDIDATES).content("{\"principal_model_deployment_id\":\"" + jevGlobalDeployment
            + "\",\"backups\":[{\"model_deployment_id\":\"" + safeguardDeployment + "\",\"priority\":1}]}")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.function").value("SOCIAL_MODERATION"))
        .andExpect(jsonPath("$.principal_model_deployment_id").value(jevGlobalDeployment.toString()))
        .andExpect(jsonPath("$.backups[0].model_deployment_id").value(safeguardDeployment.toString()));

    // 4. Social moderation: Safeguard principal, Jev respaldo
    mvc.perform(admin(put(SOCIAL_CANDIDATES).content("{\"principal_model_deployment_id\":\"" + safeguardDeployment
            + "\",\"backups\":[{\"model_deployment_id\":\"" + jevGlobalDeployment + "\",\"priority\":1}]}")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.function").value("SOCIAL_MODERATION"))
        .andExpect(jsonPath("$.principal_model_deployment_id").value(safeguardDeployment.toString()))
        .andExpect(jsonPath("$.backups[0].model_deployment_id").value(jevGlobalDeployment.toString()));
  }

  @ParameterizedTest
  @ValueSource(strings = {
      "tutor", "evaluator", "generator", "authoring",
      "practical_grader", "open_answer_grader", "agent", "embedding"
  })
  @DisplayName("AC-5: Asignar Jev a otras funciones globales responde 422 LLM_DEPLOYMENT_KIND_MISMATCH")
  void ac05_assignJevToOtherGlobalFunctionsRejected(String function) throws Exception {
    String adminCredId = createAdminCredential();
    String jevResp = mvc.perform(admin(post(ADMIN_BASE + "/provider-credentials/" + adminCredId + "/models")
            .content("{\"model_id\":\"" + JEV_MODEL + "\"}")))
        .andExpect(status().isOk())
        .andReturn().getResponse().getContentAsString();
    UUID jevDeployment = UUID.fromString(json.readTree(jevResp).get("id").asText());

    mvc.perform(admin(put("/api/llm/model-assignments/" + function)
            .content("{\"model_deployment_id\":\"" + jevDeployment + "\"}")))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.code").value("LLM_DEPLOYMENT_KIND_MISMATCH"));
  }

  @ParameterizedTest
  @ValueSource(strings = {
      "tutor", "evaluator", "generator", "authoring",
      "practical_grader", "open_answer_grader", "agent", "embedding"
  })
  @DisplayName("AC-5: Asignar Jev a otras funciones de curso responde 422 LLM_DEPLOYMENT_KIND_MISMATCH")
  void ac05_assignJevToOtherCourseFunctionsRejected(String function) throws Exception {
    UUID courseId = UUID.randomUUID();
    String courseCredId = createCourseCredential(courseId);
    String jevResp = mvc.perform(admin(post("/api/llm/courses/" + courseId
            + "/provider-credentials/" + courseCredId + "/models")
            .content("{\"model_id\":\"" + JEV_MODEL + "\"}")))
        .andExpect(status().isOk())
        .andReturn().getResponse().getContentAsString();
    UUID jevDeployment = UUID.fromString(json.readTree(jevResp).get("id").asText());

    mvc.perform(admin(put("/api/llm/courses/" + courseId + "/model-assignments/" + function)
            .content("{\"principal_model_deployment_id\":\"" + jevDeployment + "\"}")))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.code").value("LLM_DEPLOYMENT_KIND_MISMATCH"));
  }

  @Test
  @DisplayName("AC-6c: test-model con Jev devuelve error ProblemDetail sin peticiones HTTP al proveedor")
  void ac06c_testModelWithJevReturnsProblemDetailWithoutCallingProvider() throws Exception {
    String adminCredId = createAdminCredential();

    mvc.perform(admin(post(ADMIN_BASE + "/provider-credentials/" + adminCredId + "/test-model")
            .content("{\"model_id\":\"" + JEV_MODEL + "\"}")))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.code").value("LLM_DEPLOYMENT_KIND_MISMATCH"))
        .andExpect(jsonPath("$.detail").value(
            "Jev es un modelo de decisiones y no responde chat: probalo con «Probar conexión» o asignándolo al clasificador"));

    assertThat(decisionsCalls.get()).as("Requests a /alpha/decisions").isZero();
    assertThat(chatCalls.get()).as("Requests a /chat/completions").isZero();
  }
}
