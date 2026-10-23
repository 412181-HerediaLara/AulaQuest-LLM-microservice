package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.calibration.ActiveCalibrationResponse;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import org.springframework.beans.factory.annotation.Autowired;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CalibrationVerificationAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationRepository;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationVerificationQueryService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationVerificationIdempotency;
import ar.edu.utn.frc.tup.piv.llm.application.service.HistoricalCalibrationActivationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ManualVerificationRequestService;
import ar.edu.utn.frc.tup.piv.llm.application.service.VerificationPolicyService;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationVerification;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** HTTP boundary for scheduled and manual calibration verification. */
@RestController
@RequestMapping("${app.api.private-path}")
public class CalibrationVerificationController {
  /** Idempotency operation name for historical calibration reactivation. */
  private static final String REACTIVATE_OPERATION = "calibration_verification.reactivate";
  /** Idempotency operation name for policy updates. */
  private static final String UPDATE_POLICY_OPERATION = "calibration_verification.policy_update";
  /** Idempotency operation name for manual verification requests. */
  private static final String MANUAL_OPERATION = "calibration_verification.manual_request";
  /** Policy application service. */
  private final VerificationPolicyService policies;
  /** Manual verification command service. */
  private final ManualVerificationRequestService manualRequests;
  /** Historical calibration reactivation service. */
  private final HistoricalCalibrationActivationService historicalActivations;
  /** Course scoped verification query service. */
  private final CalibrationVerificationQueryService verificationQueries;
  /** Gateway identity and scope authorization. */
  private final CalibrationVerificationAuthorization identity;
  /** Idempotency command registry. */
  private final CalibrationVerificationIdempotency idempotency;
  /** Guarda de disponibilidad de IA por cohorte (#prob-curso-sin-ia-sin-llm). */
  private final CourseAiGuard courseAiGuard;

  // Constructor de Spring con guarda de IA (#prob-curso-sin-ia-sin-llm).
  @Autowired
  CalibrationVerificationController(VerificationPolicyService policiesParam,
      ManualVerificationRequestService manualRequestsParam,
      HistoricalCalibrationActivationService historicalActivationsParam,
      CalibrationVerificationQueryService verificationQueriesParam,
      CalibrationVerificationAuthorization identityParam,
      CalibrationVerificationIdempotency idempotencyParam,
      CourseAiGuard courseAiGuardParam) {
    this.policies = policiesParam;
    this.manualRequests = manualRequestsParam;
    this.historicalActivations = historicalActivationsParam;
    this.verificationQueries = verificationQueriesParam;
    this.identity = identityParam;
    this.idempotency = idempotencyParam;
    this.courseAiGuard = courseAiGuardParam;
  }

  /**
   * @param policiesParam policy service
   * @param manualRequestsParam manual request service
   * @param historicalActivationsParam activation service
   * @param verificationQueriesParam query service
   * @param identityParam gateway and course authorization
   * @param idempotencyParam idempotency support
   */
  public CalibrationVerificationController(VerificationPolicyService policiesParam,
      ManualVerificationRequestService manualRequestsParam,
      HistoricalCalibrationActivationService historicalActivationsParam,
      CalibrationVerificationQueryService verificationQueriesParam,
      CalibrationVerificationAuthorization identityParam,
      CalibrationVerificationIdempotency idempotencyParam) {
    this(policiesParam, manualRequestsParam, historicalActivationsParam,
        verificationQueriesParam, identityParam, idempotencyParam, null);
  }

  /** Reads the policy configured for a course cohort.
   * @param courseId cohort identifier provided as {@code course_id}
   * @return policy and persistence metadata */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission("llm.calibrations.read")
  @GetMapping("/admin/calibration-verification-policy")
  public CalibrationVerificationDtos.PolicyResponse getPolicy(
      @RequestParam("course_id") UUID courseId) {
    identity.requireHumanAdmin();
    return policyResponse(policies.getPolicy(courseId));
  }

  /** Creates or updates the periodic verification policy.
   * @param body policy fields
   * @param idempotencyKey request idempotency key
   * @param requestId request correlation header
   * @param traceparent W3C trace context
   * @return saved policy */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission("llm.calibration.write")
  @PutMapping("/admin/calibration-verification-policy")
  @Transactional
  public CalibrationVerificationDtos.PolicyResponse updatePolicy(
      @Valid @RequestBody CalibrationVerificationDtos.UpdatePolicyRequest body,
      @RequestHeader("Idempotency-Key") UUID idempotencyKey,
      @RequestHeader(value = "X-Request-Id", required = false) String requestId,
      @RequestHeader(value = "traceparent", required = false) String traceparent) {
    CallerIdentity actor = identity.requireHumanAdmin();
    String requestHash = sha256(body.toString());
    var replay = idempotency.replay(UPDATE_POLICY_OPERATION, actor, idempotencyKey, requestHash);
    if (replay.isPresent()) {
      return idempotency.convert(replay.get(), CalibrationVerificationDtos.PolicyResponse.class);
    }
    try {
      var update = new VerificationPolicyService.PolicyUpdate(body.courseCohortId(),
          body.enabled(), body.intervalSeconds(), body.reason(),
          new VerificationPolicyService.PolicyActorContext(actor.delegatedUserId(),
              context(actor, requestId, traceparent)));
      var response = policyResponse(policies.updatePolicy(update));
      idempotency.complete(UPDATE_POLICY_OPERATION, actor, idempotencyKey,
          response.policyId() == null ? body.courseCohortId() : response.policyId(),
          response);
      return response;
    } catch (RuntimeException exception) {
      idempotency.release(UPDATE_POLICY_OPERATION, actor, idempotencyKey);
      throw exception;
    }
  }

  /**
   * @param courseId course cohort identifier
   * @param body manual request reason
   * @param idempotencyKey request key
   * @param requestId correlation identifier
   * @param traceparent W3C trace context
   * @return accepted verification window
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission("llm.calibration.write")
  @PostMapping("/courses/{courseId}/calibration-verifications")
  public ResponseEntity<CalibrationVerificationDtos.VerificationSummaryResponse>
      triggerManualVerification(@PathVariable UUID courseId,
          @Valid @RequestBody CalibrationVerificationDtos.TriggerManualVerificationRequest body,
          @RequestHeader("Idempotency-Key") UUID idempotencyKey,
          @RequestHeader(value = "X-Request-Id", required = false) String requestId,
          @RequestHeader(value = "traceparent", required = false) String traceparent) {
    CallerIdentity actor = authorizeCourseMutation(courseId);
    if (courseAiGuard != null) {
      courseAiGuard.requireCalibration(courseId, AiCallDomain.PLATFORM);
    }
    String requestHash = sha256(courseId + "|" + body.reason());
    var replay = idempotency.replay(MANUAL_OPERATION, actor, idempotencyKey, requestHash);
    if (replay.isPresent()) {
      return ResponseEntity.accepted().body(idempotency.convert(replay.get(),
          CalibrationVerificationDtos.VerificationSummaryResponse.class));
    }
    try {
      var result = manualRequests.request(new ManualVerificationRequestService.ManualRequest(
          courseId, actor.delegatedUserId(), idempotencyKey, body.reason(),
          context(actor, requestId, traceparent)));
      var response = summary(result, 0, null, null, null, null);
      idempotency.complete(MANUAL_OPERATION, actor, idempotencyKey, result.verificationId(),
          response);
      return ResponseEntity.accepted().body(response);
    } catch (RuntimeException exception) {
      idempotency.release(MANUAL_OPERATION, actor, idempotencyKey);
      throw exception;
    }
  }

  /** Reads a verification and its safe result projection for its owning course.
   * @param courseId course cohort identifier
   * @param verificationId verification identifier
   * @return verification state and result */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission("llm.calibrations.read")
  @GetMapping("/courses/{courseId}/calibration-verifications/{verificationId}")
  public CalibrationVerificationDtos.VerificationDetailResponse getVerification(
      @PathVariable UUID courseId, @PathVariable UUID verificationId) {
    authorizeCourse(courseId);
    var details = verificationQueries.get(courseId, verificationId);
    var window = details.window();
    var attempt = details.attempt();
    var result = details.result();
    var deployment = result == null ? null : result.deployment();
    var classification = result == null ? null : result.classification();
    return new CalibrationVerificationDtos.VerificationDetailResponse(window.verificationId(),
        window.courseCohortId(), window.activationId(), window.deploymentId(), window.windowKey(),
        window.origin().name(), window.reason(), window.state().name(), attempt.count(),
        offset(attempt.nextRetryAt()), offset(window.requestedAt()), offset(attempt.startedAt()),
        offset(attempt.finishedAt()), attempt.lastErrorCode(),
        classification == null ? null : classification.calibrationValidity(),
        classification == null ? null : classification.evaluatorAvailability(),
        result == null ? null : result.calibrationRunId(),
        deployment == null ? null : deployment.fingerprint(),
        deployment == null ? null : deployment.provider(), deployment == null ? null : deployment.model(),
        deployment == null ? null : deployment.modelVersion(), Map.of(),
        classification == null ? null : classification.safeReasonCode(),
        result == null ? null : offset(result.observedAt()));
  }

  /**
   * @param courseId course cohort identifier
   * @param runId historical calibration run
   * @param body reactivation reason
   * @param idempotencyKey request idempotency key
   * @param request optional correlation and trace headers
   * @return activated calibration */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission("llm.calibration.write")
  @PostMapping("/courses/{courseId}/calibrations/{runId}/reactivate")
  @Transactional
  public ActiveCalibrationResponse reactivateHistoricalCalibration(@PathVariable UUID courseId,
      @PathVariable UUID runId,
      @Valid @RequestBody CalibrationVerificationDtos.ReactivateCalibrationRequest body,
      @RequestHeader("Idempotency-Key") UUID idempotencyKey,
      HttpServletRequest request) {
    CallerIdentity actor = authorizeCourseMutation(courseId);
    String requestHash = sha256(courseId + "|" + runId + "|" + body.reason());
    var replay = idempotency.replay(REACTIVATE_OPERATION, actor, idempotencyKey, requestHash);
    if (replay.isPresent()) {
      return idempotency.convert(replay.get(), ActiveCalibrationResponse.class);
    }
    try {
      var active = historicalActivations.reactivateHistoricalCalibration(courseId, runId,
          body.reason(), actor, context(actor, request.getHeader("X-Request-Id"),
              request.getHeader("traceparent")));
      var response = ActiveCalibrationResponse.from(active);
      idempotency.complete(REACTIVATE_OPERATION, actor, idempotencyKey,
          response.calibrationRunId(), response);
      return response;
    } catch (RuntimeException exception) {
      idempotency.release(REACTIVATE_OPERATION, actor, idempotencyKey);
      throw exception;
    }
  }

  private CallerIdentity authorizeCourse(UUID courseId) {
    return identity.requireCourseTeacher(courseId);
  }

  private CallerIdentity authorizeCourseMutation(UUID courseId) {
    return identity.requireCourseMutation(courseId);
  }

  private static VerificationPolicyService.RequestContext context(CallerIdentity actor,
      String requestId, String traceparent) {
    return new VerificationPolicyService.RequestContext(
        requestId == null ? actor.requestId() : requestId,
        traceparent == null ? actor.traceparent() : traceparent);
  }

  private static CalibrationVerificationDtos.PolicyResponse policyResponse(
      VerificationRepository.PolicyDetails details) {
    var policy = details.policy();
    return new CalibrationVerificationDtos.PolicyResponse(details.policyId(),
        policy.courseCohortId(), policy.enabled(), policy.interval().toSeconds(),
        offset(policy.nextDueAt()), offset(policy.lastRunAt()), details.updatedByUserId(),
        offset(details.updatedAt()));
  }

  private static CalibrationVerificationDtos.VerificationSummaryResponse summary(
      CalibrationVerification window, int attempts, Instant retry, Instant started, Instant finished,
      String error) {
    return new CalibrationVerificationDtos.VerificationSummaryResponse(window.verificationId(),
        window.courseCohortId(), window.activationId(), window.deploymentId(), window.windowKey(),
        window.origin().name(), window.reason(), window.state().name(), attempts, offset(retry),
        offset(window.requestedAt()), offset(started), offset(finished), error);
  }

  private static OffsetDateTime offset(Instant instant) {
    return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
  }

  private static String sha256(String value) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
          .digest(value.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException("SHA-256 is unavailable", exception);
    }
  }
}
