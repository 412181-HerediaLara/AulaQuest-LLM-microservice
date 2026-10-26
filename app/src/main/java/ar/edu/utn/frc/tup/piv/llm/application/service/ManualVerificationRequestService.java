package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.model.RequestContext;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationVerification;
import java.time.Clock;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Creates an explicitly requested verification window for the active calibration. */
@Service
public class ManualVerificationRequestService {
  /** Param name for the cohort. */
  private static final String COURSE_PARAM = "courseCohortId";
  /** Durable verification repository. */
  private final VerificationRepository repository;
  /** Injected clock. */
  private final Clock clock;

  /** Creates the service.
   * @param repositoryParam durable verification repository
   * @param clockParam injected time source */
  public ManualVerificationRequestService(VerificationRepository repositoryParam,
      Clock clockParam) {
    this.repository = repositoryParam;
    this.clock = clockParam;
  }

  /**
   * @param request manual request parameters
   * @return persisted verification window
   */
  @Transactional
  public CalibrationVerification request(ManualRequest request) {
    return request(request, null);
  }

  /** Enqueues a manual request only when the supplied run is still active.
   * @param request manual request parameters
   * @param expectedActivationId expected active calibration run
   * @return persisted verification window
   */
  @Transactional
  public CalibrationVerification requestForActivation(ManualRequest request,
      UUID expectedActivationId) {
    return request(request, expectedActivationId);
  }

  private CalibrationVerification request(ManualRequest request, UUID expectedActivationId) {
    UUID courseCohortId = request.courseCohortId();
    UUID actorId = request.actorId();
    UUID idempotencyKey = request.idempotencyKey();
    String reason = request.reason();
    RequestContext context = request.context();
    if (reason == null || reason.isBlank()) {
      throw CatalogCodes.calibrationConflict(
          CatalogCodes.MANUAL_VERIFICATION_REASON_REQUIRED, Map.of(COURSE_PARAM, courseCohortId));
    }
    var active = repository.findActiveActivation(courseCohortId)
        .orElseThrow(() -> CatalogCodes.calibrationConflict(
            CatalogCodes.CALIBRATED_PROVIDER_UNAVAILABLE, Map.of(COURSE_PARAM, courseCohortId)));
    if (expectedActivationId != null && !expectedActivationId.equals(active.activationId())) {
      throw CatalogCodes.calibrationConflict(CatalogCodes.CALIBRATION_ACTIVATION_NOT_ACTIVE,
          Map.of(COURSE_PARAM, courseCohortId, "activationId", expectedActivationId));
    }
    String windowKey = "MANUAL_" + idempotencyKey;
    var requested = new CalibrationVerification(
        new CalibrationVerification.Identity(UUID.randomUUID(), courseCohortId,
            active.activationId(), active.deploymentId(), windowKey),
        new CalibrationVerification.RequestOrigin(CalibrationVerification.Origin.MANUAL,
            actorId, reason.trim()), CalibrationVerification.Status.QUEUED, clock.instant());
    var persisted = repository.saveWindow(requested);
    if (!persisted.verificationId().equals(requested.verificationId())) {
      throw CatalogCodes.calibrationConflict(
          CatalogCodes.VERIFICATION_ALREADY_OPEN, Map.of(COURSE_PARAM, courseCohortId));
    }
    repository.auditPolicy(new VerificationRepository.PolicyAudit(courseCohortId, actorId,
        new VerificationRepository.PolicyAction("MANUAL_REQUESTED", false, true, reason.trim()),
        new VerificationRepository.AuditContext(context.requestId(), context.traceparent()),
        clock.instant()));
    return persisted;
  }

  /** Manual request command.
   * @param courseCohortId course owner
   * @param actorId requesting user
   * @param idempotencyKey request key
   * @param reason request reason
   * @param context trace context */
  public record ManualRequest(UUID courseCohortId, UUID actorId, UUID idempotencyKey, String reason,
      RequestContext context) { }
}
