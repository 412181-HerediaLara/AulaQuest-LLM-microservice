package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.matchesPattern;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.AuthoringGatewayAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.exception.AuthoringExpiredException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.AuthoringFailedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.AuthoringNotReadyException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.IdempotencyKeyReusedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.AuthoringRequestService;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayIdentityFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringChangeSet;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringOperationKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidAuthoringRequestException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.ResultMatcher;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class AuthoringRequestControllerTest {
  private static final String SERVICE = "practical-challenge-service";
  private static final String SCOPE = "llm.generator.manage";
  private static final String KEY = "6f9619ff-8b86-d011-b42d-00c04fc964ff";
  private static final String TRACE =
      "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
  private static final String TIMESTAMP_PATTERN =
      "\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d+)?Z";
  private static final String BODY =
      """
      {"challenge_id":"22222222-2222-2222-2222-222222222222","base_revision":"abc",
       "snapshot_sha256":"%s","instruction":"Agregá validaciones",
       "snapshot":[{"path":"README.md","content":"# Hola","sha256":"%s"}]}
      """;
  private final AuthoringRequestService service = mock(AuthoringRequestService.class);
  private final UUID cohort = UUID.randomUUID();
  private final UUID teacher = UUID.randomUUID();
  private final String base =
      "/api/llm/v1/courses/" + cohort + "/practical-change-set-requests";
  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    var controller =
        new AuthoringRequestController(
            service,
            new AuthoringGatewayAuthorization(SERVICE, SCOPE),
            "/api/llm");
    mvc =
        MockMvcBuilders.standaloneSetup(controller)
            .setControllerAdvice(new ApiExceptionHandler())
            .addPlaceholderValue("app.api.private-path", "/api/llm")
            .addFilters(new GatewayIdentityFilter())
            .build();
  }

  @AfterEach
  void clear() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void acceptsANewRequestWithLocation() throws Exception {
    var request = request(AuthoringStatus.PENDING, null);
    when(service.request(eq(cohort), any(), eq(KEY), any()))
        .thenReturn(new AuthoringRequestService.Accepted(request, true));

    mvc.perform(asService(post(base)).header("Idempotency-Key", KEY).content(body()))
        .andExpect(status().isAccepted())
        .andExpect(header().string("Location", base + "/" + request.id()))
        .andExpect(jsonPath("$.id").value(request.id().toString()))
        .andExpect(jsonPath("$.status").value("PENDING"))
        .andExpect(jsonPath("$.created_at").exists());
  }

  @Test
  void replaysAnIdenticalRequestWith200() throws Exception {
    when(service.request(eq(cohort), any(), eq(KEY), any()))
        .thenReturn(
            new AuthoringRequestService.Accepted(
                request(AuthoringStatus.GENERATING, null), false));

    mvc.perform(asService(post(base)).header("Idempotency-Key", KEY).content(body()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("GENERATING"));
  }

  @Test
  void reusingTheKeyWithAnotherPayloadIs422() throws Exception {
    when(service.request(eq(cohort), any(), eq(KEY), any()))
        .thenThrow(new IdempotencyKeyReusedException());

    mvc.perform(asService(post(base)).header("Idempotency-Key", KEY).content(body()))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.code").value("LLM_IDEMPOTENCY_KEY_REUSED"))
        .andExpect(jsonPath("$.error").value("idempotency_key_reused"));
  }

  @Test
  void statusDoesNotExposeSnapshotOrProviderDetails() throws Exception {
    var request = request(AuthoringStatus.FAILED, "PROVIDER_TIMEOUT");
    when(service.status(eq(cohort), eq(request.id()), any())).thenReturn(request);

    mvc.perform(asService(get(base + "/" + request.id())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("FAILED"))
        .andExpect(jsonPath("$.failure_code").value("PROVIDER_TIMEOUT"))
        .andExpect(jsonPath("$.snapshot").doesNotExist())
        .andExpect(jsonPath("$.provider").doesNotExist());
  }

  @Test
  void anUnknownOrForeignRequestIs404() throws Exception {
    UUID id = UUID.randomUUID();
    when(service.status(eq(cohort), eq(id), any()))
        .thenThrow(new ResourceNotFoundException("The ChangeSet request does not exist"));
    when(service.changeSet(eq(cohort), eq(id), any()))
        .thenThrow(new ResourceNotFoundException("The ChangeSet request does not exist"));

    mvc.perform(asService(get(base + "/" + id)))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("NOT_FOUND"))
        .andExpect(jsonPath("$.error").value("not_found"));
    mvc.perform(asService(get(base + "/" + id + "/change-set")))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.error").value("not_found"));
  }

  @Test
  void changeSetMapsReadyAndTheStableErrorCodes() throws Exception {
    UUID id = UUID.randomUUID();
    when(service.changeSet(eq(cohort), eq(id), any()))
        .thenReturn(changeSet(id));
    mvc.perform(asService(get(base + "/" + id + "/change-set")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.schema_version").value(1))
        .andExpect(jsonPath("$.request_id").value(id.toString()))
        .andExpect(jsonPath("$.operations[0].before_sha256").value("before"));

    when(service.changeSet(eq(cohort), eq(id), any()))
        .thenThrow(new AuthoringNotReadyException());
    mvc.perform(asService(get(base + "/" + id + "/change-set")))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("LLM_AUTHORING_NOT_READY"))
        .andExpect(jsonPath("$.error").value("authoring_not_ready"))
        .andExpect(commonProblemContract());

    when(service.changeSet(eq(cohort), eq(id), any()))
        .thenThrow(new AuthoringExpiredException());
    mvc.perform(asService(get(base + "/" + id + "/change-set")))
        .andExpect(status().isGone())
        .andExpect(jsonPath("$.code").value("LLM_AUTHORING_EXPIRED"))
        .andExpect(jsonPath("$.error").value("authoring_expired"))
        .andExpect(commonProblemContract());

    when(service.changeSet(eq(cohort), eq(id), any()))
        .thenThrow(new AuthoringFailedException("INVALID_CHANGE_SET"));
    mvc.perform(asService(get(base + "/" + id + "/change-set")))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("LLM_AUTHORING_FAILED"))
        .andExpect(jsonPath("$.error").value("authoring_failed"))
        .andExpect(jsonPath("$.failure_code").value("INVALID_CHANGE_SET"))
        .andExpect(commonProblemContract());
  }

  @Test
  void invalidAuthoringRequestKeepsTheCommonProblemContract() throws Exception {
    when(service.request(eq(cohort), any(), eq(KEY), any()))
        .thenThrow(new InvalidAuthoringRequestException(
            List.of("instruction is required")));

    mvc.perform(asService(post(base)).header("Idempotency-Key", KEY).content(body()))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
        .andExpect(jsonPath("$.error").value("validation_error"))
        .andExpect(commonProblemContract());
  }

  @Test
  void requiresIdempotencyCorrelationAndJsonContentType() throws Exception {
    mvc.perform(asService(post(base)).content(body()))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("BAD_REQUEST"))
        .andExpect(jsonPath("$.error").value("validation_error"));

    mvc.perform(asService(post(base), "", TRACE).header("Idempotency-Key", KEY).content(body()))
        .andExpect(status().isBadRequest());

    mvc.perform(asService(post(base), "req-1", "bad")
            .header("Idempotency-Key", KEY).content(body()))
        .andExpect(status().isBadRequest());

    mvc.perform(asService(post(base)).header("Idempotency-Key", KEY)
            .contentType(MediaType.TEXT_PLAIN).content(body()))
        .andExpect(status().isUnsupportedMediaType());
  }

  @Test
  void getEndpointsAlsoRequireCorrelationHeaders() throws Exception {
    UUID id = UUID.randomUUID();

    mvc.perform(asService(get(base + "/" + id), "", TRACE))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("validation_error"));
    mvc.perform(asService(get(base + "/" + id), "req-1", "bad"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("validation_error"));
    mvc.perform(asService(get(base + "/" + id + "/change-set"), "", TRACE))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("validation_error"));
    mvc.perform(asService(get(base + "/" + id + "/change-set"), "req-1", "bad"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("validation_error"));
    verifyNoInteractions(service);
  }

  @Test
  void absentCorrelationHeadersAreRejected() throws Exception {
    UUID id = UUID.randomUUID();
    for (String path : List.of(base + "/" + id, base + "/" + id + "/change-set")) {
      MockHttpServletRequestBuilder withoutRequestId =
          get(path)
              .header("X-Principal-Type", "service")
              .header("X-Service-Id", SERVICE)
              .header("X-Service-Scopes", SCOPE)
              .header("X-Delegated-User", teacher.toString());
      mvc.perform(withoutRequestId)
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.error").value("validation_error"));

      MockHttpServletRequestBuilder withoutTrace =
          get(path)
              .header("X-Principal-Type", "service")
              .header("X-Service-Id", SERVICE)
              .header("X-Service-Scopes", SCOPE)
              .header("X-Delegated-User", teacher.toString())
              .header("X-Request-Id", "req-1");
      mvc.perform(withoutTrace)
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.error").value("validation_error"));
    }
    verifyNoInteractions(service);
  }

  @Test
  void rejectsUntrustedServicesAndMissingScopeOrDelegate() throws Exception {
    mvc.perform(
            post(base)
                .header("X-Principal-Type", "service")
                .header("X-Service-Id", "other-service")
                .header("X-Service-Scopes", SCOPE)
                .header("X-Delegated-User", teacher.toString())
                .header("Idempotency-Key", KEY)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body()))
        .andExpect(status().isUnauthorized());

    mvc.perform(
            post(base)
                .header("X-Principal-Type", "service")
                .header("X-Service-Id", SERVICE)
                .header("X-Delegated-User", teacher.toString())
                .header("Idempotency-Key", KEY)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body()))
        .andExpect(status().isUnauthorized());

    mvc.perform(
            post(base)
                .header("X-Principal-Type", "service")
                .header("X-Service-Id", SERVICE)
                .header("X-Service-Scopes", SCOPE)
                .header("Idempotency-Key", KEY)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body()))
        .andExpect(status().isForbidden());
    verifyNoInteractions(service);
  }

  private MockHttpServletRequestBuilder asService(MockHttpServletRequestBuilder request) {
    return asService(request, "req-1", TRACE);
  }

  private static ResultMatcher commonProblemContract() {
    return result -> {
      jsonPath("$.params").isMap().match(result);
      jsonPath("$.params").isEmpty().match(result);
      jsonPath("$.errors").value(empty()).match(result);
      jsonPath("$.timestamp").value(matchesPattern(TIMESTAMP_PATTERN)).match(result);
      jsonPath("$.request_id").value("req-1").match(result);
      jsonPath("$.traceparent").value(TRACE).match(result);
    };
  }

  private MockHttpServletRequestBuilder asService(
      MockHttpServletRequestBuilder request, String requestId, String traceparent) {
    return request
        .header("X-Principal-Type", "service")
        .header("X-Service-Id", SERVICE)
        .header("X-Service-Scopes", SCOPE)
        .header("X-Delegated-User", teacher.toString())
        .header("X-Request-Id", requestId)
        .header("traceparent", traceparent)
        .contentType(MediaType.APPLICATION_JSON);
  }

  private static String body() {
    String sha = sha256("# Hola");
    return BODY.formatted(sha, sha);
  }

  private static String sha256(String text) {
    try {
      return java.util.HexFormat.of()
          .formatHex(java.security.MessageDigest.getInstance("SHA-256")
              .digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    } catch (java.security.NoSuchAlgorithmException exception) {
      throw new IllegalStateException(exception);
    }
  }

  private AuthoringRequest request(AuthoringStatus status, String failureCode) {
    Instant now = Instant.now();
    return new AuthoringRequest(
        UUID.randomUUID(), cohort, UUID.randomUUID(), teacher, KEY, "payload", "abc",
        body().split("\"snapshot_sha256\":\"")[1].split("\"")[0], "Agregá validaciones",
        List.of(), status, 1, now, now, now, UUID.randomUUID(), "req-1", "trace",
        failureCode == null ? null : new ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringFailure(
            failureCode, "detalle"),
        now, now, null);
  }

  private static AuthoringChangeSet changeSet(UUID id) {
    return new AuthoringChangeSet(
        1, id, UUID.randomUUID(), UUID.randomUUID(), "abc", "snapshot", "Resumen",
        List.of(new AuthoringOperation(
            AuthoringOperationKind.MODIFY, "README.md", "before", "# Hola 2")));
  }
}
