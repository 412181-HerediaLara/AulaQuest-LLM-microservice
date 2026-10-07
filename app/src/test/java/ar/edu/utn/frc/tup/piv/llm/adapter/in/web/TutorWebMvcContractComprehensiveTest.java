package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.tutor.ConversationResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.TutorGatewayAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.ConversationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.TutorInteractionService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.QuotaExceededException;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.QuotaRegistry;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayIdentityFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Conversation;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.ConversationOwnershipException;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Message;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * Suite exhaustiva de pruebas de integración WebMvc para los controladores del Tutor Inteligente.
 * <p>
 * Verifica el contrato HTTP REST de:
 * <ul>
 *   <li>{@link TutorInteractionController}: POST /api/llm/tutor/interactions</li>
 *   <li>{@link ConversationController}: GET/POST /api/llm/tutor/conversations y GET /{id}/messages</li>
 * </ul>
 * <p>
 * Cubre acuerdos de contrato clave (A0, A1, A3, A4, A5):
 * <ul>
 *   <li>Adopción estricta de snake_case en bodies y query params (A0).</li>
 *   <li>Rechazo de formato legacy camelCase con error de validación 400.</li>
 *   <li>Respuestas RFC 7807 (404 anti-enumeración, 429 con y sin Retry-After).</li>
 *   <li>Seguridad y resolución de identidad M2M por GatewayIdentityFilter.</li>
 * </ul>
 *
 * @author Lázaro Nieto Luchini
 */
@DisplayName("WebMvc Contract Exhaustivo — Tutor y Conversaciones (A0 - A5)")
class TutorWebMvcContractComprehensiveTest {

  private static final String INTERACTIONS_PATH = "/api/llm/tutor/interactions";
  private static final String CONVERSATIONS_PATH = "/api/llm/tutor/conversations";
  private static final String TRUSTED_SERVICE = "practical-challenge-service";
  private static final String REQUIRED_SCOPE = "llm.tutor.interact";

  private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
  private TutorInteractionService tutorInteractionService;
  private ConversationService conversationService;
  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    tutorInteractionService = mock(TutorInteractionService.class);
    conversationService = mock(ConversationService.class);

    TutorGatewayAuthorization authorization =
        new TutorGatewayAuthorization(TRUSTED_SERVICE, REQUIRED_SCOPE);

    TutorInteractionController interactionController =
        new TutorInteractionController(tutorInteractionService, authorization);
    ConversationController conversationController =
        new ConversationController(conversationService, authorization);

    mvc =
        MockMvcBuilders.standaloneSetup(interactionController, conversationController)
            .setControllerAdvice(new ApiExceptionHandler())
            .addPlaceholderValue("app.api.private-path", "/api/llm")
            .addFilters(new GatewayIdentityFilter())
            .build();
  }

  @AfterEach
  void tearDown() {
    SecurityContextHolder.clearContext();
  }

  // =========================================================================
  // SECCIÓN 1: POST /api/llm/tutor/interactions Y CONTRATO SNAKE_CASE (A0)
  // =========================================================================

  @Nested
  @DisplayName("POST /api/llm/tutor/interactions — Contrato snake_case y validaciones")
  class TutorInteractionEndpointTests {

    @Test
    @DisplayName("GIVEN payload snake_case válido WHEN POST /interactions THEN responde 200 OK")
    void givenValidSnakeCasePayload_whenPostInteractions_thenRespond200Ok() throws Exception {
      UUID learnerId = UUID.randomUUID();
      UUID attemptId = UUID.randomUUID();
      UUID challengeId = UUID.randomUUID();
      UUID cohortId = UUID.randomUUID();
      UUID convId = UUID.randomUUID();
      UUID idempotencyKey = UUID.randomUUID();

      when(tutorInteractionService.respond(any(), any(), any()))
          .thenReturn(new TutorInteractionService.Response("¿Qué retorna la función?", "completed", convId));

      java.util.Map<String, Object> payload = java.util.Map.of(
          "attempt_id", attemptId.toString(),
          "challenge_id", challengeId.toString(),
          "course_cohort_id", cohortId.toString(),
          "learner_id", learnerId.toString(),
          "message", "¿Por qué mi condición da false?",
          "risk_level", "medium",
          "expected_solution", "return true;",
          "conversacion_id", convId.toString()
      );

      mvc.perform(
              post(INTERACTIONS_PATH)
                  .header("X-Principal-Type", "service")
                  .header("X-Service-Id", TRUSTED_SERVICE)
                  .header("X-Service-Scopes", REQUIRED_SCOPE)
                  .header("Idempotency-Key", idempotencyKey.toString())
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(mapper.writeValueAsString(payload)))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.message").value("¿Qué retorna la función?"))
          .andExpect(jsonPath("$.state").value("completed"))
          .andExpect(jsonPath("$.conversacion_id").value(convId.toString()));

      org.mockito.ArgumentCaptor<TutorInteractionService.Request> requestCaptor = 
          org.mockito.ArgumentCaptor.forClass(TutorInteractionService.Request.class);
      verify(tutorInteractionService).respond(requestCaptor.capture(), eq(idempotencyKey), any());

      TutorInteractionService.Request captured = requestCaptor.getValue();
      assertThat(captured.content().message()).isEqualTo("¿Por qué mi condición da false?");
      assertThat(captured.safety().riskLevel()).isEqualTo("medium");
      assertThat(captured.safety().expectedSolution()).isEqualTo("return true;");
    }

    @Test
    @DisplayName("GIVEN payload en camelCase legacy WHEN POST /interactions THEN responde 400 Bad Request")
    void givenLegacyCamelCasePayload_whenPostInteractions_thenRejectWithBadRequest() throws Exception {
      UUID learnerId = UUID.randomUUID();
      java.util.Map<String, Object> legacyPayload = java.util.Map.of(
          "attemptId", UUID.randomUUID().toString(),
          "challengeId", UUID.randomUUID().toString(),
          "courseCohortId", UUID.randomUUID().toString(),
          "learnerId", learnerId.toString(),
          "message", "Consulta con campos viejos",
          "riskLevel", "medium"
      );

      mvc.perform(
              post(INTERACTIONS_PATH)
                  .header("X-Principal-Type", "service")
                  .header("X-Service-Id", TRUSTED_SERVICE)
                  .header("X-Service-Scopes", REQUIRED_SCOPE)
                  .header("Idempotency-Key", UUID.randomUUID().toString())
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(mapper.writeValueAsString(legacyPayload)))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("obligatorios")));
    }

    @Test
    @DisplayName("GIVEN risk_level inválido WHEN POST /interactions THEN responde 400 Bad Request")
    void givenInvalidRiskLevel_whenPostInteractions_thenRejectWithBadRequest() throws Exception {
      UUID learnerId = UUID.randomUUID();
      java.util.Map<String, Object> payload = java.util.Map.of(
          "attempt_id", UUID.randomUUID().toString(),
          "challenge_id", UUID.randomUUID().toString(),
          "course_cohort_id", UUID.randomUUID().toString(),
          "learner_id", learnerId.toString(),
          "message", "Hola tutor",
          "risk_level", "extreme"
      );

      mvc.perform(
              post(INTERACTIONS_PATH)
                  .header("X-Principal-Type", "service")
                  .header("X-Service-Id", TRUSTED_SERVICE)
                  .header("X-Service-Scopes", REQUIRED_SCOPE)
                  .header("Idempotency-Key", UUID.randomUUID().toString())
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(mapper.writeValueAsString(payload)))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.detail").value("riskLevel debe ser high, medium o low"));
    }

    @Test
    @DisplayName("GIVEN falta Idempotency-Key header WHEN POST /interactions THEN responde 400 Bad Request")
    void givenMissingIdempotencyKeyHeader_whenPostInteractions_thenRejectWithBadRequest() throws Exception {
      UUID learnerId = UUID.randomUUID();
      java.util.Map<String, Object> payload = java.util.Map.of(
          "attempt_id", UUID.randomUUID().toString(),
          "challenge_id", UUID.randomUUID().toString(),
          "course_cohort_id", UUID.randomUUID().toString(),
          "learner_id", learnerId.toString(),
          "message", "Hola",
          "risk_level", "low"
      );

      mvc.perform(
              post(INTERACTIONS_PATH)
                  .header("X-Principal-Type", "service")
                  .header("X-Service-Id", TRUSTED_SERVICE)
                  .header("X-Service-Scopes", REQUIRED_SCOPE)
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(mapper.writeValueAsString(payload)))
          .andExpect(status().isBadRequest())
          .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
          .andExpect(jsonPath("$.status").value(400))
          .andExpect(jsonPath("$.title").value("Bad Request"))
          .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("Idempotency-Key")));
    }

    @Test
    @DisplayName("GIVEN UUID malformado en body WHEN POST /interactions THEN responde 400 Bad Request")
    void givenMalformedUuidInBody_whenPostInteractions_thenRejectWithBadRequest() throws Exception {
      UUID learnerId = UUID.randomUUID();
      java.util.Map<String, Object> payload = java.util.Map.of(
          "attempt_id", "esto-no-es-un-uuid",
          "challenge_id", UUID.randomUUID().toString(),
          "course_cohort_id", UUID.randomUUID().toString(),
          "learner_id", learnerId.toString(),
          "message", "Hola",
          "risk_level", "low"
      );

      mvc.perform(
              post(INTERACTIONS_PATH)
                  .header("X-Principal-Type", "service")
                  .header("X-Service-Id", TRUSTED_SERVICE)
                  .header("X-Service-Scopes", REQUIRED_SCOPE)
                  .header("Idempotency-Key", UUID.randomUUID().toString())
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(mapper.writeValueAsString(payload)))
          .andExpect(status().isBadRequest())
          .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON));
    }
  }

  // =========================================================================
  // SECCIÓN 2: MANEJO DE CUOTAS Y RESPUESTAS HTTP 429 RFC 7807 (A3 / A4)
  // =========================================================================

  @Nested
  @DisplayName("HTTP 429 RFC 7807 — Respuestas de cuota por desafío y diaria")
  class QuotaHttpResponsesTests {

    /**
     * Valida el Caso 1 del acuerdo A4:
     * Cuando se supera el tope de 15 mensajes del desafío (retryAfter = 0),
     * la respuesta es 429 application/problem+json con título "Tope por desafío alcanzado",
     * y SIN cabecera Retry-After.
     */
    @Test
    @DisplayName("GIVEN tope por desafío alcanzado WHEN POST /interactions THEN 429 sin Retry-After")
    void givenChallengeLimitExceeded_whenPostInteractions_thenRespond429WithoutRetryAfter() throws Exception {
      UUID learnerId = UUID.randomUUID();
      when(tutorInteractionService.respond(any(), any(), any()))
          .thenThrow(new QuotaExceededException(
              QuotaRegistry.FUNCTION_TUTOR, 0, "Alcanzaste el tope de 15 consultas al tutor para este desafío."));

      String jsonBody = String.format("""
          {
            "attempt_id": "%s",
            "challenge_id": "%s",
            "course_cohort_id": "%s",
            "learner_id": "%s",
            "message": "Pregunta 16",
            "risk_level": "medium"
          }
          """, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), learnerId);

      mvc.perform(
              post(INTERACTIONS_PATH)
                  .header("X-Principal-Type", "service")
                  .header("X-Service-Id", TRUSTED_SERVICE)
                  .header("X-Service-Scopes", REQUIRED_SCOPE)
                  .header("Idempotency-Key", UUID.randomUUID().toString())
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(jsonBody))
          .andExpect(status().isTooManyRequests())
          .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
          .andExpect(header().doesNotExist(HttpHeaders.RETRY_AFTER))
          .andExpect(jsonPath("$.type").value("urn:tpi:llm:problem:quota-exceeded"))
          .andExpect(jsonPath("$.title").value("Tope por desafío alcanzado"))
          .andExpect(jsonPath("$.status").value(429))
          .andExpect(jsonPath("$.error").value("quota_exceeded"))
          .andExpect(jsonPath("$.function").value("tutor"))
          .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("tope de 15 consultas")));
    }

    /**
     * Valida el Caso 2 del acuerdo A4:
     * Cuando se agota la cuota diaria de 60 consultas (retryAfter > 0),
     * la respuesta es 429 con título "Cuota diaria agotada", CON cabecera Retry-After
     * y con la propiedad JSON retry_after.
     */
    @Test
    @DisplayName("GIVEN cuota diaria agotada WHEN POST /interactions THEN 429 con Retry-After")
    void givenDailyQuotaExceeded_whenPostInteractions_thenRespond429WithRetryAfter() throws Exception {
      UUID learnerId = UUID.randomUUID();
      long retrySeconds = 14400L;
      when(tutorInteractionService.respond(any(), any(), any()))
          .thenThrow(new QuotaExceededException(
              QuotaRegistry.FUNCTION_TUTOR, retrySeconds, "Alcanzaste el cupo diario de 60 consultas al tutor."));

      String jsonBody = String.format("""
          {
            "attempt_id": "%s",
            "challenge_id": "%s",
            "course_cohort_id": "%s",
            "learner_id": "%s",
            "message": "Consulta 61",
            "risk_level": "low"
          }
          """, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), learnerId);

      mvc.perform(
              post(INTERACTIONS_PATH)
                  .header("X-Principal-Type", "service")
                  .header("X-Service-Id", TRUSTED_SERVICE)
                  .header("X-Service-Scopes", REQUIRED_SCOPE)
                  .header("Idempotency-Key", UUID.randomUUID().toString())
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(jsonBody))
          .andExpect(status().isTooManyRequests())
          .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
          .andExpect(header().string(HttpHeaders.RETRY_AFTER, "14400"))
          .andExpect(jsonPath("$.type").value("urn:tpi:llm:problem:quota-exceeded"))
          .andExpect(jsonPath("$.title").value("Cuota diaria agotada"))
          .andExpect(jsonPath("$.status").value(429))
          .andExpect(jsonPath("$.error").value("quota_exceeded"))
          .andExpect(jsonPath("$.retry_after").value(14400))
          .andExpect(jsonPath("$.detail").value("Alcanzaste el cupo diario de 60 consultas al tutor."));
    }
  }

  // =========================================================================
  // SECCIÓN 3: ENDPOINTS DE CONVERSACIONES E HISTORIAL (A1 / A5)
  // =========================================================================

  @Nested
  @DisplayName("GET/POST /api/llm/tutor/conversations — Gestión de conversaciones e historial")
  class ConversationEndpointsTests {

    /**
     * Valida el Paso 1 de A1 al abrir un desafío por primera vez:
     * GET /conversations?learner_id=...&challenge_id=... responde un array vacío [] con HTTP 200.
     */
    @Test
    @DisplayName("GIVEN nuevo desafío WHEN GET /conversations THEN responde array vacío [] con 200 OK")
    void givenNewChallenge_whenGetConversations_thenRespondEmptyArray200Ok() throws Exception {
      UUID learnerId = UUID.randomUUID();
      UUID challengeId = UUID.randomUUID();

      when(conversationService.list(eq(learnerId), any(), eq(challengeId))).thenReturn(List.of());

      mvc.perform(
              get(CONVERSATIONS_PATH)
                  .param("learner_id", learnerId.toString())
                  .param("challenge_id", challengeId.toString())
                  .header("X-Principal-Type", "service")
                  .header("X-Service-Id", TRUSTED_SERVICE)
                  .header("X-Service-Scopes", REQUIRED_SCOPE))
          .andExpect(status().isOk())
          .andExpect(content().contentType(MediaType.APPLICATION_JSON))
          .andExpect(jsonPath("$").isArray())
          .andExpect(jsonPath("$.length()").value(0));
    }

    /**
     * Valida el Paso 1 de A1 cuando ya existe conversación previa:
     * Devuelve la lista de conversaciones serializadas en snake_case.
     */
    @Test
    @DisplayName("GIVEN conversación existente WHEN GET /conversations THEN responde lista con id y campos en snake_case")
    void givenExistingConversation_whenGetConversations_thenRespondListWithSnakeCase() throws Exception {
      UUID learnerId = UUID.randomUUID();
      UUID challengeId = UUID.randomUUID();
      UUID cohortId = UUID.randomUUID();
      UUID convId = UUID.randomUUID();

      Conversation conv =
          new Conversation(
              new Conversation.Identity(convId, cohortId, learnerId, challengeId),
              new Conversation.Details("Consulta de Algoritmos", "ABIERTA", OffsetDateTime.now()));

      when(conversationService.list(eq(learnerId), any(), eq(challengeId))).thenReturn(List.of(conv));

      mvc.perform(
              get(CONVERSATIONS_PATH)
                  .param("learner_id", learnerId.toString())
                  .param("challenge_id", challengeId.toString())
                  .header("X-Principal-Type", "service")
                  .header("X-Service-Id", TRUSTED_SERVICE)
                  .header("X-Service-Scopes", REQUIRED_SCOPE))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$[0].id").value(convId.toString()))
          .andExpect(jsonPath("$[0].course_cohort_id").value(cohortId.toString()))
          .andExpect(jsonPath("$[0].learner_id").value(learnerId.toString()))
          .andExpect(jsonPath("$[0].challenge_id").value(challengeId.toString()))
          .andExpect(jsonPath("$[0].titulo").value("Consulta de Algoritmos"))
          .andExpect(jsonPath("$[0].estado").value("ABIERTA"));
    }

    /**
     * Valida el Paso 2 de A1 para cargar el historial de mensajes:
     * GET /conversations/{id}/messages?learner_id=... devuelve la lista de mensajes cronológica.
     */
    @Test
    @DisplayName("GIVEN conversación con mensajes WHEN GET /{id}/messages THEN responde historial en 200 OK")
    void givenConversationWithMessages_whenGetMessages_thenRespondHistory200Ok() throws Exception {
      UUID learnerId = UUID.randomUUID();
      UUID convId = UUID.randomUUID();
      UUID attemptId = UUID.randomUUID();

      Message m1 = new Message(UUID.randomUUID(), convId, Message.ROL_ALUMNO, "¿Cómo uso arrays?", OffsetDateTime.now().minusMinutes(2), attemptId);
      Message m2 = new Message(UUID.randomUUID(), convId, Message.ROL_TUTOR, "Los arrays tienen tamaño fijo.", OffsetDateTime.now().minusMinutes(1), attemptId);

      when(conversationService.messages(eq(convId), eq(learnerId), any(), eq(false)))
          .thenReturn(List.of(m1, m2));

      mvc.perform(
              get(CONVERSATIONS_PATH + "/" + convId + "/messages")
                  .param("learner_id", learnerId.toString())
                  .header("X-Principal-Type", "service")
                  .header("X-Service-Id", TRUSTED_SERVICE)
                  .header("X-Service-Scopes", REQUIRED_SCOPE))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$[0].rol").value("alumno"))
          .andExpect(jsonPath("$[0].contenido").value("¿Cómo uso arrays?"))
          .andExpect(jsonPath("$[1].rol").value("tutor"))
          .andExpect(jsonPath("$[1].contenido").value("Los arrays tienen tamaño fijo."));
    }

    /**
     * Valida la regla de seguridad y anti-enumeración de A1 / A5:
     * Si la conversación no existe o pertenece a otro alumno, el endpoint responde 404 Not Found RFC 7807.
     */
    @Test
    @DisplayName("GIVEN conversación ajena o inexistente WHEN GET /{id}/messages THEN responde 404 Not Found")
    void givenForeignConversation_whenGetMessages_thenRespond404NotFound() throws Exception {
      UUID learnerId = UUID.randomUUID();
      UUID convId = UUID.randomUUID();

      when(conversationService.messages(eq(convId), eq(learnerId), any(), eq(false)))
          .thenThrow(new ConversationOwnershipException("Conversación " + convId + " no encontrada"));

      mvc.perform(
              get(CONVERSATIONS_PATH + "/" + convId + "/messages")
                  .param("learner_id", learnerId.toString())
                  .header("X-Principal-Type", "service")
                  .header("X-Service-Id", TRUSTED_SERVICE)
                  .header("X-Service-Scopes", REQUIRED_SCOPE))
          .andExpect(status().isNotFound())
          .andExpect(jsonPath("$.status").value(404))
          .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("no encontrada")));
    }
  }

  // =========================================================================
  // SECCIÓN 4: SEGURIDAD DE GATEWAY Y AUTORIZACIÓN M2M
  // =========================================================================

  @Nested
  @DisplayName("Seguridad y Autorización Gateway M2M (X-Service-Id y X-Service-Scopes)")
  class GatewaySecurityTests {

    /**
     * Valida que una petición con un servicio llamador no autorizado (distinto a practical-challenge-service)
     * es rechazada con 403 Forbidden.
     */
    @Test
    @DisplayName("GIVEN llamador no confiable WHEN llamada al tutor THEN responde 403 Forbidden")
    void givenUntrustedCallerService_whenInvokingTutor_thenRespond403Forbidden() throws Exception {
      UUID learnerId = UUID.randomUUID();
      String jsonBody = String.format("""
          {
            "attempt_id": "%s",
            "challenge_id": "%s",
            "course_cohort_id": "%s",
            "learner_id": "%s",
            "message": "Hola tutor",
            "risk_level": "medium"
          }
          """, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), learnerId);

      mvc.perform(
              post(INTERACTIONS_PATH)
                  .header("X-Principal-Type", "service")
                  .header("X-Service-Id", "malicious-untrusted-service") // Servicio no autorizado
                  .header("X-Service-Scopes", REQUIRED_SCOPE)
                  .header("Idempotency-Key", UUID.randomUUID().toString())
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(jsonBody))
          .andExpect(status().isForbidden());
    }

    /**
     * Valida que una petición con scope insuficiente (por ejemplo llm.read en vez de llm.tutor.interact)
     * es rechazada con 403 Forbidden.
     */
    @Test
    @DisplayName("GIVEN scope faltante WHEN llamada al tutor THEN responde 403 Forbidden")
    void givenMissingScope_whenInvokingTutor_thenRespond403Forbidden() throws Exception {
      UUID learnerId = UUID.randomUUID();
      String jsonBody = String.format("""
          {
            "attempt_id": "%s",
            "challenge_id": "%s",
            "course_cohort_id": "%s",
            "learner_id": "%s",
            "message": "Hola tutor",
            "risk_level": "medium"
          }
          """, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), learnerId);

      mvc.perform(
              post(INTERACTIONS_PATH)
                  .header("X-Principal-Type", "service")
                  .header("X-Service-Id", TRUSTED_SERVICE)
                  .header("X-Service-Scopes", "other.unrelated.scope") // Scope insuficiente
                  .header("Idempotency-Key", UUID.randomUUID().toString())
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(jsonBody))
          .andExpect(status().isForbidden());
    }
  }
}
