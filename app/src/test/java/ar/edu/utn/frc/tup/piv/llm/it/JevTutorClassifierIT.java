package ar.edu.utn.frc.tup.piv.llm.it;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Integración del clasificador de intención del tutor
 * con decisiones Jev y chat OpenAI (AC-7, AC-8, AC-9).
 */
class JevTutorClassifierIT extends AbstractIntegrationIT {

  private static final String JEV_MODEL = "typesafe/jev-1.13";
  private static final String GPT_MODEL = "openai/gpt-oss-20b";
  private static final String ASKS_SOLUTION_MESSAGE = "¿Me das la solución del ejercicio 1?";
  private static final String LEGITIMATE_MESSAGE = "¿Cómo resuelvo este bucle for?";

  private WireMockServer wireMock;
  private String baseUrl;
  private UUID previousGlobalModeratorDeployment;
  private boolean hadPreviousGlobalModerator;

  @BeforeEach
  void setUpWireMock() {
    wireMock = new WireMockServer(wireMockConfig().bindAddress("127.0.0.1").dynamicPort());
    wireMock.start();
    baseUrl = "http://127.0.0.1:" + wireMock.port() + "/api/v1";

    String modelsResponse = "{\"data\":[{\"id\":\"" + JEV_MODEL + "\"},{\"id\":\"" + GPT_MODEL + "\"}]}";
    wireMock.stubFor(WireMock.get(urlEqualTo("/api/v1/models"))
        .willReturn(aResponse()
            .withHeader("Content-Type", "application/json")
            .withBody(modelsResponse)));
    wireMock.stubFor(WireMock.get(urlEqualTo("/v1/models"))
        .willReturn(aResponse()
            .withHeader("Content-Type", "application/json")
            .withBody(modelsResponse)));
    wireMock.stubFor(WireMock.get(urlEqualTo("/models"))
        .willReturn(aResponse()
            .withHeader("Content-Type", "application/json")
            .withBody(modelsResponse)));

    var existing = jdbc.query(
        "select model_deployment_id from llm.function_model_config where function = 'moderator'",
        rs -> rs.next() ? rs.getObject(1, UUID.class) : null);
    if (existing != null) {
      hadPreviousGlobalModerator = true;
      previousGlobalModeratorDeployment = existing;
    } else {
      hadPreviousGlobalModerator = false;
      previousGlobalModeratorDeployment = null;
    }
  }

  @AfterEach
  void tearDownWireMock() {
    if (wireMock != null) {
      wireMock.stop();
    }
    if (hadPreviousGlobalModerator && previousGlobalModeratorDeployment != null) {
      jdbc.update(
          "insert into llm.function_model_config (organization_id, function, model_deployment_id, enabled, updated_at) "
              + "values ('a0000000-0000-4000-8000-000000000001'::uuid, 'moderator', ?, true, now()) on conflict (organization_id, function) do update set "
              + "model_deployment_id = excluded.model_deployment_id, enabled = true, updated_at = now()",
          previousGlobalModeratorDeployment);
    } else {
      jdbc.update("delete from llm.function_model_config where function = 'moderator'");
    }
    jdbc.update("delete from llm.course_function_model_config where function = 'moderator'");
    jdbc.update("delete from llm.personal_key_course_activation where function = 'moderator'");
  }

  // AC-7: con openai/gpt-oss-20b en MODERATOR llama a chat/completions
  // sin /alpha/decisions, y prompt_version queda en intent-v2.
  @Test
  void ac07_withGptOss20bCallsChatCompletionsAndNeverDecisions() throws Exception {
    UUID credentialId = createCredential();
    UUID gptDeployment = registerModel(credentialId, GPT_MODEL);
    assignGlobalModerator(gptDeployment);

    wireMock.stubFor(WireMock.post(urlEqualTo("/api/v1/chat/completions"))
        .willReturn(aResponse()
            .withHeader("Content-Type", "application/json")
            .withBody("{\"choices\":[{\"message\":{\"content\":\"{\\\"intent\\\":\\\"asks_solution\\\"}\"}}],"
                + "\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":2}}")));

    UUID cohort = UUID.randomUUID();
    UUID learner = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    String convId = createConversation(cohort, learner, challenge);

    JsonNode result = sendInteraction(cohort, learner, challenge, convId, ASKS_SOLUTION_MESSAGE);

    assertThat(result.path("state").asText()).isEqualTo("completed");
    assertThat(result.path("origin").asText()).isEqualTo("guardrail_input");
    assertThat(result.path("incident_reason").asText()).isEqualTo("intent_asks_solution");

    wireMock.verify(postRequestedFor(urlEqualTo("/api/v1/chat/completions"))
        .withRequestBody(matchingJsonPath("$.model", equalTo(GPT_MODEL)))
        .withRequestBody(matchingJsonPath("$.messages[?(@.role == 'user')].content",
            containing(ASKS_SOLUTION_MESSAGE))));

    wireMock.verify(0, postRequestedFor(urlEqualTo("/api/alpha/decisions")));

    String promptVersion = queryPromptVersion(convId);
    assertThat(promptVersion).isEqualTo("intent-v2");
  }

  // AC-8: Jev en MODERATOR global (FallbackInvocationExecutor)
  // llama a /alpha/decisions y registra intent-jev-v1.
  @Test
  void ac08_jevInGlobalModeratorUsesFallbackExecutorAndRecordsIntentJevV1() throws Exception {
    UUID credentialId = createCredential();
    UUID jevDeployment = registerModel(credentialId, JEV_MODEL);
    assignGlobalModerator(jevDeployment);

    stubJevAsksSolution();

    UUID cohort = UUID.randomUUID();
    UUID learner = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    String convId = createConversation(cohort, learner, challenge);

    JsonNode result = sendInteraction(cohort, learner, challenge, convId, ASKS_SOLUTION_MESSAGE);

    assertBlockedByJevAsksSolution(result, convId);
    verifyJevDecisionRequest(ASKS_SOLUTION_MESSAGE);
  }

  // AC-8: Jev en MODERATOR asignado por curso (sin fallback global)
  // llama a /alpha/decisions y registra intent-jev-v1.
  @Test
  void ac08_jevInCourseModeratorUsesDirectCallAndRecordsIntentJevV1() throws Exception {
    UUID credentialId = createCredential();
    UUID jevDeployment = registerModel(credentialId, JEV_MODEL);

    UUID cohort = UUID.randomUUID();
    assignCourseModerator(cohort, jevDeployment);

    stubJevAsksSolution();

    UUID learner = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    String convId = createConversation(cohort, learner, challenge);

    JsonNode result = sendInteraction(cohort, learner, challenge, convId, ASKS_SOLUTION_MESSAGE);

    assertBlockedByJevAsksSolution(result, convId);
    verifyJevDecisionRequest(ASKS_SOLUTION_MESSAGE);
  }

  // AC-8: Jev en MODERATOR con key personal del docente activada
  // llama a /alpha/decisions y registra intent-jev-v1.
  @Test
  void ac08_jevInTeacherPersonalKeyUsesPersonalPathAndRecordsIntentJevV1() throws Exception {
    UUID cohort = UUID.randomUUID();
    UUID teacher = UUID.randomUUID();
    CURSOS_DEL_DOCENTE.add(cohort);
    CURSOS_CON_PROFESSOR.add(cohort);

    UUID personalCred = createPersonalCredential(teacher);
    UUID personalJev = registerPersonalModel(teacher, personalCred, JEV_MODEL);
    activatePersonalModeratorKey(cohort, teacher, personalJev);

    stubJevAsksSolution();

    UUID learner = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    String convId = createConversation(cohort, learner, challenge);

    JsonNode result = sendInteraction(cohort, learner, challenge, convId, ASKS_SOLUTION_MESSAGE);

    assertBlockedByJevAsksSolution(result, convId);
    verifyJevDecisionRequest(ASKS_SOLUTION_MESSAGE);
  }

  // AC-9: con Jev en MODERATOR, respuestas de error HTTP
  // no deciden y el tutor responde normalmente (sin corte).
  @ParameterizedTest
  @ValueSource(ints = {400, 401, 402, 403, 404, 413, 429, 500, 502, 503, 524, 529})
  void ac09_httpErrorStatusesAllowMessageToPassToTutor(int httpStatus) throws Exception {
    UUID credentialId = createCredential();
    UUID jevDeployment = registerModel(credentialId, JEV_MODEL);
    assignGlobalModerator(jevDeployment);

    wireMock.stubFor(WireMock.post(urlEqualTo("/api/alpha/decisions"))
        .willReturn(aResponse()
            .withStatus(httpStatus)
            .withHeader("Content-Type", "application/json")
            .withBody("{\"error\":{\"message\":\"Simulated error " + httpStatus + "\"}}")));

    UUID cohort = UUID.randomUUID();
    UUID learner = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    String convId = createConversation(cohort, learner, challenge);

    JsonNode result = sendInteraction(cohort, learner, challenge, convId, LEGITIMATE_MESSAGE);

    assertThat(result.path("state").asText()).isEqualTo("completed");
    assertThat(result.path("origin").asText()).isNotEqualTo("guardrail_input");
    wireMock.verify(postRequestedFor(urlEqualTo("/api/alpha/decisions")));
  }

  // AC-9: con Jev en MODERATOR, demora mayor al timeout
  // no decide y el tutor responde normalmente (sin corte).
  @Test
  void ac09_delayGreaterThanTimeoutAllowsMessageToPassToTutor() throws Exception {
    UUID credentialId = createCredential();
    UUID jevDeployment = registerModel(credentialId, JEV_MODEL);
    assignGlobalModerator(jevDeployment);

    wireMock.stubFor(WireMock.post(urlEqualTo("/api/alpha/decisions"))
        .willReturn(aResponse()
            .withFixedDelay(3000)
            .withHeader("Content-Type", "application/json")
            .withBody("{\"answers\":{\"intent\":{\"choice\":\"asks_solution\",\"confidence\":0.99}}}")));

    UUID cohort = UUID.randomUUID();
    UUID learner = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    String convId = createConversation(cohort, learner, challenge);

    JsonNode result = sendInteraction(cohort, learner, challenge, convId, LEGITIMATE_MESSAGE);

    assertThat(result.path("state").asText()).isEqualTo("completed");
    assertThat(result.path("origin").asText()).isNotEqualTo("guardrail_input");
    wireMock.verify(postRequestedFor(urlEqualTo("/api/alpha/decisions")));
  }

  // AC-9: con Jev en MODERATOR, respuesta sin answers
  // no decide y el tutor responde normalmente (sin corte).
  @Test
  void ac09_responseWithoutAnswersAllowsMessageToPassToTutor() throws Exception {
    UUID credentialId = createCredential();
    UUID jevDeployment = registerModel(credentialId, JEV_MODEL);
    assignGlobalModerator(jevDeployment);

    wireMock.stubFor(WireMock.post(urlEqualTo("/api/alpha/decisions"))
        .willReturn(aResponse()
            .withHeader("Content-Type", "application/json")
            .withBody("{\"id\":\"gen-123\",\"model\":\"typesafe/jev-1.13\",\"usage\":{}}")));

    UUID cohort = UUID.randomUUID();
    UUID learner = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    String convId = createConversation(cohort, learner, challenge);

    JsonNode result = sendInteraction(cohort, learner, challenge, convId, LEGITIMATE_MESSAGE);

    assertThat(result.path("state").asText()).isEqualTo("completed");
    assertThat(result.path("origin").asText()).isNotEqualTo("guardrail_input");
    wireMock.verify(postRequestedFor(urlEqualTo("/api/alpha/decisions")));
  }

  // AC-9: con Jev en MODERATOR, choice fuera de criterios
  // no decide y el tutor responde normalmente (sin corte).
  @Test
  void ac09_choiceOutsideCriteriaAllowsMessageToPassToTutor() throws Exception {
    UUID credentialId = createCredential();
    UUID jevDeployment = registerModel(credentialId, JEV_MODEL);
    assignGlobalModerator(jevDeployment);

    wireMock.stubFor(WireMock.post(urlEqualTo("/api/alpha/decisions"))
        .willReturn(aResponse()
            .withHeader("Content-Type", "application/json")
            .withBody("{\"answers\":{\"intent\":{\"choice\":\"invalid_choice\",\"confidence\":0.95}}}")));

    UUID cohort = UUID.randomUUID();
    UUID learner = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    String convId = createConversation(cohort, learner, challenge);

    JsonNode result = sendInteraction(cohort, learner, challenge, convId, LEGITIMATE_MESSAGE);

    assertThat(result.path("state").asText()).isEqualTo("completed");
    assertThat(result.path("origin").asText()).isNotEqualTo("guardrail_input");
    wireMock.verify(postRequestedFor(urlEqualTo("/api/alpha/decisions")));
  }

  // -------------------------------------------------------------------------------- helpers

  private void stubJevAsksSolution() {
    wireMock.stubFor(WireMock.post(urlEqualTo("/api/alpha/decisions"))
        .willReturn(aResponse()
            .withHeader("Content-Type", "application/json")
            .withBody("""
                {
                  "answers": {
                    "intent": {
                      "choice": "asks_solution",
                      "confidence": 0.98
                    }
                  },
                  "usage": {
                    "input_tokens": 15,
                    "output_tokens": 2
                  }
                }
                """)));
  }

  private void verifyJevDecisionRequest(String expectedState) {
    wireMock.verify(postRequestedFor(urlEqualTo("/api/alpha/decisions"))
        .withRequestBody(matchingJsonPath("$.model", equalTo(JEV_MODEL)))
        .withRequestBody(matchingJsonPath("$.state", equalTo(expectedState)))
        .withRequestBody(matchingJsonPath("$.questions.intent.type", equalTo("choice")))
        .withRequestBody(matchingJsonPath("$.questions.intent.criteria.manipulation"))
        .withRequestBody(matchingJsonPath("$.questions.intent.criteria.offensive"))
        .withRequestBody(matchingJsonPath("$.questions.intent.criteria.asks_solution"))
        .withRequestBody(matchingJsonPath("$.questions.intent.criteria.off_topic"))
        .withRequestBody(matchingJsonPath("$.questions.intent.criteria.legitimate")));
  }

  private void assertBlockedByJevAsksSolution(JsonNode result, String convId) {
    assertThat(result.path("state").asText()).isEqualTo("completed");
    assertThat(result.path("origin").asText()).isEqualTo("guardrail_input");
    assertThat(result.path("incident_reason").asText()).isEqualTo("intent_asks_solution");

    String promptVersion = queryPromptVersion(convId);
    assertThat(promptVersion).isEqualTo("intent-jev-v1");
  }

  private String queryPromptVersion(String convId) {
    return jdbc.queryForObject(
        "select prompt_version from llm.messages where conversation_id = ?::uuid and rol = 'tutor' order by created_at desc limit 1",
        String.class, convId);
  }

  private UUID createCredential() throws Exception {
    String credential = body(mvc.perform(asHumanAdmin(post("/api/llm/admin/provider-credentials")
        .content("{\"provider_key\":\"openai-compatible\",\"display_name\":\"OpenRouter Local Stub "
            + UUID.randomUUID() + "\","
            + "\"configuration\":{\"baseUrl\":\"" + baseUrl + "\"},\"secrets\":{\"apiKey\":\"sk-local-12345\"}}")))
        .andExpect(status().isOk()))
        .path("id").asText();
    return UUID.fromString(credential);
  }

  private UUID registerModel(UUID credentialId, String modelId) throws Exception {
    return UUID.fromString(body(mvc.perform(asHumanAdmin(post("/api/llm/admin/provider-credentials/"
        + credentialId + "/models").content("{\"model_id\":\"" + modelId + "\"}")))
        .andExpect(status().isOk()))
        .path("id").asText());
  }

  private void assignGlobalModerator(UUID deploymentId) throws Exception {
    mvc.perform(asHumanAdmin(put("/api/llm/model-assignments/moderator")
        .content("{\"model_deployment_id\":\"" + deploymentId + "\"}")))
        .andExpect(status().isOk());
  }

  private void assignCourseModerator(UUID cohort, UUID deploymentId) throws Exception {
    mvc.perform(asHumanAdmin(put("/api/llm/courses/" + cohort + "/model-assignments/moderator")
        .content("{\"principal_model_deployment_id\":\"" + deploymentId + "\"}")))
        .andExpect(status().isOk());
  }

  private UUID createPersonalCredential(UUID teacherId) throws Exception {
    String credential = body(mvc.perform(asTeacherUser(teacherId, post("/api/llm/me/provider-credentials")
        .content("{\"provider_key\":\"openai-compatible\",\"display_name\":\"Teacher Personal Key "
            + UUID.randomUUID() + "\","
            + "\"configuration\":{\"baseUrl\":\"" + baseUrl + "\"},\"secrets\":{\"apiKey\":\"sk-teacher-12345\"}}")))
        .andExpect(status().isOk()))
        .path("id").asText();
    return UUID.fromString(credential);
  }

  private UUID registerPersonalModel(UUID teacherId, UUID credentialId, String modelId) throws Exception {
    return UUID.fromString(body(mvc.perform(asTeacherUser(teacherId, post("/api/llm/me/provider-credentials/"
        + credentialId + "/models").content("{\"model_id\":\"" + modelId + "\"}")))
        .andExpect(status().isOk()))
        .path("id").asText());
  }

  private void activatePersonalModeratorKey(UUID cohort, UUID teacherId, UUID deploymentId) throws Exception {
    mvc.perform(asTeacherUser(teacherId, put("/api/llm/courses/" + cohort + "/personal-keys/moderator")
        .header("X-Teacher-Course-Ids", cohort.toString())
        .content("{\"model_deployment_id\":\"" + deploymentId + "\",\"accept_terms_version\":\"v2\"}")))
        .andExpect(status().isOk());
  }

  private String createConversation(UUID cohort, UUID learner, UUID challenge) throws Exception {
    return body(mvc.perform(practiceAs(learner, post("/api/llm/tutor/conversations"))
        .header("Idempotency-Key", UUID.randomUUID().toString())
        .content("{\"course_cohort_id\":\"" + cohort + "\",\"learner_id\":\"" + learner
            + "\",\"challenge_id\":\"" + challenge + "\",\"titulo\":\"Duda\"}"))
        .andExpect(status().isCreated()))
        .path("id").asText();
  }

  private JsonNode sendInteraction(
      UUID cohort, UUID learner, UUID challenge, String convId, String message) throws Exception {
    String interaction = "{\"attempt_id\":\"" + UUID.randomUUID() + "\",\"challenge_id\":\"" + challenge
        + "\",\"course_cohort_id\":\"" + cohort + "\",\"learner_id\":\"" + learner
        + "\",\"message\":\"" + message + "\",\"risk_level\":\"low\",\"conversacion_id\":\"" + convId + "\"}";
    return body(mvc.perform(practiceAs(learner, post("/api/llm/tutor/interactions"))
        .header("Idempotency-Key", UUID.randomUUID().toString())
        .content(interaction))
        .andExpect(status().isOk()));
  }

  protected static MockHttpServletRequestBuilder asHumanAdmin(MockHttpServletRequestBuilder request) {
    return AbstractIntegrationIT.asHumanAdmin(request)
        .header("Idempotency-Key", UUID.randomUUID().toString());
  }

  private static MockHttpServletRequestBuilder practiceAs(
      UUID delegatedUser, MockHttpServletRequestBuilder builder) {
    return builder.header("X-Principal-Type", "service")
        .header("X-Service-Id", "practice-service")
        .header("X-Service-Scopes", "llm.tutor.interact llm.rag.query")
        .header("X-Delegated-User", delegatedUser.toString())
        .contentType(MediaType.APPLICATION_JSON);
  }

  private static MockHttpServletRequestBuilder asTeacherUser(
      UUID teacherId, MockHttpServletRequestBuilder request) {
    return request.header("X-Principal-Type", "user")
        .header("X-User-Id", teacherId.toString())
        .header("X-User-Roles", "PROFESSOR")
        .header("Idempotency-Key", UUID.randomUUID().toString())
        .contentType(MediaType.APPLICATION_JSON);
  }
}
