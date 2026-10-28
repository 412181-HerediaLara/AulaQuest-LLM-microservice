package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.SkillIncidentReprocessRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.SkillIncidentReprocessResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.HumanPrincipalSupport;
import ar.edu.utn.frc.tup.piv.llm.application.port.in.ReprocessSkillIncidentUseCase;
import ar.edu.utn.frc.tup.piv.llm.application.port.in.ReprocessSkillIncidentUseCase.ReprocessSkillIncidentCommand;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Administrative HTTP entry point for safe skill incident reprocessing. */
@RestController
@RequestMapping("${app.api.private-path}/admin/skill-incidents")
public class SkillIncidentReprocessingController {
  /** Longitud máxima admitida de {@code Idempotency-Key}. */
  private static final int MAX_IDEMPOTENCY_KEY_LENGTH = 255;
  /** Longitud máxima admitida de {@code X-Request-Id}. */
  private static final int MAX_REQUEST_ID_LENGTH = 200;
  /** Longitud máxima admitida de {@code traceparent}. */
  private static final int MAX_TRACEPARENT_LENGTH = 255;

  /** Application operation that records and dispatches a reprocessing run. */
  private final ReprocessSkillIncidentUseCase reprocessor;

  /** @param reprocessorParam application operation for reprocessing */
  public SkillIncidentReprocessingController(
      ReprocessSkillIncidentUseCase reprocessorParam) {
    this.reprocessor = reprocessorParam;
  }

  /**
   * @param incidentId resolved incident to process
   * @param idempotencyKey request idempotency key
   * @param requestId correlation identifier
   * @param traceparent W3C trace context
   * @param request affected skill, attempt, and reason
   * @return created or existing reprocessing run */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = "llm.moderation.write", legacyRoles = {ADMIN_ROLE})
  @PostMapping("/{incidentId}/reprocess")
  @ResponseStatus(HttpStatus.ACCEPTED)
  public SkillIncidentReprocessResponse reprocess(
      @PathVariable UUID incidentId,
      @RequestHeader("Idempotency-Key") String idempotencyKey,
      @RequestHeader("X-Request-Id") String requestId,
      @RequestHeader("traceparent") String traceparent,
      @Valid @RequestBody SkillIncidentReprocessRequest request) {
    HumanPrincipalSupport.requireUser();
    if (idempotencyKey.isBlank() || idempotencyKey.length() > MAX_IDEMPOTENCY_KEY_LENGTH
        || requestId.isBlank() || requestId.length() > MAX_REQUEST_ID_LENGTH
        || traceparent.isBlank() || traceparent.length() > MAX_TRACEPARENT_LENGTH) {
      throw LlmErrorCode.REPROCESS_REQUEST_INVALID.exception("REPROCESS_REQUEST_INVALID");
    }
    var result = reprocessor.reprocess(
        new ReprocessSkillIncidentCommand(
            incidentId,
            request.originSkillVersionId(),
            request.targetSkillVersionId(),
            request.targetAttemptId(),
            request.reason(),
            idempotencyKey,
            requestId,
            traceparent));
    return SkillIncidentReprocessResponse.from(result);
  }
}
