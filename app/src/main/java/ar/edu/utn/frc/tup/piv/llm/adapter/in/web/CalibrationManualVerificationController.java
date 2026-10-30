package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.CalibrationVerificationDtos.TriggerManualVerificationRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.CalibrationProfileDtos.OperationResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CalibrationVerificationAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationRepository;
import ar.edu.utn.frc.tup.piv.llm.application.exception.IdempotencyKeyReusedException;
import ar.edu.utn.frc.tup.piv.llm.application.service.ManualVerificationRequestService;
import ar.edu.utn.frc.tup.piv.llm.application.model.RequestContext;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Enqueues a manual verification for an active calibration run. */
@RestController
@RequestMapping("/api/llm/admin/calibration-activations")
public class CalibrationManualVerificationController {
  /** Gateway scope and course authorization. */
  private final CalibrationVerificationAuthorization authorization;
  /** Active run ownership lookup and idempotent window lookup. */
  private final VerificationRepository verifications;
  /** Manual verification command. */
  private final ManualVerificationRequestService requests;

  /** @param authorizationParam gateway authorization
   * @param verificationsParam verification persistence
   * @param requestsParam manual verification command
   */
  public CalibrationManualVerificationController(
      CalibrationVerificationAuthorization authorizationParam,
      VerificationRepository verificationsParam,
      ManualVerificationRequestService requestsParam) {
    this.authorization = authorizationParam;
    this.verifications = verificationsParam;
    this.requests = requestsParam;
  }

  /** @param activationId active calibration run identifier
   * @param body required reason
   * @param key idempotency key
   * @param requestId request correlation identifier
   * @param traceparent W3C trace context
   * @return durable verification window
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.calibration.write",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/{activationId}/verifications")
  public ResponseEntity<OperationResponse> verify(
      @PathVariable UUID activationId,
      @Valid @RequestBody TriggerManualVerificationRequest body,
      @RequestHeader("Idempotency-Key") UUID key,
      @RequestHeader("X-Request-Id") String requestId,
      @RequestHeader(value = "traceparent", required = false) String traceparent) {
    UUID courseId = verifications.findActiveCourseForActivation(activationId)
        .orElseThrow(CalibrationVerificationNotFoundException::new);
    var actor = authorization.requireCourseMutation(courseId);
    var existing = verifications.findWindow(activationId, "MANUAL_" + key);
    if (existing.isPresent() && !existing.get().reason().equals(body.reason())) {
      throw new IdempotencyKeyReusedException();
    }
    var window = existing.orElseGet(() -> requests.requestForActivation(
        new ManualVerificationRequestService.ManualRequest(courseId,
            actor.delegatedUserId(), key, body.reason(),
            new RequestContext(requestId, traceparent)), activationId));
    return ResponseEntity.accepted().body(new OperationResponse(window.verificationId(),
        window.state().name(), window.requestedAt(), List.of(), List.of()));
  }

  /** Safe not-found response for an unknown or inactive activation. */
  public static final class CalibrationVerificationNotFoundException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    /** Creates a generic error without echoing the requested identifier. */
    public CalibrationVerificationNotFoundException() {
      super("CALIBRATION_RESOURCE_NOT_FOUND");
    }
  }
}
