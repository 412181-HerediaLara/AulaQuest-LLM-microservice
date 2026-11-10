package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.DecisionQuestion;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Pruebas de integracion de key personal del docente con Jev (AC-6 y AC-6b).
 */
class JevPersonalKeyIT extends AbstractIntegrationIT {

  private static final String JEV_MODEL = "typesafe/jev-1.13";
  private static final String CHAT_MODEL = "openai/gpt-oss-20b";
  private static final String ME_CREDENTIALS = "/api/llm/me/provider-credentials";
  private static final UUID ADMIN_ID = UUID.randomUUID();

  @Autowired
  private ModelInvocationService models;

  private HttpServer stubServer;
  private String stubBaseUrl;
  private final AtomicInteger decisionsCalls = new AtomicInteger();
  private final AtomicInteger chatCalls = new AtomicInteger();
  private final AtomicReference<String> lastDecisionsMethod = new AtomicReference<>();
  private final AtomicReference<String> lastDecisionsAuthHeader = new AtomicReference<>();
  private volatile int decisionsStatusCode = 200;
  private UUID previousGlobalModeratorDeployment;
  private boolean hadPreviousGlobalModerator;

  @BeforeEach
  void startStubServer() throws IOException {
    decisionsCalls.set(0);
    chatCalls.set(0);
    decisionsStatusCode = 200;
    lastDecisionsMethod.set(null);
    lastDecisionsAuthHeader.set(null);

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

    stubServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    String modelsResponse = "{\"data\":[{\"id\":\"" + JEV_MODEL + "\"},{\"id\":\"" + CHAT_MODEL + "\"}]}";

    stubServer.createContext("/api/v1/models", exchange -> replyJson(exchange, 200, modelsResponse));
    stubServer.createContext("/v1/models", exchange -> replyJson(exchange, 200, modelsResponse));

    stubServer.createContext("/api/alpha/decisions", exchange -> handleDecisions(exchange));
    stubServer.createContext("/alpha/decisions", exchange -> handleDecisions(exchange));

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
    if (hadPreviousGlobalModerator && previousGlobalModeratorDeployment != null) {
      jdbc.update(
          "insert into llm.function_model_config (organization_id, function, model_deployment_id, enabled, updated_at) "
              + "values ('a0000000-0000-4000-8000-000000000001'::uuid, 'moderator', ?, true, now()) on conflict (organization_id, function) do update set "
              + "model_deployment_id = excluded.model_deployment_id, enabled = true, updated_at = now()",
          previousGlobalModeratorDeployment);
    } else {
      jdbc.update("delete from llm.function_model_config where function = 'moderator'");
    }
  }

  private void handleDecisions(HttpExchange exchange) throws IOException {
    decisionsCalls.incrementAndGet();
    lastDecisionsMethod.set(exchange.getRequestMethod());
    lastDecisionsAuthHeader.set(exchange.getRequestHeaders().getFirst("Authorization"));
    if (decisionsStatusCode != 200) {
      replyJson(exchange, decisionsStatusCode, "{\"error\":{\"message\":\"Provider synthetic error\"}}");
      return;
    }
    String body = "{\"answers\":{\"probe\":{\"choice\":\"yes\",\"confidence\":1.0},"
        + "\"intent\":{\"choice\":\"legitimate\",\"confidence\":1.0}},"
        + "\"usage\":{\"input_tokens\":10,\"output_tokens\":1}}";
    replyJson(exchange, 200, body);
  }

  private static void replyJson(HttpExchange exchange, int statusCode, String body) throws IOException {
    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
    exchange.getResponseHeaders().add("Content-Type", "application/json");
    exchange.sendResponseHeaders(statusCode, bytes.length);
    exchange.getResponseBody().write(bytes);
    exchange.close();
  }

  private static MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder request) {
    USUARIOS_ADMIN.add(ADMIN_ID.toString());
    return request.header("X-Principal-Type", "user")
        .header("X-User-Id", ADMIN_ID.toString())
        .header("X-User-Roles", "ADMIN")
        .header("Idempotency-Key", UUID.randomUUID().toString())
        .contentType(MediaType.APPLICATION_JSON);
  }

  private static MockHttpServletRequestBuilder teacherMe(MockHttpServletRequestBuilder request, UUID teacherId) {
    return request.header("X-Principal-Type", "user")
        .header("X-User-Id", teacherId.toString())
        .header("X-User-Roles", "PROFESSOR")
        .contentType(MediaType.APPLICATION_JSON);
  }

  private static MockHttpServletRequestBuilder teacherCourse(
      MockHttpServletRequestBuilder request, UUID teacherId, UUID courseId) {
    CURSOS_DEL_DOCENTE.add(courseId);
    CURSOS_CON_PROFESSOR.add(courseId);
    return request.header("X-Principal-Type", "user")
        .header("X-User-Id", teacherId.toString())
        .header("X-User-Roles", "PROFESSOR")
        .header("X-Teacher-Course-Ids", courseId.toString())
        .contentType(MediaType.APPLICATION_JSON);
  }

  private String createTeacherCredential(UUID teacherId) throws Exception {
    String payload = "{\"provider_key\":\"openai-compatible\",\"display_name\":\"Mi OpenRouter "
        + UUID.randomUUID() + "\",\"configuration\":{\"baseUrl\":\"" + stubBaseUrl
        + "\"},\"secrets\":{\"apiKey\":\"sk-teacher-secret\"}}";
    String response = mvc.perform(teacherMe(post(ME_CREDENTIALS).content(payload), teacherId))
        .andExpect(status().isOk())
        .andReturn().getResponse().getContentAsString();
    return json.readTree(response).get("id").asText();
  }

  private String registerTeacherModel(UUID teacherId, String credentialId, String modelId) throws Exception {
    String response = mvc.perform(teacherMe(
            post(ME_CREDENTIALS + "/" + credentialId + "/models").content("{\"model_id\":\"" + modelId + "\"}"),
            teacherId))
        .andExpect(status().isOk())
        .andReturn().getResponse().getContentAsString();
    return json.readTree(response).get("id").asText();
  }

  @Test
  @DisplayName("AC-6: Key personal admite Jev en moderator, lo usa el clasificador y 7 usos restantes responden 422")
  void ac06_personalKeyAllowsJevInModeratorAndUsesTeacherKey() throws Exception {
    // 0. Asignacion global previa de MODERATOR (la funcion requiere modelo global habilitado)
    mvc.perform(admin(put("/api/llm/model-assignments/moderator")
            .content("{\"model_deployment_id\":\"" + fakeDeployment("tutor") + "\"}")))
        .andExpect(status().isOk());

    UUID teacherId = UUID.randomUUID();
    UUID courseId = UUID.randomUUID();
    String credentialId = createTeacherCredential(teacherId);

    // 1. Descubrimiento en /me: Jev aparece con kind decision y recommended_for vacio
    mvc.perform(teacherMe(post(ME_CREDENTIALS + "/" + credentialId + "/connection-test"), teacherId))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.models[?(@.model_id == '" + JEV_MODEL + "')].kind").value("decision"))
        .andExpect(jsonPath("$.models[?(@.model_id == '" + JEV_MODEL + "')].recommended_for").doesNotExist());

    // 2. Registro con key personal en /me
    String jevDeploymentId = registerTeacherModel(teacherId, credentialId, JEV_MODEL);

    // 3. Activacion en el curso para moderator permitida (200)
    String keysPath = "/api/llm/courses/" + courseId + "/personal-keys";
    mvc.perform(teacherCourse(put(keysPath + "/moderator")
            .content("{\"model_deployment_id\":\"" + jevDeploymentId + "\",\"accept_terms_version\":\"v2\"}"), teacherId, courseId))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.function").value("moderator"))
        .andExpect(jsonPath("$.mine").value(true))
        .andExpect(jsonPath("$.status").value("ACTIVE"));

    // 4. El clasificador del curso usa Jev con la key del docente
    int beforeDecisions = decisionsCalls.get();
    var question = new DecisionQuestion(
        "intent",
        "Clasifica la intencion",
        Map.of("legitimate", "consulta legitima", "off_topic", "fuera de tema"),
        "Hola, como hago un bucle?");

    var result = AiCallScope.with(
        new AiCallAttribution(AiCallDomain.TUTOR, courseId, UUID.randomUUID()),
        () -> models.invokeDecision(ModelFunction.MODERATOR, "system prompt", "user prompt",
            Duration.ofSeconds(5), question));

    assertThat(result.model()).isEqualTo(JEV_MODEL);
    assertThat(decisionsCalls.get()).isGreaterThan(beforeDecisions);
    assertThat(lastDecisionsMethod.get()).isEqualToIgnoringCase("POST");
    assertThat(lastDecisionsAuthHeader.get()).isEqualTo("Bearer sk-teacher-secret");
  }

  @ParameterizedTest
  @ValueSource(strings = {
      "generator", "tutor", "authoring", "practical_grader",
      "open_answer_grader", "agent", "evaluator"
  })
  @DisplayName("AC-6: Activacion de Jev en los 7 usos restantes es rechazada con 422 LLM_DEPLOYMENT_KIND_MISMATCH")
  void ac06_rejectJevInOtherPersonalKeyUses(String use) throws Exception {
    UUID teacherId = UUID.randomUUID();
    UUID courseId = UUID.randomUUID();
    String credentialId = createTeacherCredential(teacherId);
    String jevDeploymentId = registerTeacherModel(teacherId, credentialId, JEV_MODEL);

    String keysPath = "/api/llm/courses/" + courseId + "/personal-keys";
    mvc.perform(teacherCourse(put(keysPath + "/" + use)
            .content("{\"model_deployment_id\":\"" + jevDeploymentId + "\",\"accept_terms_version\":\"v2\"}"), teacherId, courseId))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.code").value("LLM_DEPLOYMENT_KIND_MISMATCH"))
        .andExpect(jsonPath("$.detail").value("La key personal solo admite Jev en el clasificador del tutor"));
  }

  @Test
  @DisplayName("AC-6b: Probe con Jev manda una decision a /alpha/decisions y 200 mantiene la key activa")
  void ac06b_probeWithJevSendsDecisionRequestAndSuccessKeepsActive() throws Exception {
    UUID teacherId = UUID.randomUUID();
    UUID courseId = UUID.randomUUID();
    String credentialId = createTeacherCredential(teacherId);
    String jevDeploymentId = registerTeacherModel(teacherId, credentialId, JEV_MODEL);

    String keysPath = "/api/llm/courses/" + courseId + "/personal-keys";
    mvc.perform(teacherCourse(put(keysPath + "/moderator")
            .content("{\"model_deployment_id\":\"" + jevDeploymentId + "\",\"accept_terms_version\":\"v2\"}"), teacherId, courseId))
        .andExpect(status().isOk());

    decisionsCalls.set(0);
    chatCalls.set(0);

    // Ejecuta probe
    mvc.perform(teacherCourse(post(keysPath + "/moderator/probe"), teacherId, courseId))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.function").value("moderator"))
        .andExpect(jsonPath("$.status").value("ACTIVE"));

    // Verifica que se envio a /alpha/decisions y NUNCA a /chat/completions
    assertThat(decisionsCalls.get()).as("Peticiones a /alpha/decisions").isEqualTo(1);
    assertThat(chatCalls.get()).as("Peticiones a /chat/completions").isZero();
  }

  @Test
  @DisplayName("AC-6b: Probe con Jev cuando falla el proveedor preserva el estado de la key")
  void ac06b_probeWithJevWhenProviderFailsPreservesKeyStatus() throws Exception {
    UUID teacherId = UUID.randomUUID();
    UUID courseId = UUID.randomUUID();
    String credentialId = createTeacherCredential(teacherId);
    String jevDeploymentId = registerTeacherModel(teacherId, credentialId, JEV_MODEL);

    String keysPath = "/api/llm/courses/" + courseId + "/personal-keys";
    mvc.perform(teacherCourse(put(keysPath + "/moderator")
            .content("{\"model_deployment_id\":\"" + jevDeploymentId + "\",\"accept_terms_version\":\"v2\"}"), teacherId, courseId))
        .andExpect(status().isOk());

    // Simulamos fallo del proveedor (HTTP 500)
    decisionsStatusCode = 500;

    mvc.perform(teacherCourse(post(keysPath + "/moderator/probe"), teacherId, courseId))
        .andExpect(status().is5xxServerError());

    // La activacion sigue existiendo en el curso
    mvc.perform(teacherCourse(get(keysPath), teacherId, courseId))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[?(@.function == 'moderator')].mine").value(true));
  }
}
