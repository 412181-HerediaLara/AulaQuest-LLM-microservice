package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CalibrationVerificationAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationRepository;
import ar.edu.utn.frc.tup.piv.llm.application.service.HistoricalCalibrationActivationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ManualVerificationRequestService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationVerificationQueryService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationVerificationIdempotency;
import ar.edu.utn.frc.tup.piv.llm.application.service.VerificationPolicyService;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationVerification;
import ar.edu.utn.frc.tup.piv.llm.domain.VerificationPolicy;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** HTTP contract tests for the five calibration verification endpoints. */
class CalibrationVerificationControllerTest {
  private static final String BASE = "/api/llm";
  private final UUID course = UUID.randomUUID();
  private final UUID actorId = UUID.randomUUID();
  private final UUID verificationId = UUID.randomUUID();
  private final UUID runId = UUID.randomUUID();
  private final CallerIdentity caller = new CallerIdentity("course-service", actorId, "req-7",
      "00-0123456789abcdef0123456789abcdef-0123456789abcdef-01");
  private VerificationPolicyService policies;
  private ManualVerificationRequestService manualRequests;
  private HistoricalCalibrationActivationService historical;
  private CalibrationVerificationQueryService verificationQueries;
  private CalibrationVerificationAuthorization identity;
  private CalibrationVerificationIdempotency idempotency;
  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    policies = mock(VerificationPolicyService.class);
    manualRequests = mock(ManualVerificationRequestService.class);
    historical = mock(HistoricalCalibrationActivationService.class);
    verificationQueries = mock(CalibrationVerificationQueryService.class);
    identity = mock(CalibrationVerificationAuthorization.class);
    idempotency = mock(CalibrationVerificationIdempotency.class);
    when(identity.requireHuman()).thenReturn(caller);
    when(identity.requireHumanAdmin()).thenReturn(caller);
    when(identity.requireCourseTeacher(course)).thenReturn(caller);
    when(identity.requireCourseMutation(course)).thenReturn(caller);
    when(idempotency.replay(any(), any(), any(), any())).thenReturn(Optional.empty());
    mvc = MockMvcBuilders.standaloneSetup(new CalibrationVerificationController(policies,
            manualRequests, historical, verificationQueries, identity, idempotency))
        .setControllerAdvice(new ApiExceptionHandler())
        .addPlaceholderValue("app.api.private-path", BASE)
        .build();
  }

  @Test
  void allFiveEndpointsReturnTheirSuccessfulResponse() throws Exception {
    var policy = new VerificationPolicy(course, true, Duration.ofSeconds(3600),
        Instant.parse("2026-10-07T12:00:00Z"), null);
    var policyDetails = new VerificationRepository.PolicyDetails(UUID.randomUUID(), policy, actorId,
        Instant.parse("2026-10-07T11:00:00Z"));
    when(policies.getPolicy(course)).thenReturn(policyDetails);
    when(policies.updatePolicy(any(VerificationPolicyService.PolicyUpdate.class)))
        .thenReturn(policyDetails);
    var window = window();
    when(manualRequests.request(any(ManualVerificationRequestService.ManualRequest.class)))
        .thenReturn(window);
    when(verificationQueries.get(course, verificationId)).thenReturn(
        new VerificationRepository.VerificationDetails(window,
            new VerificationRepository.VerificationAttempt(1, null, Instant.parse(
                "2026-10-07T12:01:00Z"), Instant.parse("2026-10-07T12:02:00Z"), null),
            new VerificationRepository.VerificationResult(runId,
                new VerificationRepository.DeploymentSnapshot("fp-safe", "provider-a", "model-a", "v1"),
                new VerificationRepository.ResultClassification("PASSED", "VALID", "AVAILABLE", null),
                Instant.parse("2026-10-07T12:02:00Z"))));
    var active = new ar.edu.utn.frc.tup.piv.llm.domain.evaluation.ActiveCalibration(course,
        runId, java.time.OffsetDateTime.parse("2026-10-07T12:00:00Z"));
    when(historical.reactivateHistoricalCalibration(eq(course), eq(runId), eq("reactivar"), eq(caller), any(VerificationPolicyService.RequestContext.class)))
        .thenReturn(active);

    mvc.perform(get(BASE + "/admin/calibration-verification-policy")
            .param("course_id", course.toString()))
        .andExpect(status().isOk()).andExpect(jsonPath("$.course_cohort_id").value(course.toString()));
    mvc.perform(put(BASE + "/admin/calibration-verification-policy")
            .header("Idempotency-Key", UUID.randomUUID())
            .contentType("application/json")
            .content("{\"course_cohort_id\":\"" + course + "\",\"enabled\":true,"
                + "\"interval_seconds\":3600}"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.enabled").value(true));
    UUID manualKey = UUID.randomUUID();
    mvc.perform(post(BASE + "/courses/" + course + "/calibration-verifications")
            .header("Idempotency-Key", manualKey).contentType("application/json")
            .content("{\"reason\":\"motivo\"}"))
        .andExpect(status().isAccepted()).andExpect(jsonPath("$.origin").value("MANUAL"));
    verify(idempotency).complete(eq("calibration_verification.manual_request"), eq(caller),
        eq(manualKey), eq(verificationId), any(CalibrationVerificationDtos.VerificationSummaryResponse.class));
    mvc.perform(get(BASE + "/courses/" + course + "/calibration-verifications/" + verificationId))
        .andExpect(status().isOk()).andExpect(jsonPath("$.calibration_validity").value("VALID"));
    mvc.perform(post(BASE + "/courses/" + course + "/calibrations/" + runId + "/reactivate")
            .header("Idempotency-Key", UUID.randomUUID()).contentType("application/json")
            .content("{\"reason\":\"reactivar\"}"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.calibration_run_id").value(runId.toString()));
  }

  @Test
  void allElevenProblemCodesHaveSafeHttpMappings() throws Exception {
    assertProblem("VERIFICATION_DISABLE_REASON_REQUIRED", 400,
        put(BASE + "/admin/calibration-verification-policy")
            .header("Idempotency-Key", UUID.randomUUID()).contentType("application/json")
            .content("{\"course_cohort_id\":\"" + course
                + "\",\"enabled\":false,\"interval_seconds\":3600}"));
    assertProblem("MANUAL_VERIFICATION_REASON_REQUIRED", 400,
        post(BASE + "/courses/" + course + "/calibration-verifications")
            .header("Idempotency-Key", UUID.randomUUID()).contentType("application/json")
            .content("{\"reason\":\" \"}"));
    when(verificationQueries.get(course, verificationId))
        .thenThrow(CatalogCodes.calibrationConflict(CatalogCodes.VERIFICATION_NOT_FOUND, Map.of()));
    assertProblem("VERIFICATION_NOT_FOUND", 404,
        get(BASE + "/courses/" + course + "/calibration-verifications/" + verificationId));
    when(manualRequests.request(any(ManualVerificationRequestService.ManualRequest.class)))
        .thenThrow(CatalogCodes.calibrationConflict(CatalogCodes.VERIFICATION_ALREADY_OPEN, Map.of()));
    assertProblem("VERIFICATION_ALREADY_OPEN", 409,
        manualRequest("motivo"));
    when(historical.reactivateHistoricalCalibration(eq(course), eq(runId), any(), eq(caller), any(VerificationPolicyService.RequestContext.class)))
        .thenThrow(CatalogCodes.calibrationConflict(CatalogCodes.HISTORICAL_CALIBRATION_NOT_REACTIVATABLE, Map.of()));
    assertProblem("HISTORICAL_CALIBRATION_NOT_REACTIVATABLE", 409, reactivate());
    doThrow(CatalogCodes.calibrationConflict(CatalogCodes.CALIBRATED_PROVIDER_UNAVAILABLE, Map.of()))
        .when(manualRequests).request(any(ManualVerificationRequestService.ManualRequest.class));
    assertProblem("CALIBRATED_PROVIDER_UNAVAILABLE", 409, manualRequest("motivo"));
    when(policies.getPolicy(course))
        .thenThrow(new IllegalStateException("CALIBRATION_VERIFICATION_PENDING"));
    assertInternalError(
        get(BASE + "/admin/calibration-verification-policy").param("course_id", course.toString()));
    doThrow(CatalogCodes.calibrationConflict(CatalogCodes.REACTIVATION_PRECONDITION_FAILED, Map.of()))
        .when(historical).reactivateHistoricalCalibration(eq(course), eq(runId), any(), eq(caller),
            any(VerificationPolicyService.RequestContext.class));
    assertProblem("REACTIVATION_PRECONDITION_FAILED", 422, reactivate());
    doThrow(new IllegalStateException("EVALUATOR_UNAVAILABLE")).when(policies).getPolicy(course);
    assertInternalError(
        get(BASE + "/admin/calibration-verification-policy").param("course_id", course.toString()));
    doThrow(new IllegalStateException("VERIFICATION_OPERATIONAL_FAILURE"))
        .when(policies).getPolicy(course);
    assertInternalError(
        get(BASE + "/admin/calibration-verification-policy").param("course_id", course.toString()));
    doThrow(new IllegalStateException("EVALUATOR_FALLBACK_FORBIDDEN"))
        .when(historical).reactivateHistoricalCalibration(eq(course), eq(runId), any(), eq(caller),
            any(VerificationPolicyService.RequestContext.class));
    assertInternalError(reactivate());
  }

  @Test
  void manualVerificationReplaysTheStoredResponseForItsIdempotencyKey() throws Exception {
    UUID key = UUID.randomUUID();
    var stored = mock(com.fasterxml.jackson.databind.JsonNode.class);
    var response = new CalibrationVerificationDtos.VerificationSummaryResponse(verificationId,
        course, runId, null, "MANUAL_" + key, "MANUAL", "motivo", "QUEUED", 0, null,
        OffsetDateTime.parse("2026-10-07T12:00:00Z"), null, null, null);
    when(idempotency.replay(eq("calibration_verification.manual_request"), eq(caller), eq(key),
        any())).thenReturn(Optional.of(stored));
    when(idempotency.convert(stored, CalibrationVerificationDtos.VerificationSummaryResponse.class))
        .thenReturn(response);

    mvc.perform(manualRequest(key, "motivo"))
        .andExpect(status().isAccepted())
        .andExpect(jsonPath("$.verification_id").value(verificationId.toString()));

    verify(manualRequests, never()).request(any(ManualVerificationRequestService.ManualRequest.class));
  }

  // Una IllegalStateException con un token como mensaje ya no tiene manejador propio: escapa del
  // advice y la responde el UnexpectedErrorResolver como 500 INTERNAL_ERROR (UnmappedExceptionContractTest).
  private void assertInternalError(
      org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request) {
    org.assertj.core.api.Assertions.assertThatThrownBy(() -> mvc.perform(request))
        .hasRootCauseInstanceOf(IllegalStateException.class);
  }

  private void assertProblem(String code, int statusCode,
      org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request)
      throws Exception {
    mvc.perform(request)
        .andExpect(status().is(statusCode))
        .andExpect(jsonPath("$.code").value(code))
        .andExpect(jsonPath("$.type").value(
            "urn:tpi:llm:problem:" + code.toLowerCase(Locale.ROOT).replace('_', '-')))
        .andExpect(jsonPath("$.detail").value(
            "La operación de verificación de calibración no pudo completarse."));
  }

  private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder manualRequest(
      String reason) {
    return manualRequest(UUID.randomUUID(), reason);
  }

  private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder manualRequest(
      UUID key, String reason) {
    return post(BASE + "/courses/" + course + "/calibration-verifications")
        .header("Idempotency-Key", key).contentType("application/json")
        .content("{\"reason\":\"" + reason + "\"}");
  }

  private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder reactivate() {
    return post(BASE + "/courses/" + course + "/calibrations/" + runId + "/reactivate")
        .header("Idempotency-Key", UUID.randomUUID()).header("X-Request-Id", "req-88")
        .header("traceparent", "00-0123456789abcdef0123456789abcdef-0123456789abcdef-01")
        .contentType("application/json").content("{\"reason\":\"motivo\"}");
  }

  @Test
  void readOnlyProfessorCannotTriggerManualVerification() throws Exception {
    when(identity.requireCourseMutation(course))
        .thenThrow(new org.springframework.web.server.ResponseStatusException(
            org.springframework.http.HttpStatus.FORBIDDEN, "El actor no tiene permisos de escritura en este curso"));

    mvc.perform(manualRequest("motivo"))
        .andExpect(status().isForbidden());
  }

  @Test
  void readOnlyProfessorCannotReactivateHistoricalCalibration() throws Exception {
    when(identity.requireCourseMutation(course))
        .thenThrow(new org.springframework.web.server.ResponseStatusException(
            org.springframework.http.HttpStatus.FORBIDDEN, "El actor no tiene permisos de escritura en este curso"));

    mvc.perform(reactivate())
        .andExpect(status().isForbidden());
  }

  private CalibrationVerification window() {
    return new CalibrationVerification(new CalibrationVerification.Identity(verificationId, course,
        runId, UUID.randomUUID(), "manual-test"),
        new CalibrationVerification.RequestOrigin(CalibrationVerification.Origin.MANUAL, actorId,
            "motivo"), CalibrationVerification.Status.QUEUED,
        Instant.parse("2026-10-07T12:00:00Z"));
  }
}
