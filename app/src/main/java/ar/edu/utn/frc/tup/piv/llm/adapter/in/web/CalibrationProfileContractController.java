package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.CalibrationProfileDtos.ActivationInput;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.CalibrationProfileDtos.CalibrationActivationPreviewResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.CalibrationProfileDtos.OperationResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationLifecycleService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationActivationPreviewService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationActivationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationMigrationConfirmation;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationVerificationIdempotency;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.HexFormat;
import org.springframework.stereotype.Component;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** HTTP contract endpoints for calibration profiles and lifecycle operations. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}")
public class CalibrationProfileContractController {
  /** Request correlation header name. */
  private static final String REQUEST_ID_HEADER = "X-Request-Id";
  /** W3C trace context header name. */
  private static final String TRACEPARENT_HEADER = "traceparent";
  /** Preview idempotency operation. */
  private static final String PREVIEW_OPERATION = "calibration_profile.activation_preview";
  /** Activation idempotency operation. */
  private static final String ACTIVATE_OPERATION = "calibration_profile.activate";
  /** Course authorization adapter. */
  private final CourseAuthorization authorization;
  /** Lifecycle application service. */
  private final CalibrationLifecycleService lifecycle;
  /** Trusted gateway caller identity resolver. */
  private final GoldenSetAuthorization identity;
  /** Existing activation preview use case. */
  private final CalibrationActivationPreviewService previews;
  /** Existing activation command use case. */
  private final CalibrationActivationService activationService;
  /** Preview confirmation token service. */
  private final CalibrationMigrationConfirmation confirmations;
  /** Durable idempotency registry for the new write routes. */
  private final CalibrationVerificationIdempotency idempotency;

  /**
   * @param authorizationParam course authorization adapter
   * @param lifecycleParam lifecycle application service
   * @param identityParam trusted caller identity resolver
   * @param workflowsParam grouped workflow use cases
   */
  public CalibrationProfileContractController(
      CourseAuthorization authorizationParam,
      CalibrationLifecycleService lifecycleParam,
      GoldenSetAuthorization identityParam,
      CalibrationWorkflowDependencies workflowsParam) {
    this.authorization = authorizationParam;
    this.lifecycle = lifecycleParam;
    this.identity = identityParam;
    this.previews = workflowsParam.previews();
    this.activationService = workflowsParam.activation();
    this.confirmations = workflowsParam.confirmations();
    this.idempotency = workflowsParam.idempotency();
  }

  /** Grouped lifecycle use cases needed by this contract.
   * @param previews existing activation preview
   * @param activation existing activation service
   * @param confirmations activation confirmation service
   * @param idempotency durable write idempotency registry
   */
  @Component
  public record CalibrationWorkflowDependencies(
      CalibrationActivationPreviewService previews,
      CalibrationActivationService activation,
      CalibrationMigrationConfirmation confirmations,
      CalibrationVerificationIdempotency idempotency) { }

  /** @param courseId owning course
   * @param runId calibration run to preview
   * @param request HTTP request headers
   * @return created preview receipt */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.calibration.write",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/calibration-runs/{runId}/activation-previews")
  public ResponseEntity<CalibrationActivationPreviewResponse> activationPreview(
      @PathVariable UUID courseId, @PathVariable UUID runId,
      HttpServletRequest request) {
    CallerIdentity actor = requireTeacherMutation(courseId);
    UUID key = idempotencyKey(request);
    requestId(request);
    String hash = sha256(courseId + "|" + runId);
    var replay = idempotency.replay(PREVIEW_OPERATION, actor, key, hash);
    if (replay.isPresent()) {
      return ResponseEntity.status(HttpStatus.CREATED).body(
          idempotency.convert(replay.get(), CalibrationActivationPreviewResponse.class));
    }
    try {
      var preview = previews.preview(courseId, runId);
      String token = confirmations.issue(courseId, runId, java.util.Set.copyOf(preview.migrable()));
      var response = new CalibrationActivationPreviewResponse(runId, token, Instant.now(),
          confirmations.expiresAt(token).orElseThrow(), preview.migrable(), preview.locked());
      idempotency.complete(PREVIEW_OPERATION, actor, key, runId, response);
      return ResponseEntity.status(HttpStatus.CREATED).body(response);
    } catch (RuntimeException exception) {
      idempotency.release(PREVIEW_OPERATION, actor, key);
      throw exception;
    }
  }

  /** @param courseId owning course
   * @param input activation command
   * @param request HTTP request headers
   * @return created activation receipt */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.calibration.write",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/calibration-activations")
  public ResponseEntity<OperationResponse> activate(
      @PathVariable UUID courseId, @Valid @RequestBody ActivationInput input,
      HttpServletRequest request) {
    CallerIdentity actor = requireTeacherMutation(courseId);
    UUID runId = input.calibrationRunId();
    UUID key = idempotencyKey(request);
    requestId(request);
    String hash = sha256(courseId + "|" + input);
    var replay = idempotency.replay(ACTIVATE_OPERATION, actor, key, hash);
    if (replay.isPresent()) {
      return ResponseEntity.status(HttpStatus.CREATED).body(
          idempotency.convert(replay.get(), OperationResponse.class));
    }
    try {
      activationService.activateAndMigrate(courseId, runId, actor,
          input.previewToken(), java.util.Set.copyOf(input.challengeIds()));
      var response = new OperationResponse(runId, "ACTIVE", Instant.now(),
          List.of(), List.of());
      idempotency.complete(ACTIVATE_OPERATION, actor, key, runId, response);
      return ResponseEntity.status(HttpStatus.CREATED).body(response);
    } catch (RuntimeException exception) {
      idempotency.release(ACTIVATE_OPERATION, actor, key);
      throw exception;
    }
  }

  private static UUID idempotencyKey(HttpServletRequest request) {
    try {
      return UUID.fromString(requiredHeader(request, "Idempotency-Key"));
    } catch (IllegalArgumentException exception) {
      throw new CodedException(
          LlmErrorCode.BAD_REQUEST.code(),
          "Idempotency-Key debe ser un UUID",
          Map.of("parameter", "Idempotency-Key"),
          List.of(),
          exception);
    }
  }

  private static String requestId(HttpServletRequest request) {
    return requiredHeader(request, REQUEST_ID_HEADER);
  }

  private static String requiredHeader(HttpServletRequest request, String name) {
    String value = request.getHeader(name);
    if (value == null || value.isBlank()) {
      throw LlmErrorCode.BAD_REQUEST.exception("Falta una cabecera obligatoria", Map.of("header", name));
    }
    return value.trim();
  }

  private static String sha256(String value) {
    try {
      byte[] hash = MessageDigest.getInstance("SHA-256")
          .digest(value.getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(hash);
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException("SHA-256 no está disponible", exception);
    }
  }

  private CallerIdentity requireTeacherMutation(UUID courseId) {
    CallerIdentity actor = identity.requirePermittedUser();
    authorizedTeacherMutation(courseId, actor);
    return actor;
  }

  private void authorizedTeacherMutation(UUID courseId, CallerIdentity caller) {
    authorization.requireCourseMutation(courseId, caller);
    lifecycle.requireTeacher(courseId, caller);
  }


}
