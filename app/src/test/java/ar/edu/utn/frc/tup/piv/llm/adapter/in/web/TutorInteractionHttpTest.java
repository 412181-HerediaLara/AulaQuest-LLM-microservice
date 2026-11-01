package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.TutorGatewayAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.TutorInteractionService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.QuotaExceededException;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayIdentityFilter;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** Contrato HTTP del tutor tal como llega por el API Gateway: con un token de
 * servicio el Gateway manda solo {@code X-Principal-Type}, {@code
 * X-Service-Id} y {@code X-Service-Scopes}, nunca {@code X-Delegated-User}. */
class TutorInteractionHttpTest {
  private static final String PATH = "/api/llm/tutor/interactions";
  private static final String TRUSTED = "practical-challenge-service";

  private final TutorInteractionService service = mock(TutorInteractionService.class);
  private final UUID learner = UUID.randomUUID();
  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    when(service.respond(any(), any(), any()))
        .thenReturn(new TutorInteractionService.Response("Pensá en el caso base.", "completed", null));
    var controller =
        new TutorInteractionController(
            service, new TutorGatewayAuthorization(TRUSTED, "llm.tutor.interact"));
    mvc =
        MockMvcBuilders.standaloneSetup(controller)
            .setControllerAdvice(new ApiExceptionHandler())
            .addPlaceholderValue("app.api.private-path", "/api/llm")
            .addFilters(new GatewayIdentityFilter())
            .build();
  }

  @AfterEach
  void clearContext() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void answersWithoutDelegatedUserUsingTheLearnerFromTheBody() throws Exception {
    mvc.perform(gateway(TRUSTED, "MS,llm.tutor.interact").content(interaction(learner)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.state").value("completed"));

    verify(service)
        .respond(any(), any(), argThat(actor -> learner.equals(actor.delegatedUserId())));
  }

  @Test
  void answersWhenTheDelegatedUserMatchesTheLearner() throws Exception {
    mvc.perform(
            gateway(TRUSTED, "MS,llm.tutor.interact")
                .header("X-Delegated-User", learner.toString())
                .content(interaction(learner)))
        .andExpect(status().isOk());
  }

  @Test
  void rejectsADelegatedUserDifferentFromTheLearner() throws Exception {
    mvc.perform(
            gateway(TRUSTED, "MS,llm.tutor.interact")
                .header("X-Request-Id", "req-403")
                .header("X-Delegated-User", UUID.randomUUID().toString())
                .content(interaction(learner)))
        .andExpect(status().isForbidden())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.request_id").value("req-403"));
    verify(service, never()).respond(any(), any(), any());
  }

  @Test
  void rejectsADelegatedUserThatIsNotAUuid() throws Exception {
    mvc.perform(
            gateway(TRUSTED, "MS,llm.tutor.interact")
                .header("X-Delegated-User", "alumno-1")
                .content(interaction(learner)))
        .andExpect(status().isForbidden());
  }

  @Test
  void rejectsAnotherServiceOrAMissingScope() throws Exception {
    mvc.perform(gateway("otro-service", "MS,llm.tutor.interact").content(interaction(learner)))
        .andExpect(status().isUnauthorized())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    mvc.perform(gateway(TRUSTED, "MS,llm.rag.query").content(interaction(learner)))
        .andExpect(status().isUnauthorized());
    verify(service, never()).respond(any(), any(), any());
  }

  @Test
  void answersInvalidJsonAsProblemJsonWithRequestId() throws Exception {
    mvc.perform(
            gateway(TRUSTED, "MS,llm.tutor.interact")
                .header("X-Request-Id", "req-400")
                .content("{\"attempt_id\":"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.status").value(400))
        .andExpect(jsonPath("$.error").value("validation_error"))
        .andExpect(jsonPath("$.request_id").value("req-400"));
  }

  @Test
  void answersAnEmptyBodyAsProblemJson() throws Exception {
    mvc.perform(gateway(TRUSTED, "MS,llm.tutor.interact").header("X-Request-Id", "req-empty"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.request_id").value("req-empty"));
  }

  @Test
  void answersAMissingIdempotencyKeyAsProblemJson() throws Exception {
    mvc.perform(
            post(PATH)
                .header("X-Principal-Type", "service")
                .header("X-Service-Id", TRUSTED)
                .header("X-Service-Scopes", "MS,llm.tutor.interact")
                .header("X-Request-Id", "req-key")
                .contentType(MediaType.APPLICATION_JSON)
                .content(interaction(learner)))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.detail").value("Falta el header obligatorio Idempotency-Key."))
        .andExpect(jsonPath("$.request_id").value("req-key"));
  }

  @Test
  void answersAnIdempotencyKeyThatIsNotAUuidAsProblemJson() throws Exception {
    mvc.perform(
            post(PATH)
                .header("X-Principal-Type", "service")
                .header("X-Service-Id", TRUSTED)
                .header("X-Service-Scopes", "MS,llm.tutor.interact")
                .header("Idempotency-Key", "no-es-uuid")
                .contentType(MediaType.APPLICATION_JSON)
                .content(interaction(learner)))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.error").value("validation_error"));
  }

  @Test
  void responds429WithRetryAfterHeaderWhenDailyQuotaExceeded() throws Exception {
    when(service.respond(any(), any(), any()))
        .thenThrow(new QuotaExceededException("tutor", 3600L, "Cuota diaria de 50 mensajes alcanzada"));

    mvc.perform(gateway(TRUSTED, "MS,llm.tutor.interact").content(interaction(learner)))
        .andExpect(status().isTooManyRequests())
        .andExpect(header().string("Retry-After", "3600"))
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.status").value(429))
        .andExpect(jsonPath("$.title").value("Cuota diaria agotada"))
        .andExpect(jsonPath("$.detail").value("Cuota diaria de 50 mensajes alcanzada"))
        .andExpect(jsonPath("$.retry_after").value(3600));
  }

  @Test
  void responds429WithoutRetryAfterHeaderWhenChallengeLimitExceeded() throws Exception {
    when(service.respond(any(), any(), any()))
        .thenThrow(new QuotaExceededException("tutor.challenge", 0L, "Tope por desafío alcanzado"));

    mvc.perform(gateway(TRUSTED, "MS,llm.tutor.interact").content(interaction(learner)))
        .andExpect(status().isTooManyRequests())
        .andExpect(header().doesNotExist("Retry-After"))
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.status").value(429))
        .andExpect(jsonPath("$.title").value("Tope por desafío alcanzado"))
        .andExpect(jsonPath("$.detail").value("Tope por desafío alcanzado"));
  }

  @Test
  void respondsWithExactlyTheSnakeCaseTutorResponseKeys() throws Exception {
    UUID conversationId = UUID.randomUUID();
    when(service.respond(any(), any(), any()))
        .thenReturn(new TutorInteractionService.Response("Pensá.", "completed", conversationId));

    mvc.perform(gateway(TRUSTED, "MS,llm.tutor.interact").content(interaction(learner)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.message").value("Pensá."))
        .andExpect(jsonPath("$.state").value("completed"))
        .andExpect(jsonPath("$.conversacion_id").value(conversationId.toString()))
        .andExpect(jsonPath("$.conversacionId").doesNotExist());
  }

  @Test
  void rejectsACamelCaseBodyBecauseOnlySnakeCaseIsAccepted() throws Exception {
    String camelCase =
        "{\"attemptId\":\""
            + UUID.randomUUID()
            + "\",\"challengeId\":\""
            + UUID.randomUUID()
            + "\",\"courseCohortId\":\""
            + UUID.randomUUID()
            + "\",\"learnerId\":\""
            + learner
            + "\",\"message\":\"hola\",\"riskLevel\":\"low\"}";

    mvc.perform(gateway(TRUSTED, "MS,llm.tutor.interact").content(camelCase))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

    verify(service, never()).respond(any(), any(), any());
  }

  @Test
  void propagatesAcceptLanguageHeaderToService() throws Exception {
    mvc.perform(
            gateway(TRUSTED, "MS,llm.tutor.interact")
                .header("Accept-Language", "en-US,en;q=0.9")
                .content(interaction(learner)))
        .andExpect(status().isOk());

    verify(service)
        .respond(
            argThat(req -> "en".equals(req.language())),
            any(),
            any());
  }

  @Test
  void defaultsAcceptLanguageToSpanishWhenHeaderMissing() throws Exception {
    mvc.perform(gateway(TRUSTED, "MS,llm.tutor.interact").content(interaction(learner)))
        .andExpect(status().isOk());

    verify(service)
        .respond(
            argThat(req -> "es".equals(req.language())),
            any(),
            any());
  }

  @Test
  void acceptsValidCourseSectionIdAndPropagatesToService() throws Exception {
    UUID sectionId = UUID.randomUUID();
    mvc.perform(
            gateway(TRUSTED, "MS,llm.tutor.interact")
                .content(interactionWithSection(learner, sectionId)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.state").value("completed"));

    verify(service)
        .respond(
            argThat(req -> sectionId.equals(req.courseSectionId())),
            any(),
            any());
  }

  @Test
  void acceptsRequestWithoutCourseSectionIdAndPassesNullToService() throws Exception {
    mvc.perform(gateway(TRUSTED, "MS,llm.tutor.interact").content(interaction(learner)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.state").value("completed"));

    verify(service)
        .respond(
            argThat(req -> req.courseSectionId() == null),
            any(),
            any());
  }

  @Test
  void rejectsCourseSectionIdThatIsNotAUuidAsProblemJson() throws Exception {
    String invalidSectionBody =
        "{\"attempt_id\":\""
            + UUID.randomUUID()
            + "\",\"challenge_id\":\""
            + UUID.randomUUID()
            + "\",\"course_cohort_id\":\""
            + UUID.randomUUID()
            + "\",\"learner_id\":\""
            + learner
            + "\",\"course_section_id\":\"no-uuid\""
            + ",\"message\":\"¿Cómo empiezo?\",\"risk_level\":\"low\"}";

    mvc.perform(gateway(TRUSTED, "MS,llm.tutor.interact").content(invalidSectionBody))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

    verify(service, never()).respond(any(), any(), any());
  }

  @Test
  void rejectsInvalidDocumentSelections() throws Exception {
    String body = interaction(learner);
    for (String selection : new String[] {"[]", "[null]", "[" + ("\"" + UUID.randomUUID() + "\",").repeat(100)
        + "\"" + UUID.randomUUID() + "\"]"}) {
      String input = body.substring(0, body.lastIndexOf('}')) + ",\"document_ids\":" + selection + "}";
      mvc.perform(gateway(TRUSTED, "MS,llm.tutor.interact").content(input))
          .andExpect(status().isUnprocessableEntity());
    }
  }

  private static MockHttpServletRequestBuilder gateway(String serviceId, String scopes) {
    return post(PATH)
        .header("X-Principal-Type", "service")
        .header("X-Service-Id", serviceId)
        .header("X-Service-Scopes", scopes)
        .header("Idempotency-Key", UUID.randomUUID().toString())
        .contentType(MediaType.APPLICATION_JSON);
  }

  private static String interaction(UUID learnerId) {
    return "{\"attempt_id\":\""
        + UUID.randomUUID()
        + "\",\"challenge_id\":\""
        + UUID.randomUUID()
        + "\",\"course_cohort_id\":\""
        + UUID.randomUUID()
        + "\",\"learner_id\":\""
        + learnerId
        + "\",\"message\":\"¿Cómo empiezo?\",\"risk_level\":\"low\"}";
  }

  private static String interactionWithSection(UUID learnerId, UUID sectionId) {
    return "{\"attempt_id\":\""
        + UUID.randomUUID()
        + "\",\"challenge_id\":\""
        + UUID.randomUUID()
        + "\",\"course_cohort_id\":\""
        + UUID.randomUUID()
        + "\",\"learner_id\":\""
        + learnerId
        + "\",\"course_section_id\":\""
        + sectionId
        + "\",\"message\":\"¿Cómo empiezo?\",\"risk_level\":\"low\"}";
  }
}
